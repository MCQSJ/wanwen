// SPDX-FileCopyrightText: 2026 Wanwen IME
// SPDX-License-Identifier: GPL-3.0-or-later

#include "wanwen_char_lm.h"

#include <fcntl.h>
#include <sys/mman.h>
#include <sys/stat.h>
#include <unistd.h>

#include <algorithm>
#include <chrono>
#include <cmath>
#include <condition_variable>
#include <cstdio>
#include <cstring>
#include <limits>
#include <mutex>
#include <thread>
#include <unordered_map>

#if defined(__aarch64__) && defined(__linux__)
#include <arm_neon.h>
#include <sys/auxv.h>
#ifndef HWCAP_ASIMDDP
#define HWCAP_ASIMDDP (1UL << 20)
#endif
#ifndef AT_HWCAP2
#define AT_HWCAP2 26
#endif
#ifndef HWCAP2_I8MM
#define HWCAP2_I8MM (1UL << 13)
#endif
#if defined(__clang__) && (__clang_major__ >= 12)
#define WANWEN_HAS_I8MM_KERNEL 1
#else
#define WANWEN_HAS_I8MM_KERNEL 0
#endif
#elif defined(__ARM_NEON)
#include <arm_neon.h>
#define WANWEN_HAS_I8MM_KERNEL 0
#else
#define WANWEN_HAS_I8MM_KERNEL 0
#endif

