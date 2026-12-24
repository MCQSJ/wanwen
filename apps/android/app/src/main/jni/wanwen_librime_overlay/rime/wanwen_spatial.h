// SPDX-FileCopyrightText: 2026 Wanwen IME
// SPDX-License-Identifier: GPL-3.0-or-later
//
// alpha75 落点坐标级联合纠错：Kotlin 侧把「落点亚军字母」按当前组合串位置传进来，
// C++ 音节图在对应位置生成一条低惩罚替代字母边，交给语言模型联合打分。
#ifndef WANWEN_SPATIAL_H_
#define WANWEN_SPATIAL_H_

#include <algorithm>
#include <cmath>
#include <cstddef>
#include <mutex>
#include <string>
#include <unordered_map>

namespace wanwen_spatial {

constexpr double kDefaultCredibility = -1.6094379124341003;  // log(0.2)
constexpr double kMinCredibility = -5.8;
constexpr double kMaxCredibility = -0.5;

struct SpatialHint {
  char alt;
  double credibility;
};

inline std::mutex& mutex() {
  static std::mutex m;
  return m;
}

inline std::unordered_map<size_t, SpatialHint>& hints() {
  static std::unordered_map<size_t, SpatialHint> h;
  return h;
}

inline void setHint(int position,
                    int alt_char,
                    double credibility = kDefaultCredibility) {
  if (position < 0) return;
  char c = static_cast<char>(alt_char);
  if (c < 'a' || c > 'z') return;
  const double safe_cred =
      std::isfinite(credibility)
          ? std::clamp(credibility, kMinCredibility, kMaxCredibility)
          : kDefaultCredibility;
  std::lock_guard<std::mutex> lock(mutex());
  hints()[static_cast<size_t>(position)] = SpatialHint{c, safe_cred};
}

inline void clearHint(int position) {
  if (position < 0) return;
  std::lock_guard<std::mutex> lock(mutex());
  hints().erase(static_cast<size_t>(position));
}

inline void clearAll() {
  std::lock_guard<std::mutex> lock(mutex());
  hints().clear();
}

inline std::unordered_map<size_t, SpatialHint> snapshot() {
  std::lock_guard<std::mutex> lock(mutex());
  return hints();
}

}  // namespace wanwen_spatial

#endif  // WANWEN_SPATIAL_H_
