//
// Copyright RIME Developers
// Distributed under the BSD License
//
// 2011-07-12 Zou Xu <zouivex@gmail.com>
// 2012-02-11 GONG Chen <chen.sst@gmail.com>
//
#include <algorithm>
#include <queue>
#include <string_view>
#include <boost/range/adaptor/reversed.hpp>
#include <rime/algo/syllabifier.h>
#include <rime/dict/corrector.h>
#include <rime/dict/prism.h>
#include "syllabifier.h"
#include <rime/wanwen_perf.h>
#include <rime/wanwen_spatial.h>

namespace rime {
using namespace corrector;

using Vertex = pair<size_t, SpellingType>;
using VertexQueue =
    std::priority_queue<Vertex, vector<Vertex>, std::greater<Vertex>>;

// 權重階梯：
// 1. 全拼：用戶完整輸入了所有編碼。Penalty = 0
// 2. 簡拼：用戶輸入了縮寫，明確希望匹配某個字。Penalty ≈ -2.3
// 3. 補全 (Completion)：用戶還沒打完，算法瞎猜的。Penalty ≈ -3.0
const double kCompletionPenalty = -2.995732273553991;      // log(0.05)
// 方案 A 惩罚阶梯：全拼 (0) > 单简拼 (-2.30) > 双简拼 (-4.60) > 静态纠错 (-5.80)
const double kCorrectionCredibility = -5.8;
// alpha75：落点亚军 / 双拇指错拼边。惩罚均低于通用静态纠错，让真实手滑与语言模型能翻盘。
const double kSpatialCredibility = -1.6094379124341003;    // log(0.2)
const double kTransposeCredibility = -3.506557897319982;   // log(0.03)
const double kFoldCredibility = -3.506557897319982;        // log(0.03)
// 邻键单错拼（仅在整串切不通的静态纠错窗口内生效）
const double kAdjacentCorrectionCredibility = -2.5;
const double kMediumCorrectionCredibility = -5.8;

int Syllabifier::BuildSyllableGraph(const string& input,
                                    Prism& prism,
                                    SyllableGraph* graph) {
  if (input.empty())
    return 0;

  const bool perf_on = wanwen_perf::isEnabled();
  const uint64_t perf_t0 = perf_on ? wanwen_perf::nowNs() : 0;
  uint64_t perf_tol = 0;
  // alpha68 刀 1：纠错搜索只截取当前音节安全窗口（8 字符），容错预算收紧到 1；
  // 配合 table.cc 的单纠错路径约束，避免 4+ 音节图上纠错边指数级膨胀。
  Corrector* active_corrector = corrector_;
  const auto extra_spatial_snapshot = wanwen_spatial::snapshot();
  // 方案 A 统一原则：能由全拼 + 合法简拼（及分隔符）无断层切通的输入，
  // 绝不跑盲目静态 ToleranceSearch / 换位 / 折叠纠错，仅保留真实触控落点亚军空间边；
  // 切不通的死胡同（如 wi / zhegr / nihsp）才放开静态纠错兜底。
  bool whole_input_segmentable = false;
  if (active_corrector && input.size() <= 64) {
    std::vector<char> reachable(input.size() + 1, 0);
    reachable[0] = 1;
    const size_t max_len =
        (std::min)(prism.max_key_length(), static_cast<size_t>(8));
    for (size_t i = 0; i < input.size(); ++i) {
      if (!reachable[i]) continue;
      if (delimiters_.find(input[i]) != string::npos) {
        reachable[i + 1] = 1;
        continue;
      }
      for (size_t len = 1; len <= max_len && i + len <= input.size(); ++len) {
        int value = -1;
        if (prism.GetValue(input.substr(i, len), &value)) {
          reachable[i + len] = 1;
        }
      }
    }
    whole_input_segmentable = reachable[input.size()] != 0;
  }
  const bool allow_static_correction =
      active_corrector && !whole_input_segmentable;

  size_t farthest = 0;
  VertexQueue queue;
  queue.push(Vertex{0, kNormalSpelling});  // start

  while (!queue.empty()) {
    Vertex vertex(queue.top());
    queue.pop();
    size_t current_pos = vertex.first;

    // record a visit to the vertex
    if (graph->vertices.find(current_pos) == graph->vertices.end()) {
      graph->vertices.insert(vertex);  // preferred spelling type comes first
    } else {
      //      graph->vertices[current_pos] =
      //          std::min(vertex.second, graph->vertices[current_pos]);
      continue;  // discard worse spelling types
    }

    if (current_pos > farthest)
      farthest = current_pos;

    // consume leading delimiters
    size_t begin_pos = current_pos;
    while (begin_pos < input.length() &&
           delimiters_.find(input[begin_pos]) != string::npos)
      ++begin_pos;
    DLOG(INFO) << "current_pos: " << current_pos
               << ", begin_pos: " << begin_pos;

    // see where we can go by advancing a syllable
    vector<Prism::Match> matches;
    set<SyllableId> exact_match_syllables;
    std::string_view current_input(input.data() + begin_pos,
                                   input.length() - begin_pos);
    if (canonicalizer_) {
      const size_t limit =
          (std::min)(current_input.length(), prism.max_key_length());
      string syllable;
      syllable.reserve(limit);
      for (size_t len = 1; len <= limit; ++len) {
        // TODO: 須重構 Calculus 爲寫入時複製以避免複製子串.
        syllable.assign(current_input.data(), len);
        canonicalizer_->Apply(&syllable);
        // 重排打破了前綴單調性, 故不能用前綴下行搜索, 改爲每次步進精確查詢.
        int value = -1;
        if (prism.GetValue(syllable, &value)) {
          matches.emplace_back(Prism::Match{value, len});
        }
      }
    } else {
      prism.CommonPrefixSearch(current_input, &matches);
    }
    struct VariantMatchInfo {
      bool is_correction;
      double credibility;
    };
    std::unordered_map<int, VariantMatchInfo> extra_match_info;
    if (allow_static_correction || (active_corrector && !extra_spatial_snapshot.empty())) {
      for (auto& m : matches) {
        exact_match_syllables.insert(m.value);
      }
    }
    if (allow_static_correction) {
      // 中文单音节最长 6 字母，加手滑/模糊也只需看前 8 个字符；截到单音节安全上限，
      // 避免把整段剩余后缀复制并送进邻键 BFS。
      constexpr size_t kMaxCorrectionSpan = 8;
      constexpr size_t kCorrectionTolerance = 1;
      Corrections corrections;
      const size_t span = (std::min)(current_input.size(), kMaxCorrectionSpan);
      string correction_input(current_input.data(), span);
      const uint64_t tol_t0 = perf_on ? wanwen_perf::nowNs() : 0;
      active_corrector->ToleranceSearch(prism, correction_input, &corrections,
                                        kCorrectionTolerance);
      if (perf_on) {
        const uint64_t d = wanwen_perf::nowNs() - tol_t0;
        perf_tol += d;
        wanwen_perf::addTolerance(d);
      }
      for (const auto& m : corrections) {
        for (auto accessor = prism.QuerySpelling(m.first);
             !accessor.exhausted(); accessor.Next()) {
          auto props = accessor.properties();
          if (props.type == kNormalSpelling && !props.is_correction) {
            matches.push_back({m.first, m.second.length});
            if (exact_match_syllables.find(m.first) ==
                exact_match_syllables.end()) {
              const bool mobile_typo_window =
                  input.size() >= 7 && input.size() <= 16 && m.second.length >= 2;
              const double cred =
                  m.second.distance <= 1
                      ? (mobile_typo_window
                             ? kAdjacentCorrectionCredibility
                             : kCorrectionCredibility)
                      : (m.second.distance <= 2 ? kMediumCorrectionCredibility
                                                : kCorrectionCredibility);
              extra_match_info[m.first] = VariantMatchInfo{true, cred};
            }
            break;
          }
        }
      }
    }

    // 落点亚军空间边在 active_corrector 下始终生效（真手滑偏键缝照样可纠）；
    // 换位与连续重复折叠仅在整串切不通（allow_static_correction）且当前位置无精确匹配时兜底。
    if (active_corrector &&
        (!extra_spatial_snapshot.empty() ||
         (allow_static_correction && input.size() <= 64 &&
          exact_match_syllables.empty()))) {
      struct ExtraHit {
        int value;
        size_t len;
        double credibility;
        int priority;
      };
      std::unordered_map<size_t, ExtraHit> extra_by_len;
      auto consider = [&](int value, size_t orig_len, double credibility,
                          int priority) {
        if (orig_len == 0 || orig_len > input.size() - begin_pos) return;
        if (exact_match_syllables.find(value) !=
            exact_match_syllables.end()) {
          return;
        }
        auto it = extra_by_len.find(orig_len);
        if (it == extra_by_len.end() ||
            priority < it->second.priority ||
            (priority == it->second.priority &&
             credibility > it->second.credibility)) {
          extra_by_len[orig_len] = ExtraHit{value, orig_len, credibility,
                                            priority};
        }
      };
      const size_t max_prefix =
          (std::min)(prism.max_key_length(), static_cast<size_t>(8));
      // 1) 落点亚军替换（始终允许，即使整串可切通）
      for (const auto& kv : extra_spatial_snapshot) {
        if (kv.first < begin_pos ||
            kv.first >= begin_pos + max_prefix)
          continue;
        const size_t limit =
            (std::min)(max_prefix, input.size() - begin_pos);
        for (size_t len = kv.first - begin_pos + 1; len <= limit; ++len) {
          string key = input.substr(begin_pos, len);
          if (key[kv.first - begin_pos] == kv.second.alt) continue;
          key[kv.first - begin_pos] = kv.second.alt;
          int value = -1;
          if (prism.GetValue(key, &value)) {
            consider(value, len, kv.second.credibility,
                     0 + static_cast<int>(kv.first - begin_pos));
          }
        }
      }
      if (allow_static_correction && input.size() <= 64 &&
          exact_match_syllables.empty()) {
        // 2) 相邻两字母换位（覆盖当前音节的整个跨度）
        const size_t limit =
            (std::min)(max_prefix, input.size() - begin_pos);
        for (size_t len = 3; len <= limit; ++len) {
          string base = input.substr(begin_pos, len);
          int base_value = -1;
          if (prism.GetValue(base, &base_value)) continue;
          for (size_t off = 0; off + 1 < len; ++off) {
            if (base[off] == base[off + 1]) continue;
            string key = base;
            std::swap(key[off], key[off + 1]);
            int value = -1;
            if (prism.GetValue(key, &value)) {
              consider(value, len, kTransposeCredibility,
                       20 + static_cast<int>(off));
            }
          }
        }
        // 3) 连续重复字母折叠（原跨度 len+1 → 拼写 len）
        for (size_t len = 1; len < limit && len + 1 <= input.size() - begin_pos;
             ++len) {
          string base = input.substr(begin_pos, len + 1);
          int base_value = -1;
          if (prism.GetValue(base, &base_value)) continue;
          for (size_t off = 0; off < len + 1 - 1; ++off) {
            if (base[off] != base[off + 1]) continue;
            string key = base.substr(0, off) + base.substr(off + 1);
            int value = -1;
            if (prism.GetValue(key, &value)) {
              consider(value, len + 1, kFoldCredibility,
                       30 + static_cast<int>(off));
            }
          }
        }
      }
      for (const auto& kv : extra_by_len) {
        const ExtraHit& hit = kv.second;
        auto existing = extra_match_info.find(hit.value);
        if (existing != extra_match_info.end() &&
            existing->second.is_correction &&
            existing->second.credibility >= hit.credibility) {
          continue;
        }
        matches.push_back({hit.value, hit.len});
        extra_match_info[hit.value] = VariantMatchInfo{true, hit.credibility};
      }
    }
    size_t leading_gap = begin_pos - current_pos;
    if (!matches.empty()) {
      auto& end_vertices(graph->edges[current_pos]);
      for (const auto& m : matches) {
        if (m.length == 0)
          continue;
        size_t end_pos = current_pos + leading_gap + m.length;
        // consume trailing delimiters
        while (end_pos < input.length() &&
               delimiters_.find(input[end_pos]) != string::npos)
          ++end_pos;
        DLOG(INFO) << "end_pos: " << end_pos;
        bool matches_input = (current_pos == 0 && end_pos == input.length());
        SpellingMap& spellings(end_vertices[end_pos]);
        SpellingType end_vertex_type = kInvalidSpelling;
        // when spelling algebra is enabled,
        // a spelling evaluates to a set of syllables;
        // otherwise, it resembles exactly the syllable itself.
        SpellingAccessor accessor(prism.QuerySpelling(m.value));
        while (!accessor.exhausted()) {
          SyllableId syllable_id = accessor.syllable_id();
          EdgeProperties props(accessor.properties());
          if (strict_spelling_ && matches_input &&
              props.type != kNormalSpelling) {
            // disqualify fuzzy spelling or abbreviation as single word
          } else {
            props.end_pos = end_pos;
            // add a syllable with properties to the edge's
            // spelling-to-syllable map
            auto extra_it = extra_match_info.find(m.value);
            if (extra_it != extra_match_info.end()) {
              if (extra_it->second.is_correction) {
                props.is_correction = true;
                props.credibility = extra_it->second.credibility;
              } else {
                // alpha75 变体尾巴：已越过被改位置，按正常边继续（不占纠错预算）
                props.is_correction = false;
                props.credibility = 0.0;
              }
            } else if (allow_static_correction &&
                       props.type != kAbbreviation &&
                       exact_match_syllables.find(m.value) ==
                           exact_match_syllables.end()) {
              props.is_correction = true;
              props.credibility = kCorrectionCredibility;
            }
            auto it = spellings.find(syllable_id);
            if (it == spellings.end()) {
              spellings.insert({syllable_id, props});
            } else if (props.is_correction && !it->second.is_correction) {
              // 已有精确/简拼匹配，不让纠错边污染其类型或属性
            } else if (!props.is_correction && it->second.is_correction) {
              it->second = props;
            } else {
              it->second.type = (std::min)(it->second.type, props.type);
            }
            // let end_vertex_type be the best (smaller) type of spelling
            // that ends at the vertex
            if (end_vertex_type > props.type && !props.is_correction) {
              end_vertex_type = props.type;
            }
          }
          accessor.Next();
        }
        if (spellings.empty()) {
          DLOG(INFO) << "not spelled.";
          end_vertices.erase(end_pos);
          continue;
        }
        // find the best common type in a path up to the end vertex
        // eg. pinyin "shurfa" has vertex type kNormalSpelling at position 3,
        // kAbbreviation at position 4 and kAbbreviation at position 6
        if (end_vertex_type < vertex.second) {
          end_vertex_type = vertex.second;
        }
        queue.push(Vertex{end_pos, end_vertex_type});
        DLOG(INFO) << "added to syllable graph, edge: [" << current_pos << ", "
                   << end_pos << ")";
      }
    }
  }

  DLOG(INFO) << "remove stale vertices and edges";
  set<int> good;
  good.insert(farthest);
  // fuzzy spellings are immune to invalidation by normal spellings
  SpellingType last_type =
      (std::max)(graph->vertices[farthest], kFuzzySpelling);
  for (int i = farthest - 1; i >= 0; --i) {
    if (graph->vertices.find(i) == graph->vertices.end())
      continue;
    // remove stale edges
    for (auto j = graph->edges[i].begin(); j != graph->edges[i].end();) {
      if (good.find(j->first) == good.end()) {
        // not connected
        graph->edges[i].erase(j++);
        continue;
      }
      // remove disqualified syllables (eg. matching abbreviated spellings)
      // when there is a path of more favored type
      SpellingType edge_type = kInvalidSpelling;
      for (auto k = j->second.begin(); k != j->second.end();) {
        if (k->second.is_correction) {
          ++k;
          continue;  // Don't care correction edges
        }
        if (k->second.type > last_type) {
          j->second.erase(k++);
        } else {
          if (k->second.type < edge_type)
            edge_type = k->second.type;
          ++k;
        }
      }
      if (j->second.empty()) {
        graph->edges[i].erase(j++);
      } else {
        if (edge_type < kAbbreviation)
          CheckOverlappedSpellings(graph, i, j->first);
        ++j;
      }
    }
    if (graph->vertices[i] > last_type || graph->edges[i].empty()) {
      DLOG(INFO) << "remove stale vertex at " << i;
      graph->vertices.erase(i);
      graph->edges.erase(i);
      continue;
    }
    // keep the valid vertex
    good.insert(i);
  }

  if (enable_completion_ && farthest < input.length()) {
    DLOG(INFO) << "completion enabled";
    const size_t kExpandSearchLimit = 512;
    vector<Prism::Match> keys;
    prism.ExpandSearch(input.substr(farthest), &keys, kExpandSearchLimit);
    if (!keys.empty()) {
      size_t current_pos = farthest;
      size_t end_pos = input.length();
      size_t code_length = end_pos - current_pos;
      auto& end_vertices(graph->edges[current_pos]);
      auto& spellings(end_vertices[end_pos]);
      for (const auto& m : keys) {
        if (m.length < code_length)
          continue;
        // when spelling algebra is enabled,
        // a spelling evaluates to a set of syllables;
        // otherwise, it resembles exactly the syllable itself.
        SpellingAccessor accessor(prism.QuerySpelling(m.value));
        while (!accessor.exhausted()) {
          SyllableId syllable_id = accessor.syllable_id();
          SpellingProperties props = accessor.properties();
          if (props.type < kAbbreviation) {
            props.type = kCompletion;
            props.credibility += kCompletionPenalty;
            props.end_pos = end_pos;
            // add a syllable with properties to the edge's
            // spelling-to-syllable map
            spellings.insert({syllable_id, props});
          }
          accessor.Next();
        }
      }
      if (spellings.empty()) {
        DLOG(INFO) << "no completion could be made.";
        end_vertices.erase(end_pos);
      } else {
        DLOG(INFO) << "added to syllable graph, completion: [" << current_pos
                   << ", " << end_pos << ")";
        farthest = end_pos;
      }
    }
  }

  graph->input_length = input.length();
  graph->interpreted_length = farthest;
  DLOG(INFO) << "input length: " << graph->input_length;
  DLOG(INFO) << "syllabified length: " << graph->interpreted_length;

  Transpose(graph);

  if (perf_on) {
    const uint64_t total = wanwen_perf::nowNs() - perf_t0;
    wanwen_perf::addBuildGraph(total > perf_tol ? total - perf_tol : 0);
  }
  return farthest;
}

void Syllabifier::CheckOverlappedSpellings(SyllableGraph* graph,
                                           size_t start,
                                           size_t end) {
  if (!graph || graph->edges.find(start) == graph->edges.end())
    return;
  // if "Z" = "YX", mark the vertex between Y and X an ambiguous syllable joint
  auto& y_end_vertices(graph->edges[start]);
  // enumerate Ys
  for (const auto& y : y_end_vertices) {
    size_t joint = y.first;
    if (joint >= end)
      break;
    // test X
    if (graph->edges.find(joint) == graph->edges.end())
      continue;
    auto& x_end_vertices(graph->edges[joint]);
    for (auto& x : x_end_vertices) {
      if (x.first < end)
        continue;
      if (x.first == end) {
        // discourage syllables at an ambiguous joint
        // bad cases include pinyin syllabification "niju'ede"
        for (auto& spelling : x.second) {
          // 這條邊（X）相對於起點構成歧義
          spelling.second.ambiguous_source_positions.insert(start);
        }
        graph->vertices[joint] = kAmbiguousSpelling;
        DLOG(INFO) << "ambiguous syllable joint at position " << joint << ".";
      }
      break;
    }
  }
}

void Syllabifier::Transpose(SyllableGraph* graph) {
  for (const auto& start : graph->edges) {
    auto& index(graph->indices[start.first]);
    for (const auto& end : boost::adaptors::reverse(start.second)) {
      for (const auto& spelling : end.second) {
        SyllableId syll_id = spelling.first;
        index[syll_id].push_back(&spelling.second);
      }
    }
  }
}

void Syllabifier::EnableCorrection(Corrector* corrector) {
  corrector_ = corrector;
}

}  // namespace rime
