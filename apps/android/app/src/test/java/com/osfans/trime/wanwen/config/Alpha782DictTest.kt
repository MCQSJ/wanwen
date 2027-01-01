/*
 * SPDX-FileCopyrightText: 2026 Wanwen IME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.wanwen.config

import com.osfans.trime.wanwen.predict.LocalBigramStore
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain
import java.io.File
import java.nio.file.Files

class Alpha782DictTest :
    FunSpec({
        val baseDict =
            """
            ---
            name: rime_mint                  # 注意name和文件名一致
            version: "2025.07.06"
            sort: by_weight
            use_preset_vocabulary: false
            import_tables:
              - dicts/custom_simple          # 自定义
              - dicts/rime_mint.chars        # 单字
              - dicts/rime_mint.base         # 基础词
              - dicts/rime_mint.correlation
              - dicts/rime_mint.compatible
              - dicts/rime_mint.places
              - dicts/rime_mint.artists
              - dicts/rime_mint.famous
              - dicts/other_kaomoji
              - dicts/rime_ice.others
              # 注释
            ...
            """.trimIndent() + "\n"

        test("import_tables 顺序：核心 8 表置顶（现代新词在 base 前、生僻字在标准字后）→ 已开自带扩展 → 自定义扩展最底部") {
            val cfg = WanwenConfig()
            val tables = DictFileBuilder.importTables(cfg, listOf("moetype", "my_words"))
            tables.take(8) shouldContainExactly
                listOf(
                    "dicts/custom_simple",
                    "dicts/rime_mint.chars",
                    "dicts/rime_mint.rare_chars",
                    "dicts/wanwen_modern_zh",
                    "dicts/rime_mint.base",
                    "dicts/rime_mint.correlation",
                    "dicts/rime_mint.compatible",
                    "dicts/rime_ice.others",
                )
            tables.drop(8).take(5) shouldContainExactly
                listOf(
                    "dicts/rime_mint.places",
                    "dicts/wanwen_domain_tech",
                    "dicts/rime_mint.famous",
                    "dicts/rime_mint.artists",
                    "dicts/other_kaomoji",
                )
            tables.takeLast(2) shouldContainExactly listOf("dicts/moetype", "dicts/my_words")
            tables.size shouldBe 15
        }

        test("自带专题默认全开：即使旧配置写入 false 仍全部纳入 import_tables，自定义扩展仍在最底") {
            val cfg = WanwenConfig()
            cfg.putBuiltinDict("places", false)
            cfg.putBuiltinDict("kaomoji", false)
            val tables = DictFileBuilder.importTables(cfg, listOf("aa"))
            tables.contains("dicts/rime_mint.places") shouldBe true
            tables.contains("dicts/other_kaomoji") shouldBe true
            tables.contains("dicts/rime_mint.famous") shouldBe true
            tables.last() shouldBe "dicts/aa"
        }

        test("renderRimeMintDict 只替换 import_tables 块，保留表头与 ...") {
            val out = DictFileBuilder.renderRimeMintDict(baseDict, listOf("dicts/a", "dicts/b"))
            out shouldContain "name: rime_mint"
            out shouldContain "version: \"2025.07.06\""
            out shouldContain "import_tables:\n  - dicts/a\n  - dicts/b\n..."
            out shouldNotContain "dicts/custom_simple"
            out.lines().count { it.trim() == "import_tables:" } shouldBe 1
        }

        test("纯 txt 导入：自动补 Rime 头并剥离 ;辅助码") {
            val raw = "你好\tnihao;fufu\t100\n世界\tshijie;sj;sj2\t20\n"
            val prepared = DictFileBuilder.prepareImport("我的词库.txt", raw).getOrThrow()
            prepared.dictName shouldBe "我的词库"
            prepared.text shouldContain "---\nname: 我的词库\nversion: \"1\"\nsort: by_weight"
            prepared.text shouldContain "...\n你好\tnihao\t100"
            prepared.text shouldContain "世界\tshijie\t20"
            prepared.text shouldNotContain ";fufu"
            prepared.duplicateWarning shouldBe null
        }

        test("dict.yaml 导入：改写 name、剥离辅助码、保留表头") {
            val raw =
                """
                ---
                name: old_name
                sort: by_weight
                ...
                输入法 shurufa;sf 5
                词库 ciku;ck 10
                """.trimIndent() + "\n"
            val prepared = DictFileBuilder.prepareImport("moetype.dict.yaml", raw).getOrThrow()
            prepared.dictName shouldBe "moetype"
            prepared.text shouldContain "name: moetype"
            prepared.text shouldNotContain "name: old_name"
            prepared.text shouldContain "输入法 shurufa 5"
            prepared.text shouldNotContain ";sf"
        }

        test("命中内置核心表：弹窗提醒并自动重命名避免覆盖内置表") {
            DictFileBuilder.duplicateWarning("rime_mint.base.dict.yaml", null) shouldBe DictFileBuilder.DUPLICATE_WARNING
            DictFileBuilder.duplicateWarning("whatever.txt", "rime_ice.base") shouldBe DictFileBuilder.DUPLICATE_WARNING
            DictFileBuilder.duplicateWarning("8105.txt", null) shouldBe DictFileBuilder.DUPLICATE_WARNING
            DictFileBuilder.duplicateWarning("rime_ice.en.txt", null) shouldBe DictFileBuilder.DUPLICATE_WARNING
            DictFileBuilder.duplicateWarning("moetype.txt", null) shouldBe null

            val raw = "---\nname: rime_ice.base\nsort: by_weight\n...\n你好 nihao\n"
            val prepared = DictFileBuilder.prepareImport("rime_ice.base.dict.yaml", raw).getOrThrow()
            prepared.dictName shouldBe "rime_ice.base_custom"
            prepared.duplicateWarning shouldNotBe null
            prepared.text shouldContain "name: rime_ice.base_custom"
        }

        test("自定义词库重名时追加序号；非法格式返回失败") {
            val pre = DictFileBuilder.prepareImport("demo.txt", "词 ci\n", setOf("demo")).getOrThrow()
            pre.dictName shouldBe "demo_2"
            val second = DictFileBuilder.prepareImport("demo_custom.txt", "词 ci\n", setOf("demo", "demo_custom")).getOrThrow()
            second.dictName shouldBe "demo_custom_2"
            DictFileBuilder.prepareImport("bad.pdf", "x").isFailure shouldBe true
            DictFileBuilder.prepareImport("empty.txt", "  \n").isFailure shouldBe true
            DictFileBuilder.prepareImport("no-header.dict.yaml", "你好 nihao\n").isFailure shouldBe true
        }

        test("ConfigStore：自带专题恒开启，自定义扩展关闭状态落盘并读回") {
            val cfg = WanwenConfig()
            cfg.isBuiltinDictOn("places") shouldBe true
            cfg.putBuiltinDict("places", false)
            cfg.putCustomDict("moetype", false)
            val back = WanwenConfig.fromJson(cfg.toJson())
            back.isBuiltinDictOn("places") shouldBe true
            back.isBuiltinDictOn("famous") shouldBe true
            back.isCustomDictOn("moetype") shouldBe false
            back.isCustomDictOn("other") shouldBe true
            cfg.putBuiltinDict("places", true)
            cfg.dictBuiltin.isEmpty() shouldBe true
        }

        test("LocalBigramStore.allPairs：按频次降序枚举，删除与清空生效") {
            val dir = Files.createTempDirectory("wanwen-bigram-alpha782").toFile()
            try {
                val file = File(dir, LocalBigramStore.FILE_NAME)
                val store = LocalBigramStore(file, flushDelayMs = 60_000L)
                repeat(5) { store.record("中国", "人民") }
                repeat(2) { store.record("中国", "政府") }
                store.record("今天", "天气")
                val all = store.allPairs()
                all.map { it.prev to it.next } shouldContainExactly
                    listOf(
                        "中国" to "人民",
                        "中国" to "政府",
                        "今天" to "天气",
                    )
                all.map { it.count } shouldContainExactly listOf(5, 2, 1)
                store.allPairs(limit = 1).size shouldBe 1

                store.remove("中国", "人民") shouldBe true
                store.allPairs().map { it.next }.contains("人民") shouldBe false
                store.pairCount shouldBe 2

                store.clear()
                store.pairCount shouldBe 0
                store.allPairs().shouldBeEmpty()
            } finally {
                dir.deleteRecursively()
            }
        }
    })
