/*
 * SPDX-FileCopyrightText: 2026 Wanwen IME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.wanwen.predict

/**
 * 联想链：**哪些字已经上屏**（决定候选栏该推什么），以及它什么时候作废。
 *
 * 为什么单独抽出来：
 * 1. 它有两个写者（上屏学习 vs 退格删除），原先散在服务层的两个字段里，
 *    退格只删编辑框、不删链 ⇒ 删完字候选栏还挂着「上一个词」的联想（T-213 实测）；
 * 2. 退格是**异步**的：按键发出后引擎才回组合串。所以要区分「组合中退格，等组合排空」
 *    与「无组合退格，删的是已上屏的字」——这条时序纯逻辑，必须能单测。
 *
 * 纯 Kotlin，不依赖 Android；服务层只做「什么时候调哪个方法」。
 */
class PredictionChain {
    private val recent = ArrayDeque<String>()

    /** 最近一次上屏的纯中文词；null = 链是空的（联想应该闭嘴） */
    var last: String? = null
        private set

    /** 组合中按了退格：等组合排空后要清链（引擎回包是异步的） */
    private var drainPending = false

    /** 上屏一个纯中文词：它成为新的「上一个词」，最多留 3 个 */
    fun push(word: String) {
        val value = word.trim()
        if (value.isEmpty()) return
        // 新词已上屏，此前组合中退格留下的待排空标记一律失效
        drainPending = false
        // 连续上屏同一个词不重复记：上下文里只需要一个「你好」
        if (value == last) return
        last = value
        recent.addLast(value)
        while (recent.size > MAX_WORDS) recent.removeFirst()
    }

    /** 链作废：符号收尾 / ASCII / 换输入框 / 清空编辑框 */
    fun clear() {
        last = null
        recent.clear()
        drainPending = false
    }

    /**
     * 撤回最近上屏的一词（例如刚点错联想词后立即退格）：弹出末尾并恢复前一个词作为新的 `last`。
     *
     * @return 被撤回的词，链空时返回 null
     */
    fun popLast(): String? {
        if (recent.isEmpty()) return null
        val removed = recent.removeLast()
        last = recent.lastOrNull()
        drainPending = false
        return removed
    }

    /**
     * 从输入框光标前已有正文补种联想上下文（仅在链空且非退格排空态时生效）。
     *
     * 提取末尾连续汉字（最多 4 字，超过则取末 2 字供 bigram / backoff 命中），
     * 遇到标点、空白、字母或数字直接视作无延续上下文，避免把上一句尾字误接进来。
     */
    fun seedFromEditor(textBeforeCursor: String?): Boolean {
        if (last != null || drainPending) return false
        val raw = textBeforeCursor ?: return false
        if (raw.isEmpty()) return false
        var cut = raw.length
        var hanCount = 0
        while (cut > 0 && hanCount < MAX_SEED_CHARS) {
            val cp = Character.codePointBefore(raw, cut)
            if (!ChineseWord.isHan(cp)) break
            cut -= Character.charCount(cp)
            hanCount++
        }
        if (hanCount == 0) return false
        val tail = raw.substring(cut)
        val seed =
            if (hanCount <= 2) {
                tail
            } else {
                // 长正文末尾取 2 字作为稳妥种子（若整句恰好 3–4 字如「今天天气」，由 source 的 suffix backoff 也能兜底）
                var end = tail.length
                repeat(2) { if (end > 0) end = tail.offsetByCodePoints(end, -1) }
                tail.substring(end)
            }
        push(seed)
        return true
    }

    /** 最近 3 个词，最旧在前（给三元组 / 云端来源留位置） */
    fun history(): List<String> = recent.toList()

    /** 现成的联想上下文；链空时 null（调用方据此不给候选） */
    fun context(): PredictionContext? {
        val previous = last ?: return null
        val all = recent.toList()
        return PredictionContext(
            lastToken = previous,
            previousTokens = if (all.size > 1) all.dropLast(1) else emptyList(),
        )
    }

    /**
     * 按了退格。返回「此刻链是否应该立刻作废」。
     *
     * - 没有组合串：退格删掉的是**已经上屏**的字 ⇒ 立刻作废（返回值 true）；
     * - 还在组合：删的是拼音，等组合排空再说（返回 false，内部记一笔）。
     */
    fun onBackspace(hasComposition: Boolean): Boolean {
        if (!hasComposition) {
            clear()
            return true
        }
        drainPending = true
        return false
    }

    /**
     * 引擎回报的组合串。返回 true = 这次是「组合中退格把拼音删空了」，链应当作废。
     *
     * 组合仍然非空时取消待办：用户只是删了一个字母，还在打同一个词。
     */
    fun onComposition(preedit: String): Boolean {
        if (preedit.isNotEmpty()) {
            drainPending = false
            return false
        }
        if (!drainPending) return false
        clear()
        return true
    }

    /** 诊断用：链里有什么（不写正文，只写长度与数量） */
    fun describe(): String = "words=${recent.size} hasLast=${last != null}"

    private companion object {
        /** 与旧实现一致：只留最近 3 个词，再多也对本地来源没用 */
        const val MAX_WORDS = 3

        /** 从光标前正文补种时最多回看几个连续汉字 */
        const val MAX_SEED_CHARS = 4
    }
}

/**
 * 刚上屏多字词的「一次退格整词撤回」守门（纯 Kotlin，可单测）。
 *
 * 场景：用户刚点错一条多字候选或联想词（≥2 字）上屏，紧接着在 [UNDO_WINDOW_MS] 内按退格，
 * 且光标前文本与刚上屏的词逐字一致 → 一键整词撤回，省去逐字猛删；
 * 任何其他按键、超窗或光标移走立刻失效，绝不误删用户原有正文。
 */
class CommitUndoGuard(
    private val windowMs: Long = UNDO_WINDOW_MS,
) {
    private var lastWord: String? = null
    private var committedAtMs: Long = 0L

    fun record(
        word: String,
        nowMs: Long,
    ) {
        if (word.codePointCount(0, word.length) >= 2) {
            lastWord = word
            committedAtMs = nowMs
        } else {
            clear()
        }
    }

    fun clear() {
        lastWord = null
        committedAtMs = 0L
    }

    /**
     * 尝试消费本次可撤回词：满足时间窗且光标前正文恰好以该词结尾才返回它并清空（一次性）。
     */
    fun consumeIfValid(
        nowMs: Long,
        textBeforeCursor: String?,
    ): String? {
        val word = lastWord ?: return null
        clear()
        if (nowMs - committedAtMs !in 0L..windowMs) return null
        if (textBeforeCursor == null || !textBeforeCursor.endsWith(word)) return null
        return word
    }

    companion object {
        const val UNDO_WINDOW_MS = 2_500L
    }
}
