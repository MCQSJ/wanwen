/*
 * SPDX-FileCopyrightText: 2026 Wanwen IME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.wanwen.predict

import java.io.BufferedReader
import java.io.InputStream
import java.io.InputStreamReader
import java.util.concurrent.atomic.AtomicReference

/**
 * 通用高频词 Edit-1 错拼兜底召回器（纯 Kotlin，零 Android 依赖）。
 *
 * 设计红线（来自 3,000 题 RSI 双态压测 + 500 题 `typo_single` 实验）：
 * - 绝不替代合法全拼或纯简拼（`wdsj`/`zg`）的首位候选；
 * - 仅在疑似单键误触态触发，结果只放入次位「纠错」槽（不抢空格盲打确定性）；
 * - 覆盖 4 类物理误触：QWERTY 邻键替换、相邻字母换位、叠键多按折叠、漏打相邻重复字母。
 */
class TypoFallbackEngine {
    data class WordEntry(
        val word: String,
        val weight: Int,
    )

    private class Index(
        val byPinyin: Map<String, List<WordEntry>>,
        val wordWeight: Map<String, Int>,
    )

    private val indexRef = AtomicReference<Index?>(null)

    val isLoaded: Boolean get() = indexRef.get() != null

    /** 从 TSV 流（`word\tjoinedPinyin\tweight`）构建只读内存索引；线程安全原子切换。 */
    fun loadFromStream(input: InputStream): Int {
        val byPy = HashMap<String, MutableList<WordEntry>>(32768)
        val wordWt = HashMap<String, Int>(32768)
        BufferedReader(InputStreamReader(input, Charsets.UTF_8)).use { br ->
            while (true) {
                val line = br.readLine() ?: break
                if (line.isEmpty()) continue
                val t1 = line.indexOf('\t')
                if (t1 <= 0) continue
                val t2 = line.indexOf('\t', t1 + 1)
                if (t2 <= t1 + 1) continue
                val word = line.substring(0, t1)
                val py = line.substring(t1 + 1, t2)
                val wt = line.substring(t2 + 1).trim().toIntOrNull() ?: continue
                if (wt <= 0 || word.isEmpty() || py.isEmpty()) continue
                val list = byPy.getOrPut(py) { ArrayList(3) }
                if (list.size < MAX_WORDS_PER_PINYIN) {
                    list.add(WordEntry(word, wt))
                }
                val prev = wordWt[word]
                if (prev == null || wt > prev) wordWt[word] = wt
            }
        }
        indexRef.set(Index(byPy, wordWt))
        return wordWt.size
    }

    /** 仅用于单测直接装载轻量词表。 */
    internal fun loadEntries(entries: List<Pair<String, Pair<String, Int>>>) {
        val byPy = HashMap<String, MutableList<WordEntry>>()
        val wordWt = HashMap<String, Int>()
        for ((word, pyWt) in entries) {
            val (py, wt) = pyWt
            val list = byPy.getOrPut(py) { ArrayList(3) }
            if (list.size < MAX_WORDS_PER_PINYIN) list.add(WordEntry(word, wt))
            val prev = wordWt[word]
            if (prev == null || wt > prev) wordWt[word] = wt
        }
        for (list in byPy.values) list.sortByDescending { it.weight }
        indexRef.set(Index(byPy, wordWt))
    }

    /**
     * 在疑似单键误触态下召回 Edit-1 高频纠错词（按词库权重降序，跳过原首选与降权词）。
     */
    fun suggest(
        rawPinyin: String,
        preedit: String,
        topText: String,
        skipWords: Set<String> = emptySet(),
        demotedWords: Set<String> = emptySet(),
        maxCount: Int = 1,
    ): List<String> {
        val idx = indexRef.get() ?: return emptyList()
        if (maxCount <= 0) return emptyList()
        val raw = rawPinyin.lowercase()
        if (!isSuspiciousTypo(raw, preedit, topText, idx)) return emptyList()

        val candidates = HashMap<String, Int>(8)
        val edits = generateEdit1(raw)
        for (py in edits) {
            val entries = idx.byPinyin[py] ?: continue
            for (e in entries) {
                if (e.word == topText || e.word in skipWords || e.word in demotedWords) continue
                val prev = candidates[e.word]
                if (prev == null || e.weight > prev) candidates[e.word] = e.weight
            }
        }
        if (candidates.isEmpty()) return emptyList()
        // 非切分异常（Trigger B：仅凭「未命中高频词」）时提高最小权重门槛，进一步压低正常词误触
        val minWt = if (hasBrokenSegment(preedit)) 0 else TRIGGER_B_MIN_CAND_WEIGHT
        return candidates.entries
            .filter { it.value >= minWt }
            .sortedByDescending { it.value }
            .take(maxCount)
            .map { it.key }
    }

