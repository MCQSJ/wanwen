/*
 * SPDX-FileCopyrightText: 2026 Wanwen IME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.wanwen.ui2

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import java.io.File

/**
 * 页面顶层的卡片间距：只许用语义 token。
 *
 * 这条是从成品缺陷反推的：页面把 `S2` / `S3`（8 / 12dp）当卡间距用，一屏卡片就全挤在一起，
 * 而编译器一句话都不会说。所以直接扫源码——页面里每个 `column.addView(…)` 的边距
 * 只能是 `0` 或 `GAP_CARD` / `GAP_GROUP` / `GAP_TITLE`：
 * 卡与卡 20、卡与分组标题 24、标题与它的卡 8。卡内元素（label → 控件）不受此限，仍用 `S1`–`S4`。
 */
class PagesSpacingTest :
    FunSpec({
        // `fullWidth(topMargin)` 吃的是 **px**（UiKit.kt:46 —— `topMargin = topMargin`），
        // 所以页面必须自己 `ctx.dp(...)` 换一次；直接塞 token 会得到 20px = 7.6dp 的假 20dp。
        val allowed =
            listOf(
                "0",
                "ctx.dp(WanwenTheme.GAP_CARD)",
                "ctx.dp(WanwenTheme.GAP_GROUP)",
                "ctx.dp(WanwenTheme.GAP_TITLE)",
            )

        /** 从测试工作目录向上找页面源码目录（找不到就报错，不许静默跳过） */
        fun pagesDir(): File {
            val candidates = mutableListOf<File>()
            var dir: File? = File(System.getProperty("user.dir") ?: ".").absoluteFile
            while (dir != null) {
                candidates += File(dir, "app/src/main/java/com/osfans/trime/wanwen/ui2/pages")
                candidates += File(dir, "src/main/java/com/osfans/trime/wanwen/ui2/pages")
                dir = dir.parentFile
            }
            return candidates.firstOrNull { it.isDirectory }
                ?: error("找不到 ui2/pages 源码目录，from=${System.getProperty("user.dir")}")
        }

        /** 取出每个 `column.addView(` 的实参文本（按括号配对，跨行也算一次） */
        fun addViewCalls(source: String): List<String> {
            val calls = mutableListOf<String>()
            var index = source.indexOf("column.addView(")
            while (index >= 0) {
                val open = index + "column.addView".length
                var depth = 0
                var cursor = open
                while (cursor < source.length) {
                    when (source[cursor]) {
                        '(' -> depth++
                        ')' -> {
                            depth--
                            if (depth == 0) break
                        }
                    }
                    cursor++
                }
                calls += source.substring(open + 1, cursor)
                index = source.indexOf("column.addView(", cursor)
            }
            return calls
        }

        /** 顶层（括号深度 0）那个 `fullWidth(…)` 的边距表达式；没有就返回 null（单参数 addView） */
        fun topMargin(call: String): String? {
            var depth = 0
            var cursor = 0
            while (cursor < call.length) {
                when {
                    call[cursor] == '(' -> depth++
                    call[cursor] == ')' -> depth--
                    depth == 0 && call.startsWith("fullWidth(", cursor) -> {
                        val start = cursor + "fullWidth(".length
                        var inner = 1
                        var end = start
                        while (end < call.length && inner > 0) {
                            if (call[end] == '(') inner++
                            if (call[end] == ')') inner--
                            end++
                        }
                        return call.substring(start, end - 1).replace(Regex("\\s+"), "").ifEmpty { "0" }
                    }
                }
                cursor++
            }
            return null
        }

        test("页面顶层卡片间距只用 0 / GAP_CARD / GAP_GROUP / GAP_TITLE") {
            val pages = pagesDir().listFiles { file -> file.isFile && file.name.endsWith(".kt") }.orEmpty()
            (pages.size >= 8) shouldBe true
            val offenders = mutableListOf<String>()
            var seen = 0
            pages.sortedBy { it.name }.forEach { file ->
                val source = file.readText()
                addViewCalls(source).forEach { call ->
                    val margin = topMargin(call) ?: return@forEach
                    seen++
                    // alpha79.4：输入页实时预览的「标题行 + 单层预览卡」是一组卡外元素，允许 4dp / 8dp 紧邻间距
                    val previewHeaderGap =
                        file.name == "InputScreen.kt" && margin in listOf("ctx.dp(4)", "ctx.dp(8)")
                    if (margin !in allowed && !previewHeaderGap) {
                        val what = call.take(60).replace(Regex("\\s+"), " ")
                        offenders += "${file.name}: margin=$margin ← $what"
                    }
                }
            }
            // 扫到的数量兜底：解析一旦失效（比如写成别的容器名），这条测试要跟着红
            (seen >= 30) shouldBe true
            offenders shouldBe emptyList()
        }

        test("间距 token 必须过 dp：不许把 GAP_CARD 直接塞进 fullWidth（那是 px）") {
            val pages = pagesDir().listFiles { file -> file.isFile && file.name.endsWith(".kt") }.orEmpty()
            val offenders = mutableListOf<String>()
            pages.forEach { file ->
                file.readLines().forEachIndexed { index, line ->
                    if (Regex("fullWidth\\(WanwenTheme\\.GAP_").containsMatchIn(line)) {
                        offenders += "${'$'}{file.name}:${'$'}{index + 1}: ${'$'}{line.trim()}"
                    }
                }
            }
            offenders shouldBe emptyList()
        }

        test("页面的 S1–S4 只用于卡内元素，不作为卡间距") {
            val pages = pagesDir().listFiles { file -> file.isFile && file.name.endsWith(".kt") }.orEmpty()
            val offenders = mutableListOf<String>()
            pages.forEach { file ->
                file.readLines().forEachIndexed { index, line ->
                    val isTopLevelCard = line.contains("column.addView(") && line.contains("fullWidth(WanwenTheme.S")
                    if (isTopLevelCard) offenders += "${file.name}:${index + 1}: ${line.trim()}"
                }
            }
            offenders shouldBe emptyList()
        }
    })
