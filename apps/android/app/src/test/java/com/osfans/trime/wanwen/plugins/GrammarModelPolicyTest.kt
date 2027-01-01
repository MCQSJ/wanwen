/*
 * SPDX-FileCopyrightText: 2026 Wanwen IME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.wanwen.plugins

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldContainExactly
import com.osfans.trime.wanwen.config.ConfigEngine
import com.osfans.trime.wanwen.config.ModelPackageLoader
import io.kotest.matchers.shouldBe
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class GrammarModelPolicyTest :
    FunSpec({
        fun entry(
            id: String,
            file: String,
            source: String = PluginStore.SOURCE_CUSTOM,
            enabled: Boolean = false,
            broken: Boolean = false,
            size: Long = 10_397_740L,
            name: String = "wanxiang-lts-zh-hans.gram",
        ) = PluginEntry(
            id = id,
            type = PluginStore.TYPE_GRAMMAR,
            name = name,
            file = "grammar/$file",
            size = size,
            sha256 = "x",
            enabled = enabled,
            installedAt = "2026-12-20T00:00:00+08:00",
            broken = broken,
            source = source,
        )

        fun wanxiangManifestJson(): String =
            """
            {
              "format": 1,
              "id": "wanxiang",
              "name": "万象语法模型",
              "version": "v18.1.8",
              "language": "wanxiang-lts-zh-hans",
              "files": [{"path":"payload/wanxiang-lts-zh-hans.gram","size":128,"sha256":"aa"}],
              "params": {
                "grammar/language": "wanxiang-lts-zh-hans",
                "grammar/collocation_max_length": 6,
                "grammar/collocation_min_length": 2,
                "grammar/collocation_penalty": -14,
                "grammar/non_collocation_penalty": -6,
                "grammar/weak_collocation_penalty": -100,
                "grammar/rear_penalty": -18,
                "translator/contextual_suggestions": false,
                "translator/max_homophones": 8
              }
            }
            """.trimIndent()

        test("R2：随包只认词级模型 bgw / 万象，bgc 字级与任意 .gram 不再兜底") {
            GrammarModelPolicy.pickBundledAsset(emptyList()) shouldBe null
            GrammarModelPolicy.pickBundledAsset(listOf("readme.txt", "other.gram")) shouldBe null
            GrammarModelPolicy.pickBundledAsset(
                listOf("zh-hans-t-essay-bgc-compact.gram", "zh-hans-t-essay-bgc.gram"),
            ) shouldBe null
            GrammarModelPolicy.pickBundledAsset(
                listOf("zh-hans-t-essay-bgc.gram", "zh-hans-t-essay-bgw.gram"),
            ) shouldBe "zh-hans-t-essay-bgw.gram"
            GrammarModelPolicy.pickBundledAsset(
                listOf("zh-hans-t-essay-bgc-compact.gram", "wanxiang-lts-zh-hans.gram"),
            ) shouldBe "wanxiang-lts-zh-hans.gram"
            GrammarModelPolicy.isWordLevelBundledAsset("zh-hans-t-essay-bgc-compact.gram") shouldBe false
            GrammarModelPolicy.isWordLevelBundledAsset("zh-hans-t-essay-bgw.gram") shouldBe true
            val retired = entry("old", "zh-hans-t-essay-bgc-compact.gram", source = PluginStore.SOURCE_BUILTIN)
            val custom = entry("cust", "zh-hans-t-essay-bgc-compact.gram", source = PluginStore.SOURCE_CUSTOM)
            GrammarModelPolicy.isRetiredCharLevelBundled(retired) shouldBe true
            GrammarModelPolicy.isRetiredCharLevelBundled(custom) shouldBe false
        }

        test("v12：万文自研纯蒸馏 V5.1-prefix 为最高优先级内置词级模型，支持官方 9 项参数与专属名称") {
            GrammarModelPolicy.pickBundledAsset(
                listOf(
                    "zh-hans-t-essay-bgw.gram",
                    "wanwen-distill-v2-zh-hans.gram",
                    "wanwen-distill-v3-strict-zh-hans.gram",
                    "wanwen-distill-v4-homo-zh-hans.gram",
                    "wanwen-distill-v41-ladder-zh-hans.gram",
                    "wanwen-distill-v5-best-zh-hans.gram",
                    "wanwen-distill-v51-prefix-zh-hans.gram",
                    "wanwen-distill-v61-sweet-zh-hans.gram",
                    "wanwen-distill-v7-gentle-zh-hans.gram",
                    "wanwen-distill-v8-gold-zh-hans.gram",
                    "wanwen-distill-v81-gold-zh-hans.gram",
                    "wanxiang-lts-zh-hans.gram",
                ),
            ) shouldBe "wanwen-distill-v81-gold-zh-hans.gram"
            GrammarModelPolicy.isWordLevelBundledAsset("wanwen-distill-v81-gold-zh-hans.gram") shouldBe true
            GrammarModelPolicy.isWordLevelBundledAsset("wanwen-distill-v8-gold-zh-hans.gram") shouldBe true
            GrammarModelPolicy.isWordLevelBundledAsset("wanwen-distill-v7-gentle-zh-hans.gram") shouldBe true
            GrammarModelPolicy.isWordLevelBundledAsset("wanwen-distill-v61-sweet-zh-hans.gram") shouldBe true
            GrammarModelPolicy.isWordLevelBundledAsset("wanwen-distill-v51-prefix-zh-hans.gram") shouldBe true
            GrammarModelPolicy.isWordLevelBundledAsset("wanwen-distill-v5-best-zh-hans.gram") shouldBe true
            GrammarModelPolicy.isWordLevelBundledAsset("wanwen-distill-v41-ladder-zh-hans.gram") shouldBe true
            GrammarModelPolicy.isWordLevelBundledAsset("wanwen-distill-v4-homo-zh-hans.gram") shouldBe true
            GrammarModelPolicy.isWordLevelBundledAsset("wanwen-distill-v3-strict-zh-hans.gram") shouldBe true
            GrammarModelPolicy.isWordLevelBundledAsset("wanwen-distill-v2-zh-hans.gram") shouldBe true

            val v2Builtin =
                entry(
                    id = "gram.wanwen-distill-v2-zh-hans",
                    file = "wanwen-distill-v2-zh-hans.gram",
                    source = PluginStore.SOURCE_BUILTIN,
                    enabled = false,
                    size = 7_919_660L,
                )

            val v3Builtin =
                entry(
                    id = "gram.wanwen-distill-v3-strict-zh-hans",
                    file = "wanwen-distill-v3-strict-zh-hans.gram",
                    source = PluginStore.SOURCE_BUILTIN,
                    enabled = false,
                    size = 17_661_996L,
                )

            val builtinWanwen =
                entry(
                    id = "gram.wanwen-distill-v7-gentle-zh-hans",
                    file = "wanwen-distill-v7-gentle-zh-hans.gram",
                    source = PluginStore.SOURCE_BUILTIN,
                    enabled = true,
                    size = 38_019_116L,
                )
            GrammarModelPolicy.builtinEntry(listOf(v2Builtin, v3Builtin, builtinWanwen)) shouldBe builtinWanwen
            val info = GrammarModelPolicy.describe(builtinWanwen)
            info.displayName shouldBe "万文统计语言模型（内置）"
            info.sourceLabel shouldBe "内置轻量"
            info.fileName shouldBe "wanwen-distill-v7-gentle-zh-hans.gram"

            val wanwenManifest =
                """
                {
                  "format": 1,
                  "id": "wanwen",
                  "name": "万文轻量语法模型",
                  "version": "v8-distill-v3-strict",
                  "language": "wanwen-distill-v3-strict-zh-hans",
                  "files": [{"path":"payload/wanwen-distill-v3-strict-zh-hans.gram","size":17661996,"sha256":"7962b970156f86d7c1018eff8eab12a7982d84faffc91d496727b08248abab0d"}],
                  "params": {
                    "grammar/language": "wanwen-distill-v3-strict-zh-hans",
                    "grammar/collocation_max_length": 8,
                    "grammar/collocation_min_length": 2,
                    "grammar/collocation_penalty": -15,
                    "grammar/non_collocation_penalty": -5,
                    "grammar/weak_collocation_penalty": -100,
                    "grammar/rear_penalty": -10,
                    "translator/contextual_suggestions": false,
                    "translator/max_homophones": 8
                  }
                }
                """.trimIndent()
            val loader: (String) -> String? = { path ->
                if (path == "models/wanwen/model.json") wanwenManifest else null
            }
            val params = GrammarModelPolicy.paramsForImport("wanwen-distill-v3-strict-zh-hans", null, loader)
            params.size shouldBe 9
            params["grammar/language"] shouldBe "wanwen-distill-v3-strict-zh-hans"
            params["grammar/collocation_max_length"] shouldBe "8"
            params["grammar/collocation_penalty"] shouldBe "-15"
            params["grammar/non_collocation_penalty"] shouldBe "-5"
            params["grammar/rear_penalty"] shouldBe "-10"
        }

        test("M1：内置轻量 vs 自定义导入的来源 / 名称 / 体积元数据") {
            val builtin =
                entry(
                    id = "gram.zh-hans-t-essay-bgw",
                    file = "zh-hans-t-essay-bgw.gram",
                    source = PluginStore.SOURCE_BUILTIN,
                    enabled = true,
                )
            val info = GrammarModelPolicy.describe(builtin)
            info.displayName shouldBe "内置轻量模型（八股文）"
            info.sourceLabel shouldBe "内置轻量"
            info.sizeLabel shouldBe "9.9 MB"
            info.fileName shouldBe "zh-hans-t-essay-bgw.gram"

            val custom = entry(id = "gram.wanxiang", file = "wanxiang-lts-zh-hans.gram", size = 438_000_000L)
            val customInfo = GrammarModelPolicy.describe(custom)
            customInfo.displayName shouldBe "wanxiang-lts-zh-hans.gram"
            customInfo.sourceLabel shouldBe "自定义导入"
            customInfo.sizeLabel shouldBe "417.7 MB"
            GrammarModelPolicy.sourceOf(custom) shouldBe GrammarModelSource.CUSTOM_IMPORT
        }

        test("M1：已有启用模型不覆盖；无启用模型才自动启用内置轻量") {
            GrammarModelPolicy.shouldEnableBundled(hasEnabledModel = true) shouldBe false
            GrammarModelPolicy.shouldEnableBundled(hasEnabledModel = false) shouldBe true
        }

        test("M1：恢复内置模型选未损坏的 builtin，不把自定义大模型当恢复目标") {
            val custom = entry(id = "c", file = "wanxiang.gram", enabled = true)
            val brokenBuiltin =
                entry(id = "b1", file = "zh-hans-t-essay-bgc-compact.gram", source = PluginStore.SOURCE_BUILTIN, broken = true)
            val goodBuiltin =
                entry(id = "b2", file = "zh-hans-t-essay-bgc-compact.gram", source = PluginStore.SOURCE_BUILTIN, size = 10_397_740L)
            val entries = listOf(custom, brokenBuiltin, goodBuiltin)
            GrammarModelPolicy.builtinEntry(entries)?.id shouldBe "b2"
            GrammarModelPolicy.builtinEntry(listOf(custom, brokenBuiltin)) shouldBe null
            listOf(custom.id, GrammarModelPolicy.builtinEntry(entries)!!.id).distinct() shouldContainExactly listOf("c", "b2")
        }

        test("M2：内置轻量模型拒绝删除，自定义模型可删除") {
            val builtin = entry("b", "zh-hans-t-essay-bgw.gram", source = PluginStore.SOURCE_BUILTIN)
            GrammarModelPolicy.canDelete(builtin) shouldBe false
            GrammarModelPolicy.deleteBlockedReason(builtin) shouldBe "内置轻量模型不可删除，可导入其它模型切换"
            val custom = entry("c", "custom.gram", source = PluginStore.SOURCE_CUSTOM)
            GrammarModelPolicy.canDelete(custom) shouldBe true
            GrammarModelPolicy.deleteBlockedReason(custom) shouldBe null
        }

        test("M3：裸万象 .gram 按语言自动匹配官方清单 9 项参数，custom.yaml 段完整渲染") {
            val officialJson = wanxiangManifestJson()
            val loader: (String) -> String? = { path ->
                if (path == "models/wanxiang/model.json") officialJson else null
            }
            val params = GrammarModelPolicy.paramsForImport("wanxiang-lts-zh-hans", null, loader)
            params.size shouldBe 9
            params["grammar/language"] shouldBe "wanxiang-lts-zh-hans"
            params["grammar/collocation_max_length"] shouldBe "6"
            params["grammar/collocation_min_length"] shouldBe "2"
            params["grammar/collocation_penalty"] shouldBe "-14"
            params["grammar/non_collocation_penalty"] shouldBe "-6"
            params["grammar/weak_collocation_penalty"] shouldBe "-100"
            params["grammar/rear_penalty"] shouldBe "-18"
            params["translator/contextual_suggestions"] shouldBe "false"
            params["translator/max_homophones"] shouldBe "8"

            val lines = ConfigEngine.grammarLinesFor("wanxiang-lts-zh-hans", params)
            val joined = lines.joinToString("\n")
            joined.contains("grammar:") shouldBe true
            joined.contains("language: \"wanxiang-lts-zh-hans\"") shouldBe true
            joined.contains("collocation_max_length: 6") shouldBe true
            joined.contains("collocation_min_length: 2") shouldBe true
            joined.contains("collocation_penalty: -14") shouldBe true
            joined.contains("non_collocation_penalty: -6") shouldBe true
            joined.contains("weak_collocation_penalty: -100") shouldBe true
            joined.contains("rear_penalty: -18") shouldBe true
            joined.contains("translator/contextual_suggestions: false") shouldBe true
            joined.contains("translator/max_homophones: 8") shouldBe true
        }

        test("M3：zip 内 model.json 被提取并解析，params 完整进入条目与渲染") {
            val dir = kotlin.io.path.createTempDirectory("wanwen-zip-params").toFile()
            try {
                val zip = File(dir, "wanxiang-model-v1.zip")
                ZipOutputStream(zip.outputStream().buffered()).use { zos ->
                    zos.putNextEntry(ZipEntry("wanxiang/model.json"))
                    zos.write(wanxiangManifestJson().toByteArray(Charsets.UTF_8))
                    zos.closeEntry()
                    zos.putNextEntry(ZipEntry("wanxiang/payload/wanxiang-lts-zh-hans.gram"))
                    zos.write(ByteArray(128) { 7 })
                    zos.closeEntry()
                }
                val extracted = GrammarPackageImport.extract(zip, dir)
                (extracted != null) shouldBe true
                extracted!!.gramName shouldBe "wanxiang-lts-zh-hans.gram"
                val manifest = ModelPackageLoader.parse(extracted.modelJson ?: error("model.json 未提取"))!!
                manifest.paramMap().size shouldBe 9
                val params =
                    GrammarModelPolicy.paramsForImport(
                        "wanxiang-lts-zh-hans",
                        manifest,
                        assetLoader = { null },
                    )
                params.size shouldBe 9
                val lines = ConfigEngine.grammarLinesFor("wanxiang-lts-zh-hans", params)
                lines.any { it.contains("non_collocation_penalty: -6") } shouldBe true
                lines.any { it.contains("translator/max_homophones: 8") } shouldBe true
            } finally {
                dir.deleteRecursively()
            }
        }

        test("M3：未知裸 .gram 才使用通用安全默认参数（4 项）") {
            val params = GrammarModelPolicy.paramsForImport("unknown-model", null, assetLoader = { null })
            params.size shouldBe 4
            params["grammar/language"] shouldBe "unknown-model"
            params["grammar/collocation_max_length"] shouldBe "5"
            params["grammar/collocation_min_length"] shouldBe "2"
            params["translator/contextual_suggestions"] shouldBe "false"
        }

        test("升级刷新：内置模型参数与随包官方清单不一致时自动同步，自定义模型绝不覆盖") {
            val oldBuiltin =
                entry(
                    id = "gram.wanwen-distill-v8-gold-zh-hans",
                    file = "wanwen-distill-v8-gold-zh-hans.gram",
                    source = PluginStore.SOURCE_BUILTIN,
                    enabled = true,
                ).copy(
                    params =
                        linkedMapOf(
                            "grammar/language" to "wanwen-distill-v8-gold-zh-hans",
                            "translator/contextual_suggestions" to "false",
                        ),
                )
            val official =
                linkedMapOf(
                    "grammar/language" to "wanwen-distill-v8-gold-zh-hans",
                    "translator/contextual_suggestions" to "true",
                )
            GrammarModelPolicy.shouldRefreshBuiltinParams(
                oldBuiltin,
                "wanwen-distill-v8-gold-zh-hans",
                official,
            ) shouldBe true
            GrammarModelPolicy.shouldRefreshBuiltinParams(
                oldBuiltin.copy(params = official),
                "wanwen-distill-v8-gold-zh-hans",
                official,
            ) shouldBe false
            GrammarModelPolicy.shouldRefreshBuiltinParams(
                oldBuiltin.copy(source = PluginStore.SOURCE_CUSTOM),
                "wanwen-distill-v8-gold-zh-hans",
                official,
            ) shouldBe false
            GrammarModelPolicy.shouldRefreshBuiltinParams(
                oldBuiltin,
                "other-model",
                official,
            ) shouldBe false
        }

        test("ConfigEngine.grammarLinesFor 支持在不改清单的前提下按开关覆写 contextual_suggestions") {
            val base =
                linkedMapOf(
                    "grammar/language" to "wanwen-distill-v81-gold-zh-hans",
                    "translator/contextual_suggestions" to "false",
                    "translator/max_homophones" to "10",
                )
            val offLines = ConfigEngine.grammarLinesFor("wanwen-distill-v81-gold-zh-hans", base, false)
            offLines.any { it.contains("translator/contextual_suggestions: false") } shouldBe true
            val onLines = ConfigEngine.grammarLinesFor("wanwen-distill-v81-gold-zh-hans", base, true)
            onLines.any { it.contains("translator/contextual_suggestions: true") } shouldBe true
            base["translator/contextual_suggestions"] shouldBe "false"
        }
    })
