/*
 * SPDX-FileCopyrightText: 2026 Wanwen IME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.wanwen

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe

// 下面是 android.text.InputType 的常量镜像。
// 本测试是纯 JVM，不引框架；数值与 compileSdk 37 的 android.jar 一致（javap -constants 核过）。
private const val CLASS_TEXT = 0x00000001
private const val CLASS_NUMBER = 0x00000002
private const val CLASS_PHONE = 0x00000003
private const val CLASS_DATETIME = 0x00000004
private const val VARIATION_URI = 0x00000010
private const val VARIATION_EMAIL = 0x00000020
private const val VARIATION_PASSWORD = 0x00000080
private const val VARIATION_VISIBLE_PASSWORD = 0x00000090
private const val VARIATION_WEB_EMAIL = 0x000000d0
private const val VARIATION_WEB_PASSWORD = 0x000000e0

/** `TYPE_NUMBER_VARIATION_PASSWORD` */
private const val VARIATION_NUMBER_PASSWORD = 0x00000010

/** `TYPE_TEXT_VARIATION_MULTILINE`：多行 / 聊天正文，仍是普通文本 */
private const val VARIATION_MULTILINE = 0x00020000

// android.view.inputmethod.EditorInfo
private const val IME_ACTION_SEND = 0x00000006

/** `IME_FLAG_NO_PERSONALIZED_LEARNING`（API 26+） */
private const val FLAG_NO_PERSONALIZED_LEARNING = 0x01000000

/**
 * 输入类型 → 键位 / 中英态 / 隐私档位的机械判据。
 *
 * 这类规则判错**不会报错**：键盘照弹，只是密码框里还在学词、还在记统计、logcat 里还留着原文。
 * 所以逐类钉死，尤其是「敏感」这条——它是唯一一条出错就有实际后果的。
 */
class InputProfileTest :
    FunSpec({
        fun of(
            inputType: Int,
            imeOptions: Int = 0,
        ): InputProfile = InputProfile.of(inputType, imeOptions)

        test("普通文本框 → 字母键位、中文、全开") {
            val profile = of(CLASS_TEXT)
            profile shouldBe InputProfile.normal()
            profile.numeric shouldBe false
            profile.ascii shouldBe false
            profile.sensitive shouldBe false
            profile.learn shouldBe true
            profile.stats shouldBe true
            profile.predict shouldBe true
            profile.logText shouldBe true
        }

        test("多行 / 聊天正文也按普通文本 → 中文") {
            of(CLASS_TEXT or VARIATION_MULTILINE).ascii shouldBe false
        }

        test("TYPE_NULL（没有输入类型）当普通文本，别把键盘弄残") {
            of(0) shouldBe InputProfile.normal()
        }

        test("数字 / 电话 / 日期 → 数字键位且细分 phone/datetime，隐私全开") {
            val num = of(CLASS_NUMBER)
            num.numeric shouldBe true
            num.phone shouldBe false
            num.datetime shouldBe false

            val phone = of(CLASS_PHONE)
            phone.numeric shouldBe true
            phone.phone shouldBe true
            phone.datetime shouldBe false

            val dt = of(CLASS_DATETIME)
            dt.numeric shouldBe true
            dt.phone shouldBe false
            dt.datetime shouldBe true

            for (type in listOf(CLASS_NUMBER, CLASS_PHONE, CLASS_DATETIME)) {
                val profile = of(type)
                profile.numeric shouldBe true
                profile.sensitive shouldBe false
                profile.learn shouldBe true
                profile.stats shouldBe true
                profile.predict shouldBe true
                profile.logText shouldBe true
            }
        }

        test("三种密码变体 → 敏感：不学、不统计、不联想、日志不带原文") {
            val passwords =
                listOf(
                    CLASS_TEXT or VARIATION_PASSWORD,
                    CLASS_TEXT or VARIATION_VISIBLE_PASSWORD,
                    CLASS_TEXT or VARIATION_WEB_PASSWORD,
                )
            for (type in passwords) {
                val profile = of(type)
                profile.sensitive shouldBe true
                profile.ascii shouldBe true
                profile.numeric shouldBe false
                profile.learn shouldBe false
                profile.stats shouldBe false
                profile.predict shouldBe false
                profile.logText shouldBe false
            }
        }

        test("数字密码（PIN / 支付）→ 数字键位 + 敏感") {
            val profile = of(CLASS_NUMBER or VARIATION_NUMBER_PASSWORD)
            profile.numeric shouldBe true
            profile.sensitive shouldBe true
            profile.learn shouldBe false
            profile.stats shouldBe false
            profile.predict shouldBe false
            profile.logText shouldBe false
        }

        test("邮箱 / 网页邮箱 / 网址 → 英文态，其余照常") {
            val asciiTypes =
                listOf(
                    CLASS_TEXT or VARIATION_EMAIL,
                    CLASS_TEXT or VARIATION_WEB_EMAIL,
                    CLASS_TEXT or VARIATION_URI,
                )
            for (type in asciiTypes) {
                val profile = of(type)
                profile.ascii shouldBe true
                profile.numeric shouldBe false
                profile.sensitive shouldBe false
                profile.learn shouldBe true
                profile.stats shouldBe true
                profile.predict shouldBe true
                profile.logText shouldBe true
            }
        }

        test("应用声明 NO_PERSONALIZED_LEARNING → 不学不统计不联想，日志也不留原文") {
            val profile = of(CLASS_TEXT, FLAG_NO_PERSONALIZED_LEARNING)
            profile.sensitive shouldBe false
            profile.learn shouldBe false
            profile.stats shouldBe false
            profile.predict shouldBe false
            // 旗标管的是「学习」，但「不学」不等于「可以打原文」——这里按更严处理
            profile.logText shouldBe false
        }

        test("别的 imeOptions（动作键）不影响学习") {
            val profile = of(CLASS_TEXT, IME_ACTION_SEND)
            profile.learn shouldBe true
            profile.stats shouldBe true
            profile.predict shouldBe true
        }

        test("组合：密码 + NO_PERSONALIZED_LEARNING 仍是敏感，且键位不受影响") {
            val textPassword = of(CLASS_TEXT or VARIATION_PASSWORD, FLAG_NO_PERSONALIZED_LEARNING)
            textPassword.sensitive shouldBe true
            textPassword.ascii shouldBe true
            textPassword.logText shouldBe false

            val numberPassword = of(CLASS_NUMBER or VARIATION_NUMBER_PASSWORD, FLAG_NO_PERSONALIZED_LEARNING)
            numberPassword.sensitive shouldBe true
            numberPassword.numeric shouldBe true
            numberPassword.logText shouldBe false
        }

        test("构造出来的敏感档位：英文 + 四条全关") {
            val profile = InputProfile.sensitive()
            profile.sensitive shouldBe true
            profile.ascii shouldBe true
            profile.learn shouldBe false
            profile.stats shouldBe false
            profile.predict shouldBe false
            profile.logText shouldBe false
        }
    })
