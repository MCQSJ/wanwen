/*
 * SPDX-FileCopyrightText: 2026 Wanwen IME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.core.data

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe

class DataDiffSharedDigestTest :
    FunSpec({
        test("sharedAssetsDigest detects changes in shared dicts and schemas regardless of map order") {
            val a =
                DataChecksums(
                    "root1",
                    linkedMapOf(
                        "shared/dicts/rime_mint.base.dict.yaml" to "111",
                        "shared/rime_mint.schema.yaml" to "222",
                        "models/foo.gram" to "aaa",
                    ),
                )
            val b =
                DataChecksums(
                    "root1",
                    linkedMapOf(
                        "shared/rime_mint.schema.yaml" to "222",
                        "shared/dicts/rime_mint.base.dict.yaml" to "111",
                        "models/foo.gram" to "bbb", // ignored
                    ),
                )
            val c =
                DataChecksums(
                    "root2",
                    linkedMapOf(
                        "shared/dicts/rime_mint.base.dict.yaml" to "112", // changed
                        "shared/rime_mint.schema.yaml" to "222",
                    ),
                )
            DataDiff.sharedAssetsDigest(a) shouldBe DataDiff.sharedAssetsDigest(b)
            DataDiff.sharedAssetsDigest(a) shouldNotBe DataDiff.sharedAssetsDigest(c)
        }

        test("sharedAssetsDigest returns empty when no shared yaml files exist") {
            val onlyOther = DataChecksums("root", mapOf("models/a.gram" to "123"))
            DataDiff.sharedAssetsDigest(onlyOther) shouldBe ""
        }
    })
