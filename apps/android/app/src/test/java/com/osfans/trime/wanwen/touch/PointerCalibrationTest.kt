/*
 * SPDX-FileCopyrightText: 2026 Wanwen IME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.wanwen.touch

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import kotlin.math.abs

private const val VIEW_W = 425f
private const val VIEW_H = 240f

/**
 * 学习用的宽键 A：60×49，键心 (90, 30.5)；左右各一个**同宽**邻键 Z / B。
 *
 * 同宽是有意的：动态偏置按「中心高斯」竞争，键宽不等时边界会落在两键心连线中点，
 * 不再等于键帽边——那样就分不清「校准把落点挪了」还是「高斯本来就这么判」。
 */
private const val A_LEFT = 60f
private const val A_TOP = 6f
private const val A_W = 60f
private const val A_H = 49f
private const val A_CX = A_LEFT + A_W / 2f
private const val A_CY = A_TOP + A_H / 2f

private class CalScheduler : GestureScheduler {
    override fun postDelayed(
        delayMs: Long,
        action: () -> Unit,
    ): Cancelable = Cancelable { }
}

private class CalGeometry(
    override val keys: List<TouchKey>,
    private val width: Float = VIEW_W,
) : KeyboardGeometry {
    override val viewport = Bounds(0f, 0f, width, VIEW_H)
    // 与真机同一套名义键距：命中区外扩半个键距，相邻键的兜底区才会在缝里相接
    override val gapX = 7.5f
    override val gapY = 11f
}

private class CalRig(keys: List<TouchKey>) {
    val events = mutableListOf<GestureEvent>()
    val tracker =
        PointerTracker(TouchTuning.of(1f), CalScheduler()) { event ->
            events += event
        }

    init {
        tracker.setGeometry(CalGeometry(keys))
        tracker.biasEnabled = true
        tracker.biasSceneAllowed = true
    }

    val downs: List<Int> get() = events.filterIsInstance<GestureEvent.Down>().map { it.keyId }

    val taps: List<Int> get() = events.filterIsInstance<GestureEvent.Tap>().map { it.keyId }

    fun setBias(vararg pairs: Pair<Char, Float>) {
        val array = FloatArray(26)
        for ((letter, value) in pairs) array[letter - 'a'] = value
        tracker.letterBiasPx = array
    }
}

/** Z 0..60 | A 60..120 | B 120..180，纵 6..55；三键同宽 */
private fun wideKeys(swipeUp: Boolean = false): List<TouchKey> =
    listOf(
        TouchKey(id = 1, rect = Bounds(0f, A_TOP, 60f, A_TOP + A_H), letterIndex = 25),
        TouchKey(
            id = 0,
            rect = Bounds(A_LEFT, A_TOP, A_LEFT + A_W, A_TOP + A_H),
            swipeUp = swipeUp,
            letterIndex = 0,
        ),
        TouchKey(id = 2, rect = Bounds(120f, A_TOP, 180f, A_TOP + A_H), letterIndex = 1),
    )

/** 空格：非字母，用来验证「下一键不是字母 → 丢弃样本」 */
private fun spaceKey(): TouchKey = TouchKey(id = 9, rect = Bounds(140f, 190f, 300f, 239f))

/** 33dp 宽的 A / B 对（1dp 缝）：最大偏置能把 A 的 3dp 边带翻给 B */
private fun biasedPair(): List<TouchKey> =
    listOf(
        TouchKey(id = 0, rect = Bounds(0f, A_TOP, 33f, A_TOP + A_H), letterIndex = 0),
        TouchKey(id = 1, rect = Bounds(34f, A_TOP, 67f, A_TOP + A_H), letterIndex = 1),
    )

/**
 * 合成一次「拇指系统性偏右」：每次都落在 A 键心上 +6dp 的位置。
 * 返回下一次可用的事件时间。
 */
private fun learn(
    rig: CalRig,
    times: Int = 20,
    start: Long = 0L,
): Long {
    var t = start
    repeat(times) {
        rig.tracker.down(0, A_CX + 6f, A_CY, t)
        rig.tracker.up(0, A_CX + 6f, A_CY, t + 40)
        t += 100
    }
    return t
}

private fun tap(
    rig: CalRig,
    pointerId: Int,
    x: Float,
    y: Float,
    downAt: Long,
) {
    rig.tracker.down(pointerId, x, y, downAt)
    rig.tracker.up(pointerId, x, y, downAt + 40)
}

