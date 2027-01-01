// SPDX-FileCopyrightText: 2026 Wanwen IME
// SPDX-License-Identifier: GPL-3.0-or-later
//
// Zero-dependency C++17 inference engine for Wanwen MicroCharGPT (.wlm v1).
// Supports: mmap weights, per-row INT8 weights (and FP16/FP32 tok_emb),
// dynamic per-token INT8 activations, ARM64 NEON + runtime-dispatched SDOT,
// shared-prefix KV cache + exact log-prob prefix cancellation, and hard deadline abort.

#ifndef WANWEN_CHAR_LM_H_
#define WANWEN_CHAR_LM_H_

#include <atomic>
#include <cstdint>
#include <memory>
#include <string>
#include <unordered_map>
#include <vector>

namespace wanwen_lm {

struct WlmHeader {
  char magic[8];
  uint32_t vocab_size;
  uint32_t d_model;
  uint32_t n_layers;
  uint32_t n_heads;
  uint32_t d_ff;
  uint32_t max_seq_len;
  uint32_t bos_id;
  uint32_t eos_id;
  uint32_t unk_id;
  uint32_t emb_dtype;    // 0=int8 per-row, 1=fp16, 2=fp32
  uint32_t quant_type;   // 0=symmetric per-row int8
  float rms_eps;
  float rope_base;
  uint32_t vocab_byte_len;
};
static_assert(sizeof(WlmHeader) == 64, "WlmHeader must be 64 bytes");

struct Q8Tensor {
  const float* scales = nullptr;  // [out_dim]
  const int8_t* data = nullptr;   // [out_dim * in_dim]
  uint32_t out_dim = 0;
  uint32_t in_dim = 0;
};

struct LayerWeights {
  const float* ln1 = nullptr;
  Q8Tensor qkv;
  Q8Tensor proj;
  const float* ln2 = nullptr;
  Q8Tensor w12;
  Q8Tensor w3;
};

class CharLm {
 public:
  CharLm();
  ~CharLm();

  CharLm(const CharLm&) = delete;
  CharLm& operator=(const CharLm&) = delete;

  bool loadFile(const std::string& path);
  bool loadFd(int fd, int64_t offset, int64_t length);
  void close();

  bool isLoaded() const { return loaded_.load(std::memory_order_acquire); }
  const WlmHeader& header() const { return header_; }
  bool hasDotProd() const { return has_dotprod_; }
  bool hasI8mm() const { return has_i8mm_; }
  int numThreads() const { return num_threads_; }

  // Full sentence log-probability (for parity verification / standalone scoring).
  // Returns true on success, false if aborted by deadline or unloaded.
  bool scoreUtf8(const std::string& utf8, float* out_logp, int max_ms = 0) const;

  // Fast comparative scoring of A vs B: computes logP(A) - logP(B) with
  // shared-prefix KV caching and exact prefix log-prob cancellation.
  // Aborts immediately if cancel_epoch changes or deadline is exceeded.
  bool compareUtf8(const std::string& utf8_a,
                   const std::string& utf8_b,
                   float* out_diff_a_minus_b,
                   int max_ms = 80,
                   const std::atomic<uint64_t>* cancel_epoch = nullptr,
                   uint64_t expected_epoch = 0) const;

  // Shared-prefix multi-candidate batch scoring: computes relative logP(prefix + c_k)
  // (up to an additive constant shared across all candidates in the batch!).
  // Runs prefix Transformer + fork lm_head ONCE for the entire candidate pool.
  // Set add_eos=false for open-ended next-word prediction so sentence-final particles
  // (e.g. 吗/呢/吧) do not receive an artificial <eos> bonus.
  bool rankUtf8(const std::string& utf8_prefix,
                const std::vector<std::string>& cands,
                std::vector<float>* out_scores,
                int max_ms = 100,
                const std::atomic<uint64_t>* cancel_epoch = nullptr,
                uint64_t expected_epoch = 0,
                bool add_eos = true) const;

  // Shared-prefix KV-cached tiny beam search for open-ended next-word generation.
  // Returns up to `top_emit` candidate strings formatted as "word\tscore" (sorted desc).
  // Reuses internal scratch buffers; hard-aborts on cancel_epoch, gracefully returns
  // completed shorter steps if deadline is reached after step >= 2.
  bool generateUtf8(const std::string& utf8_prefix,
                    int beam_width,
                    int max_chars,
                    int top_emit,
                    std::vector<std::string>* out_entries,
                    int max_ms = 280,
                    const std::atomic<uint64_t>* cancel_epoch = nullptr,
                    uint64_t expected_epoch = 0) const;

  std::vector<int32_t> encodeUtf8(const std::string& utf8) const;