namespace wanwen_lm {

namespace {

inline size_t alignUp(size_t offset, size_t align = 16) {
  const size_t rem = offset % align;
  return rem ? (offset + (align - rem)) : offset;
}

inline uint64_t nowUs() {
  return static_cast<uint64_t>(
      std::chrono::duration_cast<std::chrono::microseconds>(
          std::chrono::steady_clock::now().time_since_epoch())
          .count());
}

inline float fp16ToFp32(uint16_t h) {
  const uint32_t sign = static_cast<uint32_t>(h & 0x8000u) << 16;
  const uint32_t exp = (h >> 10) & 0x1Fu;
  const uint32_t mant = h & 0x03FFu;
  uint32_t bits = 0;
  if (exp == 0) {
    if (mant == 0) {
      bits = sign;
    } else {
      int e = -14;
      uint32_t m = mant;
      while ((m & 0x0400u) == 0) {
        m <<= 1;
        --e;
      }
      m &= 0x03FFu;
      bits = sign | (static_cast<uint32_t>(e + 127) << 23) | (m << 13);
    }
  } else if (exp == 31) {
    bits = sign | 0x7F800000u | (mant << 13);
  } else {
    bits = sign | ((exp + 112u) << 23) | (mant << 13);
  }
  float out;
  std::memcpy(&out, &bits, sizeof(out));
  return out;
}

// Decode a single UTF-8 codepoint starting at s[i], advance i.
inline uint32_t nextCodepoint(const std::string& s, size_t& i) {
  const unsigned char c0 = static_cast<unsigned char>(s[i]);
  if (c0 < 0x80) {
    ++i;
    return c0;
  }
  if ((c0 & 0xE0) == 0xC0 && i + 1 < s.size()) {
    const uint32_t cp = ((c0 & 0x1Fu) << 6) | (static_cast<unsigned char>(s[i + 1]) & 0x3Fu);
    i += 2;
    return cp;
  }
  if ((c0 & 0xF0) == 0xE0 && i + 2 < s.size()) {
    const uint32_t cp = ((c0 & 0x0Fu) << 12) |
                        ((static_cast<unsigned char>(s[i + 1]) & 0x3Fu) << 6) |
                        (static_cast<unsigned char>(s[i + 2]) & 0x3Fu);
    i += 3;
    return cp;
  }
  if ((c0 & 0xF8) == 0xF0 && i + 3 < s.size()) {
    const uint32_t cp = ((c0 & 0x07u) << 18) |
                        ((static_cast<unsigned char>(s[i + 1]) & 0x3Fu) << 12) |
                        ((static_cast<unsigned char>(s[i + 2]) & 0x3Fu) << 6) |
                        (static_cast<unsigned char>(s[i + 3]) & 0x3Fu);
    i += 4;
    return cp;
  }
  ++i;
  return 0xFFFDu;
}

inline bool detectDotProd() {
#if defined(__aarch64__) && defined(__linux__)
  const unsigned long hwcap = getauxval(AT_HWCAP);
  return (hwcap & HWCAP_ASIMDDP) != 0;
#else
  return false;
#endif
}

inline bool detectI8mm() {
#if WANWEN_HAS_I8MM_KERNEL
  const unsigned long hwcap2 = getauxval(AT_HWCAP2);
  return (hwcap2 & HWCAP2_I8MM) != 0;
#else
  return false;
#endif
}

inline int chooseThreadCount() {
  const unsigned int hw = std::thread::hardware_concurrency();
  if (hw >= 6) return 4;
  if (hw >= 4) return 3;
  if (hw >= 2) return 2;
  return 1;
}

inline float quantizeActInt8(const float* x, int8_t* q, uint32_t n) {
#if defined(__aarch64__) && defined(__linux__)
  float32x4_t vmax0 = vdupq_n_f32(0.0f);
  float32x4_t vmax1 = vdupq_n_f32(0.0f);
  uint32_t i = 0;
  for (; i + 7 < n; i += 8) {
    vmax0 = vmaxq_f32(vmax0, vabsq_f32(vld1q_f32(x + i)));
    vmax1 = vmaxq_f32(vmax1, vabsq_f32(vld1q_f32(x + i + 4)));
  }
  for (; i + 3 < n; i += 4) {
    vmax0 = vmaxq_f32(vmax0, vabsq_f32(vld1q_f32(x + i)));
  }
  float max_abs = vmaxvq_f32(vmaxq_f32(vmax0, vmax1));
  for (; i < n; ++i) {
    const float a = std::fabs(x[i]);
    if (a > max_abs) max_abs = a;
  }
  const float scale = (max_abs > 1e-12f) ? (max_abs / 127.0f) : 1.0f;
  const float inv = 1.0f / scale;
  const float32x4_t vinv = vdupq_n_f32(inv);
  const int32x4_t vmin = vdupq_n_s32(-127);
  const int32x4_t vmax = vdupq_n_s32(127);
  i = 0;
  for (; i + 15 < n; i += 16) {
    const int32x4_t q0 = vminq_s32(vmaxq_s32(vcvtnq_s32_f32(vmulq_f32(vld1q_f32(x + i), vinv)), vmin), vmax);
    const int32x4_t q1 = vminq_s32(vmaxq_s32(vcvtnq_s32_f32(vmulq_f32(vld1q_f32(x + i + 4), vinv)), vmin), vmax);
    const int32x4_t q2 = vminq_s32(vmaxq_s32(vcvtnq_s32_f32(vmulq_f32(vld1q_f32(x + i + 8), vinv)), vmin), vmax);
    const int32x4_t q3 = vminq_s32(vmaxq_s32(vcvtnq_s32_f32(vmulq_f32(vld1q_f32(x + i + 12), vinv)), vmin), vmax);
    const int16x8_t p01 = vcombine_s16(vmovn_s32(q0), vmovn_s32(q1));
    const int16x8_t p23 = vcombine_s16(vmovn_s32(q2), vmovn_s32(q3));
    vst1q_s8(q + i, vcombine_s8(vmovn_s16(p01), vmovn_s16(p23)));
  }
  for (; i < n; ++i) {
    int v = static_cast<int>(std::lrintf(x[i] * inv));
    if (v > 127) v = 127;
    else if (v < -127) v = -127;
    q[i] = static_cast<int8_t>(v);
  }
  return scale;
#else
  float max_abs = 0.0f;
  for (uint32_t i = 0; i < n; ++i) {
    const float a = std::fabs(x[i]);
    if (a > max_abs) max_abs = a;
  }
  const float scale = (max_abs > 1e-12f) ? (max_abs / 127.0f) : 1.0f;
  const float inv = 1.0f / scale;
  for (uint32_t i = 0; i < n; ++i) {
    int v = static_cast<int>(std::lrintf(x[i] * inv));
    if (v > 127) v = 127;
    else if (v < -127) v = -127;
    q[i] = static_cast<int8_t>(v);
  }
  return scale;
#endif
}

#if !(defined(__aarch64__) && defined(__linux__))
// Fast integer dot product: generic scalar fallback (auto-vectorized under -O3 on x86_64)
inline int32_t dotI8Scalar(const int8_t* a, const int8_t* b, uint32_t n) {
  int32_t acc0 = 0, acc1 = 0, acc2 = 0, acc3 = 0;
  uint32_t i = 0;
  for (; i + 3 < n; i += 4) {
    acc0 += static_cast<int32_t>(a[i]) * static_cast<int32_t>(b[i]);
    acc1 += static_cast<int32_t>(a[i + 1]) * static_cast<int32_t>(b[i + 1]);
    acc2 += static_cast<int32_t>(a[i + 2]) * static_cast<int32_t>(b[i + 2]);
    acc3 += static_cast<int32_t>(a[i + 3]) * static_cast<int32_t>(b[i + 3]);
  }
  int32_t acc = (acc0 + acc1) + (acc2 + acc3);
  for (; i < n; ++i) {
    acc += static_cast<int32_t>(a[i]) * static_cast<int32_t>(b[i]);
  }
  return acc;
}
#endif

#if defined(__aarch64__) && defined(__linux__)
// Runtime-dispatched ARMv8.2-a SDOT kernel (never executed unless HWCAP_ASIMDDP is set).
__attribute__((target("dotprod")))
static void matvecQ8DotProd(const Q8Tensor& w,
                            const int8_t* xq,
                            float x_scale,
                            float* y,
                            uint32_t out_begin,
                            uint32_t out_end) {
  const uint32_t in_dim = w.in_dim;
  uint32_t o = out_begin;
  for (; o + 3 < out_end; o += 4) {
    const int8_t* w0 = w.data + static_cast<size_t>(o) * in_dim;
    const int8_t* w1 = w0 + in_dim;
    const int8_t* w2 = w1 + in_dim;
    const int8_t* w3 = w2 + in_dim;
    int32x4_t a0 = vdupq_n_s32(0);
    int32x4_t a1 = vdupq_n_s32(0);
    int32x4_t a2 = vdupq_n_s32(0);
    int32x4_t a3 = vdupq_n_s32(0);
    uint32_t i = 0;
    for (; i + 15 < in_dim; i += 16) {
      const int8x16_t vx = vld1q_s8(xq + i);
      a0 = vdotq_s32(a0, vx, vld1q_s8(w0 + i));
      a1 = vdotq_s32(a1, vx, vld1q_s8(w1 + i));
      a2 = vdotq_s32(a2, vx, vld1q_s8(w2 + i));
      a3 = vdotq_s32(a3, vx, vld1q_s8(w3 + i));
    }
    int32_t s0 = vaddvq_s32(a0);
    int32_t s1 = vaddvq_s32(a1);
    int32_t s2 = vaddvq_s32(a2);
    int32_t s3 = vaddvq_s32(a3);
    for (; i < in_dim; ++i) {
      const int32_t xv = static_cast<int32_t>(xq[i]);
      s0 += xv * static_cast<int32_t>(w0[i]);
      s1 += xv * static_cast<int32_t>(w1[i]);
      s2 += xv * static_cast<int32_t>(w2[i]);
      s3 += xv * static_cast<int32_t>(w3[i]);
    }
    y[o] = static_cast<float>(s0) * (x_scale * w.scales[o]);
    y[o + 1] = static_cast<float>(s1) * (x_scale * w.scales[o + 1]);
    y[o + 2] = static_cast<float>(s2) * (x_scale * w.scales[o + 2]);
    y[o + 3] = static_cast<float>(s3) * (x_scale * w.scales[o + 3]);
  }
  for (; o < out_end; ++o) {
    const int8_t* wo = w.data + static_cast<size_t>(o) * in_dim;
    int32x4_t acc = vdupq_n_s32(0);
    uint32_t i = 0;
    for (; i + 15 < in_dim; i += 16) {
      acc = vdotq_s32(acc, vld1q_s8(xq + i), vld1q_s8(wo + i));
    }
    int32_t s = vaddvq_s32(acc);
    for (; i < in_dim; ++i) {
      s += static_cast<int32_t>(xq[i]) * static_cast<int32_t>(wo[i]);
    }
    y[o] = static_cast<float>(s) * (x_scale * w.scales[o]);
  }
}

static void matvecQ8NeonFallback(const Q8Tensor& w,
                                 const int8_t* xq,
                                 float x_scale,
                                 float* y,
                                 uint32_t out_begin,
                                 uint32_t out_end) {
  const uint32_t in_dim = w.in_dim;
  uint32_t o = out_begin;
  for (; o + 3 < out_end; o += 4) {
    const int8_t* w0 = w.data + static_cast<size_t>(o) * in_dim;
    const int8_t* w1 = w0 + in_dim;
    const int8_t* w2 = w1 + in_dim;
    const int8_t* w3 = w2 + in_dim;
    int32x4_t a0 = vdupq_n_s32(0);
    int32x4_t a1 = vdupq_n_s32(0);
    int32x4_t a2 = vdupq_n_s32(0);
    int32x4_t a3 = vdupq_n_s32(0);
    uint32_t i = 0;
    for (; i + 15 < in_dim; i += 16) {
      const int8x16_t vx = vld1q_s8(xq + i);
      const int8x8_t xlo = vget_low_s8(vx);
      const int8x8_t xhi = vget_high_s8(vx);
      const int8x16_t r0 = vld1q_s8(w0 + i);
      const int8x16_t r1 = vld1q_s8(w1 + i);
      const int8x16_t r2 = vld1q_s8(w2 + i);
      const int8x16_t r3 = vld1q_s8(w3 + i);
      a0 = vpadalq_s16(a0, vmull_s8(xlo, vget_low_s8(r0)));
      a0 = vpadalq_s16(a0, vmull_s8(xhi, vget_high_s8(r0)));
      a1 = vpadalq_s16(a1, vmull_s8(xlo, vget_low_s8(r1)));
      a1 = vpadalq_s16(a1, vmull_s8(xhi, vget_high_s8(r1)));
      a2 = vpadalq_s16(a2, vmull_s8(xlo, vget_low_s8(r2)));
      a2 = vpadalq_s16(a2, vmull_s8(xhi, vget_high_s8(r2)));
      a3 = vpadalq_s16(a3, vmull_s8(xlo, vget_low_s8(r3)));
      a3 = vpadalq_s16(a3, vmull_s8(xhi, vget_high_s8(r3)));
    }
    int32_t s0 = vaddvq_s32(a0);
    int32_t s1 = vaddvq_s32(a1);
    int32_t s2 = vaddvq_s32(a2);
    int32_t s3 = vaddvq_s32(a3);
    for (; i < in_dim; ++i) {
      const int32_t xv = static_cast<int32_t>(xq[i]);
      s0 += xv * static_cast<int32_t>(w0[i]);
      s1 += xv * static_cast<int32_t>(w1[i]);
      s2 += xv * static_cast<int32_t>(w2[i]);
      s3 += xv * static_cast<int32_t>(w3[i]);
    }
    y[o] = static_cast<float>(s0) * (x_scale * w.scales[o]);
    y[o + 1] = static_cast<float>(s1) * (x_scale * w.scales[o + 1]);
    y[o + 2] = static_cast<float>(s2) * (x_scale * w.scales[o + 2]);
    y[o + 3] = static_cast<float>(s3) * (x_scale * w.scales[o + 3]);
  }
  for (; o < out_end; ++o) {
    const int8_t* wo = w.data + static_cast<size_t>(o) * in_dim;
    int32x4_t acc = vdupq_n_s32(0);
    uint32_t i = 0;
    for (; i + 15 < in_dim; i += 16) {
      const int8x16_t vx = vld1q_s8(xq + i);
      const int8x16_t vw = vld1q_s8(wo + i);
      acc = vpadalq_s16(acc, vmull_s8(vget_low_s8(vx), vget_low_s8(vw)));
      acc = vpadalq_s16(acc, vmull_s8(vget_high_s8(vx), vget_high_s8(vw)));
    }
    int32_t s = vaddvq_s32(acc);
    for (; i < in_dim; ++i) {
      s += static_cast<int32_t>(xq[i]) * static_cast<int32_t>(wo[i]);
    }
    y[o] = static_cast<float>(s) * (x_scale * w.scales[o]);
  }
}
#endif

#if defined(__aarch64__) && defined(__linux__)
template <int NB>
__attribute__((target("dotprod")))
static void matmatQ8DotProdT(const Q8Tensor& w,
                             const int8_t* const* xq,
                             const float* x_scales,
                             float* const* y,
                             uint32_t out_begin,
                             uint32_t out_end) {
  const uint32_t in_dim = w.in_dim;
  uint32_t o = out_begin;
  for (; o + 1 < out_end; o += 2) {
    const int8_t* w0 = w.data + static_cast<size_t>(o) * in_dim;
    const int8_t* w1 = w0 + in_dim;
    int32x4_t a0[NB];
    int32x4_t a1[NB];
    for (int b = 0; b < NB; ++b) {
      a0[b] = vdupq_n_s32(0);
      a1[b] = vdupq_n_s32(0);
    }
    uint32_t i = 0;
    for (; i + 15 < in_dim; i += 16) {
      const int8x16_t vw0 = vld1q_s8(w0 + i);
      const int8x16_t vw1 = vld1q_s8(w1 + i);
      for (int b = 0; b < NB; ++b) {
        const int8x16_t vx = vld1q_s8(xq[b] + i);
        a0[b] = vdotq_s32(a0[b], vx, vw0);
        a1[b] = vdotq_s32(a1[b], vx, vw1);
      }
    }
    const float ws0 = w.scales[o];
    const float ws1 = w.scales[o + 1];
    for (int b = 0; b < NB; ++b) {
      int32_t s0 = vaddvq_s32(a0[b]);
      int32_t s1 = vaddvq_s32(a1[b]);
      const int8_t* xb = xq[b];
      for (uint32_t t = i; t < in_dim; ++t) {
        const int32_t xv = static_cast<int32_t>(xb[t]);
        s0 += xv * static_cast<int32_t>(w0[t]);
        s1 += xv * static_cast<int32_t>(w1[t]);
      }
      const float xs = x_scales[b];
      y[b][o] = static_cast<float>(s0) * (xs * ws0);
      y[b][o + 1] = static_cast<float>(s1) * (xs * ws1);
    }
  }
  for (; o < out_end; ++o) {
    const int8_t* wo = w.data + static_cast<size_t>(o) * in_dim;
    int32x4_t acc[NB];
    for (int b = 0; b < NB; ++b) acc[b] = vdupq_n_s32(0);
    uint32_t i = 0;
    for (; i + 15 < in_dim; i += 16) {
      const int8x16_t vw = vld1q_s8(wo + i);
      for (int b = 0; b < NB; ++b) {
        acc[b] = vdotq_s32(acc[b], vld1q_s8(xq[b] + i), vw);
      }
    }
    const float ws = w.scales[o];
    for (int b = 0; b < NB; ++b) {
      int32_t s = vaddvq_s32(acc[b]);
      const int8_t* xb = xq[b];
      for (uint32_t t = i; t < in_dim; ++t) {
        s += static_cast<int32_t>(xb[t]) * static_cast<int32_t>(wo[t]);
      }
      y[b][o] = static_cast<float>(s) * (x_scales[b] * ws);
    }
  }
}

template <int NB>
static void matmatQ8NeonFallbackT(const Q8Tensor& w,
                                  const int8_t* const* xq,
                                  const float* x_scales,
                                  float* const* y,
                                  uint32_t out_begin,
                                  uint32_t out_end) {
  const uint32_t in_dim = w.in_dim;
  uint32_t o = out_begin;
  for (; o + 1 < out_end; o += 2) {
    const int8_t* w0 = w.data + static_cast<size_t>(o) * in_dim;
    const int8_t* w1 = w0 + in_dim;
    int32x4_t a0[NB];
    int32x4_t a1[NB];
    for (int b = 0; b < NB; ++b) {
      a0[b] = vdupq_n_s32(0);
      a1[b] = vdupq_n_s32(0);
    }
    uint32_t i = 0;
    for (; i + 15 < in_dim; i += 16) {
      const int8x16_t vw0 = vld1q_s8(w0 + i);
      const int8x16_t vw1 = vld1q_s8(w1 + i);
      const int8x8_t w0lo = vget_low_s8(vw0);
      const int8x8_t w0hi = vget_high_s8(vw0);
      const int8x8_t w1lo = vget_low_s8(vw1);
      const int8x8_t w1hi = vget_high_s8(vw1);
      for (int b = 0; b < NB; ++b) {
        const int8x16_t vx = vld1q_s8(xq[b] + i);
        const int8x8_t xlo = vget_low_s8(vx);
        const int8x8_t xhi = vget_high_s8(vx);
        a0[b] = vpadalq_s16(a0[b], vmull_s8(xlo, w0lo));
        a0[b] = vpadalq_s16(a0[b], vmull_s8(xhi, w0hi));
        a1[b] = vpadalq_s16(a1[b], vmull_s8(xlo, w1lo));
        a1[b] = vpadalq_s16(a1[b], vmull_s8(xhi, w1hi));
      }
    }
    const float ws0 = w.scales[o];
    const float ws1 = w.scales[o + 1];
    for (int b = 0; b < NB; ++b) {
      int32_t s0 = vaddvq_s32(a0[b]);
      int32_t s1 = vaddvq_s32(a1[b]);
      const int8_t* xb = xq[b];
      for (uint32_t t = i; t < in_dim; ++t) {
        const int32_t xv = static_cast<int32_t>(xb[t]);
        s0 += xv * static_cast<int32_t>(w0[t]);
        s1 += xv * static_cast<int32_t>(w1[t]);
      }
      const float xs = x_scales[b];
      y[b][o] = static_cast<float>(s0) * (xs * ws0);
      y[b][o + 1] = static_cast<float>(s1) * (xs * ws1);
    }
  }
  for (; o < out_end; ++o) {
    const int8_t* wo = w.data + static_cast<size_t>(o) * in_dim;
    int32x4_t acc[NB];
    for (int b = 0; b < NB; ++b) acc[b] = vdupq_n_s32(0);
    uint32_t i = 0;
    for (; i + 15 < in_dim; i += 16) {
      const int8x16_t vw = vld1q_s8(wo + i);
      const int8x8_t wlo = vget_low_s8(vw);
      const int8x8_t whi = vget_high_s8(vw);
      for (int b = 0; b < NB; ++b) {
        const int8x16_t vx = vld1q_s8(xq[b] + i);
        acc[b] = vpadalq_s16(acc[b], vmull_s8(vget_low_s8(vx), wlo));
        acc[b] = vpadalq_s16(acc[b], vmull_s8(vget_high_s8(vx), whi));
      }
    }
    const float ws = w.scales[o];
    for (int b = 0; b < NB; ++b) {
      int32_t s = vaddvq_s32(acc[b]);
      const int8_t* xb = xq[b];
      for (uint32_t t = i; t < in_dim; ++t) {
        s += static_cast<int32_t>(xb[t]) * static_cast<int32_t>(wo[t]);
      }
      y[b][o] = static_cast<float>(s) * (x_scales[b] * ws);
    }
  }
}
#if WANWEN_HAS_I8MM_KERNEL
// Runtime-dispatched ARMv8.6-a I8MM (SMMLA) batched kernel: computes 2x2 int32 output tiles
// per 8-element K slice via vmmlaq_s32 (never executed unless HWCAP2_I8MM is set).
template <int NB>
__attribute__((target("i8mm,dotprod")))
static void matmatQ8I8mmT(const Q8Tensor& w,
                          const int8_t* const* xq,
                          const float* x_scales,
                          float* const* y,
                          uint32_t out_begin,
                          uint32_t out_end) {
  static_assert(NB >= 2, "matmatQ8I8mmT requires NB >= 2");
  constexpr int kPairs = NB / 2;
  constexpr bool kHasOdd = (NB & 1) != 0;
  const uint32_t in_dim = w.in_dim;
  const uint32_t k_vec = in_dim & ~15u;
  // Pre-pack paired input vectors into 2x8 tiles once per call (eliminates 6 vzip/iter in inner loop).
  alignas(16) int8_t xp_stack[kPairs * 2 * 2048];
  std::vector<int8_t> xp_heap;
  int8_t* xp_base = xp_stack;
  if (k_vec > 2048) {
    xp_heap.resize(static_cast<size_t>(kPairs) * 2 * k_vec);
    xp_base = xp_heap.data();
  }
  const size_t pair_stride = static_cast<size_t>(k_vec) * 2;
  if (out_begin + 1 < out_end) {
    for (int p = 0; p < kPairs; ++p) {
      int8_t* dst = xp_base + static_cast<size_t>(p) * pair_stride;
      const int8_t* x0 = xq[2 * p];
      const int8_t* x1 = xq[2 * p + 1];
      for (uint32_t i = 0; i < k_vec; i += 16) {
        const int64x2_t rx0 = vreinterpretq_s64_s8(vld1q_s8(x0 + i));
        const int64x2_t rx1 = vreinterpretq_s64_s8(vld1q_s8(x1 + i));
        vst1q_s8(dst + static_cast<size_t>(i) * 2, vreinterpretq_s8_s64(vzip1q_s64(rx0, rx1)));
        vst1q_s8(dst + static_cast<size_t>(i) * 2 + 16, vreinterpretq_s8_s64(vzip2q_s64(rx0, rx1)));
      }
    }
  }
  uint32_t o = out_begin;
  for (; o + 1 < out_end; o += 2) {
    const int8_t* w0 = w.data + static_cast<size_t>(o) * in_dim;
    const int8_t* w1 = w0 + in_dim;
    int32x4_t acc[kPairs];
    for (int p = 0; p < kPairs; ++p) acc[p] = vdupq_n_s32(0);
    [[maybe_unused]] int32x4_t odd0 = vdupq_n_s32(0);
    [[maybe_unused]] int32x4_t odd1 = vdupq_n_s32(0);
    uint32_t i = 0;
    for (; i < k_vec; i += 16) {
      const int8x16_t vw0_raw = vld1q_s8(w0 + i);
      const int8x16_t vw1_raw = vld1q_s8(w1 + i);
      const int64x2_t rw0 = vreinterpretq_s64_s8(vw0_raw);
      const int64x2_t rw1 = vreinterpretq_s64_s8(vw1_raw);
      const int8x16_t vw_lo = vreinterpretq_s8_s64(vzip1q_s64(rw0, rw1));
      const int8x16_t vw_hi = vreinterpretq_s8_s64(vzip2q_s64(rw0, rw1));
      for (int p = 0; p < kPairs; ++p) {
        const int8_t* xp = xp_base + static_cast<size_t>(p) * pair_stride + static_cast<size_t>(i) * 2;
        acc[p] = vmmlaq_s32(acc[p], vw_lo, vld1q_s8(xp));
        acc[p] = vmmlaq_s32(acc[p], vw_hi, vld1q_s8(xp + 16));
      }
      if constexpr (kHasOdd) {
        const int8x16_t vx_last = vld1q_s8(xq[NB - 1] + i);
        odd0 = vdotq_s32(odd0, vx_last, vw0_raw);
        odd1 = vdotq_s32(odd1, vx_last, vw1_raw);
      }
    }
    const float ws0 = w.scales[o];
    const float ws1 = w.scales[o + 1];
    for (int p = 0; p < kPairs; ++p) {
      int32_t s0_0 = vgetq_lane_s32(acc[p], 0);
      int32_t s0_1 = vgetq_lane_s32(acc[p], 1);
      int32_t s1_0 = vgetq_lane_s32(acc[p], 2);
      int32_t s1_1 = vgetq_lane_s32(acc[p], 3);
      const int b0 = 2 * p;
      const int b1 = 2 * p + 1;
      const int8_t* xb0 = xq[b0];
      const int8_t* xb1 = xq[b1];
      for (uint32_t t = i; t < in_dim; ++t) {
        const int32_t w0v = static_cast<int32_t>(w0[t]);
        const int32_t w1v = static_cast<int32_t>(w1[t]);
        const int32_t x0v = static_cast<int32_t>(xb0[t]);
        const int32_t x1v = static_cast<int32_t>(xb1[t]);
        s0_0 += x0v * w0v;
        s0_1 += x1v * w0v;
        s1_0 += x0v * w1v;
        s1_1 += x1v * w1v;
      }
      const float xs0 = x_scales[b0];
      const float xs1 = x_scales[b1];
      y[b0][o] = static_cast<float>(s0_0) * (xs0 * ws0);
      y[b0][o + 1] = static_cast<float>(s1_0) * (xs0 * ws1);
      y[b1][o] = static_cast<float>(s0_1) * (xs1 * ws0);
      y[b1][o + 1] = static_cast<float>(s1_1) * (xs1 * ws1);
    }
    if constexpr (kHasOdd) {
      int32_t s0 = vaddvq_s32(odd0);
      int32_t s1 = vaddvq_s32(odd1);
      const int8_t* xb = xq[NB - 1];
      for (uint32_t t = i; t < in_dim; ++t) {
        const int32_t xv = static_cast<int32_t>(xb[t]);
        s0 += xv * static_cast<int32_t>(w0[t]);
        s1 += xv * static_cast<int32_t>(w1[t]);
      }
      const float xs = x_scales[NB - 1];
      y[NB - 1][o] = static_cast<float>(s0) * (xs * ws0);
      y[NB - 1][o + 1] = static_cast<float>(s1) * (xs * ws1);
    }
  }
  for (; o < out_end; ++o) {
    const int8_t* wo = w.data + static_cast<size_t>(o) * in_dim;
    int32x4_t acc_r[NB];
    for (int b = 0; b < NB; ++b) acc_r[b] = vdupq_n_s32(0);
    uint32_t i = 0;
    for (; i + 15 < in_dim; i += 16) {
      const int8x16_t vw = vld1q_s8(wo + i);
      for (int b = 0; b < NB; ++b) {
        acc_r[b] = vdotq_s32(acc_r[b], vld1q_s8(xq[b] + i), vw);
      }
    }
    const float ws = w.scales[o];
    for (int b = 0; b < NB; ++b) {
      int32_t s = vaddvq_s32(acc_r[b]);
      const int8_t* xb = xq[b];
      for (uint32_t t = i; t < in_dim; ++t) {
        s += static_cast<int32_t>(xb[t]) * static_cast<int32_t>(wo[t]);
      }
      y[b][o] = static_cast<float>(s) * (x_scales[b] * ws);
    }
  }
}
#endif
#endif

inline void matvecQ8Range(const Q8Tensor& w,
                          const int8_t* xq,
                          float x_scale,
                          float* y,
                          uint32_t out_begin,
                          uint32_t out_end,
                          bool use_dotprod) {
#if defined(__aarch64__) && defined(__linux__)
  if (use_dotprod) {
    matvecQ8DotProd(w, xq, x_scale, y, out_begin, out_end);
  } else {
    matvecQ8NeonFallback(w, xq, x_scale, y, out_begin, out_end);
  }
#else
  (void)use_dotprod;
  const uint32_t in_dim = w.in_dim;
  for (uint32_t o = out_begin; o < out_end; ++o) {
    const int8_t* wo = w.data + static_cast<size_t>(o) * in_dim;
    y[o] = static_cast<float>(dotI8Scalar(xq, wo, in_dim)) * (x_scale * w.scales[o]);
  }
#endif
}

template <int NB>
inline void dispatchMatmatQ8Fixed(const Q8Tensor& w,
                                  const int8_t* const* xq,
                                  const float* x_scales,
                                  float* const* y,
                                  uint32_t out_begin,
                                  uint32_t out_end,
                                  bool use_dotprod,
                                  bool use_i8mm) {
#if defined(__aarch64__) && defined(__linux__)
#if WANWEN_HAS_I8MM_KERNEL
  if (use_i8mm) {
    matmatQ8I8mmT<NB>(w, xq, x_scales, y, out_begin, out_end);
    return;
  }
#else
  (void)use_i8mm;
#endif
  if (use_dotprod) {
    matmatQ8DotProdT<NB>(w, xq, x_scales, y, out_begin, out_end);
  } else {
    matmatQ8NeonFallbackT<NB>(w, xq, x_scales, y, out_begin, out_end);
  }
#else
  (void)use_dotprod;
  (void)use_i8mm;
  const uint32_t in_dim = w.in_dim;
  for (uint32_t o = out_begin; o < out_end; ++o) {
    const int8_t* wo = w.data + static_cast<size_t>(o) * in_dim;
    const float ws = w.scales[o];
    for (int b = 0; b < NB; ++b) {
      y[b][o] = static_cast<float>(dotI8Scalar(xq[b], wo, in_dim)) * (x_scales[b] * ws);
    }
  }
#endif
}

// Batched INT8 matrix-vector multiply over output rows [out_begin, out_end).
inline void matmatQ8Range(const Q8Tensor& w,
                          const int8_t* const* xq,
                          const float* x_scales,
                          float* const* y,
                          int batch_size,
                          uint32_t out_begin,
                          uint32_t out_end,
                          bool use_dotprod,
                          bool use_i8mm) {
  if (batch_size <= 0 || out_begin >= out_end) return;
  int off = 0;
  while (off < batch_size) {
    const int rem = batch_size - off;
    if (rem >= 6) {
      dispatchMatmatQ8Fixed<6>(w, xq + off, x_scales + off, y + off, out_begin, out_end, use_dotprod, use_i8mm);
      off += 6;
    } else if (rem == 5) {
      dispatchMatmatQ8Fixed<5>(w, xq + off, x_scales + off, y + off, out_begin, out_end, use_dotprod, use_i8mm);
      off += 5;
    } else if (rem == 4) {
      dispatchMatmatQ8Fixed<4>(w, xq + off, x_scales + off, y + off, out_begin, out_end, use_dotprod, use_i8mm);
      off += 4;
    } else if (rem == 3) {
      dispatchMatmatQ8Fixed<3>(w, xq + off, x_scales + off, y + off, out_begin, out_end, use_dotprod, use_i8mm);
      off += 3;
    } else if (rem == 2) {
      dispatchMatmatQ8Fixed<2>(w, xq + off, x_scales + off, y + off, out_begin, out_end, use_dotprod, use_i8mm);
      off += 2;
    } else {
      matvecQ8Range(w, xq[off], x_scales[off], y[off], out_begin, out_end, use_dotprod);
      off += 1;
    }
  }
}

inline void rmsNorm(const float* x, const float* w, float* out, uint32_t n, float eps) {
  float ss = 0.0f;
  for (uint32_t i = 0; i < n; ++i) {
    ss += x[i] * x[i];
  }
  const float inv = 1.0f / std::sqrt(ss / static_cast<float>(n) + eps);
  for (uint32_t i = 0; i < n; ++i) {
    out[i] = x[i] * inv * w[i];
  }
}

inline void applyRopeInPlace(float* vec,
                             uint32_t n_heads,
                             uint32_t head_dim,
                             const float* cos_row,
                             const float* sin_row) {
  const uint32_t half = head_dim / 2;
  for (uint32_t h = 0; h < n_heads; ++h) {
    float* p = vec + static_cast<size_t>(h) * head_dim;
    for (uint32_t j = 0; j < half; ++j) {
      const float x1 = p[2 * j];
      const float x2 = p[2 * j + 1];
      const float c = cos_row[j];
      const float s = sin_row[j];
      p[2 * j] = x1 * c - x2 * s;
      p[2 * j + 1] = x1 * s + x2 * c;
    }
  }
}

inline float silu(float x) {
  return x / (1.0f + std::exp(-x));
}

}  // namespace

// Lightweight persistent thread pool (2..4 threads) for row-parallel Q8 GEMV/GEMM.
// Zero per-call heap allocations; caller participates as slice 0.
struct CharLm::ThreadPool {
  using TaskFn = void (*)(uint32_t begin, uint32_t end, void* ctx);

