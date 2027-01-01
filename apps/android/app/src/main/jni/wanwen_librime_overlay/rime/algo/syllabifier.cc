//
// Copyright RIME Developers
// Distributed under the BSD License
//
// 2011-07-12 Zou Xu <zouivex@gmail.com>
// 2012-02-11 GONG Chen <chen.sst@gmail.com>
//
#include <algorithm>
#include <cstdint>
#include <queue>
#include <string_view>
#include <unordered_set>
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
// 方案 A 统一惩罚阶梯（对齐 calculus.cc 真实 kAbbreviationPenalty = -0.693）：
//   全拼 (0.0) > 单简拼 (-0.693) > 双简拼 (-1.386)
//   > 落点缝隙 (-1.55) / 换位 (-1.60) / 叠字折叠 (-1.60)
//   > 邻键单错拼 (-2.00, len>=5 & syll>=3) > 落点外缘 (-3.40) > 通用静态纠错 (-5.80)
const double kCorrectionCredibility = -5.8;
// alpha75：落点亚军 / 双拇指错拼边。严格低于单简拼 -0.693（含 3+ 音节成词加成 +0.70 后仍低于 -0.693）。
const double kSpatialCredibility = -1.6094379124341003;    // log(0.2)
const double kTransposeCredibility = -1.6;
const double kFoldCredibility = -1.6;
// 邻键单错拼（仅在整串切不通的静态纠错窗口内生效；严格低于单简拼 -0.693）
const double kAdjacentCorrectionCredibility = -2.0;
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
  // 统一原则（修复全拼+简拼误判）：
  // 1) 仅当输入能由「真全拼音节」（kNormalSpelling && !is_correction，排除 zh/ch/sh 与单辅音）
  //    无断层切通时，才视为完整合法拼音并关闭静态纠错；
  // 2) 短纯简拼（len<=3，或 len<=5 且全为合法单字母声母、无 >=2 字母全拼音节）强制保护防误纠；
  // 3) 真实触控落点亚军空间边在 active_corrector 下始终生效。
  auto is_full_syllable_value = [&](const string& key, int value) -> bool {
    if (key.empty()) return false;
    auto is_vowel = [](char c) -> bool {
      return c == 'a' || c == 'e' || c == 'i' || c == 'o' || c == 'u' ||
             c == 'v';
    };
    if (key.size() == 1) {
      if (key[0] != 'a' && key[0] != 'e' && key[0] != 'o') return false;
    } else {
      bool has_vowel = false;
      for (char c : key) {
        if (is_vowel(c)) {
          has_vowel = true;
          break;
        }
      }
      if (!has_vowel) return false;
      // 拦截 prism 派生错拼伪声母（如 hna/bna/nha/sge 等），
      // 防止二次换位误拼把 nhao 扭成 nha→hna→含哦。
      if (!is_vowel(key[0]) && !is_vowel(key[1])) {
        const bool valid_digraph =
            key[1] == 'h' && (key[0] == 'z' || key[0] == 'c' || key[0] == 's');
        if (!valid_digraph) return false;
      }
    }
    for (auto accessor = prism.QuerySpelling(value); !accessor.exhausted();
         accessor.Next()) {
      auto props = accessor.properties();
      if (props.type == kNormalSpelling && !props.is_correction) {
        return true;
      }
    }
    return false;
  };
  auto is_full_syllable_key = [&](const string& key, int* out_val = nullptr) -> bool {
    int value = -1;
    if (!prism.GetValue(key, &value)) return false;
    if (!is_full_syllable_value(key, value)) return false;
    if (out_val) *out_val = value;
    return true;
  };
  auto is_single_abbrev = [&](char ch) -> bool {
    if (ch < 'a' || ch > 'z') return false;
    string one(1, ch);
    int value = -1;
    if (!prism.GetValue(one, &value)) return false;
    for (auto accessor = prism.QuerySpelling(value); !accessor.exhausted();
         accessor.Next()) {
      auto props = accessor.properties();
      if (props.type == kAbbreviation && !props.is_correction) {
        return true;
      }
    }
    return false;
  };
  auto make_pair_key = [](int value, size_t len) -> uint64_t {
    return (static_cast<uint64_t>(static_cast<uint32_t>(value)) << 32) |
           static_cast<uint64_t>(static_cast<uint32_t>(len));
  };

  bool whole_input_segmentable = false;
  bool is_pure_abbrev_guard = false;
  if (active_corrector && input.size() <= 64) {
    const size_t max_len =
        (std::min)(prism.max_key_length(), static_cast<size_t>(8));
    std::vector<char> reachable(input.size() + 1, 0);
    reachable[0] = 1;
    for (size_t i = 0; i < input.size(); ++i) {
      if (!reachable[i]) continue;
      if (delimiters_.find(input[i]) != string::npos) {
        reachable[i + 1] = 1;
        continue;
      }
      for (size_t len = 1; len <= max_len && i + len <= input.size(); ++len) {
        if (is_full_syllable_key(input.substr(i, len))) {
          reachable[i + len] = 1;
        }
      }
    }
    whole_input_segmentable = reachable[input.size()] != 0;

    if (!whole_input_segmentable) {
      if (input.size() <= 3) {
        is_pure_abbrev_guard = true;
      } else if (input.size() <= 5) {
        bool all_initials = true;
        bool has_full_syll = false;
        for (size_t i = 0; i < input.size(); ++i) {
          if (!is_single_abbrev(input[i])) {
            all_initials = false;
            break;
          }
        }
        if (all_initials) {
          for (size_t i = 0; i < input.size() && !has_full_syll; ++i) {
            for (size_t len = 2; len <= max_len && i + len <= input.size();
                 ++len) {
              if (is_full_syllable_key(input.substr(i, len))) {
                has_full_syll = true;
                break;
              }
            }
          }
          if (!has_full_syll) {
            is_pure_abbrev_guard = true;
          }
        }
      }
    }
  }
  const bool allow_static_correction =
      active_corrector && !whole_input_segmentable && !is_pure_abbrev_guard;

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
    std::unordered_set<uint64_t> exact_match_pairs;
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
      bool is_spatial_hint;
      double credibility;
    };
    std::unordered_map<uint64_t, VariantMatchInfo> extra_match_info;
    // 检测当前片段前缀是否存在连续相同元音（如 meeiyou / keeyi / zaaoshang / xieexie / shoouji）：
    // 单个 a/e/o 是合法零声母音节，会使 whole_input_segmentable 误判整串合法而跳过叠字折叠。
    bool has_adjacent_dup_vowel = false;
    if (active_corrector && !is_pure_abbrev_guard && input.size() <= 64) {
      const size_t vlimit = (std::min)(current_input.size(), static_cast<size_t>(8));
      for (size_t vi = 0; vi + 1 < vlimit; ++vi) {
        char ch = current_input[vi];
        if (ch == current_input[vi + 1] &&
            (ch == 'a' || ch == 'e' || ch == 'i' || ch == 'o' || ch == 'u')) {
          has_adjacent_dup_vowel = true;
          break;
        }
      }
    }
    if (allow_static_correction ||
        (active_corrector && (!extra_spatial_snapshot.empty() || has_adjacent_dup_vowel))) {
      for (auto& m : matches) {
        exact_match_pairs.insert(make_pair_key(m.value, m.length));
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
        // 严禁把单字母尾简拼（如 s/d/w/r/p/k）改成单元音（如 a/e/o），
        // 避免 wozhengzaices → 我正在册啊（应保持 c+e+s）。
        if (m.second.length <= 1) {
          continue;
        }
        // 混合全拼+简拼场景保护：两个纯辅音简拼（如 ws/zs/dh/cg/tw/ms/fb）
        // 绝不经 ToleranceSearch 强改成 2 字母全拼（如 wa/za/sh/ch/te/ma）；
        // 真实汉语双字母全拼音节（除 ng 外）均含元音。
        if (m.second.length == 2 && current_input.size() >= 2 &&
            is_single_abbrev(current_input[0]) &&
            is_single_abbrev(current_input[1])) {
          continue;
        }
        // 若当前片段本身已是合法完整全拼音节（如 gaohaol 中的 gao/hao、zhuhaol 中的 zhu），
        // 严禁静态 ToleranceSearch 无物理落点依据地把它篡改成别的音节
        //（如 hao→hso=shou 变「高手来/吸收了」、gao→hao 变「好好练」、zhu→zhi 变「治好了」）；
        // 真实手滑偏键缝仍由下方的物理 spatial_hints 负责翻案。
        if (m.second.length >= 2 &&
            is_full_syllable_key(string(current_input.data(), m.second.length))) {
          continue;
        }
        // 全拼+简拼叠声母混打保护（如 zhe+m+ming、ni+m+ming、wo+m+men）：
        // 仅在跨界双写同字母且前 length-1 字符是合法完整音节时跳过静态 ToleranceSearch，
        // 既避免 zhem→zhen 抢成「真名」，又保住 jimtian→今天 等非叠声母邻键纠错。
        if (m.second.length >= 3 && m.second.length < current_input.size() &&
            current_input[m.second.length - 1] == current_input[m.second.length] &&
            is_full_syllable_key(
                string(current_input.data(), m.second.length - 1)) &&
            is_single_abbrev(current_input[m.second.length - 1])) {
          continue;
        }
        for (auto accessor = prism.QuerySpelling(m.first);
             !accessor.exhausted(); accessor.Next()) {
          auto props = accessor.properties();
          if (props.type == kNormalSpelling && !props.is_correction) {
            const uint64_t pk = make_pair_key(m.first, m.second.length);
            if (exact_match_pairs.find(pk) == exact_match_pairs.end()) {
              matches.push_back({m.first, m.second.length});
              const bool mobile_typo_window =
                  input.size() >= 5 && input.size() <= 16 && m.second.length >= 3;
              const double cred =
                  m.second.distance <= 1
                      ? (mobile_typo_window
                             ? kAdjacentCorrectionCredibility
                             : kCorrectionCredibility)
                      : (m.second.distance <= 2 ? kMediumCorrectionCredibility
                                                : kCorrectionCredibility);
              extra_match_info[pk] = VariantMatchInfo{true, false, cred};
            }
            break;
          }
        }
      }
    }

    // 落点亚军空间边在 active_corrector 下始终生效（真手滑偏键缝照样可纠）；
    // 同元音连续重复折叠（aa/ee/ii/oo/uu）即使被单元音切通也允许参与打分；
    // 换位与辅音折叠在 allow_static_correction 下执行，仅跳过 (syllable_id, len) 完全相同的精确匹配。
    if (active_corrector &&
        (!extra_spatial_snapshot.empty() ||
         has_adjacent_dup_vowel ||
         (allow_static_correction && input.size() <= 64))) {
      struct ExtraHit {
        int value;
        size_t len;
        double credibility;
        int priority;
        bool is_spatial_hint;
      };
      std::unordered_map<size_t, ExtraHit> extra_by_len;
      auto consider = [&](int value, size_t orig_len, double credibility,
                          int priority, bool is_spatial_hint) {
        if (orig_len == 0 || orig_len > input.size() - begin_pos) return;
        if (exact_match_pairs.find(make_pair_key(value, orig_len)) !=
            exact_match_pairs.end()) {
          return;
        }
        auto it = extra_by_len.find(orig_len);
        if (it == extra_by_len.end() ||
            priority < it->second.priority ||
            (priority == it->second.priority &&
             credibility > it->second.credibility)) {
          extra_by_len[orig_len] = ExtraHit{value, orig_len, credibility,
                                            priority, is_spatial_hint};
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
          if (is_full_syllable_key(key, &value)) {
            consider(value, len, kv.second.credibility,
                     0 + static_cast<int>(kv.first - begin_pos), true);
          }
        }
      }
      if (allow_static_correction && input.size() <= 64) {
        // 2) 相邻两字母换位（覆盖当前音节的整个跨度）
        const size_t limit =
            (std::min)(max_prefix, input.size() - begin_pos);
        for (size_t len = 3; len <= limit; ++len) {
          string base = input.substr(begin_pos, len);
          if (is_full_syllable_key(base)) continue;
          for (size_t off = 0; off + 1 < len; ++off) {
            if (base[off] == base[off + 1]) continue;
            string key = base;
            std::swap(key[off], key[off + 1]);
            int value = -1;
            if (is_full_syllable_key(key, &value)) {
              consider(value, len, kTransposeCredibility,
                       20 + static_cast<int>(off), false);
            }
          }
        }
      }
      if ((allow_static_correction || has_adjacent_dup_vowel) &&
          !is_pure_abbrev_guard && input.size() <= 64) {
        const size_t limit =
            (std::min)(max_prefix, input.size() - begin_pos);
        // 3) 连续重复字母折叠（原跨度 len+1 → 拼写 len，len>=2 避开无意义单辅音）
        for (size_t len = 2; len < limit && len + 1 <= input.size() - begin_pos;
             ++len) {
          string base = input.substr(begin_pos, len + 1);
          if (is_full_syllable_key(base)) continue;
          for (size_t off = 0; off < len + 1 - 1; ++off) {
            if (base[off] != base[off + 1]) continue;
            const bool is_dup_vowel =
                base[off] == 'a' || base[off] == 'e' || base[off] == 'i' ||
                base[off] == 'o' || base[off] == 'u';
            // 非 allow_static_correction 态仅允许连续同元音折叠（避开 me+ei+you / ke+e+yi / sho+ou+ji 误拦），
            // 绝不触碰任何辅音（守住 zzai / kkan / ttian / zhemming 等简拼+全拼）。
            if (!allow_static_correction && !is_dup_vowel) continue;
            // 同声母首字母重复（off==0，如 zzai/kkan/ttian/sshi/xxiang/ddao）直接跳过：
            // 否则折叠边把尾顶点提升成 kFuzzySpelling，或打扰合法单声母 kAbbreviation 边。
            // 音节内部重复（off>0，如 niihao/miingtian/goongzuo）继续保留 kFoldCredibility。
            if (off == 0 && is_single_abbrev(base[0])) continue;
            // 末尾重复辅音（如 wann → wan+n 万能、tingg → ting+g 听过、xinn → xin+n 新年）：
            // 当折叠前子串本身已是完整音节且末尾字母是合法声母简拼时，保留合法 F+I 切分，
            // 避免单字纠错压过高频混拼词；同元音重复（niihao/miingtian/goongzuo）不受影响。
            if (off + 1 == len && !is_dup_vowel && is_single_abbrev(base[len])) continue;
            string key = base.substr(0, off) + base.substr(off + 1);
            int value = -1;
            if (is_full_syllable_key(key, &value)) {
              // 整串本身可由真全拼音节无断层切通时（如 xie+e+niu+zai 邪恶牛仔、
              // da+an+shi 答案是、qi+e+ge+shou 企鹅歌手、ya+an 雅安），
              // 对跨音节同元音折叠施加 kCorrectionCredibility (-5.8) 而非 -1.6：
              // 既护住合法零声母双元音词不被单字写/但/且劫持，又让真正手滑叠元音的高频整词
              //（谢谢 vs 邪恶+写 仍领先 +4.9 nats，没有/可以/早上 领先 >11 nats）继续胜出。
              const double fold_cred =
                  (!allow_static_correction || off == 0)
                      ? kCorrectionCredibility
                      : kFoldCredibility;
              consider(value, len + 1, fold_cred,
                       30 + static_cast<int>(off), false);
            }
          }
        }
      }
      for (const auto& kv : extra_by_len) {
        const ExtraHit& hit = kv.second;
        const uint64_t pk = make_pair_key(hit.value, hit.len);
        auto existing = extra_match_info.find(pk);
        if (existing != extra_match_info.end() &&
            existing->second.is_correction &&
            existing->second.credibility >= hit.credibility) {
          continue;
        }
        matches.push_back({hit.value, hit.len});
        extra_match_info[pk] =
            VariantMatchInfo{true, hit.is_spatial_hint, hit.credibility};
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
            const uint64_t match_pk = make_pair_key(m.value, m.length);
            auto extra_it = extra_match_info.find(match_pk);
            bool propagate_correction_vertex = false;
            if (extra_it != extra_match_info.end()) {
              if (extra_it->second.is_correction) {
                props.is_correction = true;
                props.credibility = extra_it->second.credibility;
                propagate_correction_vertex =
                    extra_it->second.is_spatial_hint ||
                    props.type == kNormalSpelling;
              } else {
                // alpha75 变体尾巴：已越过被改位置，按正常边继续（不占纠错预算）
                props.is_correction = false;
                props.credibility = 0.0;
              }
            } else if (allow_static_correction &&
                       props.type != kAbbreviation &&
                       exact_match_pairs.find(match_pk) ==
                           exact_match_pairs.end()) {
              props.is_correction = true;
              props.credibility = kCorrectionCredibility;
              propagate_correction_vertex = props.type == kNormalSpelling;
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
            // that ends at the vertex; allow spatial/normal correction edges
            // to propagate kFuzzySpelling so multi-syllable rescue paths are
            // not pruned as kInvalidSpelling.
            if (!props.is_correction) {
              if (end_vertex_type > props.type) {
                end_vertex_type = props.type;
              }
            } else if (propagate_correction_vertex) {
              // 统一不变量：任何纠错边（静态邻键、换位、叠字折叠、落点亚军，无论单音节还是多音节）
              // 最多传播 kAbbreviation 而非 kFuzzySpelling，绝不允许假纠错路径在剪枝阶段硬删
              // 用户真实敲出的合法 kAbbreviation 边（t+yan、z+guo、zi+j+de、da+b+fen、she+b 等）。
              // 纠错边自身豁免剪枝（is_correction），仍按惩罚阶梯公平竞争。
              const SpellingType corr_vertex_type = kAbbreviation;
              if (end_vertex_type > corr_vertex_type) {
                end_vertex_type = corr_vertex_type;
              }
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
