/*
 * SPDX-FileCopyrightText: 2026 Wanwen IME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.wanwen.pack

import com.osfans.trime.wanwen.config.ConfigStore
import com.osfans.trime.wanwen.config.CustomYaml
import com.osfans.trime.wanwen.config.DictCatalog
import com.osfans.trime.wanwen.config.DictEntries
import com.osfans.trime.wanwen.config.DictEntry
import com.osfans.trime.wanwen.config.DictPlanBuilder
import com.osfans.trime.wanwen.config.DictRefs
import com.osfans.trime.wanwen.config.DictRefsReader
import com.osfans.trime.wanwen.config.InsertRegistry
import com.osfans.trime.wanwen.config.WanwenConfig
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.types.shouldBeInstanceOf
import java.io.File
import java.io.InputStream
import java.nio.file.Files

/**
 * 词库区（S3 / T-163）的机械判据。
 *
 * 为什么这些必须写成单测：词库接错了**不会报错**——开关照显示、词文件照装，只是候选里
 * 永远不出现那个词。所以每一条都断言到「可判的结论」上：拒绝码 / 排布 / 计数 / 反查依据。
 */
class DictPackTest :
    FunSpec({
        fun tempDir(): File = Files.createTempDirectory("wanwen-dict-test").toFile()

        fun manifestJson(id: String) =
            """
            {
              "format": 1,
              "id": "$id",
              "kind": "dict",
              "name": "$id",
              "version": "1.0.0",
              "source": { "repo": "example/wanwen-packs", "commit": "0123456789abcdef" },
              "license": "GPL-3.0",
              "files": [
                { "path": "payload/demo.dict.yaml", "size": 1, "sha256":
                  "0000000000000000000000000000000000000000000000000000000000000000" }
              ],
              "requires": { "data": [], "lua": [], "minAppVersion": "0.1.0" },
              "platforms": ["android"]
            }
            """.trimIndent()

        /** 造一个「已装好的」词库包目录：`packs/dict/<id>/manifest.json + payload/<dict>.dict.yaml` */
        fun installedDict(
            baseDir: File,
            id: String,
            dictName: String = id,
            body: String = "万文测试词\twan wen ce shi ci\t1000\n",
        ): File {
            val dir = File(File(File(baseDir, DictCatalog.DIR_PACKS), DictCatalog.KIND_DIR), id)
            File(dir, DictCatalog.PAYLOAD_DIR).mkdirs()
            File(dir, DictCatalog.MANIFEST).writeText(manifestJson(id))
            File(File(dir, DictCatalog.PAYLOAD_DIR), "$dictName${DictCatalog.DICT_SUFFIX}")
                .writeText("---\nname: $dictName\nversion: \"1.0.0\"\nsort: by_weight\n...\n$body")
            return dir
        }

        fun generated(primary: String, packs: List<String>): String {
            val segments =
                mutableListOf(
                    CustomYaml.Segment(
                        CustomYaml.BASE,
                        listOf("  \"translator/dictionary\": $primary"),
                    ),
                )
            packs.forEachIndexed { index, name ->
                segments +=
                    CustomYaml.Segment(
                        "insert:dict:demo$index",
                        listOf("  \"translator/packs/@$index\": $name"),
                    )
            }
            return CustomYaml.render(null, segments)!!
        }

        context("DictPacks：词库包特有的结构校验（四道校验之外）") {
            test("payload 里没有 .dict.yaml → 拒绝（装上也没词库）") {
                val dir = tempDir()
                val pack = File(dir, "empty")
                File(pack, DictCatalog.PAYLOAD_DIR).mkdirs()
                File(pack, DictCatalog.MANIFEST).writeText(manifestJson("empty"))
                val error = DictPacks.payloadOf(pack).exceptionOrNull().shouldBeInstanceOf<PackException>()
                error.code shouldBe PackError.STRUCTURE
                error.message.orEmpty() shouldContain "必须恰好一个"
            }

            test("payload 里两个 .dict.yaml → 拒绝（不知道该引用哪个）") {
                val dir = tempDir()
                val pack = installedDict(dir, "two")
                File(File(pack, DictCatalog.PAYLOAD_DIR), "second.dict.yaml")
                    .writeText("---\nname: second\nversion: \"1\"\n...\n")
                val error = DictPacks.payloadOf(pack).exceptionOrNull().shouldBeInstanceOf<PackException>()
                error.code shouldBe PackError.STRUCTURE
                error.message.orEmpty() shouldContain "现在 2 个"
            }

            test("头部 name 与文件名不一致 → 拒绝（Rime 按文件名找词库）") {
                val dir = tempDir()
                val pack = installedDict(dir, "mismatch", dictName = "mismatch")
                File(File(pack, DictCatalog.PAYLOAD_DIR), "mismatch.dict.yaml")
                    .writeText("---\nname: other\nversion: \"1\"\n...\n")
                val error = DictPacks.payloadOf(pack).exceptionOrNull().shouldBeInstanceOf<PackException>()
                error.code shouldBe PackError.STRUCTURE
                error.message.orEmpty() shouldContain "不一致"
            }

            test("头部缺 version → 拒绝（librime 报 incomplete dict header）") {
                val dir = tempDir()
                val pack = installedDict(dir, "noversion")
                File(File(pack, DictCatalog.PAYLOAD_DIR), "noversion.dict.yaml")
                    .writeText("---\nname: noversion\n...\n")
                val error = DictPacks.payloadOf(pack).exceptionOrNull()
                error.shouldBeInstanceOf<PackException>()
                error.message.orEmpty() shouldContain "version"
            }

            test("合规包 → 词库名＝文件名去后缀") {
                val dir = tempDir()
                val pack = installedDict(dir, "demo", dictName = "wanwen-demo")
                DictPacks.payloadOf(pack).getOrThrow().dictName shouldBe "wanwen-demo"
            }

            test("落点：<用户数据>/rime/<词库名>.dict.yaml；unstage 删干净") {
                val dir = tempDir()
                val pack = installedDict(dir, "demo", dictName = "wanwen-demo")
                val payload = DictPacks.payloadOf(pack).getOrThrow()
                val rime = File(dir, DictCatalog.DIR_RIME)
                val staged = DictPacks.stage(rime, payload).getOrThrow()
                staged.absolutePath shouldBe File(rime, "wanwen-demo.dict.yaml").absolutePath
                staged.readText() shouldContain "万文测试词"
                File(rime, "wanwen-demo.dict.yaml.tmp").exists() shouldBe false
                DictPacks.unstage(rime, "wanwen-demo") shouldBe true
                staged.exists() shouldBe false
            }
        }

        context("DictEntries：词条数只数 ... 之后，import_tables 只展开一层") {
            fun opener(files: Map<String, String>): (String) -> InputStream? = { name -> files[name]?.byteInputStream(Charsets.UTF_8) }

            test("头部不算词条：注释、空行、name/version/import_tables 全跳过") {
                val files =
                    mapOf(
                        "solo" to
                            """
                            ---
                            name: solo
                            version: "1"
                            sort: by_weight
                            ...
                            # 注释不算
                            万文测	wan wen	900

                            万文测试词	wan wen ce shi ci	1000
                            """.trimIndent(),
                    )
                DictEntries.count(opener(files), "solo").getOrThrow().entries shouldBe 2
            }

            test("import_tables 一层展开：自带词条 + 每个被导入文件的词条") {
                val files =
                    mapOf(
                        "base" to
                            """
                            ---
                            name: base
                            version: "1"
                            import_tables:
                              - dicts/a
                              - dicts/b   # 行尾注释
                            ...
                            甲	a	1
                            """.trimIndent(),
                        "dicts/a" to "---\nname: a\nversion: \"1\"\n...\n乙	b\n丙	c\n",
                        "dicts/b" to "---\nname: b\nversion: \"1\"\n...\n丁	d\n",
                    )
                val count = DictEntries.count(opener(files), "base").getOrThrow()
                count.entries shouldBe 4
                count.files shouldBe 3
            }

            test("再往里一层不展开（引擎只读顶层词库的 import_tables）") {
                val files =
                    mapOf(
                        "base" to "---\nname: base\nversion: \"1\"\nimport_tables:\n  - mid\n...\n",
                        "mid" to "---\nname: mid\nversion: \"1\"\nimport_tables:\n  - deep\n...\n浅	qian\n",
                        "deep" to "---\nname: deep\nversion: \"1\"\n...\n深	shen\n深二	shen er\n",
                    )
                DictEntries.count(opener(files), "base").getOrThrow().entries shouldBe 1
            }

            test("被导入的文件读不到 → 失败（不许拿部分结果冒充总数）") {
                val files =
                    mapOf(
                        "base" to "---\nname: base\nversion: \"1\"\nimport_tables:\n  - missing\n...\n",
                    )
                val error = DictEntries.count(opener(files), "base").exceptionOrNull()
                error.shouldNotBeNull()
                error.message.orEmpty() shouldContain "missing"
            }

            test("没有 ... 结束标记 → 失败（不是一本正经数出 0）") {
                val files = mapOf("broken" to "---\nname: broken\nversion: \"1\"\n万文测\twan wen\t1\n")
                DictEntries.count(opener(files), "broken").isFailure shouldBe true
            }
        }

        context("DictPlanBuilder：谁当主词库、谁进 packs") {
            val base = DictEntry(id = DictCatalog.BASE_ID, dictName = "rime_mint", builtin = true)
            val a = DictEntry(id = "alpha", dictName = "alpha", builtin = false)
            val b = DictEntry(id = "beta", dictName = "beta", builtin = false)

            test("基础词库开 + 一个外部：基础当主词库，外部进 packs@0") {
                val layout = DictPlanBuilder.layout(listOf(base, a, b), setOf(DictCatalog.BASE_ID, "beta"))
                layout.primary.dictName shouldBe "rime_mint"
                layout.packs.map { it.dictName } shouldBe listOf("beta")
            }

            test("基础词库停用：排在最前的外部词库当主词库，其余进 packs") {
                val layout = DictPlanBuilder.layout(listOf(base, a, b), setOf("beta", "alpha"))
                layout.primary.dictName shouldBe "alpha"
                layout.packs.map { it.dictName } shouldBe listOf("beta")
            }

            test("一个都没启用 → 回落基础词库（dictionary 不许为空，否则部署必挂）") {
                val layout = DictPlanBuilder.layout(listOf(base, a), emptySet())
                layout.primary.dictName shouldBe "rime_mint"
                layout.packs.shouldBeEmpty()
            }

            test("停用最后一个在场的词库 → 拒绝并给原因") {
                DictPlanBuilder.blockDisable(listOf(base, a), setOf(DictCatalog.BASE_ID), DictCatalog.BASE_ID)
                    .shouldNotBeNull()
                    .shouldContain("唯一启用")
                DictPlanBuilder.blockDisable(listOf(base, a), setOf(DictCatalog.BASE_ID, "alpha"), DictCatalog.BASE_ID)
                    .shouldBeNull()
            }
        }

        context("DictRefsReader：状态反查只认生成文件") {
            test("读到 dictionary 与 packs（按下标排序）") {
                val dir = tempDir()
                val file = File(dir, "rime_mint.custom.yaml")
                file.writeText(generated("rime_mint", listOf("beta", "gamma")))
                val refs = DictRefsReader.read(file).shouldNotBeNull()
                refs.primary shouldBe "rime_mint"
                refs.packs shouldBe listOf("beta", "gamma")
                refs.references("beta") shouldBe true
                refs.references("delta") shouldBe false
                refs.evidence("beta") shouldContain "translator/packs"
            }

            test("文件不存在 / 没有词库行 → null（调用方按默认处理，不瞎猜）") {
                DictRefsReader.read(File(tempDir(), "nope.yaml")).shouldBeNull()
                val dir = tempDir()
                val file = File(dir, "rime_mint.custom.yaml")
                file.writeText(CustomYaml.render(null, listOf(CustomYaml.Segment(CustomYaml.PARAMS, listOf("  \"menu/page_size\": 9"))))!!)
                DictRefsReader.read(file).shouldBeNull()
            }

            test("基础词库被停用后：dictionary 指向别人，基础词库不再被引用") {
                val dir = tempDir()
                val file = File(dir, "rime_mint.custom.yaml")
                file.writeText(generated("alpha", emptyList()))
                val refs = DictRefsReader.read(file).shouldNotBeNull()
                refs.references("rime_mint") shouldBe false
                refs.references("alpha") shouldBe true
            }
        }

        context("PackRegistry：词库的引用判定与卸载") {
            test("配置里启用着 → 卸载被拒（先停用再卸载）") {
                val dir = tempDir()
                installedDict(dir, "demo")
                val rime = File(dir, DictCatalog.DIR_RIME).apply { mkdirs() }
                File(rime, "demo.dict.yaml").writeText("---\nname: demo\nversion: \"1\"\n...\n万文测\twan wen\t1\n")
                val cfg = WanwenConfig().apply { putInsert(InsertRegistry.dict("demo"), true) }
                ConfigStore.write(dir, cfg)
                val registry =
                    PackRegistry(
                        baseDir = dir,
                        generatedFile = File(dir, "rime/rime_mint.custom.yaml"),
                        config = { ConfigStore.read(dir) },
                    )
                val pack = registry.installed(PackKind.DICT).first { it.id == "demo" }
                val reason = registry.references(pack).shouldNotBeNull()
                reason shouldContain "先停用再卸载"
                val error = registry.uninstall(pack).exceptionOrNull().shouldBeInstanceOf<PackException>()
                error.code shouldBe PackError.REFERENCED
                pack.dir!!.exists() shouldBe true
            }

            test("停用且生成文件不再引用 → 能卸载（只删自己那一层）") {
                val dir = tempDir()
                installedDict(dir, "demo")
                val rime = File(dir, DictCatalog.DIR_RIME).apply { mkdirs() }
                File(rime, "demo.dict.yaml").writeText("---\nname: demo\nversion: \"1\"\n...\n")
                val generatedFile = File(rime, "rime_mint.custom.yaml")
                generatedFile.writeText(generated("rime_mint", emptyList()))
                val registry =
                    PackRegistry(
                        baseDir = dir,
                        generatedFile = generatedFile,
                        config = { WanwenConfig() },
                    )
                val pack = registry.installed(PackKind.DICT).first { it.id == "demo" }
                registry.references(pack).shouldBeNull()
                registry.uninstall(pack).isSuccess shouldBe true
                pack.dir!!.exists() shouldBe false
            }

            test("生成文件里还留着该词库的 packs 行 → 仍算被引用") {
                val dir = tempDir()
                installedDict(dir, "demo")
                val generatedFile = File(dir, "rime/rime_mint.custom.yaml")
                generatedFile.parentFile!!.mkdirs()
                generatedFile.writeText(generated("rime_mint", listOf("demo")))
                val registry =
                    PackRegistry(baseDir = dir, generatedFile = generatedFile, config = { WanwenConfig() })
                val pack = registry.installed(PackKind.DICT).first { it.id == "demo" }
                val reason = registry.references(pack).shouldNotBeNull()
                reason shouldContain "先停用"
            }

            test("插件页只显示 plugin 类：词库包不出现在 installed(PackKind.PLUGIN) 里") {
                val dir = tempDir()
                installedDict(dir, "demo")
                val registry = PackRegistry(baseDir = dir)
                registry.installed(PackKind.PLUGIN).shouldBeEmpty()
                registry.installed(PackKind.DICT).map { it.id } shouldBe listOf("demo")
            }
        }

        context("生成物：词库段整段进出、零残留") {
            test("启用写 packs 行，停用整段消失（grep 不到词库名）") {
                val on = generated("rime_mint", listOf("demo"))
                on shouldContain "wanwen:insert:dict:demo0"
                on shouldContain "\"translator/packs/@0\": demo"
                val off = CustomYaml.render(on, listOf(CustomYaml.Segment(CustomYaml.BASE, listOf("  \"translator/dictionary\": rime_mint"))))!!
                off.contains("demo") shouldBe false
                off.contains("insert:dict:") shouldBe false
                off shouldContain "\"translator/dictionary\": rime_mint"
            }

            test("基础词库停用 → dictionary 指向外部词库（基础词库名不再出现）") {
                val text = generated("alpha", emptyList())
                text shouldContain "\"translator/dictionary\": alpha"
                text.contains("rime_mint") shouldBe false
            }
        }

        context("DictCatalog：扫盘与「文件在场」过滤") {
            test("没有 packs/ 时只有基础词库") {
                val scanned = DictCatalog.scan(tempDir())
                scanned.size shouldBe 1
                scanned.first().builtin shouldBe true
                scanned.first().dictName shouldBe "rime_mint"
            }

            test("装好的词库包出现在列表里；rime/ 里没有落点时 available 不含它") {
                val dir = tempDir()
                installedDict(dir, "demo", dictName = "wanwen-demo")
                DictCatalog.scan(dir).map { it.id } shouldBe listOf(DictCatalog.BASE_ID, "demo")
                DictCatalog.available(dir).map { it.id } shouldBe listOf(DictCatalog.BASE_ID)
                File(dir, DictCatalog.DIR_RIME).mkdirs()
                File(dir, "rime/wanwen-demo.dict.yaml").writeText("---\nname: wanwen-demo\nversion: \"1\"\n...\n")
                DictCatalog.available(dir).map { it.id } shouldBe listOf(DictCatalog.BASE_ID, "demo")
            }

            test("词库文件在随包 shared/ 下也算在场（ResourceResolver 先用户目录再 shared）") {
                val dir = tempDir()
                installedDict(dir, "demo", dictName = "wanwen-demo")
                File(dir, DictCatalog.DIR_SHARED).mkdirs()
                File(dir, "shared/wanwen-demo.dict.yaml").writeText("---\nname: wanwen-demo\nversion: \"1\"\n...\n")
                DictCatalog.available(dir).map { it.id } shouldBe listOf(DictCatalog.BASE_ID, "demo")
                DictCatalog.fileIn(dir, "wanwen-demo")!!.parentFile!!.name shouldBe DictCatalog.DIR_SHARED
            }

            test("目录名与 payload 不一致的包（payload 无 .dict.yaml）不参与配置") {
                val dir = tempDir()
                val pack = File(File(File(dir, DictCatalog.DIR_PACKS), DictCatalog.KIND_DIR), "broken")
                File(pack, DictCatalog.PAYLOAD_DIR).mkdirs()
                File(pack, DictCatalog.MANIFEST).writeText(manifestJson("broken"))
                DictCatalog.scan(dir).map { it.id } shouldBe listOf(DictCatalog.BASE_ID)
            }
        }

        test("DictRefs 的证据句写清了依据（界面小字与日志共用）") {
            DictRefs(primary = "rime_mint", packs = listOf("beta")).evidence("beta") shouldContain "translator/packs"
            DictRefs(primary = "rime_mint", packs = emptyList()).evidence("gamma") shouldContain "未引用"
        }
    })
