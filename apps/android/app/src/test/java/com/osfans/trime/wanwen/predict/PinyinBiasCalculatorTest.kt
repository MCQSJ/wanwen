/*
 * SPDX-FileCopyrightText: 2026 Wanwen IME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.wanwen.predict

import com.osfans.trime.wanwen.WanwenSpec
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.shouldBe

private fun FloatArray.at(letter: Char): Float = this[letter - 'a']

private const val POS = WanwenSpec.TOUCH_BIAS_POS_DP // 1.5
private const val EXTEND = WanwenSpec.TOUCH_BIAS_EXTEND_DP // 0.8
private const val NEG = WanwenSpec.TOUCH_BIAS_NEG_DP // -0.5

class PinyinBiasCalculatorTest :
    FunSpec({

        // ---- 音节表本身 ----

        context("音节表") {
            test("规模约 400 条，全部是小写字母，无重复") {
                PinyinSyllables.ALL.size shouldBe 418
                for (syllable in PinyinSyllables.ALL) {
                    (syllable.matches(Regex("[a-z]+"))) shouldBe true
                }
                PinyinSyllables.ALL.toSet().size shouldBe PinyinSyllables.ALL.size
            }

            test("常见音节在表里，明显拼不出来的不在") {
                PinyinSyllables.isSyllable("ni") shouldBe true
                PinyinSyllables.isSyllable("hao") shouldBe true
                PinyinSyllables.isSyllable("zhuang") shouldBe true
                PinyinSyllables.isSyllable("lve") shouldBe true
                PinyinSyllables.isSyllable("nv") shouldBe true
                PinyinSyllables.isSyllable("zz") shouldBe false
                PinyinSyllables.isSyllable("vv") shouldBe false
                PinyinSyllables.isSyllable("iii") shouldBe false
            }

            test("z 的下一字母含 h / a / e / i / o / u；zh 含 a / e / i / o / u") {
                val z = PinyinSyllables.nextLetters("z")
                for (c in "haeiou") z shouldContain c.toString()
                val zh = PinyinSyllables.nextLetters("zh")
                for (c in "aeiou") zh shouldContain c.toString()
            }

            test("ni 的下一字母含 n（nin / ning）与 a / e / u；nin 才接 g") {
                val ni = PinyinSyllables.nextLetters("ni")
                for (c in "naeu") ni shouldContain c.toString()
                // nig 不是音节：g 只在 nin 之后（ning）
                (ni.contains('g')) shouldBe false
                (PinyinSyllables.nextLetters("nin").contains('g')) shouldBe true
            }

            test("首字母集合：a / b / z 能起音节，i / u / v 不能") {
                PinyinSyllables.canStart('a') shouldBe true
                PinyinSyllables.canStart('b') shouldBe true
                PinyinSyllables.canStart('z') shouldBe true
                PinyinSyllables.canStart('i') shouldBe false
                PinyinSyllables.canStart('u') shouldBe false
                PinyinSyllables.canStart('v') shouldBe false
            }
        }

        // ---- 三档偏置 ----

        context("单声母") {
            val calculator = PinyinBiasCalculator(frequencyWeighted = false)

            test("z：合法韵母 h/a/e/i/o/u 为 +1.5；能起音节的 g / b 为 0；v 为 −0.5") {
                val bias = calculator.computeBias("z")
                bias.size shouldBe 26
                for (c in "haeiou") bias.at(c) shouldBe POS
                bias.at('g') shouldBe 0f
                bias.at('b') shouldBe 0f
                bias.at('z') shouldBe 0f
                bias.at('v') shouldBe NEG
            }

            test("n / m 同属单声母档：合法韵母 +1.5，其他声母不罚") {
                val n = calculator.computeBias("n")
                for (c in "aegio u".replace(" ", "")) n.at(c) shouldBe POS
                n.at('h') shouldBe 0f
                // v 也是 n 的合法延长（nv / nve，ü 记 v）
                n.at('v') shouldBe POS

                val m = calculator.computeBias("m")
                for (c in "aeiou") m.at(c) shouldBe POS
                m.at('b') shouldBe 0f
                m.at('v') shouldBe NEG
            }

            test("zh：a/e/i/o/u 为 +1.5，h 为 −0.5（zhh 拼不出来），其他全部 −0.5") {
                val bias = calculator.computeBias("zh")
                for (c in "aeiou") bias.at(c) shouldBe POS
                bias.at('h') shouldBe NEG
                bias.at('b') shouldBe NEG
            }
        }

        context("完整音节") {
            val calculator = PinyinBiasCalculator(frequencyWeighted = false)

            test("ni：可延长 n/a/e/u 为 +0.8；能起新音节的 g / b / h 为 0；i / v 为 −0.5") {
                val bias = calculator.computeBias("ni")
                for (c in "naeu") bias.at(c) shouldBe EXTEND
                bias.at('g') shouldBe 0f
                bias.at('b') shouldBe 0f
                bias.at('h') shouldBe 0f
                bias.at('i') shouldBe NEG
                bias.at('v') shouldBe NEG
            }

            test("hao：接不下去了，能起新音节的首字母 0，i / u / v 为 −0.5") {
                val bias = calculator.computeBias("hao")
                bias.at('h') shouldBe 0f
                bias.at('b') shouldBe 0f
                bias.at('i') shouldBe NEG
                // ha + o 这条切分给 u +0.8（ou），并集取它
                bias.at('u') shouldBe EXTEND
                bias.at('v') shouldBe NEG
            }

            test("zha：可延长 i/n/o 为 +0.8；a 为 0；u / v 为 −0.5") {
                val bias = calculator.computeBias("zha")
                for (c in "ino") bias.at(c) shouldBe EXTEND
                bias.at('a') shouldBe 0f
                bias.at('u') shouldBe NEG
                bias.at('v') shouldBe NEG
            }
        }

        context("多切分并集") {
            val calculator = PinyinBiasCalculator(frequencyWeighted = false)

            test("nih 剥成 ni + h：a/e/o/u 为 +1.5（hi 不是音节），i 为 −0.5") {
                val bias = calculator.computeBias("nih")
                for (c in "aeou") bias.at(c) shouldBe POS
                bias.at('i') shouldBe NEG
                // z 能起新音节：不罚
                bias.at('z') shouldBe 0f
            }

            test("nin：最长切分给 g +0.8，ni + n 这条给 a/e/g/i/o/u +1.5，并集取 1.5") {
                val bias = calculator.computeBias("nin")
                for (c in "aegio u".replace(" ", "")) bias.at(c) shouldBe POS
                bias.at('b') shouldBe 0f
                // ni + n 这条：n 的合法延长含 v（nv / nve）
                bias.at('v') shouldBe POS
            }

            test("xian：xian / xi+an / xia+n 三条路径并集，g 取最高 +1.5") {
                val bias = calculator.computeBias("xian")
                for (c in "aegio u".replace(" ", "")) bias.at(c) shouldBe POS
                bias.at('b') shouldBe 0f
                // xia + n 这条：n 的合法延长含 v
                bias.at('v') shouldBe POS
            }

            test("fangan / pingan：两条切分都指 g，并集给 +0.8，不互相罚") {
                for (text in listOf("fangan", "pingan")) {
                    val bias = calculator.computeBias(text)
                    // fan+gan / fang+an 都给 g +0.8；还有第三条 fan+ga+n（n 是合法前缀），
                    // n 的合法延长 a/e/g/i/o/u/v 都是 +1.5 —— 并集取最高
                    bias.at('g') shouldBe POS
                    bias.at('a') shouldBe POS
                    bias.at('i') shouldBe POS
                    bias.at('v') shouldBe POS
                    bias.at('b') shouldBe 0f
                }
            }

            test("zhongg 剥成 zhong + g：a/e/o/u 为 +1.5，i / v 为 −0.5，b 为 0") {
                val bias = calculator.computeBias("zhongg")
                for (c in "aeou") bias.at(c) shouldBe POS
                bias.at('i') shouldBe NEG
                bias.at('v') shouldBe NEG
                bias.at('b') shouldBe 0f
            }
        }

        // ---- 空串 / 非法 ----

        context("空串与非法前缀") {
            val calculator = PinyinBiasCalculator(frequencyWeighted = false)

            test("空串：合法首字母 +0.7，i / u / v 为 −0.5（差值 1.2dp）") {
                val bias = calculator.computeBias("")
                bias.at('a') shouldBe WanwenSpec.TOUCH_BIAS_START_VALID_DP
                bias.at('z') shouldBe WanwenSpec.TOUCH_BIAS_START_VALID_DP
                bias.at('i') shouldBe NEG
                bias.at('u') shouldBe NEG
                bias.at('v') shouldBe NEG
                (bias.at('a') - bias.at('i')) shouldBe 1.2f
                // 全部落在现有 [-0.5, +1.5] 安全限幅内
                bias.all { it in WanwenSpec.TOUCH_BIAS_NEG_DP..WanwenSpec.TOUCH_BIAS_POS_DP } shouldBe true
            }

            test("整段没有合法切分（zzz）：全 0，不猜") {
                calculator.computeBias("zzz").all { it == 0f } shouldBe true
            }

            test("分隔符断句：ni'hao 只看 hao；xi' 之后是空串（等同空串）") {
                calculator.computeBias("ni'hao").toList() shouldBe calculator.computeBias("hao").toList()
                calculator.computeBias("xi'").toList() shouldBe calculator.computeBias("").toList()
                calculator.computeBias("ni hao").toList() shouldBe calculator.computeBias("hao").toList()
            }
        }

        // ---- 缓存 / 只读 ----

        test("同一串命中缓存：返回同一个数组实例；空串与全 0 不再共用实例") {
            val calculator = PinyinBiasCalculator(frequencyWeighted = false)
            val first = calculator.computeBias("zh")
            val second = calculator.computeBias("zh")
            (first === second) shouldBe true
            (calculator.computeBias("") === calculator.computeBias("")) shouldBe true
            (calculator.computeBias("") === PinyinBiasCalculator.NONE) shouldBe false
            (calculator.computeBias("zzz") === PinyinBiasCalculator.NONE) shouldBe true
        }

        test("大小写不敏感：NI 与 ni 同解") {
            val calculator = PinyinBiasCalculator(frequencyWeighted = false)
            calculator.computeBias("NI").toList() shouldBe calculator.computeBias("ni").toList()
        }

        test("输出只有五档值：+1.5 / +0.8 / +0.7 / 0 / −0.5") {
            val calculator = PinyinBiasCalculator(frequencyWeighted = false)
            calculator.computeBias("z").toSet() shouldBe setOf(POS, 0f, NEG)
            calculator.computeBias("ni").toSet() shouldBe setOf(EXTEND, 0f, NEG)
            calculator.computeBias("").toSet() shouldBe setOf(WanwenSpec.TOUCH_BIAS_START_VALID_DP, NEG)
            calculator.computeBias("zzz").toSet() shouldBe setOf(0f)
        }
        test("T1：frequencyWeighted 默认开启，高频合法续字满偏置、低频合法续字 0.72×") {
            val calculator = PinyinBiasCalculator()
            val z = calculator.computeBias("z")
            z.at('h') shouldBe POS
            z.at('a') shouldBe POS
            z.at('o') shouldBe POS * 0.72f
            val ni = calculator.computeBias("ni")
            ni.at('n') shouldBe EXTEND
            ni.at('a') shouldBe EXTEND
            ni.at('u') shouldBe EXTEND * 0.72f
        }

        test("P2.3：长串只取末尾 24 个字母，与 24 码后缀偏置完全一致") {
            val calculator = PinyinBiasCalculator(frequencyWeighted = false)
            val suffix = "nihao".repeat(6).takeLast(PinyinBiasCalculator.MAX_TAIL_LETTERS)
            suffix.length shouldBe 24
            val long = "z".repeat(30) + suffix
            calculator.computeBias(long).toList() shouldBe calculator.computeBias(suffix).toList()
        }
    })
