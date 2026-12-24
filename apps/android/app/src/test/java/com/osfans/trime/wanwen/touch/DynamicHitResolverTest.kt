/*
 * SPDX-FileCopyrightText: 2026 Wanwen IME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.wanwen.touch

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.ints.shouldBeGreaterThan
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

// 与 WanwenSpec 同一套真值（density = 1 时 dp 与 px 同值）
private const val CORE = 4.5f
private const val SIGMA_X = 15.5f
private const val SIGMA_Y = 20f
private const val PRIOR = 1.1f
private const val POS = 1.5f
private const val NEG = -0.5f

private val TouchKey.cx: Float get() = rect.left + rect.width / 2f
private val TouchKey.cy: Float get() = rect.top + rect.height / 2f

private class BiasScheduler : GestureScheduler {
    override fun postDelayed(
        delayMs: Long,
        action: () -> Unit,
    ): Cancelable = Cancelable { }
}

private class BiasGeometry(
    override val keys: List<TouchKey>,
    override val viewport: Bounds = Bounds(0f, 0f, VIEW_W, VIEW_H),
) : KeyboardGeometry {
    override val gapX = GAP
    override val gapY = ROW_GAP
}

/** 偏置测试台：真实键距的字母键，偏置可逐键设 */
private class BiasRig(
    keys: List<TouchKey>,
    scene: Boolean = true,
) {
    val events = mutableListOf<GestureEvent>()
    val tuning = TouchTuning.of(1f)
    val tracker =
        PointerTracker(tuning, BiasScheduler()) { event ->
            events += event
        }

    init {
        tracker.setGeometry(BiasGeometry(keys))
        tracker.biasEnabled = true
        tracker.biasSceneAllowed = scene
    }

    /** 只给列出的字母设偏置，其余 0（dp 与 px 在 density = 1 时同值） */
    fun setBias(vararg pairs: Pair<Char, Float>) {
        val array = FloatArray(26)
        for ((letter, value) in pairs) array[letter - 'a'] = value
        tracker.letterBiasPx = array
    }

    val taps: List<Int> get() = events.filterIsInstance<GestureEvent.Tap>().map { it.keyId }
}

/** alpha57 的 keyAt：可见矩形优先；缝隙取「离可见矩形最近」者（关闭开关时的基准） */
private fun alpha57KeyAt(
    keys: List<TouchKey>,
    x: Float,
    y: Float,
): TouchKey? {
    val viewport = Bounds(0f, 0f, VIEW_W, VIEW_H)
    var best: TouchKey? = null
    var bestDistance = Float.MAX_VALUE
    for (key in keys) {
        val v =
            Bounds(
                maxOf(key.rect.left, viewport.left),
                maxOf(key.rect.top, viewport.top),
                minOf(key.rect.right, viewport.right),
                minOf(key.rect.bottom, viewport.bottom),
            )
        if (v.contains(x, y)) return key
        val h =
            Bounds(
                maxOf(v.left - GAP * 0.5f, viewport.left),
                maxOf(v.top - ROW_GAP * 0.5f, viewport.top),
                minOf(v.right + GAP * 0.5f, viewport.right),
                minOf(v.bottom + ROW_GAP * 0.5f, viewport.bottom),
            )
        if (!h.contains(x, y)) continue
        val dx =
            when {
                x < v.left -> v.left - x
                x >= v.right -> x - v.right
                else -> 0f
            }
        val dy =
            when {
                y < v.top -> v.top - y
                y >= v.bottom -> y - v.bottom
                else -> 0f
            }
        val d = dx * dx + dy * dy
        if (d < bestDistance) {
            bestDistance = d
            best = key
        }
    }
    return best
}

/**
 * 零偏置时动态命中的参考实现：内核 → 非字母键帽 → 字母中心高斯取最小（同分先出现者胜）。
 * 与 [DynamicHitResolver] 的三步一一对应，用来断言「偏置为 0 = 最近中心」。
 */
