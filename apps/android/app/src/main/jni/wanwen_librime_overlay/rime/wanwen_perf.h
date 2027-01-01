// SPDX-FileCopyrightText: 2026 Wanwen IME
// SPDX-License-Identifier: GPL-3.0-or-later
//
// 轻量性能探针（仅 L2 instrumentation 打开；正式使用默认关闭，只有一次
// thread_local bool 分支，无日志、无分配）。C++17 inline thread_local：
// librime-static 与 rime_jni 链接进同一个 librime_jni.so，共用同一实例。
#ifndef WANWEN_PERF_H_
#define WANWEN_PERF_H_

#include <chrono>
#include <cstdint>

namespace wanwen_perf {

enum Stage {
  kBuildGraph = 0,
  kTolerance = 1,
  kPrepare = 2,
  kPoet = 3,
};

struct Counters {
  uint64_t build_graph_ns = 0;
  uint64_t tolerance_ns = 0;
  uint64_t prepare_ns = 0;
  uint64_t poet_ns = 0;
  uint64_t compose_calls = 0;
};

inline thread_local bool enabled_ = false;
inline thread_local Counters counters_;

inline bool isEnabled() {
  return enabled_;
}

inline void setEnabled(bool enabled) {
  enabled_ = enabled;
  if (enabled) counters_ = Counters{};
}

inline void reset() {
  counters_ = Counters{};
}

inline uint64_t nowNs() {
  return std::chrono::duration_cast<std::chrono::nanoseconds>(
             std::chrono::steady_clock::now().time_since_epoch())
      .count();
}

inline void addStage(Stage stage, uint64_t ns) {
  switch (stage) {
    case kBuildGraph:
      counters_.build_graph_ns += ns;
      break;
    case kTolerance:
      counters_.tolerance_ns += ns;
      break;
    case kPrepare:
      counters_.prepare_ns += ns;
      break;
    case kPoet:
      counters_.poet_ns += ns;
      break;
  }
}

inline void addBuildGraph(uint64_t ns) {
  counters_.build_graph_ns += ns;
}

inline void addTolerance(uint64_t ns) {
  counters_.tolerance_ns += ns;
}


inline void addCompose() {
  ++counters_.compose_calls;
}

inline Counters snapshot() {
  return counters_;
}

class ScopedTimer {
 public:
  explicit ScopedTimer(Stage stage)
      : stage_(stage), enabled_(isEnabled()), start_(enabled_ ? nowNs() : 0) {}

  ~ScopedTimer() {
    if (enabled_) addStage(stage_, nowNs() - start_);
  }

  ScopedTimer(const ScopedTimer&) = delete;
  ScopedTimer& operator=(const ScopedTimer&) = delete;

 private:
  Stage stage_;
  bool enabled_;
  uint64_t start_;
};

}  // namespace wanwen_perf

#endif  // WANWEN_PERF_H_
