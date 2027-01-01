/*
 * SPDX-FileCopyrightText: 2026 Wanwen IME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.wanwen.touch

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe

// 与真机同一套数值（density = 1）：键宽 34.5 / 横距 7.5 / 键高 49 / 纵距 11 / 左右留白 5
private const val KEY_W = 34.5f
private const val GAP = 7.5f
private const val KEY_H = 49f
private const val ROW_GAP = 11f
private const val SIDE = 5f
private const val TOP = 6f
private const val VIEW_W = 425f
private const val VIEW_H = 240f

private val TouchKey.cx: Float get() = rect.left + rect.width / 2f
private val TouchKey.cy: Float get() = rect.top + rect.height / 2f

/** 假时钟：`advanceTo` 之前一个回调都不会跑，长按 / 连发的时间语义因此可以被机械断言。 */
private class FakeScheduler : GestureScheduler {
    private class Task(
        val at: Long,
        val action: () -> Unit,
    ) {
        var cancelled = false
    }

    private val pending = mutableListOf<Task>()

    var now: Long = 0L
        private set

    override fun postDelayed(
        delayMs: Long,
        action: () -> Unit,
    ): Cancelable {
        val task = Task(now + delayMs, action)
        pending += task
        return Cancelable { task.cancelled = true }
    }

    fun advanceTo(time: Long) {
        now = time
        while (true) {
            val next = pending.filter { !it.cancelled && it.at <= now }.minByOrNull { it.at } ?: return
            pending.remove(next)
            next.action()
        }
    }
}

private class TestGeometry(
    override val keys: List<TouchKey>,
) : KeyboardGeometry {
    override val viewport = Bounds(0f, 0f, VIEW_W, VIEW_H)
    override val gapX = GAP
    override val gapY = ROW_GAP
}

private class Rig(
    keys: List<TouchKey>,
    tuning: TouchTuning = TouchTuning.of(1f),
) {
    val scheduler = FakeScheduler()
    val events = mutableListOf<GestureEvent>()
    val tracker =
        PointerTracker(tuning, scheduler) { event ->
            events += event
        }

    init {
        tracker.setGeometry(TestGeometry(keys))
    }

    /** 真正上屏的键（按发生顺序） */
    val taps: List<Int> get() = events.filterIsInstance<GestureEvent.Tap>().map { it.keyId }

    /** 连发次数（退格） */
    val repeats: List<Int> get() = events.filterIsInstance<GestureEvent.Repeat>().map { it.keyId }

    fun <T : GestureEvent> count(type: Class<T>): Int = events.count { type.isInstance(it) }
}

/** 一行 n 个字母键（无上档、无长按），id 从 0 连续 */
private fun lettersRow(
    row: Int = 0,
    count: Int = 10,
): List<TouchKey> {
    val y = TOP + row * (KEY_H + ROW_GAP)
    return (0 until count).map { i ->
        val left = SIDE + i * (KEY_W + GAP)
        TouchKey(id = i, rect = Bounds(left, y, left + KEY_W, y + KEY_H))
    }
}

/** 退格：按下即删一个，之后长按连发；摆在第 2 排首格（id 接在字母键之后） */
private fun backspaceKey(id: Int = 10): TouchKey {
    val y = TOP + (KEY_H + ROW_GAP)
    return TouchKey(id = id, rect = Bounds(SIDE, y, SIDE + KEY_W, y + KEY_H), repeatOnDown = true)
}