private fun gaussianKeyAt(
    keys: List<TouchKey>,
    x: Float,
    y: Float,
): TouchKey? {
    val viewport = Bounds(0f, 0f, VIEW_W, VIEW_H)
    val visible =
        keys.map { key ->
            key to
                Bounds(
                    maxOf(key.rect.left, viewport.left),
                    maxOf(key.rect.top, viewport.top),
                    minOf(key.rect.right, viewport.right),
                    minOf(key.rect.bottom, viewport.bottom),
                )
        }
    for ((key, v) in visible) {
        val left = v.left + CORE
        val top = v.top + CORE
        val right = v.right - CORE
        val bottom = v.bottom - CORE
        if (right > left && bottom > top && x >= left && x < right && y >= top && y < bottom) return key
    }
    for ((key, v) in visible) {
        if (key.letterIndex < 0 && v.contains(x, y)) return key
    }
    var inLetter = false
    var minLetterDistSq = Float.MAX_VALUE
    for ((key, v) in visible) {
        if (key.letterIndex < 0) continue
        if (v.contains(x, y)) {
            inLetter = true
            break
        }
        val dx = when {
            x < v.left -> v.left - x
            x >= v.right -> x - v.right
            else -> 0f
        }
        val dy = when {
            y < v.top -> v.top - y
            y >= v.bottom -> y - v.bottom
            else -> 0f
        }
        val d = dx * dx + dy * dy
        if (d < minLetterDistSq) minLetterDistSq = d
    }
    if (!inLetter) {
        var bestNonLetter: TouchKey? = null
        var bestDist = minLetterDistSq
        for ((key, v) in visible) {
            if (key.letterIndex >= 0) continue
            val h =
                Bounds(
                    maxOf(v.left - GAP * 0.5f, viewport.left),
                    maxOf(v.top - ROW_GAP * 0.5f, viewport.top),
                    minOf(v.right + GAP * 0.5f, viewport.right),
                    minOf(v.bottom + ROW_GAP * 0.5f, viewport.bottom),
                )
            if (!h.contains(x, y)) continue
            val dx = when {
                x < v.left -> v.left - x
                x >= v.right -> x - v.right
                else -> 0f
            }
            val dy = when {
                y < v.top -> v.top - y
                y >= v.bottom -> y - v.bottom
                else -> 0f
            }
            val d = dx * dx + dy * dy
            if (d < bestDist) {
                bestDist = d
                bestNonLetter = key
            }
        }
        if (bestNonLetter != null) return bestNonLetter
    }
    var best: TouchKey? = null
    var bestScore = Float.MAX_VALUE
    for ((key, v) in visible) {
        if (key.letterIndex < 0) continue
        if (v.width <= 0f || v.height <= 0f) continue
        val dx = (x - (v.left + v.width / 2f)) / SIGMA_X
        val dy = (y - (v.top + v.height / 2f)) / SIGMA_Y
        val score = dx * dx + dy * dy
        if (score < bestScore) {
            bestScore = score
            best = key
        }
    }
    return best
}

/** 一行 n 个字母键：letterIndex 与 id 对齐（0 = a） */
private fun lettersRow(
    row: Int = 0,
    count: Int = 10,
    idOffset: Int = 0,
    letterOffset: Int = 0,
): List<TouchKey> {
    val y = TOP + row * (KEY_H + ROW_GAP)
    return (0 until count).map { i ->
        val left = SIDE + i * (KEY_W + GAP)
        TouchKey(
            id = idOffset + i,
            rect = Bounds(left, y, left + KEY_W, y + KEY_H),
            letterIndex = letterOffset + i,
        )
    }
}

/**
 * 真机字母排：排内横向键距被 [com.osfans.trime.wanwen.WanwenSpec.KEY_GAP_H_LETTER_TRIM_DP] 收掉
 * 1dp（6.5dp），但命中区仍按名义键距 7.5dp 的一半外扩 ⇒ 相邻键的命中区**重叠 1dp**。
 */
