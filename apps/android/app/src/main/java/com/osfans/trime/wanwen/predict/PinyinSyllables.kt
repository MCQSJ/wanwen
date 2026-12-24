/*
 * SPDX-FileCopyrightText: 2026 Wanwen IME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.wanwen.predict

/**
 * 普通话音节表（去声调、小写、`ü` 记为 `v`，与引擎的按键一致）。
 *
 * 表不是手写的：从项目自带词库 `assets/shared/dicts/rime_mint.chars.dict.yaml` 的
 * **单字注音**里去声调提取（418 条），再按 `[a-z]+` 过滤——也就是「这套输入法自己认的
 * 音节」，不是外部抄来的一份清单。方言 / 拟声音节（`biang` / `fiao` / `dia` / `rua` 等）
 * 也在这张表里：它们确实能打出来，漏掉只会让偏置在该有的地方失效。
 *
 * 用法只有两个：[isPrefix]（这段字母还能不能继续往下打）与 [nextLetters]
 * （能接哪些字母）。数据在类加载时建一次前缀表，之后每帧只查哈希。
 */
object PinyinSyllables {
    /** 全部合法音节（418 条，升序） */
    val ALL: List<String>

    /** 全部合法音节（查表用） */
    private val syllables: Set<String>

    /** 全部合法前缀（含完整音节本身） */
    private val prefixes: Set<String>

    /** 前缀 → 合法后继字母（升序拼接；没有后继就不在这张表里） */
    private val next: Map<String, String>

    /**
     * 能起一个新音节的**首字母**（23 个：`i` / `u` / `v` 不能起音节，`yi` / `wu` / `yu` 才算）。
     *
     * 空串和「完整音节已经打完」这两种情况下，下一键就是在起新音节，用它判「合法 / 不可能」。
     */
    val START_LETTERS: Set<Char>

    private const val RAW =
        "a ai an ang ao ba bai ban bang bao bei ben beng bi bian biang biao bie bin bing bo bu ca cai can cang cao ce " +
            "cei cen ceng cha chai chan chang chao che chen cheng chi chong chou chu chua chuai chuan chuang chui chun " +
            "chuo ci cong cou cu cuan cui cun cuo da dai dan dang dao de dei den deng di dia dian diao die ding diu dong " +
            "dou du duan dui dun duo e ei en eng er fa fan fang fei fen feng fiao fo fou fu ga gai gan gang gao ge gei " +
            "gen geng gong gou gu gua guai guan guang gui gun guo ha hai han hang hao he hei hen heng hong hou hu hua " +
            "huai huan huang hui hun huo ji jia jian jiang jiao jie jin jing jiong jiu ju juan jue jun ka kai kan kang " +
            "kao ke kei ken keng kong kou ku kua kuai kuan kuang kui kun kuo la lai lan lang lao le lei leng li lia lian " +
            "liang liao lie lin ling liu lo long lou lu luan lun luo lv lve m ma mai man mang mao me mei men meng mi mian " +
            "miao mie min ming miu mo mou mu n na nai nan nang nao ne nei nen neng ng ni nian niang niao nie nin ning niu " +
            "nong nou nu nuan nun nuo nv nve o ou pa pai pan pang pao pei pen peng pi pian piao pie pin ping po pou pu qi " +
            "qia qian qiang qiao qie qin qing qiong qiu qu quan que qun ran rang rao re ren reng ri rong rou ru rua ruan " +
            "rui run ruo sa sai san sang sao se sen seng sha shai shan shang shao she shei shen sheng shi shou shu shua " +
            "shuai shuan shuang shui shun shuo si song sou su suan sui sun suo ta tai tan tang tao te tei teng ti tian " +
            "tiao tie ting tong tou tu tuan tui tun tuo wa wai wan wang wei wen weng wo wu xi xia xian xiang xiao xie xin " +
            "xing xiong xiu xu xuan xue xun ya yan yang yao ye yi yin ying yo yong you yu yuan yue yun za zai zan zang " +
            "zao ze zei zen zeng zha zhai zhan zhang zhao zhe zhei zhen zheng zhi zhong zhou zhu zhua zhuai zhuan zhuang " +
            "zhui zhun zhuo zi zong zou zu zuan zui zun zuo"

    init {
        val all = RAW.split(' ').filter { it.isNotEmpty() }
        ALL = all
        syllables = HashSet(all)
        val prefixSet = HashSet<String>(all.size * 5)
        val nextMap = HashMap<String, MutableSet<Char>>(all.size * 2)
        for (syllable in all) {
            for (i in 1..syllable.length) prefixSet += syllable.substring(0, i)
            for (i in 0 until syllable.length - 1) {
                val prefix = syllable.substring(0, i + 1)
                nextMap.getOrPut(prefix) { HashSet(4) } += syllable[i + 1]
            }
        }
        prefixes = prefixSet
        next = nextMap.mapValues { (_, set) -> set.sorted().joinToString("") }
        START_LETTERS = all.mapTo(HashSet(all.size)) { it[0] }
    }

    /** 是不是一个完整的合法音节 */
    fun isSyllable(text: String): Boolean = text in syllables

    /** 这段字母是不是某个合法音节的前缀（完整音节也算） */
    fun isPrefix(text: String): Boolean = text.isNotEmpty() && text in prefixes

    /** 能接在这个前缀后面的字母（升序；空串 = 接不下去了 / 不是前缀） */
    fun nextLetters(prefix: String): String = next[prefix] ?: ""

    /** 这个字母能不能起一个新音节（空串 / 完整音节之后的「下一键」判据） */
    fun canStart(letter: Char): Boolean = letter in START_LETTERS
}