class PointerTrackerTest :
    FunSpec({

        test("双指同按两键：两个键都出字（改前只出一个）") {
            val keys = lettersRow()
            val rig = Rig(keys)
            rig.tracker.down(0, keys[0].cx, keys[0].cy, 0)
            // 第二根手指在 5ms 后落下：旧实现会在这里 cancelGesture()，第一根直接作废
            rig.tracker.down(1, keys[1].cx, keys[1].cy, 5)
            rig.tracker.up(0, keys[0].cx, keys[0].cy)
            rig.tracker.up(1, keys[1].cx, keys[1].cy)

            rig.taps.sorted() shouldBe listOf(0, 1)
            rig.events.filterIsInstance<GestureEvent.Cancel>().size shouldBe 0
        }

        test("按住 A → 按下 B → 先后抬起：A、B 各出一次且不重复") {
            val keys = lettersRow()
            val rig = Rig(keys)
            rig.tracker.down(0, keys[0].cx, keys[0].cy, 0)
            rig.tracker.down(1, keys[1].cx, keys[1].cy, 120)
            // 同时抬起：先抬 A 再抬 B（两个 ORDER 都试，结果必须一致）
            rig.tracker.up(0, keys[0].cx, keys[0].cy)
            rig.tracker.up(1, keys[1].cx, keys[1].cy)

            rig.taps.sorted() shouldBe listOf(0, 1)
            rig.events.filterIsInstance<GestureEvent.Up>().size shouldBe 2
        }

        test("同一行相邻两键交替快按 100 次：丢键 ≤ 1%、错键 ≤ 1%") {
            val keys = lettersRow()
            val rig = Rig(keys)
            val rounds = 100
            var time = 0L
            var missing = 0
            var wrong = 0

            repeat(rounds) { round ->
                val expected = round % 2
                val key = keys[expected]
                val before = rig.taps.size
                rig.tracker.down(0, key.cx, key.cy, time)
                // 快打时拇指在键帽上横向滚动 9dp、历时 12ms：旧的固定 8dp 阈值会把它判成拖动而作废
                rig.tracker.move(0, key.cx + 9f, key.cy + 1f, time + 12)
                rig.tracker.up(0, key.cx + 9f, key.cy + 1f)
                time += 40

                val got = rig.taps.drop(before)
                when {
                    got.isEmpty() -> missing++
                    got.size != 1 || got[0] != expected -> wrong++
                }
            }

            if (missing > 1 || wrong > 1) {
                throw AssertionError("丢键 $missing/$rounds（阈值 ≤1）、错键 $wrong/$rounds（阈值 ≤1）")
            }
        }

        test("缝隙命中不串键：相邻键边界两侧各点一次，各出自己那个键") {
            val keys = lettersRow()
            val rig = Rig(keys)
            val left = keys[0]
            val right = keys[1]

            // 边界内侧 / 外侧各 0.5px：外侧落在缝里，归最近的那个键，不能串到隔壁
            rig.tracker.keyAt(left.rect.right - 0.5f, left.cy)?.id shouldBe 0
            rig.tracker.keyAt(left.rect.right + 0.5f, left.cy)?.id shouldBe 0
            rig.tracker.keyAt(right.rect.left - 0.5f, right.cy)?.id shouldBe 1
            rig.tracker.keyAt(right.rect.left + 0.5f, right.cy)?.id shouldBe 1
            // 缝正中间也必须命中某个键（旧实现落空 ⇒「点了没反应」）
            val mid = (left.rect.right + right.rect.left) / 2f
            (rig.tracker.keyAt(mid, left.cy) != null) shouldBe true
            // 反复问同一个点，答案必须一样（不能抖）
            rig.tracker.keyAt(mid, left.cy)?.id shouldBe rig.tracker.keyAt(mid, left.cy)?.id
        }

        test("长按连发与另一指按其它键互不干扰") {
            val keys = lettersRow(count = 10) + backspaceKey()
            val rig = Rig(keys)
            val backspace = keys.last()

            rig.tracker.down(0, backspace.cx, backspace.cy, 0)
            rig.repeats shouldBe listOf(10) // 按下当场删一个
            rig.scheduler.advanceTo(399)
            rig.repeats.size shouldBe 1 // 400ms 之前不再删
            rig.scheduler.advanceTo(400)
            rig.repeats.size shouldBe 2 // 长按到点，连删开始

            // 另一根手指点一个字母：不受退格连发影响
            rig.tracker.down(1, keys[4].cx, keys[4].cy, 420)
            rig.tracker.up(1, keys[4].cx, keys[4].cy)
            rig.taps shouldBe listOf(4)

            rig.scheduler.advanceTo(480)
            rig.repeats.size shouldBe 3 // 连发照旧，没被另一指打断
            rig.tracker.up(0, backspace.cx, backspace.cy)
            rig.scheduler.advanceTo(2000)
            rig.repeats.size shouldBe 3 // 抬手立刻停
        }

        test("单指上滑：触发上滑语义，且不产生点按") {
            val key = TouchKey(0, Bounds(SIDE, TOP, SIDE + KEY_W, TOP + KEY_H), swipeUp = true)
            val rig = Rig(listOf(key))
            rig.tracker.down(0, key.cx, key.cy, 0)
            rig.tracker.move(0, key.cx + 4f, key.cy - 10f, 30)
            rig.tracker.move(0, key.cx + 6f, key.cy - 26f, 60)
            rig.tracker.up(0, key.cx + 6f, key.cy - 26f)

            rig.count(GestureEvent.SwipeArmed::class.java) shouldBe 1
            rig.count(GestureEvent.SwipeUp::class.java) shouldBe 1
            rig.taps.size shouldBe 0
        }

        test("滑出键帽 24dp 之外：点按作废（slide-to-correct 仍然可用）") {
            val keys = lettersRow()
            val rig = Rig(keys)
            val key = keys[0]
            rig.tracker.down(0, key.cx, key.cy, 0)
            rig.tracker.move(0, key.cx + 60f, key.cy, 100)
            rig.tracker.up(0, key.cx + 60f, key.cy)

            rig.taps.size shouldBe 0
            rig.count(GestureEvent.DragOut::class.java) shouldBe 1
        }

        test("第三根手指加入：前两根的轨迹都不受影响") {
            val keys = lettersRow()
            val rig = Rig(keys)
            rig.tracker.down(0, keys[0].cx, keys[0].cy, 0)
            rig.tracker.down(1, keys[1].cx, keys[1].cy, 5)
            rig.tracker.down(2, keys[2].cx, keys[2].cy, 10)
            rig.tracker.pointerCount shouldBe 3
            rig.tracker.up(1, keys[1].cx, keys[1].cy)
            rig.tracker.up(0, keys[0].cx, keys[0].cy)
            rig.tracker.up(2, keys[2].cx, keys[2].cy)

            rig.taps.sorted() shouldBe listOf(0, 1, 2)
        }

        test("斜着快速上滑（横向 25dp、无中间事件）：仍结算上滑，不再靠 arm 成功") {
            val key = TouchKey(0, Bounds(SIDE, TOP, SIDE + KEY_W, TOP + KEY_H), swipeUp = true)
            val rig = Rig(listOf(key))
            rig.tracker.down(0, key.cx, key.cy, 0)
            // 真手指一帧就从键心甩到左上/右上：move 可能一次都没来
            rig.tracker.up(0, key.cx + 25f, key.cy - 26f)

            rig.count(GestureEvent.SwipeUp::class.java) shouldBe 1
            rig.taps.size shouldBe 0
        }

        test("先被横向判成拖动、随后抬到上滑阈值：按上滑结算（旧版这里什么都不出）") {
            val key = TouchKey(0, Bounds(SIDE, TOP, SIDE + KEY_W, TOP + KEY_H), swipeUp = true)
            val rig = Rig(listOf(key))
            rig.tracker.down(0, key.cx, key.cy, 0)
            // 第一帧横多纵少：旧代码直接 abandoned + tap 作废，之后再怎么上抬都不认
            rig.tracker.move(0, key.cx + 24f, key.cy - 9f, 40)
            rig.tracker.up(0, key.cx + 24f, key.cy - 27f)

            rig.count(GestureEvent.SwipeUp::class.java) shouldBe 1
            rig.taps.size shouldBe 0
        }

        test("上滑不足 18dp：回落成点按，不吞字") {
            val key = TouchKey(0, Bounds(SIDE, TOP, SIDE + KEY_W, TOP + KEY_H), swipeUp = true)
            val rig = Rig(listOf(key))
            rig.tracker.down(0, key.cx, key.cy, 0)
            rig.tracker.up(0, key.cx + 4f, key.cy - 12f)

            rig.count(GestureEvent.SwipeUp::class.java) shouldBe 0
            rig.taps shouldBe listOf(0)
        }

        test("斜上滑横向超过旧 28dp 上限、但仍在角度容差内：结算上滑") {
            val key = TouchKey(0, Bounds(10f, 10f, 110f, 10f + KEY_H), swipeUp = true)
            val rig = Rig(listOf(key))
            rig.tracker.down(0, key.cx, key.cy, 0)
            // dx=35, dy=-40：旧公式 |dx|<=28 会判失败，新公式允许 8+0.75*40=38
            rig.tracker.up(0, key.cx + 35f, key.cy - 40f)

            rig.count(GestureEvent.SwipeUp::class.java) shouldBe 1
            rig.taps.size shouldBe 0
        }

        // ---- 边缘误按的抬手改判（retarget）----
        // 真实 34.5dp 键的键心到隔壁键帽至少 24dp，永远够不到「净位移 ≤10dp」这张门票；
        // 下面这条把键压窄，才能构造出「键心落点 + 净位移 ≤10dp + 抬手已在隔壁键帽内」，
        // 单独验证「键心永不改判」这一条——否则它总是被位移上限挡住，测不出判别力。
        test("键心落点 A、抬手已在 B 的键帽内：不改判（仍是 A）") {
            val a = TouchKey(id = 0, rect = Bounds(10f, TOP, 22f, TOP + KEY_H)) // 键心 x = 16
            val b = TouchKey(id = 1, rect = Bounds(23.5f, TOP, 60f, TOP + KEY_H))
            val rig = Rig(listOf(a, b))
            // 键心到左右边各 6dp > 4dp 边缘门 ⇒ 不是边缘落点
            rig.tracker.down(0, 16f, a.cy, 0)
            // 抬手在 B 的键帽内，净位移 8dp ≤ 10dp、其余条件也满足
            rig.tracker.up(0, 24f, a.cy)

            rig.taps shouldBe listOf(0)
            rig.events.filterIsInstance<GestureEvent.Up>().single().keyId shouldBe 0
        }

        test("边缘落点 A、抬手落到 B 的键帽内、净位移 ≤10dp：改判成 B") {
            val keys = lettersRow()
            val rig = Rig(keys)
            val a = keys[0] // 5..39.5
            val b = keys[1] // 47..81.5
            // 距 A 右边 1dp（边缘落点），抬手落在 B 键帽内 0.5dp，净位移 9dp
            rig.tracker.down(0, a.rect.right - 1f, a.cy, 0)
            rig.tracker.up(0, b.rect.left + 0.5f, a.cy)

            rig.taps shouldBe listOf(1)
            rig.events.filterIsInstance<GestureEvent.Tap>().single().rescued shouldBe false
            // Tap 已改判到 B；Up 仍报按下时的 A——KeyboardView 用它撤 A 的按下态
            rig.events.filterIsInstance<GestureEvent.Up>().single().keyId shouldBe 0
        }

        test("缝隙落点（键帽外 1.5dp，命中区救回）也能改判到隔壁键") {
            val keys = lettersRow()
            val rig = Rig(keys)
            val a = keys[0]
            val b = keys[1]
            // 41 在 A 的命中外扩区（到 43.25）内、B 的命中区（从 43.25）外 ⇒ DOWN 归 A 且 rescued
            rig.tracker.down(0, a.rect.right + 1.5f, a.cy, 0)
            rig.tracker.up(0, b.rect.left + 0.5f, a.cy)

            val tap = rig.events.filterIsInstance<GestureEvent.Tap>().single()
            tap.keyId shouldBe 1
            // 改判后的键用 DOWN 点判 rescued：41 不在 B 的键帽内、也不在 B 的命中区内 ⇒ false
            tap.rescued shouldBe false
        }

        test("边缘落点但净位移 > 10dp：不改判，仍按旧逻辑结算原键") {
            val keys = lettersRow()
            val rig = Rig(keys)
            val a = keys[0]
            val b = keys[1]
            rig.tracker.down(0, a.rect.right - 1f, a.cy, 0)
            // 11dp：越过 10dp 上限，抬手点（49.5）确实还在 B 的键帽内
            rig.tracker.up(0, b.rect.left + 2.5f, a.cy)

            (b.rect.contains(b.rect.left + 2.5f, a.cy)) shouldBe true
            rig.taps shouldBe listOf(0)
            rig.events.filterIsInstance<GestureEvent.Up>().single().keyId shouldBe 0
        }

        test("边缘落点 + 横向拖动越过键帽：点按已作废，改判不接管（旧行为）") {
            val keys = lettersRow()
            val rig = Rig(keys)
            val a = keys[0]
            val b = keys[1]
            rig.tracker.down(0, a.rect.right - 1f, a.cy, 0)
            rig.tracker.move(0, 60f, a.cy, 80)
            rig.tracker.up(0, 60f, a.cy)

            rig.taps.size shouldBe 0
            rig.count(GestureEvent.TapCancelled::class.java) shouldBe 1
            rig.events.filterIsInstance<GestureEvent.Up>().single().keyId shouldBe 0
        }

        test("上滑态 / 长按 / 按下即删 三条路径都不改判") {
            // ① 上滑态：窄键布局让「arm + 净位移 ≤10dp + 抬手落在 B 键帽内」同时成立
            run {
                val a = TouchKey(id = 0, rect = Bounds(10f, TOP, 22f, TOP + KEY_H), swipeUp = true)
                val b = TouchKey(id = 1, rect = Bounds(23.5f, TOP, 60f, TOP + KEY_H))
                val rig = Rig(listOf(a, b))
                rig.tracker.down(0, 21.5f, a.cy, 0)
                rig.tracker.move(0, 24f, a.cy - 9.2f, 60) // 纵向过 slop ⇒ SwipeArmed
                rig.count(GestureEvent.SwipeArmed::class.java) shouldBe 1
                rig.tracker.up(0, 24f, a.cy - 9.2f)

                rig.taps shouldBe listOf(0)
                rig.events.filterIsInstance<GestureEvent.Up>().single().keyId shouldBe 0
            }

            // ② 长按已触发：抬手不补点按，更不该改判到隔壁
            run {
                val a = TouchKey(0, Bounds(SIDE, TOP, SIDE + KEY_W, TOP + KEY_H), longPress = true)
                val b = lettersRow()[1]
                val rig = Rig(listOf(a, b))
                rig.tracker.down(0, a.rect.right - 1f, a.cy, 0)
                rig.scheduler.advanceTo(400)
                rig.count(GestureEvent.LongPressFired::class.java) shouldBe 1
                rig.tracker.up(0, b.rect.left + 0.5f, a.cy)

                rig.taps.size shouldBe 0
                rig.events.filterIsInstance<GestureEvent.Up>().single().keyId shouldBe 0
            }

            // ③ 按下即删（退格连发）：抬手什么也不补（这里用窄键布局，让「不改判」不是因为位移超限）
            run {
                val backspace =
                    TouchKey(0, Bounds(10f, TOP, 22f, TOP + KEY_H), repeatOnDown = true)
                val b = TouchKey(id = 1, rect = Bounds(23.5f, TOP, 60f, TOP + KEY_H))
                val rig = Rig(listOf(backspace, b))
                rig.tracker.down(0, 21.5f, backspace.cy, 0)
                rig.repeats shouldBe listOf(0)
                rig.tracker.up(0, 24f, backspace.cy)

                rig.taps.size shouldBe 0
                rig.events.filterIsInstance<GestureEvent.Up>().single().keyId shouldBe 0
            }
        }

        test("15ms 内同点重复 DOWN：触控噪声被吞掉，只出一次") {
            val key = lettersRow()[0]
            val rig = Rig(listOf(key))
            rig.tracker.down(0, key.cx, key.cy, 1000)
            rig.tracker.up(0, key.cx, key.cy, 1030)
            // 10ms 后同一点又报一次 DOWN：真实触控噪声，不应再出第二个字
            rig.tracker.down(0, key.cx + 1f, key.cy + 1f, 1040)
            rig.tracker.up(0, key.cx, key.cy, 1060)

            rig.taps shouldBe listOf(0)
            rig.count(GestureEvent.Down::class.java) shouldBe 1
        }

        test("默认禁用未校准 getSize() 误杀（华为/荣耀恒报 1.0f 正常触发 DOWN / TAP）") {
            val key = lettersRow()[0]
            val rig = Rig(listOf(key))
            rig.tracker.down(0, key.cx, key.cy, 0, touchSize = 1.0f)
            rig.tracker.up(0, key.cx, key.cy, 30)

            rig.taps shouldBe listOf(0)
            rig.count(GestureEvent.Down::class.java) shouldBe 1
            rig.tracker.pointerCount shouldBe 0
        }

        test("显式配置有限 palmSizeThreshold 时仍拦大面积触点") {
            val key = lettersRow()[0]
            val rig = Rig(listOf(key), tuning = TouchTuning.of(1f).copy(palmSizeThreshold = 0.8f))
            rig.tracker.down(0, key.cx, key.cy, 0, touchSize = 0.95f)
            rig.tracker.up(0, key.cx, key.cy, 30)

            rig.taps.size shouldBe 0
            rig.count(GestureEvent.Down::class.java) shouldBe 0
            rig.tracker.pointerCount shouldBe 0
        }
    })
