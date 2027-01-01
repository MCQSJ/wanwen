/*
 * SPDX-FileCopyrightText: 2026 Wanwen IME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.wanwen.predict

import com.osfans.trime.wanwen.WanwenSpec

/**
 * 英文 Bigram / Trigram 字母转移偏置（纯 Kotlin、零外部依赖）。
 *
 * 输出 26 个字母的 dp 偏置，与 [PinyinBiasCalculator] 共用 `DynamicHitResolver` 与
 * [WanwenSpec] 的幅值上限：高频后继给满偏置，中频后继给折扣正偏置，其余 −0.5dp。
 * 空词 / 没有任何表信号时返回全 0（不猜）。
 *
 * 只看当前正在拼写的英文词尾（最多 24 个字母）；空格 / 标点 / 非字母自动截断。
 * 结果按归一化词尾缓存：同一前缀返回同一个只读数组实例。
 */
class EnglishBiasCalculator(
    private val positiveDp: Float = WanwenSpec.TOUCH_BIAS_POS_DP,
    private val extendDp: Float = WanwenSpec.TOUCH_BIAS_EXTEND_DP,
    private val negativeDp: Float = WanwenSpec.TOUCH_BIAS_NEG_DP,
) {
    private var cachedSource: String? = null
    private var cached: FloatArray = NONE

    /** 英文词前缀 → 26 个字母偏置（dp）；返回共享只读数组，调用方不得原地修改 */
    fun computeBias(wordPrefix: String): FloatArray {
        val tail = tailLetters(wordPrefix)
        if (tail == cachedSource) return cached
        cachedSource = tail
        cached = compute(tail)
        return cached
    }

    private fun compute(tail: String): FloatArray {
        if (tail.isEmpty()) return NONE
        val bi = BIGRAM[tail.last()] ?: ""
        val tri = if (tail.length >= 2) TRIGRAM[tail.substring(tail.length - 2)] ?: "" else ""
        if (bi.isEmpty() && tri.isEmpty()) return NONE
        val enter = FloatArray(LETTERS)
        val bigramOrder = if (bi.isEmpty()) null else bi
        val trigramOrder = if (tri.isEmpty()) null else tri
        for (index in 0 until LETTERS) {
            val letter = 'a' + index
            var score = 0f
            var isTopTrigram = false
            if (trigramOrder != null) {
                val pos = trigramOrder.indexOf(letter)
                if (pos >= 0) {
                    score += trigramWeight(pos)
                    if (pos == 0) isTopTrigram = true
                }
            }
            if (bigramOrder != null) {
                val pos = bigramOrder.indexOf(letter)
                if (pos >= 0) score += bigramWeight(pos)
            }
            enter[index] =
                when {
                    isTopTrigram -> positiveDp
                    score >= 3.0f -> positiveDp
                    score >= 1.8f -> positiveDp * SECONDARY_SCALE
                    score > 0f -> extendDp
                    else -> negativeDp
                }
        }
        return enter
    }

    private fun bigramWeight(pos: Int): Float =
        when (pos) {
            0 -> 3.0f
            1 -> 2.2f
            2 -> 1.8f
            3 -> 1.4f
            4 -> 1.0f
            else -> if (pos <= 6) 0.6f else 0.3f
        }

    private fun trigramWeight(pos: Int): Float =
        when (pos) {
            0 -> 3.0f
            1 -> 2.0f
            2 -> 1.5f
            3 -> 1.1f
            else -> if (pos <= 6) 0.8f else 0.4f
        }

    /** 末尾连续英文字母（a–z，忽略大小写），最多保留 24 个 */
    private fun tailLetters(text: String): String {
        var start = text.length
        while (start > 0) {
            val c = text[start - 1]
            if (c in 'a'..'z' || c in 'A'..'Z') start-- else break
        }
        if (start == text.length) return ""
        val cut = maxOf(start, text.length - MAX_TAIL_LETTERS)
        val out = StringBuilder(text.length - cut)
        for (i in cut until text.length) {
            val c = text[i]
            out.append(if (c in 'A'..'Z') (c.code + 32).toChar() else c)
        }
        return out.toString()
    }

    companion object {
        const val LETTERS = 26
        const val MAX_TAIL_LETTERS = 24
        private const val SECONDARY_SCALE = 0.65f

        /** 无信号时返回的共享全 0（只读） */
        val NONE: FloatArray = FloatArray(LETTERS)

        /** 高频英文 Bigram：按字母排序后的常见后继（字符串顺序 = 频率从高到低） */
        private val BIGRAM: Map<Char, String> =
            mapOf(
                'a' to "ntrslcbmdwgfipyovhkeu",
                'b' to "elioauryt",
                'c' to "hoaerlituyk",
                'd' to "eioaurysl",
                'e' to "rnstdalcwvxopmifygb",
                'f' to "oiaruelty",
                'g' to "heioarulnstyw",
                'h' to "eaioutrndlmsypwg",
                'i' to "ntsrclomdveagpzb",
                'j' to "uoeair",
                'k' to "eisanoluryw",
                'l' to "eioayulstdckmnp",
                'm' to "eaioiupsytbrnl",
                'n' to "gtdeisoacruylkmph",
                'o' to "nrftuwelidmpcasvkg",
                'p' to "reaioluhsty",
                'q' to "u",
                'r' to "eaiotsncdlumkpgfy",
                's' to "theaoiurclpmndygwkv",
                't' to "heioarusyclpnmgwfb",
                'u' to "rnstlpcaigoe",
                'v' to "eiaoruy",
                'w' to "aoiehrnsytl",
                'x' to "ptieaocu",
                'y' to "oeaiutrlndcmpgw",
                'z' to "eiaoyurhl",
            )

        /** 常用英文 Trigram 后继（按频率从高到低） */
        private val TRIGRAM: Map<String, String> =
            mapOf(
                "th" to "eairouyhl",
                "he" to "nrteialsw",
                "in" to "gtcdefkhsoprw",
                "er" to "eaisvotmy",
                "an" to "dctgksynlpr",
                "re" to "aedisltfcop",
                "on" to "esitcadlgy",
                "at" to "ieaohrstw",
                "st" to "eairhouw",
                "en" to "tcdsger",
                "nd" to "eaius",
                "or" to "ektdmcnl",
                "te" to "rdsmneic",
                "es" to "tsupe",
                "ti" to "oancelms",
                "is" to "tichsaeoulm",
                "ar" to "etidynsrl",
                "al" to "lesoiart",
                "le" to "asstcdvmn",
                "ng" to "tishlufe",
                "to" to "opnwrmub",
                "se" to "eraslvni",
                "ha" to "stednvpit",
                "ou" to "trnclsqb",
                "it" to "eihsyaon",
                "as" to "shteiun",
                "hi" to "snchmae",
                "sh" to "eioaupr",
                "ch" to "eaoitrs",
                "wh" to "eioato",
                "qu" to "iaeoy",
                "co" to "nmuwelda",
                "de" to "rslptvai",
                "di" to "snteocgf",
                "do" to "wniues",
                "fa" to "clsntire",
                "fi" to "rgvlned",
                "fo" to "rnuclto",
                "fr" to "oeaie",
                "go" to "ovtdui",
                "li" to "ntksvceag",
                "lo" to "nwavtse",
                "ma" to "nkrtyigel",
                "mi" to "sentdlcgr",
                "mo" to "srnwutd",
                "na" to "tlmnsrcd",
                "ne" to "wtrcsdfx",
                "no" to "trwvupq",
                "pa" to "rsstdnti",
                "pe" to "rconatdi",
                "pl" to "aeioy",
                "po" to "sntwrui",
                "pr" to "oeaie",
                "ra" to "tlnndcre",
                "ri" to "ngecvsad",
                "ro" to "upwntmbs",
                "sc" to "hoaeitru",
                "si" to "tngdcemvo",
                "so" to "mntlufic",
                "sp" to "elaoeir",
                "su" to "bcsprtned",
                "ta" to "kntilbwsc",
                "tr" to "aeiuwoy",
                "un" to "dsteicw",
                "ut" to "eiatho",
                "ve" to "rntsidlcy",
                "wa" to "stnylrde",
                "wi" to "tndslcge",
            )
    }
}
