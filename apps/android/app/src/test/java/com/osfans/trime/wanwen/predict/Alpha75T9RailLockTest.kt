/*
 * SPDX-FileCopyrightText: 2026 Wanwen IME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.wanwen.predict

import com.osfans.trime.core.CandidateProto
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe

class Alpha75T9RailLockTest :
    FunSpec({
        test("锁定 64426 下的 mi：重建为 64'426 并给出锁前缀位置") {
            val locked = T9RailLock.inputWithLockedSyllable("64426", "mi")!!
            locked.digits shouldBe "64'426"
            locked.lockedPrefixEnd shouldBe 3
        }

        test("锁定 ni 同样得到 64'426（数字码相同，靠首音节过滤区分）") {
            val locked = T9RailLock.inputWithLockedSyllable("64426", "ni")!!
            locked.digits shouldBe "64'426"
        }

        test("已有分隔符时只改当前段：64'426 下锁定 hao（段内首音节）") {
            // 64'426 当前段 426，可从音节栏选 hao（426）
            val locked = T9RailLock.inputWithLockedSyllable("64'426", "hao")!!
            locked.digits shouldBe "64'426'"
            locked.lockedPrefixEnd shouldBe 7
        }

        test("不在当前段候选音节列表里的音节返回 null") {
            T9RailLock.inputWithLockedSyllable("64426", "hao") shouldBe null
            T9RailLock.inputWithLockedSyllable("", "mi") shouldBe null
        }

        test("候选过滤按 comment 首音节锁定") {
            val rows =
                listOf(
                    CandidateProto("你好", "ni hao", ""),
                    CandidateProto("米糕", "mi gao", ""),
                    CandidateProto("你搞", "ni gao", ""),
                )
            val filtered =
                T9RailLock.filterByLockedSyllable(rows, "mi") { it.comment }
            filtered.map { it.text } shouldBe listOf("米糕")
        }

        test("comment 全部为空时不误杀（原样返回）") {
            val rows = listOf(CandidateProto("你好", "", ""), CandidateProto("米糕", "", ""))
            T9RailLock.filterByLockedSyllable(rows, "mi") { it.comment }.size shouldBe 2
        }

        test("comment 首音节解析：空格 / 撇号 / 大小写 / 声调符号 / 空串") {
            T9RailLock.firstCommentSyllable("ni hao") shouldBe "ni"
            T9RailLock.firstCommentSyllable("MI'gao") shouldBe "mi"
            T9RailLock.firstCommentSyllable("mǐ gāo") shouldBe "mi"
            T9RailLock.firstCommentSyllable("nǐ hǎo") shouldBe "ni"
            T9RailLock.firstCommentSyllable("zhōng guó") shouldBe "zhong"
            T9RailLock.firstCommentSyllable("lǜ sè") shouldBe "lü"
            T9RailLock.firstCommentSyllable("") shouldBe null
        }
    })
