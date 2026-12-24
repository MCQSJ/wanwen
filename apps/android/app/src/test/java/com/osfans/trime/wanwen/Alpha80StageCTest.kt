/*
 * SPDX-FileCopyrightText: 2026 Wanwen IME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.wanwen

import com.osfans.trime.wanwen.config.DictUpdateManager
import com.osfans.trime.wanwen.predict.BuiltinWordNextSource
import com.osfans.trime.wanwen.predict.EnglishSuggester
import com.osfans.trime.wanwen.predict.PredictionContext
import com.osfans.trime.wanwen.ui2.WanwenFormat
import com.osfans.trime.wanwen.ui2.model.DictListModel
import com.osfans.trime.wanwen.ui2.model.DictSortMode
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import java.io.BufferedReader
import java.io.StringReader

class Alpha80StageCTest : FunSpec({
    val baseUrl = "https" + "://dicts.local"

    afterTest {
        EnglishSuggester.resetForTest()
    }

    test("builtinWordNextSourceExactAndBackoff") {
        val tsv =
            """
            # comment line
            今天	天气 晚上 下午 今天
            天气	不错 真好 预报
            超长五字词	不应加载
            """.trimIndent()
        val source = BuiltinWordNextSource.load(BufferedReader(StringReader(tsv)))
        source.size shouldBe 2

        val direct = source.predict(PredictionContext("今天"), limit = 4)
        direct.map { it.text } shouldBe listOf("天气", "晚上", "下午")

        // 4 字词「今天天气」无精确命中时按末 2 字「天气」折价回退
        val backoff = source.predict(PredictionContext("今天天气"), limit = 4)
        backoff.map { it.text } shouldBe listOf("不错", "真好", "预报")
        (backoff.first().rawScore < direct.first().rawScore) shouldBe true
    }

    test("subscriptionUrlValidationRejectsDangerousFiles") {
        DictUpdateManager.validateSubscriptionUrl("$baseUrl/dicts/tech.dict.yaml").isSuccess shouldBe true
        DictUpdateManager.validateSubscriptionUrl("http" + "://127.0.0.1:8080/my_words.txt").isSuccess shouldBe true
        DictUpdateManager.validateSubscriptionUrl("ftp" + "://dicts.local/a.dict.yaml").isFailure shouldBe true
        DictUpdateManager.validateSubscriptionUrl("$baseUrl/evil.lua").isFailure shouldBe true
        DictUpdateManager.validateSubscriptionUrl("$baseUrl/rime_mint.schema.yaml").isFailure shouldBe true
        DictUpdateManager.validateSubscriptionUrl("$baseUrl/pkg.zip").isFailure shouldBe true
        DictUpdateManager.validateSubscriptionUrl("   ").isFailure shouldBe true
    }

    test("remoteDictContentRejectsLuaAndSchema") {
        val validDict =
            """
            ---
            name: custom_tech
            version: "1.0"
            ...
            万文输入法	wan wen shu ru fa	100
            """.trimIndent()
        DictUpdateManager.validateRemoteDictContent("custom_tech.dict.yaml", validDict).isSuccess shouldBe true

        val luaScript = "local function translator(input, seg)\n  return nil\nend"
        DictUpdateManager.validateRemoteDictContent("dict.txt", luaScript).isFailure shouldBe true

        val schemaYaml =
            """
            schema:
              schema_id: custom_schema
            engine:
              translators: []
            """.trimIndent()
        DictUpdateManager.validateRemoteDictContent("foo.yaml", schemaYaml).isFailure shouldBe true
    }

    test("manifestParsingEnforcesWhitelist") {
        val manifest =
            """
            {
              "version": "2026.12",
              "items": [
                {
                  "id": "word-next",
                  "category": "predict",
                  "title": "通用联想词库",
                  "target": "predict/word-next.tsv",
                  "url": "$baseUrl/word-next.tsv",
                  "sha256": "${"a".repeat(64)}",
                  "version": "1"
                },
                {
                  "id": "base-core",
                  "category": "base",
                  "title": "万象核心大词库",
                  "target": "rime/dicts/rime_mint.base.dict.yaml",
                  "url": "$baseUrl/base.dict.yaml",
                  "sha256": "${"b".repeat(64)}",
                  "version": "1"
                },
                {
                  "id": "evil-short-hash",
                  "category": "base",
                  "title": "短哈希",
                  "target": "rime/dicts/rime_mint.base.dict.yaml",
                  "url": "$baseUrl/base.dict.yaml",
                  "sha256": "abc123",
                  "version": "1"
                },
                {
                  "id": "evil-http",
                  "category": "base",
                  "title": "明文HTTP",
                  "target": "rime/dicts/rime_mint.base.dict.yaml",
                  "url": "${"http"}://example.com/base.dict.yaml",
                  "sha256": "${"c".repeat(64)}",
                  "version": "1"
                },
                {
                  "id": "evil-traversal",
                  "category": "base",
                  "title": "越权",
                  "target": "../userdb/rime_mint.userdb",
                  "url": "$baseUrl/evil.txt",
                  "sha256": ""
                },
                {
                  "id": "evil-personal",
                  "category": "base",
                  "title": "个人词库",
                  "target": "rime/dicts/custom_simple.dict.yaml",
                  "url": "$baseUrl/custom.dict.yaml",
                  "sha256": ""
                }
              ]
            }
            """.trimIndent()
        val parsed = DictUpdateManager.parseManifestJson(manifest)
        parsed.map { it.id } shouldBe listOf("word-next", "base-core")
    }

    test("sha256VerificationWorks") {
        val bytes = "wanwen".toByteArray(Charsets.UTF_8)
        val hex = DictUpdateManager.sha256Hex(bytes)
        hex.length shouldBe 64
        DictUpdateManager.isSha256Match(bytes, hex) shouldBe true
        DictUpdateManager.isSha256Match(bytes, "") shouldBe false
        DictUpdateManager.isSha256Match(bytes, "abc123") shouldBe false
        DictUpdateManager.isSha256Match(bytes, "0".repeat(64)) shouldBe false
    }

    test("englishNextWordPredictionMergesUserAndBuiltin") {
        val builtin = EnglishSuggester.predictNext("thank", limit = 4)
        builtin.first() shouldBe "you"

        EnglishSuggester.recordPair("thank", "everyone")
        EnglishSuggester.recordPair("thank", "everyone")
        val merged = EnglishSuggester.predictNext("Thank", limit = 4)
        merged.first() shouldBe "everyone"
        ("you" in merged) shouldBe true
    }

    test("parseUserDbTsvSupportsCodeSearch") {
        val tsv = "万文\twan wen\t12\n这个\tzhe ge\t5\n坏行\t无数字\n"
        val rows = DictListModel.parseUserDbTsv(tsv)
        rows.size shouldBe 2
        rows[0].code shouldBe "wan wen"

        val byPinyin = DictListModel.filterSort(rows, "zhe ge", DictSortMode.FREQUENCY)
        byPinyin.map { it.title } shouldBe listOf("这个")
    }

    test("relativeTimeFormatsCleanly") {
        val now = 1_700_000_000_000L
        WanwenFormat.relativeTime(0L, now) shouldBe "从未"
        WanwenFormat.relativeTime(now - 30_000L, now) shouldBe "刚刚"
        WanwenFormat.relativeTime(now - 15 * 60_000L, now) shouldBe "15 分钟前"
        WanwenFormat.relativeTime(now - 3 * 3_600_000L, now) shouldBe "3 小时前"
        WanwenFormat.relativeTime(now - 2 * 86_400_000L, now) shouldBe "2 天前"
    }
})
