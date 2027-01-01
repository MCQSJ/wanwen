/*
 * SPDX-FileCopyrightText: 2026 Wanwen IME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.wanwen.predict

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import java.io.BufferedReader
import java.io.File
import java.io.StringReader

/**
 * 单字补全的机械判据。
 *
 * 这条路错了**不会报错**：候选照出，只是出来的字不对，而且它紧挨着上屏位置，
 * 点错就是往正文里塞一个字。所以逐条钉死：
 * 只认单字（否则「中国 → 国家」会拼成「中国国家」）、最多四条、不重复、不回自己、
 * 表能容忍脏数据。
 */
class CharNextSourceTest :
    FunSpec({
        fun sourceOf(vararg lines: String): CharNextSource =
            CharNextSource.load(BufferedReader(StringReader(lines.joinToString("\n"))))

        val sample =
            sourceOf(
                "中\t国 的 间 心",
                "我\t们 的 就 是",
                "国\t家 内 际 外",
            )

        test("表命中：单字给出后继字") {
            sample.predict("中", 2) shouldContainExactly listOf("国", "的")
            sample.predict("我", 2) shouldContainExactly listOf("们", "的")
            sample.predict("国", 2) shouldContainExactly listOf("家", "内")
        }

        test("最多四条：候选栏 4 格，limit 再大也只给四条") {
            sample.predict("中", 1) shouldContainExactly listOf("国")
            sample.predict("中", 2) shouldContainExactly listOf("国", "的")
            sample.predict("中", 3) shouldContainExactly listOf("国", "的", "间")
            sample.predict("中", 99) shouldContainExactly listOf("国", "的", "间", "心")
            CharNextSource.MAX_CANDIDATES shouldBe 4
        }

        test("limit 非正 → 空") {
            sample.predict("中", 0).shouldBeEmpty()
            sample.predict("中", -1).shouldBeEmpty()
        }

        test("只认单字：多字 / 空 / 非汉字一律空（防「中国国家」）") {
            sample.predict("中国", 2).shouldBeEmpty()
            sample.predict("国中", 2).shouldBeEmpty()
            sample.predict("", 2).shouldBeEmpty()
            sample.predict("   ", 2).shouldBeEmpty()
            sample.predict("a", 2).shouldBeEmpty()
            sample.predict("，", 2).shouldBeEmpty()
            sample.predict("😀", 2).shouldBeEmpty()
            sample.predict("中 ", 2) shouldContainExactly listOf("国", "的")
        }

        test("表里没有的首字 → 空（不给默认）") {
            sample.predict("龙", 2).shouldBeEmpty()
        }

        test("空表 → 永远空，不崩") {
            val empty = CharNextSource.empty()
            empty.size shouldBe 0
            empty.predict("中", 2).shouldBeEmpty()
            empty.predict("", 2).shouldBeEmpty()
        }

        test("坏行：空行 / 注释 / 缺列 / 缺候选 / 首字多字 / 非汉字，全跳过") {
            val dirty =
                sourceOf(
                    "",
                    "# 这是注释",
                    "中",
                    "中\t",
                    "中国\t国 的",
                    "A\tB C",
                    "\t国 的",
                    "好\t好 的 吗",
                    "水\t 平 果 ",
                )
            dirty.size shouldBe 2
            dirty.predict("中", 2).shouldBeEmpty()
            dirty.predict("好", 2) shouldContainExactly listOf("的", "吗")
            dirty.predict("水", 2) shouldContainExactly listOf("平", "果")
        }

        test("候选 == 首字被过滤，剩下的顺位前移（不回自己）") {
            val same = sourceOf("人\t人 们 民")
            same.predict("人", 2) shouldContainExactly listOf("们", "民")
            same.predict("人", 1) shouldContainExactly listOf("们")
        }

        test("去重：同一行里重复的候选只留第一次，后续补位") {
            val dup = sourceOf("的\t人 人 民 众 心")
            dup.predict("的", 2) shouldContainExactly listOf("人", "民")
        }

        test("重复首字：合并、保序、去重、每行仍不超过 4 条") {
            val twice =
                sourceOf(
                    "中\t国 的",
                    "中\t的 间 心 里 面",
                )
            twice.size shouldBe 1
            twice.predict("中", 2) shouldContainExactly listOf("国", "的")
            // 表内顺序：先到先得，重复首字只追加新候选（「间 / 心 / 里」按出现顺序排在后面）
            twice.predict("中", 4) shouldContainExactly listOf("国", "的", "间", "心")
        }

        test("CRLF 行尾同样能读") {
            val crlf = CharNextSource.load(BufferedReader(StringReader("中\t国 的\r\n我\t们 的\r\n")))
            crlf.size shouldBe 2
            crlf.predict("我", 2) shouldContainExactly listOf("们", "的")
        }

        test("真实资产：6004 个首字，「中 / 我 / 国」三条与生成口径一致") {
            val asset = findAsset(CharNextSource.ASSET_PATH)
            if (asset == null) return@test // 打包缺失由 APK 内 unzip 检查兜；这里找不到就不断言，不制造假红
            println("char-next asset = ${asset.absolutePath}")
            val loaded = asset.bufferedReader(Charsets.UTF_8).use { CharNextSource.load(it) }
            loaded.size shouldBe 6004
            loaded.predict("中", 2) shouldContainExactly listOf("国", "的")
            loaded.predict("我", 2) shouldContainExactly listOf("们", "的")
            loaded.predict("国", 2) shouldContainExactly listOf("家", "内")
        }
    })

/** 从单元测试的工作目录往上找 `src/main/assets/<相对路径>`（Gradle 可能把工作目录设成 app 或仓库根） */
private fun findAsset(relative: String): File? {
    var dir: File? = File(System.getProperty("user.dir") ?: ".").absoluteFile
    repeat(4) {
        val current = dir ?: return null
        for (prefix in listOf("", "app/")) {
            val candidate = File(current, "${prefix}src/main/assets/$relative")
            if (candidate.isFile) return candidate
        }
        dir = current.parentFile
    }
    return null
}