    private fun isSuspiciousTypo(
        raw: String,
        preedit: String,
        topText: String,
        idx: Index,
    ): Boolean {
        if (raw.length < MIN_INPUT_LEN || !isAsciiLower(raw)) return false
        // 精确命中高频词库键 -> 绝不当作错拼
        if (raw in idx.byPinyin) return false
        val parts = splitSegments(preedit)
        if (parts.isEmpty()) return false
        // 纯简拼（如 wdsj / zg）绝不触发
        if (parts.all { it.length == 1 }) return false
        // Trigger A：存在非法音节或非末尾的孤立单字母（如 rencqi / biyheou / xheng / fong）
        if (hasBrokenSegment(parts)) return true
        // Trigger B：全音节但首位候选不在高频词表中（如 hanjiu -> 酣酒 / funu -> 附怒）
        return parts.all { it.length >= 2 } && (topText !in idx.wordWeight)
    }

    companion object {
        const val ASSET_PATH = "shared/predict/typo-highfreq.tsv"
        private const val MIN_INPUT_LEN = 4
        private const val MAX_WORDS_PER_PINYIN = 3
        private const val TRIGGER_B_MIN_CAND_WEIGHT = 3000

        /** 判断 RIME 切分与候选列表是否适合开启「V3 均分防过切」（仅限切分异常且候选长短不一） */
        fun isTypoNormEligible(
            rawPinyin: String,
            preedit: String,
            topText: String,
            candidates: List<String>,
        ): Boolean {
            val raw = rawPinyin.lowercase()
            if (raw.length < MIN_INPUT_LEN || !isAsciiLower(raw)) return false
            val parts = splitSegments(preedit)
            if (parts.isEmpty() || parts.all { it.length == 1 }) return false
            if (!hasBrokenSegment(parts)) return false
            return candidates.any { it.isNotEmpty() && it.length != topText.length }
        }

        internal fun hasBrokenSegment(preedit: String): Boolean = hasBrokenSegment(splitSegments(preedit))

        private fun hasBrokenSegment(parts: List<String>): Boolean {
            if (parts.isEmpty()) return false
            val lastIdx = parts.lastIndex
            for (i in parts.indices) {
                val seg = parts[i]
                if (seg.length == 1 && i < lastIdx) return true
                if (seg.length >= 2 && seg !in VALID_SYLLABLES) return true
            }
            return false
        }

        private fun splitSegments(preedit: String): List<String> {
            if (preedit.isEmpty()) return emptyList()
            val out = ArrayList<String>(6)
            var start = 0
            for (i in preedit.indices) {
                val c = preedit[i]
                if (c == ' ' || c == '\'' || c == '\u00A0') {
                    if (i > start) out.add(preedit.substring(start, i).lowercase())
                    start = i + 1
                }
            }
            if (start < preedit.length) out.add(preedit.substring(start).lowercase())
            return out
        }

        private fun isAsciiLower(s: String): Boolean = s.all { it in 'a'..'z' }

        internal fun generateEdit1(raw: String): HashSet<String> {
            val out = HashSet<String>(raw.length * 6)
            val n = raw.length
            // 1. QWERTY 邻键替换
            for (i in 0 until n) {
                val nb = QWERTY_NEIGHBORS[raw[i]] ?: continue
                for (j in nb.indices) {
                    out.add(raw.substring(0, i) + nb[j] + raw.substring(i + 1))
                }
            }
            // 2. 相邻字母换位 + 3. 叠键多按折叠
            for (i in 0 until n - 1) {
                val a = raw[i]
                val b = raw[i + 1]
                if (a != b) {
                    out.add(raw.substring(0, i) + b + a + raw.substring(i + 2))
                } else {
                    out.add(raw.substring(0, i) + raw.substring(i + 1))
                }
            }
            // 4. 漏打相邻重复字母
            for (i in 0 until n) {
                out.add(raw.substring(0, i) + raw[i] + raw.substring(i))
            }
            out.remove(raw)
            return out
        }

        private val QWERTY_NEIGHBORS: Map<Char, String> =
            mapOf(
                'q' to "wa", 'w' to "qase", 'e' to "wsdr", 'r' to "edft", 't' to "rfgy",
                'y' to "tghu", 'u' to "yhji", 'i' to "ujko", 'o' to "iklp", 'p' to "ol",
                'a' to "qwsz", 's' to "awedxz", 'd' to "serfcx", 'f' to "drtgvc", 'g' to "ftyhbv",
                'h' to "gyujnb", 'j' to "huikmn", 'k' to "jiolm", 'l' to "kop",
                'z' to "asx", 'x' to "zsdc", 'c' to "xdfv", 'v' to "cfgb", 'b' to "vghn",
                'n' to "bhjm", 'm' to "njk",
            )

        // 严格提取自 rime_mint.chars.dict.yaml 的 410 个标准普通话音节
        private val VALID_SYLLABLES: Set<String> =
            hashSetOf(
                "a", "ai", "an", "ang", "ao", "ba", "bai", "ban", "bang", "bao", "bei", "ben", "beng", "bi", "bian", "biao", "bie", "bin", "bing", "bo",
                "bu", "ca", "cai", "can", "cang", "cao", "ce", "cen", "ceng", "cha", "chai", "chan", "chang", "chao", "che", "chen", "cheng", "chi", "chong", "chou",
                "chu", "chua", "chuai", "chuan", "chuang", "chui", "chun", "chuo", "ci", "cong", "cou", "cu", "cuan", "cui", "cun", "cuo", "da", "dai", "dan", "dang",
                "dao", "de", "dei", "den", "deng", "di", "dia", "dian", "diao", "die", "ding", "diu", "dong", "dou", "du", "duan", "dui", "dun", "duo", "e",
                "ei", "en", "eng", "er", "fa", "fan", "fang", "fei", "fen", "feng", "fo", "fou", "fu", "ga", "gai", "gan", "gang", "gao", "ge", "gei",
                "gen", "geng", "gong", "gou", "gu", "gua", "guai", "guan", "guang", "gui", "gun", "guo", "ha", "hai", "han", "hang", "hao", "he", "hei", "hen",
                "heng", "hong", "hou", "hu", "hua", "huai", "huan", "huang", "hui", "hun", "huo", "ji", "jia", "jian", "jiang", "jiao", "jie", "jin", "jing", "jiong",
                "jiu", "ju", "juan", "jue", "jun", "ka", "kai", "kan", "kang", "kao", "ke", "kei", "ken", "keng", "kong", "kou", "ku", "kua", "kuai", "kuan",
                "kuang", "kui", "kun", "kuo", "la", "lai", "lan", "lang", "lao", "le", "lei", "leng", "li", "lia", "lian", "liang", "liao", "lie", "lin", "ling",
                "liu", "lo", "long", "lou", "lu", "luan", "lun", "luo", "lv", "lve", "ma", "mai", "man", "mang", "mao", "me", "mei", "men", "meng", "mi",
                "mian", "miao", "mie", "min", "ming", "miu", "mo", "mou", "mu", "na", "nai", "nan", "nang", "nao", "ne", "nei", "nen", "neng", "ni", "nian",
                "niang", "niao", "nie", "nin", "ning", "niu", "nong", "nou", "nu", "nuan", "nuo", "nv", "nve", "o", "ou", "pa", "pai", "pan", "pang", "pao",
                "pei", "pen", "peng", "pi", "pian", "piao", "pie", "pin", "ping", "po", "pou", "pu", "qi", "qia", "qian", "qiang", "qiao", "qie", "qin", "qing",
                "qiong", "qiu", "qu", "quan", "que", "qun", "ran", "rang", "rao", "re", "ren", "reng", "ri", "rong", "rou", "ru", "rua", "ruan", "rui", "run",
                "ruo", "sa", "sai", "san", "sang", "sao", "se", "sen", "seng", "sha", "shai", "shan", "shang", "shao", "she", "shei", "shen", "sheng", "shi", "shou",
                "shu", "shua", "shuai", "shuan", "shuang", "shui", "shun", "shuo", "si", "song", "sou", "su", "suan", "sui", "sun", "suo", "ta", "tai", "tan", "tang",
                "tao", "te", "tei", "teng", "ti", "tian", "tiao", "tie", "ting", "tong", "tou", "tu", "tuan", "tui", "tun", "tuo", "wa", "wai", "wan", "wang",
                "wei", "wen", "weng", "wo", "wu", "xi", "xia", "xian", "xiang", "xiao", "xie", "xin", "xing", "xiong", "xiu", "xu", "xuan", "xue", "xun", "ya",
                "yan", "yang", "yao", "ye", "yi", "yin", "ying", "yo", "yong", "you", "yu", "yuan", "yue", "yun", "za", "zai", "zan", "zang", "zao", "ze",
                "zei", "zen", "zeng", "zha", "zhai", "zhan", "zhang", "zhao", "zhe", "zhen", "zheng", "zhi", "zhong", "zhou", "zhu", "zhua", "zhuai", "zhuan", "zhuang", "zhui",
                "zhun", "zhuo", "zi", "zong", "zou", "zu", "zuan", "zui", "zun", "zuo",
            )
    }
}
