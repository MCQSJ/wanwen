/*
 * SPDX-FileCopyrightText: 2026 Wanwen IME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.wanwen

import android.graphics.RectF

/** 键帽类型，决定配色与字号 */
enum class KeyKind {
    /** 字母 / 数字 / 标点 / 空格：`#FCFCFC` 键帽 + 20sp */
    LETTER,

    /** 功能键（上档 / 123 / 表情 / 中英 / 退格 / 符号 / 空格）：灰键帽 + 16sp */
    FUNCTION,

    /** 回车：颜色随 imeOptions 变（动作型 = 绿底白字，换行 = 白底深色 ↵） */
    ENTER,

    /** 常驻主操作键（数字键盘的「←」）：恒定绿底白图形，不随 imeOptions 变 */
    PRIMARY,
}

/**
 * 键宽口径。
 *
 * [UNITS] 按「倍键」定宽；[THREE_LETTERS] 与三个相邻字母键**连缝等宽**（空格的验收口径：
 * `c`+`v`+`b` 三键合计）；[FILL] 吸收本行剩余宽度（回车：右下角键要比功能键更宽）。
 */
enum class KeyWidth {
    /** units × 1.0 键 */
    UNITS,

    /** 3 个字母键 + 2 条键距（第 3 排那个 7 字母均摊后的真实宽度） */
    THREE_LETTERS,

    /** 本行剩余的宽度 */
    FILL,
}

/** 键帽上的矢量图形（不用字体符号） */
enum class KeyIcon {
    BACKSPACE,
    ENTER,
    SHIFT,
    LANG,
    EMOJI,
    ARROW_LEFT,
}

/** 按键被触发时要做的事 */
sealed interface KeyAction {
    /** 交给 RIME 引擎处理（值是 librime 的 keysym） */
    data class ToRime(
        val value: Int,
    ) : KeyAction

    /** 九键（T9）数字：2–9 进入拼音数字串；0 不作拼音输入。 */
    data class T9Digit(val digit: Int) : KeyAction

    /** 九键手动分词：1 键，把当前数字串切成两段。 */
    data object T9Separator : KeyAction

    /** 九键左列合并槽：空闲标点 / 输入态音节筛选，由 KeyboardView 自绘并回调 */
    data object T9Rail : KeyAction

    /** 九键「重输」：清空当前 T9 数字串、已锁定音节与 RIME 组合串 */
    data object T9Clear : KeyAction

    /**
     * 标点 / 数字：中文态上屏 [text]，英文态上屏 [ascii]。
     *
     * [rimeValue] 用于「正在组合时」把键交给引擎（标点交给 punctuator 处理），
     * 无组合时直接上屏 [text]，避免引擎侧标点映射与键面字不一致。
     */
    data class Symbol(
        val text: String,
        val ascii: String,
        val rimeValue: Int,
    ) : KeyAction

    /** 本层内切换键盘层（符 / ABC），不经过引擎 */
    data object SwitchLayer : KeyAction

    /** 切到数字键盘（123），键区换成 [KeyLayout.numbers] */
    data object OpenNumbers : KeyAction

    /** 从数字键盘回到字母层（←） */
    data object OpenLetters : KeyAction

    /** 打开表情面板 */
    data object OpenEmoji : KeyAction

    /** 中文 ⇄ 英文 */
    data object ToggleAscii : KeyAction

    /** 上档：中文态临时转英文；英文态单击单次大写、双击锁定、锁定后再点解除 */
    data object Shift : KeyAction

    /** 退格（英文态走编辑框，中文态走引擎） */
    data object Backspace : KeyAction

    /** 空格（英文态直接上个空格，中文态交给引擎选首选） */
    data object Space : KeyAction

    /** 语音输入（空格长按）：走服务层的 onVoice，抬手不再补空格 */
    data object Voice : KeyAction

    /** 回车 / 换行 */
    data object Enter : KeyAction

    /** 打开符号 / 表情 / 剪贴板面板（「符」键长按，R-43） */
    data object OpenPanel : KeyAction

}

/**
 * 一个键的纯数据描述。
 *
 * @param label 键帽上的字（有 [icon] 时为空）
 * @param kind 类型（配色与字号）
 * @param action 触发动作
 * @param icon 矢量图形，优先于 [label]
 * @param units 宽度，单位是「1.0 键」——一行按 10 列网格（[WanwenSpec.KEYBOARD_COLUMNS]）折算
 * @param width 键宽口径（[KeyWidth]）：倍键 / 三个字母合计 / 吸收余量
 * @param corner 第 1/2 排的角标（上档字符），画在键帽右上角
 * @param swipeUp 上滑触发的动作（有角标的键 = 角标字符）；没有角标的键上滑回落为点按
 * @param longPress 长按触发的动作；抬手时若已触发，不再走短按
 * @param longPressDelayMs 长按判定时长，统一 400ms（[WanwenSpec.LONG_PRESS_MS]）
 * @param labelSp 键面字字号；0 = 按 [kind] 取默认（空格写「空格」两个字，比功能键小一档）
 * @param mic 键帽右端是否画一枚麦克风（只给字母层空格用）：麦克风只是「长按可语音」的
 *   可见提示，命中区仍是整枚空格（短按出空格、长按 450ms 进语音）
 * @param minWidthDp 这一枚键的最小可点宽度（dp）；0 = 不设下限。底排七键都设
 *   [WanwenSpec.KEY_MIN_TAP_DP]，窄屏上也保证点得中（见 [KeyLayout.placeBoxes]）
 */
data class Key(
    val label: String = "",
    val kind: KeyKind,
    val action: KeyAction,
    val icon: KeyIcon? = null,
    val units: Float = 1f,
    val width: KeyWidth = KeyWidth.UNITS,
    val corner: String = "",

    /** 角标在英文态显示什么（例：字母键角标「“」在英文态显示「"」）；空 = 与 [corner] 相同 */
    val cornerAscii: String = "",
    val swipeUp: KeyAction? = null,
    val longPress: KeyAction? = null,
    val longPressDelayMs: Long = WanwenSpec.LONG_PRESS_MS,
    val labelSp: Float = 0f,
    val mic: Boolean = false,
    val minWidthDp: Float = 0f,
    /** 角标用极淡三级墨色（T9 数字角标不抢字母主视觉） */
    val cornerTertiary: Boolean = false,
    /** alpha75 落点亚军字母（0–25 = a–z，−1 = 无；仅 Tap 时由 PointerTracker 写入） */
    val spatialAlt: Int = -1,
    /** alpha75 亚军高斯分差（越小越接近） */
    val spatialAltGap: Float = Float.POSITIVE_INFINITY,
    /** 速度感知（IKI）对亚军置信度的微调（快打 +0.25，慢打 -0.35） */
    val spatialCredBonus: Double = 0.0,
    /** 26 键快打 IKI 放宽后的亚军最大分差门限 */
    val spatialGapMax: Float = WanwenSpec.TOUCH_SPATIAL_GAP_MAX,
    /** 击键时间戳与双拇指 Rollover 物理交叠标志 */
    val tapDownMs: Long = 0L,
    val tapUpMs: Long = 0L,
    val rolloverOverlap: Boolean = false,
)

/**
 * 一行键。
 *
 * @param centered 九键行：不撑满、按 1.0 键宽整体居中（与第 1 排共用同一网格）
 * @param splitIndex 横屏分体分割点（>0 时前 splitIndex 枚贴左半区、其余贴右半区，中间留拇指空白）
 */
data class KeyRow(
    val keys: List<Key>,
    val centered: Boolean = false,
    val splitIndex: Int = 0,
)

/** 落位后的键：键定义 + 视觉矩形 */
data class PlacedKey(
    val key: Key,
    val rect: RectF,
)

/**
 * 纯数据几何（px）：**不碰 `android.graphics`**，JVM 单测可以直接断言。
 *
 * 为什么单独来一套：单测跑的是 android.jar 的桩，`RectF` 的字段永远是 0——
 * 用 RectF 断言几何，测出来的是「全 0 也对」。这里把数值留在 Float 上，
 * [KeyLayout.place] 只负责把它包成 RectF 给绘制用。
 */
data class KeyBox(
    val key: Key,
    val left: Float,
    val top: Float,
    val width: Float,
    val height: Float,
) {
    val right: Float get() = left + width

    val bottom: Float get() = top + height
}

/**
 * 可在设置页调整的几何量（都是 dp）。
 *
 * 纵向间隙没有进设置页，恒为 [WanwenSpec.KEY_GAP_V_DP]；[bottomRoomDp] 是最后一行键
 * 下方留出的呼吸位（键帽投影画在键帽外，没有它就被控件边界裁掉——主人报的「底排被裁」）。
 */
