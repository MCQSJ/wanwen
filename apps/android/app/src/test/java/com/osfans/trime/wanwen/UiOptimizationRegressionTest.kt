/*
 * SPDX-FileCopyrightText: 2026 Wanwen IME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.wanwen

import com.osfans.trime.wanwen.touch.Bounds
import com.osfans.trime.wanwen.touch.Cancelable
import com.osfans.trime.wanwen.touch.GestureEvent
import com.osfans.trime.wanwen.touch.GestureScheduler
import com.osfans.trime.wanwen.touch.KeyboardGeometry
import com.osfans.trime.wanwen.touch.PointerTracker
import com.osfans.trime.wanwen.touch.TouchKey
import com.osfans.trime.wanwen.touch.TouchTuning
import com.osfans.trime.wanwen.ui2.model.SettingsCatalog
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldContain
import io.kotest.matchers.floats.shouldBeGreaterThanOrEqual
import io.kotest.matchers.ints.shouldBeGreaterThan
import io.kotest.matchers.longs.shouldBeLessThan
import io.kotest.matchers.shouldBe
import java.io.File

private class ManualScheduler : GestureScheduler {
    data class Task(val delayMs: Long, val action: () -> Unit, var cancelled: Boolean = false)

    val pending = mutableListOf<Task>()

    override fun postDelayed(
        delayMs: Long,
        action: () -> Unit,
    ): Cancelable {
        val task = Task(delayMs, action)
        pending += task
        return Cancelable { task.cancelled = true }
    }

    fun runNext(): Long? {
        val idx = pending.indexOfFirst { !it.cancelled }
        if (idx < 0) return null
        val task = pending.removeAt(idx)
        task.action()
        return task.delayMs
    }
}

/**
 * UI 与交互全面优化的回归守护测试：
 * 1. 空格横滑移动光标（按步进发 SlideStep，松手不误上空格）
 * 2. 退格长按连发 8 次后自动加速（80ms → 45ms）
 * 3. 数字层减号视觉用 `−`、输出为 ASCII `-`；字母键上滑区分中全角与英半角
 * 4. 悬浮键盘顶栏满足 ≥44dp 触控高度
 * 5. 文本编辑面板 16 项动作与 4 个方向键连发策略
 * 6. 新增设置项可被搜索直达（横屏自动悬浮 / 恢复参数默认）
 * 7. ui2 源码禁止 `fullWidth(WanwenTheme.S...)` 把 dp 令牌错当 px 传入
 */
