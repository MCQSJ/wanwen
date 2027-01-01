/*
 * SPDX-FileCopyrightText: 2026 Wanwen IME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.wanwen

/**
 * 一个输入框该怎么伺候：键位（数字 / 字母）、中英态、以及**隐私档位**。
 *
 * 隐私档位分四条，各自管一路，互不牵连：
 * - [learn]   词对学习（`LocalBigramStore` 里那条「前一个词 → 后一个词」）
 * - [stats]   本机统计（击键数 / 上屏词数，首页读数就是它）
 * - [predict] 下一个词的联想（候选栏最前面那几条）
 * - [logText] logcat 里能不能出现**原文**（密码框里出现一次就等于落在别人手里）
 *
 * 判定只看 [android.text.InputType] 的类与变体，加上 `imeOptions` 里的
 * `IME_FLAG_NO_PERSONALIZED_LEARNING`。**不持有 [android.view.inputmethod.EditorInfo] 实例**
 * ——纯函数才能在 JVM 单测里跑，也才不会在 API 21 上因为类加载踩坑。
 */
data class InputProfile(
    /** 数字键盘（`KeyLayout.numbers`）：数字 / 电话 / 日期，以及数字密码 */
    val numeric: Boolean = false,
    /** 英文态（直出字母，不进引擎）：密码、邮箱、网址 */
    val ascii: Boolean = false,
    /** 密码 / 敏感输入：整条链路都不许留下痕迹 */
    val sensitive: Boolean = false,
    /** 允许词对学习 */
    val learn: Boolean = true,
    /** 允许本机统计（击键 / 上屏计数） */
    val stats: Boolean = true,
    /** 允许联想下一个词 */
    val predict: Boolean = true,
    /** 允许日志里出现原文；false 时日志只留长度 */
    val logText: Boolean = true,
    /** 邮箱输入框（英文双击空格句号不启用） */
    val email: Boolean = false,
    /** 网址 / URI 输入框（英文双击空格句号不启用） */
    val url: Boolean = false,
    /** 电话号码输入框（专用 `* / # / ( / )` 数字盘） */
    val phone: Boolean = false,
    /** 日期时间输入框（专用 `: / / / - / .` 数字盘） */
    val datetime: Boolean = false,
) {
    /** 纯本地英文即时联想/补全的三重熔断：密码 / 邮箱 / URL / 不允许联想时全部退回直出 */
    val allowEnglishComposing: Boolean
        get() = !sensitive && !email && !url && predict && !numeric

    /** 在线 AI（重写 / 翻译 / 语音）熔断：密码、邮箱、URL 输入框强制禁用 */
    val allowOnlineAi: Boolean
        get() = !sensitive && !email && !url

    companion object {
        /**
         * 下面是 `android.text.InputType` / `android.view.inputmethod.EditorInfo` 的常量镜像。
         *
         * 为什么不直接引框架常量：① 本文件要能在**纯 JVM 单测**里跑；②
         * `IME_FLAG_NO_PERSONALIZED_LEARNING` 是 **API 26** 才有的字段，minSdk 是 21，
         * 一旦真按字段去读，老机器上就是 `NoSuchFieldError`。
         * 值取自 compileSdk 37 的 `android.jar`（`javap -constants` 逐条核过）。
         */
        private const val TYPE_MASK_CLASS = 0x0000000f
        private const val TYPE_MASK_VARIATION = 0x00000ff0

        private const val TYPE_CLASS_TEXT = 0x00000001
        private const val TYPE_CLASS_NUMBER = 0x00000002
        private const val TYPE_CLASS_PHONE = 0x00000003
        private const val TYPE_CLASS_DATETIME = 0x00000004

        /** `TYPE_TEXT_VARIATION_PASSWORD` */
        private const val VARIATION_PASSWORD = 0x00000080

        /** `TYPE_TEXT_VARIATION_VISIBLE_PASSWORD`（明文显示的密码框，照样敏感） */
        private const val VARIATION_VISIBLE_PASSWORD = 0x00000090

        /** `TYPE_TEXT_VARIATION_WEB_PASSWORD` */
        private const val VARIATION_WEB_PASSWORD = 0x000000e0

        /** `TYPE_TEXT_VARIATION_EMAIL_ADDRESS` */
        private const val VARIATION_EMAIL = 0x00000020

        /** `TYPE_TEXT_VARIATION_WEB_EMAIL_ADDRESS` */
        private const val VARIATION_WEB_EMAIL = 0x000000d0

        /** `TYPE_TEXT_VARIATION_URI` */
        private const val VARIATION_URI = 0x00000010

        /** `TYPE_NUMBER_VARIATION_PASSWORD`（PIN / 支付密码） */
        private const val VARIATION_NUMBER_PASSWORD = 0x00000010

        /** `EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING`（API 26+）= 0x01000000 */
        private const val IME_FLAG_NO_PERSONALIZED_LEARNING = 0x01000000

        /** 普通输入框：中文键盘、可学可统计可联想、日志带原文 */
        fun normal(): InputProfile = InputProfile()

        /** 敏感输入框：英文、数字无关，一律不学不统计不联想、日志不带原文 */
        fun sensitive(): InputProfile =
            InputProfile(
                ascii = true,
                sensitive = true,
                learn = false,
                stats = false,
                predict = false,
                logText = false,
            )

        /**
         * 从 `inputType` / `imeOptions` 推出这个输入框该用哪套键位与哪档隐私。
         *
         * | 输入框 | 键位 | 中英 | 学 / 统计 / 联想 | 日志原文 |
         * |:---|:---|:---|:---|:---|
         * | 普通文本 | 字母 | 中文 | 全开 | 有 |
         * | 数字 / 电话 / 日期 | 数字 | — | 全开 | 有 |
         * | 邮箱 / 网址 | 字母 | 英文 | 全开 | 有 |
         * | 密码（含明文密码 / 网页密码） | 字母 | 英文 | 全关 | 无 |
         * | 数字密码 | 数字 | — | 全关 | 无 |
         * | 带 `IME_FLAG_NO_PERSONALIZED_LEARNING` | 照类走 | 照类走 | 全关 | 无 |
         */
        fun of(
            inputType: Int,
            imeOptions: Int,
        ): InputProfile {
            val cls = inputType and TYPE_MASK_CLASS
            val variation = inputType and TYPE_MASK_VARIATION

            var numeric = false
            var ascii = false
            var sensitive = false
            var email = false
            var url = false
            var phone = false
            var datetime = false

            when (cls) {
                TYPE_CLASS_NUMBER -> numeric = true
                TYPE_CLASS_PHONE -> {
                    numeric = true
                    phone = true
                }
                TYPE_CLASS_DATETIME -> {
                    numeric = true
                    datetime = true
                }

                TYPE_CLASS_TEXT ->
                    when (variation) {
                        VARIATION_PASSWORD, VARIATION_VISIBLE_PASSWORD, VARIATION_WEB_PASSWORD -> {
                            sensitive = true
                            ascii = true
                        }

                        VARIATION_EMAIL, VARIATION_WEB_EMAIL -> {
                            ascii = true
                            email = true
                        }

                        VARIATION_URI -> {
                            ascii = true
                            url = true
                        }

                        // 普通文本（含 TYPE_TEXT_VARIATION_NORMAL / 多行 / 聊天等）：新输入框默认中文
                        else -> Unit
                    }

                else -> Unit
            }

            // 数字密码：类已经定了数字键位，变体只负责把「敏感」标上
            if (cls == TYPE_CLASS_NUMBER && variation == VARIATION_NUMBER_PASSWORD) sensitive = true

            // 文本密码在 when 里已置 ascii；数字密码只认数字键位，不切英文态
            if (sensitive) {
                return InputProfile(
                    numeric = numeric,
                    ascii = ascii,
                    sensitive = true,
                    learn = false,
                    stats = false,
                    predict = false,
                    logText = false,
                )
            }

            val allowLearning = (imeOptions and IME_FLAG_NO_PERSONALIZED_LEARNING) == 0
            return InputProfile(
                numeric = numeric,
                ascii = ascii,
                sensitive = false,
                learn = allowLearning,
                stats = allowLearning,
                predict = allowLearning,
                email = email,
                url = url,
                phone = phone,
                datetime = datetime,
                // 应用明确要求「不要个性化学习」时，连原文日志也一起关：
                // 「不学」不等于「可以打在 logcat 里」，宁可比它要求的更严
                logText = allowLearning,
            )
        }
    }
}
