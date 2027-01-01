// SPDX-FileCopyrightText: 2026 Wanwen IME
// SPDX-License-Identifier: GPL-3.0-or-later
//
// 双模型协同接缝：在 ScriptTranslation::MakeSentence 生成语法模型首选句的同时，
// 零词典重查、零 ABI 改动地捕获同 WordGraph 的无语法模型 DP 备选句（仅 len>=4 时触发），
// 供上层端侧神经重排器（MicroCharGPT .wlm）做 2-way 语义裁决。
#ifndef WANWEN_ALT_H_
#define WANWEN_ALT_H_

#include <atomic>
#include <mutex>
#include <string>
#include <utility>
#include <vector>

namespace wanwen_alt {

inline std::atomic<bool> force_no_grammar_{false};
inline std::atomic<bool> last_used_grammar_{false};
inline std::atomic<bool> ctx_recall_only_{false};
inline std::mutex mu_;
inline std::vector<std::string> last_cands_;
inline std::string last_gram_changed_text_;
inline std::string recall_preceding_text_;
inline std::vector<std::string> last_correction_texts_;
inline std::vector<std::string> last_partial_texts_;
inline bool gram_from_sentence_{false};
inline bool ctx_top_tracked_{false};

inline void clear() {
  last_used_grammar_.store(false, std::memory_order_relaxed);
  std::lock_guard<std::mutex> lk(mu_);
  last_cands_.clear();
  last_gram_changed_text_.clear();
  recall_preceding_text_.clear();
  last_correction_texts_.clear();
  last_partial_texts_.clear();
  gram_from_sentence_ = false;
  ctx_top_tracked_ = false;
}

inline void clearAlts() {
  last_used_grammar_.store(false, std::memory_order_relaxed);
  std::lock_guard<std::mutex> lk(mu_);
  last_cands_.clear();
}

inline void beginQuery() {
  std::lock_guard<std::mutex> lk(mu_);
  last_cands_.clear();
  last_gram_changed_text_.clear();
  recall_preceding_text_.clear();
  last_correction_texts_.clear();
  last_partial_texts_.clear();
  gram_from_sentence_ = false;
  ctx_top_tracked_ = false;
}

inline void recordCorrection(const std::string& text) {
  if (text.empty()) return;
  std::lock_guard<std::mutex> lk(mu_);
  if (last_correction_texts_.size() >= 128) return;
  for (const auto& existing : last_correction_texts_) {
    if (existing == text) return;
  }
  last_correction_texts_.push_back(text);
}

inline void recordPartial(const std::string& text) {
  if (text.empty()) return;
  std::lock_guard<std::mutex> lk(mu_);
  if (last_partial_texts_.size() >= 128) return;
  for (const auto& existing : last_partial_texts_) {
    if (existing == text) return;
  }
  last_partial_texts_.push_back(text);
}

inline std::vector<std::string> getCorrections() {
  std::lock_guard<std::mutex> lk(mu_);
  return last_correction_texts_;
}

inline std::vector<std::string> getPartials() {
  std::lock_guard<std::mutex> lk(mu_);
  return last_partial_texts_;
}

inline bool tryClaimContextualTrack() {
  std::lock_guard<std::mutex> lk(mu_);
  // 若 MakeSentence 已判定改判，或本轮查询的首批 top 已被跟踪过（如拉取 >32 条导致 cache_ 清空后二次 Replenish），
  // 禁止后续尾部批次再覆写/清空已记录的角标。
  if (gram_from_sentence_ || ctx_top_tracked_) return false;
  ctx_top_tracked_ = true;
  return true;
}

inline void setGramChanged(std::string gram_text, bool from_sentence = false) {
  std::lock_guard<std::mutex> lk(mu_);
  if (from_sentence) {
    gram_from_sentence_ = !gram_text.empty();
  } else if (gram_from_sentence_) {
    return;
  }
  last_gram_changed_text_ = std::move(gram_text);
}

inline std::string getGramChanged() {
  std::lock_guard<std::mutex> lk(mu_);
  return last_gram_changed_text_;
}

inline void setMany(std::vector<std::string> cands) {
  std::vector<std::string> dedup;
  dedup.reserve(cands.size());
  for (auto& s : cands) {
    if (s.empty()) continue;
    bool dup = false;
    for (const auto& e : dedup) {
      if (e == s) {
        dup = true;
        break;
      }
    }
    if (!dup) dedup.push_back(std::move(s));
    if (dedup.size() >= 10) break;
  }
  if (dedup.size() < 2) return;
  std::lock_guard<std::mutex> lk(mu_);
  last_cands_ = std::move(dedup);
}

inline void set(const std::string& gram, const std::string& nogram) {
  setMany({gram, nogram});
}

inline std::vector<std::string> getAll() {
  std::lock_guard<std::mutex> lk(mu_);
  return last_cands_;
}

inline std::pair<std::string, std::string> get() {
  std::lock_guard<std::mutex> lk(mu_);
  if (last_cands_.size() < 2) return {};
  return {last_cands_[0], last_cands_[1]};
}

inline void setCtxRecallOnly(bool recall_only) {
  ctx_recall_only_.store(recall_only, std::memory_order_relaxed);
}

inline bool isCtxRecallOnly() {
  return ctx_recall_only_.load(std::memory_order_relaxed);
}

inline void setRecallPrecedingText(std::string text) {
  std::lock_guard<std::mutex> lk(mu_);
  recall_preceding_text_ = std::move(text);
}

inline std::string getRecallPrecedingText() {
  std::lock_guard<std::mutex> lk(mu_);
  return recall_preceding_text_;
}

class ForceNoGrammarGuard {
 public:
  ForceNoGrammarGuard() { force_no_grammar_.store(true, std::memory_order_relaxed); }
  ~ForceNoGrammarGuard() { force_no_grammar_.store(false, std::memory_order_relaxed); }
  ForceNoGrammarGuard(const ForceNoGrammarGuard&) = delete;
  ForceNoGrammarGuard& operator=(const ForceNoGrammarGuard&) = delete;
};

}  // namespace wanwen_alt

#endif  // WANWEN_ALT_H_
