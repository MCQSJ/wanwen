/*
 * SPDX-FileCopyrightText: 2026 Wanwen IME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.wanwen

import com.osfans.trime.wanwen.config.CustomYaml
import com.osfans.trime.wanwen.config.MiniYaml
import com.osfans.trime.wanwen.net.WanwenApi
import com.osfans.trime.wanwen.pack.PackError
import com.osfans.trime.wanwen.pack.PackException
import com.osfans.trime.wanwen.pack.PackInstaller
import com.osfans.trime.wanwen.pack.PackManifest
import com.osfans.trime.wanwen.predict.PinyinBiasCalculator
import com.osfans.trime.wanwen.predict.PredictionChain
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.booleans.shouldBeFalse
import io.kotest.matchers.booleans.shouldBeTrue
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain
import java.io.File
import java.nio.file.Files
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * 全仓代码质量审查与修复的回归单测：把关键安全/解析/边界/架构红线用机械断言钉死。
 */
class QualityAuditRegressionTest :
    FunSpec({

        context("PackInstaller 安全防线") {
            test("installYaml：头部 name 含 ../ 路径穿越时直接拒绝，不删不写外部目录") {
                val base = Files.createTempDirectory("wanwen-pack-sec").toFile()
                try {
                    val victim = File(base, "rime").apply { mkdirs() }
                    val sentinel = File(victim, "keep.txt").apply { writeText("ok") }
                    val evil =
                        File(base, "evil.dict.yaml").apply {
                            writeText("---\nname: ../../rime\nversion: \"1.0\"\n...\n词\tci\n")
                        }
                    val res = PackInstaller(base).installYaml(evil)
                    res.isFailure.shouldBeTrue()
                    (res.exceptionOrNull() as? PackException)?.code shouldBe PackError.STRUCTURE
                    sentinel.exists().shouldBeTrue()
                } finally {
                    base.deleteRecursively()
                }
            }

            test("installYaml：合法下划线词库名规范化为合法 manifest id 且能被 PackManifest 读回") {
                val base = Files.createTempDirectory("wanwen-pack-id").toFile()
                try {
                    val yaml =
                        File(base, "My_Dict.dict.yaml").apply {
                            writeText("---\nname: My_Dict\nversion: \"1.0\"\n...\n万文\twan wen\n")
                        }
                    val installed = PackInstaller(base).installYaml(yaml).getOrThrow()
                    PackManifest.ID_PATTERN.matches(installed.id).shouldBeTrue()
                    val manifestFile = File(installed.dir!!, PackManifest.manifestName())
                    val reparsed = PackManifest.parse(manifestFile.readText())
                    reparsed.id shouldBe installed.id
                } finally {
                    base.deleteRecursively()
                }
            }

            test("install：ZIP 中存在重名条目时拒绝安装") {
                val base = Files.createTempDirectory("wanwen-pack-dup").toFile()
                try {
                    val wwp = File(base, "dup.wwp")
                    val raw = java.io.ByteArrayOutputStream()
                    ZipOutputStream(raw).use { zos ->
                        zos.putNextEntry(ZipEntry("manifest.json"))
                        zos.write("{}".toByteArray())
                        zos.closeEntry()
                        zos.putNextEntry(ZipEntry("payload/a.txt"))
                        zos.write("evil".toByteArray())
                        zos.closeEntry()
                        zos.putNextEntry(ZipEntry("payload/b.txt"))
                        zos.write("good".toByteArray())
                        zos.closeEntry()
                    }
                    // 等长替换：把本地头与中央目录中的 payload/b.txt 改名为 payload/a.txt，模拟恶意重名 ZIP
                    val bytes = raw.toByteArray()
                    val marker = "payload/b.txt".toByteArray(Charsets.UTF_8)
                    val target = "payload/a.txt".toByteArray(Charsets.UTF_8)
                    var i = 0
                    while (i <= bytes.size - marker.size) {
                        var match = true
                        for (j in marker.indices) {
                            if (bytes[i + j] != marker[j]) {
                                match = false
                                break
                            }
                        }
                        if (match) {
                            System.arraycopy(target, 0, bytes, i, target.size)
                            i += marker.size
                        } else {
                            i++
                        }
                    }
                    wwp.writeBytes(bytes)
                    val res = PackInstaller(base).install(wwp)
                    res.isFailure.shouldBeTrue()
                    (res.exceptionOrNull() as? PackException)?.code shouldBe PackError.STRUCTURE
                } finally {
                    base.deleteRecursively()
                }
            }
        }

        context("MiniYaml 与 CustomYaml 边界") {
            test("MiniYaml.flatten 跳过块标量 | 的多行缩进正文，不产生假键") {
                val yaml =
                    """
                    schema:
                      schema_id: rime_mint
                      description: |
                        薄荷拼音说明
                          * chenhe: https://chenhe.me
                          * rime wiki: https://github.com/rime/home/wiki
                      version: "2026"
                    switches:
                      - name: ascii_mode
                        reset: 0
                    menu:
                      page_size: 8
                    """.trimIndent()
                val flat = MiniYaml.flatten(yaml)
                flat["schema/schema_id"] shouldBe "rime_mint"
                flat["schema/version"] shouldBe "2026"
                flat["menu/page_size"] shouldBe "8"
                flat.containsKey("schema/* chenhe").shouldBeFalse()
                flat.containsKey("switches/reset").shouldBeFalse()
            }

            test("MiniYaml.switchEntries 遇到 options 项时不导致后续开关下标错位") {
                val yaml =
                    """
                    switches:
                      - options: [utf8, gbk]
                        reset: 0
                      - name: emoji_suggestion
                        reset: 1
                    """.trimIndent()
                MiniYaml.switchIndex(yaml, "emoji_suggestion") shouldBe 1
                MiniYaml.switchReset(yaml, "emoji_suggestion") shouldBe 1
            }

            test("CustomYaml.render 识别顶层带注释 patch: 且 literal 安全转义前导零与控制字符") {
                val existing = "patch: # user comment\n  foo: bar\n"
                val rendered =
                    CustomYaml.render(
                        existing,
                        listOf(CustomYaml.Segment(CustomYaml.PARAMS, listOf("  \"menu/page_size\": 8"))),
                    )!!
                // 只有一个顶层 patch:
                rendered.lines().count { it.startsWith("patch:") } shouldBe 1
                rendered shouldContain "foo: bar"
                CustomYaml.literal("010") shouldBe "\"010\""
                CustomYaml.literal("8") shouldBe "8"
                CustomYaml.literal("a\nb") shouldBe "\"a\\nb\""
            }
        }

        context("网络与文本边界") {
            test("WanwenApi URL 校验与协议规范化") {
                WanwenApi.normalizeBaseUrl("HTTPS://Example.com/") shouldBe "HTTPS://Example.com"
                WanwenApi.normalizeBaseUrl("192.168.1.10:8080") shouldBe "http://192.168.1.10:8080"
                WanwenApi.isValidHttpUrl("https://example.com:8443/api").shouldBeTrue()
                WanwenApi.isValidHttpUrl("http://192.168.1.10:8080").shouldBeTrue()
                WanwenApi.isValidHttpUrl("file:///etc/passwd").shouldBeFalse()
                WanwenApi.isValidHttpUrl("http://").shouldBeFalse()
                WanwenApi.isValidHttpUrl("http://a b").shouldBeFalse()
            }

            test("PinyinBiasCalculator 长串线性 DP 不退化且不污染 NONE") {
                val calc = PinyinBiasCalculator()
                val longText = "an".repeat(30)
                val bias = calc.computeBias(longText)
                bias.size shouldBe 26
                PinyinBiasCalculator.NONE.all { it == 0f }.shouldBeTrue()
            }

            test("PredictionChain 同词上屏清空 drainPending，不误清后续联想") {
                val chain = PredictionChain()
                chain.push("你好")
                chain.onBackspace(hasComposition = true).shouldBeFalse()
                chain.push("你好")
                chain.onComposition("").shouldBeFalse()
                chain.last shouldBe "你好"
            }

            test("ClipboardSuggestionPolicy.preview 按码点截断不劈断 Emoji 代理对") {
                val emojis = "😀".repeat(15)
                val preview = ClipboardSuggestionPolicy.preview(emojis)
                preview shouldBe "😀".repeat(12) + "…"
                preview.any { Character.isHighSurrogate(it) && preview.indexOf(it) == preview.lastIndex }.shouldBeFalse()
            }

            test("KEY_RADIUS_DP 默认值不超过 KEY_RADIUS_MAX_DP") {
                (WanwenSpec.KEY_RADIUS_DP <= WanwenSpec.KEY_RADIUS_MAX_DP).shouldBeTrue()
            }
        }

        context("架构边界守护") {
            test("core/ 目录不得反向 import com.osfans.trime.wanwen") {
                var dir: File? = File(System.getProperty("user.dir") ?: ".").absoluteFile
                val coreDir =
                    generateSequence(dir) { it.parentFile }
                        .flatMap { d ->
                            sequenceOf(
                                File(d, "app/src/main/java/com/osfans/trime/core"),
                                File(d, "src/main/java/com/osfans/trime/core"),
                            )
                        }
                        .firstOrNull { it.isDirectory }
                        ?: error("找不到 core 源码目录")
                val offenders = mutableListOf<String>()
                coreDir.walkTopDown().filter { it.isFile && it.extension == "kt" }.forEach { file ->
                    file.readLines().forEachIndexed { idx, line ->
                        if (line.trimStart().startsWith("import com.osfans.trime.wanwen")) {
                            offenders += "${file.name}:${idx + 1}: $line"
                        }
                    }
                }
                offenders.shouldBeEmpty()
            }
        }
    })