class UiOptimizationRegressionTest :
    FunSpec({
        test("空格横滑触发 SlideStep 且松手不误触空格点击") {
            val events = mutableListOf<GestureEvent>()
            val scheduler = ManualScheduler()
            val tracker = PointerTracker(TouchTuning.of(1f), scheduler) { events += it }
            val spaceKey =
                TouchKey(
                    id = 0,
                    rect = Bounds(100f, 300f, 500f, 360f),
                    longPress = true,
                    horizontalSlide = true,
                )
            tracker.setGeometry(
                object : KeyboardGeometry {
                    override val viewport = Bounds(0f, 0f, 600f, 400f)
                    override val gapX = 4f
                    override val gapY = 4f
                    override val keys = listOf(spaceKey)
                },
            )

            tracker.down(1, 300f, 330f, 0L)
            tracker.move(1, 340f, 330f, 30L)
            tracker.move(1, 370f, 330f, 60L)
            tracker.move(1, 340f, 330f, 90L)
            tracker.up(1, 340f, 330f, 120L)

            val slides = events.filterIsInstance<GestureEvent.SlideStep>()
            slides.any { it.delta == 1 } shouldBe true
            slides.any { it.delta == -1 } shouldBe true
            events.filterIsInstance<GestureEvent.Tap>() shouldBe emptyList()
            events.filterIsInstance<GestureEvent.LongPressFired>() shouldBe emptyList()
        }

        test("退格长按连发 8 次后自动提速（80ms → 45ms）") {
            val events = mutableListOf<GestureEvent>()
            val scheduler = ManualScheduler()
            val tracker = PointerTracker(TouchTuning.of(1f), scheduler) { events += it }
            val bsKey = TouchKey(id = 7, rect = Bounds(400f, 200f, 500f, 260f), repeatOnDown = true)
            tracker.setGeometry(
                object : KeyboardGeometry {
                    override val viewport = Bounds(0f, 0f, 600f, 400f)
                    override val gapX = 4f
                    override val gapY = 4f
                    override val keys = listOf(bsKey)
                },
            )

            tracker.down(1, 450f, 230f, 0L)
            val delays = mutableListOf<Long>()
            repeat(10) {
                scheduler.runNext()?.let { delays += it }
            }
            // 第 1 次是 400ms 长按延迟，第 2~8 次为 80ms，第 9~10 次提速为 45ms
            delays[1] shouldBe 80L
            delays.last() shouldBeLessThan delays[1]
            delays.last() shouldBe 45L
            tracker.up(1, 450f, 230f, 1200L)
        }

        test("数字层减号输出标准 ASCII '-'，字母上滑区分中全角与英半角") {
            val numbers = KeyLayout.numbers.rows.flatMap { it.keys }
            val minus = numbers.first { it.label == "−" }
            val sym = minus.action as KeyAction.Symbol
            sym.text shouldBe "-"
            sym.ascii shouldBe "-"

            val letters = KeyLayout.letters.rows.flatMap { it.keys }
            val dKey = letters.first { it.label == "d" }
            val gKey = letters.first { it.label == "g" }
            dKey.corner shouldBe "："
            dKey.cornerAscii shouldBe ":"
            gKey.corner shouldBe "（"
            gKey.cornerAscii shouldBe "("
        }

        test("悬浮键盘顶栏满足 44dp 最小触控高度") {
            FloatingKeyboardSpec.HEADER_HEIGHT_DP shouldBeGreaterThanOrEqual 44f
        }

        test("文本编辑面板补齐行首/行尾/撤销/重做共 16 项，仅方向键连发") {
            EditAction.entries.size shouldBe 16
            EditAction.entries.filter { HoldRepeat.repeats(it) }.size shouldBe 4
            HoldRepeat.repeats(EditAction.LINE_START) shouldBe false
            HoldRepeat.repeats(EditAction.LINE_END) shouldBe false
            HoldRepeat.repeats(EditAction.UNDO) shouldBe false
            HoldRepeat.repeats(EditAction.REDO) shouldBe false
        }

        test("新增设置项可被搜索命中") {
            SettingsCatalog.search("横屏").map { it.first.route } shouldContain "keyboard/floating"
            SettingsCatalog.search("恢复参数默认").map { it.first.route } shouldContain "keyboard/smart"
        }

        test("ui2 源码不再出现 fullWidth(WanwenTheme.S...) 错把 dp 令牌当 px") {
            var dir: File? = File(System.getProperty("user.dir") ?: ".").absoluteFile
            var ui2Dir: File? = null
            while (dir != null) {
                val cand1 = File(dir, "app/src/main/java/com/osfans/trime/wanwen/ui2")
                val cand2 = File(dir, "src/main/java/com/osfans/trime/wanwen/ui2")
                if (cand1.isDirectory) {
                    ui2Dir = cand1
                    break
                }
                if (cand2.isDirectory) {
                    ui2Dir = cand2
                    break
                }
                dir = dir.parentFile
            }
            val root = ui2Dir ?: error("找不到 ui2 源码目录")
            val ktFiles = root.walkTopDown().filter { it.isFile && it.name.endsWith(".kt") }.toList()
            ktFiles.size shouldBeGreaterThan 10

            val pattern = Regex("""fullWidth\(\s*WanwenTheme\.(S\d+|GAP_|PAD_)""")
            val offenders = mutableListOf<String>()
            ktFiles.forEach { file ->
                file.readLines().forEachIndexed { idx, line ->
                    if (pattern.containsMatchIn(line)) {
                        offenders += "${file.name}:${idx + 1}: ${line.trim()}"
                    }
                }
            }
            offenders shouldBe emptyList()
        }
    })
