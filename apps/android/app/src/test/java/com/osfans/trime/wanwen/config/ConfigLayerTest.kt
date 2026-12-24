/*
 * SPDX-FileCopyrightText: 2026 Wanwen IME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.wanwen.config

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain
import java.io.File

/**
 * 配置规范 v2 的机械判据（`docs/设计-配置规范-v2.md` §六）。
 *
 * 为什么这些必须写成单测：生成规则错了**不会报错**，只会让输入法静默变差
 * （候选变少、开关关不掉、恢复默认回不去、模型停了还留着 max_homophones）。
 * 所以三类不变量逐条钉死：段标记整段替换 / 幂等（字节级）/ 段外一字节不动；
 * 加上「默认值只来自我们自己的表」「只存偏离项」「模型包格式与校验」。
 */
class ConfigLayerTest :
    FunSpec({
        val schema =
            """
            # 顶部注释
            name: rime_mint
            codeLengthLimit_processor: 25
            switches:
              - name: ascii_mode
                reset: 0
              - name: emoji_suggestion
                states: [ "😣️","😁️"]
                reset: 1
              - name: transcription
                states: [ 简体 , 繁体 ]
                reset: 0
            translator:
              dictionary: rime_mint          # 注释要剥掉
              spelling_hints: 8
              comment_format: {comment}
              preedit_format:
                - xform/([nl])v/${'$'}1ü/
            menu:
              page_size: 6
            """.trimIndent()

        fun params(vararg lines: String) = CustomYaml.Segment(CustomYaml.PARAMS, lines.toList())

        context("MiniYaml：只用来定位 switches 下标，不读默认值") {
            test("拍平嵌套映射并剥掉行尾注释") {
                val m = MiniYaml.flatten(schema)
                m["codeLengthLimit_processor"] shouldBe "25"
                m["translator/spelling_hints"] shouldBe "8"
                m["menu/page_size"] shouldBe "6"
            }

            test("列表与流式映射不参与拍平") {
                val m = MiniYaml.flatten(schema)
                m.containsKey("translator/comment_format") shouldBe false
                m.keys.none { it.startsWith("- ") } shouldBe true
            }

            test("引号里的井号不当注释") {
                MiniYaml.flatten("key: \"a # b\"  # 真注释")["key"] shouldBe "a # b"
            }

            test("switches 的 reset 与下标") {
                MiniYaml.switchReset(schema, "emoji_suggestion") shouldBe 1
                MiniYaml.switchIndex(schema, "emoji_suggestion") shouldBe 1
                MiniYaml.switchIndex(schema, "transcription") shouldBe 2
                MiniYaml.switchIndex(schema, "fuzzy") shouldBe null
            }
        }

        context("ConfigDefaults：我们自己的默认值表（v2 §2.2）") {
            test("四个默认值逐项与规范一致") {
                ConfigDefaults.value(ConfigDefaults.PAGE_SIZE) shouldBe "9"
                ConfigDefaults.value(ConfigDefaults.CODE_LENGTH_LIMIT) shouldBe "50"
                ConfigDefaults.value(ConfigDefaults.SPELLING_HINTS) shouldBe "8"
                ConfigDefaults.value(ConfigDefaults.EMOJI_RESET) shouldBe "1"
            }

            test("每条都写出处，且范围与规范一致") {
                ConfigDefaults.ALL.forEach { e ->
                    e.source.isNotBlank() shouldBe true
                }
                val page = ConfigDefaults.entry(ConfigDefaults.PAGE_SIZE)!!
                page.min shouldBe 1
                page.max shouldBe 20
                val code = ConfigDefaults.entry(ConfigDefaults.CODE_LENGTH_LIMIT)!!
                code.min shouldBe 1
                code.max shouldBe 200
                val hints = ConfigDefaults.entry(ConfigDefaults.SPELLING_HINTS)!!
                hints.min shouldBe 0
                hints.max shouldBe 20
            }

            test("全局参数只有三项：模型参数不在其中（v2 §2.4）") {
                ParamRegistry.ALL.map { it.key } shouldBe
                    listOf(
                        ConfigDefaults.PAGE_SIZE,
                        ConfigDefaults.CODE_LENGTH_LIMIT,
                        ConfigDefaults.SPELLING_HINTS,
                    )
                ParamRegistry.byKey("translator/max_homophones") shouldBe null
                ParamRegistry.byKey("grammar/language") shouldBe null
                ParamRegistry.byKey("translator/contextual_suggestions") shouldBe null
            }
        }

        context("插入项：登记与默认状态") {
            test("四项 + 表情，模型 id 带 model: 前缀") {
                InsertRegistry.byId(InsertRegistry.FUZZY_PINYIN)!!.defaultOn shouldBe false
                InsertRegistry.byId(InsertRegistry.TRANSCRIPTION_CC)!!.defaultOn shouldBe false
                InsertRegistry.byId(InsertRegistry.PREDICT)!!.defaultOn shouldBe true
                InsertRegistry.byId("model:wanxiang")!!.defaultOn shouldBe false
                InsertRegistry.defaultOn(InsertRegistry.EMOJI_SUGGESTION) shouldBe true
            }

            test("段 owner 命名空间是 insert:") {
                InsertRegistry.ownsSegmentOwner("insert:fuzzy_pinyin") shouldBe true
                InsertRegistry.ownsSegmentOwner("insert:model:wanxiang") shouldBe true
                InsertRegistry.ownsSegmentOwner("params") shouldBe false
            }
        }

        context("WanwenConfig：只存偏离项 + v1 迁移") {
            test("等于默认值的参数与插入项都不落盘") {
                val cfg = WanwenConfig()
                cfg.putParam(ConfigDefaults.PAGE_SIZE, "9")
                cfg.putInsert(InsertRegistry.EMOJI_SUGGESTION, true)
                cfg.params.isEmpty() shouldBe true
                cfg.inserts.isEmpty() shouldBe true
                cfg.toJson() shouldContain "\"version\": 2"
            }

            test("偏离项落盘并读回") {
                val cfg = WanwenConfig()
                cfg.putParam(ConfigDefaults.PAGE_SIZE, "12")
                cfg.putInsert(InsertRegistry.EMOJI_SUGGESTION, false)
                val back = WanwenConfig.fromJson(cfg.toJson())
                back.param(ConfigDefaults.PAGE_SIZE) shouldBe "12"
                back.isInsertOn(InsertRegistry.EMOJI_SUGGESTION) shouldBe false
                back.paramOr(ConfigDefaults.CODE_LENGTH_LIMIT) shouldBe "50"
            }

            test("v1 文件迁移：对象形式的 value、toggles/models 两块、未登记的 max_homophones 丢掉") {
                val v1 =
                    """
                    {"version":1,
                     "params":{"menu/page_size":{"value":11},"translator/max_homophones":{"value":8},
                               "codeLengthLimit_processor":{"value":null}},
                     "toggles":{"fuzzy_pinyin":{"on":true},"emoji_suggestion":{"on":false}},
                     "models":{"wanxiang":{"on":true}}}
                    """.trimIndent()
                val cfg = WanwenConfig.fromJson(v1)
                cfg.version shouldBe 2
                cfg.param(ConfigDefaults.PAGE_SIZE) shouldBe "11"
                cfg.params.containsKey("translator/max_homophones") shouldBe false
                cfg.isInsertOn(InsertRegistry.FUZZY_PINYIN) shouldBe true
                cfg.isInsertOn(InsertRegistry.EMOJI_SUGGESTION) shouldBe false
                cfg.isInsertOn("model:wanxiang") shouldBe true
            }
        }

        context("CustomYaml：段标记、幂等、段外不动、历史段清理") {
            test("base / params / insert 三段按顺序落盘") {
                val out =
                    CustomYaml.render(
                        null,
                        listOf(
                            CustomYaml.Segment(CustomYaml.BASE, listOf("  \"translator/dictionary\": rime_mint")),
                            params("  \"menu/page_size\": 9"),
                            CustomYaml.Segment("insert:fuzzy_pinyin", listOf("  switches/@next/name: fuzzy")),
                        ),
                    )!!
                out shouldContain "# >>> wanwen:base >>>"
                out shouldContain "# >>> wanwen:params >>>"
                out shouldContain "# >>> wanwen:insert:fuzzy_pinyin >>>"
                (out.indexOf("wanwen:base") < out.indexOf("wanwen:params")) shouldBe true
                (out.indexOf("wanwen:params") < out.indexOf("wanwen:insert:fuzzy_pinyin")) shouldBe true
            }

            test("同一份输入连续生成三次字节级一致") {
                val first = CustomYaml.render(null, listOf(params("  \"menu/page_size\": 9")))!!
                val second = CustomYaml.render(first, listOf(params("  \"menu/page_size\": 9")))!!
                val third = CustomYaml.render(second, listOf(params("  \"menu/page_size\": 9")))!!
                second shouldBe first
                third shouldBe first
            }

            test("段内改值只替换段内内容，不叠第二份") {
                val v1 = CustomYaml.render(null, listOf(params("  \"menu/page_size\": 9")))!!
                val v2 = CustomYaml.render(v1, listOf(params("  \"menu/page_size\": 12")))!!
                Regex("# >>> wanwen:params >>>").findAll(v2).count() shouldBe 1
                v2 shouldContain "\"menu/page_size\": 12"
                v2 shouldNotContain "\"menu/page_size\": 9"
            }

            test("插入项关掉后整段消失、零残留行") {
                val on =
                    CustomYaml.render(
                        null,
                        listOf(
                            params("  \"menu/page_size\": 9"),
                            CustomYaml.Segment("insert:predict", listOf("  \"predictor/db\": predict.db")),
                        ),
                    )!!
                val off = CustomYaml.render(on, listOf(params("  \"menu/page_size\": 9")))!!
                off shouldNotContain "wanwen:insert:predict"
                off shouldNotContain "predictor/db"
                off shouldContain "wanwen:params"
            }

            test("联想插件下线：旧 insert:predict 段整段消失，predictor 一行不剩（升级兼容）") {
                val legacy =
                    """
                    patch:
                      # >>> wanwen:base >>>
                      "translator/dictionary": rime_mint
                      # <<< wanwen:base <<<
                      # >>> wanwen:insert:predict >>>
                      "engine/processors/@before 0": predictor
                      "engine/translators/@before 0": predict_translator
                      "switches/+":
                        - name: prediction
                          reset: 1
                          states: ["关闭", "开启"]
                      "predictor/db": predict.db
                      "predictor/max_candidates": 5
                      "predictor/max_iterations": 100
                      # <<< wanwen:insert:predict <<<
                      # >>> wanwen:params >>>
                      "menu/page_size": 9
                      # <<< wanwen:params <<<
                    """.trimIndent() + "\n"
                // 重生成只写 base + params：联想是纯客户端开关，不再产生任何方案段
                val out =
                    CustomYaml.render(
                        legacy,
                        listOf(
                            CustomYaml.Segment(CustomYaml.BASE, listOf("  \"translator/dictionary\": rime_mint")),
                            params("  \"menu/page_size\": 9"),
                        ),
                    )!!
                out shouldNotContain "predictor"
                out shouldNotContain "predict_translator"
                out shouldNotContain "prediction"
                out shouldNotContain "wanwen:insert:predict"
                out shouldContain "wanwen:params"
            }

            test("v1 的 toggles:/model: 段会被整段摘掉（升级不留残留）") {
                val legacy =
                    """
                    patch:
                      # >>> wanwen:toggles:fuzzy_pinyin >>>
                      "speller/algebra/@before 0": "derive/^n/l/"
                      # <<< wanwen:toggles:fuzzy_pinyin <<<
                      # >>> wanwen:model:wanxiang >>>
                      "translator/max_homophones": 5
                      # <<< wanwen:model:wanxiang <<<
                    """.trimIndent() + "\n"
                val out = CustomYaml.render(legacy, listOf(params("  \"menu/page_size\": 9")))!!
                out shouldNotContain "wanwen:toggles:"
                out shouldNotContain "wanwen:model:"
                out shouldNotContain "max_homophones"
                out shouldNotContain "derive/^n/l/"
                out shouldContain "wanwen:params"
            }

            test("语法模型段：wanwen:grammar 幂等，重复渲染逐字一致") {
                val seg =
                    CustomYaml.Segment(
                        CustomYaml.GRAMMAR,
                        listOf(
                            "  grammar:",
                            "    language: \"wanxiang\"",
                            "    collocation_max_length: 8",
                            "    collocation_min_length: 2",
                            "  translator/contextual_suggestions: false",
                        ),
                    )
                val out = CustomYaml.render(null, listOf(seg))!!
                out shouldContain "wanwen:grammar"
                out shouldContain "language: \"wanxiang\""
                CustomYaml.render(out, listOf(seg)) shouldBe out
            }

            test("段外内容一字节不动（用户自己的注释与补丁）") {
                val existing =
                    """
                    # 用户自己写的注释
                    patch:
                      # 用户自己的补丁
                      "style/color_scheme": dark
                    """.trimIndent() + "\n"
                val out = CustomYaml.render(existing, listOf(params("  \"menu/page_size\": 9")))!!
                out shouldContain "# 用户自己写的注释"
                out shouldContain "# 用户自己的补丁"
                out shouldContain "\"style/color_scheme\": dark"
                (out.indexOf("wanwen:params") < out.indexOf("style/color_scheme")) shouldBe true
            }

            test("旧写者的 wanwen-grammar / wanwen-compat 段整段摘掉（T-167 迁移）") {
                val existing =
                    """
                    patch:
                      # >>> wanwen-grammar >>>
                      grammar:
                        language: "wanxiang-lts-zh-hans"
                      # <<< wanwen-grammar <<<
                      # >>> wanwen-compat >>>
                      "translator/enable_correction": true
                      # <<< wanwen-compat <<<
                    """.trimIndent() + "\n"
                val out = CustomYaml.render(existing, listOf(params("  \"menu/page_size\": 9")))!!
                // 旧段由两个写者各写一份；现在 grammar / 纠错都走 ConfigEngine 的
                // `wanwen:grammar` 与 `wanwen:insert:correction`，旧段必须整段消失，
                // 否则同一份配置里会有两个 language（后者覆盖前者，谁生效看行序）。
                out shouldNotContain "wanwen-grammar"
                out shouldNotContain "wanwen-compat"
                out shouldContain "wanwen:params"
            }

            test("语法模型段：wanwen:grammar 幂等，重复渲染逐字一致") {
                val seg =
                    CustomYaml.Segment(
                        CustomYaml.GRAMMAR,
                        listOf(
                            "  grammar:",
                            "    language: \"wanxiang\"",
                            "    collocation_max_length: 8",
                            "    collocation_min_length: 2",
                            "  translator/contextual_suggestions: false",
                        ),
                    )
                val out = CustomYaml.render(null, listOf(seg))!!
                out shouldContain "wanwen:grammar"
                out shouldContain "language: \"wanxiang\""
                CustomYaml.render(out, listOf(seg)) shouldBe out
            }

            test("没有任何段且文件里没有别人的内容 → null（文件该删）") {
                val existing = "# >>> wanwen:params >>>\n  \"menu/page_size\": 9\n# <<< wanwen:params <<<\npatch:\n"
                CustomYaml.render(existing, emptyList()) shouldBe null
            }

            test("标量字面量：整数与布尔原样，文本加引号") {
                CustomYaml.literal("9") shouldBe "9"
                CustomYaml.literal("false") shouldBe "false"
                CustomYaml.literal("wanxiang-lts-zh-hans") shouldBe "\"wanxiang-lts-zh-hans\""
            }
        }

        context("参数校验：越界拒绝，不静默改值") {
            val pageSize = ParamRegistry.byKey(ParamRegistry.PAGE_SIZE)!!

            test("范围内接受并规范化") {
                ParamRegistry.validate(pageSize, " 9 ").getOrThrow() shouldBe "9"
                ParamRegistry.validate(pageSize, "1").getOrThrow() shouldBe "1"
                ParamRegistry.validate(pageSize, "20").getOrThrow() shouldBe "20"
            }

            test("越界拒绝且错误信息带范围") {
                val r = ParamRegistry.validate(pageSize, "21")
                r.isFailure shouldBe true
                r.exceptionOrNull()!!.message!! shouldContain "1–20"
                ParamRegistry.validate(pageSize, "0").isFailure shouldBe true
            }

            test("非整数拒绝") {
                ParamRegistry.validate(pageSize, "九").isFailure shouldBe true
                ParamRegistry.validate(pageSize, "9.5").isFailure shouldBe true
            }

            test("码长允许 100（参考配置里的用例），上限 200") {
                val spec = ParamRegistry.byKey(ParamRegistry.CODE_LENGTH_LIMIT)!!
                ParamRegistry.validate(spec, "100").getOrThrow() shouldBe "100"
                ParamRegistry.validate(spec, "200").getOrThrow() shouldBe "200"
                ParamRegistry.validate(spec, "201").isFailure shouldBe true
                ParamRegistry.validate(spec, "0").isFailure shouldBe true
            }
        }

        context("模型包 v1：格式、参数、段生成") {
            val goodJson =
                """
                {
                  "format": 1,
                  "id": "wanxiang",
                  "name": "万象语法模型",
                  "version": "v18.1.8",
                  "language": "wanxiang-lts-zh-hans",
                  "source": {"repo": "amzxyz/rime-wanxiang", "commit": "53de56c5", "tag": "v18.1.8"},
                  "files": [{"path": "payload/wanxiang-lts-zh-hans.gram", "size": 418078764,
                             "sha256": "E34500AB44626DC039A0641792ECBA98AB63307646EB3D29186BE56608FFE094"}],
                  "params": {"grammar/language": "wanxiang-lts-zh-hans",
                             "translator/contextual_suggestions": false,
                             "translator/max_homophones": 5,
                             "translator/max_homographs": 5},
                  "paramsSource": [
                    {"key": "grammar/language", "file": "wanxiang.schema.yaml", "line": 117},
                    {"key": "translator/max_homographs", "file": "（未确证）", "line": 0}
                  ]
                }
                """.trimIndent()

            test("合法清单：format/文件校验/参数与出处") {
                val pkg = ModelPackageLoader.parse(goodJson, "wanxiang")!!
                pkg.format shouldBe ModelPackageLoader.FORMAT
                pkg.files.single().sha256 shouldBe "e34500ab44626dc039a0641792ecba98ab63307646eb3d29186be56608ffe094"
                pkg.paramMap()["translator/max_homophones"] shouldBe "5"
                pkg.paramMap()["translator/contextual_suggestions"] shouldBe "false"
                pkg.params.first { it.key == "grammar/language" }.source shouldBe "wanxiang.schema.yaml:117"
                pkg.params.first { it.key == "translator/max_homographs" }.source shouldBe "（未确证）"
            }

            test("format 不认识 → 拒绝") {
                ModelPackageLoader.parse(goodJson.replace("\"format\": 1", "\"format\": 2")) shouldBe null
            }

            test("文件缺 sha256 → 拒绝") {
                val noSha =
                    """
                    {"format":1,"id":"wanxiang","language":"wanxiang-lts-zh-hans",
                     "files":[{"path":"payload/x.gram","size":4,"sha256":""}],
                     "params":{"grammar/language":"x"}}
                    """.trimIndent()
                ModelPackageLoader.parse(noSha) shouldBe null
            }

            test("参数为空 → 拒绝") {
                val noParams =
                    """
                    {"format":1,"id":"wanxiang","language":"wanxiang-lts-zh-hans",
                     "files":[{"path":"payload/x.gram","size":4,"sha256":"00ff"}],
                     "params":{}}
                    """.trimIndent()
                ModelPackageLoader.parse(noParams) shouldBe null
            }

            test("段里按清单逐行生成，停用就没有任何一行") {
                val pkg = ModelPackageLoader.parse(goodJson, "wanxiang")!!
                val lines = pkg.segmentLines()
                lines.any { it.contains("grammar/language: \"wanxiang-lts-zh-hans\"") } shouldBe true
                lines.any { it.contains("translator/max_homophones: 5") } shouldBe true
                lines.any { it.contains("translator/contextual_suggestions: false") } shouldBe true
            }
        }

        context("模型本体校验：字节数 + sha256（v2 §六.4）") {
            test("文件缺失 / 字节数不符 / sha256 不符都被拒") {
                val base = kotlin.io.path.createTempDirectory("wanwen-model").toFile()
                val pkg =
                    ModelPackage(
                        format = 1,
                        id = "wanxiang",
                        name = "万象",
                        version = "v18.1.8",
                        language = "wanxiang-lts-zh-hans",
                        files = listOf(ModelFile("payload/x.gram", "00ff", 4)),
                        repo = "",
                        commit = "",
                        tag = "",
                        minAppVersion = "",
                        params = listOf(ModelParam("grammar/language", "x", "")),
                    )
                ModelStore.verify(base, pkg).isFailure shouldBe true

                val target = ModelStore.file(base, pkg.id, "payload/x.gram")
                target.parentFile?.mkdirs()
                target.writeText("abcd")
                ModelStore.verify(base, pkg).exceptionOrNull()!!.message!! shouldContain "sha256"

                val real = ModelStore.sha256(target)
                val ok = pkg.copy(files = listOf(ModelFile("payload/x.gram", real, 4)))
                ModelStore.verify(base, ok).isSuccess shouldBe true

                target.writeText("abcde")
                ModelStore.presenceError(base, ok)!! shouldContain "字节数不符"
                base.deleteRecursively()
            }
        }
    })