  explicit ThreadPool(int total_threads) : total_threads_(std::max(1, total_threads)) {
    const int num_workers = total_threads_ - 1;
    workers_.reserve(static_cast<size_t>(num_workers));
    for (int w = 0; w < num_workers; ++w) {
      workers_.emplace_back([this, w]() { workerLoop(w + 1); });
    }
  }

  ~ThreadPool() {
    {
      std::lock_guard<std::mutex> lk(mu_);
      stop_.store(true, std::memory_order_seq_cst);
    }
    cv_start_.notify_all();
    for (auto& t : workers_) {
      if (t.joinable()) t.join();
    }
  }

  int numThreads() const { return total_threads_; }

  void parallelFor(uint32_t total, uint32_t align, TaskFn fn, void* ctx) {
    if (total == 0) return;
    if (total_threads_ <= 1 || total <= align) {
      fn(0, total, ctx);
      return;
    }
    const uint32_t n_threads = static_cast<uint32_t>(total_threads_);
    uint32_t chunk = (total + n_threads - 1) / n_threads;
    if (align > 1) {
      chunk = ((chunk + align - 1) / align) * align;
    }
    if (chunk >= total) {
      fn(0, total, ctx);
      return;
    }
    uint32_t active_threads = (total + chunk - 1) / chunk;
    if (active_threads > n_threads) active_threads = n_threads;

    cur_fn_ = fn;
    cur_ctx_ = ctx;
    cur_total_ = total;
    cur_chunk_ = chunk;
    cur_active_ = active_threads;
    remaining_workers_.store(static_cast<int>(active_threads) - 1, std::memory_order_release);
    generation_.fetch_add(1, std::memory_order_seq_cst);
    if (sleeping_workers_.load(std::memory_order_seq_cst) > 0) {
      std::lock_guard<std::mutex> lk(mu_);
      cv_start_.notify_all();
    }

    const uint32_t end0 = std::min(chunk, total);
    fn(0, end0, ctx);

    for (int spin = 0; spin < kSpinIters; ++spin) {
      if (remaining_workers_.load(std::memory_order_acquire) == 0) return;
      cpuRelax();
    }
    std::unique_lock<std::mutex> lk(mu_);
    caller_sleeping_.store(true, std::memory_order_seq_cst);
    cv_done_.wait(lk, [this]() { return remaining_workers_.load(std::memory_order_seq_cst) == 0; });
    caller_sleeping_.store(false, std::memory_order_relaxed);
  }

 private:
  static constexpr int kSpinIters = 8000;

  static inline void cpuRelax() {
#if defined(__aarch64__)
    asm volatile("yield" ::: "memory");
#elif defined(__x86_64__) || defined(__i386__)
    asm volatile("pause" ::: "memory");
#else
    std::this_thread::yield();
#endif
  }

  void workerLoop(int tid) {
    uint64_t seen_gen = 0;
    while (true) {
      uint64_t cur_gen = generation_.load(std::memory_order_acquire);
      if (cur_gen == seen_gen && !stop_.load(std::memory_order_acquire)) {
        for (int spin = 0; spin < kSpinIters; ++spin) {
          cur_gen = generation_.load(std::memory_order_acquire);
          if (cur_gen != seen_gen || stop_.load(std::memory_order_acquire)) break;
          cpuRelax();
        }
      }
      if (cur_gen == seen_gen && !stop_.load(std::memory_order_acquire)) {
        std::unique_lock<std::mutex> lk(mu_);
        sleeping_workers_.fetch_add(1, std::memory_order_seq_cst);
        cv_start_.wait(lk, [this, seen_gen]() {
          return stop_.load(std::memory_order_seq_cst) ||
                 generation_.load(std::memory_order_seq_cst) != seen_gen;
        });
        sleeping_workers_.fetch_sub(1, std::memory_order_relaxed);
        cur_gen = generation_.load(std::memory_order_acquire);
      }
      if (stop_.load(std::memory_order_acquire)) return;
      seen_gen = cur_gen;
      if (static_cast<uint32_t>(tid) < cur_active_) {
        const uint32_t begin = static_cast<uint32_t>(tid) * cur_chunk_;
        const uint32_t end = std::min(begin + cur_chunk_, cur_total_);
        if (begin < end) {
          cur_fn_(begin, end, cur_ctx_);
        }
        if (remaining_workers_.fetch_sub(1, std::memory_order_seq_cst) == 1) {
          if (caller_sleeping_.load(std::memory_order_seq_cst)) {
            std::lock_guard<std::mutex> lk(mu_);
            cv_done_.notify_one();
          }
        }
      }
    }
  }

