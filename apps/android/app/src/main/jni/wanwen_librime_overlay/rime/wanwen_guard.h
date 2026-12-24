// SPDX-FileCopyrightText: 2026 Wanwen IME
// SPDX-License-Identifier: GPL-3.0-or-later
//
// alpha74 引擎构图护栏：
// - 全局原子取消位：Kotlin 侧新按键入队时置位，消费新批次前复位；
// - 单次构图硬时间预算：ConcreteEngine::Compose 开始时设 deadline，
//   Table::Query 与 Poet 构图内循环定期检查，超时或被新按键打断时返回已搜得的部分合法结果。
// alpha75：热循环里不再读 thread_local（shared library 的 general-dynamic TLS 每次访问都要
// 走 __tls_get_addr，会让小串构图从 2ms 拖到 50ms+）；改为全局原子 deadline + 每 256 次取钟。
#ifndef WANWEN_GUARD_H_
#define WANWEN_GUARD_H_

#include <atomic>
#include <chrono>
#include <cstdint>

namespace wanwen_guard {

constexpr uint64_t kComposeBudgetUs = 150 * 1000;

inline std::atomic<bool> cancel_compose_{false};
inline std::atomic<uint64_t> budget_deadline_us_{0};

inline uint32_t& checkTick() {
  static uint32_t tick = 0;
  return tick;
}

inline uint64_t nowUs() {
  return static_cast<uint64_t>(
      std::chrono::duration_cast<std::chrono::microseconds>(
          std::chrono::steady_clock::now().time_since_epoch())
          .count());
}

inline void requestCancelCompose() {
  cancel_compose_.store(true, std::memory_order_release);
}

inline void resetCancelCompose() {
  cancel_compose_.store(false, std::memory_order_release);
}

inline bool isCancelRequested() {
  return cancel_compose_.load(std::memory_order_acquire);
}

/** RAII：一次 Compose 的时间预算（支持嵌套，保存/恢复上一层 deadline） */
class ComposeBudgetGuard {
 public:
  ComposeBudgetGuard() : previous_(budget_deadline_us_.load(std::memory_order_relaxed)) {
    budget_deadline_us_.store(nowUs() + kComposeBudgetUs, std::memory_order_relaxed);
  }
  ~ComposeBudgetGuard() {
    budget_deadline_us_.store(previous_, std::memory_order_relaxed);
  }
  ComposeBudgetGuard(const ComposeBudgetGuard&) = delete;
  ComposeBudgetGuard& operator=(const ComposeBudgetGuard&) = delete;

 private:
  uint64_t previous_;
};

/** 构图内循环检查点：被新按键取消，或已达到单次预算 */
inline bool shouldAbort() {
  if (cancel_compose_.load(std::memory_order_relaxed)) return true;
  const uint64_t deadline = budget_deadline_us_.load(std::memory_order_relaxed);
  if (deadline == 0) return false;
  if ((++checkTick() & 0xFFu) != 0u) return false;
  return nowUs() >= deadline;
}

}  // namespace wanwen_guard

#endif  // WANWEN_GUARD_H_
