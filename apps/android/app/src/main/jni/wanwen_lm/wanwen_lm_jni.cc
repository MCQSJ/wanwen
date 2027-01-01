// SPDX-FileCopyrightText: 2026 Wanwen IME
// SPDX-License-Identifier: GPL-3.0-or-later

#include <android/asset_manager.h>
#include <android/asset_manager_jni.h>
#include <android/log.h>
#include <jni.h>
#include <unistd.h>

#include <atomic>
#include <cmath>
#include <limits>
#include <mutex>
#include <string>

#include "wanwen_char_lm.h"

#define LOG_TAG "wanwen_lm"
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, LOG_TAG, __VA_ARGS__)
#define LOGW(...) __android_log_print(ANDROID_LOG_WARN, LOG_TAG, __VA_ARGS__)

namespace {
std::mutex g_lm_mutex;
std::mutex g_info_mutex;
std::string g_info_str = "unloaded";
std::atomic<uint64_t> g_cancel_epoch{0};
wanwen_lm::CharLm g_lm;

void updateInfoLocked(bool loaded) {
  std::lock_guard<std::mutex> ilk(g_info_mutex);
  if (!loaded) {
    g_info_str = "unloaded";
    return;
  }
  const auto& h = g_lm.header();
  char buf[192];
  std::snprintf(buf, sizeof(buf), "V=%u,L=%u,C=%u,H=%u,FF=%u,emb=%u,dotprod=%d,i8mm=%d,threads=%d",
                h.vocab_size, h.n_layers, h.d_model, h.n_heads, h.d_ff,
                h.emb_dtype, g_lm.hasDotProd() ? 1 : 0, g_lm.hasI8mm() ? 1 : 0, g_lm.numThreads());
  g_info_str.assign(buf);
}

std::string jstringToUtf8(JNIEnv* env, jstring s) {
  if (!s) return {};
  const char* raw = env->GetStringUTFChars(s, nullptr);
  if (!raw) return {};
  std::string out(raw);
  env->ReleaseStringUTFChars(s, raw);
  return out;
}
}  // namespace

extern "C" JNIEXPORT jboolean JNICALL
Java_com_osfans_trime_wanwen_predict_WanwenCharLm_nativeLoadAsset(JNIEnv* env,
                                                                  jclass,
                                                                  jobject assetManager,
                                                                  jstring jAssetPath) {
  if (!assetManager || !jAssetPath) return JNI_FALSE;
  AAssetManager* mgr = AAssetManager_fromJava(env, assetManager);
  if (!mgr) return JNI_FALSE;
  const std::string path = jstringToUtf8(env, jAssetPath);
  if (path.empty()) return JNI_FALSE;
  AAsset* asset = AAssetManager_open(mgr, path.c_str(), AASSET_MODE_RANDOM);
  if (!asset) {
    LOGW("asset open failed: %s", path.c_str());
    return JNI_FALSE;
  }
  off_t start = 0;
  off_t length = 0;
  const int fd = AAsset_openFileDescriptor(asset, &start, &length);
  AAsset_close(asset);
  if (fd < 0 || length <= 0) {
    if (fd >= 0) ::close(fd);
    LOGW("asset openFd failed (compressed?): %s", path.c_str());
    return JNI_FALSE;
  }
  std::lock_guard<std::mutex> lk(g_lm_mutex);
  const bool ok = g_lm.loadFd(fd, static_cast<int64_t>(start), static_cast<int64_t>(length));
  ::close(fd);
  updateInfoLocked(ok);
  if (ok) {
    const auto& h = g_lm.header();
    LOGI("loaded asset %s: V=%u C=%u L=%u H=%u FF=%u emb=%u dotprod=%d i8mm=%d threads=%d",
         path.c_str(), h.vocab_size, h.d_model, h.n_layers, h.n_heads, h.d_ff,
         h.emb_dtype, g_lm.hasDotProd() ? 1 : 0, g_lm.hasI8mm() ? 1 : 0, g_lm.numThreads());
  } else {
    LOGW("parse failed for asset %s", path.c_str());
  }
  return ok ? JNI_TRUE : JNI_FALSE;
}

extern "C" JNIEXPORT jboolean JNICALL
Java_com_osfans_trime_wanwen_predict_WanwenCharLm_nativeLoadFile(JNIEnv* env,
                                                                 jclass,
                                                                 jstring jPath) {
  const std::string path = jstringToUtf8(env, jPath);
  if (path.empty()) return JNI_FALSE;
  std::lock_guard<std::mutex> lk(g_lm_mutex);
  const bool ok = g_lm.loadFile(path);
  updateInfoLocked(ok);
  if (ok) {
    const auto& h = g_lm.header();
    LOGI("loaded file %s: V=%u C=%u L=%u H=%u FF=%u emb=%u dotprod=%d i8mm=%d threads=%d",
         path.c_str(), h.vocab_size, h.d_model, h.n_layers, h.n_heads, h.d_ff,
         h.emb_dtype, g_lm.hasDotProd() ? 1 : 0, g_lm.hasI8mm() ? 1 : 0, g_lm.numThreads());
  } else {
    LOGW("failed to load file %s", path.c_str());
  }
  return ok ? JNI_TRUE : JNI_FALSE;
}

extern "C" JNIEXPORT jboolean JNICALL
Java_com_osfans_trime_wanwen_predict_WanwenCharLm_nativeIsLoaded(JNIEnv*, jclass) {
  return g_lm.isLoaded() ? JNI_TRUE : JNI_FALSE;
}

extern "C" JNIEXPORT void JNICALL
Java_com_osfans_trime_wanwen_predict_WanwenCharLm_nativeCancel(JNIEnv*, jclass) {
  g_cancel_epoch.fetch_add(1, std::memory_order_relaxed);
}

