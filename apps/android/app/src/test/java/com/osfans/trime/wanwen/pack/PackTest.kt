/*
 * SPDX-FileCopyrightText: 2026 Wanwen IME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.wanwen.pack

import com.osfans.trime.wanwen.config.ConfigStore
import com.osfans.trime.wanwen.config.CustomYaml
import com.osfans.trime.wanwen.config.InsertRegistry
import com.osfans.trime.wanwen.config.WanwenConfig
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import java.io.File
import java.nio.file.Files
import java.security.MessageDigest
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * Pack 的四道校验与卸载解引用（`docs/设计-地基规范.md` §17.2 / §17.3）。
 *
 * 为什么必须写成单测：这些判据错了**不会报错**——包照装、开关照显示，只是装进去的东西
 * 不是用户以为的那个。所以每条拒绝都按**拒绝码**断言，而不是按文案断言。
 */
class PackTest :
    FunSpec({
        fun sha256(bytes: ByteArray): String =
            MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

        /** 造一个包：`manifest.json` + 若干 payload 条目 */
        fun build(
            dir: File,
            name: String,
            manifest: String,
            entries: Map<String, ByteArray>,
        ): File {
            val file = File(dir, name)
            ZipOutputStream(file.outputStream()).use { zip ->
                zip.putNextEntry(ZipEntry(PackManifest.manifestName()))
                zip.write(manifest.toByteArray(Charsets.UTF_8))
                zip.closeEntry()
                entries.forEach { (path, bytes) ->
                    zip.putNextEntry(ZipEntry(path))
                    zip.write(bytes)
                    zip.closeEntry()
                }
            }
            return file
        }

        /** 一份合法清单；`declared` 是「清单说的 sha256」，与真实内容分开传才能造「改坏一字节」 */
        fun manifest(
            id: String = "demo",
            kind: String = "plugin",
            format: Int = 1,
            files: List<Triple<String, Long, String>>,
        ): String =
            buildJsonObject {
                put("format", format)
                put("id", id)
                put("name", "演示包")
                put("kind", kind)
                put("version", "1.0.0")
                putJsonObject("source") {
                    put("repo", "example/wanwen-packs")
                    put("commit", "0123456789abcdef")
                }
                put("license", "GPL-3.0")
                put(
                    "files",
                    buildJsonArray {
                        files.forEach { (path, size, sha) ->
                            add(
                                buildJsonObject {
                                    put("path", path)
                                    put("size", size)
                                    put("sha256", sha)
                                },
                            )
                        }
                    },
                )
                putJsonObject("requires") {
                    putJsonArray("data") { add(kotlinx.serialization.json.JsonPrimitive("opencc/emoji.json")) }
                    putJsonArray("lua") {}
                    put("minAppVersion", "0.1.1")
                }
                putJsonArray("platforms") { add(kotlinx.serialization.json.JsonPrimitive("android")) }
            }.toString()

        fun tempRoot(): File = Files.createTempDirectory("wanwen-pack").toFile()

        /**
         * 把拒绝码与文案写进 `app/build/t162-pack-evidence.txt`（**显式 UTF-8**）。
         *
         * 不用 println：Windows 上测试 JVM 的 stdout 是 GBK，中文进 JUnit XML 就成乱码，
         * 证据文件要求可读、可 diff，编码不能靠平台默认值。
         */
        val evidence = File("build/t162-pack-evidence.txt").also { it.delete() }

        fun report(
            tag: String,
            error: Throwable?,
        ) {
            val rejected = error as? PackException
            val line = "$tag: ${rejected?.code ?: error?.javaClass?.simpleName} / ${error?.message}\n"
            evidence.parentFile?.mkdirs()
            evidence.appendText(line, Charsets.UTF_8)
        }

        fun note(
            tag: String,
            text: String,
        ) {
            evidence.parentFile?.mkdirs()
            evidence.appendText("$tag: $text\n", Charsets.UTF_8)
        }

        context("① 扩展名") {
            test("拒绝 .zip") {
                val root = tempRoot()
                val payload = "hello".toByteArray()
                val json =
                    manifest(files = listOf(Triple("payload/data.txt", payload.size.toLong(), sha256(payload))))
                val bad = build(File(root, "in").apply { mkdirs() }, "demo.zip", json, mapOf("payload/data.txt" to payload))
                val installer = PackInstaller(File(root, "data"))
                val result = installer.install(bad)
                (result.exceptionOrNull() as PackException).code shouldBe PackError.EXTENSION
                report("EXTENSION_REJECTED", result.exceptionOrNull())
                File(File(root, "data"), "packs").let { it.exists() shouldBe false }
                root.deleteRecursively()
            }
        }

        context("② manifest.format") {
            test("format=2 拒绝") {
                val root = tempRoot()
                val payload = "hello".toByteArray()
                val json =
                    manifest(
                        format = 2,
                        files = listOf(Triple("payload/data.txt", payload.size.toLong(), sha256(payload))),
                    )
                val bad = build(File(root, "in").apply { mkdirs() }, "demo.wwp", json, mapOf("payload/data.txt" to payload))
                val result = PackInstaller(File(root, "data")).install(bad)
                (result.exceptionOrNull() as PackException).code shouldBe PackError.FORMAT
                report("FORMAT_REJECTED", result.exceptionOrNull())
                root.deleteRecursively()
            }
        }

        context("③ kind") {
            test("kind=theme 拒绝（只认 plugin/dict/model）") {
                val root = tempRoot()
                val payload = "hello".toByteArray()
                val json =
                    manifest(
                        kind = "theme",
                        files = listOf(Triple("payload/data.txt", payload.size.toLong(), sha256(payload))),
                    )
                val bad = build(File(root, "in").apply { mkdirs() }, "demo.wwp", json, mapOf("payload/data.txt" to payload))
                val result = PackInstaller(File(root, "data")).install(bad)
                (result.exceptionOrNull() as PackException).code shouldBe PackError.KIND
                report("KIND_REJECTED", result.exceptionOrNull())
                root.deleteRecursively()
            }
        }

        context("④ sha256") {
            test("改坏 1 字节 → 拒绝，且一个文件都不落盘") {
                val root = tempRoot()
                val good = "emoji\temoji 🙂".toByteArray()
                val broken = "emoji\temoji 🙃".toByteArray() // 与 good 仅差 1 个字节（F0 9F 99 82 → 83）
                // 清单写的是好内容的哈希，包里放的是坏内容：正好差 1 个字节的替换
                val json =
                    manifest(files = listOf(Triple("payload/emoji.txt", good.size.toLong(), sha256(good))))
                val bad = build(File(root, "in").apply { mkdirs() }, "demo.wwp", json, mapOf("payload/emoji.txt" to broken))
                val installer = PackInstaller(File(root, "data"))
                val result = installer.install(bad)
                val error = result.exceptionOrNull() as PackException
                error.code shouldBe PackError.CHECKSUM
                error.message.orEmpty() shouldContain "sha256 不符"
                report("CHECKSUM_REJECTED", error)
                // 不落盘：连 packs/ 目录都不该被创建
                File(File(root, "data"), "packs").exists() shouldBe false
                root.deleteRecursively()
            }

            test("字节数不符也拒绝（同一道校验）") {
                val root = tempRoot()
                val good = "abcdefgh".toByteArray()
                val json =
                    manifest(files = listOf(Triple("payload/a.txt", good.size.toLong(), sha256(good))))
                val bad = build(File(root, "in").apply { mkdirs() }, "demo.wwp", json, mapOf("payload/a.txt" to "abcdefg".toByteArray()))
                val result = PackInstaller(File(root, "data")).install(bad)
                (result.exceptionOrNull() as PackException).code shouldBe PackError.CHECKSUM
                root.deleteRecursively()
            }
        }

        context("结构") {
            test("清单之外的条目 → 拒绝（不许夹带）") {
                val root = tempRoot()
                val payload = "hello".toByteArray()
                val json =
                    manifest(files = listOf(Triple("payload/data.txt", payload.size.toLong(), sha256(payload))))
                val bad =
                    build(
                        File(root, "in").apply { mkdirs() },
                        "demo.wwp",
                        json,
                        mapOf("payload/data.txt" to payload, "payload/extra.bin" to byteArrayOf(1, 2, 3)),
                    )
                val result = PackInstaller(File(root, "data")).install(bad)
                val error = result.exceptionOrNull() as PackException
                error.code shouldBe PackError.STRUCTURE
                error.message.orEmpty() shouldContain "清单之外"
                root.deleteRecursively()
            }

            test("路径穿越（../evil）→ 清单本身被拒") {
                val payload = "hello".toByteArray()
                val json =
                    manifest(files = listOf(Triple("../evil.txt", payload.size.toLong(), sha256(payload))))
                val error =
                    runCatching { PackManifest.parse(json) }.exceptionOrNull() as PackException
                error.code shouldBe PackError.MANIFEST
                PackManifest.isSafeRelativePath("../evil.txt") shouldBe false
                PackManifest.isSafeRelativePath("/etc/passwd") shouldBe false
                PackManifest.isSafeRelativePath("payload/ok.txt") shouldBe true
            }
        }

        context("正常安装") {
            test("落点是 packs/<kind>/<id>/（manifest.json + payload）") {
                val root = tempRoot()
                val payload = "emoji\temoji 🙂".toByteArray()
                val json =
                    manifest(files = listOf(Triple("payload/emoji.txt", payload.size.toLong(), sha256(payload))))
                val good = build(File(root, "in").apply { mkdirs() }, "demo.wwp", json, mapOf("payload/emoji.txt" to payload))
                val base = File(root, "data")
                val installed = PackInstaller(base).install(good).getOrThrow()
                installed.builtin shouldBe false
                installed.dir!!.canonicalPath shouldBe File(File(File(base, "packs"), "plugin"), "demo").canonicalPath
                File(installed.dir, "manifest.json").isFile shouldBe true
                File(installed.dir, "payload/emoji.txt").readBytes().size shouldBe payload.size
                InstalledPack(manifest = installed.manifest, dir = installed.dir, builtin = false).id shouldBe "demo"
                root.deleteRecursively()
            }
        }

        context("内置 / 卸载解引用") {
            val builtinEmoji =
                PackManifest(
                    format = 1,
                    id = "emoji",
                    kind = PackKind.PLUGIN,
                    version = "1.0.0",
                    source = PackSource(repo = "Mintimate/oh-my-rime", commit = "vendor"),
                    license = "GPL-3.0",
                    files = listOf(PackFile("shared/opencc-mint/emoji.json", 483, "0".repeat(64))),
                    requires = PackRequires(data = listOf("opencc/emoji.json"), lua = emptyList(), minAppVersion = "0.1.1"),
                    platforms = listOf("android"),
                    name = "候选表情",
                )

            test("内置项不允许卸载（只能停用）") {
                val root = tempRoot()
                val registry = PackRegistry(File(root, "data"), builtin = listOf(builtinEmoji))
                val pack = registry.find("emoji").shouldNotBeNull()
                pack.builtin shouldBe true
                val error = registry.uninstall(pack).exceptionOrNull() as PackException
                report("BUILTIN_REJECTED", error)
                error.code shouldBe PackError.BUILTIN
                error.message.orEmpty() shouldContain "内置"
                root.deleteRecursively()
            }

            test("被引用时卸载 → 拒绝并给出原因；解除引用后能删干净") {
                val root = tempRoot()
                val base = File(root, "data")
                val payload = "hello".toByteArray()
                val json = manifest(files = listOf(Triple("payload/data.txt", payload.size.toLong(), sha256(payload))))
                val good = build(File(root, "in").apply { mkdirs() }, "demo.wwp", json, mapOf("payload/data.txt" to payload))
                val installed = PackInstaller(base).install(good).getOrThrow()

                // 默认开的能力：config.json 里没有这个键，但「有效状态」是开 ⇒ 算引用
                val registry =
                    PackRegistry(
                        base,
                        generatedFile = File(base, "rime/rime_mint.custom.yaml"),
                        config = { ConfigStore.read(base) },
                        insertOf = { if (it == "demo") InsertRegistry.EMOJI_SUGGESTION else null },
                    )
                ConfigStore.write(base, WanwenConfig())
                val refused = registry.uninstall(installed).exceptionOrNull() as PackException
                report("REFERENCED_REJECTED", refused)
                refused.code shouldBe PackError.REFERENCED
                refused.message.orEmpty() shouldContain "insert:emoji_suggestion"
                File(installed.dir, "manifest.json").isFile shouldBe true

                // 用户停用 ⇒ 引用解除 ⇒ 能删
                ConfigStore.write(
                    base,
                    WanwenConfig().apply { putInsert(InsertRegistry.EMOJI_SUGGESTION, false) },
                )
                registry.uninstall(installed).getOrThrow()
                note("UNINSTALL_OK", "目录还在=" + installed.dir!!.exists())
                installed.dir!!.exists() shouldBe false
                root.deleteRecursively()
            }
        }

        context("状态反查：只认生成物") {
            val builtinEmoji =
                PackManifest(
                    format = 1,
                    id = "emoji",
                    kind = PackKind.PLUGIN,
                    version = "1.0.0",
                    source = PackSource(repo = "r", commit = "c"),
                    license = "GPL-3.0",
                    files = listOf(PackFile("a", 1, "0".repeat(64))),
                    requires = PackRequires(data = emptyList(), lua = emptyList(), minAppVersion = "0.1.1"),
                    platforms = listOf("android"),
                )

            fun registryWith(
                root: File,
                segments: List<CustomYaml.Segment>,
            ): PackRegistry {
                val base = File(root, "data")
                val target = File(base, "rime/rime_mint.custom.yaml")
                target.parentFile?.mkdirs()
                target.writeText(CustomYaml.render(null, segments) ?: "")
                return PackRegistry(base, builtin = listOf(builtinEmoji), generatedFile = target)
            }

            test("无段 ⇒ 走我们的默认（开）") {
                val root = tempRoot()
                val registry = registryWith(root, listOf(CustomYaml.Segment(CustomYaml.BASE, listOf("  \"a\": 1"))))
                val state = registry.state(registry.find("emoji").shouldNotBeNull())
                state.enabled shouldBe true
                state.evidence shouldContain "无 wanwen:insert:emoji_suggestion 段"
                root.deleteRecursively()
            }

            test("段里 reset: 0 ⇒ 关（这是「默认开的能力」唯一的关闭形态）") {
                val root = tempRoot()
                val registry =
                    registryWith(
                        root,
                        listOf(CustomYaml.Segment("insert:emoji_suggestion", listOf("  \"switches/@1/reset\": 0"))),
                    )
                val state = registry.state(registry.find("emoji").shouldNotBeNull())
                state.enabled shouldBe false
                state.evidence shouldContain "reset=0"
                root.deleteRecursively()
            }

            test("段里 reset: 1 ⇒ 开") {
                val root = tempRoot()
                val registry =
                    registryWith(
                        root,
                        listOf(CustomYaml.Segment("insert:emoji_suggestion", listOf("  \"switches/@1/reset\": 1"))),
                    )
                registry.state(registry.find("emoji").shouldNotBeNull()).enabled shouldBe true
                root.deleteRecursively()
            }
        }

        context("内置声明") {
            test("builtin_plugins.json 解析：只有 emoji 一项，文件条目齐全") {
                val json =
                    """
                    {"format":1,"packs":[
                      {"format":1,"id":"emoji","name":"候选表情","kind":"plugin","version":"1.0.0",
                       "source":{"repo":"Mintimate/oh-my-rime","commit":"vendor"},"license":"GPL-3.0",
                       "files":[{"path":"shared/opencc-mint/emoji.json","size":483,"sha256":"${"a".repeat(64)}"}],
                       "requires":{"data":["opencc/emoji.json"],"lua":[],"minAppVersion":"0.1.1"},
                       "platforms":["android"]}]}
                    """.trimIndent()
                val packs = BuiltinPacks.parse(json)
                packs.size shouldBe 1
                packs.first().id shouldBe "emoji"
                packs.first().kind shouldBe PackKind.PLUGIN
                packs.first().requires.data shouldBe listOf("opencc/emoji.json")
            }

            test("format 不是 1 → 拒绝") {
                val error =
                    runCatching { BuiltinPacks.parse("""{"format":2,"packs":[]}""") }.exceptionOrNull() as PackException
                error.code shouldBe PackError.FORMAT
            }
        }

        context("版本门") {
            test("minAppVersion 按数字段比，后缀不参与") {
                PackVersion.satisfies("0.7.0-alpha21", "0.1.1") shouldBe true
                PackVersion.satisfies("0.1.1", "0.1.1") shouldBe true
                PackVersion.satisfies("0.1.0", "0.1.1") shouldBe false
                PackVersion.satisfies("v0.1.1-3-gabc", "0.1.1") shouldBe true // 解析不了不拦
            }
        }

        context("空目录") {
            test("没有 packs/ 时列表为空（不抛异常）") {
                val root = tempRoot()
                PackRegistry(File(root, "data")).installed().shouldBeEmpty()
                root.deleteRecursively()
            }
        }
    })