class PointerCalibrationTest :
    FunSpec({

        test("关闭（touch_bias 关）时 20 次偏移不学习，命中与 alpha57 一致") {
            val rig = CalRig(wideKeys())
            rig.tracker.biasEnabled = false
            val next = learn(rig, 20)

            rig.tracker.calibrationSamples shouldBe 0
            // 探针落在 A 左边缘：关了校准就还是 A
            tap(rig, 0, A_LEFT + 0.5f, A_CY, next)
            rig.downs.last() shouldBe 0
        }

        test("场景不允许（英文 / 数字 / 密码）时同样不学习、不校正") {
            val rig = CalRig(wideKeys())
            rig.tracker.biasSceneAllowed = false
            val next = learn(rig, 20)

            rig.tracker.calibrationSamples shouldBe 0
            tap(rig, 0, A_LEFT + 0.5f, A_CY, next)
            rig.downs.last() shouldBe 0
        }

        test("冷启动：7 个样本不校正；第 8 个样本后探针命中左邻 Z") {
            // 7 个样本：探针落下时只提交到第 7 个，仍不足 8 → 原样 A
            val under = CalRig(wideKeys())
            val t7 = learn(under, 7)
            tap(under, 0, A_LEFT + 0.5f, A_CY, t7)
            under.downs.last() shouldBe 0
            under.tracker.calibrationSamples shouldBe 7

            // 8 个样本：探针落下时提交第 8 个 → 校正 −2.02dp → 落回 Z 的键帽
            val ready = CalRig(wideKeys())
            val t8 = learn(ready, 8)
            tap(ready, 0, A_LEFT + 0.5f, A_CY, t8)
            ready.downs.last() shouldBe 1
            ready.tracker.calibrationSamples shouldBe 8
        }

        test("20 次 +6dp 后校准生效：探针在 A 左边缘被拉到 Z（偏移方向的反侧）") {
            val rig = CalRig(wideKeys())
            val next = learn(rig, 20)
            // 第 20 个样本还在 pending 里，探针落下时才提交
            rig.tracker.calibrationSamples shouldBe 19
            rig.taps.take(20).all { it == 0 } shouldBe true

            tap(rig, 0, A_LEFT + 0.5f, A_CY, next)
            rig.downs.last() shouldBe 1
            rig.tracker.calibrationSamples shouldBe 20
        }

        test("退格：清 pending，且接下来 2 次上屏不走校准") {
            val rig = CalRig(wideKeys())
            var t = learn(rig, 20)
            // 先留一个 pending，退格必须当场清掉
            tap(rig, 0, A_CX + 6f, A_CY, t)
            t += 100
            rig.tracker.onBackspacePressed()

            // 第 1 次上屏：bypass 2 → 不校正
            tap(rig, 0, A_LEFT + 0.5f, A_CY, t)
            t += 100
            rig.downs.last() shouldBe 0
            rig.tracker.onCharCommitted()

            // 第 2 次上屏：bypass 1 → 仍不校正
            tap(rig, 0, A_LEFT + 0.5f, A_CY, t)
            t += 100
            rig.downs.last() shouldBe 0
            rig.tracker.onCharCommitted()

            // 第 3 次：bypass 归零 → 校正恢复，命中 Z
            tap(rig, 0, A_LEFT + 0.5f, A_CY, t)
            rig.downs.last() shouldBe 1

            // 退格清掉的 pending + bypass 期都不学习：样本数停在 20
            rig.tracker.calibrationSamples shouldBe 20
        }

        test("退格 bypass 同时绕开偏置：偏置在 bypass 期不参与，2 次上屏后恢复") {
            val rig = CalRig(biasedPair())
            rig.setBias('a' to -0.5f, 'b' to 1.5f)
            var t = 0L
            // 30.5 在 A 的 3dp 边带：偏置判 B
            tap(rig, 0, 30.5f, A_CY, t)
            rig.downs.last() shouldBe 1
            t += 100

            rig.tracker.onBackspacePressed()
            // bypass 2：偏置被绕开 → 纯几何 A
            tap(rig, 0, 30.5f, A_CY, t)
            rig.downs.last() shouldBe 0
            rig.tracker.onCharCommitted()
            t += 100
            // bypass 1：仍绕开
            tap(rig, 0, 30.5f, A_CY, t)
            rig.downs.last() shouldBe 0
            rig.tracker.onCharCommitted()
            t += 100
            // bypass 归零：偏置恢复 → B
            tap(rig, 0, 30.5f, A_CY, t)
            rig.downs.last() shouldBe 1
        }

        test("下一键不是字母（空格 / 符号 / 切层）→ 丢弃 pending") {
            val rig = CalRig(wideKeys() + spaceKey())
            var t = learn(rig, 20)
            tap(rig, 0, A_CX + 6f, A_CY, t) // 留 pending
            t += 100
            rig.tracker.down(0, 220f, 215f, t) // 空格：letterIndex = −1
            rig.tracker.up(0, 220f, 215f, t + 40)
            t += 100
            tap(rig, 0, A_CX + 6f, A_CY, t)

            rig.tracker.calibrationSamples shouldBe 20
        }

        test("超时 800ms → 丢弃 pending") {
            val rig = CalRig(wideKeys())
            var t = learn(rig, 20)
            tap(rig, 0, A_CX + 6f, A_CY, t) // pending 的 up 在 t+40
            t += 1000 // 下一键与 pending 的间隔 > 800ms
            tap(rig, 0, A_CX + 6f, A_CY, t)

            rig.tracker.calibrationSamples shouldBe 20
        }

        test("多指轨迹 → 该轨迹的点按不学习") {
            val rig = CalRig(wideKeys())
            var t = learn(rig, 20)
            rig.tracker.down(1, 150f, A_CY, t) // B 键
            rig.tracker.down(0, A_CX + 6f, A_CY, t + 10) // 和弦：两条都被标多指
            rig.tracker.up(0, A_CX + 6f, A_CY, t + 50)
            rig.tracker.up(1, 150f, A_CY, t + 60)
            t += 200
            tap(rig, 0, A_CX + 6f, A_CY, t) // 单指重新开始，才允许建 pending

            rig.tracker.calibrationSamples shouldBe 20
        }

        test("偏置改判的 tap 不学习（DOWN 键 ≠ 纯几何键）") {
            val rig = CalRig(biasedPair())
            rig.setBias('a' to -0.5f, 'b' to 1.5f)

            // 30.5 在 A 的 3dp 边带：纯几何 = A，偏置 = B
            tap(rig, 0, 30.5f, A_CY, 0)
            rig.downs.single() shouldBe 1
            rig.tracker.calibrationSamples shouldBe 0

            // 下一键是字母也不该补学
            tap(rig, 0, 16.5f, A_CY, 200)
            rig.tracker.calibrationSamples shouldBe 0
        }

        test("抬手改判的 tap 不学习（最终键 ≠ 纯几何键）") {
            val rig = CalRig(wideKeys())
            // 落在 A 左边缘 0.5dp，抬手已进 Z 的键帽：retarget 到 Z
            rig.tracker.down(0, A_LEFT + 0.5f, A_CY, 0)
            rig.tracker.up(0, A_LEFT - 0.5f, A_CY, 40)

            rig.taps.single() shouldBe 1
            rig.tracker.calibrationSamples shouldBe 0
            tap(rig, 0, A_CX, A_CY, 200)
            rig.tracker.calibrationSamples shouldBe 0
        }

        test("校准改出的键不算偏置：偏置没改命中时走旧改判，不会被当成「偏置救回」留下") {
            val rig = CalRig(wideKeys())
            val t = learn(rig, 20)
            // 校准把 60.5 修正到 58 → DOWN 键 = Z；纯几何 = A，但那是校准改的，不是偏置
            rig.tracker.down(0, A_LEFT + 0.5f, A_CY, t)
            rig.downs.last() shouldBe 1
            // 抬手回到 A 的键帽内 1dp：旧改判应把结果改回 A（若误把校准算成偏置，会保留 Z）
            rig.tracker.up(0, A_LEFT + 1f, A_CY, t + 40)
            rig.taps.last() shouldBe 0
        }

        test("上滑位移仍用 raw 坐标：Up.dx/dy 不被校准平移") {
            val rig = CalRig(wideKeys(swipeUp = true))
            val t = learn(rig, 20)
            rig.tracker.down(0, A_CX + 6f, A_CY, t)
            rig.tracker.up(0, A_CX + 6f, A_CY - 20f, t + 40)

            rig.events.filterIsInstance<GestureEvent.Up>().last().let {
                (abs(it.dx) < 0.001f) shouldBe true
                (abs(it.dy + 20f) < 0.001f) shouldBe true
            }
            rig.events.filterIsInstance<GestureEvent.SwipeUp>().single().keyId shouldBe 0
        }

        test("resetCalibration：样本归零、探针回到未校准命中") {
            val rig = CalRig(wideKeys())
            val t = learn(rig, 20)
            rig.tracker.resetCalibration()
            rig.tracker.calibrationSamples shouldBe 0

            tap(rig, 0, A_LEFT + 0.5f, A_CY, t)
            rig.downs.last() shouldBe 0
        }

        test("clearPendingSample：只丢待提交样本，已学偏移保留") {
            val rig = CalRig(wideKeys())
            val t = learn(rig, 20)
            rig.tracker.clearPendingSample()
            rig.tracker.calibrationSamples shouldBe 19

            tap(rig, 0, A_LEFT + 0.5f, A_CY, t)
            rig.downs.last() shouldBe 1
            rig.tracker.calibrationSamples shouldBe 19
        }

        test("关掉实验开关只丢 pending：已学偏移保留，重新打开不用从冷启动学") {
            val rig = CalRig(wideKeys())
            learn(rig, 20)
            rig.tracker.biasEnabled = false
            rig.tracker.calibrationSamples shouldBe 19
            rig.tracker.biasEnabled = true
            rig.tracker.calibrationSamples shouldBe 19
        }

        test("setGeometry：视口宽高不变只清 pending（偏移保留）；宽高变了才 full reset") {
            val rig = CalRig(wideKeys())
            learn(rig, 20)
            rig.tracker.calibrationSamples shouldBe 19

            rig.tracker.setGeometry(CalGeometry(wideKeys()))
            rig.tracker.calibrationSamples shouldBe 19

            rig.tracker.setGeometry(CalGeometry(wideKeys(), VIEW_W + 1f))
            rig.tracker.calibrationSamples shouldBe 0
        }
    })
