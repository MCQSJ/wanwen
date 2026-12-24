/*
 * SPDX-FileCopyrightText: 2026 Wanwen IME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.wanwen.predict

/**
 * 九键（T9）数字串 → 全拼音节串的第一版解码器。
 *
 * 约束：
 * - 2–9 按传统九宫格映射，`v`（ü）落在 8 键；
 * - 只用 [PinyinSyllables.ALL] 里的合法音节，按项目自带 `rime_mint.chars.dict.yaml` 的单字权重
 *   做动态规划选一条最可能的切分（不是把数字直接塞进 Rime）；
 * - 1 作为手动分词符（输出 `'`）；0 不作拼音输入。
 *
 * 这是 9 键的第一步：先保证「数字串能变成可上屏的拼音」，候选与歧义选择后续再接 UI。
 */
object T9Pinyin {
    private val DIGIT: Map<Char, Char> =
        buildMap {
            "abc".forEach { this[it] = '2' }
            "def".forEach { this[it] = '3' }
            "ghi".forEach { this[it] = '4' }
            "jkl".forEach { this[it] = '5' }
            "mno".forEach { this[it] = '6' }
            "pqrs".forEach { this[it] = '7' }
            "tuv".forEach { this[it] = '8' }
            "wxyz".forEach { this[it] = '9' }
            this['v'] = '8'
        }

    /** 单字权重来自 `rime_mint.chars.dict.yaml` 的同音节单字权重之和（只用于排序） */
    private val WEIGHTS: Map<String, Long> by lazy {
        WEIGHT_DATA.split(',').mapNotNull { item ->
            val i = item.indexOf(':')
            if (i <= 0) return@mapNotNull null
            val w = item.substring(i + 1).toLongOrNull() ?: return@mapNotNull null
            item.substring(0, i) to w
        }.toMap()
    }

    private val BY_CODE: Map<String, List<String>> by lazy {
        val map = HashMap<String, MutableList<String>>()
        for (syllable in PinyinSyllables.ALL) {
            if (syllable == "n" || syllable == "m" || syllable == "ng") continue
            val code = codeOf(syllable)
            if (code.length != syllable.length) continue
            map.getOrPut(code) { ArrayList(4) } += syllable
        }
        map
    }

    /** 音节 → 数字串；出现 a–z 以外的字符返回空串 */
    fun codeOf(syllable: String): String =
        buildString(syllable.length) {
            for (c in syllable.lowercase()) {
                append(DIGIT[c] ?: return "")
            }
        }

    /**
     * 当前数字段开头可能命中的合法音节（按词频权重降序）。
     * 覆盖完整音节与未输完的前缀，例如 `64` → [ni, mi]；`426` → [hao, gao, gan, han]。
     */
    fun syllablesFor(digits: String): List<String> {
        val clean = digits.replace("'", "")
        if (clean.isEmpty()) return emptyList()
        return PinyinSyllables.ALL.asSequence()
            .filter { it != "n" && it != "m" && it != "ng" }
            .map { it to codeOf(it) }
            .filter { (_, code) -> code.isNotEmpty() && (clean.startsWith(code) || code.startsWith(clean)) }
            .sortedWith(
                compareBy<Pair<String, String>> {
                    when {
                        it.second == clean -> 0 // 完全匹配最前
                        clean.startsWith(it.second) -> 1 // 已输入段开头的完整音节（多字词）
                        else -> 2 // 尚未输完的前缀
                    }
                }
                    .thenByDescending { if (clean.startsWith(it.second) && it.second != clean) it.second.length else 0 }
                    .thenByDescending { WEIGHTS[it.first] ?: 1L }
                    .thenBy { it.first },
            )
            .map { it.first }
            .toList()
    }

    /** 锁定一个音节后：余下的数字串（partial 前缀锁定则消费完整段） */
    data class Locked(
        val syllable: String,
        val remainingDigits: String,
    )

    /**
     * 锁定 [syllable]：若数字串以它的编码开头，吃掉这段编码；若只输入了该编码的前缀，
     * 则整段数字都归这个音节（用户明确选了它）。
     */
    fun lock(
        digits: String,
        syllable: String,
    ): Locked? {
        val clean = digits.replace("'", "")
        val code = codeOf(syllable)
        if (clean.isEmpty() || code.isEmpty()) return null
        return when {
            clean.startsWith(code) -> Locked(syllable, clean.substring(code.length))
            code.startsWith(clean) -> Locked(syllable, "")
            else -> null
        }
    }

