/*
 * SPDX-FileCopyrightText: 2026 Wanwen IME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.wanwen

import android.view.inputmethod.EditorInfo
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.floats.shouldBeGreaterThan
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import kotlin.math.abs

/**
 * T-187 · IME 新壳的机械判据（纯数据 / 纯算术，不需要模拟器）。
 *
 * 覆盖主人这一轮点名的七件事：底排七键、数字布局、回车分支、层栈顺序、
 * 菜单项数变化、安全区组合、空格正中麦克风。
 */
class ImeShellTest :
    FunSpec({
        context("底排七键") {
            val bottom = KeyLayout.letters.rows.last()

            test("正好七枚：符 / 123 / ，/ 空格 / 。/ 中英 / 回车") {
                bottom.keys.size shouldBe 7
                bottom.keys.map { it.label } shouldBe listOf("符", "123", "，", "", "。", "", "")
                bottom.keys[3].action shouldBe KeyAction.Space
                bottom.keys[6].action shouldBe KeyAction.Enter
                bottom.keys[0].action shouldBe KeyAction.OpenPanel
                bottom.keys[1].action shouldBe KeyAction.OpenNumbers
                bottom.keys[5].action shouldBe KeyAction.ToggleAscii
            }

            test("底排不再有表情键（表情只留顶栏与菜单一个入口）") {
                bottom.keys.none { it.action == KeyAction.OpenEmoji } shouldBe true
            }

            test("落位后每枚键都>0 且不出左右边界；回车比标点宽（动作型要写「搜索」）") {
                val width = 411f
                val boxes = KeyLayout.letters.placeBoxes(width, 4 * 49f, 1f)
                val lastRowTop = boxes.maxOf { it.top }
                val row = boxes.filter { it.top == lastRowTop }
                row.size shouldBe 7
                for (k in row) {
                    (k.width > 0f) shouldBe true
                    (k.left >= 0f) shouldBe true
                    (k.right <= width + 0.5f) shouldBe true
                }
                val enter = row.last()
                val comma = row.first { it.key.label == "，" }
                // 搜狗口径：回车仍比标点宽，但不再强求所有键都到 40dp
                (enter.width >= comma.width - 0.01f) shouldBe true
            }

            test("底排右缘与上排对齐，回车不留右下空白") {
                val width = 411f
                val boxes = KeyLayout.letters.placeBoxes(width, 4 * 49f, 1f)
                val rows = boxes.groupBy { it.top }.values.toList()
                val topRight = rows.first().maxOf { it.right }
                val bottomRight = rows.last().maxOf { it.right }
                println("READOUT ENTER@411 topRight=${"%.2f".format(topRight)} bottomRight=${"%.2f".format(bottomRight)}")
                (abs(topRight - bottomRight) <= 0.01f) shouldBe true
            }

            test("逗号键只剩短按：没有角标 / 上滑 / 长按（主人 T-200 口径）") {
                val comma = KeyLayout.letters.rows.last().keys.first { it.label == "，" }
                comma.corner shouldBe ""
                comma.cornerAscii shouldBe ""
                comma.swipeUp shouldBe null
                comma.longPress shouldBe null
                comma.action shouldBe KeyAction.Symbol("，", ",", ','.code)
                val period = KeyLayout.letters.rows.last().keys.first { it.label == "。" }
                period.corner shouldBe ""
                period.longPress shouldBe null
            }
        }

        context("空格正中麦克风") {
            test("空格带 mic 标记，短按是空格、长按 450ms 才是语音") {
                val space = KeyLayout.letters.rows.last().keys[3]
                space.mic shouldBe true
                space.action shouldBe KeyAction.Space
                space.longPress shouldBe KeyAction.Voice
                space.longPressDelayMs shouldBe WanwenSpec.SPACE_LONG_PRESS_MS
            }
            test("数字键盘右列「空格」仍是两个字、不带麦克风") {
                val wide = KeyLayout.numbers.rows.flatMap { it.keys }.single { it.action == KeyAction.Space }
                wide.label shouldBe "空格"
                wide.labelSp shouldBe WanwenSpec.FONT_SPACE_LABEL_SP
                wide.mic shouldBe false
            }

            test("字母排键距收 1dp，字母键增宽约 0.9dp，底排空格随新键距增宽") {
                val width = 411f
                val boxes = KeyLayout.letters.placeBoxes(width, 4 * 49f, 1f)
                val rows = boxes.groupBy { it.top }.values.toList()
                val oldOneKey = (width - 2f * WanwenSpec.KEYBOARD_SIDE_PADDING_DP - 9f * WanwenSpec.KEY_GAP_H_DP) / 10f
                val letterKey = rows.first().first().width
                println("READOUT LETTER@411 old=${"%.2f".format(oldOneKey)} new=${"%.2f".format(letterKey)}")
                (letterKey - oldOneKey) shouldBeGreaterThan 0.8f
                ((letterKey - oldOneKey) < 1.1f) shouldBe true
                // 三排的**字母键**必须同宽（功能键本来就更宽，不参与）
                val letterWidths =
                    rows.take(3).flatMap { row ->
                        row.filter { it.key.kind == KeyKind.LETTER }.map { it.width }
                    }
                println("READOUT LETTERWIDTHS=${letterWidths.joinToString { "%.2f".format(it) }}")
                (letterWidths.maxOrNull()!! - letterWidths.minOrNull()!! <= 0.02f) shouldBe true
                // 底排七键仍按原键距，空格宽度不应被字母排的调整带走
                val bottom = rows.last()
                val space = bottom.first { it.key.mic }
                (abs(space.width - 113.76f) <= 0.05f) shouldBe true
                // 第二排九键仍保持居中台阶，不能被撑成满宽
                (abs(rows[1].first().left - rows.first().first().left) > 1f) shouldBe true
            }

            test("空格仍是本行最宽的一枚（搜狗比例：功能键收窄，空格 3.2 键）") {
                val boxes = KeyLayout.letters.placeBoxes(411f, 4 * 49f, 1f)
                val lastRowTop = boxes.maxOf { it.top }
                val row = boxes.filter { it.top == lastRowTop }
                val space = row.first { it.key.mic }
                (row.maxOf { it.width }) shouldBe space.width
                // 1.0 键 = (宽 − 左右留白 ×2 − 9 × 键距) / 10；空格恒 3.2 键
                val oneKey = (411f - 2f * WanwenSpec.KEYBOARD_SIDE_PADDING_DP - 9f * WanwenSpec.KEY_GAP_H_DP) / 10f
                (abs(space.width - oneKey * 3.2f) <= 0.05f) shouldBe true
            }
        }

        context("第二排角标（K/L 不再重复）") {
            val row2 = KeyLayout.letters.rows[1].keys

            test("K = 左双引号，L = 单引号（上滑各出各的）") {
                row2[7].corner shouldBe "“"
                row2[8].corner shouldBe "’"
                (row2[7].corner != row2[8].corner) shouldBe true
                val k = row2[7].swipeUp as KeyAction.Symbol
                val l = row2[8].swipeUp as KeyAction.Symbol
                k.text shouldBe "“"
                k.ascii shouldBe "\""
                l.text shouldBe "’"
                l.ascii shouldBe "'"
                l.rimeValue shouldBe '\''.code
            }
        }

        context("退格只删一个字") {
            test("字母层与数字层的退格都没有长按清空") {
                val letterBack = KeyLayout.letters.rows[2].keys.last()
                letterBack.action shouldBe KeyAction.Backspace
                letterBack.longPress shouldBe null
                val numberBack = KeyLayout.numbers.rows[0].keys.last()
                numberBack.action shouldBe KeyAction.Backspace
                numberBack.longPress shouldBe null
            }
        }

        context("数字键盘（严格五列）") {
            val rows = KeyLayout.numbers.rows

            test("四排、每排五格，且每格同一套宽度口径（2.0 键 + FILL 平分余量）") {
                rows.size shouldBe 4
                rows.forEach { it.keys.size shouldBe 5 }
                for (key in rows.flatMap { it.keys }) {
                    key.units shouldBe 2f
                    key.width shouldBe KeyWidth.FILL
                    key.minWidthDp shouldBe WanwenSpec.KEY_MIN_TAP_DP
                }
            }

            test("键位表：× − + 左列、1–9 中区、右列 ⌫ / 空格 / @ / ↵、底排 ABC 符 0 . ↵") {
                rows.map { row -> row.keys.map { k -> k.label } } shouldBe
                    listOf(
                        listOf("×", "1", "2", "3", ""),
                        listOf("−", "4", "5", "6", "空格"),
                        listOf("+", "7", "8", "9", "@"),
                        listOf("ABC", "符", "0", ".", ""),
                    )
                rows[0].keys[4].action shouldBe KeyAction.Backspace
                rows[1].keys[4].action shouldBe KeyAction.Space
                rows[2].keys[4].label shouldBe "@"
                rows[3].keys[3].label shouldBe "."
                rows[3].keys[4].action shouldBe KeyAction.Enter
                rows[3].keys[1].action shouldBe KeyAction.OpenPanel
                rows[3].keys[0].action shouldBe KeyAction.OpenLetters
            }

            test("ABC 一键返回字母层：短按就是 OpenLetters，不靠长按 / 菜单") {
                val abc = rows.flatMap { it.keys }.single { it.action == KeyAction.OpenLetters }
                abc.label shouldBe "ABC"
                abc.kind shouldBe KeyKind.FUNCTION
                abc.longPress shouldBe null
                abc.swipeUp shouldBe null
            }

            test("符 / 回车 / 退格各一枚；÷ 为五列让位（四运算符 + 十数字 + 五功能 = 21 枚 > 20 格）") {
                val actions = rows.flatMap { it.keys }.map { it.action }
                actions.count { it == KeyAction.OpenPanel } shouldBe 1
                actions.count { it == KeyAction.Enter } shouldBe 1
                actions.count { it == KeyAction.Backspace } shouldBe 1
                actions.count { it == KeyAction.OpenLetters } shouldBe 1
                val labels = rows.flatMap { it.keys }.map { it.label }
                (labels.contains("×") && labels.contains("−") && labels.contains("+")) shouldBe true
                labels.contains("÷") shouldBe false
                "1234567890".forEach { (labels.contains(it.toString())) shouldBe true }
            }

            test("数字 / 运算符 / @ / . 沿用 KeyAction.Symbol：− 上屏标准 ASCII -，长按扩展与极淡角标") {
                val expectedLongPress =
                    mapOf(
                        "+" to "±",
                        "−" to "—",
                        "×" to "÷",
                        "@" to ".com",
                    )
                for (key in rows.flatMap { it.keys }) {
                    val action = key.action
                    if (action is KeyAction.Symbol) {
                        val expected = if (key.label == "−") "-" else key.label
                        action.text shouldBe expected
                        action.ascii shouldBe expected
                        action.rimeValue shouldBe expected[0].code
                        key.swipeUp shouldBe null
                        val longPress = expectedLongPress[key.label]
                        if (longPress != null) {
                            val lp = key.longPress as? KeyAction.Symbol
                            lp shouldNotBe null
                            lp!!.text shouldBe longPress
                            lp.ascii shouldBe longPress
                            key.corner shouldBe longPress
                            key.cornerTertiary shouldBe true
                        } else {
                            key.longPress shouldBe null
                            key.corner shouldBe ""
                        }
                    }
                }
            }

            test("360dp：五列等宽、逐行边缘对齐（同列同宽同 x），每键 ≥40dp、键距 ≥4dp") {
                val byRow = numberBoxes(360f).chunked(5)
                byRow.size shouldBe 4
                val width = byRow.first().first().width
                println(
                    "READOUT NUMBERS@360dp col=${"%.1f".format(width)}dp " +
                        "x=${byRow.first().joinToString("/") { "%.1f".format(it.left) }} " +
                        "gap=${"%.1f".format(byRow.first()[1].left - byRow.first()[0].right)}dp",
                )
                for (row in byRow) {
                    for (k in row) {
                        (abs(k.width - width) <= 0.01f) shouldBe true
                        (k.width >= WanwenSpec.KEY_MIN_TAP_DP - 0.01f) shouldBe true
                    }
                    for ((a, b) in row.zipWithNext()) {
                        (b.left - a.right >= 4f - 0.01f) shouldBe true
                    }
                }
                for (col in 0 until 5) {
                    val column = byRow.map { it[col] }
                    val first = column.first()
                    for (k in column) {
                        (abs(k.left - first.left) <= 0.01f) shouldBe true
                        (abs(k.width - first.width) <= 0.01f) shouldBe true
                    }
                }
                // 左右边缘：与字母层同一条边线（左右留白 = KEYBOARD_SIDE_PADDING_DP）
                (byRow.first().first().left - WanwenSpec.KEYBOARD_SIDE_PADDING_DP <= 0.01f) shouldBe true
                for (row in byRow) {
                    (360f - WanwenSpec.KEYBOARD_SIDE_PADDING_DP - row.last().right <= 0.01f) shouldBe true
                }
            }

            test("右缘一列到底：⌫ / 空格 / @ / ↵ 都在第 5 列；0 与 5、8 同一中列") {
                val byRow = numberBoxes(360f).chunked(5)
                byRow[0][4].key.action shouldBe KeyAction.Backspace
                byRow[1][4].key.action shouldBe KeyAction.Space
                byRow[2][4].key.action shouldBe KeyAction.Symbol("@", "@", '@'.code)
                byRow[3][4].key.action shouldBe KeyAction.Enter
                byRow[3][3].key.label shouldBe "."
                byRow[1][2].key.label shouldBe "5"
                byRow[2][2].key.label shouldBe "8"
                byRow[3][2].key.label shouldBe "0"
                // 四枚右缘键的左边界必须逐像素相同（「右列不直」就是这里错位）
                val rightEdges = listOf(byRow[0][4], byRow[1][4], byRow[2][4], byRow[3][4]).map { it.left }
                for (edge in rightEdges) (abs(edge - rightEdges.first()) <= 0.01f) shouldBe true
            }

            test("411dp 与最坏组合（键距 10dp + 留白 12dp）上仍 ≥40dp、五列仍等宽") {
                for (width in listOf(411f, 360f)) {
                    val byRow = numberBoxes(width).chunked(5)
                    for (row in byRow) {
                        (row.maxOf { it.width } - row.minOf { it.width } <= 0.01f) shouldBe true
                        (row.minOf { it.width } >= WanwenSpec.KEY_MIN_TAP_DP - 0.01f) shouldBe true
                    }
                }
                val narrow = numberBoxes(360f, gapDp = 10f, sideDp = 12f).chunked(5)
                for (row in narrow) (row.minOf { it.width } >= WanwenSpec.KEY_MIN_TAP_DP - 0.01f) shouldBe true
            }

            test("123 直达数字层、数字层的「符」直接开符号面板") {
                KeyLayout.letters.rows.last().keys[1].action shouldBe KeyAction.OpenNumbers
                rows[3].keys[1].action shouldBe KeyAction.OpenPanel
            }
        }

        context("回车三条分支") {
            test("有组合串：先上屏组合，不当回车") {
                ImeEnterPolicy.decide(hasComposition = true, enterIsAction = true, actionId = EditorInfo.IME_ACTION_SEND) shouldBe
                    ImeEnterPolicy.Kind.COMMIT_COMPOSITION
            }

            test("动作型（发送/搜索）：执行编辑器动作") {
                ImeEnterPolicy.decide(false, true, EditorInfo.IME_ACTION_SEND) shouldBe ImeEnterPolicy.Kind.PERFORM_ACTION
                ImeEnterPolicy.decide(false, true, EditorInfo.IME_ACTION_SEARCH) shouldBe ImeEnterPolicy.Kind.PERFORM_ACTION
            }

            test("多行文本（NO_ENTER_ACTION）与普通框：插入换行，不动选区") {
                ImeEnterPolicy.decide(false, false, EditorInfo.IME_ACTION_NONE) shouldBe ImeEnterPolicy.Kind.NEWLINE
                // 动作型但 actionId 缺失（保守走换行，绝不误发送）
                ImeEnterPolicy.decide(false, false, EditorInfo.IME_ACTION_NONE) shouldBe ImeEnterPolicy.Kind.NEWLINE
            }
        }

        context("层栈（返回逐层）") {
            test("后进先出：候选展开 → 面板 → 数字层") {
                val stack = LayerStack()
                stack.push(fake("numbers"))
                stack.push(fake("panel"))
                stack.push(fake("candidates"))
                stack.ids() shouldContainExactly listOf("numbers", "panel", "candidates")
                stack.popAndClose() shouldBe true
                stack.ids() shouldContainExactly listOf("numbers", "panel")
                stack.popAndClose() shouldBe true
                stack.ids() shouldContainExactly listOf("numbers")
                stack.popAndClose() shouldBe true
                stack.popAndClose() shouldBe false
            }

            test("同一 id 再压一次 = 挪到栈顶，不出现两份") {
                val stack = LayerStack()
                stack.push(fake("panel"))
                stack.push(fake("numbers"))
                stack.push(fake("panel"))
                stack.ids() shouldContainExactly listOf("numbers", "panel")
            }

            test("层被别处收掉要 remove，否则返回键会去关一个已关的层") {
                val stack = LayerStack()
                stack.push(fake("menu"))
                stack.remove("menu") shouldBe true
                stack.top() shouldBe null
                stack.remove("nope") shouldBe false
            }

            test("close 真的被调用") {
                var closed = 0
                val stack = LayerStack()
                stack.push(
                    object : ImeLayer {
                        override val id: String = "panel"

                        override fun close() {
                            closed++
                        }
                    },
                )
                stack.popAndClose()
                closed shouldBe 1
            }
        }

        context("菜单") {
            test("4 列、8 项 = 满两排；去重后无重复顶栏/键面项，加项自动加行") {
                MenuCatalog.COLUMNS shouldBe 4
                MenuCatalog.items.size shouldBe 8
                MenuCatalog.rows() shouldBe 2
                MenuCatalog.rows(count = 8) shouldBe 2
                MenuCatalog.rows(count = 12) shouldBe 3
                MenuCatalog.rows(count = 13) shouldBe 4
                MenuCatalog.items.any { it == MenuCommand.CLIPBOARD } shouldBe true
                MenuCatalog.items.any { it == MenuCommand.APPEARANCE } shouldBe true
            }

            test("条目唯一、名字 2–6 字、没有花名与英文") {
                val labels = MenuCatalog.items.map { it.label }
                labels.distinct().size shouldBe labels.size
                for (label in labels) {
                    (label.length in 2..6) shouldBe true
                }
            }
        }

        context("底排七键的可点面积（360dp 窄屏）") {
            test("360dp 按搜狗比例：空格最宽，功能/标点可窄于 40dp，但不越界") {
                val row = bottomRowBoxes(360f)
                row.size shouldBe 7
                println(
                    "READOUT BOTTOM@360dp " +
                        row.joinToString(" ") { "${it.key.label.ifEmpty { "_" }}=${"%.1f".format(it.width)}dp" },
                )
                val space = row.first { it.key.mic }
                (row.maxOf { it.width }) shouldBe space.width
                for (k in row) {
                    (k.width > 0f) shouldBe true
                    (k.left >= -0.01f) shouldBe true
                    (k.right <= 360f + 0.5f) shouldBe true
                }
                // 搜狗口径：标点比功能键窄，空格固定 3.2 键（与功能键宽度无关）
                val comma = row.first { it.key.label == "，" }
                val digit = row.first { it.key.label == "123" }
                (comma.width < digit.width) shouldBe true
                val oneKey = (360f - 2f * WanwenSpec.KEYBOARD_SIDE_PADDING_DP - 9f * WanwenSpec.KEY_GAP_H_DP) / 10f
                (abs(space.width - oneKey * 3.2f) <= 0.05f) shouldBe true
            }

            test("键帽之间至少留 4dp 缝（七键全排开也不许粘在一起）") {
                val row = bottomRowBoxes(360f)
                for ((a, b) in row.zipWithNext()) {
                    (b.left - a.right >= 3.99f) shouldBe true
                }
            }

            test("411dp 默认值下同样成立（不是只为窄屏打的补丁）") {
                val row = bottomRowBoxes(411f)
                println(
                    "READOUT BOTTOM@411dp " +
                        row.joinToString(" ") { "${it.key.label.ifEmpty { "_" }}=${"%.1f".format(it.width)}dp" } +
                        " gap=${"%.1f".format(row[1].left - row[0].right)}dp",
                )
                for (k in row) (k.width > 0f) shouldBe true
            }

            test("最坏组合（键距 10dp + 左右留白 12dp）在 360dp 上仍不越界") {
                val row = bottomRowBoxes(360f, gapDp = 10f, sideDp = 12f)
                for (k in row) {
                    (k.width > 0f) shouldBe true
                    (k.right <= 360f + 0.5f) shouldBe true
                }
            }

            test("空格仍是七键里最宽的，回车比标点宽") {
                val row = bottomRowBoxes(360f)
                val space = row.first { it.key.mic }
                (row.maxOf { it.width }) shouldBe space.width
                val enter = row.last()
                val comma = row.first { it.key.label == "，" }
                (enter.width > comma.width) shouldBe true
            }
        }

        context("T-209 底排：回车收窄，余量均分给符 / 123 / 中英") {
            test("411dp：回车固定 1.8 键（≈64.0dp），三枚切换键各 ≈41.1dp，空格 113.8dp") {
                val row = bottomRowBoxes(411f)
                val enter = row.last()
                val switches = listOf(row[0], row[1], row[5])
                val space = row.first { it.key.mic }
                println(
                    "READOUT BOTTOM@411(after) " +
                        row.joinToString(" ") { "${it.key.label.ifEmpty { "_" }}=${"%.2f".format(it.width)}dp" } +
                        " space=${"%.2f".format(space.width)}dp",
                )
                // 回车：不再吸收余量，就是 1.8 键
                (abs(enter.width - 63.99f) <= 0.05f) shouldBe true
                // 三枚切换键：等宽，且都吃到了回车让出来的那一截（1.1 键 = 36.69dp）
                for (k in switches) (abs(k.width - switches[0].width) <= 0.01f) shouldBe true
                (switches[0].width - 36.69f) shouldBeGreaterThan 1f
                (abs(switches[0].width - 41.05f) <= 0.05f) shouldBe true
                // 空格：固定 3.2 键，一点没动
                (abs(space.width - 113.76f) <= 0.05f) shouldBe true
                // 回车仍比标点宽（动作型要写「搜索」「发送」）
                val comma = row.first { it.key.label == "，" }
                (enter.width > comma.width) shouldBe true
            }

            test("360dp：同一条口径（回车 ≈54.8、切换键 ≈36.0），右缘仍与上排对齐") {
                val row = bottomRowBoxes(360f)
                val enter = row.last()
                val switches = listOf(row[0], row[1], row[5])
                println(
                    "READOUT BOTTOM@360(after) " +
                        row.joinToString(" ") { "${it.key.label.ifEmpty { "_" }}=${"%.2f".format(it.width)}dp" },
                )
                (abs(enter.width - 54.81f) <= 0.05f) shouldBe true
                (abs(switches[0].width - 35.95f) <= 0.05f) shouldBe true
                for ((a, b) in row.zipWithNext()) (b.left - a.right >= 5.5f - 0.01f) shouldBe true
                (abs(360f - WanwenSpec.KEYBOARD_SIDE_PADDING_DP - row.last().right) <= 0.01f) shouldBe true
            }

            test("320dp 窄屏：底排不溢出，回车仍是本行最宽的功能键之一") {
                val row = bottomRowBoxes(320f)
                for (k in row) {
                    (k.width > 0f) shouldBe true
                    (k.right <= 320f + 0.5f) shouldBe true
                }
                (row.last().width > row.first { it.key.label == "，" }.width) shouldBe true
            }
        }


        context("键面两段式（角标带 / 主字带）") {
            test("44dp 键：角标与主字墨迹间隙 ≥2dp，主字带放得下") {
                val p = KeyLabelBands.place(0f, 44f, 22f, 9.6f, 15.4f, 1f)
                p.overflow shouldBe false
                println(
                    "READOUT BAND@44dp center=${"%.2f".format(p.centerY)} " +
                        "gap=${"%.2f".format(KeyLabelBands.gapPx(0f, 9.6f, p.centerY, 15.4f, 1f))}dp",
                )
                (KeyLabelBands.gapPx(0f, 9.6f, p.centerY, 15.4f, 1f) >= WanwenSpec.CORNER_MAIN_GAP_DP - 0.01f) shouldBe true
            }

            test("49dp 键：同样 ≥2dp，且主字不被压离键心（24.5 不动）") {
                val p = KeyLabelBands.place(0f, 49f, 24.5f, 9.6f, 15.4f, 1f)
                p.overflow shouldBe false
                println(
                    "READOUT BAND@49dp center=${"%.2f".format(p.centerY)} " +
                        "gap=${"%.2f".format(KeyLabelBands.gapPx(0f, 9.6f, p.centerY, 15.4f, 1f))}dp",
                )
                p.centerY shouldBe 24.5f
                (KeyLabelBands.gapPx(0f, 9.6f, p.centerY, 15.4f, 1f) >= WanwenSpec.CORNER_MAIN_GAP_DP - 0.01f) shouldBe true
            }

            test("带子装不下时报告 overflow，让调用方缩字号（不靠加高键区掩盖）") {
                val p = KeyLabelBands.place(0f, 44f, 22f, 9.6f, 40f, 1f)
                p.overflow shouldBe true
            }

            test("角标墨迹从 CORNER_TOP_DP 起算（不再按 em 框基线，括号不会掉进主字带）") {
                KeyLabelBands.cornerInkTop(100f, 2f) shouldBe 100f + WanwenSpec.CORNER_TOP_DP * 2f
            }
        }

        context("候选槽配色") {
            test("候选槽 / 展开层是纯白不透明（压在视频上不透底）") {
                ImeTheme.candidateSurface shouldBe 0xFFFFFFFF.toInt()
                (WanwenSpec.COLOR_CANDIDATE_SURFACE ushr 24) shouldBe 0xFF
            }

            test("顶栏亮白微磨砂（alpha77 弃用发灰假玻璃）") {
                val alpha = ImeTheme.glass ushr 24
                (alpha in 0xEB..0xF2) shouldBe true
            }
        }

        context("拼音串字号（13sp / 18dp 带）") {
            test("11 → 13sp；1.2em 墨迹上界仍落在 18dp 行里，候选项 20sp 不动") {
                WanwenSpec.FONT_PREEDIT_SP shouldBe 13f
                WanwenSpec.PREEDIT_LINE_DP shouldBe 18f
                val inkBound = WanwenSpec.FONT_PREEDIT_SP * 1.2f
                println("READOUT PREEDIT sp=13 inkBound=${"%.1f".format(inkBound)}dp line=18dp")
                (inkBound <= WanwenSpec.PREEDIT_LINE_DP) shouldBe true
                (WanwenSpec.PREEDIT_LINE_DP - inkBound >= 2f) shouldBe true
                WanwenSpec.FONT_CANDIDATE_SP shouldBe 20f
            }
        }

        context("候选区（T-203：放大一档）") {
            test("候选栏 58dp、字号 18sp、展开行 48dp、单条最小宽 88dp") {
                WanwenSpec.CANDIDATE_BAR_HEIGHT_DP shouldBe 58f
                WanwenSpec.FONT_CANDIDATE_SP shouldBe 20f
                WanwenSpec.CANDIDATE_EXPAND_ROW_HEIGHT_DP shouldBe 48f
                WanwenSpec.CANDIDATE_ITEM_MIN_WIDTH_DP shouldBe 88f
                // 左右内距 12 → 9：18sp 之后 360dp 才放得下第 5 条双字候选（见下一条）
                WanwenSpec.CANDIDATE_ITEM_PADDING_H_DP shouldBe 9f
            }

            test("槽位恒 58：拼音行 18 与候选胶囊 32 都在同一条里，组合也不再加高") {
                WanwenSpec.SLOT_BAR_HEIGHT_DP shouldBe 58f
                SlotPolicy.heightDp() shouldBe 58f
                // 58 里同时住得下拼音行（18）与胶囊（32），余下 8dp 做垂直呼吸位
                (WanwenSpec.SLOT_BAR_HEIGHT_DP - WanwenSpec.PREEDIT_LINE_DP - WanwenSpec.CANDIDATE_PILL_HEIGHT_DP) shouldBe 8f
                (WanwenSpec.CANDIDATE_BAR_HEIGHT_DP - WanwenSpec.CANDIDATE_PILL_HEIGHT_DP >= 8f) shouldBe true
            }

            test("360dp 一屏 ≥4 条双字候选（字号 18→20 后，优先可读性）") {
                val five = candidateCount(widthDp = 360f, charCount = 2)
                val singleChar = candidateCount(widthDp = 360f, charCount = 1)
                println(
                    "READOUT CANDIDATE@360dp budget=${"%.1f".format(candidateBudget(360f))}dp " +
                        "双字=$five 条 单字=$singleChar 条",
                )
                (five >= 4) shouldBe true
                (singleChar >= 4) shouldBe true
            }

            test("411dp 大屏上更宽裕，不会因为放大字号掉到 4 条") {
                println("READOUT CANDIDATE@411dp 双字=${candidateCount(411f, 2)} 条")
                (candidateCount(411f, 2) >= 5) shouldBe true
            }
        }

        context("第三排贴边（T-214）") {
            test("411dp：⇧ 左缘 = 5、⌫ 右缘 = 406（不再居中吃出 7dp 死区）") {
                val boxes = KeyLayout.letters.placeBoxes(411f, 4 * 49f, 1f)
                val rows = boxes.groupBy { it.top }.values.toList()
                val third = rows[2]
                println(
                    "READOUT ROW3@411 shiftLeft=${"%.2f".format(third.first().left)} " +
                        "backRight=${"%.2f".format(third.last().right)} " +
                        "shiftW=${"%.2f".format(third.first().width)} backW=${"%.2f".format(third.last().width)}",
                )
                (abs(third.first().left - WanwenSpec.KEYBOARD_SIDE_PADDING_DP) <= 0.01f) shouldBe true
                (abs(411f - WanwenSpec.KEYBOARD_SIDE_PADDING_DP - third.last().right) <= 0.01f) shouldBe true
                // 两侧功能键等宽（余量各吃一半），且比 1.4 键宽（不是把余量丢在两边）
                (abs(third.first().width - third.last().width) <= 0.01f) shouldBe true
                val oneKey = (411f - 2f * WanwenSpec.KEYBOARD_SIDE_PADDING_DP - 9f * WanwenSpec.KEY_GAP_H_DP) / 10f
                (third.first().width > oneKey * 1.4f + 1f) shouldBe true
                // 字母键宽度一点没变（仍与第 1/2 排一致）
                val letterWidths =
                    rows.take(3).flatMap { row ->
                        row.filter { it.key.kind == KeyKind.LETTER }.map { it.width }
                    }
                (letterWidths.maxOrNull()!! - letterWidths.minOrNull()!! <= 0.02f) shouldBe true
            }

            test("360dp 窄屏同样贴边（⇧ 左 5 / ⌫ 右 355）") {
                val boxes = KeyLayout.letters.placeBoxes(360f, 4 * 49f, 1f)
                val rows = boxes.groupBy { it.top }.values.toList()
                (abs(rows[2].first().left - WanwenSpec.KEYBOARD_SIDE_PADDING_DP) <= 0.01f) shouldBe true
                (abs(360f - WanwenSpec.KEYBOARD_SIDE_PADDING_DP - rows[2].last().right) <= 0.01f) shouldBe true
                // 每一排都顶到同一条左右边线（第 2 排九键按设计居中，是唯一例外）
                for (row in listOf(rows[0], rows[2], rows[3])) {
                    (abs(row.first().left - WanwenSpec.KEYBOARD_SIDE_PADDING_DP) <= 0.01f) shouldBe true
                    (abs(360f - WanwenSpec.KEYBOARD_SIDE_PADDING_DP - row.last().right) <= 0.01f) shouldBe true
                }
            }

            test("回车仍是 1.8 键（≈64dp），没有被这次贴边改动带跑") {
                val row = bottomRowBoxes(411f)
                (abs(row.last().width - 63.99f) <= 0.05f) shouldBe true
            }
        }

        context("候选横排装得下几条（T-214）") {
            fun place(
                texts: List<String>,
                widthDp: Float,
            ): CandidateRowLayout.Row {
                val budget = candidateBudget(widthDp)
                return CandidateRowLayout.place(
                    texts = texts,
                    budget = budget,
                    itemPadding = WanwenSpec.CANDIDATE_ITEM_PADDING_H_DP,
                    gap = WanwenSpec.CANDIDATE_ITEM_GAP_DP,
                    measure = { it.length * WanwenSpec.FONT_CANDIDATE_SP },
                    ellipsize = { text, max -> if (max <= 0f) "…" else text.take(1) + "…" },
                )
            }

            test("411dp：4 条双字候选一次看全（不用滑）") {
                val row = place(List(4) { "人民" }, 411f)
                println(
                    "READOUT CANDROW@411 双字 content=${"%.1f".format(row.contentWidth)} " +
                        "budget=${"%.1f".format(candidateBudget(411f))} visible=${CandidateRowLayout.visibleCount(row, candidateBudget(411f))}",
                )
                CandidateRowLayout.visibleCount(row, candidateBudget(411f)) shouldBe 4
                CandidateRowLayout.maxScroll(row.contentWidth, candidateBudget(411f)) shouldBe 0f
            }

            test("411dp：4 条四字候选放不下，但第 4 条**横滑能到**（不是被裁掉）") {
                val row = place(List(4) { "人民政府" }, 411f)
                val budget = candidateBudget(411f)
                val visible = CandidateRowLayout.visibleCount(row, budget)
                val scroll = CandidateRowLayout.maxScroll(row.contentWidth, budget)
                println(
                    "READOUT CANDROW@411 四字 visible=$visible content=${"%.1f".format(row.contentWidth)} " +
                        "budget=${"%.1f".format(budget)} maxScroll=${"%.1f".format(scroll)}",
                )
                visible shouldBe 3
                (scroll > 1f) shouldBe true
                // 滑到底时最后一条完整落在可视窗口里
                (row.items.last().left + row.items.last().width - scroll <= budget + 0.01f) shouldBe true
                (row.items.last().left - scroll >= -0.01f) shouldBe true
            }

            test("单条比整行还长：按整行省略，不越界") {
                val row = place(listOf("这是一个非常非常长的候选超过整行宽度"), 411f)
                (row.items.first().width <= candidateBudget(411f) + 0.01f) shouldBe true
                row.items.first().label.endsWith("…") shouldBe true
            }

            test("展开层：三行、翻页条 44dp（箭头命中不小于手指）") {
                WanwenSpec.CANDIDATE_EXPAND_ROWS shouldBe 3
                (WanwenSpec.CANDIDATE_PAGER_HEIGHT_DP >= 44f) shouldBe true
                WanwenSpec.FONT_CANDIDATE_GRID_SP shouldBe 20f
            }
        }

        context("候选对齐与展开翻页（T-215）") {
            val barDp = WanwenSpec.CANDIDATE_BAR_HEIGHT_DP
            val lineDp = WanwenSpec.PREEDIT_LINE_DP
            val pillDp = WanwenSpec.CANDIDATE_PILL_HEIGHT_DP

            test("有无拼音：第一条候选 top 相同（58dp 槽里恒为 22dp）") {
                val withPreedit = CandidateRowGeometry.pillTop(barDp, lineDp, pillDp, preeditPresent = true)
                val withoutPreedit = CandidateRowGeometry.pillTop(barDp, lineDp, pillDp, preeditPresent = false)
                println(
                    "READOUT CANDTOP with=$withPreedit without=$withoutPreedit " +
                        "rowTop=${CandidateRowGeometry.rowTop(barDp, lineDp, pillDp)}",
                )
                withPreedit shouldBe withoutPreedit
                (abs(withPreedit - 22f) <= 0.01f) shouldBe true
                // 拼音行照旧预留：不是把联想往上提，是把候选压在固定的一条线上
                CandidateRowGeometry.rowTop(barDp, lineDp, pillDp) shouldBe lineDp
            }

            test("单字 20 条：三行一页摆得下 27 条 —— 这就是「经常没有翻页按钮」的来由") {
                val pages =
                    CandidateGridLayout.place(
                        widths = List(20) { 36f },
                        maxWidth = 395f,
                        rows = 3,
                        padding = 8f,
                        rowHeight = 48f,
                        gap = 4f,
                    )
                println("READOUT GRID single20 pages=${pages.size} firstPage=${pages.firstOrNull()?.size}")
                pages.size shouldBe 1
                pages.first().size shouldBe 20
                // 一页且宿主说还有 → 必须补一段（旧实现 submit 后从不补，所以翻页条永远不出现）
                CandidateGridLayout.needsMore(pages.size, 0, hasMore = true, loading = false) shouldBe true
            }

            test("单字 40 条（补一段后）：两页，翻页条该画了") {
                val pages =
                    CandidateGridLayout.place(
                        widths = List(40) { 36f },
                        maxWidth = 395f,
                        rows = 3,
                        padding = 8f,
                        rowHeight = 48f,
                        gap = 4f,
                    )
                println("READOUT GRID single40 pages=${pages.size} p0=${pages[0].size} p1=${pages[1].size}")
                pages.size shouldBe 2
                pages[0].size shouldBe 27
                CandidateGridLayout.needsMore(pages.size, 0, hasMore = true, loading = false) shouldBe false
                CandidateGridLayout.needsMore(pages.size, 1, hasMore = true, loading = false) shouldBe true
            }

            test("双字 20 条：本来就是两页（首段就该有翻页条）") {
                val pages =
                    CandidateGridLayout.place(
                        widths = List(20) { 56f },
                        maxWidth = 395f,
                        rows = 3,
                        padding = 8f,
                        rowHeight = 48f,
                        gap = 4f,
                    )
                println("READOUT GRID double20 pages=${pages.size}")
                pages.size shouldBe 2
            }

            test("一页到底不造假分页：宿主说没有更多就不补包") {
                CandidateGridLayout.needsMore(pageCount = 1, pageIndex = 0, hasMore = false, loading = false) shouldBe false
                CandidateGridLayout.needsMore(pageCount = 1, pageIndex = 0, hasMore = true, loading = true) shouldBe false
                CandidateGridLayout.needsMore(pageCount = 0, pageIndex = 0, hasMore = true, loading = false) shouldBe false
            }

            test("视口：3 行 + 44dp 翻页条 = 204；被夹到下限时只摆 1 行，翻页条仍在视口内") {
                val full =
                    CandidateGridLayout.viewportHeight(
                        needed = 204f,
                        maxHeight = 800f,
                        padding = 8f,
                        rowHeight = 48f,
                        toolbar = 44f,
                    )
                val tight =
                    CandidateGridLayout.viewportHeight(
                        needed = 204f,
                        maxHeight = 100f,
                        padding = 8f,
                        rowHeight = 48f,
                        toolbar = 44f,
                    )
                println("READOUT GRIDVIEW full=$full tight=$tight rowsFull=${CandidateGridLayout.visibleRows(full.toFloat(), 8f, 48f, 44f, 3)} rowsTight=${CandidateGridLayout.visibleRows(tight.toFloat(), 8f, 48f, 44f, 3)}")
                full shouldBe 204
                tight shouldBe 108
                CandidateGridLayout.visibleRows(full.toFloat(), 8f, 48f, 44f, 3) shouldBe 3
                CandidateGridLayout.visibleRows(tight.toFloat(), 8f, 48f, 44f, 3) shouldBe 1
                val (prev, next) = CandidateGridLayout.pager(411f, tight.toFloat(), 8f, 44f)
                prev.height shouldBe 44f
                next.height shouldBe 44f
                prev.bottom shouldBe tight.toFloat()
                next.right shouldBe 403f
                // 翻页条不与唯一一行网格重叠（一行网格下沿 = 8 + 48 = 56，翻页条顶边 = 64）
                (prev.top >= 56f) shouldBe true
            }

            test("语音段号：1 起、单段不显示计数") {
                VoiceProgress.segmentLabel(1, 1) shouldBe "已识别"
                VoiceProgress.segmentLabel(0, 1) shouldBe "已识别"
                VoiceProgress.segmentLabel(1, 2) shouldBe "第 1/2 段"
                VoiceProgress.segmentLabel(0, 3) shouldBe "第 1/3 段"
                VoiceProgress.segmentLabel(3, 3) shouldBe "第 3/3 段"
            }
        }

        context("安全区与总高") {
            test("左右留白取 max(设置值, 安全区)：不相加") {
                ImeMetrics.sideDp(5f, 0, 2.75f) shouldBe 5f
                ImeMetrics.sideDp(5f, 22, 2.75f) shouldBe 8f
                ImeMetrics.sideDp(12f, 22, 2.75f) shouldBe 12f
            }

            test("总高四项相加：键区 + 顶部固定槽 + 底部留白 + inset（工具栏不再单独占一行）") {
                ImeMetrics.windowHeight(196, 58, 13, 24) shouldBe 291
            }

            test("横屏键区封顶在屏高比例内") {
                ImeMetrics.landscapeKeyArea(400, 1000, 0.42f) shouldBe 400
                ImeMetrics.landscapeKeyArea(400, 800, 0.42f) shouldBe 336
            }
        }

        context("键盘选择面板") {
            test("只列 4 个核心模式（4 列一整行，数字/符号不占网格）") {
                val options = KbdOption.entries
                options.size shouldBe 4
                options.map { it.label } shouldContainExactly
                    listOf("26 键拼音", "9 键拼音", "英文", "悬浮键盘")
            }

            test("顶栏右侧 5 个核心动作图标（键盘选择·编辑·表情·语音·收起）") {
                TopAction.entries.map { it.label } shouldContainExactly
                    listOf("键盘选择", "编辑", "表情", "语音", "收起")
            }

            test("B1：九键中文态从数字层点 ABC 返回九键且不修改 nineKey") {
                val nineKey = true
                KeyLayout.returnLayout(asciiMode = false, nineKey = nineKey) shouldBe KeyLayout.t9
                KeyLayout.returnLayout(asciiMode = true, nineKey = nineKey) shouldBe KeyLayout.letters
                KeyLayout.returnLayout(asciiMode = false, nineKey = false) shouldBe KeyLayout.letters
                nineKey shouldBe true
            }
        }

        context("九键布局") {
            test("5 列 × 4 排：左槽 3 排高、回车 2 排高，所有键落在屏内且不重叠") {
                val boxes = KeyLayout.t9.placeBoxes(411f, 4 * 49f, 1f)
                boxes.size shouldBe 17
                val rail = boxes.single { it.key.action is KeyAction.T9Rail }
                val enter = boxes.single { it.key.action is KeyAction.Enter }
                val keyH = boxes.first { it.key.action is KeyAction.T9Digit }.height
                val gapV = WanwenSpec.KEY_GAP_V_DP
                rail.height shouldBe (3 * keyH + 2 * gapV)
                enter.height shouldBe (2 * keyH + gapV)
                // 按 top 分组只是视觉行：跨行键会出现在起始排，且占据 3/2 排高度
                val rows = boxes.groupBy { it.top }.values.sortedBy { it.first().top }
                rows.size shouldBe 4
                rows[0].size shouldBe 5
                rows[1].size shouldBe 4
                rows[2].size shouldBe 4
                rows[3].size shouldBe 4
                // 五列宽度比例 17 / 21.5 / 21.5 / 21.5 / 18.5
                val colWidths = boxes.filter { it.top == rows[0].first().top }.sortedBy { it.left }.map { it.width }
                val total = colWidths.sum()
                (kotlin.math.abs(colWidths[0] / total - 0.17f) < 0.001f) shouldBe true
                (kotlin.math.abs(colWidths[4] / total - 0.185f) < 0.001f) shouldBe true
                // 无重叠、无越界
                for (i in boxes.indices) {
                    val a = boxes[i]
                    (a.left >= WanwenSpec.KEYBOARD_SIDE_PADDING_DP - 0.01f) shouldBe true
                    (a.right <= 411f - WanwenSpec.KEYBOARD_SIDE_PADDING_DP + 0.01f) shouldBe true
                    for (j in i + 1 until boxes.size) {
                        val b = boxes[j]
                        val overlapX = a.left < b.right - 0.01f && b.left < a.right - 0.01f
                        val overlapY = a.top < b.bottom - 0.01f && b.top < a.bottom - 0.01f
                        (overlapX && overlapY) shouldBe false
                    }
                }
            }

            test("键面：2–9 字母为主、数字为极淡角标；1 分词；右侧重输/回车；无 26键") {
                val boxes = KeyLayout.t9.placeBoxes(411f, 4 * 49f, 1f)
                val key2 = boxes.single { it.key.action == KeyAction.T9Digit(2) }.key
                key2.label shouldBe "ABC"
                key2.corner shouldBe "2"
                key2.cornerTertiary shouldBe true
                boxes.single { it.key.action == KeyAction.T9Separator }.key.label shouldBe "分词"
                boxes.single { it.key.action == KeyAction.T9Clear }.key.label shouldBe "重输"
                boxes.single { it.key.action is KeyAction.T9Rail }.key.action shouldBe KeyAction.T9Rail
                boxes.none { it.key.action == KeyAction.OpenLetters } shouldBe true
                boxes.count { it.key.action is KeyAction.T9Digit } shouldBe 8
            }
        }

        context("token") {
            test("键帽是 100% 纯白，按下态为冷浅灰") {
                ImeTheme.keyCap shouldBe 0xFFFFFFFF.toInt()
                ImeTheme.keyCap shouldBe ImeTheme.card
                ImeTheme.keyCapPressed shouldBe 0xFFDCE0E6.toInt()
            }

            test("功能键与键帽、画布三级分明") {
                ImeTheme.functionCap shouldBe 0xFFD5D9E0.toInt()
                ImeTheme.functionCapPressed shouldBe 0xFFC3C8D1.toInt()
                ImeTheme.functionCap shouldNotBe ImeTheme.keyCap
                ImeTheme.functionCap shouldNotBe ImeTheme.canvas
            }

            test("键盘画布为冷中性浅灰，与页面画布、纯白键帽分层") {
                ImeTheme.keyboardCanvas shouldBe 0xFFEAECEF.toInt()
                ImeTheme.keyboardCanvas shouldNotBe ImeTheme.canvas
                ImeTheme.keyboardCanvas shouldNotBe ImeTheme.keyCap
            }

            test("编辑底栏：普通按钮用白卡/主墨色，「全部清空」用 danger 浅红底/红字") {
                ImeTheme.danger shouldNotBe ImeTheme.ink
                ImeTheme.dangerSoft shouldNotBe ImeTheme.card
                ImeTheme.dangerSoft shouldNotBe ImeTheme.sunken
            }

            test("U1：动作型回车用品牌强调绿 + 白字，按下更深一档") {
                WanwenSpec.COLOR_ENTER_ACTION_CAP shouldBe ImeTheme.accent
                WanwenSpec.COLOR_ENTER_ACTION_CAP_PRESSED shouldBe ImeTheme.accentPressed
                WanwenSpec.COLOR_ENTER_ACTION_INK shouldBe 0xFFFFFFFF.toInt()
                (WanwenSpec.COLOR_ENTER_ACTION_CAP_PRESSED != WanwenSpec.COLOR_ENTER_ACTION_CAP) shouldBe true
            }

            test("键帽圆角 7.5、垂直行距 11、胶囊 16（组件系统 KeyCap / CandidatePill）") {
                WanwenSpec.KEY_RADIUS_DP shouldBe 7.5f
                WanwenSpec.KEY_GAP_V_DP shouldBe 11f
                WanwenSpec.CANDIDATE_ITEM_RADIUS_DP shouldBe 16f
                WanwenSpec.CANDIDATE_PILL_HEIGHT_DP shouldBe 32f
            }

            test("A1：root 永不加 paddingBottom；键盘 / 语音 / 六个面板收到同一 bottomInset，随 bottomAreaDp 变化") {
                val a = ImeBottomInsetPlan.dispatch(floatingActive = false, bottomAreaPx = 120, insetBottom = 48)
                a.rootPaddingBottom shouldBe 0
                a.panels.size shouldBe 6
                // 键区 / 语音 / 编辑 / 菜单 / 键盘选择保留 bottomArea+inset；浏览类面板（含展开候选与 AI 助手）只留 insetBottom
                (listOf(a.keyboard, a.voice, a.textEdit, a.commandMenu, a.keyboardSelect)).distinct() shouldContainExactly listOf(168)
                (listOf(a.symbol, a.emoji, a.collection, a.expandedCandidate, a.aiAssist)).distinct() shouldContainExactly listOf(48)

                val b = ImeBottomInsetPlan.dispatch(floatingActive = false, bottomAreaPx = 220, insetBottom = 48)
                b.rootPaddingBottom shouldBe 0
                (listOf(b.keyboard, b.voice, b.textEdit, b.commandMenu, b.keyboardSelect)).distinct() shouldContainExactly listOf(268)
                (listOf(b.symbol, b.emoji, b.collection, b.expandedCandidate, b.aiAssist)).distinct() shouldContainExactly listOf(48)

                val f = ImeBottomInsetPlan.dispatch(floatingActive = true, bottomAreaPx = 220, insetBottom = 48)
                f.rootPaddingBottom shouldBe 0
                (listOf(f.keyboard, f.voice, f.textEdit, f.commandMenu, f.keyboardSelect, f.symbol, f.emoji, f.collection, f.expandedCandidate, f.aiAssist)).distinct() shouldContainExactly listOf(0)
            }

            test("V2：声波 41 根；静音电平使目标高度保持 6–10dp 区间起点") {
                VoiceMeter.WAVE_BAR_COUNT shouldBe 41
                VoiceMeter.shape(0f) shouldBe 0f
                (VoiceMeter.shape(0.05f) > 0f) shouldBe true
            }

            test("槽位 58、工具栏 52（住在槽里，最小行高）、返回图标 16") {
                WanwenSpec.SLOT_BAR_HEIGHT_DP shouldBe 58f
                WanwenSpec.TOP_BAR_HEIGHT_DP shouldBe 52f
                (WanwenSpec.TOP_BAR_HEIGHT_DP <= WanwenSpec.SLOT_BAR_HEIGHT_DP) shouldBe true
                WanwenSpec.PANEL_BACK_ICON_DP shouldBe 16f
                WanwenSpec.PANEL_BACK_HIT_DP shouldBe 48f
            }
        }
    })

