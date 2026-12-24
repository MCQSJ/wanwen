/*
 * SPDX-FileCopyrightText: 2026 Wanwen IME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.wanwen.ui2.model

import com.osfans.trime.wanwen.predict.BigramExport
import com.osfans.trime.wanwen.stats.UserDictEdit
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe

class Alpha783DictListTest :
    FunSpec({
        test("词库列表公共参数：每页 40 条，排序标签固定") {
            DictListModel.PAGE_SIZE shouldBe 40
            DictSortMode.FREQUENCY.label shouldBe "按频次"
            DictSortMode.WORD.label shouldBe "按词条"
        }

        test("个人词库：搜索过滤 + 按频次/按词条排序") {
            val rows = DictListModel.userRows(mapOf("你好" to 5, "世界" to 9, "你们" to 2, "输入法" to 9))
            DictListModel.filterSort(rows, "", DictSortMode.FREQUENCY).map { it.title } shouldContainExactly
                listOf("世界", "输入法", "你好", "你们")
            DictListModel.filterSort(rows, "", DictSortMode.WORD).map { it.title } shouldContainExactly
                listOf("你好", "你们", "世界", "输入法").sorted()
            DictListModel.filterSort(rows, "你", DictSortMode.FREQUENCY).map { it.title } shouldContainExactly
                listOf("你好", "你们")
            DictListModel.filterSort(rows, "不存在的词", DictSortMode.FREQUENCY).isEmpty() shouldBe true
        }

        test("个人词库：分页切片每页 40 条、hasMore 与末页收敛") {
            val map = (1..85).associate { i -> "词%03d".format(i) to i }
            val rows = DictListModel.userRows(map)
            val p1 = DictListModel.page(rows, "", DictSortMode.FREQUENCY, pages = 1)
            p1.rows.size shouldBe 40
            p1.loadedCount shouldBe 40
            p1.hasMore shouldBe true
            p1.rows.first().title shouldBe "词085"
            val p2 = DictListModel.page(rows, "", DictSortMode.FREQUENCY, pages = 2)
            p2.rows.size shouldBe 80
            p2.hasMore shouldBe true
            val p3 = DictListModel.page(rows, "", DictSortMode.FREQUENCY, pages = 3)
            p3.rows.size shouldBe 85
            p3.loadedCount shouldBe 85
            p3.hasMore shouldBe false
            val p99 = DictListModel.page(rows, "", DictSortMode.FREQUENCY, pages = 99)
            p99.rows.size shouldBe 85
        }

        test("联想词库：按前词/后词搜索，按频次/词条排序并分页") {
            val pairs =
                listOf(
                    BigramExport("中国", "人民", 5),
                    BigramExport("中国", "政府", 2),
                    BigramExport("今天", "天气", 8),
                )
            val rows = DictListModel.assocRows(pairs)
            rows.first().title shouldBe "中国 → 人民"
            DictListModel.filterSort(rows, "", DictSortMode.FREQUENCY).map { it.title } shouldContainExactly
                listOf("今天 → 天气", "中国 → 人民", "中国 → 政府")
            DictListModel.filterSort(rows, "政府", DictSortMode.FREQUENCY).map { it.title } shouldContainExactly
                listOf("中国 → 政府")
            DictListModel.filterSort(rows, "天气", DictSortMode.FREQUENCY).map { it.title } shouldContainExactly
                listOf("今天 → 天气")
            DictListModel.filterSort(rows, "", DictSortMode.WORD).map { it.title } shouldContainExactly
                listOf("今天 → 天气", "中国 → 政府", "中国 → 人民").sorted()
            val page = DictListModel.page(rows, "", DictSortMode.FREQUENCY, pages = 1, pageSize = 2)
            page.rows.size shouldBe 2
            page.hasMore shouldBe true
        }

        test("个人词库编辑/删除纯逻辑：改名改频、重名拒绝、空词/非法频次拒绝") {
            val dict = linkedMapOf("你好" to 5, "世界" to 2)
            UserDictEdit.replace(dict, "你好", "你好呀", 9).isSuccess shouldBe true
            dict["你好呀"] shouldBe 9
            dict.containsKey("你好") shouldBe false

            UserDictEdit.replace(dict, "世界", "你好呀", 3).isFailure shouldBe true
            UserDictEdit.replace(dict, "不存在", "新词", 1).isFailure shouldBe true
            UserDictEdit.replace(dict, "世界", "   ", 1).isFailure shouldBe true
            UserDictEdit.replace(dict, "世界", "世界", 0).isFailure shouldBe true
            UserDictEdit.replace(dict, "世界", "世界", -3).isFailure shouldBe true
            UserDictEdit.replace(dict, "世界", "世界", 4).isSuccess shouldBe true
            dict["世界"] shouldBe 4

            UserDictEdit.remove(dict, "世界") shouldBe true
            dict.containsKey("世界") shouldBe false
            UserDictEdit.remove(dict, "世界") shouldBe false
        }
    })
