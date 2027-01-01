/*
 * SPDX-FileCopyrightText: 2026 Wanwen IME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.wanwen.ui2.model

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldContain
import io.kotest.matchers.shouldBe

/**
 * 每条可交互的行都必须有一个**真实的读写源**（prefs / config.json / 系统状态）。
 *
 * 这条测试挡两类问题：
 * - 新增一行「看起来能点」的开关，但背后没有落地路径（假开关）；
 * - 把明确不上界面的假项（按下形变、AI 润色）偷偷加回来。
 */
class SwitchBackingTest :
    FunSpec({
        /** 可交互行 → 真实读写源。值只是给人看的标识，关键是「必须登记」。 */
        val backing =
            mapOf(
                "keys.bubble" to "prefs:bubble_enabled",
                "keys.haptic" to "prefs:haptic_mode",
                "smart.fuzzy" to "config:insert:fuzzy_pinyin",
                "smart.correction" to "config:correction",
                "smart.joint" to "prefs:joint_correction",
                "smart.mixed" to "prefs:mixed_input",
                "smart.englishSuggest" to "prefs:english_suggest",
                "smart.englishAutoSpace" to "prefs:english_auto_space",
                "smart.englishAutoCap" to "prefs:english_auto_cap",
                "smart.period" to "prefs:double_space_period",
                "layout.numberRow" to "prefs:number_row",
                "layout.oneHand" to "prefs:one_hand",
                "touch.enhance" to "prefs:touch_enhance",
                "touch.bias" to "prefs:touch_bias",
                "touch.guard" to "prefs:touch_guard",
                "lua.datetime" to "config:insert:lua_datetime",
                "lua.lunar" to "config:insert:lua_lunar",
                "lua.corrector" to "config:insert:lua_corrector",
                "emoji.toggle" to "prefs:emoji_panel_enabled",
                "clipboard.history" to "prefs:clipboard_history",
                "sync.clipboard" to "prefs:sync_clipboard",
                "smart.traditional" to "config:insert:transcription_cc",
                "smart.predict" to "config:insert:predict",
                "smart.emoji" to "config:insert:emoji_suggestion",
                "smart.page" to "config:param:page_size",
                "smart.code" to "config:param:code_length_limit",
                "smart.hint" to "config:param:spelling_hints",
                "voice.online" to "prefs:asr_online",
                "voice.url" to "prefs:asr_base_url",
                "voice.key" to "prefs:asr_api_key",
                "voice.model" to "prefs:asr_model",
                "voice.independent" to "prefs:asr_use_independent",
                "llm.enabled" to "prefs:llm_enabled",
                "content.clipboard" to "prefs:clipboard_history",
                "floating.toggle" to "system:canDrawOverlays",
                "floating.autoLandscape" to "prefs:landscape_auto_floating",
                "me.syncConfig" to "account:sync_config",
                "me.syncDict" to "prefs:sync_personal",
                "me.syncPhrase" to "prefs:sync_phrase",
                "appearance.themeMode" to "prefs:theme_mode",
                "appearance.darkStyle" to "prefs:dark_style",
                "appearance.surfaceStyle" to "prefs:surface_style",
                "appearance.wallpaperBlur" to "prefs:ime_wallpaper_blur_dp",
                "appearance.wallpaperDim" to "prefs:ime_wallpaper_dim_percent",
                "appearance.wallpaperAlpha" to "prefs:ime_wallpaper_key_alpha",
                "appearance.wallpaperCropAlign" to "prefs:ime_wallpaper_crop_align",
                "appearance.capStyle" to "prefs:key_cap_style",
                "appearance.fontScale" to "prefs:key_font_scale",
                "appearance.candFontScale" to "prefs:candidate_font_scale",
                "appearance.fontWeight" to "prefs:key_font_weight",
                "appearance.letterCase" to "prefs:letter_case_follow_shift",
                "appearance.cornerHints" to "prefs:show_key_corner_hints",
                "appearance.shuangpinHints" to "prefs:shuangpin_key_hints",
                "appearance.height" to "prefs:keyboard_height_dp",
                "appearance.bottom" to "prefs:bottom_area_dp",
                "appearance.side" to "prefs:side_padding_dp",
                "appearance.gap" to "prefs:key_gap_h_dp",
                "appearance.radius" to "prefs:key_radius_dp",
                "form.oneHand" to "prefs:one_hand",
                "form.split" to "prefs:landscape_split_keyboard",
                "gestures.spaceSlide" to "prefs:space_slide_cursor",
                "gestures.backspaceSwipe" to "prefs:backspace_swipe_delete",
                "gestures.passwordShuffle" to "prefs:password_shuffle_digits",
                "updates.online" to "prefs:online_features_enabled",
                "updates.autoCheck" to "prefs:auto_check_update",
                "updates.mirror" to "prefs:github_mirror_mode",
                "updates.channel" to "prefs:update_channel",
            )

        val interactive = setOf(RowControl.SWITCH, RowControl.STEPPER, RowControl.SLIDER, RowControl.SEGMENTED)

        test("所有可交互行都登记了读写源") {
            SettingsCatalog.pages
                .flatMap { it.rows }
                .filter { it.control in interactive }
                .forEach { row ->
                    (backing.containsKey(row.id)) shouldBe true
                }
        }

        test("登记表里的行都还在目录里（没有残留）") {
            val ids = SettingsCatalog.pages.flatMap { it.rows }.map { it.id }.toSet()
            backing.keys.forEach { id -> (id in ids) shouldBe true }
        }

        test("假项 / 未接通项没有进入目录") {
            val titles = SettingsCatalog.pages.flatMap { it.rows }.map { it.title }
            titles shouldContain "按键气泡"
            (titles.any { it == "按下形变" || it == "AI 润色" }) shouldBe false
        }

        test("34 条映射里没有把假项标成已迁移") {
            SettingsCatalog.legacy.filter { it.hidden }.map { it.title } shouldBe
                listOf("按下形变", "AI 润色模式", "AI 地址/密钥/模型")
        }
    })
