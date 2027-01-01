#include <algorithm>
#include <iterator>
#include <string>
#include <rime/wanwen_alt.h>
#include <rime/gear/contextual_translation.h>
#include <rime/gear/grammar.h>
#include <rime/gear/translator_commons.h>

namespace rime {

const int kContextualSearchLimit = 32;

bool ContextualTranslation::Replenish() {
  if (wanwen_alt::isCtxRecallOnly()) {
    if (!grammar_ || preceding_text_.empty()) {
      // 无语法模型或无前文时直接透传，零 .gram 查找开销、零顺序变化
      while (!translation_->exhausted() &&
             cache_.size() < kContextualSearchLimit) {
        cache_.push_back(translation_->Peek());
        if (!translation_->Next()) {
          break;
        }
      }
      return !cache_.empty();
    }
    struct RecallItem {
      of<Phrase> phrase;
      double base_weight;
      double no_ctx_weight;
      double ctx_weight;
    };
    vector<RecallItem> recall_queue;
    size_t end_pos = 0;
    std::string last_type;
    auto flush_recall = [&]() {
      if (recall_queue.empty()) return;
      const size_t start_idx = cache_.empty() ? 1 : 0;
      if (recall_queue.size() > start_idx + 1) {
        vector<RecallItem> matched;
        vector<RecallItem> unmatched;
        matched.reserve(recall_queue.size() - start_idx);
        unmatched.reserve(recall_queue.size() - start_idx);
        for (size_t i = start_idx; i < recall_queue.size(); ++i) {
          if (recall_queue[i].ctx_weight >
              recall_queue[i].no_ctx_weight + 1e-6) {
            matched.push_back(recall_queue[i]);
          } else {
            unmatched.push_back(recall_queue[i]);
          }
        }
        if (!matched.empty()) {
          std::stable_sort(matched.begin(), matched.end(),
                           [](const RecallItem& a, const RecallItem& b) {
                             return a.ctx_weight > b.ctx_weight;
                           });
          for (size_t i = 0; i < start_idx; ++i) {
            cache_.push_back(recall_queue[i].phrase);
          }
          for (const auto& it : matched) {
            cache_.push_back(it.phrase);
          }
          for (const auto& it : unmatched) {
            cache_.push_back(it.phrase);
          }
          recall_queue.clear();
          return;
        }
      }
      for (const auto& it : recall_queue) {
        cache_.push_back(it.phrase);
      }
      recall_queue.clear();
    };
    while (!translation_->exhausted() &&
           cache_.size() + recall_queue.size() < kContextualSearchLimit) {
      auto cand = translation_->Peek();
      if (cand->type() == "phrase" || cand->type() == "user_phrase" ||
          cand->type() == "table" || cand->type() == "user_table" ||
          cand->type() == "completion") {
        if (end_pos != cand->end() || last_type != cand->type()) {
          end_pos = cand->end();
          last_type = cand->type();
          flush_recall();
        }
        auto phrase = As<Phrase>(cand);
        const double base_w = phrase->weight();
        const bool is_rear = phrase->end() == input_.length();
        const double no_ctx_w =
            Grammar::Evaluate("", phrase->text(), base_w, is_rear, grammar_);
        const double ctx_w = Grammar::Evaluate(preceding_text_, phrase->text(),
                                               base_w, is_rear, grammar_);
        recall_queue.push_back(RecallItem{phrase, base_w, no_ctx_w, ctx_w});
      } else {
        flush_recall();
        cache_.push_back(cand);
      }
      if (!translation_->Next()) {
        break;
      }
    }
    flush_recall();
    return !cache_.empty();
  }
  vector<of<Phrase>> queue;
  size_t end_pos = 0;
  std::string last_type;
  while (!translation_->exhausted() &&
         cache_.size() + queue.size() < kContextualSearchLimit) {
    auto cand = translation_->Peek();
    DLOG(INFO) << cand->text() << " cache/queue: " << cache_.size() << "/"
               << queue.size();
    if (cand->type() == "phrase" || cand->type() == "user_phrase" ||
        cand->type() == "table" || cand->type() == "user_table" ||
        cand->type() == "completion") {
      if (end_pos != cand->end() || last_type != cand->type()) {
        end_pos = cand->end();
        last_type = cand->type();
        AppendToCache(queue);
      }
      queue.push_back(Evaluate(As<Phrase>(cand)));
    } else {
      AppendToCache(queue);
      cache_.push_back(cand);
    }
    if (!translation_->Next()) {
      break;
    }
  }
  AppendToCache(queue);
  return !cache_.empty();
}

an<Phrase> ContextualTranslation::Evaluate(an<Phrase> phrase) {
  bool is_rear = phrase->end() == input_.length();
  double weight = Grammar::Evaluate(preceding_text_, phrase->text(),
                                    phrase->weight(), is_rear, grammar_);
  phrase->set_weight(weight);
  DLOG(INFO) << "contextual suggestion: " << phrase->text()
             << " weight: " << phrase->weight();
  return phrase;
}

static bool compare_by_weight_desc(const an<Phrase>& a, const an<Phrase>& b) {
  return a->weight() > b->weight();
}

void ContextualTranslation::AppendToCache(vector<of<Phrase>>& queue) {
  if (queue.empty())
    return;
  DLOG(INFO) << "appending to cache " << queue.size() << " candidates.";
  // 仅当本轮查询（beginQuery）的首批短词/词组落在首位（cache_ 为空）且 MakeSentence 尚未判定改判时跟踪一次：
  // 防止拉取 >32 条（如简拼 fetch=36 或展开翻页）导致 cache_ 排空触发二次 Replenish 时，
  // 尾部未改判批次执行 setGramChanged("") 擦掉首屏已记录的「契约」等角标。
  const bool track_top = cache_.empty() && wanwen_alt::tryClaimContextualTrack();
  const std::string before_top = track_top ? queue[0]->text() : std::string();
  const double before_weight = track_top ? queue[0]->weight() : 0.0;
  std::stable_sort(queue.begin(), queue.end(), compare_by_weight_desc);
  if (track_top) {
    if (grammar_ && queue[0]->text() != before_top &&
        queue[0]->weight() > before_weight) {
      wanwen_alt::setGramChanged(queue[0]->text());
    } else {
      wanwen_alt::setGramChanged("");
    }
  }
  std::copy(queue.begin(), queue.end(), std::back_inserter(cache_));
  queue.clear();
}

}  // namespace rime