    /**
     * 把九键数字串解成拼音串；含无法切分的段返回 null。
     * 例：`64` → `ni`；`426` → `hao`；`64426` → `nihao`。
     */
    fun decode(digits: String): String? {
        if (digits.isEmpty()) return ""
        val parts = digits.split('\'')
        if (parts.any { it.isEmpty() }) return null
        val out = ArrayList<String>(parts.size)
        for (part in parts) {
            val pinyin = decodeSegment(part) ?: return null
            out += pinyin
        }
        return out.joinToString("'")
    }

    private fun decodeSegment(digits: String): String? {
        decodeComplete(digits)?.let { return it }
        // 中途输入（如 644 = nih）还没到完整音节：保留已完成的音节，
        // 尾巴取「码以它开头、权重最高」的音节前缀，先把合法的半截拼音送进 Rime。
        for (cut in digits.length - 1 downTo 0) {
            val head = if (cut == 0) "" else decodeComplete(digits.substring(0, cut)) ?: continue
            val tail = digits.substring(cut)
            val prefix = prefixOf(tail) ?: continue
            return head + prefix
        }
        return null
    }

    private fun prefixOf(digits: String): String? {
        var best: String? = null
        var bestScore = Double.NEGATIVE_INFINITY
        for (syllable in PinyinSyllables.ALL) {
            if (syllable == "n" || syllable == "m" || syllable == "ng") continue
            val code = codeOf(syllable)
            if (code.length < digits.length || !code.startsWith(digits)) continue
            val score = kotlin.math.ln(((WEIGHTS[syllable] ?: 1L) + 1).toDouble()) + 10.0 * syllable.length
            if (score > bestScore) {
                bestScore = score
                best = syllable.substring(0, digits.length)
            }
        }
        return best
    }

    private fun decodeComplete(digits: String): String? {
        val n = digits.length
        val scores = DoubleArray(n + 1) { Double.NEGATIVE_INFINITY }
        val paths = arrayOfNulls<String>(n + 1)
        scores[0] = 0.0
        paths[0] = ""
        for (i in 1..n) {
            for (len in 1..minOf(6, i)) {
                val start = i - len
                if (scores[start] == Double.NEGATIVE_INFINITY) continue
                val candidates = BY_CODE[digits.substring(start, i)] ?: continue
                for (syllable in candidates) {
                    val w = WEIGHTS[syllable] ?: 1L
                    // 长音节优先：T9 数字串本身丢掉了字母信息，切得越碎歧义越大
                    val score = scores[start] + kotlin.math.ln((w + 1).toDouble()) + 10.0 * syllable.length - 16.0
                    if (score > scores[i]) {
                        scores[i] = score
                        paths[i] = paths[start] + syllable
                    }
                }
            }
        }
        return paths[n]
    }