data class KbdGeometry(
    val sideDp: Float = WanwenSpec.KEYBOARD_SIDE_PADDING_DP,
    val gapHDp: Float = WanwenSpec.KEY_GAP_H_DP,
    val gapVDp: Float = WanwenSpec.KEY_GAP_V_DP,
    val radiusDp: Float = WanwenSpec.KEY_RADIUS_DP,
    val bottomRoomDp: Float = WanwenSpec.KEYBOARD_BOTTOM_ROOM_DP,
    /** 单手模式内容区宽度占比（1f = 全宽，0.84f = 单手） */
    val contentFraction: Float = 1f,
    /** 单手贴边：0 居中全宽 / -1 贴左 / +1 贴右 */
    val contentSide: Int = 0,
)

/** 经最小有效单键宽度护栏钳制后的安全水平几何参数（dp） */
data class SafeGeometryDp(
    val sideDp: Float,
    val gapHDp: Float,
    val effectiveKeyWidthDp: Float,
    val clamped: Boolean,
)

/**
 * 键位表：每层是若干行，每行是若干键。
 *
 * 列宽口径（PAGE-SPEC §2）：
 * - 1.0 键 = (屏宽 − 左右留白×2 − 9×键距) / 10，各排共用这条竖向基准
 * - 1.4 键（上档 / 123 / 表情 / 中英 / 退格 / 回车）严格 = 1.4 × 1.0 键，不参与均摊
 * - 一行里没被固定宽度占掉的余量，由该行的 [KeyWidth.FILL] 键均摊 —— 因此每行都顶到
 *   左右同一条边线（第 2 排是九键居中，按设计不撑满）
 */