private fun lettersRowReal(
    row: Int = 0,
    count: Int = 10,
): List<TouchKey> {
    val y = TOP + row * (KEY_H + ROW_GAP)
    val step = KEY_W + GAP - 1f
    return (0 until count).map { i ->
        val left = SIDE + i * step
        TouchKey(id = i, rect = Bounds(left, y, left + KEY_W, y + KEY_H), letterIndex = i)
    }
}

/**
 * 宽键对：A 0..33、B 34..67（1dp 缝）。
 *
 * 34.5dp 真机键宽下 ±1.5/−0.5 只够在 7.5dp 的键缝里挪边界；要验证「键内 4.5dp 边带可被
 * 高概率字母抢」，键必须足够宽、缝足够窄（边界位移公式 σx²·w·Δb / (2D) ≈ 3dp）。
 */
private fun widePair(): List<TouchKey> =
    listOf(
        TouchKey(id = 0, rect = Bounds(0f, TOP, 33f, TOP + KEY_H), letterIndex = 0),
        TouchKey(id = 1, rect = Bounds(34f, TOP, 67f, TOP + KEY_H), letterIndex = 1),
    )

class DynamicHitResolverTest :
    FunSpec({

        // ---- 1. 内核：任意偏置都不动 ----

        test("core 矩阵：邻键全 +1.5、本键 −0.5，内核内 5×5 采样点全部仍是本键") {
            val keys = lettersRow()
            val rig = BiasRig(keys)
            val d = keys[3]
            rig.setBias('b' to 1.5f, 'c' to 1.5f, 'd' to -0.5f, 'e' to 1.5f, 'f' to 1.5f)

            var checked = 0
            for (ix in 0..4) {
                for (iy in 0..4) {
                    // 内核 = [left+4.5, right−4.5)：从 4.6dp 起采样，最后一格仍在核内
                    val x = d.rect.left + CORE + 0.1f + (d.rect.width - 2f * (CORE + 0.1f)) * ix / 4f
                    val y = d.rect.top + CORE + 0.1f + (d.rect.height - 2f * (CORE + 0.1f)) * iy / 4f
                    rig.tracker.keyAt(x, y)?.id shouldBe d.id
                    checked++
                }
            }
            checked shouldBe 25
        }

        test("core 绝对 / 4.5dp 边带可抢：距 A 右缘 4.51dp 仍是 A，2.5dp 在最大偏置下翻给 B") {
            val keys = widePair()
            val a = keys[0]
            // A 0..33 的内核 = 4.5..28.5；28.49 内核内绝对 A，30.5 在 4.5dp 边带里翻给 B
            val biased = BiasRig(keys)
            biased.setBias('a' to -0.5f, 'b' to 1.5f)
            biased.tracker.keyAt(a.rect.right - CORE - 0.01f, a.cy)?.id shouldBe a.id
            biased.tracker.keyAt(30.5f, a.cy)?.id shouldBe 1

            // 同一落点、零偏置 ⇒ 仍是 A：边界移动确实来自偏置
            val plain = BiasRig(keys)
            plain.tracker.keyAt(30.5f, a.cy)?.id shouldBe a.id

            // 反向偏置 ⇒ A 也拿得回来
            val reversed = BiasRig(keys)
            reversed.setBias('a' to 1.5f, 'b' to -0.5f)
            reversed.tracker.keyAt(30.5f, a.cy)?.id shouldBe a.id
        }

        // ---- 2. 键缝：偏置挪边界，但只挪几 dp ----

        test("真机 7.5dp 键缝：无偏置中点归 A；A −0.5 / B +1.5 后翻给 B；反向仍归 A") {
            val keys = lettersRow()
            val a = keys[0] // 5..39.5，键心 22.25
            val b = keys[1] // 47..81.5，键心 64.25
            val probe = (a.rect.right + b.rect.left) / 2f // 43.25

            val plain = BiasRig(keys)
            plain.tracker.keyAt(probe, a.cy)?.id shouldBe a.id

            val rightward = BiasRig(keys)
            rightward.setBias('a' to -0.5f, 'b' to 1.5f)
            rightward.tracker.keyAt(probe, a.cy)?.id shouldBe b.id

            val leftward = BiasRig(keys)
            leftward.setBias('a' to 1.5f, 'b' to -0.5f)
            leftward.tracker.keyAt(probe, a.cy)?.id shouldBe a.id
        }

        test("4.5dp 边带：靠 A 右缘 2.5dp 可翻给 B，内核边界 4.51dp 仍归 A") {
            val keys = lettersRow()
            val rig = BiasRig(keys)
            rig.setBias('a' to -0.5f, 'b' to 1.5f)
            val a = keys[0]
            val b = keys[1]
            rig.tracker.keyAt(a.rect.right - 2.5f, a.cy)?.id shouldBe b.id
            rig.tracker.keyAt(a.rect.right - CORE - 0.01f, a.cy)?.id shouldBe a.id
            // B 的核心侧仍归 B
            rig.tracker.keyAt(b.rect.left + 1.5f, a.cy)?.id shouldBe b.id
        }

        test("跨行：纵向键缝中点无偏置归上一行，下一行 +1.5 / 上一行 −0.5 后翻给下一行") {
            val keys = lettersRow() + lettersRow(row = 1, idOffset = 10, letterOffset = 10)
            val upper = keys[0] // 键心 (22.25, 30.5)
            val lower = keys[10] // 键心 (22.25, 90.5)
            val probeY = (upper.rect.bottom + lower.rect.top) / 2f // 60.5

            val plain = BiasRig(keys)
            plain.tracker.keyAt(upper.cx, probeY)?.id shouldBe upper.id

            val biased = BiasRig(keys)
            biased.setBias('a' to -0.5f, 'k' to 1.5f)
            biased.tracker.keyAt(upper.cx, probeY)?.id shouldBe lower.id

            // 纵向偏置主要挪键缝归属：上一行底缘外 1.5dp 归下一行，内核 4.51dp 内仍是上一行
            biased.tracker.keyAt(upper.cx, upper.rect.bottom + 1.5f)?.id shouldBe lower.id
            biased.tracker.keyAt(upper.cx, upper.rect.bottom - CORE - 0.01f)?.id shouldBe upper.id
        }

        // ---- 3. 非字母键帽直接保护 ----

        test("空格 / 功能键的键帽与外扩缝隙不被字母偏置抢走") {
            val space = TouchKey(id = 20, rect = Bounds(140f, 190f, 300f, 239f))
            val rig = BiasRig(lettersRow() + space)
            // 所有字母都写 +1.5：空格键帽内的点仍必须是空格
            rig.tracker.letterBiasPx = FloatArray(26) { 1.5f }
            rig.tracker.keyAt(220f, 215f)?.id shouldBe space.id

            // 功能键（同排最右一列）：键帽内直出，哪怕最近的字母键在旁边
            val letters = lettersRow(count = 9) // 5..375.5
            val function = TouchKey(id = 99, rect = Bounds(383f, TOP, 417.5f, TOP + KEY_H))
            val rowRig = BiasRig(letters + function)
            rowRig.tracker.letterBiasPx = FloatArray(26) { 1.5f }
            rowRig.tracker.keyAt(400f, function.cy)?.id shouldBe function.id

            // 空格键帽上沿 3dp 外扩缝隙里离空格远比离字母近：归空格，不再被字母偏置抢走
            rig.tracker.keyAt(220f, 187f)?.id shouldBe space.id
        }

        // ---- 4. 零偏置 = 最近中心 ----

        test("偏置为 0 时，网格 1.5 万+ 采样点与「内核 → 非字母键帽 → 最近中心」逐点一致") {
            val keys =
                lettersRow() +
                    lettersRow(row = 1, idOffset = 10, letterOffset = 10) +
                    listOf(TouchKey(id = 30, rect = Bounds(140f, 190f, 300f, 239f)))
            val rig = BiasRig(keys)
            var checked = 0
            var mismatch = 0
            var y = 0f
            while (y <= VIEW_H) {
                var x = 0f
                while (x <= VIEW_W) {
                    if (rig.tracker.keyAt(x, y)?.id != gaussianKeyAt(keys, x, y)?.id) mismatch++
                    checked++
                    x += 2.9f
                }
                y += 3.1f
            }
            checked shouldBeGreaterThan 10000
            mismatch shouldBe 0
        }

        // ---- 5. 关闭 / 场景不允许 = 与 alpha57 逐点一致 ----

        test("关闭等价：开关关着时，网格 8000+ 采样点与 alpha57 旧算法逐点一致") {
            val keys = lettersRow(count = 10) + lettersRow(row = 1, count = 10, idOffset = 10)
            val rig = BiasRig(keys)
            rig.tracker.biasEnabled = false
            rig.tracker.biasSceneAllowed = false
            rig.setBias('a' to 1.5f, 'b' to -0.5f)

            var checked = 0
            var mismatch = 0
            var y = 0f
            while (y <= VIEW_H) {
                var x = 0f
                while (x <= VIEW_W) {
                    if (rig.tracker.keyAt(x, y)?.id != alpha57KeyAt(keys, x, y)?.id) mismatch++
                    checked++
                    x += 3.7f
                }
                y += 3.3f
            }
            checked shouldBeGreaterThan 8000
            mismatch shouldBe 0
        }

        test("场景不允许（英文 / 数字 / 密码 / URL）时偏置不参与：同一落点开着会翻给 B，不允许就仍归 A") {
            val keys = lettersRowReal()
            val a = keys[0]
            val b = keys[1]
            val probe = (a.rect.right + b.rect.left) / 2f - 0.3f

            val on = BiasRig(keys)
            on.setBias('a' to -0.5f, 'b' to 1.5f)
            on.tracker.keyAt(probe, a.cy)?.id shouldBe b.id

            val off = BiasRig(keys, scene = false)
            off.setBias('a' to -0.5f, 'b' to 1.5f)
            off.tracker.keyAt(probe, a.cy)?.id shouldBe a.id
            off.tracker.keyAt(probe, a.cy)?.id shouldBe alpha57KeyAt(keys, probe, a.cy)?.id
        }

        // ---- 6. 没有字母候选：回退旧口径 ----

        test("异常布局（只有非字母键）：键帽内直出，键帽外的命中区回退 keyAtPlain") {
            val space = TouchKey(id = 7, rect = Bounds(140f, 190f, 300f, 239f))
            val rig = BiasRig(listOf(space))
            rig.tracker.keyAt(220f, 215f)?.id shouldBe space.id
            rig.tracker.keyAt(220f, 187f)?.id shouldBe space.id
            rig.tracker.keyAt(220f, 180f) shouldBe null
        }

        // ---- 7. 限幅 / 非字母 ----

        test("偏置限幅：写 +10dp 与 +1.5dp 同解，写 −10dp 与 −0.5dp 同解") {
            val resolver = DynamicHitResolver(CORE, SIGMA_X, SIGMA_Y, PRIOR, POS, NEG)
            resolver.biasPx(-1, FloatArray(26) { 9f }) shouldBe 0f
            resolver.biasPx(26, FloatArray(26) { 9f }) shouldBe 0f
            resolver.biasPx(0, FloatArray(26) { 10f }) shouldBe POS
            resolver.biasPx(0, FloatArray(26) { -10f }) shouldBe NEG
        }

        // ---- 8. retarget：偏置判出的键默认保留 ----

        test("偏置把 DOWN 判到 B：原位轻点 / 0.5dp 抖动都不撤回，抬手在 A 内核才改回 A") {
            val keys = widePair()
            // ① 原位轻点：DOWN/UP 都在 30.5（偏置判 B）
            val stay = BiasRig(keys)
            stay.setBias('a' to -0.5f, 'b' to 1.5f)
            stay.tracker.down(0, 30.5f, keys[0].cy, 0)
            stay.events.filterIsInstance<GestureEvent.Down>().single().keyId shouldBe 1
            stay.tracker.up(0, 30.5f, keys[0].cy)
            stay.taps shouldBe listOf(1)

            // ② 0.5dp 抖动：仍在 A 键帽内，但没到 2.5dp 门槛
            val wobble = BiasRig(keys)
            wobble.setBias('a' to -0.5f, 'b' to 1.5f)
            wobble.tracker.down(0, 30.5f, keys[0].cy, 0)
            wobble.tracker.up(0, 30.0f, keys[0].cy)
            wobble.taps shouldBe listOf(1)

            // ③ 移到 A 的内核：用户主动按回键心 ⇒ 改回 A
            val back = BiasRig(keys)
            back.setBias('a' to -0.5f, 'b' to 1.5f)
            back.tracker.down(0, 30.5f, keys[0].cy, 0)
            back.tracker.up(0, 16.5f, keys[0].cy)
            back.taps shouldBe listOf(0)
            back.events.filterIsInstance<GestureEvent.Up>().single().keyId shouldBe 1
        }

        test("偏置把 DOWN 判到 B：净位移 ≥2.5dp 且仍在 A 键帽内 ⇒ 改回 A") {
            val keys = widePair()
            val rig = BiasRig(keys)
            rig.setBias('a' to -0.5f, 'b' to 1.5f)
            rig.tracker.down(0, 30.5f, keys[0].cy, 0)
            // 纵向挪 2.5dp：A 的键帽内、不在内核（x 仍是 30.5）
            rig.tracker.up(0, 30.5f, keys[0].cy + 2.5f)
            rig.taps shouldBe listOf(0)
            rig.events.filterIsInstance<GestureEvent.Up>().single().keyId shouldBe 1
        }

        test("偏置没改 DOWN 时，旧的边缘改判不受影响（键心落点仍不改判）") {
            val keys = lettersRow()
            val rig = BiasRig(keys)
            rig.setBias('a' to -0.5f, 'b' to 1.5f)
            // 键心落点：bias 也判同一个键，抬手进入隔壁键帽也不改判
            rig.tracker.down(0, keys[0].cx, keys[0].cy, 0)
            rig.tracker.up(0, keys[1].rect.left + 0.5f, keys[0].cy)
            rig.taps shouldBe listOf(0)
        }

        test("密度无关：density=3 时偏置只在 4.5dp 边带生效，5dp 内仍归 A") {
            val density = 3f
            val tuning = TouchTuning.of(density)
            val a =
                TouchKey(
                    id = 0,
                    rect = Bounds(0f, 0f, KEY_W * density, KEY_H * density),
                    letterIndex = 0,
                )
            val b =
                TouchKey(
                    id = 1,
                    rect = Bounds((KEY_W + GAP) * density, 0f, (2f * KEY_W + GAP) * density, KEY_H * density),
                    letterIndex = 1,
                )
            val areas =
                listOf(a, b).map {
                    HitArea(
                        it,
                        Bounds(0f, 0f, (2f * KEY_W + GAP) * density, KEY_H * density),
                        GAP * density,
                        ROW_GAP * density,
                        tuning.hitExpandRatio,
                    )
                }
            val resolver =
                DynamicHitResolver(
                    tuning.biasCoreInsetPx,
                    tuning.biasSigmaXPx,
                    tuning.biasSigmaYPx,
                    tuning.biasPriorWeight,
                    tuning.biasPosPx,
                    tuning.biasNegPx,
                )
            val bias = FloatArray(26)
            bias[0] = -0.5f * density
            bias[1] = 1.5f * density
            val y = a.rect.height / 2f

            // 同一套 dp 几何放到 density=3 的屏幕上：偏置边界仍应只在 4.5dp 边带附近，
            // 不能因为 px 偏置被放大而把整个键都翻给 B。
            resolver.resolve(a.rect.right - 5f * density, y, areas, bias)?.id shouldBe 0
            resolver.resolve(a.rect.right - 2.5f * density, y, areas, bias)?.id shouldBe 1
            resolver.resolve(a.rect.right - 3.1f * density, y, areas, bias)?.id shouldBe 0
            resolver.resolve(a.rect.right - CORE * density - 0.01f * density, y, areas, bias)?.id shouldBe 0
        }
    })