 private:
  bool parseMapped(const uint8_t* base, size_t size);
  void initTables();
  void runTokenStep(int32_t tok_id,
                    uint32_t pos,
                    std::vector<float>& k_cache,
                    std::vector<float>& v_cache,
                    float* out_h,
                    std::vector<float>& scratch_x,
                    std::vector<float>& scratch_xn,
                    std::vector<float>& scratch_qkv,
                    std::vector<float>& scratch_attn,
                    std::vector<float>& scratch_w12,
                    std::vector<float>& scratch_ff,
                    std::vector<int8_t>& scratch_q,
                    std::vector<float>& scratch_scores) const;
  bool runTokenStepBatch(const int32_t* tok_ids,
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
                         uint64_t deadline_us) const;
  void computeHeadBatch(const float* const* h_norms,
                        float* const* out_logits,
                        float* out_lse,
                        int batch_size) const;
  bool ensurePrefixKvAndHead(const std::vector<int32_t>& prefix_ids,
                             float* out_lse,
                             const std::atomic<uint64_t>* cancel_epoch,
                             uint64_t expected_epoch,
                             uint64_t deadline_us) const;
  float targetLogProb(const float* h_norm,
                      int32_t target_id,
                      std::vector<int8_t>& scratch_q,
                      std::vector<float>& scratch_logits) const;
  void matvecQ8(const Q8Tensor& w,
                const int8_t* xq,
                float x_scale,
                float* y) const;
  void matmatQ8(const Q8Tensor& w,
                const int8_t* const* xq,
                const float* x_scales,
                float* const* y,
                int batch_size) const;

  static constexpr int kMaxBatch = 6;

  struct ThreadPool;

  std::atomic<bool> loaded_{false};
  bool has_dotprod_ = false;
  bool has_i8mm_ = false;
  int num_threads_ = 1;
  mutable std::unique_ptr<ThreadPool> pool_;
  int mmap_fd_ = -1;
  uint8_t* mmap_base_ = nullptr;   // raw mmap pointer for munmap
  size_t mmap_len_ = 0;            // raw mmap length
  const uint8_t* data_base_ = nullptr;
  size_t data_len_ = 0;

  WlmHeader header_{};
  std::unordered_map<uint32_t, int32_t> cp_to_id_;
  std::vector<std::string> id_to_utf8_;
  std::vector<uint8_t> id_is_han_;
  std::vector<uint8_t> id_is_stop_punct_;
  std::vector<uint8_t> id_is_comma_;

  // Tied embedding / lm_head pointers
  const float* emb_scales_ = nullptr;
  const int8_t* emb_q8_ = nullptr;
  const uint16_t* emb_f16_ = nullptr;
  const float* emb_f32_ = nullptr;

  std::vector<LayerWeights> layers_;
  const float* ln_f_ = nullptr;

  std::vector<float> rope_cos_;  // [max_seq_len * head_dim / 2]
  std::vector<float> rope_sin_;  // [max_seq_len * head_dim / 2]

  // 复用推理缓冲（由 JNI 层 g_lm_mutex 串行保护，避免每次停顿重排反复 malloc/memset ~5 MB KV cache）
  mutable std::vector<float> sc_k_cache_;
  mutable std::vector<float> sc_v_cache_;
  mutable std::vector<float> sc_x_;
  mutable std::vector<float> sc_xn_;
  mutable std::vector<float> sc_qkv_;
  mutable std::vector<float> sc_attn_;
  mutable std::vector<float> sc_w12_;
  mutable std::vector<float> sc_ff_;
  mutable std::vector<float> sc_h_;
  mutable std::vector<int8_t> sc_xq_;
  mutable std::vector<float> sc_logits_;
  mutable std::vector<float> sc_fork_logits_;
  mutable std::vector<float> sc_first_logits_;
  mutable std::vector<float> sc_scores_;
  mutable std::vector<float> sc_beam_k_;
  mutable std::vector<float> sc_beam_v_;
  mutable std::vector<float> sc_beam_k_next_;
  mutable std::vector<float> sc_beam_v_next_;
  mutable std::vector<float> sc_bx_;
  mutable std::vector<float> sc_bxn_;
  mutable std::vector<float> sc_bqkv_;
  mutable std::vector<float> sc_battn_;
  mutable std::vector<float> sc_bw12_;
  mutable std::vector<float> sc_bff_;
  mutable std::vector<float> sc_bh_;
  mutable std::vector<int8_t> sc_bxq_;
  mutable std::vector<float> sc_blogits_;
  mutable std::vector<float> sc_rank_k_;
  mutable std::vector<float> sc_rank_v_;
  mutable std::vector<float> sc_rank1_k_;
  mutable std::vector<float> sc_rank1_v_;
  // 跨调用 Prefix KV-Cache（LCP 增量复用，避免连续打字重复 prefill 前文）
  mutable std::vector<int32_t> cached_prefix_ids_;
  mutable std::vector<float> cached_prefix_logits_;
  mutable float cached_prefix_lse_ = 0.0f;
  mutable bool cached_prefix_head_valid_ = false;
};

}  // namespace wanwen_lm

#endif  // WANWEN_CHAR_LM_H_