extern "C" JNIEXPORT jfloat JNICALL
Java_com_osfans_trime_wanwen_predict_WanwenCharLm_nativeCompare(JNIEnv* env,
                                                                jclass,
                                                                jstring jA,
                                                                jstring jB,
                                                                jint maxMs) {
  const std::string a = jstringToUtf8(env, jA);
  const std::string b = jstringToUtf8(env, jB);
  const uint64_t epoch = g_cancel_epoch.load(std::memory_order_relaxed);
  float diff = 0.0f;
  std::unique_lock<std::mutex> lk(g_lm_mutex, std::try_to_lock);
  if (!lk.owns_lock() || !g_lm.isLoaded()) {
    return std::numeric_limits<float>::quiet_NaN();
  }
  if (!g_lm.compareUtf8(a, b, &diff, static_cast<int>(maxMs), &g_cancel_epoch, epoch)) {
    return std::numeric_limits<float>::quiet_NaN();
  }
  return static_cast<jfloat>(diff);
}

extern "C" JNIEXPORT jfloatArray JNICALL
Java_com_osfans_trime_wanwen_predict_WanwenCharLm_nativeRank(JNIEnv* env,
                                                             jclass,
                                                             jstring jPrefix,
                                                             jobjectArray jCands,
                                                             jint maxMs,
                                                             jboolean jAddEos) {
  if (!jCands) return nullptr;
  const jsize n = env->GetArrayLength(jCands);
  if (n < 2) return nullptr;
  const std::string prefix = jstringToUtf8(env, jPrefix);
  std::vector<std::string> cands;
  cands.reserve(static_cast<size_t>(n));
  for (jsize i = 0; i < n; ++i) {
    auto js = static_cast<jstring>(env->GetObjectArrayElement(jCands, i));
    cands.push_back(jstringToUtf8(env, js));
    if (js) env->DeleteLocalRef(js);
  }
  const uint64_t epoch = g_cancel_epoch.load(std::memory_order_relaxed);
  std::vector<float> scores;
  std::unique_lock<std::mutex> lk(g_lm_mutex, std::try_to_lock);
  if (!lk.owns_lock() || !g_lm.isLoaded()) {
    return nullptr;
  }
  if (!g_lm.rankUtf8(prefix, cands, &scores, static_cast<int>(maxMs), &g_cancel_epoch, epoch,
                     jAddEos == JNI_TRUE)) {
    return nullptr;
  }
  jfloatArray out = env->NewFloatArray(n);
  if (!out) return nullptr;
  env->SetFloatArrayRegion(out, 0, n, scores.data());
  return out;
}

extern "C" JNIEXPORT jobjectArray JNICALL
Java_com_osfans_trime_wanwen_predict_WanwenCharLm_nativeGenerate(JNIEnv* env,
                                                                 jclass,
                                                                 jstring jPrefix,
                                                                 jint beamWidth,
                                                                 jint maxChars,
                                                                 jint topEmit,
                                                                 jint maxMs) {
  const std::string prefix = jstringToUtf8(env, jPrefix);
  const uint64_t epoch = g_cancel_epoch.load(std::memory_order_relaxed);
  std::vector<std::string> entries;
  std::unique_lock<std::mutex> lk(g_lm_mutex, std::try_to_lock);
  if (!lk.owns_lock() || !g_lm.isLoaded()) {
    return nullptr;
  }
  if (!g_lm.generateUtf8(prefix, static_cast<int>(beamWidth), static_cast<int>(maxChars),
                         static_cast<int>(topEmit), &entries, static_cast<int>(maxMs),
                         &g_cancel_epoch, epoch)) {
    return nullptr;
  }
  jclass strCls = env->FindClass("java/lang/String");
  if (!strCls) return nullptr;
  jobjectArray out = env->NewObjectArray(static_cast<jsize>(entries.size()), strCls, nullptr);
  if (!out) return nullptr;
  for (size_t i = 0; i < entries.size(); ++i) {
    jstring s = env->NewStringUTF(entries[i].c_str());
    env->SetObjectArrayElement(out, static_cast<jsize>(i), s);
    env->DeleteLocalRef(s);
  }
  return out;
}

extern "C" JNIEXPORT jfloat JNICALL
Java_com_osfans_trime_wanwen_predict_WanwenCharLm_nativeScore(JNIEnv* env,
                                                              jclass,
                                                              jstring jText,
                                                              jint maxMs) {
  const std::string s = jstringToUtf8(env, jText);
  float lp = 0.0f;
  std::unique_lock<std::mutex> lk(g_lm_mutex, std::try_to_lock);
  if (!lk.owns_lock() || !g_lm.isLoaded()) {
    return std::numeric_limits<float>::quiet_NaN();
  }
  if (!g_lm.scoreUtf8(s, &lp, static_cast<int>(maxMs))) {
    return std::numeric_limits<float>::quiet_NaN();
  }
  return static_cast<jfloat>(lp);
}

extern "C" JNIEXPORT jstring JNICALL
Java_com_osfans_trime_wanwen_predict_WanwenCharLm_nativeInfo(JNIEnv* env, jclass) {
  std::lock_guard<std::mutex> ilk(g_info_mutex);
  return env->NewStringUTF(g_info_str.c_str());
}

extern "C" JNIEXPORT void JNICALL
Java_com_osfans_trime_wanwen_predict_WanwenCharLm_nativeClose(JNIEnv*, jclass) {
  g_cancel_epoch.fetch_add(1, std::memory_order_relaxed);
  std::lock_guard<std::mutex> lk(g_lm_mutex);
  g_lm.close();
  updateInfoLocked(false);
}