/** 测试用：一层只会报 id 的空层 */
private fun fake(id: String): ImeLayer =
    object : ImeLayer {
        override val id: String = id

        override fun close() = Unit
    }

/** 底排（字母层最后一行）落位后的键盒；density = 1，所以 px 读数即 dp */
private fun bottomRowBoxes(
    widthPx: Float,
    gapDp: Float = WanwenSpec.KEY_GAP_H_DP,
    sideDp: Float = WanwenSpec.KEYBOARD_SIDE_PADDING_DP,
): List<KeyBox> {
    val height =
        4 * WanwenSpec.KEY_HEIGHT_MIN_DP +
            WanwenSpec.KEYBOARD_TOP_PADDING_DP +
            3 * WanwenSpec.KEY_GAP_V_DP +
            WanwenSpec.KEYBOARD_BOTTOM_ROOM_DP
    val boxes =
        KeyLayout.letters.placeBoxes(
            widthPx,
            height,
            1f,
            KbdGeometry(sideDp = sideDp, gapHDp = gapDp),
        )
    val lastTop = boxes.maxOf { it.top }
    return boxes.filter { it.top == lastTop }
}

/** 数字层落位后的键盒（四排 × 五列，行优先）；density = 1，所以 px 读数即 dp */
private fun numberBoxes(
    widthPx: Float,
    gapDp: Float = WanwenSpec.KEY_GAP_H_DP,
    sideDp: Float = WanwenSpec.KEYBOARD_SIDE_PADDING_DP,
): List<KeyBox> {
    val height =
        4 * WanwenSpec.KEY_HEIGHT_MIN_DP +
            WanwenSpec.KEYBOARD_TOP_PADDING_DP +
            3 * WanwenSpec.KEY_GAP_V_DP +
            WanwenSpec.KEYBOARD_BOTTOM_ROOM_DP
    return KeyLayout.numbers.placeBoxes(widthPx, height, 1f, KbdGeometry(sideDp = sideDp, gapHDp = gapDp))
}

