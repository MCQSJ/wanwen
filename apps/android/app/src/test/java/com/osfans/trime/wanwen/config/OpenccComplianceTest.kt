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
    })