  int total_threads_ = 1;
  std::vector<std::thread> workers_;
  std::mutex mu_;
  std::condition_variable cv_start_;
  std::condition_variable cv_done_;
  std::atomic<bool> stop_{false};
  std::atomic<uint64_t> generation_{0};
  std::atomic<int> sleeping_workers_{0};
  std::atomic<int> remaining_workers_{0};
  std::atomic<bool> caller_sleeping_{false};
  TaskFn cur_fn_ = nullptr;
  void* cur_ctx_ = nullptr;
  uint32_t cur_total_ = 0;
  uint32_t cur_chunk_ = 0;
  uint32_t cur_active_ = 0;
};

void CharLm::matvecQ8(const Q8Tensor& w,
                      const int8_t* xq,
                      float x_scale,
                      float* y) const {
  const bool has_simd = has_dotprod_ || has_i8mm_;
  const uint64_t macs = static_cast<uint64_t>(w.out_dim) * static_cast<uint64_t>(w.in_dim);
  const bool should_parallel =
      pool_ && pool_->numThreads() > 1 &&
      (has_simd ? (macs >= 4000000ULL) : (w.out_dim >= 1024));
  if (!should_parallel) {
    matvecQ8Range(w, xq, x_scale, y, 0, w.out_dim, has_dotprod_);
    return;
  }
  struct Ctx {
    const Q8Tensor* w;
    const int8_t* xq;
    float x_scale;
    float* y;
    bool use_dotprod;
  } ctx{&w, xq, x_scale, y, has_dotprod_};
  pool_->parallelFor(
      w.out_dim,
      4,
      [](uint32_t begin, uint32_t end, void* raw) {
        const auto* c = static_cast<const Ctx*>(raw);
        matvecQ8Range(*c->w, c->xq, c->x_scale, c->y, begin, end, c->use_dotprod);
      },
      &ctx);
}

void CharLm::matmatQ8(const Q8Tensor& w,
                      const int8_t* const* xq,
                      const float* x_scales,
                      float* const* y,
                      int batch_size) const {
  if (batch_size <= 0) return;
  if (batch_size == 1) {
    matvecQ8(w, xq[0], x_scales[0], y[0]);
    return;
  }
  const bool has_simd = has_dotprod_ || has_i8mm_;
  const uint64_t macs =
      static_cast<uint64_t>(w.out_dim) * static_cast<uint64_t>(w.in_dim) * static_cast<uint64_t>(batch_size);
  const bool should_parallel =
      pool_ && pool_->numThreads() > 1 &&
      (has_simd ? (macs >= 4000000ULL)
                : (w.out_dim >= 1024 ||
                   static_cast<uint64_t>(w.out_dim) * static_cast<uint64_t>(batch_size) >= 2048));
  if (!should_parallel) {
    matmatQ8Range(w, xq, x_scales, y, batch_size, 0, w.out_dim, has_dotprod_, has_i8mm_);
    return;
  }
  struct Ctx {
    const Q8Tensor* w;
    const int8_t* const* xq;
    const float* x_scales;
    float* const* y;
    int batch_size;
    bool use_dotprod;
    bool use_i8mm;
  } ctx{&w, xq, x_scales, y, batch_size, has_dotprod_, has_i8mm_};
  pool_->parallelFor(
      w.out_dim,
      2,
      [](uint32_t begin, uint32_t end, void* raw) {
        const auto* c = static_cast<const Ctx*>(raw);
        matmatQ8Range(*c->w, c->xq, c->x_scales, c->y, c->batch_size, begin, end, c->use_dotprod, c->use_i8mm);
      },
      &ctx);
}

CharLm::CharLm() = default;

CharLm::~CharLm() {
  close();
}

void CharLm::close() {
  if (mmap_base_ && mmap_base_ != MAP_FAILED) {
    munmap(mmap_base_, mmap_len_);
  }
  mmap_base_ = nullptr;
  mmap_len_ = 0;
  data_base_ = nullptr;
  data_len_ = 0;
  if (mmap_fd_ >= 0) {
    ::close(mmap_fd_);
    mmap_fd_ = -1;
  }
  cp_to_id_.clear();
  id_to_utf8_.clear();
  id_is_han_.clear();
  layers_.clear();
  rope_cos_.clear();
  rope_sin_.clear();
  sc_k_cache_.clear();
  sc_v_cache_.clear();
  sc_x_.clear();
  sc_xn_.clear();
  sc_qkv_.clear();
  sc_attn_.clear();
  sc_w12_.clear();
  sc_ff_.clear();
  sc_h_.clear();
  sc_xq_.clear();
  sc_logits_.clear();
  sc_fork_logits_.clear();
  sc_first_logits_.clear();
  sc_scores_.clear();
  sc_beam_k_.clear();
  sc_beam_v_.clear();
  sc_beam_k_next_.clear();
  sc_beam_v_next_.clear();
  sc_bx_.clear();
  sc_bxn_.clear();
  sc_bqkv_.clear();
  sc_battn_.clear();
  sc_bw12_.clear();
  sc_bff_.clear();
  sc_bh_.clear();
  sc_bxq_.clear();
  sc_blogits_.clear();
  sc_rank_k_.clear();
  sc_rank_v_.clear();
  sc_rank1_k_.clear();
  sc_rank1_v_.clear();
  cached_prefix_ids_.clear();
  cached_prefix_logits_.clear();
  cached_prefix_lse_ = 0.0f;
  cached_prefix_head_valid_ = false;
  id_is_stop_punct_.clear();
  id_is_comma_.clear();
  emb_scales_ = nullptr;
  emb_q8_ = nullptr;
  emb_f16_ = nullptr;
  emb_f32_ = nullptr;
  ln_f_ = nullptr;
  pool_.reset();
  num_threads_ = 1;
  has_dotprod_ = false;
  has_i8mm_ = false;
  loaded_.store(false, std::memory_order_release);
}

bool CharLm::loadFile(const std::string& path) {
  close();
  const int fd = ::open(path.c_str(), O_RDONLY);
  if (fd < 0) return false;
  struct stat st{};
  if (fstat(fd, &st) != 0 || st.st_size < static_cast<off_t>(sizeof(WlmHeader))) {
    ::close(fd);
    return false;
  }
  mmap_fd_ = fd;
  mmap_len_ = static_cast<size_t>(st.st_size);
  void* ptr = mmap(nullptr, mmap_len_, PROT_READ, MAP_PRIVATE, fd, 0);
  if (ptr == MAP_FAILED) {
    close();
    return false;
  }
  mmap_base_ = static_cast<uint8_t*>(ptr);
  data_base_ = mmap_base_;
  data_len_ = mmap_len_;
  if (!parseMapped(data_base_, data_len_)) {
    close();
    return false;
  }
#if defined(MADV_WILLNEED)
  if (mmap_base_ && mmap_len_ > 0) {
    (void)::madvise(mmap_base_, mmap_len_, MADV_WILLNEED);
  }
#endif
  return true;
}

bool CharLm::loadFd(int fd, int64_t offset, int64_t length) {
  close();
  if (fd < 0 || offset < 0 || length < static_cast<int64_t>(sizeof(WlmHeader))) {
    return false;
  }
  const int dup_fd = dup(fd);
  if (dup_fd < 0) return false;
  const long page_sz = sysconf(_SC_PAGESIZE);
  const int64_t align = page_sz > 0 ? page_sz : 4096;
  const int64_t map_off = (offset / align) * align;
  const int64_t delta = offset - map_off;
  const size_t map_len = static_cast<size_t>(length + delta);
  void* ptr = mmap(nullptr, map_len, PROT_READ, MAP_PRIVATE, dup_fd, static_cast<off_t>(map_off));
  if (ptr == MAP_FAILED) {
    ::close(dup_fd);
    return false;
  }
  mmap_fd_ = dup_fd;
  mmap_base_ = static_cast<uint8_t*>(ptr);
  mmap_len_ = map_len;
  data_base_ = mmap_base_ + delta;
  data_len_ = static_cast<size_t>(length);
  if (!parseMapped(data_base_, data_len_)) {
    close();
    return false;
  }
#if defined(MADV_WILLNEED)
  if (mmap_base_ && mmap_len_ > 0) {
    (void)::madvise(mmap_base_, mmap_len_, MADV_WILLNEED);
  }
#endif
  return true;
}

bool CharLm::parseMapped(const uint8_t* base, size_t size) {
  if (!base || size < sizeof(WlmHeader)) return false;
  std::memcpy(&header_, base, sizeof(WlmHeader));
  if (std::memcmp(header_.magic, "WLM\0\x01\0\0\0", 8) != 0) return false;
  if (header_.vocab_size == 0 || header_.d_model == 0 || header_.n_layers == 0 ||
      header_.n_heads == 0 || header_.d_ff == 0 || header_.max_seq_len == 0) {
    return false;
  }
  if (header_.d_model % header_.n_heads != 0) return false;
  const uint32_t head_dim = header_.d_model / header_.n_heads;
  if (head_dim % 2 != 0) return false;
  if (header_.quant_type != 0 || header_.emb_dtype > 2) return false;

  size_t off = sizeof(WlmHeader);
  if (off + header_.vocab_byte_len > size) return false;
  const size_t vocab_end = off + header_.vocab_byte_len;
  cp_to_id_.clear();
  cp_to_id_.reserve(header_.vocab_size);
  id_to_utf8_.assign(header_.vocab_size, std::string());
  id_is_han_.assign(header_.vocab_size, 0);
  id_is_stop_punct_.assign(header_.vocab_size, 0);
  id_is_comma_.assign(header_.vocab_size, 0);
  for (uint32_t id = 0; id < header_.vocab_size; ++id) {
    if (off + 2 > vocab_end) return false;
    uint16_t blen = 0;
    std::memcpy(&blen, base + off, 2);
    off += 2;
    if (off + blen > vocab_end) return false;
    if (id >= 4 && blen > 0) {
      std::string tok(reinterpret_cast<const char*>(base + off), blen);
      size_t p = 0;
      const uint32_t cp = nextCodepoint(tok, p);
      if (p == tok.size()) {
        cp_to_id_[cp] = static_cast<int32_t>(id);
        id_to_utf8_[id] = std::move(tok);
        if (cp >= 0x4E00u && cp <= 0x9FFFu) {
          id_is_han_[id] = 1;
        } else if (cp == 0x3002u || cp == 0xFF01u || cp == 0xFF1Fu ||
                   cp == 0x0021u || cp == 0x003Fu || cp == 0xFF1Bu || cp == 0x2026u) {
          id_is_stop_punct_[id] = 1;
        } else if (cp == 0xFF0Cu || cp == 0x002Cu) {
          id_is_comma_[id] = 1;
        }
      }
    }
    off += blen;
  }
  if (off != vocab_end) return false;
  off = alignUp(off, 16);

  auto takeBytes = [&](size_t n) -> const uint8_t* {
    off = alignUp(off, 16);
    if (off + n > size) return nullptr;
    const uint8_t* ptr = base + off;
    off += n;
    return ptr;
  };
  auto takeF32 = [&](size_t n) -> const float* {
    return reinterpret_cast<const float*>(takeBytes(n * sizeof(float)));
  };
  auto takeQ8 = [&](uint32_t out_dim, uint32_t in_dim, Q8Tensor& out) -> bool {
    const float* sc = takeF32(out_dim);
    if (!sc) return false;
    const uint8_t* d = takeBytes(static_cast<size_t>(out_dim) * in_dim);
    if (!d) return false;
    out.scales = sc;
    out.data = reinterpret_cast<const int8_t*>(d);
    out.out_dim = out_dim;
    out.in_dim = in_dim;
    return true;
  };

  if (header_.emb_dtype == 0) {
    Q8Tensor emb_q;
    if (!takeQ8(header_.vocab_size, header_.d_model, emb_q)) return false;
    emb_scales_ = emb_q.scales;
    emb_q8_ = emb_q.data;
  } else if (header_.emb_dtype == 1) {
    const uint8_t* d = takeBytes(static_cast<size_t>(header_.vocab_size) * header_.d_model * sizeof(uint16_t));
    if (!d) return false;
    emb_f16_ = reinterpret_cast<const uint16_t*>(d);
  } else {
    emb_f32_ = takeF32(static_cast<size_t>(header_.vocab_size) * header_.d_model);
    if (!emb_f32_) return false;
  }

  layers_.resize(header_.n_layers);
  for (uint32_t l = 0; l < header_.n_layers; ++l) {
    auto& lw = layers_[l];
    lw.ln1 = takeF32(header_.d_model);
    if (!lw.ln1) return false;
    if (!takeQ8(3 * header_.d_model, header_.d_model, lw.qkv)) return false;
    if (!takeQ8(header_.d_model, header_.d_model, lw.proj)) return false;
    lw.ln2 = takeF32(header_.d_model);
    if (!lw.ln2) return false;
    if (!takeQ8(2 * header_.d_ff, header_.d_model, lw.w12)) return false;
    if (!takeQ8(header_.d_model, header_.d_ff, lw.w3)) return false;
  }
  ln_f_ = takeF32(header_.d_model);
  if (!ln_f_) return false;

  has_dotprod_ = detectDotProd();
  has_i8mm_ = detectI8mm();
  num_threads_ = chooseThreadCount();
  pool_ = (num_threads_ > 1) ? std::make_unique<ThreadPool>(num_threads_) : nullptr;
  initTables();
  loaded_.store(true, std::memory_order_release);
  return true;
}

void CharLm::initTables() {
  const uint32_t head_dim = header_.d_model / header_.n_heads;
  const uint32_t half = head_dim / 2;
  rope_cos_.resize(static_cast<size_t>(header_.max_seq_len) * half);
  rope_sin_.resize(static_cast<size_t>(header_.max_seq_len) * half);
  for (uint32_t pos = 0; pos < header_.max_seq_len; ++pos) {
    for (uint32_t j = 0; j < half; ++j) {
      const float inv_freq = 1.0f / std::pow(header_.rope_base, static_cast<float>(2 * j) / static_cast<float>(head_dim));
      const float angle = static_cast<float>(pos) * inv_freq;
      rope_cos_[static_cast<size_t>(pos) * half + j] = std::cos(angle);
      rope_sin_[static_cast<size_t>(pos) * half + j] = std::sin(angle);
    }
  }
}

std::vector<int32_t> CharLm::encodeUtf8(const std::string& utf8) const {
  std::vector<int32_t> ids;
  ids.reserve(std::min<size_t>(utf8.size() + 2, header_.max_seq_len));
  ids.push_back(static_cast<int32_t>(header_.bos_id));
  const size_t max_chars = header_.max_seq_len > 2 ? (header_.max_seq_len - 2) : 0;
  size_t i = 0;
  size_t chars = 0;
  while (i < utf8.size() && chars < max_chars) {
    const uint32_t cp = nextCodepoint(utf8, i);
    const auto it = cp_to_id_.find(cp);
    ids.push_back(it != cp_to_id_.end() ? it->second : static_cast<int32_t>(header_.unk_id));
    ++chars;
  }
  ids.push_back(static_cast<int32_t>(header_.eos_id));
  return ids;
}

void CharLm::runTokenStep(int32_t tok_id,
                          uint32_t pos,
                          std::vector<float>& k_cache,
                          std::vector<float>& v_cache,
                          float* out_h,
                          std::vector<float>& x,
                          std::vector<float>& xn,
                          std::vector<float>& qkv,
                          std::vector<float>& attn,
                          std::vector<float>& w12,
                          std::vector<float>& ff,
                          std::vector<int8_t>& xq,
                          std::vector<float>& scores) const {
  const uint32_t C = header_.d_model;
  const uint32_t H = header_.n_heads;
  const uint32_t D = C / H;
  const uint32_t half = D / 2;
  const uint32_t T_max = header_.max_seq_len;
  const uint32_t FF = header_.d_ff;

  // 1. Token embedding lookup
  if (tok_id < 0 || static_cast<uint32_t>(tok_id) >= header_.vocab_size) {
    tok_id = static_cast<int32_t>(header_.unk_id);
  }
  const size_t row_off = static_cast<size_t>(tok_id) * C;
  if (header_.emb_dtype == 0) {
    const float sc = emb_scales_[tok_id];
    const int8_t* src = emb_q8_ + row_off;
    for (uint32_t i = 0; i < C; ++i) x[i] = static_cast<float>(src[i]) * sc;
  } else if (header_.emb_dtype == 1) {
    const uint16_t* src = emb_f16_ + row_off;
    for (uint32_t i = 0; i < C; ++i) x[i] = fp16ToFp32(src[i]);
  } else {
    std::memcpy(x.data(), emb_f32_ + row_off, C * sizeof(float));
  }

  const float* cos_row = rope_cos_.data() + static_cast<size_t>(pos) * half;
  const float* sin_row = rope_sin_.data() + static_cast<size_t>(pos) * half;
  const float attn_scale = 1.0f / std::sqrt(static_cast<float>(D));
  const size_t layer_kv_stride = static_cast<size_t>(T_max) * C;

  // 2. Transformer blocks
  for (uint32_t l = 0; l < header_.n_layers; ++l) {
    const auto& lw = layers_[l];
    rmsNorm(x.data(), lw.ln1, xn.data(), C, header_.rms_eps);
    const float xs1 = quantizeActInt8(xn.data(), xq.data(), C);
    matvecQ8(lw.qkv, xq.data(), xs1, qkv.data());

    float* q = qkv.data();
    float* k = qkv.data() + C;
    float* v = qkv.data() + 2 * C;
    applyRopeInPlace(q, H, D, cos_row, sin_row);
    applyRopeInPlace(k, H, D, cos_row, sin_row);

    float* kc_layer = k_cache.data() + static_cast<size_t>(l) * layer_kv_stride;
    float* vc_layer = v_cache.data() + static_cast<size_t>(l) * layer_kv_stride;
    std::memcpy(kc_layer + static_cast<size_t>(pos) * C, k, C * sizeof(float));
    std::memcpy(vc_layer + static_cast<size_t>(pos) * C, v, C * sizeof(float));

    // Causal multi-head attention (current query pos attending to 0..pos)
    for (uint32_t h = 0; h < H; ++h) {
      const float* qh = q + static_cast<size_t>(h) * D;
      float* ah = attn.data() + static_cast<size_t>(h) * D;
      float max_s = -std::numeric_limits<float>::infinity();
      for (uint32_t t = 0; t <= pos; ++t) {
        const float* kh = kc_layer + static_cast<size_t>(t) * C + static_cast<size_t>(h) * D;
        float dot = 0.0f;
        for (uint32_t d = 0; d < D; ++d) dot += qh[d] * kh[d];
        const float s = dot * attn_scale;
        scores[t] = s;
        if (s > max_s) max_s = s;
      }
      float sum_e = 0.0f;
      for (uint32_t t = 0; t <= pos; ++t) {
        const float e = std::exp(scores[t] - max_s);
        scores[t] = e;
        sum_e += e;
      }
      const float inv_e = 1.0f / sum_e;
      std::memset(ah, 0, D * sizeof(float));
      for (uint32_t t = 0; t <= pos; ++t) {
        const float p = scores[t] * inv_e;
        const float* vh = vc_layer + static_cast<size_t>(t) * C + static_cast<size_t>(h) * D;
        for (uint32_t d = 0; d < D; ++d) ah[d] += p * vh[d];
      }
    }

    const float xs2 = quantizeActInt8(attn.data(), xq.data(), C);
    matvecQ8(lw.proj, xq.data(), xs2, xn.data());
    for (uint32_t i = 0; i < C; ++i) x[i] += xn[i];

    // SwiGLU FFN
    rmsNorm(x.data(), lw.ln2, xn.data(), C, header_.rms_eps);
    const float xs3 = quantizeActInt8(xn.data(), xq.data(), C);
    matvecQ8(lw.w12, xq.data(), xs3, w12.data());
    for (uint32_t i = 0; i < FF; ++i) {
      ff[i] = silu(w12[i]) * w12[FF + i];
    }
    const float xs4 = quantizeActInt8(ff.data(), xq.data(), FF);
    matvecQ8(lw.w3, xq.data(), xs4, xn.data());
    for (uint32_t i = 0; i < C; ++i) x[i] += xn[i];
  }

  rmsNorm(x.data(), ln_f_, out_h, C, header_.rms_eps);
}

bool CharLm::runTokenStepBatch(const int32_t* tok_ids,
                               uint32_t pos,
                               uint32_t p_len,
                               size_t extra_count,
                               const std::vector<float>& k_cache,
                               const std::vector<float>& v_cache,
                               const float* const* extra_k_base,
                               const float* const* extra_v_base,
                               size_t extra_slots,
                               float* const* save_k_dst,
                               float* const* save_v_dst,
                               size_t save_layer_stride,
                               float* const* out_h,
                               int batch_size,
                               const std::atomic<uint64_t>* cancel_epoch,
                               uint64_t expected_epoch,
                               uint64_t deadline_us) const {
  if (batch_size <= 0 || batch_size > kMaxBatch) return false;
  if (batch_size == 1 && !extra_k_base && !save_k_dst) {
    return false;
  }
  const uint32_t C = header_.d_model;
  const uint32_t H = header_.n_heads;
  const uint32_t D = C / H;
  const uint32_t half = D / 2;
  const uint32_t T_max = header_.max_seq_len;
  const uint32_t FF = header_.d_ff;
  const size_t xq_stride = std::max(C, FF);

  if (sc_bx_.size() < static_cast<size_t>(kMaxBatch) * C) sc_bx_.resize(static_cast<size_t>(kMaxBatch) * C);
  if (sc_bxn_.size() < static_cast<size_t>(kMaxBatch) * C) sc_bxn_.resize(static_cast<size_t>(kMaxBatch) * C);
  if (sc_bqkv_.size() < static_cast<size_t>(kMaxBatch) * 3 * C) sc_bqkv_.resize(static_cast<size_t>(kMaxBatch) * 3 * C);
  if (sc_battn_.size() < static_cast<size_t>(kMaxBatch) * C) sc_battn_.resize(static_cast<size_t>(kMaxBatch) * C);
  if (sc_bw12_.size() < static_cast<size_t>(kMaxBatch) * 2 * FF) sc_bw12_.resize(static_cast<size_t>(kMaxBatch) * 2 * FF);
  if (sc_bff_.size() < static_cast<size_t>(kMaxBatch) * FF) sc_bff_.resize(static_cast<size_t>(kMaxBatch) * FF);
  if (sc_bxq_.size() < static_cast<size_t>(kMaxBatch) * xq_stride) sc_bxq_.resize(static_cast<size_t>(kMaxBatch) * xq_stride);
  if (sc_scores_.size() < T_max) sc_scores_.resize(T_max);

  auto aborted = [&]() -> bool {
    if (cancel_epoch && cancel_epoch->load(std::memory_order_relaxed) != expected_epoch) {
      return true;
    }
    return deadline_us && nowUs() >= deadline_us;
  };

  float* x_p[kMaxBatch];
  float* xn_p[kMaxBatch];
  float* qkv_p[kMaxBatch];
  float* attn_p[kMaxBatch];
  float* w12_p[kMaxBatch];
  float* ff_p[kMaxBatch];
  int8_t* xq_p[kMaxBatch];
  float xs[kMaxBatch];

  for (int b = 0; b < batch_size; ++b) {
    x_p[b] = sc_bx_.data() + static_cast<size_t>(b) * C;
    xn_p[b] = sc_bxn_.data() + static_cast<size_t>(b) * C;
    qkv_p[b] = sc_bqkv_.data() + static_cast<size_t>(b) * 3 * C;
    attn_p[b] = sc_battn_.data() + static_cast<size_t>(b) * C;
    w12_p[b] = sc_bw12_.data() + static_cast<size_t>(b) * 2 * FF;
    ff_p[b] = sc_bff_.data() + static_cast<size_t>(b) * FF;
    xq_p[b] = sc_bxq_.data() + static_cast<size_t>(b) * xq_stride;

    int32_t tok_id = tok_ids[b];
    if (tok_id < 0 || static_cast<uint32_t>(tok_id) >= header_.vocab_size) {
      tok_id = static_cast<int32_t>(header_.unk_id);
    }
    const size_t row_off = static_cast<size_t>(tok_id) * C;
    if (header_.emb_dtype == 0) {
      const float sc = emb_scales_[tok_id];
      const int8_t* src = emb_q8_ + row_off;
      for (uint32_t i = 0; i < C; ++i) x_p[b][i] = static_cast<float>(src[i]) * sc;
    } else if (header_.emb_dtype == 1) {
      const uint16_t* src = emb_f16_ + row_off;
      for (uint32_t i = 0; i < C; ++i) x_p[b][i] = fp16ToFp32(src[i]);
    } else {
      std::memcpy(x_p[b], emb_f32_ + row_off, C * sizeof(float));
    }
  }

  const float* cos_row = rope_cos_.data() + static_cast<size_t>(pos) * half;
  const float* sin_row = rope_sin_.data() + static_cast<size_t>(pos) * half;
  const float attn_scale = 1.0f / std::sqrt(static_cast<float>(D));
  const size_t layer_kv_stride = static_cast<size_t>(T_max) * C;

  for (uint32_t l = 0; l < header_.n_layers; ++l) {
    if (aborted()) return false;
    const auto& lw = layers_[l];
    for (int b = 0; b < batch_size; ++b) {
      rmsNorm(x_p[b], lw.ln1, xn_p[b], C, header_.rms_eps);
      xs[b] = quantizeActInt8(xn_p[b], xq_p[b], C);
    }
    matmatQ8(lw.qkv, xq_p, xs, qkv_p, batch_size);

    const float* kc_pref = k_cache.data() + static_cast<size_t>(l) * layer_kv_stride;
    const float* vc_pref = v_cache.data() + static_cast<size_t>(l) * layer_kv_stride;

    for (int b = 0; b < batch_size; ++b) {
      float* q = qkv_p[b];
      float* k = qkv_p[b] + C;
      float* v = qkv_p[b] + 2 * C;
      applyRopeInPlace(q, H, D, cos_row, sin_row);
      applyRopeInPlace(k, H, D, cos_row, sin_row);

      if (save_k_dst && save_k_dst[b]) {
        std::memcpy(save_k_dst[b] + static_cast<size_t>(l) * save_layer_stride, k, C * sizeof(float));
        std::memcpy(save_v_dst[b] + static_cast<size_t>(l) * save_layer_stride, v, C * sizeof(float));
      }

      const float* ek_layer = (extra_count > 0 && extra_k_base && extra_k_base[b])
                                  ? (extra_k_base[b] + static_cast<size_t>(l) * extra_slots * C)
                                  : nullptr;
      const float* ev_layer = (extra_count > 0 && extra_v_base && extra_v_base[b])
                                  ? (extra_v_base[b] + static_cast<size_t>(l) * extra_slots * C)
                                  : nullptr;

      for (uint32_t h = 0; h < H; ++h) {
        const float* qh = q + static_cast<size_t>(h) * D;
        float* ah = attn_p[b] + static_cast<size_t>(h) * D;
        float max_s = -std::numeric_limits<float>::infinity();
        for (uint32_t t = 0; t < p_len; ++t) {
          const float* kh = kc_pref + static_cast<size_t>(t) * C + static_cast<size_t>(h) * D;
          float dot = 0.0f;
          for (uint32_t d = 0; d < D; ++d) dot += qh[d] * kh[d];
          const float s = dot * attn_scale;
          sc_scores_[t] = s;
          if (s > max_s) max_s = s;
        }
        for (size_t e = 0; e < extra_count; ++e) {
          const float* kh = ek_layer + e * C + static_cast<size_t>(h) * D;
          float dot = 0.0f;
          for (uint32_t d = 0; d < D; ++d) dot += qh[d] * kh[d];
          const float s = dot * attn_scale;
          sc_scores_[p_len + e] = s;
          if (s > max_s) max_s = s;
        }
        {
          const float* kh = k + static_cast<size_t>(h) * D;
          float dot = 0.0f;
          for (uint32_t d = 0; d < D; ++d) dot += qh[d] * kh[d];
          const float s = dot * attn_scale;
          sc_scores_[pos] = s;
          if (s > max_s) max_s = s;
        }
        float sum_e = 0.0f;
        for (uint32_t t = 0; t <= pos; ++t) {
          const float e = std::exp(sc_scores_[t] - max_s);
          sc_scores_[t] = e;
          sum_e += e;
        }
        const float inv_e = 1.0f / sum_e;
        std::memset(ah, 0, D * sizeof(float));
        for (uint32_t t = 0; t < p_len; ++t) {
          const float p = sc_scores_[t] * inv_e;
          const float* vh = vc_pref + static_cast<size_t>(t) * C + static_cast<size_t>(h) * D;
          for (uint32_t d = 0; d < D; ++d) ah[d] += p * vh[d];
        }
        for (size_t e = 0; e < extra_count; ++e) {
          const float p = sc_scores_[p_len + e] * inv_e;
          const float* vh = ev_layer + e * C + static_cast<size_t>(h) * D;
          for (uint32_t d = 0; d < D; ++d) ah[d] += p * vh[d];
        }
        {
          const float p = sc_scores_[pos] * inv_e;
          const float* vh = v + static_cast<size_t>(h) * D;
          for (uint32_t d = 0; d < D; ++d) ah[d] += p * vh[d];
        }
      }
      xs[b] = quantizeActInt8(attn_p[b], xq_p[b], C);
    }

    matmatQ8(lw.proj, xq_p, xs, xn_p, batch_size);
    for (int b = 0; b < batch_size; ++b) {
      for (uint32_t i = 0; i < C; ++i) x_p[b][i] += xn_p[b][i];
      rmsNorm(x_p[b], lw.ln2, xn_p[b], C, header_.rms_eps);
      xs[b] = quantizeActInt8(xn_p[b], xq_p[b], C);
    }
    matmatQ8(lw.w12, xq_p, xs, w12_p, batch_size);
    for (int b = 0; b < batch_size; ++b) {
      for (uint32_t i = 0; i < FF; ++i) {
        ff_p[b][i] = silu(w12_p[b][i]) * w12_p[b][FF + i];
      }
      xs[b] = quantizeActInt8(ff_p[b], xq_p[b], FF);
    }
    matmatQ8(lw.w3, xq_p, xs, xn_p, batch_size);
    for (int b = 0; b < batch_size; ++b) {
      for (uint32_t i = 0; i < C; ++i) x_p[b][i] += xn_p[b][i];
    }
  }

  for (int b = 0; b < batch_size; ++b) {
    rmsNorm(x_p[b], ln_f_, out_h[b], C, header_.rms_eps);
  }
  return true;
}

void CharLm::computeHeadBatch(const float* const* h_norms,
                              float* const* out_logits,
                              float* out_lse,
                              int batch_size) const {
  const uint32_t C = header_.d_model;
  const uint32_t V = header_.vocab_size;
  const size_t xq_stride = std::max(C, header_.d_ff);
  if (sc_bxq_.size() < static_cast<size_t>(kMaxBatch) * xq_stride) {
    sc_bxq_.resize(static_cast<size_t>(kMaxBatch) * xq_stride);
  }
  if (header_.emb_dtype == 0) {
    int8_t* xq_p[kMaxBatch];
    float xs[kMaxBatch];
    for (int b = 0; b < batch_size; ++b) {
      xq_p[b] = sc_bxq_.data() + static_cast<size_t>(b) * xq_stride;
      xs[b] = quantizeActInt8(h_norms[b], xq_p[b], C);
    }
    Q8Tensor head{emb_scales_, emb_q8_, V, C};
    matmatQ8(head, xq_p, xs, out_logits, batch_size);
  } else if (header_.emb_dtype == 1) {
    for (uint32_t v = 0; v < V; ++v) {
      const uint16_t* row = emb_f16_ + static_cast<size_t>(v) * C;
      for (int b = 0; b < batch_size; ++b) {
        float acc = 0.0f;
        for (uint32_t i = 0; i < C; ++i) acc += h_norms[b][i] * fp16ToFp32(row[i]);
        out_logits[b][v] = acc;
      }
    }
  } else {
    for (uint32_t v = 0; v < V; ++v) {
      const float* row = emb_f32_ + static_cast<size_t>(v) * C;
      for (int b = 0; b < batch_size; ++b) {
        float acc = 0.0f;
        for (uint32_t i = 0; i < C; ++i) acc += h_norms[b][i] * row[i];
        out_logits[b][v] = acc;
      }
    }
  }
  if (out_lse) {
    for (int b = 0; b < batch_size; ++b) {
      const float* l = out_logits[b];
      float max_l = -std::numeric_limits<float>::infinity();
      for (uint32_t v = 0; v < V; ++v) {
        if (l[v] > max_l) max_l = l[v];
      }
      double sum_e = 0.0;
      for (uint32_t v = 0; v < V; ++v) {
        sum_e += std::exp(static_cast<double>(l[v] - max_l));
      }
      out_lse[b] = max_l + static_cast<float>(std::log(sum_e));
    }
  }
}

float CharLm::targetLogProb(const float* h_norm,
                            int32_t target_id,
                            std::vector<int8_t>& xq,
                            std::vector<float>& logits) const {
  const uint32_t C = header_.d_model;
  const uint32_t V = header_.vocab_size;
  if (target_id < 0 || static_cast<uint32_t>(target_id) >= V) {
    target_id = static_cast<int32_t>(header_.unk_id);
  }
  if (header_.emb_dtype == 0) {
    const float xs = quantizeActInt8(h_norm, xq.data(), C);
    Q8Tensor head{emb_scales_, emb_q8_, V, C};
    matvecQ8(head, xq.data(), xs, logits.data());
  } else if (header_.emb_dtype == 1) {
    for (uint32_t v = 0; v < V; ++v) {
      const uint16_t* row = emb_f16_ + static_cast<size_t>(v) * C;
      float acc = 0.0f;
      for (uint32_t i = 0; i < C; ++i) acc += h_norm[i] * fp16ToFp32(row[i]);
      logits[v] = acc;
    }
  } else {
    for (uint32_t v = 0; v < V; ++v) {
      const float* row = emb_f32_ + static_cast<size_t>(v) * C;
      float acc = 0.0f;
      for (uint32_t i = 0; i < C; ++i) acc += h_norm[i] * row[i];
      logits[v] = acc;
    }
  }
  float max_l = -std::numeric_limits<float>::infinity();
  for (uint32_t v = 0; v < V; ++v) {
    if (logits[v] > max_l) max_l = logits[v];
  }
  double sum_e = 0.0;
  for (uint32_t v = 0; v < V; ++v) {
    sum_e += std::exp(static_cast<double>(logits[v] - max_l));
  }
  const float lse = max_l + static_cast<float>(std::log(sum_e));
  return logits[target_id] - lse;
}

bool CharLm::scoreUtf8(const std::string& utf8, float* out_logp, int max_ms) const {
  if (!loaded_ || !out_logp) return false;
  const auto ids = encodeUtf8(utf8);
  if (ids.size() < 2) {
    *out_logp = 0.0f;
    return true;
  }
  const uint64_t deadline = max_ms > 0 ? (nowUs() + static_cast<uint64_t>(max_ms) * 1000ULL) : 0;
  const uint32_t C = header_.d_model;
  const uint32_t FF = header_.d_ff;
  const size_t kv_sz = static_cast<size_t>(header_.n_layers) * header_.max_seq_len * C;

  std::vector<float> k_cache(kv_sz), v_cache(kv_sz);
  std::vector<float> x(C), xn(C), qkv(3 * C), attn(C), w12(2 * FF), ff(FF), h(C);
  std::vector<int8_t> xq(std::max(C, FF));
  std::vector<float> logits(header_.vocab_size);
  std::vector<float> scores(header_.max_seq_len);

  double total = 0.0;
  for (size_t t = 0; t + 1 < ids.size(); ++t) {
    if (deadline && nowUs() >= deadline) return false;
    runTokenStep(ids[t], static_cast<uint32_t>(t), k_cache, v_cache, h.data(),
                 x, xn, qkv, attn, w12, ff, xq, scores);
    total += static_cast<double>(targetLogProb(h.data(), ids[t + 1], xq, logits));
  }
  *out_logp = static_cast<float>(total);
  return true;
}

bool CharLm::compareUtf8(const std::string& utf8_a,
                         const std::string& utf8_b,
                         float* out_diff_a_minus_b,
                         int max_ms,
                         const std::atomic<uint64_t>* cancel_epoch,
                         uint64_t expected_epoch) const {
  if (!loaded_ || !out_diff_a_minus_b) return false;
  if (utf8_a == utf8_b) {
    *out_diff_a_minus_b = 0.0f;
    return true;
  }
  const auto ids_a = encodeUtf8(utf8_a);
  const auto ids_b = encodeUtf8(utf8_b);
  size_t lcp = 0;
  const size_t min_len = std::min(ids_a.size(), ids_b.size());
  while (lcp < min_len && ids_a[lcp] == ids_b[lcp]) ++lcp;
  if (lcp == ids_a.size() && lcp == ids_b.size()) {
    *out_diff_a_minus_b = 0.0f;
    return true;
  }
  // lcp >= 1 always because both start with BOS_ID.
  const size_t fork = lcp - 1;
  const uint64_t deadline = max_ms > 0 ? (nowUs() + static_cast<uint64_t>(max_ms) * 1000ULL) : 0;
  auto aborted = [&]() -> bool {
    if (cancel_epoch && cancel_epoch->load(std::memory_order_relaxed) != expected_epoch) {
      return true;
    }
    return deadline && nowUs() >= deadline;
  };
  const uint32_t C = header_.d_model;
  const uint32_t FF = header_.d_ff;
  const size_t kv_sz = static_cast<size_t>(header_.n_layers) * header_.max_seq_len * C;

  std::vector<float> k_cache(kv_sz), v_cache(kv_sz);
  std::vector<float> x(C), xn(C), qkv(3 * C), attn(C), w12(2 * FF), ff(FF), h(C);
  std::vector<int8_t> xq(std::max(C, FF));
  std::vector<float> logits(header_.vocab_size);
  std::vector<float> scores(header_.max_seq_len);

  // 1. Run shared prefix ONCE (positions 0..fork). No lm_head needed for 0..fork-1!
  for (size_t t = 0; t <= fork; ++t) {
    if (aborted()) return false;
    runTokenStep(ids_a[t], static_cast<uint32_t>(t), k_cache, v_cache, h.data(),
                 x, xn, qkv, attn, w12, ff, xq, scores);
  }
  if (aborted()) return false;
  double lp_a = 0.0;
  double lp_b = 0.0;
  // Fork position logits: shared forward, ONLY 1 lm_head pass if we score both targets from `logits`!
  const float xs = quantizeActInt8(h.data(), xq.data(), C);
  const uint32_t V = header_.vocab_size;
  if (header_.emb_dtype == 0) {
    Q8Tensor head{emb_scales_, emb_q8_, V, C};
    matvecQ8(head, xq.data(), xs, logits.data());
  } else if (header_.emb_dtype == 1) {
    for (uint32_t v = 0; v < V; ++v) {
      const uint16_t* row = emb_f16_ + static_cast<size_t>(v) * C;
      float acc = 0.0f;
      for (uint32_t i = 0; i < C; ++i) acc += h[i] * fp16ToFp32(row[i]);
      logits[v] = acc;
    }
  } else {
    for (uint32_t v = 0; v < V; ++v) {
      const float* row = emb_f32_ + static_cast<size_t>(v) * C;
      float acc = 0.0f;
      for (uint32_t i = 0; i < C; ++i) acc += h[i] * row[i];
      logits[v] = acc;
    }
  }
  // Common logsumexp cancels at fork position too! Only logit[a_next] - logit[b_next] matters!
  if (fork + 1 < ids_a.size() && fork + 1 < ids_b.size()) {
    const int32_t ta = ids_a[fork + 1];
    const int32_t tb = ids_b[fork + 1];
    lp_a += static_cast<double>(logits[ta]);
    lp_b += static_cast<double>(logits[tb]);
  } else {
    float max_l = -std::numeric_limits<float>::infinity();
    for (uint32_t v = 0; v < V; ++v) {
      if (logits[v] > max_l) max_l = logits[v];
    }
    double sum_e = 0.0;
    for (uint32_t v = 0; v < V; ++v) sum_e += std::exp(static_cast<double>(logits[v] - max_l));
    const float lse = max_l + static_cast<float>(std::log(sum_e));
    if (fork + 1 < ids_a.size()) lp_a += static_cast<double>(logits[ids_a[fork + 1]] - lse);
    if (fork + 1 < ids_b.size()) lp_b += static_cast<double>(logits[ids_b[fork + 1]] - lse);
  }

  // 2. Branch B overwrites positions > fork, so run branch A suffix first, or save?
  // Note: KV cache positions 0..fork are never mutated by positions > fork!
  // So we can simply run A's suffix into positions [fork+1..], then B's suffix overwrites [fork+1..]!
  for (size_t t = fork + 1; t + 1 < ids_a.size(); ++t) {
    if (aborted()) return false;
    runTokenStep(ids_a[t], static_cast<uint32_t>(t), k_cache, v_cache, h.data(),
                 x, xn, qkv, attn, w12, ff, xq, scores);
    lp_a += static_cast<double>(targetLogProb(h.data(), ids_a[t + 1], xq, logits));
  }
  for (size_t t = fork + 1; t + 1 < ids_b.size(); ++t) {
    if (aborted()) return false;
    runTokenStep(ids_b[t], static_cast<uint32_t>(t), k_cache, v_cache, h.data(),
                 x, xn, qkv, attn, w12, ff, xq, scores);
    lp_b += static_cast<double>(targetLogProb(h.data(), ids_b[t + 1], xq, logits));
  }

  *out_diff_a_minus_b = static_cast<float>(lp_a - lp_b);
  return true;
}

bool CharLm::ensurePrefixKvAndHead(const std::vector<int32_t>& prefix_ids,
                                   float* out_lse,
                                   const std::atomic<uint64_t>* cancel_epoch,
                                   uint64_t expected_epoch,
                                   uint64_t deadline_us) const {
  if (prefix_ids.empty()) return false;
  auto aborted = [&]() -> bool {
    if (cancel_epoch && cancel_epoch->load(std::memory_order_relaxed) != expected_epoch) {
      return true;
    }
    return deadline_us && nowUs() >= deadline_us;
  };

  const uint32_t C = header_.d_model;
  const uint32_t FF = header_.d_ff;
  const uint32_t V = header_.vocab_size;
  const size_t kv_sz = static_cast<size_t>(header_.n_layers) * header_.max_seq_len * C;
  if (sc_k_cache_.size() < kv_sz) sc_k_cache_.resize(kv_sz);
  if (sc_v_cache_.size() < kv_sz) sc_v_cache_.resize(kv_sz);
  if (sc_x_.size() < C) sc_x_.resize(C);
  if (sc_xn_.size() < C) sc_xn_.resize(C);
  if (sc_qkv_.size() < 3 * C) sc_qkv_.resize(3 * C);
  if (sc_attn_.size() < C) sc_attn_.resize(C);
  if (sc_w12_.size() < 2 * FF) sc_w12_.resize(2 * FF);
  if (sc_ff_.size() < FF) sc_ff_.resize(FF);
  if (sc_h_.size() < C) sc_h_.resize(C);
  if (sc_xq_.size() < std::max(C, FF)) sc_xq_.resize(std::max(C, FF));
  if (sc_logits_.size() < V) sc_logits_.resize(V);
  if (sc_scores_.size() < header_.max_seq_len) sc_scores_.resize(header_.max_seq_len);

  const size_t p_len = prefix_ids.size();
  size_t lcp = 0;
  const size_t common_cap = std::min(cached_prefix_ids_.size(), p_len);
  while (lcp < common_cap && cached_prefix_ids_[lcp] == prefix_ids[lcp]) {
    ++lcp;
  }
  if (lcp == p_len && lcp == cached_prefix_ids_.size() && cached_prefix_head_valid_ &&
      cached_prefix_logits_.size() == V) {
    std::memcpy(sc_logits_.data(), cached_prefix_logits_.data(), static_cast<size_t>(V) * sizeof(float));
    if (out_lse) *out_lse = cached_prefix_lse_;
    return true;
  }

  // Only recompute the incremental suffix after LCP (if shortened, recompute the final token for h).
  const size_t start_t = (lcp == p_len) ? (p_len - 1) : lcp;
  for (size_t t = start_t; t < p_len; ++t) {
    if (aborted()) {
      cached_prefix_ids_.clear();
      cached_prefix_head_valid_ = false;
      return false;
    }
    runTokenStep(prefix_ids[t], static_cast<uint32_t>(t), sc_k_cache_, sc_v_cache_, sc_h_.data(),
                 sc_x_, sc_xn_, sc_qkv_, sc_attn_, sc_w12_, sc_ff_, sc_xq_, sc_scores_);
  }
  if (aborted()) {
    cached_prefix_ids_.assign(prefix_ids.begin(), prefix_ids.end());
    cached_prefix_head_valid_ = false;
    return false;
  }

  const float xs = quantizeActInt8(sc_h_.data(), sc_xq_.data(), C);
  if (header_.emb_dtype == 0) {
    Q8Tensor head{emb_scales_, emb_q8_, V, C};
    matvecQ8(head, sc_xq_.data(), xs, sc_logits_.data());
  } else if (header_.emb_dtype == 1) {
    for (uint32_t v = 0; v < V; ++v) {
      const uint16_t* row = emb_f16_ + static_cast<size_t>(v) * C;
      float acc = 0.0f;
      for (uint32_t i = 0; i < C; ++i) acc += sc_h_[i] * fp16ToFp32(row[i]);
      sc_logits_[v] = acc;
    }
  } else {
    for (uint32_t v = 0; v < V; ++v) {
      const float* row = emb_f32_ + static_cast<size_t>(v) * C;
      float acc = 0.0f;
      for (uint32_t i = 0; i < C; ++i) acc += sc_h_[i] * row[i];
      sc_logits_[v] = acc;
    }
  }
  float max_l = -std::numeric_limits<float>::infinity();
  for (uint32_t v = 0; v < V; ++v) {
    if (sc_logits_[v] > max_l) max_l = sc_logits_[v];
  }
  double sum_e = 0.0;
  for (uint32_t v = 0; v < V; ++v) {
    sum_e += std::exp(static_cast<double>(sc_logits_[v] - max_l));
  }
  const float lse0 = max_l + static_cast<float>(std::log(sum_e));

  cached_prefix_ids_ = prefix_ids;
  cached_prefix_logits_.assign(sc_logits_.begin(), sc_logits_.begin() + V);
  cached_prefix_lse_ = lse0;
  cached_prefix_head_valid_ = true;
  if (out_lse) *out_lse = lse0;
  return true;
}

bool CharLm::rankUtf8(const std::string& utf8_prefix,
                      const std::vector<std::string>& cands,
                      std::vector<float>* out_scores,
                      int max_ms,
                      const std::atomic<uint64_t>* cancel_epoch,
                      uint64_t expected_epoch,
                      bool add_eos) const {
  if (!loaded_ || !out_scores || cands.size() < 2) return false;
  out_scores->assign(cands.size(), 0.0f);

  const uint64_t deadline = max_ms > 0 ? (nowUs() + static_cast<uint64_t>(max_ms) * 1000ULL) : 0;
  auto aborted = [&]() -> bool {
    if (cancel_epoch && cancel_epoch->load(std::memory_order_relaxed) != expected_epoch) {
      return true;
    }
    return deadline && nowUs() >= deadline;
  };

  // Encode [BOS] + prefix (no trailing EOS!). Keep room for candidate + EOS.
  std::vector<int32_t> prefix_raw;
  {
    size_t i = 0;
    while (i < utf8_prefix.size()) {
      const uint32_t cp = nextCodepoint(utf8_prefix, i);
      const auto it = cp_to_id_.find(cp);
      prefix_raw.push_back(it != cp_to_id_.end() ? it->second : static_cast<int32_t>(header_.unk_id));
    }
  }
  const size_t max_prefix = header_.max_seq_len > 12 ? (header_.max_seq_len - 12) : 0;
  const size_t p_start = prefix_raw.size() > max_prefix ? (prefix_raw.size() - max_prefix) : 0;
  std::vector<int32_t> prefix_ids;
  prefix_ids.reserve(1 + (prefix_raw.size() - p_start));
  prefix_ids.push_back(static_cast<int32_t>(header_.bos_id));
  for (size_t i = p_start; i < prefix_raw.size(); ++i) prefix_ids.push_back(prefix_raw[i]);
  const size_t p_len = prefix_ids.size();

  const uint32_t C = header_.d_model;
  const uint32_t V = header_.vocab_size;
  if (sc_fork_logits_.size() < V) sc_fork_logits_.resize(V);

  // 1. Ensure shared prefix KV-cache + fork lm_head (reuses cross-call LCP prefix cache).
  float fork_lse = 0.0f;
  if (!ensurePrefixKvAndHead(prefix_ids, &fork_lse, cancel_epoch, expected_epoch, deadline)) {
    return false;
  }
  auto& k_cache = sc_k_cache_;
  auto& v_cache = sc_v_cache_;
  auto& x = sc_x_;
  auto& xn = sc_xn_;
  auto& qkv = sc_qkv_;
  auto& attn = sc_attn_;
  auto& w12 = sc_w12_;
  auto& ff = sc_ff_;
  auto& h = sc_h_;
  auto& xq = sc_xq_;
  auto& logits = sc_logits_;
  auto& fork_logits = sc_fork_logits_;
  auto& scores = sc_scores_;
  // Save exact fork logits (common logsumexp cancels across all candidates sharing this prefix!).
  std::memcpy(fork_logits.data(), logits.data(), static_cast<size_t>(V) * sizeof(float));

  // 2. Encode candidates and group by first token to share KV[p_len] + first-char lm_head.
  const size_t eos_reserve = add_eos ? 1 : 0;
  const size_t max_cand_chars =
      header_.max_seq_len > p_len + eos_reserve ? (header_.max_seq_len - p_len - eos_reserve) : 0;
  std::vector<std::vector<int32_t>> cids(cands.size());
  struct FirstTokGroup {
    int32_t tok;
    std::vector<size_t> members;
  };
  std::vector<FirstTokGroup> groups;
  groups.reserve(cands.size());
  std::unordered_map<int32_t, size_t> group_idx;
  for (size_t ci = 0; ci < cands.size(); ++ci) {
    auto& cid = cids[ci];
    cid.reserve(std::min<size_t>(cands[ci].size() + eos_reserve, max_cand_chars + eos_reserve));
    size_t i = 0;
    size_t chars = 0;
    while (i < cands[ci].size() && chars < max_cand_chars) {
      const uint32_t cp = nextCodepoint(cands[ci], i);
      const auto it = cp_to_id_.find(cp);
      cid.push_back(it != cp_to_id_.end() ? it->second : static_cast<int32_t>(header_.unk_id));
      ++chars;
    }
    if (add_eos) {
      cid.push_back(static_cast<int32_t>(header_.eos_id));
    }
    if (cid.empty()) {
      (*out_scores)[ci] = -1e9f;
      continue;
    }
    const int32_t t0 = cid[0];
    auto git = group_idx.find(t0);
    if (git == group_idx.end()) {
      group_idx.emplace(t0, groups.size());
      groups.push_back(FirstTokGroup{t0, {ci}});
    } else {
      groups[git->second].members.push_back(ci);
    }
  }

  std::vector<size_t> todo_groups;
  todo_groups.reserve(groups.size());
  for (size_t gi = 0; gi < groups.size(); ++gi) {
    const auto& grp = groups[gi];
    bool need_step0 = false;
    for (size_t ci : grp.members) {
      if (cids[ci].size() >= 2) {
        need_step0 = true;
        break;
      }
    }
    if (!need_step0) {
      for (size_t ci : grp.members) {
        (*out_scores)[ci] = fork_logits[grp.tok] - fork_lse;
      }
    } else {
      todo_groups.push_back(gi);
    }
  }

  if (!todo_groups.empty()) {
    const uint32_t L = header_.n_layers;
    const size_t seq_stride = static_cast<size_t>(header_.max_seq_len) * C;
    const size_t rank_kv_per_lane = static_cast<size_t>(L) * C;
    if (sc_bh_.size() < static_cast<size_t>(kMaxBatch) * C) sc_bh_.resize(static_cast<size_t>(kMaxBatch) * C);
    if (sc_blogits_.size() < static_cast<size_t>(kMaxBatch) * V) sc_blogits_.resize(static_cast<size_t>(kMaxBatch) * V);

    // Assign persistent step-0 KV slots for every group that has >=3-token candidates (all 2-char + EOS).
    std::vector<int> group_kv_slot(groups.size(), -1);
    size_t suffix_group_count = 0;
    for (size_t gi : todo_groups) {
      for (size_t ci : groups[gi].members) {
        if (cids[ci].size() >= 3) {
          group_kv_slot[gi] = static_cast<int>(suffix_group_count++);
          break;
        }
      }
    }
    const size_t step0_kv_sz = std::max<size_t>(kMaxBatch, suffix_group_count) * rank_kv_per_lane;
    if (sc_rank_k_.size() < step0_kv_sz) sc_rank_k_.resize(step0_kv_sz);
    if (sc_rank_v_.size() < step0_kv_sz) sc_rank_v_.resize(step0_kv_sz);

    struct Step1Job {
      size_t ci;
      int32_t tok;
      size_t group_slot;
    };
    std::vector<Step1Job> step1_jobs;
    step1_jobs.reserve(cands.size());

    // Phase 1: Batched step-0 (cid[0] -> cid[1]).
    for (size_t bs = 0; bs < todo_groups.size(); bs += kMaxBatch) {
      if (aborted()) return false;
      const int B = static_cast<int>(std::min<size_t>(kMaxBatch, todo_groups.size() - bs));
      int32_t tok_ids[kMaxBatch];
      float* out_h_p[kMaxBatch];
      float* out_l_p[kMaxBatch];
      float* save_k_p[kMaxBatch];
      float* save_v_p[kMaxBatch];
      float lses[kMaxBatch];
      for (int b = 0; b < B; ++b) {
        const size_t gi = todo_groups[bs + static_cast<size_t>(b)];
        const auto& grp = groups[gi];
        tok_ids[b] = grp.tok;
        out_h_p[b] = sc_bh_.data() + static_cast<size_t>(b) * C;
        out_l_p[b] = sc_blogits_.data() + static_cast<size_t>(b) * V;
        const int slot = group_kv_slot[gi];
        save_k_p[b] = slot >= 0 ? (sc_rank_k_.data() + static_cast<size_t>(slot) * rank_kv_per_lane) : nullptr;
        save_v_p[b] = slot >= 0 ? (sc_rank_v_.data() + static_cast<size_t>(slot) * rank_kv_per_lane) : nullptr;
      }
      if (!runTokenStepBatch(tok_ids, static_cast<uint32_t>(p_len), static_cast<uint32_t>(p_len),
                             0, k_cache, v_cache, nullptr, nullptr, 0,
                             save_k_p, save_v_p, C, out_h_p, B,
                             cancel_epoch, expected_epoch, deadline)) {
        return false;
      }
      if (aborted()) return false;
      computeHeadBatch(out_h_p, out_l_p, lses, B);
      for (int b = 0; b < B; ++b) {
        const size_t gi = todo_groups[bs + static_cast<size_t>(b)];
        const auto& grp = groups[gi];
        const float* g_logits = out_l_p[b];
        const float first_lse = lses[b];
        const int slot = group_kv_slot[gi];
        for (size_t ci : grp.members) {
          const auto& cid = cids[ci];
          double lp = static_cast<double>(fork_logits[cid[0]] - fork_lse);
          if (cid.size() >= 2) {
            int32_t t1 = cid[1];
            if (t1 < 0 || static_cast<uint32_t>(t1) >= V) t1 = static_cast<int32_t>(header_.unk_id);
            lp += static_cast<double>(g_logits[t1] - first_lse);
          }
          (*out_scores)[ci] = static_cast<float>(lp);
          if (cid.size() >= 3 && slot >= 0) {
            step1_jobs.push_back(Step1Job{ci, cid[1], static_cast<size_t>(slot)});
          }
        }
      }
    }

    // Phase 2: Batched step-1 (cid[1] -> cid[2], eliminates 28x serial passes for 2-char + <EOS>!).
    if (!step1_jobs.empty()) {
      if (sc_rank1_k_.size() < static_cast<size_t>(kMaxBatch) * rank_kv_per_lane) {
        sc_rank1_k_.resize(static_cast<size_t>(kMaxBatch) * rank_kv_per_lane);
      }
      if (sc_rank1_v_.size() < static_cast<size_t>(kMaxBatch) * rank_kv_per_lane) {
        sc_rank1_v_.resize(static_cast<size_t>(kMaxBatch) * rank_kv_per_lane);
      }
      for (size_t js = 0; js < step1_jobs.size(); js += kMaxBatch) {
        if (aborted()) return false;
        const int B = static_cast<int>(std::min<size_t>(kMaxBatch, step1_jobs.size() - js));
        int32_t tok_ids[kMaxBatch];
        const float* extra_k_p[kMaxBatch];
        const float* extra_v_p[kMaxBatch];
        float* save_k_p[kMaxBatch];
        float* save_v_p[kMaxBatch];
        float* out_h_p[kMaxBatch];
        float* out_l_p[kMaxBatch];
        float lses[kMaxBatch];
        for (int b = 0; b < B; ++b) {
          const auto& job = step1_jobs[js + static_cast<size_t>(b)];
          tok_ids[b] = job.tok;
          extra_k_p[b] = sc_rank_k_.data() + job.group_slot * rank_kv_per_lane;
          extra_v_p[b] = sc_rank_v_.data() + job.group_slot * rank_kv_per_lane;
          const bool need_tail = cids[job.ci].size() >= 4;
          save_k_p[b] = need_tail ? (sc_rank1_k_.data() + static_cast<size_t>(b) * rank_kv_per_lane) : nullptr;
          save_v_p[b] = need_tail ? (sc_rank1_v_.data() + static_cast<size_t>(b) * rank_kv_per_lane) : nullptr;
          out_h_p[b] = sc_bh_.data() + static_cast<size_t>(b) * C;
          out_l_p[b] = sc_blogits_.data() + static_cast<size_t>(b) * V;
        }
        if (!runTokenStepBatch(tok_ids, static_cast<uint32_t>(p_len + 1), static_cast<uint32_t>(p_len),
                               1, k_cache, v_cache, extra_k_p, extra_v_p, 1,
                               save_k_p, save_v_p, C, out_h_p, B,
                               cancel_epoch, expected_epoch, deadline)) {
          return false;
        }
        if (aborted()) return false;
        computeHeadBatch(out_h_p, out_l_p, lses, B);
        for (int b = 0; b < B; ++b) {
          const auto& job = step1_jobs[js + static_cast<size_t>(b)];
          const auto& cid = cids[job.ci];
          int32_t t2 = cid[2];
          if (t2 < 0 || static_cast<uint32_t>(t2) >= V) t2 = static_cast<int32_t>(header_.unk_id);
          double lp = static_cast<double>((*out_scores)[job.ci]) +
                      static_cast<double>(out_l_p[b][t2] - lses[b]);
          if (cid.size() >= 4) {
            const float* sk0 = extra_k_p[b];
            const float* sv0 = extra_v_p[b];
            const float* sk1 = save_k_p[b];
            const float* sv1 = save_v_p[b];
            for (uint32_t l = 0; l < L; ++l) {
              const size_t dst0 = static_cast<size_t>(l) * seq_stride + p_len * C;
              const size_t dst1 = dst0 + C;
              std::memcpy(k_cache.data() + dst0, sk0 + static_cast<size_t>(l) * C, C * sizeof(float));
              std::memcpy(v_cache.data() + dst0, sv0 + static_cast<size_t>(l) * C, C * sizeof(float));
              std::memcpy(k_cache.data() + dst1, sk1 + static_cast<size_t>(l) * C, C * sizeof(float));
              std::memcpy(v_cache.data() + dst1, sv1 + static_cast<size_t>(l) * C, C * sizeof(float));
            }
            for (size_t j = 2; j + 1 < cid.size(); ++j) {
              if (aborted()) return false;
              runTokenStep(cid[j], static_cast<uint32_t>(p_len + j), k_cache, v_cache, h.data(),
                           x, xn, qkv, attn, w12, ff, xq, scores);
              lp += static_cast<double>(targetLogProb(h.data(), cid[j + 1], xq, logits));
            }
          }
          (*out_scores)[job.ci] = static_cast<float>(lp);
        }
      }
    }
  }
  return true;
}

bool CharLm::generateUtf8(const std::string& utf8_prefix,
                          int beam_width,
                          int max_chars,
                          int top_emit,
                          std::vector<std::string>* out_entries,
                          int max_ms,
                          const std::atomic<uint64_t>* cancel_epoch,
                          uint64_t expected_epoch) const {
  if (!loaded_ || !out_entries) return false;
  out_entries->clear();
  if (beam_width < 1) beam_width = 1;
  if (beam_width > 8) beam_width = 8;
  if (max_chars < 2) max_chars = 2;
  if (max_chars > 5) max_chars = 5;
  if (top_emit < 1) top_emit = 1;
  if (top_emit > 96) top_emit = 96;

  const uint64_t deadline = max_ms > 0 ? (nowUs() + static_cast<uint64_t>(max_ms) * 1000ULL) : 0;
  auto cancelled = [&]() -> bool {
    return cancel_epoch && cancel_epoch->load(std::memory_order_relaxed) != expected_epoch;
  };
  auto timed_out = [&]() -> bool {
    return deadline && nowUs() >= deadline;
  };

  // Encode [BOS] + up to last 28 chars (matches Android DEFAULT_MAX_CONTEXT_CHARS).
  std::vector<int32_t> prefix_raw;
  {
    size_t i = 0;
    while (i < utf8_prefix.size()) {
      const uint32_t cp = nextCodepoint(utf8_prefix, i);
      const auto it = cp_to_id_.find(cp);
      prefix_raw.push_back(it != cp_to_id_.end() ? it->second : static_cast<int32_t>(header_.unk_id));
    }
  }
  const size_t max_p_raw = 28;
  const size_t room = header_.max_seq_len > static_cast<size_t>(max_chars + 2)
                          ? (header_.max_seq_len - static_cast<size_t>(max_chars + 2))
                          : 0;
  const size_t cap = std::min(max_p_raw, room);
  if (cap == 0) return false;
  const size_t p_start = prefix_raw.size() > cap ? (prefix_raw.size() - cap) : 0;
  std::vector<int32_t> prefix_ids;
  prefix_ids.reserve(1 + (prefix_raw.size() - p_start));
  prefix_ids.push_back(static_cast<int32_t>(header_.bos_id));
  for (size_t i = p_start; i < prefix_raw.size(); ++i) prefix_ids.push_back(prefix_raw[i]);
  const size_t p_len = prefix_ids.size();

  const uint32_t C = header_.d_model;
  const uint32_t FF = header_.d_ff;
  const uint32_t V = header_.vocab_size;
  const uint32_t L = header_.n_layers;
  const size_t kv_sz = static_cast<size_t>(L) * header_.max_seq_len * C;

  if (sc_k_cache_.size() < kv_sz) sc_k_cache_.resize(kv_sz);
  if (sc_v_cache_.size() < kv_sz) sc_v_cache_.resize(kv_sz);
  if (sc_x_.size() < C) sc_x_.resize(C);
  if (sc_xn_.size() < C) sc_xn_.resize(C);
  if (sc_qkv_.size() < 3 * C) sc_qkv_.resize(3 * C);
  if (sc_attn_.size() < C) sc_attn_.resize(C);
  if (sc_w12_.size() < 2 * FF) sc_w12_.resize(2 * FF);
  if (sc_ff_.size() < FF) sc_ff_.resize(FF);
  if (sc_h_.size() < C) sc_h_.resize(C);
  if (sc_xq_.size() < std::max(C, FF)) sc_xq_.resize(std::max(C, FF));
  if (sc_logits_.size() < V) sc_logits_.resize(V);
  if (sc_scores_.size() < header_.max_seq_len) sc_scores_.resize(header_.max_seq_len);

  const size_t extra_slots = static_cast<size_t>(max_chars - 1);
  const size_t delta_per_beam = static_cast<size_t>(L) * extra_slots * C;
  const size_t total_beam_kv = static_cast<size_t>(beam_width) * delta_per_beam;
  if (sc_beam_k_.size() < total_beam_kv) sc_beam_k_.resize(total_beam_kv);
  if (sc_beam_v_.size() < total_beam_kv) sc_beam_v_.resize(total_beam_kv);
  if (sc_beam_k_next_.size() < total_beam_kv) sc_beam_k_next_.resize(total_beam_kv);
  if (sc_beam_v_next_.size() < total_beam_kv) sc_beam_v_next_.resize(total_beam_kv);

  auto& k_cache = sc_k_cache_;
  auto& v_cache = sc_v_cache_;
  auto& logits = sc_logits_;

  // Pick top-K Han tokens from logits (avoids full V=8000 sort).
  auto topk_han = [&](const std::vector<float>& l, float lse, size_t k,
                      std::vector<std::pair<float, int32_t>>& out) {
    out.clear();
    out.reserve(k + 1);
    for (uint32_t id = 4; id < V; ++id) {
      if (!id_is_han_[id]) continue;
      const float lp = l[id] - lse;
      if (out.size() < k) {
        out.emplace_back(lp, static_cast<int32_t>(id));
        if (out.size() == k) {
          std::sort(out.begin(), out.end(),
                    [](const auto& a, const auto& b) { return a.first > b.first; });
        }
      } else if (lp > out.back().first) {
        out.back() = {lp, static_cast<int32_t>(id)};
        for (size_t j = k - 1; j > 0 && out[j].first > out[j - 1].first; --j) {
          std::swap(out[j], out[j - 1]);
        }
      }
    }
    if (out.size() < k) {
      std::sort(out.begin(), out.end(),
                [](const auto& a, const auto& b) { return a.first > b.first; });
    }
  };

  auto is_soft_particle = [](const std::string& ch) -> bool {
    return ch == "吗" || ch == "咯" || ch == "啊" || ch == "吧" || ch == "呢";
  };

  // 1. Ensure shared prefix KV-cache + step-0 logits (reuses cross-call LCP prefix cache).
  float lse0 = 0.0f;
  if (!ensurePrefixKvAndHead(prefix_ids, &lse0, cancel_epoch, expected_epoch, deadline)) {
    return false;
  }
  // Reuse step-0 logits (zero extra forward pass) to score the 7 core Chinese puncts,
  // merging fullwidth + ASCII probability mass so ASCII '?'/'!'/',' never split probability away.
  std::vector<std::pair<std::string, float>> step0_punct;
  {
    struct PunctPair {
      uint32_t full_cp;
      uint32_t ascii_cp;
    };
    static constexpr PunctPair kCorePunctPairs[] = {
        {0xFF0Cu, 0x002Cu},  // ， ,
        {0x3002u, 0x002Eu},  // 。 .
        {0xFF01u, 0x0021u},  // ！ !
        {0xFF1Fu, 0x003Fu},  // ？ ?
        {0xFF1Bu, 0x003Bu},  // ； ;
        {0xFF1Au, 0x003Au},  // ： :
        {0x3001u, 0u},       // 、
    };
    step0_punct.reserve(7);
    for (const auto& pp : kCorePunctPairs) {
      const auto it_full = cp_to_id_.find(pp.full_cp);
      if (it_full == cp_to_id_.end()) continue;
      const int32_t pid = it_full->second;
      if (pid < 4 || static_cast<uint32_t>(pid) >= V || id_to_utf8_[pid].empty()) continue;
      float p_sum = std::exp(logits[pid] - lse0);
      if (pp.ascii_cp != 0) {
        const auto it_asc = cp_to_id_.find(pp.ascii_cp);
        if (it_asc != cp_to_id_.end()) {
          const int32_t aid = it_asc->second;
          if (aid >= 4 && static_cast<uint32_t>(aid) < V) {
            p_sum += std::exp(logits[aid] - lse0);
          }
        }
      }
      if (p_sum > 1e-6f) {
        const float lp = std::log(p_sum);
        if (lp >= -2.6f) {
          step0_punct.emplace_back(id_to_utf8_[pid], lp);
        }
      }
    }
    std::sort(step0_punct.begin(), step0_punct.end(),
              [](const auto& a, const auto& b) { return a.second > b.second; });
    if (step0_punct.size() > 3) step0_punct.resize(3);
  }
  auto append_punct_entries = [&]() {
    char pbuf[48];
    for (const auto& [sym, lp] : step0_punct) {
      std::snprintf(pbuf, sizeof(pbuf), "\t%.3f", lp);
      out_entries->push_back(sym + pbuf);
    }
  };
  // Early-stop when the prefix already looks like a complete clause/greeting:
  // V7.6 puts natural boundary mass on <EOS>, sentence-end punct (。！？；…), and comma (，,).
  // Measured on 23 probes: complete greetings have p_break in [0.23, 0.50] (>=2.3x top Han),
  // whereas mid-sentence incomplete prefixes all have p_break <= 0.026 (<=0.38x top Han).
  {
    const float p_eos = std::exp(logits[header_.eos_id] - lse0);
    float p_stop_p = 0.0f;
    float p_comma = 0.0f;
    float p_han_max = 0.0f;
    for (uint32_t id = 4; id < V; ++id) {
      if (id_is_stop_punct_[id]) {
        p_stop_p += std::exp(logits[id] - lse0);
      } else if (id_is_comma_[id]) {
        p_comma += std::exp(logits[id] - lse0);
      } else if (id_is_han_[id]) {
        const float p = std::exp(logits[id] - lse0);
        if (p > p_han_max) p_han_max = p;
      }
    }
    const float p_break = p_eos + p_stop_p + p_comma;
#ifdef WANWEN_PROBE_STOP
    std::fprintf(stderr, "STOP_PROBE p=%s eos=%.4f endp=%.4f comma=%.4f brk=%.4f han1=%.4f ratio=%.2f\n",
                 utf8_prefix.c_str(), p_eos, p_stop_p, p_comma, p_break, p_han_max,
                 p_han_max > 1e-6f ? (p_break / p_han_max) : 999.0f);
#endif
    if (p_break >= 0.20f && p_break >= 2.0f * p_han_max) {
      if (step0_punct.empty()) return false;
      out_entries->reserve(step0_punct.size());
      append_punct_entries();
      return true;
    }
  }

  struct Beam {
    int32_t last_tok = 0;
    int parent_slot = -1;
    std::string text;
    float cum_lp = 0.0f;
  };
  std::vector<std::pair<float, int32_t>> topk;
  topk_han(logits, lse0, 32, topk);

  std::vector<Beam> beams;
  beams.reserve(static_cast<size_t>(beam_width));
  for (const auto& [lp, id] : topk) {
    const std::string& ch = id_to_utf8_[id];
    const float adj = is_soft_particle(ch) ? (lp - 1.2f) : lp;
    beams.push_back(Beam{id, -1, ch, adj});
  }
  std::sort(beams.begin(), beams.end(),
            [](const Beam& a, const Beam& b) { return a.cum_lp > b.cum_lp; });
  if (beams.size() > static_cast<size_t>(beam_width)) {
    beams.resize(static_cast<size_t>(beam_width));
  }

  std::unordered_map<std::string, float> emitted;
  emitted.reserve(128);
  // Emit high-confidence 1-char continuations (e.g. 记得带->伞 59%, 手机快没->电 51%, 天气真->好 48%).
  // Stop-char filtering stays cleanly in Kotlin NeuralRerankPolicy.
  for (size_t i = 0; i < beams.size() && i < 4; ++i) {
    if (!is_soft_particle(beams[i].text) && beams[i].cum_lp >= -1.8f) {
      emitted[beams[i].text] = beams[i].cum_lp;
    }
  }
  if (sc_bh_.size() < static_cast<size_t>(kMaxBatch) * C) sc_bh_.resize(static_cast<size_t>(kMaxBatch) * C);
  if (sc_blogits_.size() < static_cast<size_t>(kMaxBatch) * V) sc_blogits_.resize(static_cast<size_t>(kMaxBatch) * V);

  // 2. Beam expansion steps 2..max_chars (batched matmatQ8: reads model weights ONCE per step for <=6 beams).
  for (int step = 2; step <= max_chars; ++step) {
    if (beams.empty()) break;
    if (cancelled()) return false;
    if (timed_out()) {
      if (!emitted.empty()) break;  // keep completed shorter steps
      return false;
    }
    const size_t prev_extra = static_cast<size_t>(step - 2);
    const uint32_t cur_pos = static_cast<uint32_t>(p_len + prev_extra);
    const float rank_div = std::pow(static_cast<float>(step), 0.55f);
    const float emit_div = std::pow(static_cast<float>(step), 0.65f);

    const bool need_save_kv = (step < max_chars);
    struct Candidate {
      int32_t tok;
      int parent_slot;
      std::string text;
      float cum_lp;
      float rank_score;
    };
    std::vector<Candidate> cands;
    cands.reserve(beams.size() * 16);

    for (size_t bs = 0; bs < beams.size(); bs += kMaxBatch) {
      if (cancelled()) return false;
      if (timed_out()) {
        if (!emitted.empty()) break;
        return false;
      }
      const int B = static_cast<int>(std::min<size_t>(kMaxBatch, beams.size() - bs));
      int32_t tok_ids[kMaxBatch];
      const float* extra_k_p[kMaxBatch];
      const float* extra_v_p[kMaxBatch];
      float* save_k_p[kMaxBatch];
      float* save_v_p[kMaxBatch];
      float* out_h_p[kMaxBatch];
      float* out_l_p[kMaxBatch];
      float lses[kMaxBatch];

      for (int b = 0; b < B; ++b) {
        const size_t bi = bs + static_cast<size_t>(b);
        tok_ids[b] = beams[bi].last_tok;
        if (prev_extra > 0 && beams[bi].parent_slot >= 0) {
          const size_t p_off = static_cast<size_t>(beams[bi].parent_slot) * delta_per_beam;
          extra_k_p[b] = sc_beam_k_.data() + p_off;
          extra_v_p[b] = sc_beam_v_.data() + p_off;
        } else {
          extra_k_p[b] = nullptr;
          extra_v_p[b] = nullptr;
        }
        if (need_save_kv) {
          const size_t dst_beam = bi * delta_per_beam;
          if (prev_extra > 0 && extra_k_p[b]) {
            const size_t row_bytes = prev_extra * C * sizeof(float);
            for (uint32_t l = 0; l < L; ++l) {
              const size_t loff = static_cast<size_t>(l) * extra_slots * C;
              std::memcpy(sc_beam_k_next_.data() + dst_beam + loff, extra_k_p[b] + loff, row_bytes);
              std::memcpy(sc_beam_v_next_.data() + dst_beam + loff, extra_v_p[b] + loff, row_bytes);
            }
          }
          save_k_p[b] = sc_beam_k_next_.data() + dst_beam + prev_extra * C;
          save_v_p[b] = sc_beam_v_next_.data() + dst_beam + prev_extra * C;
        } else {
          save_k_p[b] = nullptr;
          save_v_p[b] = nullptr;
        }
        out_h_p[b] = sc_bh_.data() + static_cast<size_t>(b) * C;
        out_l_p[b] = sc_blogits_.data() + static_cast<size_t>(b) * V;
      }

      if (!runTokenStepBatch(tok_ids, cur_pos, static_cast<uint32_t>(p_len), prev_extra,
                             k_cache, v_cache,
                             prev_extra > 0 ? extra_k_p : nullptr,
                             prev_extra > 0 ? extra_v_p : nullptr,
                             extra_slots,
                             need_save_kv ? save_k_p : nullptr,
                             need_save_kv ? save_v_p : nullptr,
                             extra_slots * C,
                             out_h_p, B,
                             cancel_epoch, expected_epoch, deadline)) {
        if (!cancelled() && !emitted.empty()) break;
        return false;
      }
      if (cancelled()) return false;
      if (timed_out()) {
        if (!emitted.empty()) break;
        return false;
      }
      computeHeadBatch(out_h_p, out_l_p, lses, B);
      for (int b = 0; b < B; ++b) {
        const size_t bi = bs + static_cast<size_t>(b);
        const float* bl = out_l_p[b];
        const float lse = lses[b];
        topk.clear();
        topk.reserve(17);
        for (uint32_t id = 4; id < V; ++id) {
          if (!id_is_han_[id]) continue;
          const float lp = bl[id] - lse;
          if (topk.size() < 16) {
            topk.emplace_back(lp, static_cast<int32_t>(id));
            if (topk.size() == 16) {
              std::sort(topk.begin(), topk.end(),
                        [](const auto& a, const auto& b2) { return a.first > b2.first; });
            }
          } else if (lp > topk.back().first) {
            topk.back() = {lp, static_cast<int32_t>(id)};
            for (size_t j = 15; j > 0 && topk[j].first > topk[j - 1].first; --j) {
              std::swap(topk[j], topk[j - 1]);
            }
          }
        }
        if (topk.size() < 16) {
          std::sort(topk.begin(), topk.end(),
                    [](const auto& a, const auto& b2) { return a.first > b2.first; });
        }
        for (const auto& [lp, id] : topk) {
          const std::string& ch = id_to_utf8_[id];
          std::string ntxt = beams[bi].text + ch;
          const float nlp = beams[bi].cum_lp + lp;
          const float es = nlp / emit_div;
          auto it = emitted.find(ntxt);
          if (it == emitted.end() || es > it->second) {
            emitted[ntxt] = es;
          }
          if (need_save_kv) {
            cands.push_back(Candidate{id, static_cast<int>(bi), std::move(ntxt), nlp, nlp / rank_div});
          }
        }
      }
    }
    if (timed_out() && !emitted.empty()) break;
    if (!need_save_kv) break;

    std::sort(cands.begin(), cands.end(),
              [](const Candidate& a, const Candidate& b) { return a.rank_score > b.rank_score; });
    if (cands.size() > static_cast<size_t>(beam_width)) {
      cands.resize(static_cast<size_t>(beam_width));
    }
    beams.clear();
    const size_t new_extra = prev_extra + 1;
    for (size_t ni = 0; ni < cands.size(); ++ni) {
      const auto& c = cands[ni];
      const size_t src_beam = static_cast<size_t>(c.parent_slot) * delta_per_beam;
      const size_t dst_beam = ni * delta_per_beam;
      const size_t row_bytes = new_extra * C * sizeof(float);
      for (uint32_t l = 0; l < L; ++l) {
        const size_t loff = static_cast<size_t>(l) * extra_slots * C;
        std::memcpy(sc_beam_k_.data() + dst_beam + loff,
                    sc_beam_k_next_.data() + src_beam + loff, row_bytes);
        std::memcpy(sc_beam_v_.data() + dst_beam + loff,
                    sc_beam_v_next_.data() + src_beam + loff, row_bytes);
      }
      beams.push_back(Beam{c.tok, static_cast<int>(ni), c.text, c.cum_lp});
    }
  }

  if (emitted.empty() && step0_punct.empty()) return false;
  std::vector<std::pair<std::string, float>> sorted(emitted.begin(), emitted.end());
  std::sort(sorted.begin(), sorted.end(),
            [](const auto& a, const auto& b) { return a.second > b.second; });
  const size_t lim = std::min(sorted.size(), static_cast<size_t>(top_emit));
  out_entries->reserve(lim + step0_punct.size());
  char buf[48];
  for (size_t i = 0; i < lim; ++i) {
    std::snprintf(buf, sizeof(buf), "\t%.3f", sorted[i].second);
    out_entries->push_back(sorted[i].first + buf);
  }
  append_punct_entries();
  return true;
}

}  // namespace wanwen_lm