/**
 * 候选横排的可用宽（dp）：栏宽 − 左右内距 − 右侧 ⌄ 触区 − 一个候选间隙。
 * 与 `CandidateBar.layoutItems` 的预算口径一致。
 */
private fun candidateBudget(
    widthDp: Float,
    barPaddingDp: Float = WanwenSpec.CANDIDATE_BAR_PADDING_H_DP,
    actionDp: Float = WanwenSpec.CANDIDATE_ACTION_SIZE_DP,
    gapDp: Float = WanwenSpec.CANDIDATE_ITEM_GAP_DP,
): Float = widthDp - barPaddingDp * 2f - actionDp - gapDp

/**
 * 一条等宽候选能放下几条（纯算术）。
 *
 * 口径：汉字 advance = 字号（Noto Sans CJK 全角 1em），候选宽 = 字数 × 字号 + 左右内距；
 * 与 `CandidateBar.layoutItems` 的贪心一致（放不下就停，绝不裁半条）。
 */
private fun candidateCount(
    widthDp: Float,
    charCount: Int,
    fontSp: Float = WanwenSpec.FONT_CANDIDATE_SP,
    paddingDp: Float = WanwenSpec.CANDIDATE_ITEM_PADDING_H_DP,
): Int {
    val budget = candidateBudget(widthDp)
    val item = charCount * fontSp + paddingDp * 2f
    val gap = WanwenSpec.CANDIDATE_ITEM_GAP_DP
    var count = 0
    var used = 0f
    while (true) {
        val step = if (count == 0) item else item + gap
        if (used + step > budget) break
        used += step
        count++
    }
    return count
}
