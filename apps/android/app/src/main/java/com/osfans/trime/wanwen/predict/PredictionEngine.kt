/*
 * SPDX-FileCopyrightText: 2026 Wanwen IME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.wanwen.predict

/**
 * 一「路」联想来源：给定上一个上屏词，给出后面可能跟的几个候选（词或中文标点）。
 *
 * 实现方只回答「候选」，不关心界面：候选栏怎么排、点哪一条上屏、要不要高亮，都在服务层。
 * 这样以后接云端只要再写一个实现类，`PredictionEngine` 与输入法服务一行不用改。
 *
 * ## 契约（本地 / 云端都适用）
 *
 * - **纯函数、可重复调用**：同一对 (previous, limit) 可以随每次都问一遍，调用方不做缓存；
 * - **不许抛**：给不出来就返回空表。引擎层还兜了一层 `runCatching`，但那是兜底不是许可；
 * - **不许阻塞**：这个方法跑在按键 → 出候选这条路径上（主线程）。本地查表是常数级；
 *   **云端源必须自己异步**——先返回手上已有的缓存，网络结果到达后另行通知刷新
 *   （例如回调里让服务层重算一次候选）；
 * - **失败静默**：超时 / 无网 / 服务端出错一律当「没有候选」，不弹提示、不打断打字；
 * - **必须能离线**：没有网络时这一路只是不说话，联想整体回落到其它源。
 */
interface PredictionSource {
    /** 诊断与日志用的稳定标识（`local-bigram` / 以后 `cloud-...`） */
    val id: String

    /**
     * [previous] 后面最可能跟的至多 [limit] 个候选（词或符号，按优先级）。
     *
     * @param previous 上一个上屏词（已由调用方判过是「词」，不做二次清洗）
     * @param limit 调用方最多要几条；实现可以给更少，**不许超**（超了引擎也会截）
     */
    fun predict(
        previous: String,
        limit: Int,
    ): List<String>
}

/** 本机学到的**符号**（`LocalBigramStore` 同一张表）：用户点过「！」之后，下次它排第一 */
class LocalSymbolSource(
    private val store: LocalBigramStore,
) : PredictionSource {
    override val id: String = ID

    override fun predict(
        previous: String,
        limit: Int,
    ): List<String> = store.topSymbols(previous, minOf(limit, MAX_SYMBOLS))

    companion object {
        const val ID = "local-symbol"

        /** 这一路最多给两条：符号只是收尾，占满三格会把下一词挤没 */
        const val MAX_SYMBOLS = 2
    }
}

/** 静态先验（[SymbolRules]）：冷启动没有任何学习数据时也能给出「你好 → ！，」 */
class RuleSymbolSource : PredictionSource {
    override val id: String = ID

    override fun predict(
        previous: String,
        limit: Int,
    ): List<String> = SymbolRules.predict(previous, minOf(limit, SymbolRules.MAX_SYMBOLS))

    companion object {
        const val ID = "rule-symbol"
    }
}

/** 本机词对（`LocalBigramStore`）作为一路来源：纯本地、不联网、常数级 */
class LocalBigramSource(
    private val store: LocalBigramStore,
) : PredictionSource {
    override val id: String = ID

    override fun predict(
        previous: String,
        limit: Int,
    ): List<String> = store.topNext(previous, limit)

    companion object {
        const val ID = "local-bigram"
    }
}

/**
 * 联想的**唯一入口**：按注册顺序问每一路来源，按文本去重，总数不超过 [MAX_RESULTS]。
 *
 * 为什么要有这一层（而不是让服务直接调 `LocalBigramStore`）：
 * - 候选栏只有一行，位置有限——「给几条」必须由一处说了算，不能每路各给三条互相挤；
 * - 去重按**文本**做：两路都说「人民」时只留一条，点它上屏的结果一样；
 * - 以后接云端只注册一个新 [PredictionSource]（**排在本地之后**，本地词对优先），
 *   界面与学习链路不动。
 *
 * 顺序＝优先级：先注册的先出。当前注册四路（顺序由服务层定）：
 *
 * 1. [LocalSymbolSource] ——本机学到的符号（最多 2）
 * 2. [RuleSymbolSource] ——[SymbolRules] 静态先验（最多 2）
 * 3. [CharNextSource] ——单字补全（词库前缀，最多 2；只对「上一个字」生效）
 * 4. [LocalBigramSource] ——下一词（最多 3）
 *
 * 结果上限仍是 [MAX_RESULTS]：所以典型是「符号 + 符号 + 一个词」，一个符号都没有时才
 * 是三个词。**符号排在最前面**是因为它是这句话的收尾——用户打完「你好」最常要的是「！」
 * 而不是再补一个词；而且点符号之后链就断了（服务层），不会把「！」当成上下文继续推。
 * 单字补全排在本机词对之前：冷启动就有数据，且它自己只给两条，最后一格留给本机词对。
 *
 * 开关不在这里：「联想」关掉时服务层根本不会调 [predict]，也不调 [LocalBigramStore.record]
 * ——一个开关同时管显示与学习，不留「关了还在后台学」的暗门。
 */
class PredictionEngine(
    sources: List<PredictionSource> = emptyList(),
) {
    private val sources = ArrayList<PredictionSource>(sources)

    /** 追加一路来源（幂等：同一个 id 只留第一次注册的那个） */
    fun register(source: PredictionSource) {
        if (sources.any { it.id == source.id }) return
        sources += source
    }

    /**
     * 合并后的联想候选。
     *
     * [previous] 为空 / 全空白 → 空表（没有「上一个词」就没有下一词可言）。
     * 某一路抛异常按「这一路没有候选」处理，不影响其它路（云端失败静默的落点）。
     *
     * @param limit 调用方要几条；再大也只给 [MAX_RESULTS] 条（候选栏只有一行）
     */
    fun predict(
        previous: String?,
        limit: Int = MAX_RESULTS,
    ): List<String> {
        val prev = previous?.trim().orEmpty()
        if (prev.isEmpty() || limit <= 0) return emptyList()
        val cap = minOf(limit, MAX_RESULTS)
        val out = ArrayList<String>(cap)
        val seen = HashSet<String>(cap * 2)
        for (source in sources) {
            if (out.size >= cap) break
            // 每路都按**总数**要，而不是按「还差几条」要：后一路的头一条可能正好被前一路
            // 占掉了，按差额要会让它把真正的第二条也一起吞掉（去重后少一条）。
            val batch =
                runCatching { source.predict(prev, cap) }
                    .getOrDefault(emptyList())
            for (word in batch) {
                if (out.size >= cap) break
                val text = word.trim()
                if (text.isEmpty()) continue
                if (seen.add(text)) out += text
            }
        }
        return out
    }

    /** 当前注册了哪几路（诊断 / 日后设置页展示用） */
    val sourceIds: List<String> get() = sources.map { it.id }

    companion object {
        /** 候选栏最多放几条联想：再多就把引擎候选的位置挤没了 */
        const val MAX_RESULTS = 3
    }
}
