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
        test("锁定 64426 下的 mi：重建为混合硬锁 mi'426 并给出锁前缀位置") {
            val locked = T9RailLock.inputWithLockedSyllable("64426", "mi")!!
            locked.digits shouldBe "mi'426"
            locked.lockedPrefixEnd shouldBe 3
        }

        test("锁定 ni 得到 ni'426（引擎级硬锁直接区分 ni 与 mi）") {
            val locked = T9RailLock.inputWithLockedSyllable("64426", "ni")!!
            locked.digits shouldBe "ni'426"
            locked.lockedPrefixEnd shouldBe 3
        }

        test("已有分隔符时只改当前段：mi'426 下锁定 gao 得到 mi'gao'，64'426 下锁定 hao 得到 64'hao'") {
            val lockedMixed = T9RailLock.inputWithLockedSyllable("mi'426", "gao")!!
            lockedMixed.digits shouldBe "mi'gao'"
            lockedMixed.lockedPrefixEnd shouldBe 7

            val lockedDigits = T9RailLock.inputWithLockedSyllable("64'426", "hao")!!
            lockedDigits.digits shouldBe "64'hao'"
            lockedDigits.lockedPrefixEnd shouldBe 7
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
            T9RailLock.firstCommentSyllable("lǜ sè") shouldBe "lv"
            T9RailLock.firstCommentSyllable("") shouldBe null
        }

        test("锁定 lv 可正确匹配带 ü 声调的引擎 comment") {
            val rows =
                listOf(
                    CandidateProto("绿色", "lǜ sè", ""),
                    CandidateProto("路口", "lù kǒu", ""),
                )
            T9RailLock.filterByLockedSyllable(rows, "lv") { it.comment }.map { it.text } shouldBe listOf("绿色")
        }

        test("uiCommentForT9 隐藏纯拼音注释并保留功能注释") {
            T9RailLock.uiCommentForT9("ni") shouldBe ""
            T9RailLock.uiCommentForT9("mi gao") shouldBe ""
            T9RailLock.uiCommentForT9("lǜ sè") shouldBe ""
            T9RailLock.uiCommentForT9("数字") shouldBe "数字"
            T9RailLock.uiCommentForT9("[zhǔ jué]") shouldBe "[zhǔ jué]"
            T9RailLock.uiCommentForT9("  ") shouldBe ""
        }
    })
