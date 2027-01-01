/*
 * SPDX-FileCopyrightText: 2026 Wanwen IME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.wanwen.config

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.shouldBe
import java.io.File

/**
 * 随包 OpenCC 表情词典合规防回归测试：
 * 防止后续同步上游薄荷词典时把已清理的敏感旗帜映射重新带回打包资源。
 */
class OpenccComplianceTest :
    FunSpec({
        val blockedFlag = "\uD83C\uDDF9\uD83C\uDDFC"

        fun openccMintDir(): File {
            val candidates =
                listOf(
                    File("src/main/assets/shared/opencc-mint"),
                    File("app/src/main/assets/shared/opencc-mint"),
                    File("apps/android/app/src/main/assets/shared/opencc-mint"),
                )
            return candidates.first { it.isDirectory }
        }

        test("opencc-mint 随包词典不包含已清理的地区旗帜符号") {
            val dir = openccMintDir()
            val files = dir.listFiles { f -> f.isFile && f.extension == "txt" }.orEmpty()
            files.isNotEmpty() shouldBe true

            val hits =
                files.flatMap { file ->
                    file
                        .readLines()
                        .mapIndexedNotNull { idx, line ->
                            if (blockedFlag in line) "${file.name}:${idx + 1}" else null
                        }
                }
            hits.shouldBeEmpty()
        }

        test("s2t 系列配置不包含缺失词表且引用词典均有对应 txt 文件") {
            val openccDir = File(openccMintDir().parentFile, "opencc")
            val targets = listOf("s2t.json", "s2tw.json", "s2twp.json", "s2hk.json", "s2hkp.json")
            val trailingComma = Regex(",\\s*\\]")
            targets.forEach { name ->
                val cfg = File(openccDir, name)
                cfg.isFile shouldBe true
                val content = cfg.readText()
                content.contains("STPhrases_GeneratedFromRegionalPhrases") shouldBe false
                trailingComma.containsMatchIn(content) shouldBe false
                val referencedFiles =
                    Regex("\"file\"\\s*:\\s*\"([^\"]+)\"")
                        .findAll(content)
                        .map { it.groupValues[1] }
                        .toList()
                referencedFiles.isNotEmpty() shouldBe true
                val missing =
                    referencedFiles.filterNot { fileName ->
                        val txtName = fileName.removeSuffix(".ocd2").removeSuffix(".txt") + ".txt"
                        File(openccDir, txtName).isFile
                    }
                missing.shouldBeEmpty()
            }
        }
    })
