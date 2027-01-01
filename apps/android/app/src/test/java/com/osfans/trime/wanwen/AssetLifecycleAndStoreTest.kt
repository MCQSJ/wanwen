/*
 * SPDX-FileCopyrightText: 2026 Wanwen IME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.wanwen

import com.osfans.trime.wanwen.config.AssetVersionLogic
import com.osfans.trime.wanwen.config.DictStoreItem
import com.osfans.trime.wanwen.config.DictStoreLogic
import com.osfans.trime.wanwen.config.DictStoreRecord
import com.osfans.trime.wanwen.config.ModelUpdateItem
import com.osfans.trime.wanwen.config.ModelUpdateLogic
import com.osfans.trime.wanwen.plugins.GrammarPluginManager
import com.osfans.trime.wanwen.ui2.model.SettingsCatalog
import kotlin.math.abs
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe

class AssetLifecycleAndStoreTest :
    FunSpec({
        val validShaA = "a".repeat(64)
        val validShaB = "b".repeat(64)

        test("版本比较支持日期型与语义化多段数值比较") {
            (AssetVersionLogic.compareVersions("2026.12.27", "2026.12.26") > 0) shouldBe true
            (AssetVersionLogic.compareVersions("2026.12.27.1", "2026.12.27") > 0) shouldBe true
            AssetVersionLogic.compareVersions("v2026.12.27", "2026.12.27") shouldBe 0
            (AssetVersionLogic.compareVersions("2026.12.2", "2026.12.10") < 0) shouldBe true
            (AssetVersionLogic.compareVersions("", "2026.12.27") < 0) shouldBe true
        }

        test("随包版本高于或等于云端 OTA（或旧 OTA 无版本）时清除过期覆写") {
            AssetVersionLogic.shouldClearOtaOverride("2026.12.27", "2026.12.25") shouldBe true
            AssetVersionLogic.shouldClearOtaOverride("2026.12.27", "2026.12.27") shouldBe true
            AssetVersionLogic.shouldClearOtaOverride("2026.12.27", "") shouldBe true
            AssetVersionLogic.shouldClearOtaOverride("2026.12.27", null) shouldBe true
            AssetVersionLogic.shouldClearOtaOverride("2026.12.27", "2026.12.28") shouldBe false
            AssetVersionLogic.shouldClearOtaOverride("", "2026.12.25") shouldBe false
        }

        test("在线更新防云端旧版倒退覆盖随包新版") {
            AssetVersionLogic.isRemoteNewer("2026.12.25", "2026.12.27", validShaB, validShaA) shouldBe false
            AssetVersionLogic.isRemoteNewer("2026.12.27", "2026.12.27", validShaB, validShaA) shouldBe false
            AssetVersionLogic.isRemoteNewer("2026.12.28", "2026.12.27", validShaA, validShaA) shouldBe false
            AssetVersionLogic.isRemoteNewer("2026.12.28", "2026.12.27", validShaB, validShaA) shouldBe true
            AssetVersionLogic.isRemoteNewer("", "", validShaB, validShaA) shouldBe true
            AssetVersionLogic.isRemoteNewer("2026.12.28", "2026.12.27", "", validShaA) shouldBe false
        }

        test("bundled-versions.json 解析与回退规则") {
            val json =
                """
                {
                  "version": "2026.12.27",
                  "dicts_version": "2026.12.27",
                  "predict_version": "2026.12.28",
                  "model_version": "2026.12.29",
                  "model_file": "wanwen-distill-v3-strict-zh-hans.gram",
                  "files": {
                    "rime/dicts/rime_mint.places.dict.yaml": "2026.12.30"
                  }
                }
                """.trimIndent()
            val parsed = AssetVersionLogic.parseBundledVersions(json)
            parsed.version shouldBe "2026.12.27"
            parsed.versionForTarget("rime/dicts/rime_mint.places.dict.yaml") shouldBe "2026.12.30"
            parsed.versionForTarget("rime/dicts/rime_mint.base.dict.yaml") shouldBe "2026.12.27"
            parsed.versionForTarget("predict/word-next.tsv") shouldBe "2026.12.28"
            parsed.versionForTarget("predict/word-pair-next.tsv") shouldBe "2026.12.28"
            parsed.versionForTarget("predict/punct-probs.tsv") shouldBe "2026.12.28"
            parsed.modelVersion shouldBe "2026.12.29"
            AssetVersionLogic.formatVersionTag("2026.12.27", isOta = false) shouldBe "2026.12.27 · 内置"
            AssetVersionLogic.formatVersionTag("2026.12.28", isOta = true) shouldBe "2026.12.28 · 已更新"
            AssetVersionLogic.formatVersionWithHash("2026.12.29.2", validShaA) shouldBe "2026.12.29.2 · aaaa"
            AssetVersionLogic.formatVersionTag("2026.12.29.2", isOta = false, sha256 = "CED9E63D") shouldBe "2026.12.29.2 · ced9 · 内置"
            AssetVersionLogic.formatVersionTag("2026.12.29.2", isOta = true, sha256 = "bad!") shouldBe "2026.12.29.2 · 已更新"
        }

        test("版本排序保持纯数值，短指纹独立且对任意子文件变化敏感") {
            (AssetVersionLogic.compareVersions("2026.12.29.2", "2026.12.29.10") < 0) shouldBe true
            AssetVersionLogic.shortHash("CED9E63DD6F0", 4) shouldBe "ced9"
            AssetVersionLogic.shortHash("zzz", 4) shouldBe ""
            AssetVersionLogic.shortHash(null, 4) shouldBe ""
            val h1 = AssetVersionLogic.combinedShortHash(listOf(validShaA, validShaB))
            val h2 = AssetVersionLogic.combinedShortHash(listOf(validShaB, validShaA))
            val h3 = AssetVersionLogic.combinedShortHash(listOf(validShaA, "c".repeat(64)))
            h1.length shouldBe 4
            h1 shouldBe h2
            (h1 != h3) shouldBe true
            AssetVersionLogic.combinedShortHash(emptyList()) shouldBe ""
        }

        test("DictStoreLogic 解析合法条目并拦截 HTTP / 非法哈希 / 内置保留名") {
            val json =
                """
                {
                  "items": [
                    {
                      "id": "medical",
                      "name": "医学词库",
                      "dict_name": "store_medical",
                      "category": "专业领域",
                      "description": "临床与常见医药术语",
                      "version": "2026.12.27",
                      "url": "https://github.com/MCQSJ/wanwen-dicts/releases/latest/download/store_medical.dict.yaml",
                      "sha256": "$validShaA",
                      "size_bytes": 123456,
                      "entry_count": 5000
                    },
                    {
                      "id": "bad_http",
                      "name": "明文HTTP",
                      "dict_name": "store_http",
                      "url": "http://example.com/a.dict.yaml",
                      "sha256": "$validShaA"
                    },
                    {
                      "id": "bad_sha",
                      "name": "坏哈希",
                      "dict_name": "store_badsha",
                      "url": "https://github.com/MCQSJ/wanwen-dicts/a.dict.yaml",
                      "sha256": "1234"
                    },
                    {
                      "id": "reserved_name",
                      "name": "冲突内置名",
                      "dict_name": "rime_mint.base",
                      "url": "https://github.com/MCQSJ/wanwen-dicts/base.dict.yaml",
                      "sha256": "$validShaA"
                    },
                    {
                      "id": "bad_path",
                      "name": "路径穿越",
                      "dict_name": "../evil",
                      "url": "https://github.com/MCQSJ/wanwen-dicts/evil.dict.yaml",
                      "sha256": "$validShaA"
                    }
                  ]
                }
                """.trimIndent()
            val items = DictStoreLogic.parseManifestJson(json)
            items.size shouldBe 1
            items.first().dictName shouldBe "store_medical"
            items.first().entryCount shouldBe 5000
        }

        test("DictStoreLogic.isUpdateAvailable 尊重版本号与哈希") {
            val item =
                DictStoreItem(
                    id = "law",
                    name = "法律词库",
                    dictName = "store_law",
                    category = "专业领域",
                    description = "法律术语",
                    version = "2026.12.28",
                    url = "https://github.com/MCQSJ/wanwen-dicts/law.dict.yaml",
                    sha256 = validShaB,
                )
            DictStoreLogic.isUpdateAvailable(item, null) shouldBe false
            DictStoreLogic.isUpdateAvailable(item, DictStoreRecord("law", "store_law", "2026.12.27", validShaA, 1L)) shouldBe true
            DictStoreLogic.isUpdateAvailable(item, DictStoreRecord("law", "store_law", "2026.12.29", validShaA, 1L)) shouldBe false
            DictStoreLogic.isUpdateAvailable(item, DictStoreRecord("law", "store_law", "2026.12.27", validShaB, 1L)) shouldBe false
        }

        test("ModelUpdateLogic.isUpdateAvailable 带版本号重载防止旧版误报更新") {
            val olderRemote =
                ModelUpdateItem(
                    id = "wanwen-light",
                    name = "万文轻量语法模型",
                    language = "wanwen-distill-v3-strict-zh-hans",
                    version = "2026.12.25",
                    url = "https://github.com/MCQSJ/wanwen-dicts/model.gram",
                    sha256 = validShaB,
                    minAppVersionCode = 100,
                )
            val newerRemote = olderRemote.copy(version = "2026.12.29")
            val sameVersionZipRemote = olderRemote.copy(version = "2026.12.27", sha256 = validShaB)
            val installedVers = mapOf("wanwen-distill-v3-strict-zh-hans" to "2026.12.27")
            ModelUpdateLogic.isUpdateAvailable(olderRemote, setOf(validShaA), installedVers, 100) shouldBe false
            ModelUpdateLogic.isUpdateAvailable(sameVersionZipRemote, setOf(validShaA), installedVers, 100) shouldBe false
            ModelUpdateLogic.isUpdateAvailable(newerRemote, setOf(validShaA), installedVers, 100) shouldBe true
            ModelUpdateLogic.isUpdateAvailable(newerRemote, setOf(validShaB), installedVers, 100) shouldBe false
            ModelUpdateLogic.isUpdateAvailable(newerRemote.copy(minAppVersionCode = 200), setOf(validShaA), installedVers, 100) shouldBe false
            // 异名模型防倒退误报：本地已装 v81-gold 2026.12.30.c6，不提示旧款 wanwen-light 2026.12.27，但仍提示新一代 2027.01.10
            val v81Installed = mapOf("wanwen-distill-v81-gold-zh-hans" to "2026.12.30.c6")
            ModelUpdateLogic.isUpdateAvailable(olderRemote.copy(version = "2026.12.27"), setOf(validShaA), v81Installed, 112) shouldBe false
            ModelUpdateLogic.isUpdateAvailable(
                olderRemote.copy(id = "wanwen-distill-v82-gold", language = "wanwen-distill-v82-gold-zh-hans", version = "2027.01.10"),
                setOf(validShaA),
                v81Installed,
                112,
            ) shouldBe true
            ModelUpdateLogic.isUpdateAvailable(olderRemote.copy(version = "2026.12.27"), emptySet(), emptyMap(), 112) shouldBe true
        }

        test("GrammarPluginManager.isBuiltSchemaMissingGrammar 检测编译产物是否漏挂模型") {
            val lang = "wanwen-distill-v3-strict-zh-hans"
            val withModel =
                """
                grammar:
                  collocation_max_length: 8
                  language: $lang
                """.trimIndent()
            val withQuotedModel = "grammar:\n  language: \"$lang\"\n"
            val withoutModel = "grammar:\n  collocation_max_length: 8\n"
            val otherModel = "grammar:\n  language: other-model\n"
            GrammarPluginManager.isBuiltSchemaMissingGrammar(withModel, lang) shouldBe false
            GrammarPluginManager.isBuiltSchemaMissingGrammar(withQuotedModel, lang) shouldBe false
            GrammarPluginManager.isBuiltSchemaMissingGrammar(withoutModel, lang) shouldBe true
            GrammarPluginManager.isBuiltSchemaMissingGrammar(otherModel, lang) shouldBe true
            GrammarPluginManager.isBuiltSchemaMissingGrammar(null, lang) shouldBe false
            GrammarPluginManager.isBuiltSchemaMissingGrammar(withoutModel, "") shouldBe false
        }

        test("剪贴板上限为 100 且九键空格加长并与上下列严格对齐") {
            WanwenSpec.CLIP_HISTORY_MAX shouldBe 100
            val boxes = KeyLayout.t9.placeBoxes(1080f, 840f, 3f)
            boxes.size shouldBe 17
            val leftCol = boxes[0]
            val col3Top = boxes[3]
            val sym = boxes[13]
            val key123 = boxes[14]
            val space = boxes[15]
            val lang = boxes[16]
            (space.width > key123.width * 1.6f) shouldBe true
            (space.width > lang.width * 1.6f) shouldBe true
            (abs(sym.left - leftCol.left) < 0.5f) shouldBe true
            (abs((lang.left + lang.width) - (col3Top.left + col3Top.width)) < 0.5f) shouldBe true
        }

        test("词库市场与模型市场路由已注册到 SettingsCatalog") {
            (SettingsCatalog.page("me/dicts/store") != null) shouldBe true
            (SettingsCatalog.page("me/models/store") != null) shouldBe true
        }

        test("HapticPolicy 对 vivo/iQOO 跳过 Composition 并保底 12ms 起振") {
            HapticPolicy.shouldSkipComposition("vivo", "iQOO") shouldBe true
            HapticPolicy.shouldSkipComposition("vivo", "vivo") shouldBe true
            HapticPolicy.shouldSkipComposition("Xiaomi", "Redmi") shouldBe false
            (HapticPolicy.effectiveOneShotDurationMs(HapticMode.WEAK, HapticRole.CHAR, false, "vivo", "iQOO") >= 12L) shouldBe true
            (HapticPolicy.effectiveOneShotDurationMs(HapticMode.WEAK, HapticRole.TICK, false, "vivo", "iQOO") >= 12L) shouldBe true
            (HapticPolicy.effectiveOneShotDurationMs(HapticMode.WEAK, HapticRole.CHAR, false, "Xiaomi", "Redmi", forceCompat = true) >= 12L) shouldBe true
            HapticPolicy.effectiveOneShotDurationMs(HapticMode.NONE, HapticRole.CHAR, false, "vivo", "iQOO") shouldBe 0L
        }
    })
