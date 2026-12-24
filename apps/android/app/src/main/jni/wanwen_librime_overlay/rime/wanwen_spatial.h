// SPDX-FileCopyrightText: 2026 Wanwen IME
// SPDX-License-Identifier: GPL-3.0-or-later
//
// alpha75 落点坐标级联合纠错：Kotlin 侧把「落点亚军字母」按当前组合串位置传进来，
// C++ 音节图在对应位置生成一条低惩罚替代字母边，交给语言模型联合打分。
#ifndef WANWEN_SPATIAL_H_
#define WANWEN_SPATIAL_H_

#include <cstddef>
#include <mutex>
#include <string>
#include <unordered_map>

namespace wanwen_spatial {

inline std::mutex& mutex() {
  static std::mutex m;
  return m;
}

inline std::unordered_map<size_t, char>& hints() {
  static std::unordered_map<size_t, char> h;
  return h;
}

inline void setHint(int position, int alt_char) {
  if (position < 0) return;
  char c = static_cast<char>(alt_char);
  if (c < 'a' || c > 'z') return;
  std::lock_guard<std::mutex> lock(mutex());
  hints()[static_cast<size_t>(position)] = c;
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

inline std::unordered_map<size_t, char> snapshot() {
  std::lock_guard<std::mutex> lock(mutex());
  return hints();
}

}  // namespace wanwen_spatial

#endif  // WANWEN_SPATIAL_H_