class KeyLayout(
    val id: String,
    val rows: List<KeyRow>,
) {
    val rowCount: Int get() = rows.size

    /** 按控件宽高把每一行键落成矩形；键高由控件高度反推，所以改高度设置会自动跟着变 */
    fun place(
        widthPx: Float,
        heightPx: Float,
        density: Float,
        geometry: KbdGeometry = KbdGeometry(),
    ): List<PlacedKey> =
        placeBoxes(widthPx, heightPx, density, geometry).map {
            PlacedKey(it.key, RectF(it.left, it.top, it.right, it.bottom))
        }

    /** 与 [place] 同一套算法，返回纯浮点（单测用，不碰 RectF） */
    fun placeBoxes(
        widthPx: Float,
        heightPx: Float,
        density: Float,
        geometry: KbdGeometry = KbdGeometry(),
    ): List<KeyBox> {
        if (widthPx <= 0f || heightPx <= 0f || rows.isEmpty()) return emptyList()
        val fraction = geometry.contentFraction.coerceIn(0.5f, 1f)
        val layoutWidth = widthPx * fraction
        val offsetX = when {
            fraction >= 1f -> 0f
            geometry.contentSide > 0 -> widthPx - layoutWidth
            else -> 0f
        }
        if (id == "t9") return placeT9(layoutWidth, heightPx, density, geometry, offsetX)

        val layoutWidthDp = layoutWidth / density
        val safeDp =
            if (density > 0f && rows.none { it.splitIndex > 0 }) {
                clampGeometryForMinKeyWidth(
                    layoutWidthDp = layoutWidthDp,
                    sideDp = geometry.sideDp,
                    gapHDp = geometry.gapHDp,
                )
            } else {
                SafeGeometryDp(
                    sideDp = geometry.sideDp,
                    gapHDp = geometry.gapHDp,
                    effectiveKeyWidthDp = 0f,
                    clamped = false,
                )
            }
        val side = safeDp.sideDp * density
        val gapH = safeDp.gapHDp * density
        val gapV = geometry.gapVDp * density
        val top = WanwenSpec.KEYBOARD_TOP_PADDING_DP * density

        val rowWidth = layoutWidth - side * 2f
        if (rowWidth <= 0f) return emptyList()

        val isSplitFallback = rows.any { it.splitIndex > 0 } && rowWidth < SPLIT_MIN_WIDTH_DP * density
        if (rows.any { it.splitIndex > 0 } && rowWidth >= SPLIT_MIN_WIDTH_DP * density) {
            return placeSplit(rowWidth, heightPx, density, geometry, offsetX + side, gapH, gapV, top)
        }

        val columns = WanwenSpec.KEYBOARD_COLUMNS.toFloat()
        val unit = (rowWidth - gapH * (columns - 1f)) / columns
        if (unit <= 0f) return emptyList()

        val rowCount = rows.size
        // 最后一排键下方留出 [KbdGeometry.bottomRoomDp]：键帽投影画在键帽外 2.5dp，
        // 不留这一条就被控件边界切掉（「底排被裁」）。
        val bottomRoom = geometry.bottomRoomDp * density
        val keyHeight = (heightPx - top - bottomRoom - gapV * (rowCount - 1).coerceAtLeast(0)) / rowCount
        if (keyHeight <= 0f) return emptyList()

        val placed = ArrayList<KeyBox>(rows.sumOf { it.keys.size })
        var y = top
        for (rawRow in rows) {
            val row = if (isSplitFallback) collapseAdjacentSpaces(rawRow) else rawRow
            if (row.keys.isEmpty()) continue
            // 十列字母排把横向缝各收 1dp，字母键约 +0.9dp；底排七键仍用原键距，
            // 所以空格 / 回车 / 标点的既有宽度不被这次「字母键增宽」带跑。
            val rowGapBase =
                if (row.keys.size >= 9) {
                    maxOf(
                        WanwenSpec.KEY_GAP_H_MIN_DP * density,
                        gapH - WanwenSpec.KEY_GAP_H_LETTER_TRIM_DP * density,
                    )
                } else {
                    gapH
                }
            // 「三个字母连缝」的宽度 —— 第 3 排（⇧ + 7 字母 + ⌫）的字母均摊了本排少掉的
            // 0.2 键，比 1.0 键略宽。
            val threeLetters = threeLetterWidth(rowWidth, rowGapBase, unit)
            var rowGap = rowGapBase
            // 十列 / 九列字母排的键距收窄后，按实际省下的横向缝隙均摊补偿，绝不超过可用行宽
            val letterBonus =
                if (rowGapBase < gapH && row.keys.none { it.width == KeyWidth.FILL }) {
                    ((gapH - rowGapBase) * (row.keys.size - 1) / row.keys.size).coerceAtLeast(0f)
                } else {
                    0f
                }
            var widths = nominalWidths(row, rowWidth, rowGap, unit, threeLetters, letterBonus)
            if (row.keys.any { it.minWidthDp > 0f }) {
                // 数字层：保持全局键距，先按最小可点宽度补；补不齐才收本行键距再试。
                val floor = MIN_ROW_GAP_DP * density
                val strict = enforceMinWidths(widths, row.keys, density)
                val relaxed =
                    if (strict == null && gapH > floor) {
                        val relaxedWidths = nominalWidths(row, rowWidth, floor, unit, threeLetters, letterBonus)
                        enforceMinWidths(relaxedWidths, row.keys, density)?.let { it to floor }
                    } else {
                        null
                    }
                when {
                    strict != null -> widths = strict
                    relaxed != null -> {
                        widths = relaxed.first
                        rowGap = relaxed.second
                    }
                }
            }
            // 缝收窄后每枚键补同一个常量（0.9dp），而不是按「本排缝数 / 本排键数」补：
            // 十列排补 0.9×10=9、九列排补 0.9×9=8.1，后者只多 0.1dp，三排字母宽度严格一致。
            // 这笔补偿已在上面的 [nominalWidths] 里算进定宽，这里不再二次相加。
            val gaps = rowGap * (row.keys.size - 1)
            var sumW = widths.fold(0f) { acc, w -> acc + w }
            val maxSumW = (rowWidth - gaps).coerceAtLeast(1f)
            if (sumW > maxSumW + 0.5f) {
                val k = maxSumW / sumW
                widths = widths.map { it * k }
                sumW = maxSumW
            }
            val used = sumW + gaps
            val isShiftBackRow =
                !row.centered &&
                    row.keys.size == 9 &&
                    row.keys[0].action == KeyAction.Shift &&
                    row.keys.last().action == KeyAction.Backspace
            if (isShiftBackRow && widths.size == 9) {
                // 对齐微信输入法比例：保留 Z..M 原宽严格居中、⇧ 左沿与 ⌫ 右沿贴齐 Q/P（屏幕边零死区），
                // 将约 1.9× 普通键距的隔离带放在 ⇧↔Z 与 M↔⌫ 内侧，减少打 Z/M 时误触 ⇧/⌫。
                val letterW = widths[1]
                val centerLettersW = letterW * 7f + rowGap * 6f
                val totalSide = (rowWidth - centerLettersW) / 2f
                val innerGap =
                    (rowGap * 1.9f)
                        .coerceAtMost((totalSide - letterW * 1.15f).coerceAtLeast(rowGap))
                        .coerceAtLeast(rowGap)
                val edgeW = (totalSide - innerGap).coerceAtLeast(letterW)
                val leftEdge = offsetX + side
                val centerStart = leftEdge + edgeW + innerGap
                placed += KeyBox(row.keys[0], leftEdge, y, edgeW, keyHeight)
                var lx = centerStart
                for (index in 1..7) {
                    val w = widths[index]
                    placed += KeyBox(row.keys[index], lx, y, w, keyHeight)
                    lx += w + rowGap
                }
                val rightStart = leftEdge + rowWidth - edgeW
                placed += KeyBox(row.keys[8], rightStart, y, edgeW, keyHeight)
            } else {
                var x = offsetX + if (row.centered) side + (rowWidth - used) / 2f else side
                for ((index, key) in row.keys.withIndex()) {
                    val w = widths[index]
                    placed += KeyBox(key, x, y, w, keyHeight)
                    x += w + rowGap
                }
            }
            y += keyHeight + gapV
        }
        return placed
    }

    /** 窄屏分屏回退整行排布时，把左右两半相邻的空格键合并成单颗宽空格，避免画出双空格 */
    private fun collapseAdjacentSpaces(row: KeyRow): KeyRow {
        if (row.keys.count { it.action == KeyAction.Space } <= 1) return row
        val merged = ArrayList<Key>(row.keys.size)
        for (k in row.keys) {
            val prev = merged.lastOrNull()
            if (k.action == KeyAction.Space && prev != null && prev.action == KeyAction.Space) {
                merged[merged.lastIndex] =
                    prev.copy(
                        units = prev.units + k.units,
                        width = KeyWidth.UNITS,
                        kind = if (prev.label == "安全输入") prev.kind else KeyKind.LETTER,
                    )
            } else {
                merged += k
            }
        }
        return row.copy(keys = merged, splitIndex = 0)
    }

    /**
     * 横屏分体键盘几何：左右两半各占 (rowWidth - splitGap) / 2，
     * 左半区贴左缘、右半区贴右缘，中间留出 24% 屏宽（96–220dp）的拇指舒适间距。
     * 右中排 4 键（HJKL）保持与 YUIOP 相同的单键宽度并右对齐，L 严格对准 P 与 ⌫。
     */
    private fun placeSplit(
        rowWidth: Float,
        heightPx: Float,
        density: Float,
        geometry: KbdGeometry,
        originX: Float,
        gapH: Float,
        gapV: Float,
        top: Float,
    ): List<KeyBox> {
        val rawGap = (rowWidth * SPLIT_GAP_RATIO).coerceIn(SPLIT_GAP_MIN_DP * density, SPLIT_GAP_MAX_DP * density)
        val minKeyPx = WanwenSpec.MIN_EFFECTIVE_KEY_WIDTH_DP * density
        val maxGapForMinKey = (rowWidth - 2f * (minKeyPx * 5f + gapH * 4f)).coerceAtLeast(0f)
        val splitGap = minOf(rawGap, maxGapForMinKey)
        val halfWidth = (rowWidth - splitGap) / 2f
        if (halfWidth <= 0f) return emptyList()
        val unit = (halfWidth - gapH * 4f) / 5f
        if (unit <= 0f) return emptyList()

        val rowCount = rows.size
        val bottomRoom = geometry.bottomRoomDp * density
        val keyHeight = (heightPx - top - bottomRoom - gapV * (rowCount - 1).coerceAtLeast(0)) / rowCount
        if (keyHeight <= 0f) return emptyList()

        val rightOriginX = originX + halfWidth + splitGap
        val placed = ArrayList<KeyBox>(rows.sumOf { it.keys.size })
        var y = top

        fun placeHalf(
            keys: List<Key>,
            startX: Float,
            alignRight: Boolean,
            keepUnitWidth: Boolean,
        ) {
            if (keys.isEmpty()) return
            val gaps = gapH * (keys.size - 1)
            val widths =
                if (keepUnitWidth) {
                    FloatArray(keys.size) { unit }
                } else {
                    val avail = (halfWidth - gaps).coerceAtLeast(1f)
                    val totalUnits = keys.fold(0f) { acc, k -> acc + k.units.coerceAtLeast(0.5f) }.coerceAtLeast(1f)
                    FloatArray(keys.size) { i -> avail * (keys[i].units.coerceAtLeast(0.5f) / totalUnits) }
                }
            val used = widths.fold(0f) { acc, w -> acc + w } + gaps
            var x = if (alignRight) startX + (halfWidth - used) else startX
            for ((i, k) in keys.withIndex()) {
                val w = widths[i]
                placed += KeyBox(k, x, y, w, keyHeight)
                x += w + gapH
            }
        }

        for (row in rows) {
            if (row.keys.isEmpty()) continue
            val cut = row.splitIndex.coerceIn(1, (row.keys.size - 1).coerceAtLeast(1))
            val leftKeys = row.keys.subList(0, cut)
            val rightKeys = row.keys.subList(cut, row.keys.size)
            // 4 键纯字母右半排（HJKL）保持与 5 键排同一单键宽度并右对齐，避免 4 键被横向拉肥
            val rightKeepUnit = rightKeys.size == 4 && rightKeys.all { it.kind == KeyKind.LETTER }
            placeHalf(leftKeys, originX, alignRight = false, keepUnitWidth = false)
            placeHalf(rightKeys, rightOriginX, alignRight = true, keepUnitWidth = rightKeepUnit)
            y += keyHeight + gapV
        }
        return placed
    }

    /**
     * 九键（T9）五列几何：左列 3 排高合并槽、右列 2 排高回车，底排中间 4 键。
     * 列宽比例 17% / 21.5% ×3 / 18.5%；与 26 键共用同一行高与行距。
     */
    private fun placeT9(
        widthPx: Float,
        heightPx: Float,
        density: Float,
        geometry: KbdGeometry,
        offsetX: Float = 0f,
    ): List<KeyBox> {
        val side = geometry.sideDp * density
        val gapH = geometry.gapHDp * density
        val gapV = geometry.gapVDp * density
        val top = WanwenSpec.KEYBOARD_TOP_PADDING_DP * density
        val rowWidth = widthPx - side * 2f
        val bottomRoom = geometry.bottomRoomDp * density
        val keyHeight = (heightPx - top - bottomRoom - gapV * 3f) / 4f
        if (rowWidth <= 0f || keyHeight <= 0f) return emptyList()
        val weights = floatArrayOf(0.17f, 0.215f, 0.215f, 0.215f, 0.185f)
        val usable = rowWidth - gapH * 4f
        val colW = FloatArray(5) { weights[it] * usable }
        val colX = FloatArray(5)
        var x = offsetX + side
        for (i in 0 until 5) {
            colX[i] = x
            x += colW[i] + gapH
        }
        fun box(key: Key, col: Int, row: Int, span: Int = 1): KeyBox =
            KeyBox(
                key = key,
                left = colX[col],
                top = top + row * (keyHeight + gapV),
                width = colW[col],
                height = keyHeight * span + gapV * (span - 1),
            )
        val r0 = rows[0].keys
        val r1 = rows[1].keys
        val r2 = rows[2].keys
        val r3 = rows[3].keys
        val r3TotalW = (colX[3] + colW[3]) - colX[0]
        val r3Usable = r3TotalW - gapH * 3f
        val r3Weights = floatArrayOf(0.19f, 0.19f, 0.42f, 0.20f)
        val r3W = FloatArray(4) { r3Weights[it] * r3Usable }
        val r3X = FloatArray(4)
        var rx = colX[0]
        for (i in 0 until 4) {
            r3X[i] = rx
            rx += r3W[i] + gapH
        }
        val r3Top = top + 3 * (keyHeight + gapV)
        fun r3Box(key: Key, idx: Int): KeyBox =
            KeyBox(
                key = key,
                left = r3X[idx],
                top = r3Top,
                width = r3W[idx],
                height = keyHeight,
            )
        return listOf(
            box(r0[0], 0, 0, 3), // 左列标点/音节合并槽
            box(r0[1], 1, 0),
            box(r0[2], 2, 0),
            box(r0[3], 3, 0),
            box(r0[4], 4, 0), // ⌫
            box(r1[0], 1, 1),
            box(r1[1], 2, 1),
            box(r1[2], 3, 1),
            box(r1[3], 4, 1), // 重输
            box(r2[0], 1, 2),
            box(r2[1], 2, 2),
            box(r2[2], 3, 2),
            box(r2[3], 4, 2, 2), // 回车跨第 3+4 排
            r3Box(r3[0], 0), // 符
            r3Box(r3[1], 1), // 123
            r3Box(r3[2], 2), // 空格（加长）
            r3Box(r3[3], 3), // 中/英
        )
    }

    /**
     * 一行键的名义宽度（不含最小宽度修正）；FILL 键吸收本行余量。
     *
     * [letterBonus] 是字母排的键距补偿（每枚同一个常量，0.9dp）；它**先算进定宽**，
     * 再谈余量。顺序错了会把余量算多：第 3 排（⇧ + 7 字母 + ⌫）曾因此整排吃掉
     * 8dp 的居中位移，两侧功能键离屏幕边 7–8dp，那片区域就成了「点了没反应」的死区。
     *
     * 余量分配三档：
     * 1. 居中行（第 2 排九键）——不吸收，保持台阶；
     * 2. 有 FILL 的行——由 FILL 键平分（底排三枚切换键 / 符号层）；
     * 3. 其余不居中的行（第 3 排）——**由首末两枚功能键各吃一半**，让 ⇧ 左缘与 ⌫ 右缘
     *    贴回整行边线，字母键宽度一点不动。
     */
    private fun nominalWidths(
        row: KeyRow,
        rowWidth: Float,
        rowGap: Float,
        unit: Float,
        threeLetters: Float,
        letterBonus: Float,
    ): List<Float> {
        val gaps = rowGap * (row.keys.size - 1)
        val fixedWidth =
            row.keys.fold(0f) { acc, key ->
                acc +
                    when (key.width) {
                        KeyWidth.UNITS -> key.units * unit
                        KeyWidth.THREE_LETTERS -> threeLetters
                        // FILL 也先按倍键占位，余量只补在它上面 —— 否则一行的 FILL 键
                        // 会把整行宽度再加一遍（10 个字母各撑成 2.0 键，直接溢出屏幕）
                        KeyWidth.FILL -> key.units * unit
                    } +
                    letterBonus
            }
        val slack = (rowWidth - gaps - fixedWidth).coerceAtLeast(0f)
        // 居中行（第 2 排九键）保持 1.0 键宽，不吸收余量；余量由居中位置吃掉
        val fillCount = if (row.centered) 0 else row.keys.count { it.width == KeyWidth.FILL }
        val edgeSpread = !row.centered && fillCount == 0 && row.keys.size >= 2
        return row.keys.mapIndexed { index, key ->
            val base =
                when {
                    key.width == KeyWidth.FILL && fillCount > 0 -> key.units * unit + slack / fillCount
                    key.width == KeyWidth.THREE_LETTERS -> threeLetters
                    else -> key.units * unit
                } + letterBonus
            if (edgeSpread && (index == 0 || index == row.keys.lastIndex)) base + slack / 2f else base
        }
    }

    /**
     * 把宽度补到每一枚键的 [Key.minWidthDp]，钱从「已经比下限宽」的键里出。
     *
     * 出钱顺序：FILL（回车）→ THREE_LETTERS（空格）→ 其余；**每枚键最多给到自己下限为止**，
     * 所以空格/回车不会被抽干，窄键也不会超过别人。补不齐就返回 null（调用方收行内键距再试）。
     *
     * 只给设了下限的键做 donor：字母键没有下限，绝不允许拿它们去填底排的坑。
     */
    private fun enforceMinWidths(
        widths: List<Float>,
        keys: List<Key>,
        density: Float,
    ): List<Float>? {
        val minPx = keys.map { it.minWidthDp * density }
        var need = 0f
        for (index in keys.indices) need += (minPx[index] - widths[index]).coerceAtLeast(0f)
        if (need <= 0.01f) return widths
        val result = widths.toMutableList()
        val donors =
            keys.indices
                .filter { keys[it].minWidthDp > 0f && widths[it] - minPx[it] > 0.01f }
                .sortedWith(compareBy({ donorRank(keys[it]) }, { -(widths[it] - minPx[it]) }))
        for (index in donors) {
            if (need <= 0.01f) break
            val give = minOf(need, result[index] - minPx[index])
            result[index] -= give
            need -= give
        }
        if (need > 0.01f) return null
        for (index in keys.indices) {
            if (keys[index].minWidthDp > 0f) result[index] = maxOf(result[index], minPx[index])
        }
        return result
    }

    /** 出钱优先级：FILL 先给，空格（THREE_LETTERS）其次，其余最后 */
    private fun donorRank(key: Key): Int =
        when (key.width) {
            KeyWidth.FILL -> 0
            KeyWidth.THREE_LETTERS -> 1
            KeyWidth.UNITS -> 2
        }

    /**
     * 三个相邻字母键**连缝**的合计宽度（空格键的验收口径）。
     *
     * 第 3 排是 `⇧(1.4) + 7 字母 + ⌫(1.4)` 共 9 个键、8 条缝：两侧功能键定宽，
     * 剩下的宽度由 7 个字母均摊，所以字母比 1.0 键略宽（411dp 屏上约 0.6dp）。
     * 空格直接取「这个字母宽 × 3 + 2 条缝」，与 c / v / b 三键的像素合计一致。
     */
    private fun threeLetterWidth(
        rowWidth: Float,
        gapH: Float,
        unit: Float,
    ): Float {
        val lettersRowGaps = 8f
        val letterWidth = (rowWidth - gapH * lettersRowGaps - FUNCTION_UNITS * 2f * unit) / 7f
        return letterWidth * 3f + gapH * 2f
    }

    companion object {
        /**
         * 最小单键有效宽度护栏（≥28dp）：
         * 当「左右留白 + 横向键距」把 10 列等宽单键压到低于 [minKeyWidthDp] 时，
         * 优先压缩左右留白至 [WanwenSpec.KEYBOARD_SIDE_PADDING_MIN_DP]；
         * 若仍不足，再压缩横向键距（优先守住 [WanwenSpec.KEY_GAP_H_MIN_DP]，极端窄屏可继续压到 0dp）。
         */
        fun clampGeometryForMinKeyWidth(
            layoutWidthDp: Float,
            sideDp: Float,
            gapHDp: Float,
            columns: Int = WanwenSpec.KEYBOARD_COLUMNS,
            minKeyWidthDp: Float = WanwenSpec.MIN_EFFECTIVE_KEY_WIDTH_DP,
        ): SafeGeometryDp {
            val cols = columns.coerceAtLeast(1)
            val safeSideInput = sideDp.coerceAtLeast(0f)
            val safeGapInput = gapHDp.coerceAtLeast(0f)
            if (layoutWidthDp <= 0f) {
                return SafeGeometryDp(safeSideInput, safeGapInput, 0f, clamped = false)
            }
            val gaps = (cols - 1).toFloat()
            val rawKeyW = (layoutWidthDp - safeSideInput * 2f - safeGapInput * gaps) / cols
            if (rawKeyW >= minKeyWidthDp) {
                return SafeGeometryDp(safeSideInput, safeGapInput, rawKeyW, clamped = false)
            }
            val budget = (layoutWidthDp - cols * minKeyWidthDp).coerceAtLeast(0f)
            val minSide = WanwenSpec.KEYBOARD_SIDE_PADDING_MIN_DP.coerceAtMost(safeSideInput)
            val minGapSoft = WanwenSpec.KEY_GAP_H_MIN_DP.coerceAtMost(safeGapInput)

            // 1. 优先压缩左右留白（保持当前键距不变）
            val maxSideAtCurrentGap = ((budget - safeGapInput * gaps) / 2f).coerceIn(minSide, safeSideInput)
            val usedAtCurrentGap = maxSideAtCurrentGap * 2f + safeGapInput * gaps
            if (usedAtCurrentGap <= budget + 1e-4f) {
                val effW = (layoutWidthDp - usedAtCurrentGap) / cols
                return SafeGeometryDp(maxSideAtCurrentGap, safeGapInput, effW, clamped = true)
            }

            // 2. 留白压到下限后仍超预算，继续压横向键距（优先守住 2dp，极端窄屏允许继续压到 0dp）
            val remainingForGaps = (budget - minSide * 2f).coerceAtLeast(0f)
            val idealGap = if (gaps > 0f) (remainingForGaps / gaps) else 0f
            val finalGap =
                when {
                    idealGap >= minGapSoft -> idealGap.coerceAtMost(safeGapInput)
                    else -> idealGap.coerceIn(0f, safeGapInput)
                }
            val effW = (layoutWidthDp - minSide * 2f - finalGap * gaps) / cols
            return SafeGeometryDp(minSide, finalGap, effW, clamped = true)
        }

        /**
         * 从数字键盘点 ABC 返回主键盘时应落到的层：
         * 中文态且 nineKey=true 回九键，否则回 26 键；不改 settings。
         */
        fun returnLayout(asciiMode: Boolean, nineKey: Boolean): KeyLayout =
            if (!asciiMode && nineKey) t9 else letters

        /** 功能键宽度：1.4 键 */
        private const val FUNCTION_UNITS = 1.4f

        /** 数字层每列的基准宽度：2.0 键（五列等宽，五枚键都按 FILL 平分余量 → 同列同宽） */
        private const val SIDE_UNITS = 2.0f

        /** 底排一级切换键（符 / 123 / 中英）：1.1 键，参照搜狗的窄功能键 */
        private const val BOTTOM_SWITCH_UNITS = 1.1f

        /** 底排标点（，/ 。）：1.0 键 —— 搜狗的标点比功能键更窄，空格才是主角 */
        private const val BOTTOM_PUNCT_UNITS = 1.0f

        /** 窄屏放不下时本行键距的下限：再小两枚键帽就 visually 粘在一起（主人口径 ≥4dp） */
        private const val MIN_ROW_GAP_DP = 4f

        /**
         * 数字层最小可点宽度；底排字母层不再套这个下限，按搜狗比例让空格吃剩余。
         */
        private const val NUMBER_KEY_MIN_DP = 40f

        /** 第 1 排角标：数字 */
        private val ROW1_CORNERS = listOf("1", "2", "3", "4", "5", "6", "7", "8", "9", "0")

        /**
         * 第 2 排角标：符号。中文态直接提供全角标点（：；（）），英文态经 [asciiOf] 自动切显半角。
         * K 位是左双引号、L 位是单引号。
         */
        private val ROW2_CORNERS = listOf("-", "/", "：", "；", "（", "）", "~", "“", "’")

        /**
         * 第 3 排角标：`zxcvbnm` 七个字母的上档。
         * 中文态高频全角标点（。？！…、）一滑即出，英文态自动切半角（. ? ! ... _）。
         */
        private val ROW3_CORNERS = listOf("@", "#", "。", "？", "！", "…", "、")

        /** 角标对应的动作：中文态上屏中文全角符号，英文态上屏对应半角 */
        private fun cornerAction(text: String): KeyAction.Symbol {
            val ascii = asciiOf(text)
            val rimeVal = if (text == "…") '^'.code else ascii[0].code
            return KeyAction.Symbol(text, ascii, rimeVal)
        }

        /** 角标的 ASCII 映射（英文态键面与上屏统一用它） */
        private fun asciiOf(text: String): String =
            when (text) {
                "“", "”" -> "\""
                "‘", "’" -> "'"
                "。" -> "."
                "，" -> ","
                "：" -> ":"
                "；" -> ";"
                "（" -> "("
                "）" -> ")"
                "？" -> "?"
                "！" -> "!"
                "、" -> "_"
                "…" -> "..."
                else -> text
            }

        private fun letter(
            c: Char,
            corner: String = "",
        ) = Key(
            c.toString(),
            KeyKind.LETTER,
            KeyAction.ToRime(c.code),
            // 字母键用「倍键」定宽，不再各自 FILL：
            // FILL 会让九键排（第二排）变窄、第三排 7 个字母变宽（36.5dp），
            // 三排字母宽度不一致；改成统一 1 键 + 键距补偿 0.9dp，三排都是 34.25dp。
            width = KeyWidth.UNITS,
            units = 1f,
            corner = corner,
            cornerAscii = if (corner.isEmpty()) "" else asciiOf(corner),
            // 角标字符两条路都给：**上滑**（快，主路径）与**长按 450ms**（稳，慢手也能出）。
            swipeUp = if (corner.isEmpty()) null else cornerAction(corner),
            longPress = if (corner.isEmpty()) null else cornerAction(corner),
            longPressDelayMs = WanwenSpec.CORNER_LONG_PRESS_MS,
        )

        private fun digit(c: Char) =
            Key(c.toString(), KeyKind.LETTER, KeyAction.Symbol(c.toString(), c.toString(), c.code))

        /** 九键数字键：主字写字母组，右上角极淡小号角标写数字 */
        private fun t9Key(
            digit: Int,
            letters: String,
        ) = Key(
            label = letters,
            kind = KeyKind.LETTER,
            action = KeyAction.T9Digit(digit),
            width = KeyWidth.FILL,
            units = 1f,
            corner = digit.toString(),
            cornerAscii = digit.toString(),
            minWidthDp = 44f,
            cornerTertiary = true,
        )

        /** 九键左列合并槽：空闲标点 / 输入态音节，由 KeyboardView 自绘与处理滑动 */
        private fun t9Rail() =
            Key(
                label = "",
                kind = KeyKind.FUNCTION,
                action = KeyAction.T9Rail,
                width = KeyWidth.FILL,
                units = 1f,
            )

        private fun t9Space() =
            Key(
                label = "",
                kind = KeyKind.LETTER,
                action = KeyAction.Space,
                width = KeyWidth.FILL,
                units = 1f,
                corner = "0",
                cornerAscii = "0",
                mic = true,
                longPress = KeyAction.Voice,
                longPressDelayMs = WanwenSpec.SPACE_LONG_PRESS_MS,
                minWidthDp = 44f,
                cornerTertiary = true,
            )

        private fun t9Back() =
            Key(
                label = "",
                kind = KeyKind.FUNCTION,
                action = KeyAction.Backspace,
                icon = KeyIcon.BACKSPACE,
                width = KeyWidth.FILL,
                units = 1f,
                minWidthDp = 44f,
            )

        private fun t9Clear() =
            Key(
                label = "重输",
                kind = KeyKind.FUNCTION,
                action = KeyAction.T9Clear,
                width = KeyWidth.FILL,
                units = 1f,
                minWidthDp = 44f,
            )

        private fun t9Enter() =
            Key(
                label = "",
                kind = KeyKind.ENTER,
                action = KeyAction.Enter,
                icon = KeyIcon.ENTER,
                width = KeyWidth.FILL,
                units = 1f,
                minWidthDp = 44f,
            )

        private fun punct(
            label: String,
            ascii: String,
            fill: Boolean = false,
        ) = Key(
            label,
            KeyKind.LETTER,
            KeyAction.Symbol(label, ascii, ascii[0].code),
            width = if (fill) KeyWidth.FILL else KeyWidth.UNITS,
        )

        private fun switchLayer(
            label: String,
            longPress: KeyAction? = null,
        ) = Key(
            label,
            KeyKind.FUNCTION,
            KeyAction.SwitchLayer,
            units = FUNCTION_UNITS,
            longPress = longPress,
        )

        /** 中/英：地球图形，不摆「中/英」两个字（主人：功能键用图标） */
        private fun toggleAscii() =
            Key(
                "",
                KeyKind.FUNCTION,
                KeyAction.ToggleAscii,
                icon = KeyIcon.LANG,
                units = BOTTOM_SWITCH_UNITS,
                // 与「符 / 123」一起吸收底排余量（回车让出来的那一段均分给这三枚）
                width = KeyWidth.FILL,
            )

        /** 上档：1.4 键，图形自绘（不摆字体符号） */
        private fun shift() =
            Key(
                "",
                KeyKind.FUNCTION,
                KeyAction.Shift,
                icon = KeyIcon.SHIFT,
                units = FUNCTION_UNITS,
            )

        /**
         * 退格：**只删一个字**。
         *
         * 长按清空整段是误触灾难（删长词时手一停就把已写内容全抹掉），
         * 清空整段只留在编辑面板的「全部清空」。
         */
        private fun backspace() =
            Key(
                "",
                KeyKind.FUNCTION,
                KeyAction.Backspace,
                icon = KeyIcon.BACKSPACE,
                units = FUNCTION_UNITS,
            )

        /**
         * 回车 / 搜索。
         *
         * 字母层底排：**固定 1.5 键**（不再吸收余量）。主人 2026-11-02 口径——
         * 「回车宽度可以减小一点点，空格不变，均分点给符号、数字、中英文切换键位」，
         * 所以底排余量交给「符 / 123 / 中英」三枚 [KeyWidth.FILL] 均分，回车自己占定宽，
         * 行右缘仍与上排退格对齐（三枚 FILL 把余量吃干净）。
         *
         * 符号层底排（`ABC / ，/ 空格 / 。/ ⌫ / ↵`）没有那三枚切换键，回车仍要吸收余量，
         * 否则右下角会留一条空白——那条用法 [fill] = true。
         */
        private fun enter(fill: Boolean = false) =
            Key(
                "",
                KeyKind.ENTER,
                KeyAction.Enter,
                icon = KeyIcon.ENTER,
                // 1.8 键打底：从旧的 72.5dp 收一点点，同时别窄到写不下「搜索 / 发送」；
                // 符号层仍由调用方传入 fill=true 吸收余量。
                units = 1.8f,
                width = if (fill) KeyWidth.FILL else KeyWidth.UNITS,
            )

        /**
         * 空格：短按出空格；**长按 450ms 进语音**，麦克风画在键帽正中。
         *
         * 正中麦克风 + 整键=空格：短按永远是空格（不会因为落在中间就进语音），
         * 长按才进语音；语音不可用时回落成空格，不吞键。
         */
        private fun space() =
            Key(
                "",
                KeyKind.LETTER,
                KeyAction.Space,
                // 搜狗口径：空格不再吃满全行，固定 3.2 键；剩下的宽度给「功能键/回车」
                width = KeyWidth.UNITS,
                units = 3.2f,
                // 正中一枚 18dp 麦克风：看得见的语音入口；命中区就是整枚空格（见 KeyboardView）
                mic = true,
                // 同键双动作：短按必出空格；长按才进语音；语音不可用回落空格。
                longPress = KeyAction.Voice,
                longPressDelayMs = WanwenSpec.SPACE_LONG_PRESS_MS,
            )

        /** 底排「123」：点开数字键盘（1.1 键打底，吸收底排余量的三枚之一） */
        private fun numbersKey() =
            Key(
                "123",
                KeyKind.FUNCTION,
                KeyAction.OpenNumbers,
                units = BOTTOM_SWITCH_UNITS,
                // 回车不再吸收余量后，余量由「符 / 123 / 中英」三枚均分（主人：分给这三键）
                width = KeyWidth.FILL,
            )

        /** 底排「符」：直接开符号面板（与数字键盘里的「符」同一落点） */
        private fun symbolBottomKey() =
            Key(
                "符",
                KeyKind.FUNCTION,
                KeyAction.OpenPanel,
                units = BOTTOM_SWITCH_UNITS,
                width = KeyWidth.FILL,
            )

        /**
         * 底排「，」：**只保留短按**。
         *
         * 以前这个键带角标「。」+ 上滑 + 长按出句号，窄屏上主字与角标挤在一起，
         * 上滑还容易误触。主人明确要求：删掉角标 / 上滑 / 长按，只留短按「，」；
         * 句号是右边那枚独立键。
         */
        private fun comma() =
            Key(
                "，",
                KeyKind.LETTER,
                KeyAction.Symbol("，", ",", ','.code),
                units = BOTTOM_PUNCT_UNITS,
            )

        /**
         * 句号键：独立的一枚，短按「。」（英文态「.」）。
         *
         * 主人口径「右边句号键独立保留」——它与逗号键不再共用角标 / 长按，
         * 也不再靠长按去够另一个标点。
         */
        private fun period() =
            punct("。", ".").copy(
                units = BOTTOM_PUNCT_UNITS,
            )

        // ---- 数字键盘（严格五列）----

        /**
         * 数字层的一枚键：**每行五枚，每列等宽**。
         *
         * 五枚键全部按 [KeyWidth.FILL] 平分本行余量。一行五键只吃 4 条键距，比字母层的
         * 10 键少 5 条；这 5 条键距的宽度由本行五枚键平分 —— 每枚各得
         * 「[SIDE_UNITS] 键 + 1 条键距」。每行走的是**同一条算式**，所以同一列在任何一行
         * 都是同一个宽度，左右边缘逐行对齐。
         *
         * 以前是「左右两列 2.0 键死宽 + 中间按行 FILL」：有空格的那一行多一枚 FILL，
         * 空格就比右列宽一截，`.` 被挤到第 4 列（主人 T-203 截图：「右列不直、
         * 回车 / 返回按不到」）。现在数字层不再有第二套宽度算法。
         */
        private fun numberLayerKey(
            label: String,
            kind: KeyKind,
            action: KeyAction,
            labelSp: Float = 0f,
            icon: KeyIcon? = null,
        ) = Key(
            label,
            kind,
            action,
            icon = icon,
            units = SIDE_UNITS,
            width = KeyWidth.FILL,
            labelSp = labelSp,
            // 五列等宽后窄屏（<300dp）仍要保证点得中：下限交给 placeBoxes 的补宽分支
            minWidthDp = NUMBER_KEY_MIN_DP,
        )

        /**
         * 运算符 / `@` / `.`：灰键帽；视觉减号 `−` 上屏标准 ASCII `-`。
         * 数字层左侧运算键长按快捷上屏：+→±、−→—、×→÷、@→.com，右上角极淡角标提示。
         */
        private fun sideKey(text: String): Key {
            val out = if (text == "−") "-" else text
            val longPress =
                when (text) {
                    "+" -> KeyAction.Symbol("±", "±", '±'.code)
                    "−" -> KeyAction.Symbol("—", "—", '—'.code)
                    "×" -> KeyAction.Symbol("÷", "÷", '÷'.code)
                    "@" -> KeyAction.Symbol(".com", ".com", '.'.code)
                    else -> null
                }
            val corner =
                when (text) {
                    "+" -> "±"
                    "−" -> "—"
                    "×" -> "÷"
                    "@" -> ".com"
                    else -> ""
                }
            return numberLayerKey(text, KeyKind.FUNCTION, KeyAction.Symbol(out, out, out[0].code)).copy(
                longPress = longPress,
                corner = corner,
                cornerTertiary = corner.isNotEmpty(),
            )
        }

        /** 数字：白键帽 */
        private fun numberKey(c: Char) =
            numberLayerKey(c.toString(), KeyKind.LETTER, KeyAction.Symbol(c.toString(), c.toString(), c.code))

        /** 右列「空格」：灰键帽写「空格」两个字 */
        private fun spaceWide() =
            numberLayerKey("空格", KeyKind.FUNCTION, KeyAction.Space, labelSp = WanwenSpec.FONT_SPACE_LABEL_SP)

        /** 底排「符」：灰键帽，直接开符号面板 */
        private fun symbolBottomNumbers() = numberLayerKey("符", KeyKind.FUNCTION, KeyAction.OpenPanel)

        /** 底排「ABC」：**短按即回字母层**（不藏长按、不绕菜单） */
        private fun backToLetters() = numberLayerKey("ABC", KeyKind.FUNCTION, KeyAction.OpenLetters)

        /** 底排退格：图形键帽，只删一个字（清空整段只留在编辑面板） */
        private fun sideBackspace() =
            numberLayerKey("", KeyKind.FUNCTION, KeyAction.Backspace, icon = KeyIcon.BACKSPACE)

        private fun sideEnter() =
            numberLayerKey("", KeyKind.ENTER, KeyAction.Enter, icon = KeyIcon.ENTER)

        /**
         * 字母层，四排（26 个字母 + 8 个功能键）：
         * 1. `qwertyuiop` 10 键（右上角标 1–0）
         * 2. `asdfghjkl` 9 键整体居中（右上角标 - / : ; ( ) ~ “ ”）
         * 3. `⇧` · `zxcvbnm` 7 键 · `⌫`（首末两个功能键各 1.4 键）
         * 4. `符 · 123 · ，· 空格 · 。· 中/英 · ↵` —— **七格**（设计 §7）
         *
         * 第 3 排 1.4 + 7 + 1.4 = 9.8 键，比第 1 排少 0.2 键 —— 这 0.2 由该排 7 个字母
         * 均摊，功能键宽度不动，三排首末缘因此同线。
         *
         * **底排两条硬口径**：空格 = 第 3 排 c/v/b 三键连缝的合计宽度
         * （[KeyWidth.THREE_LETTERS]）；其余各键按 1.2 / 0.9 键定宽，剩下的余量全部给
         * 右下角的回车 / 搜索键（[KeyWidth.FILL]）——动作型回车要在里面写「搜索」两个字。
         */
        /**
         * 字母层，四排（26 个字母 + 8 个功能键）：
         * 1. `qwertyuiop` 10 键（右上角标 1–0）
         * 2. `asdfghjkl` 9 键整体居中（右上角标 - / : ; ( ) ~ “ ”）
         * 3. `⇧` · `zxcvbnm` 7 键 · `⌫`（首末两个功能键各 1.4 键）
         * 4. `123` · `😊` · `，` · `空格` · `中/英` · `↵` —— **六格**，与微信一致
         *
         * 退格从底排挪到第 3 排右端（微信就在那），底排因此空出一格给「123」「😊」；
         * 「符」不再占键位，符号入口在宫格菜单与数字键盘里。
         *
         * 第 3 排 1.4 + 7 + 1.4 = 9.8 键，比第 1 排少 0.2 键 —— 这 0.2 由该排 7 个字母
         * 均摊，功能键宽度不动，三排首末缘因此同线。
         *
         * **底排两条硬口径**（v5-C）：空格 = 第 3 排 c/v/b 三键连缝的合计宽度
         * （[KeyWidth.THREE_LETTERS]）；多出来的宽度全部给右下角的回车 / 搜索键
         * （[KeyWidth.FILL]），它在动作型回车态要有足够宽度写字。
         */
        val letters: KeyLayout =
            KeyLayout(
                id = "letters",
                rows =
                    listOf(
                        KeyRow("qwertyuiop".mapIndexed { i, c -> letter(c, ROW1_CORNERS[i]) }),
                        KeyRow("asdfghjkl".mapIndexed { i, c -> letter(c, ROW2_CORNERS[i]) }, centered = true),
                        KeyRow(
                            listOf(shift()) +
                                "zxcvbnm".mapIndexed { i, c -> letter(c, ROW3_CORNERS[i]) } +
                                backspace(),
                            // 第三排 9 键、比整行窄 0.2 键：**不居中**——居中的代价是
                            // ⇧ 左缘 / ⌫ 右缘各离屏幕边 7dp，那片区域是死区（点了没反应）。
                            // 余量交给首末两枚功能键（⇧ 左缘 5、⌫ 右缘 406），字母键仍是 34.25dp。
                            centered = false,
                        ),
                        KeyRow(
                            listOf(
                                symbolBottomKey(),
                                numbersKey(),
                                comma(),
                                space(),
                                period(),
                                toggleAscii(),
                                enter(),
                            ),
                        ),
                    ),
            )

        /** 26 键 + 独立数字行（alpha76）：顶部 1–0 一行，其余与 [letters] 相同 */
        val lettersNumberRow: KeyLayout =
            KeyLayout(
                id = "letters",
                rows =
                    listOf(
                        KeyRow(
                            (1..9).map { d ->
                                Key(
                                    label = d.toString(),
                                    kind = KeyKind.LETTER,
                                    action = KeyAction.Symbol(d.toString(), d.toString(), '0'.code + d),
                                    width = KeyWidth.UNITS,
                                    units = 1f,
                                )
                            } + listOf(
                                Key(
                                    label = "0",
                                    kind = KeyKind.LETTER,
                                    action = KeyAction.Symbol("0", "0", '0'.code),
                                    width = KeyWidth.UNITS,
                                    units = 1f,
                                ),
                            ),
                        ),
                    ) + letters.rows,
            )

        /**
         * 九键拼音（T9）：5 列 × 4 排，跨行合并槽。
         * - 左列 1–3 排合并：空闲标点 / 输入态音节筛选；
         * - 中间 3×3：1 分词 + 2–9 字母大主字（数字极淡角标）；
         * - 右列：⌫ / 重输 / 2 排高回车；
         * - 底排：符 / 123 / 空格 / 中英（+ 回车占用右列）。
         */
        val t9: KeyLayout =
            KeyLayout(
                id = "t9",
                rows =
                    listOf(
                        KeyRow(
                            listOf(
                                t9Rail(),
                                Key("分词", KeyKind.LETTER, KeyAction.T9Separator, width = KeyWidth.FILL, units = 1f, corner = "1", cornerAscii = "1", minWidthDp = 44f, cornerTertiary = true),
                                t9Key(2, "ABC"),
                                t9Key(3, "DEF"),
                                t9Back(),
                            ),
                        ),
                        KeyRow(listOf(t9Key(4, "GHI"), t9Key(5, "JKL"), t9Key(6, "MNO"), t9Clear())),
                        KeyRow(listOf(t9Key(7, "PQRS"), t9Key(8, "TUV"), t9Key(9, "WXYZ"), t9Enter())),
                        KeyRow(
                            listOf(
                                Key("符", KeyKind.FUNCTION, KeyAction.OpenPanel, width = KeyWidth.FILL, units = 1f, minWidthDp = 44f),
                                Key("123", KeyKind.FUNCTION, KeyAction.OpenNumbers, width = KeyWidth.FILL, units = 1f, minWidthDp = 44f),
                                t9Space(),
                                Key("中/英", KeyKind.FUNCTION, KeyAction.ToggleAscii, width = KeyWidth.FILL, units = 1f, minWidthDp = 44f),
                            ),
                        ),
                    ),
            )

        /**
         * 数字键盘：四排 × **严格五列**（与字母层同高，切换时输入法总高不跳）。
         *
         * | ×   | 1 | 2 | 3 | ⌫   |
         * | −   | 4 | 5 | 6 | 空格 |
         * | +   | 7 | 8 | 9 | @    |
         * | ABC | 符 | 0 | . | ↵   |
         *
         * 四条硬口径（T-203 主人截图点名的）：
         * 1. **五列等宽、逐行左右边缘对齐**：右缘 `空格 / @ / . / ↵` 是一条直线，`.` 不再落到第 4 列；
         * 2. `0` 与 `5` / `8` 同一中列（第 3 列），小数与号码不用跨排找；
         * 3. `ABC` **短按**即回字母层（[KeyAction.OpenLetters]），`符` 与 `↵` 照旧在；
         * 4. 运算符保留 `×` `−` `+`：十数字 + 空格/@/./⌫/↵/符/ABC + 四运算符共 21 枚，
         *    四排五列只有 20 格 —— 舍掉最少用的 `÷`，其余一个不少。
         *
         * 顶部那条 `° ? ! … ' . % :` + `×` 画在顶栏里（[TopBar]），不占键区高度，
         * 所以切到数字键盘时键区一像素都不动。
         */
        val numbers: KeyLayout = numbersLayout(allowBackToLetters = true)

        /** 通用数字键盘（可禁止返回字母层，用于纯数字 / 数字密码框） */
        fun numbersLayout(allowBackToLetters: Boolean = true): KeyLayout =
            KeyLayout(
                id = "numbers",
                rows =
                    listOf(
                        KeyRow(listOf(sideKey("×"), numberKey('1'), numberKey('2'), numberKey('3'), sideBackspace())),
                        KeyRow(listOf(sideKey("−"), numberKey('4'), numberKey('5'), numberKey('6'), spaceWide())),
                        KeyRow(listOf(sideKey("+"), numberKey('7'), numberKey('8'), numberKey('9'), sideKey("@"))),
                        KeyRow(
                            listOf(
                                if (allowBackToLetters) backToLetters() else sideKey("-"),
                                symbolBottomNumbers(),
                                numberKey('0'),
                                sideKey("."),
                                sideEnter(),
                            ),
                        ),
                    ),
            )

        /** 电话号码专用数字盘：补齐 `* / # / ( / )`，不提供逃逸回字母层 */
        val phoneNumbers: KeyLayout =
            KeyLayout(
                id = "numbers",
                rows =
                    listOf(
                        KeyRow(listOf(sideKey("*"), numberKey('1'), numberKey('2'), numberKey('3'), sideBackspace())),
                        KeyRow(listOf(sideKey("#"), numberKey('4'), numberKey('5'), numberKey('6'), spaceWide())),
                        KeyRow(listOf(sideKey("("), numberKey('7'), numberKey('8'), numberKey('9'), sideKey("+"))),
                        KeyRow(
                            listOf(
                                sideKey(")"),
                                symbolBottomNumbers(),
                                numberKey('0'),
                                sideKey("−"),
                                sideEnter(),
                            ),
                        ),
                    ),
            )

        /** 日期时间专用数字盘：补齐 `: / / / - / .`，不提供逃逸回字母层 */
        val datetimeNumbers: KeyLayout =
            KeyLayout(
                id = "numbers",
                rows =
                    listOf(
                        KeyRow(listOf(sideKey(":"), numberKey('1'), numberKey('2'), numberKey('3'), sideBackspace())),
                        KeyRow(listOf(sideKey("/"), numberKey('4'), numberKey('5'), numberKey('6'), spaceWide())),
                        KeyRow(listOf(sideKey("−"), numberKey('7'), numberKey('8'), numberKey('9'), sideKey("."))),
                        KeyRow(
                            listOf(
                                sideKey(" "),
                                symbolBottomNumbers(),
                                numberKey('0'),
                                sideKey(","),
                                sideEnter(),
                            ),
                        ),
                    ),
            )

        private fun emailBottomRow(): KeyRow =
            KeyRow(
                listOf(
                    symbolBottomKey(),
                    numbersKey(),
                    Key("@", KeyKind.FUNCTION, KeyAction.Symbol("@", "@", '@'.code), units = BOTTOM_PUNCT_UNITS),
                    space(),
                    Key(
                        ".",
                        KeyKind.FUNCTION,
                        KeyAction.Symbol(".", ".", '.'.code),
                        units = BOTTOM_PUNCT_UNITS,
                        longPress = KeyAction.Symbol(".com", ".com", '.'.code),
                        corner = ".com",
                        cornerTertiary = true,
                    ),
                    toggleAscii(),
                    enter(),
                ),
            )

        private fun urlBottomRow(): KeyRow =
            KeyRow(
                listOf(
                    symbolBottomKey(),
                    numbersKey(),
                    Key("/", KeyKind.FUNCTION, KeyAction.Symbol("/", "/", '/'.code), units = BOTTOM_PUNCT_UNITS),
                    space(),
                    Key(
                        ".",
                        KeyKind.FUNCTION,
                        KeyAction.Symbol(".", ".", '.'.code),
                        units = BOTTOM_PUNCT_UNITS,
                        longPress = KeyAction.Symbol(".com", ".com", '.'.code),
                        corner = ".com",
                        cornerTertiary = true,
                    ),
                    toggleAscii(),
                    enter(),
                ),
            )

        val lettersEmail: KeyLayout = KeyLayout(id = "letters", rows = letters.rows.dropLast(1) + listOf(emailBottomRow()))
        val lettersEmailNumberRow: KeyLayout = KeyLayout(id = "letters", rows = lettersNumberRow.rows.dropLast(1) + listOf(emailBottomRow()))
        val lettersUrl: KeyLayout = KeyLayout(id = "letters", rows = letters.rows.dropLast(1) + listOf(urlBottomRow()))
        val lettersUrlNumberRow: KeyLayout = KeyLayout(id = "letters", rows = lettersNumberRow.rows.dropLast(1) + listOf(urlBottomRow()))

        /**
         * 密码专用安全字母键盘（5 排）：自带顶部 1–0 数字行与二三排副符号角标，
         * 去掉中英切换与表情入口，专注 ASCII 密码输入并避免误触切换语言。
         */
        val passwordLetters: KeyLayout =
            KeyLayout(
                id = "letters",
                rows =
                    lettersNumberRow.rows.dropLast(1) +
                        listOf(
                            KeyRow(
                                listOf(
                                    Key("符", KeyKind.FUNCTION, KeyAction.OpenPanel, units = 1.5f, minWidthDp = WanwenSpec.KEY_MIN_TAP_DP),
                                    Key("_", KeyKind.FUNCTION, KeyAction.Symbol("_", "_", '_'.code), units = 1f, minWidthDp = WanwenSpec.KEY_MIN_TAP_DP),
                                    Key("安全输入", KeyKind.FUNCTION, KeyAction.Space, width = KeyWidth.THREE_LETTERS, labelSp = 13.5f, minWidthDp = WanwenSpec.KEY_MIN_TAP_DP),
                                    Key(".", KeyKind.FUNCTION, KeyAction.Symbol(".", ".", '.'.code), units = 1f, minWidthDp = WanwenSpec.KEY_MIN_TAP_DP),
                                    Key("@", KeyKind.FUNCTION, KeyAction.Symbol("@", "@", '@'.code), units = 1f, minWidthDp = WanwenSpec.KEY_MIN_TAP_DP),
                                    enter(),
                                ),
                            ),
                        ),
            )

        /** 横屏分体最小生效宽度（dp），分屏小窗窄于此值时自动回退整行排布 */
        private const val SPLIT_MIN_WIDTH_DP = 520f
        private const val SPLIT_GAP_RATIO = 0.22f
        private const val SPLIT_GAP_MIN_DP = 96f
        private const val SPLIT_GAP_MAX_DP = 200f

        private fun splitSpaceLeft(
            units: Float = 2.1f,
            label: String = "",
            kind: KeyKind = KeyKind.LETTER,
            mic: Boolean = true,
            longPress: KeyAction? = KeyAction.Voice,
        ) = Key(
            if (mic) "" else label,
            kind,
            KeyAction.Space,
            width = KeyWidth.UNITS,
            units = units,
            mic = mic,
            longPress = longPress,
            labelSp = if (label == "安全输入") 13.5f else WanwenSpec.FONT_SPACE_LABEL_SP,
            minWidthDp = WanwenSpec.KEY_MIN_TAP_DP,
        )

        private fun splitSpaceRight(units: Float = 1.7f) =
            splitSpaceLeft(units)

        private fun splitRow3(): KeyRow =
            KeyRow(
                listOf(shift().copy(width = KeyWidth.UNITS, units = 1.25f)) +
                    "zxcv".mapIndexed { i, c -> letter(c, ROW3_CORNERS[i]).copy(units = 0.94f) } +
                    "bnm".mapIndexed { i, c -> letter(c, ROW3_CORNERS[i + 4]).copy(units = 1.0f) } +
                    backspace().copy(width = KeyWidth.UNITS, units = 2.0f),
                splitIndex = 5,
            )

        private fun splitNumberRow(): KeyRow =
            KeyRow(
                ((1..9).map { d ->
                    Key(
                        label = d.toString(),
                        kind = KeyKind.LETTER,
                        action = KeyAction.Symbol(d.toString(), d.toString(), '0'.code + d),
                        width = KeyWidth.UNITS,
                        units = 1f,
                    )
                } + Key(
                    label = "0",
                    kind = KeyKind.LETTER,
                    action = KeyAction.Symbol("0", "0", '0'.code),
                    width = KeyWidth.UNITS,
                    units = 1f,
                )),
                splitIndex = 5,
            )

        /** 横屏分体 26 键（4 排，左右双空格） */
        val lettersSplit: KeyLayout =
            KeyLayout(
                id = "letters",
                rows =
                    listOf(
                        KeyRow("qwertyuiop".mapIndexed { i, c -> letter(c, ROW1_CORNERS[i]) }, splitIndex = 5),
                        KeyRow("asdfghjkl".mapIndexed { i, c -> letter(c, ROW2_CORNERS[i]) }, splitIndex = 5),
                        splitRow3(),
                        KeyRow(
                            listOf(
                                symbolBottomKey().copy(width = KeyWidth.UNITS, units = 1.0f),
                                numbersKey().copy(width = KeyWidth.UNITS, units = 1.0f),
                                comma().copy(width = KeyWidth.UNITS, units = 0.9f),
                                splitSpaceLeft(2.1f),
                                splitSpaceRight(1.7f),
                                period().copy(width = KeyWidth.UNITS, units = 0.9f),
                                toggleAscii().copy(width = KeyWidth.UNITS, units = 1.1f),
                                enter().copy(width = KeyWidth.UNITS, units = 1.3f),
                            ),
                            splitIndex = 4,
                        ),
                    ),
            )

        /** 横屏分体 26 键 + 独立数字行（5 排，左右双空格） */
        val lettersNumberRowSplit: KeyLayout =
            KeyLayout(
                id = "letters",
                rows = listOf(splitNumberRow()) + lettersSplit.rows,
            )

        /** 横屏分体密码键盘（5 排，带 1–0 数字行与左右双空格） */
        val passwordLettersSplit: KeyLayout =
            KeyLayout(
                id = "letters",
                rows =
                    listOf(splitNumberRow()) +
                        lettersSplit.rows.dropLast(1) +
                        listOf(
                            KeyRow(
                                listOf(
                                    Key("符", KeyKind.FUNCTION, KeyAction.OpenPanel, width = KeyWidth.UNITS, units = 1.25f, minWidthDp = WanwenSpec.KEY_MIN_TAP_DP),
                                    Key("_", KeyKind.FUNCTION, KeyAction.Symbol("_", "_", '_'.code), width = KeyWidth.UNITS, units = 1.0f, minWidthDp = WanwenSpec.KEY_MIN_TAP_DP),
                                    splitSpaceLeft(2.75f, label = "安全输入", kind = KeyKind.FUNCTION, mic = false, longPress = null),
                                    splitSpaceLeft(2.0f, label = "安全输入", kind = KeyKind.FUNCTION, mic = false, longPress = null),
                                    Key(".", KeyKind.FUNCTION, KeyAction.Symbol(".", ".", '.'.code), width = KeyWidth.UNITS, units = 0.9f, minWidthDp = WanwenSpec.KEY_MIN_TAP_DP),
                                    Key("@", KeyKind.FUNCTION, KeyAction.Symbol("@", "@", '@'.code), width = KeyWidth.UNITS, units = 0.9f, minWidthDp = WanwenSpec.KEY_MIN_TAP_DP),
                                    enter().copy(width = KeyWidth.UNITS, units = 1.2f),
                                ),
                                splitIndex = 3,
                            ),
                        ),
            )

        /**
         * 数字密码乱序安全键盘（4 排 × 5 列）：0–9 键位按给定排列落位，
         * 退格与回车保持固定位置以保留删除/确认肌肉记忆。
         */
        fun shuffledNumbers(
            digits: List<Char> = ('0'..'9').shuffled(),
            allowBackToLetters: Boolean = true,
        ): KeyLayout {
            val d = if (digits.size == 10 && digits.toSet().size == 10) digits else ('0'..'9').shuffled()
            return KeyLayout(
                id = "numbers",
                rows =
                    listOf(
                        KeyRow(listOf(sideKey("×"), numberKey(d[0]), numberKey(d[1]), numberKey(d[2]), sideBackspace())),
                        KeyRow(listOf(sideKey("−"), numberKey(d[3]), numberKey(d[4]), numberKey(d[5]), spaceWide())),
                        KeyRow(listOf(sideKey("+"), numberKey(d[6]), numberKey(d[7]), numberKey(d[8]), sideKey("@"))),
                        KeyRow(
                            listOf(
                                if (allowBackToLetters) backToLetters() else numberLayerKey("重排", KeyKind.FUNCTION, KeyAction.OpenNumbers),
                                symbolBottomNumbers(),
                                numberKey(d[9]),
                                sideKey("."),
                                sideEnter(),
                            ),
                        ),
                    ),
            )
        }

        /**
         * 符号层，同样四排：数字一排 / 中文标点两排 / 底排同字母层（首键 ABC）。
         */
        val symbols: KeyLayout =
            KeyLayout(
                id = "symbols",
                rows =
                    listOf(
                        KeyRow("1234567890".map(::digit)),
                        KeyRow(
                            listOf(
                                punct("，", ","),
                                punct("。", "."),
                                punct("？", "?"),
                                punct("！", "!"),
                                punct("、", "\\"),
                                punct("：", ":"),
                                punct("；", ";"),
                                punct("“", "\""),
                                punct("”", "\""),
                            ),
                            centered = true,
                        ),
                        KeyRow(
                            listOf(
                                punct("（", "(", fill = true),
                                punct("）", ")", fill = true),
                                punct("《", "<", fill = true),
                                punct("》", ">", fill = true),
                                punct("【", "[", fill = true),
                                punct("】", "]", fill = true),
                                punct("…", "^", fill = true),
                            ) + switchLayer("符", KeyAction.OpenPanel),
                        ),
                        KeyRow(
                            listOf(
                                switchLayer("ABC"),
                                comma(),
                                space(),
                                period(),
                                backspace(),
                                enter(fill = true),
                            ),
                        ),
                    ),
            )
    }
}