    private const val WEIGHT_DATA =
            "de:57834768,zai:14861018,he:6714001,hao:6485808,le:6364560,shi:5823017,ba:3855930,wo:3178693,ta:2946513," +
            "jiu:2617626,ye:2326897,dui:2210676,you:2170622,wei:2164515,yu:1988935,dan:1942632,er:1789934,zhong:1746278," +
            "ren:1725052,nian:1683494,ni:1575892,cong:1476695,yi:1363567,deng:1350810,shang:1318518,qu:1297034,dou:1277603," +
            "dao:1212902,hui:1192757,zhe:1173544,li:1136449,hou:1074642,yong:1072437,bei:1063479,lai:1010382,yao:913507," +
            "na:898360,fen:881315,zuo:867018,shuo:854573,ne:830901,geng:794539,a:788027,ge:775066,da:744611,neng:736414," +
            "n:735166,yue:706265,hai:695285,huo:683058,ma:672048,gei:664820,bi:660853,qi:631078,jiang:631006,yuan:615706," +
            "bu:604065,rang:558952,kan:555492,wan:550232,dang:531649,gen:526864,xia:511383,xiang:506508,ji:493792," +
            "duo:493195,dai:491661,ng:466064,an:455070,bing:450063,dian:440608,gai:438188,gao:429202,qie:415033,xian:406855," +
            "di:405642,la:401060,jiao:400428,ban:394645,que:394634,xiao:388218,guo:387647,ri:386530,shu:379010,ke:370627," +
            "sui:367446,cai:350837,ru:346032,hen:321831,xing:319484,ci:318497,qian:312090,zhi:309299,ai:305164,mai:301999," +
            "ting:293582,mei:290121,zui:272014,ti:270685,xie:266843,lian:260882,kao:260539,men:258709,jia:253250,suo:246614," +
            "ze:242332,zi:225667,chu:218184,xin:215958,chi:205519,tian:205420,zhan:203555,hua:203241,gan:203001,wen:200158," +
            "lei:197538,fei:196543,xue:194872,zhao:194081,bian:189871,tu:188320,o:187261,fa:184333,ya:173327,cha:172739," +
            "jin:169369,qing:167418,me:166498,zhuan:165788,wu:161938,san:152920,nei:151509,yin:149891,huan:145159," +
            "zhen:144363,jian:139589,qiu:134436,ben:133765,xuan:132456,wang:131416,zhu:130115,zou:129419,wai:129273," +
            "mou:128980,mi:128863,pian:128771,fang:128434,pai:128181,bao:128180,du:127775,sha:127652,quan:127262," +
            "miao:125052,zhang:124346,liang:121114,lao:119207,shou:118649,cheng:116974,chang:116756,shei:116508,zan:115810," +
            "bai:115367,chao:114663,kai:113435,shui:112986,dei:111793,shao:111591,qiang:111377,ying:111176,si:111009," +
            "lun:109548,tong:108722,kuai:108140,gang:107756,tai:107491,che:105282,bang:104921,gong:104893,lu:103549," +
            "biao:101094,pao:98328,ming:98015,guang:97568,mao:94404,ceng:93186,shen:93091,suan:92274,nin:90774,tui:89987," +
            "guan:89616,jing:89603,zu:88771,shua:87203,chuan:86456,zong:86284,juan:85709,nan:83322,zheng:83242,dong:83033," +
            "tiao:82116,tou:82066,xi:81749,bie:80648,hun:80108,ju:78616,hei:76703,jie:76120,fan:75959,ruo:75038,liao:74705," +
            "tan:74353,chun:72494,kuan:72175,pen:71245,mian:70970,sheng:70965,tie:70751,zhou:70159,gou:69477,jun:69224," +
            "song:67523,zhuang:67300,gui:67089,zao:66646,luo:66364,yan:66202,man:65206,fu:65081,ka:64607,yang:63826," +
            "liu:63743,diao:63232,ling:62738,feng:60851,gu:60477,ha:59869,han:59197,chui:58931,yun:58795,xu:58265,pa:57432," +
            "sou:54966,ku:54309,en:53838,chong:53438,mu:53323,hu:52344,tuo:52170,rou:51261,tao:51093,shuang:51043,qun:50611," +
            "duan:50572,hong:50131,pi:49960,shan:49778,meng:49037,gua:48999,e:48318,lan:48311,tang:48114,keng:47955," +
            "bo:47460,cun:45949,qin:45807,huang:45469,ao:45422,xiu:45312,lou:42838,po:42591,lin:42517,ping:42148,niu:41993," +
            "qiao:41931,cuo:41276,long:41201,chen:41069,ding:40889,kui:40615,pei:40576,pan:40474,she:40118,chou:40047," +
            "chuang:39919,wa:39360,kou:39075,mo:39050,piao:38905,za:37552,reng:37237,su:37198,guai:36943,cao:36415," +
            "luan:36290,teng:36246,dun:36195,zha:36155,jue:36101,zhui:34914,lie:34885,pu:34654,pin:33992,xun:32769," +
            "can:32568,pang:32033,sai:31998,niao:31934,xiong:31875,re:31776,lang:31246,nong:31133,peng:30768,kang:29890," +
            "chuo:29299,hang:28641,qiong:28542,cu:28529,ran:28524,nao:28280,kong:28274,tuan:28241,kuang:28117,chan:27913," +
            "mang:27797,die:27729,cui:27625,huai:27325,nai:26961,se:26384,ou:26214,nie:26104,ce:25435,ken:24820,beng:24590," +
            "kua:24055,te:23862,zhua:23716,zuan:23416,chai:23026,min:22961,ei:22828,heng:22689,shuai:22483,zhuo:22245," +
            "zang:22104,rong:21829,cang:21743,leng:21739,zhun:21361,ning:20483,sa:20418,zei:20282,sun:20247,zhai:20182," +
            "rao:20029,sao:19717,diu:19521,ruan:18964,gun:18581,kun:18520,jiong:18230,lia:17981,mie:17706,nuo:17211," +
            "tun:17152,zeng:16358,shai:16243,qia:15781,shun:15630,ga:15161,yo:14501,rui:14494,nu:14242,sang:13526,zun:13112," +
            "bin:13039,ca:12866,cuan:12670,cou:12442,niang:12369,chuai:11920,weng:11177,zhuai:10477,pie:9615,run:9611," +
            "nuan:9227,ang:8428,kuo:8149,fo:7493,lue:7063,nen:6871,fou:6790,shuan:6421,nang:5590,sen:5036,lo:4946,nue:4818," +
            "zen:4411,pou:3120,zhei:2930,seng:2069,miu:1404,tei:1187,cen:1131,eng:1062,fiao:1016,nun:976,biang:830,dia:575," +
            "nou:478,kei:223,den:178,rua:60,chua:31,m:11,cei:0"
}
