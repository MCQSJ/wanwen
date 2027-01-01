/*
 * SPDX-FileCopyrightText: 2026 Wanwen IME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.wanwen

import android.content.Context
import android.content.SharedPreferences
import com.osfans.trime.wanwen.account.AccountStore
import org.json.JSONArray

/**
 * 触感强度 7 档（R-11）。
 *
 * 档序与 `docs/design/prototype/prototype.js` 的 `HAPTIC_LEVELS` 一致：
 * 无 / 跟随系统 / 弱 / 较弱 / 适中 / 较强 / 强。默认「适中」。
 */
enum class HapticMode(val level: Int) {
    NONE(0),
    SYSTEM(1),
    WEAK(2),
    SLIGHT(3),
    MEDIUM(4),
    STRONGER(5),
    STRONG(6),
    ;

    val label: String get() = LABELS[level]

    /** 一次性振动的时长（ms）；`NONE` / `SYSTEM` 不走这条路 */
    val durationMs: Long
        get() =
            when (this) {
                NONE, SYSTEM -> 0L
                WEAK -> 4L
                SLIGHT -> 6L
                MEDIUM -> 8L
                STRONGER -> 10L
                STRONG -> 12L
            }

    /** 振动强度 1–255；设备不支持振幅控制时只按时长振 */
    val amplitude: Int
        get() =
            when (this) {
                NONE, SYSTEM -> 0
                WEAK -> 45
                SLIGHT -> 75
                MEDIUM -> 125
                STRONGER -> 185
                STRONG -> 255
            }

    companion object {
        private val LABELS = listOf("无", "跟随系统", "弱", "较弱", "适中", "较强", "强")

        /** 兼容第三轮存下的 `OFF` / `FOLLOW_SYSTEM`；空值回落到「适中」 */
        fun fromKey(key: String?): HapticMode =
            when (key) {
                "OFF" -> NONE
                "FOLLOW_SYSTEM" -> SYSTEM
                null -> MEDIUM
                else -> entries.firstOrNull { it.name == key } ?: MEDIUM
            }
    }
}

/** 单手模式（alpha76）：默认关闭 / 贴左 / 贴右 */
enum class OneHandSetting(val key: String) {
    OFF("off"),
    LEFT("left"),
    RIGHT("right"),
    ;

    val active: Boolean get() = this != OFF

    companion object {
        fun fromKey(raw: String?): OneHandSetting =
            entries.firstOrNull { it.key == raw } ?: OFF
    }
}

/**
 * 设置页写、输入法读的本地偏好。
 *
 * 存两类：五个几何值（键盘高度 / 底部区域 / 左右留白 / 键距 / 圆角）、
 * 两个开关（按键气泡 / 按下形变）、一个触感档位。全部落在
 * `SharedPreferences("wanwen_settings")`，键名只出现在本文件里。
 *
 * 改动会通过 [addListener] 实时下发：设置页一拖滑杆，正开着的键盘立刻重排。
 */
class WanwenSettings(
    context: Context,
) {
    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private val appVersionName: String =
        runCatching {
            val appCtx = context.applicationContext
            appCtx.packageManager.getPackageInfo(appCtx.packageName, 0).versionName.orEmpty()
        }.getOrDefault("")

    /** 服务器地址的真相源（登录页与设置页共用） */
    private val account = AccountStore(context.applicationContext)

    private val listeners = java.util.concurrent.CopyOnWriteArrayList<() -> Unit>()
    private val listenerLock = Any()

    private val prefListener =
        SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            // 浮窗坐标 / 已提示剪贴板哈希 / 更新检查时间戳等运行态键，
            // 绝不允许触发全键盘主题、壁纸与所有面板的重建与重排。
            if (isSilentRuntimeKey(key)) return@OnSharedPreferenceChangeListener
            for (listener in listeners) listener()
        }

    /** 监听任何一项改动（同一回调注册多次只算一次，线程安全） */
    fun addListener(block: () -> Unit) {
        synchronized(listenerLock) {
            val wasEmpty = listeners.isEmpty()
            listeners.addIfAbsent(block)
            if (wasEmpty && listeners.isNotEmpty()) {
                prefs.registerOnSharedPreferenceChangeListener(prefListener)
            }
        }
    }

    fun removeListener(block: () -> Unit) {
        synchronized(listenerLock) {
            listeners.remove(block)
            if (listeners.isEmpty()) {
                prefs.unregisterOnSharedPreferenceChangeListener(prefListener)
            }
        }
    }

    /**
     * 键高（dp）。**语义已从「整块键盘高度」改为「单个键的高度」**：
     * 旧版存的是 260~360 的整块高度（反算键高会到 56dp，偏高），
     * 读到大于 [WanwenSpec.KEYBOARD_HEIGHT_MAX_DP] 的值一律按默认 49dp 处理，自动迁移。
     */
    var keyboardHeightDp: Int
        get() =
            prefs.getInt(KEY_KEYBOARD_HEIGHT, WanwenSpec.KEYBOARD_HEIGHT_DEFAULT_DP).let { stored ->
                if (stored > WanwenSpec.KEYBOARD_HEIGHT_MAX_DP) {
                    WanwenSpec.KEYBOARD_HEIGHT_DEFAULT_DP
                } else {
                    stored.coerceIn(WanwenSpec.KEYBOARD_HEIGHT_MIN_DP, WanwenSpec.KEYBOARD_HEIGHT_MAX_DP)
                }
            }
        set(value) {
            prefs.edit()
                .putInt(
                    KEY_KEYBOARD_HEIGHT,
                    value.coerceIn(WanwenSpec.KEYBOARD_HEIGHT_MIN_DP, WanwenSpec.KEYBOARD_HEIGHT_MAX_DP),
                )
                .apply()
        }

    /** 底部区域（dp）：叠在系统 inset 之上的额外留白 */
    var bottomAreaDp: Int
        get() =
            prefs.getInt(KEY_BOTTOM_AREA, WanwenSpec.BOTTOM_AREA_DEFAULT_DP)
                .coerceIn(WanwenSpec.BOTTOM_AREA_MIN_DP, WanwenSpec.BOTTOM_AREA_MAX_DP)
        set(value) {
            prefs.edit()
                .putInt(
                    KEY_BOTTOM_AREA,
                    value.coerceIn(WanwenSpec.BOTTOM_AREA_MIN_DP, WanwenSpec.BOTTOM_AREA_MAX_DP),
                )
                .apply()
        }

    /** 左右留白（dp） */
    var sidePaddingDp: Float
        get() =
            prefs.getFloat(KEY_SIDE_PADDING, WanwenSpec.KEYBOARD_SIDE_PADDING_DP)
                .coerceIn(WanwenSpec.KEYBOARD_SIDE_PADDING_MIN_DP, WanwenSpec.KEYBOARD_SIDE_PADDING_MAX_DP)
        set(value) {
            prefs.edit()
                .putFloat(
                    KEY_SIDE_PADDING,
                    value.coerceIn(WanwenSpec.KEYBOARD_SIDE_PADDING_MIN_DP, WanwenSpec.KEYBOARD_SIDE_PADDING_MAX_DP),
                )
                .apply()
        }

    /** 键距（dp）：只影响行内横向间隙，纵向间隙固定 11dp */
    var keyGapDp: Float
        get() =
            prefs.getFloat(KEY_GAP_H, WanwenSpec.KEY_GAP_H_DP)
                .coerceIn(WanwenSpec.KEY_GAP_H_MIN_DP, WanwenSpec.KEY_GAP_H_MAX_DP)
        set(value) {
            prefs.edit()
                .putFloat(
                    KEY_GAP_H,
                    value.coerceIn(WanwenSpec.KEY_GAP_H_MIN_DP, WanwenSpec.KEY_GAP_H_MAX_DP),
                )
                .apply()
        }

    /** 键圆角（dp） */
    var keyRadiusDp: Float
        get() =
            prefs.getFloat(KEY_RADIUS, WanwenSpec.KEY_RADIUS_DP)
                .coerceIn(WanwenSpec.KEY_RADIUS_MIN_DP, WanwenSpec.KEY_RADIUS_MAX_DP)
        set(value) {
            prefs.edit()
                .putFloat(
                    KEY_RADIUS,
                    value.coerceIn(WanwenSpec.KEY_RADIUS_MIN_DP, WanwenSpec.KEY_RADIUS_MAX_DP),
                )
                .apply()
        }

    /** 按键字号缩放（85%–125%） */
    var keyFontScale: Float
        get() =
            prefs.getFloat(KEY_KEY_FONT_SCALE, WanwenSpec.KEY_FONT_SCALE_DEFAULT)
                .coerceIn(WanwenSpec.KEY_FONT_SCALE_MIN, WanwenSpec.KEY_FONT_SCALE_MAX)
        set(value) {
            prefs.edit()
                .putFloat(
                    KEY_KEY_FONT_SCALE,
                    value.coerceIn(WanwenSpec.KEY_FONT_SCALE_MIN, WanwenSpec.KEY_FONT_SCALE_MAX),
                )
                .apply()
        }

    /** 候选字号缩放（85%–125%） */
    var candidateFontScale: Float
        get() =
            prefs.getFloat(KEY_CANDIDATE_FONT_SCALE, WanwenSpec.CANDIDATE_FONT_SCALE_DEFAULT)
                .coerceIn(WanwenSpec.CANDIDATE_FONT_SCALE_MIN, WanwenSpec.CANDIDATE_FONT_SCALE_MAX)
        set(value) {
            prefs.edit()
                .putFloat(
                    KEY_CANDIDATE_FONT_SCALE,
                    value.coerceIn(WanwenSpec.CANDIDATE_FONT_SCALE_MIN, WanwenSpec.CANDIDATE_FONT_SCALE_MAX),
                )
                .apply()
        }

    /** 按键主字字重（轻盈 / 标准 / 粗体） */
    var keyFontWeight: KeyFontWeight
        get() = KeyFontWeight.fromKey(prefs.getString(KEY_KEY_FONT_WEIGHT, null))
        set(value) {
            prefs.edit().putString(KEY_KEY_FONT_WEIGHT, value.key).apply()
        }

    /** 键帽风格预设（标准圆角 / 极简无边框 / 微立体描边） */
    var keyCapStyle: KeyCapStyle
        get() = KeyCapStyle.fromKey(prefs.getString(KEY_KEY_CAP_STYLE, null))
        set(value) {
            prefs.edit().putString(KEY_KEY_CAP_STYLE, value.key).apply()
        }

    /** 英文态 26 键字母大小写是否跟随 Shift，默认开启 */
    var letterCaseFollowShift: Boolean
        get() = prefs.getBoolean(KEY_LETTER_CASE_FOLLOW_SHIFT, true)
        set(value) {
            prefs.edit().putBoolean(KEY_LETTER_CASE_FOLLOW_SHIFT, value).apply()
        }

    /** 是否显示键帽右上角上滑符号角标（隐藏后上滑手势仍生效），默认开启 */
    var showKeyCornerHints: Boolean
        get() = prefs.getBoolean(KEY_SHOW_CORNER_HINTS, true)
        set(value) {
            prefs.edit().putBoolean(KEY_SHOW_CORNER_HINTS, value).apply()
        }

    /** 双拼模式下是否在字母键角标显示韵母/声母助记，默认开启 */
    var shuangpinKeyHints: Boolean
        get() = prefs.getBoolean(KEY_SHUANGPIN_KEY_HINTS, true)
        set(value) {
            prefs.edit().putBoolean(KEY_SHUANGPIN_KEY_HINTS, value).apply()
        }

    /** 输入法主题基底模式（默认跟随系统） */
    var themeMode: ImeThemeMode
        get() = ImeThemeMode.fromKey(prefs.getString(KEY_THEME_MODE, null))
        set(value) {
            prefs.edit().putString(KEY_THEME_MODE, value.key).apply()
        }

    /** 跟随系统或动态取色进入深色态时的基底（深灰 / 纯黑 OLED） */
    var darkStyle: ImeDarkStyle
        get() = ImeDarkStyle.fromKey(prefs.getString(KEY_DARK_STYLE, null))
        set(value) {
            prefs.edit().putString(KEY_DARK_STYLE, value.key).apply()
        }

    /** 键盘顶栏右侧自定义按钮（含固定最右不可移除的「收起」） */
    var topBarActions: List<TopBarAction>
        get() = TopBarPolicy.parse(prefs.getString(KEY_TOP_BAR_ACTIONS, null))
        set(value) {
            prefs.edit().putString(KEY_TOP_BAR_ACTIONS, TopBarPolicy.encode(value)).apply()
        }

    /** 浅色质感色盘（默认 / 暖纸护眼 / 复古机械） */
    var surfaceStyle: ImeSurfaceStyle
        get() = ImeSurfaceStyle.fromKey(prefs.getString(KEY_SURFACE_STYLE, null))
        set(value) {
            prefs.edit().putString(KEY_SURFACE_STYLE, value.key).apply()
        }

    /** 强调色预设 */
    var accentPreset: AccentPreset
        get() = AccentPreset.fromKey(prefs.getString(KEY_ACCENT_PRESET, null))
        set(value) {
            prefs.edit().putString(KEY_ACCENT_PRESET, value.key).apply()
        }

    /** 自定义强调色 ARGB（当 accentPreset == CUSTOM 时生效） */
    var customAccentArgb: Int
        get() = prefs.getInt(KEY_CUSTOM_ACCENT, AccentPreset.MINT.argb) or 0xFF000000.toInt()
        set(value) {
            prefs.edit().putInt(KEY_CUSTOM_ACCENT, value or 0xFF000000.toInt()).apply()
        }

    /** 是否启用自定义键盘壁纸 */
    var wallpaperEnabled: Boolean
        get() = prefs.getBoolean(KEY_WALLPAPER_ENABLED, false)
        set(value) {
            prefs.edit().putBoolean(KEY_WALLPAPER_ENABLED, value).apply()
        }

    /** 壁纸模糊半径（0–24dp） */
    var wallpaperBlurDp: Float
        get() =
            prefs.getFloat(KEY_WALLPAPER_BLUR_DP, ImeWallpaperLogic.BLUR_DEFAULT_DP)
                .coerceIn(ImeWallpaperLogic.BLUR_MIN_DP, ImeWallpaperLogic.BLUR_MAX_DP)
        set(value) {
            prefs.edit()
                .putFloat(
                    KEY_WALLPAPER_BLUR_DP,
                    value.coerceIn(ImeWallpaperLogic.BLUR_MIN_DP, ImeWallpaperLogic.BLUR_MAX_DP),
                )
                .apply()
        }

    /** 壁纸明暗遮罩（-50% 提亮 ~ +70% 压暗） */
    var wallpaperDimPercent: Int
        get() =
            prefs.getInt(KEY_WALLPAPER_DIM_PERCENT, ImeWallpaperLogic.DIM_DEFAULT_PERCENT)
                .coerceIn(ImeWallpaperLogic.DIM_MIN_PERCENT, ImeWallpaperLogic.DIM_MAX_PERCENT)
        set(value) {
            prefs.edit()
                .putInt(
                    KEY_WALLPAPER_DIM_PERCENT,
                    value.coerceIn(ImeWallpaperLogic.DIM_MIN_PERCENT, ImeWallpaperLogic.DIM_MAX_PERCENT),
                )
                .apply()
        }

    /** 壁纸态下键帽不透明度（0%–100%） */
    var wallpaperKeyAlpha: Int
        get() =
            prefs.getInt(KEY_WALLPAPER_KEY_ALPHA, ImeWallpaperLogic.KEY_ALPHA_DEFAULT)
                .coerceIn(ImeWallpaperLogic.KEY_ALPHA_MIN, ImeWallpaperLogic.KEY_ALPHA_MAX)
        set(value) {
            prefs.edit()
                .putInt(
                    KEY_WALLPAPER_KEY_ALPHA,
                    value.coerceIn(ImeWallpaperLogic.KEY_ALPHA_MIN, ImeWallpaperLogic.KEY_ALPHA_MAX),
                )
                .apply()
        }

    /** 壁纸原图采样亮度（Rec.709，0..1） */
    var wallpaperLuma: Float
        get() = prefs.getFloat(KEY_WALLPAPER_LUMA, 0.5f).coerceIn(0f, 1f)
        set(value) {
            prefs.edit().putFloat(KEY_WALLPAPER_LUMA, value.coerceIn(0f, 1f)).apply()
        }

    /** 壁纸版本号（变更后驱动缓存与预览刷新） */
    var wallpaperVersion: Long
        get() = prefs.getLong(KEY_WALLPAPER_VERSION, 0L)
        set(value) {
            prefs.edit().putLong(KEY_WALLPAPER_VERSION, value).apply()
        }

    /** 壁纸取景对齐（0 = 居中，1 = 靠上，2 = 靠下） */
    var wallpaperCropAlign: Int
        get() = prefs.getInt(KEY_WALLPAPER_CROP_ALIGN, 0).coerceIn(0, 2)
        set(value) {
            prefs.edit().putInt(KEY_WALLPAPER_CROP_ALIGN, value.coerceIn(0, 2)).apply()
        }

    /** 一键恢复外观与个性化页面全部默认值（不影响触感、词库与同步） */
    fun resetAppearanceDefaults() {
        prefs.edit()
            .putInt(KEY_KEYBOARD_HEIGHT, WanwenSpec.KEYBOARD_HEIGHT_DEFAULT_DP)
            .putInt(KEY_BOTTOM_AREA, WanwenSpec.BOTTOM_AREA_DEFAULT_DP)
            .putFloat(KEY_SIDE_PADDING, WanwenSpec.KEYBOARD_SIDE_PADDING_DP)
            .putFloat(KEY_GAP_H, WanwenSpec.KEY_GAP_H_DP)
            .putFloat(KEY_RADIUS, WanwenSpec.KEY_RADIUS_DP)
            .putFloat(KEY_KEY_FONT_SCALE, WanwenSpec.KEY_FONT_SCALE_DEFAULT)
            .putFloat(KEY_CANDIDATE_FONT_SCALE, WanwenSpec.CANDIDATE_FONT_SCALE_DEFAULT)
            .putString(KEY_KEY_FONT_WEIGHT, KeyFontWeight.REGULAR.key)
            .putString(KEY_KEY_CAP_STYLE, KeyCapStyle.STANDARD.key)
            .putBoolean(KEY_LETTER_CASE_FOLLOW_SHIFT, true)
            .putBoolean(KEY_SHOW_CORNER_HINTS, true)
            .putBoolean(KEY_SHUANGPIN_KEY_HINTS, true)
            .putString(KEY_THEME_MODE, ImeThemeMode.AUTO.key)
            .putString(KEY_DARK_STYLE, ImeDarkStyle.DARK.key)
            .putString(KEY_SURFACE_STYLE, ImeSurfaceStyle.DEFAULT.key)
            .putString(KEY_ACCENT_PRESET, AccentPreset.MINT.key)
            .putInt(KEY_CUSTOM_ACCENT, AccentPreset.MINT.argb)
            .putBoolean(KEY_WALLPAPER_ENABLED, false)
            .putFloat(KEY_WALLPAPER_BLUR_DP, ImeWallpaperLogic.BLUR_DEFAULT_DP)
            .putInt(KEY_WALLPAPER_DIM_PERCENT, ImeWallpaperLogic.DIM_DEFAULT_PERCENT)
            .putInt(KEY_WALLPAPER_KEY_ALPHA, ImeWallpaperLogic.KEY_ALPHA_DEFAULT)
            .putFloat(KEY_WALLPAPER_LUMA, 0.5f)
            .putInt(KEY_WALLPAPER_CROP_ALIGN, 0)
            .putLong(KEY_WALLPAPER_VERSION, System.currentTimeMillis())
            .apply()
    }

    /** 按键气泡（R-10），默认开 */
    var bubbleEnabled: Boolean
        get() = prefs.getBoolean(KEY_BUBBLE, true)
        set(value) {
            prefs.edit().putBoolean(KEY_BUBBLE, value).apply()
        }

    /** 按下形变（R-13），默认开 */
    var deformEnabled: Boolean
        get() = prefs.getBoolean(KEY_DEFORM, true)
        set(value) {
            prefs.edit().putBoolean(KEY_DEFORM, value).apply()
        }

    /**
     * 触控增强，默认开。
     *
     * 开：命中区在键帽外再扩半个键距（相邻键的兜底区在缝隙中点相接），贴边键扩到屏幕边；
     * 关：命中区就是键帽矩形本身。真相源在这里，键盘每次重排都读它。
     */
    var touchEnhance: Boolean
        get() = prefs.getBoolean(KEY_TOUCH_ENHANCE, true)
        set(value) {
            prefs.edit().putBoolean(KEY_TOUCH_ENHANCE, value).apply()
        }

    /**
     * 动态触控纠偏，**默认开**（alpha65 主人特别授权：E1 实测关闭 73.8% → 开启 83.8%、
     * 误杀率 0.0%，故从实验开关提升为默认体验）。
     *
     * 开：键帽内缩 3dp 的内核不可抢，非字母键帽直接保护，其余按「中心高斯 − 拼音先验」
     * 竞争（±1.5 / +0.8 / 0 / −0.5dp）；关：手势层完全走旧路径，手感与不开这个实验时
     * 逐点一致。
     */
    var touchBias: Boolean
        get() = prefs.getBoolean(KEY_TOUCH_BIAS, DEFAULT_TOUCH_BIAS)
        set(value) {
            prefs.edit().putBoolean(KEY_TOUCH_BIAS, value).apply()
        }

    /** 误触防护（T3.1 模式键快打防蹭锁），默认开启 */
    var touchGuard: Boolean
        get() = prefs.getBoolean(KEY_TOUCH_GUARD, true)
        set(value) {
            prefs.edit().putBoolean(KEY_TOUCH_GUARD, value).apply()
        }

    /** 落点联合纠错（alpha75 落点亚军参与 RIME 候选纠错），默认开启 */
    var jointCorrection: Boolean
        get() = prefs.getBoolean(KEY_JOINT_CORRECTION, true)
        set(value) {
            prefs.edit().putBoolean(KEY_JOINT_CORRECTION, value).apply()
        }

    /** 单手模式，默认关闭 */
    var oneHand: OneHandSetting
        get() = OneHandSetting.fromKey(prefs.getString(KEY_ONE_HAND, null))
        set(value) {
            prefs.edit().putString(KEY_ONE_HAND, value.key).apply()
        }

    /** 独立数字行（26 键顶部 1–0），默认关闭 */
    var numberRow: Boolean
        get() = prefs.getBoolean(KEY_NUMBER_ROW, false)
        set(value) {
            prefs.edit().putBoolean(KEY_NUMBER_ROW, value).apply()
        }

    /** 数字密码乱序键盘：输入数字密码时随机打乱 0–9 键位防窥屏，默认开启 */
    var passwordShuffleDigits: Boolean
        get() = prefs.getBoolean(KEY_PASSWORD_SHUFFLE_DIGITS, true)
        set(value) {
            prefs.edit().putBoolean(KEY_PASSWORD_SHUFFLE_DIGITS, value).apply()
        }

    /** 跨设备 E2EE 剪贴板同步开关，默认关闭 */
    var syncClipboard: Boolean
        get() = prefs.getBoolean(KEY_SYNC_CLIPBOARD, false)
        set(value) {
            prefs.edit().putBoolean(KEY_SYNC_CLIPBOARD, value).apply()
        }

    /** 同步口令（本地 Keystore 加密存储；用于派生 AES-256-GCM 密钥） */
    var syncPassphrase: String
        get() = com.osfans.trime.wanwen.account.SecretPrefs.getString(prefs, KEY_SYNC_PASSPHRASE)
        set(value) {
            com.osfans.trime.wanwen.account.SecretPrefs.putString(prefs, KEY_SYNC_PASSPHRASE, value)
        }

    /** 可选 WebDAV 同步地址（空 = 不用 WebDAV） */
    var webdavUrl: String
        get() = prefs.getString(KEY_WEBDAV_URL, "").orEmpty()
        set(value) {
            prefs.edit().putString(KEY_WEBDAV_URL, value.trim()).apply()
        }

    var webdavUser: String
        get() = prefs.getString(KEY_WEBDAV_USER, "").orEmpty()
        set(value) {
            prefs.edit().putString(KEY_WEBDAV_USER, value).apply()
        }

    var webdavPassword: String
        get() = com.osfans.trime.wanwen.account.SecretPrefs.getString(prefs, KEY_WEBDAV_PASSWORD)
        set(value) {
            com.osfans.trime.wanwen.account.SecretPrefs.putString(prefs, KEY_WEBDAV_PASSWORD, value)
        }

    /** 按键音效，默认关闭 */
    var keySoundEnabled: Boolean
        get() = prefs.getBoolean(KEY_SOUND, false)
        set(value) {
            prefs.edit().putBoolean(KEY_SOUND, value).apply()
        }

    /** 空格滑动光标，默认开启 */
    var spaceSlideCursor: Boolean
        get() = prefs.getBoolean(KEY_SPACE_SLIDE, true)
        set(value) {
            prefs.edit().putBoolean(KEY_SPACE_SLIDE, value).apply()
        }

    /** 退格左滑快删，默认开启 */
    var backspaceSwipeDelete: Boolean
        get() = prefs.getBoolean(KEY_BACKSPACE_SWIPE, true)
        set(value) {
            prefs.edit().putBoolean(KEY_BACKSPACE_SWIPE, value).apply()
        }

    /** 中英混输，默认开启 */
    var mixedInput: Boolean
        get() = prefs.getBoolean(KEY_MIXED_INPUT, true)
        set(value) {
            prefs.edit().putBoolean(KEY_MIXED_INPUT, value).apply()
        }

    /** 英文双空格句号，默认开启 */
    var doubleSpacePeriod: Boolean
        get() = prefs.getBoolean(KEY_DOUBLE_SPACE_PERIOD, true)
        set(value) {
            prefs.edit().putBoolean(KEY_DOUBLE_SPACE_PERIOD, value).apply()
        }

    /** 英文联想与补全（App 功能级开关；关闭时不进入英文 composing、不推英文候选），默认开启 */
    var englishSuggest: Boolean
        get() = prefs.getBoolean(KEY_ENGLISH_SUGGEST, DEFAULT_ENGLISH_SUGGEST)
        set(value) {
            prefs.edit().putBoolean(KEY_ENGLISH_SUGGEST, value).apply()
        }

    /** 英文选词自动补空格（从属英文联想与补全），默认开启 */
    var englishAutoSpace: Boolean
        get() = prefs.getBoolean(KEY_ENGLISH_AUTO_SPACE, DEFAULT_ENGLISH_AUTO_SPACE)
        set(value) {
            prefs.edit().putBoolean(KEY_ENGLISH_AUTO_SPACE, value).apply()
        }

    /** 英文句首自动大写，默认开启 */
    var englishAutoCap: Boolean
        get() = prefs.getBoolean(KEY_ENGLISH_AUTO_CAP, true)
        set(value) {
            prefs.edit().putBoolean(KEY_ENGLISH_AUTO_CAP, value).apply()
        }

    /** 英文纯字母模式（键盘快捷开关：暂停当前英文辅助项生效，不改写 App 各项配置），默认关闭 */
    var englishRawMode: Boolean
        get() = prefs.getBoolean(KEY_ENGLISH_RAW_MODE, DEFAULT_ENGLISH_RAW_MODE)
        set(value) {
            prefs.edit().putBoolean(KEY_ENGLISH_RAW_MODE, value).apply()
        }

    /** 退格优先关闭联想（不删字），默认开启 */
    var backspaceDismissPrediction: Boolean
        get() = prefs.getBoolean(KEY_BACKSPACE_DISMISS_PREDICTION, true)
        set(value) {
            prefs.edit().putBoolean(KEY_BACKSPACE_DISMISS_PREDICTION, value).apply()
        }

    /** 上下文候选优化（前文搭配重排 + 近期惯性 + 前文感知双轨纠错），默认开启 */
    var contextRerank: Boolean
        get() = prefs.getBoolean(KEY_CONTEXT_RERANK, true)
        set(value) {
            prefs.edit().putBoolean(KEY_CONTEXT_RERANK, value).apply()
        }

    /** 端侧神经语义重排主开关（关闭时下方神经子功能统一停用），默认开启 */
    var neuralRerank: Boolean
        get() = prefs.getBoolean(KEY_NEURAL_RERANK, true)
        set(value) {
            prefs.edit().putBoolean(KEY_NEURAL_RERANK, value).apply()
        }

    /** 统计语言模型上下文优化（控制 translator/contextual_suggestions），默认关闭 */
    var gramContextEnabled: Boolean
        get() = prefs.getBoolean(KEY_GRAM_CONTEXT_ENABLED, false)
        set(value) {
            prefs.edit().putBoolean(KEY_GRAM_CONTEXT_ENABLED, value).apply()
        }

    /** 是否在候选旁显示统计语言模型角标（雾蓝三柱），默认跟随旧总开关或开启 */
    var gramModelBadges: Boolean
        get() = prefs.getBoolean(KEY_GRAM_MODEL_BADGES, prefs.getBoolean(KEY_MODEL_BADGES, true))
        set(value) {
            prefs.edit().putBoolean(KEY_GRAM_MODEL_BADGES, value).apply()
        }

    /** 是否在候选旁显示神经语义模型角标（薄荷绿四芒星），默认跟随旧总开关或开启 */
    var neuralModelBadges: Boolean
        get() = prefs.getBoolean(KEY_NEURAL_MODEL_BADGES, prefs.getBoolean(KEY_MODEL_BADGES, true))
        set(value) {
            prefs.edit().putBoolean(KEY_NEURAL_MODEL_BADGES, value).apply()
        }

    /** 神经语义模型：4 字以上长句同音纠偏，默认开启 */
    var neuralLongEnabled: Boolean
        get() = prefs.getBoolean(KEY_NEURAL_LONG_ENABLED, true)
        set(value) {
            prefs.edit().putBoolean(KEY_NEURAL_LONG_ENABLED, value).apply()
        }

    /** 神经语义模型：结合光标前文的 1–3 字上下文消歧，默认开启 */
    var neuralContextEnabled: Boolean
        get() = prefs.getBoolean(KEY_NEURAL_CONTEXT_ENABLED, true)
        set(value) {
            prefs.edit().putBoolean(KEY_NEURAL_CONTEXT_ENABLED, value).apply()
        }

    /** 神经语义模型：空闲时对下一词联想做高稳重排，默认开启 */
    var neuralPredictionEnabled: Boolean
        get() = prefs.getBoolean(KEY_NEURAL_PREDICTION_ENABLED, true)
        set(value) {
            prefs.edit().putBoolean(KEY_NEURAL_PREDICTION_ENABLED, value).apply()
        }

    /** 神经语义模型：停止输入多少毫秒后触发计算（120 / 200 / 320 / 500 ms），默认 200 ms */
    var neuralIdleDelayMs: Int
        get() =
            com.osfans.trime.wanwen.predict.NeuralRerankPolicy.clampIdleDelayMs(
                prefs.getInt(KEY_NEURAL_IDLE_DELAY_MS, com.osfans.trime.wanwen.predict.NeuralRerankPolicy.DEFAULT_IDLE_DELAY_MS),
            )
        set(value) {
            prefs
                .edit()
                .putInt(KEY_NEURAL_IDLE_DELAY_MS, com.osfans.trime.wanwen.predict.NeuralRerankPolicy.clampIdleDelayMs(value))
                .apply()
        }

    /** 是否在候选栏显示双色模型角标（保留旧键兼容读取） */
    var modelBadges: Boolean
        get() = prefs.getBoolean(KEY_MODEL_BADGES, true)
        set(value) {
            prefs.edit().putBoolean(KEY_MODEL_BADGES, value).apply()
        }

    fun hasExplicitNeuralRerankSetting(): Boolean = prefs.contains(KEY_NEURAL_RERANK)

    /** 快捷计算器（= 后缀四则运算），默认开启 */
    var quickCalculator: Boolean
        get() = prefs.getBoolean(KEY_QUICK_CALC, true)
        set(value) {
            prefs.edit().putBoolean(KEY_QUICK_CALC, value).apply()
        }

    /** 表情面板入口，默认开启 */
    var emojiPanelEnabled: Boolean
        get() = prefs.getBoolean(KEY_EMOJI_PANEL, true)
        set(value) {
            prefs.edit().putBoolean(KEY_EMOJI_PANEL, value).apply()
        }

    /**
     * 云同步方式：closed（默认）/ wanwen / webdav。
     * 关闭时零请求、零报错；万文服务未登录或 WebDAV 未配置时由 UI 明确引导。
     */
    var syncMode: String
        get() =
            prefs.getString(KEY_SYNC_MODE, null)
                ?: if (prefs.getBoolean(KEY_SYNC_WEBDAV, false)) SYNC_MODE_WEBDAV else SYNC_MODE_CLOSED
        set(value) {
            prefs.edit().putString(KEY_SYNC_MODE, value).putBoolean(KEY_SYNC_WEBDAV, value == SYNC_MODE_WEBDAV).apply()
        }

    /** 兼容旧调用：true 等价于 WebDAV，false 等价于未选 WebDAV */
    var syncWebdav: Boolean
        get() = syncMode == SYNC_MODE_WEBDAV
        set(value) {
            if (value) syncMode = SYNC_MODE_WEBDAV
            else if (syncMode == SYNC_MODE_WEBDAV) syncMode = SYNC_MODE_WANWEN
        }

    /** 九键拼音（T9），默认关；关时仍是 26 键。 */
    var nineKey: Boolean
        get() = prefs.getBoolean(KEY_NINE_KEY, false)
        set(value) {
            prefs.edit().putBoolean(KEY_NINE_KEY, value).apply()
        }

    /** 模糊音（写 speller/algebra，改完要 deploy） */
    var fuzzy: Boolean
        get() = prefs.getBoolean(KEY_FUZZY, false)
        set(value) {
            prefs.edit().putBoolean(KEY_FUZZY, value).apply()
        }

    /** 纠错（translator/enable_correction，默认开，与 WanwenConfig 保持一致；改完要 deploy） */
    var correction: Boolean
        get() = prefs.getBoolean(KEY_CORRECTION, true)
        set(value) {
            prefs.edit().putBoolean(KEY_CORRECTION, value).apply()
        }

    /** 联想（旧档字段：真相源是 config.json 的 insert:predict，这里只做升级兼容） */
    var prediction: Boolean
        get() = prefs.getBoolean(KEY_PREDICTION, false)
        set(value) {
            prefs.edit().putBoolean(KEY_PREDICTION, value).apply()
        }

    /** 触感强度 */
    var hapticMode: HapticMode
        get() = HapticMode.fromKey(prefs.getString(KEY_HAPTIC, null))
        set(value) {
            prefs.edit().putString(KEY_HAPTIC, value.name).apply()
        }

    /** 振动兼容模式：开启后跳过原语通道直走 oneShot 脉冲 + 12ms 保底起振（适配部分无振感机型） */
    var hapticCompatMode: Boolean
        get() = prefs.getBoolean(KEY_HAPTIC_COMPAT, false)
        set(value) {
            prefs.edit().putBoolean(KEY_HAPTIC_COMPAT, value).apply()
        }

    /**
     * 记录剪贴板历史（R-41），默认关；关时「最近」只显示当前这一条。
     *
     * 关掉开关同时清掉落盘的历史——「不记录」必须立刻生效，不能等下一次复制才清。
     */
    var clipboardHistoryEnabled: Boolean
        get() = prefs.getBoolean(KEY_CLIP_HISTORY, false)
        set(value) {
            val editor = prefs.edit().putBoolean(KEY_CLIP_HISTORY, value)
            if (!value) editor.remove(KEY_CLIP_HISTORY_ITEMS)
            editor.apply()
        }

    /**
     * 「最近」页的剪贴板历史（只在开关打开时由面板写入，正文只留本机）。
     *
     * 存成一个字符串（[ClipboardHistory.encode]），不用 JSON 数组：正文里什么字符都可能有，
     * 分隔与转义自己做，读回来坏行也只是丢一条，不会让整份历史作废。
     */
    var clipboardHistory: List<String>
        get() =
            ClipboardHistory
                .decode(prefs.getString(KEY_CLIP_HISTORY_ITEMS, null))
                .take(WanwenSpec.CLIP_HISTORY_MAX)
        set(value) {
            val capped = value.take(WanwenSpec.CLIP_HISTORY_MAX)
            if (capped.isEmpty()) {
                prefs.edit().remove(KEY_CLIP_HISTORY_ITEMS).apply()
            } else {
                prefs.edit().putString(KEY_CLIP_HISTORY_ITEMS, ClipboardHistory.encode(capped)).apply()
            }
        }

    /** 幂等写入剪贴板历史（开关开启且非空白时落盘，供服务层、面板与 App 页面共用） */
    fun recordClipboardHistory(raw: String?): Boolean {
        if (!clipboardHistoryEnabled) return false
        val value = raw?.trim().orEmpty()
        if (value.isEmpty()) return false
        val current = clipboardHistory
        val history = ClipboardHistory().apply { load(current) }
        if (!history.add(value)) return false
        val next = history.snapshot()
        if (next == current) return false
        clipboardHistory = next
        return true
    }

    /**
     * 上一次提示过的剪贴板内容指纹（只存哈希，不存原文）。
     *
     * 用「有没有这个键」区分「从未提示」与「提示过哈希 0」，不拿 0 当哨兵。
     */
    var clipboardPromptedHash: Int?
        get() = if (prefs.contains(KEY_CLIP_PROMPTED)) prefs.getInt(KEY_CLIP_PROMPTED, 0) else null
        set(value) {
            if (value == null) {
                prefs.edit().remove(KEY_CLIP_PROMPTED).apply()
            } else {
                prefs.edit().putInt(KEY_CLIP_PROMPTED, value).apply()
            }
        }

    /** 常用语条数上限（R-42），10–50，默认 50 */
    var phraseLimit: Int
        get() =
            prefs.getInt(KEY_PHRASE_LIMIT, WanwenSpec.PHRASE_LIMIT_DEFAULT)
                .coerceIn(WanwenSpec.PHRASE_LIMIT_MIN, WanwenSpec.PHRASE_LIMIT_MAX)
        set(value) {
            prefs.edit()
                .putInt(
                    KEY_PHRASE_LIMIT,
                    value.coerceIn(WanwenSpec.PHRASE_LIMIT_MIN, WanwenSpec.PHRASE_LIMIT_MAX),
                )
                .apply()
        }

    /** 常用语：JSON 字符串数组，最新添加的在前；只有它落盘 */
    var phrases: List<String>
        get() {
            val raw = prefs.getString(KEY_PHRASES, null) ?: return emptyList()
            return runCatching {
                val array = JSONArray(raw)
                (0 until array.length()).mapNotNull { index ->
                    array.optString(index, "").takeIf { it.isNotBlank() }
                }
            }.getOrDefault(emptyList())
        }
        set(value) {
            val array = JSONArray()
            value.take(phraseLimit).forEach { array.put(it) }
            prefs.edit().putString(KEY_PHRASES, array.toString()).apply()
        }

    /** 存一条：重复的先挪到最前，超出上限挤掉最旧的（加锁防并发覆盖） */
    fun addPhrase(text: String): Boolean =
        synchronized(phraseLock) {
            val value = text.trim()
            if (value.isEmpty()) return false
            val list = phrases.toMutableList()
            list.removeAll { it == value }
            list.add(0, value)
            phrases = list
            true
        }

    /** 删一条 */
    fun removePhrase(text: String) =
        synchronized(phraseLock) {
            val list = phrases.toMutableList()
            if (list.removeAll { it == text }) phrases = list
        }

    /** 当前几何（喂给 [KeyLayout.place] 与设置页预览） */
    val geometry: KbdGeometry
        get() = KbdGeometry(sidePaddingDp, keyGapDp, WanwenSpec.KEY_GAP_V_DP, keyRadiusDp)

    // ---- 引导（R-30）----

    /** 引导两屏是否走完（跳过也算）；false 时启动进引导 */
    var onboardingDone: Boolean
        get() = prefs.getBoolean(KEY_ONBOARDING_DONE, false)
        set(value) {
            prefs.edit().putBoolean(KEY_ONBOARDING_DONE, value).apply()
        }

    // ---- 服务端（屏 7）----


    /** 自托管服务器地址；空 = 未配置。真相源在 [AccountStore]，登录页与设置页读写同一处 */
    var serverBaseUrl: String
        get() = account.baseUrl
        set(value) {
            account.baseUrl = value
        }

    /** 同步个人词库（R-65），默认开 */
    var syncPersonal: Boolean
        get() = prefs.getBoolean(KEY_SYNC_PERSONAL, true)
        set(value) {
            prefs.edit().putBoolean(KEY_SYNC_PERSONAL, value).apply()
        }

    /** 同步订阅词库，默认关（第三方词库许可未核清，默认不拉） */
    var syncSubscription: Boolean
        get() = prefs.getBoolean(KEY_SYNC_SUBSCRIPTION, false)
        set(value) {
            prefs.edit().putBoolean(KEY_SYNC_SUBSCRIPTION, value).apply()
        }

    /** 同步常用语，默认开 */
    var syncPhrase: Boolean
        get() = prefs.getBoolean(KEY_SYNC_PHRASE, true)
        set(value) {
            prefs.edit().putBoolean(KEY_SYNC_PHRASE, value).apply()
        }

    /**
     * 全局「允许联网功能」总开关（新装默认关闭 = 纯离线）。
     *
     * 覆盖范围：应用/词库/模型在线更新、AI 改写翻译（LLM）、在线语音识别（ASR）与云同步。
     * 老版本升级兼容：若从未显式写入此键，但用户已主动开启任意在线服务，则自动视为已开启。
     */
    var onlineFeaturesEnabled: Boolean
        get() {
            if (prefs.contains(KEY_ONLINE_FEATURES)) {
                return prefs.getBoolean(KEY_ONLINE_FEATURES, false)
            }
            return prefs.getBoolean(KEY_ASR_ONLINE, false) ||
                prefs.getBoolean(KEY_LLM_ENABLED, false) ||
                (prefs.getString(KEY_SYNC_MODE, null)?.let { it != SYNC_MODE_CLOSED } == true) ||
                prefs.getBoolean(KEY_SYNC_WEBDAV, false)
        }
        set(value) {
            prefs.edit().putBoolean(KEY_ONLINE_FEATURES, value).apply()
        }

    /** Wi-Fi 下自动检查应用/词库/模型更新（默认关闭，且受 [onlineFeaturesEnabled] 约束） */
    var autoCheckUpdate: Boolean
        get() {
            if (!onlineFeaturesEnabled) return false
            return if (prefs.contains(KEY_AUTO_CHECK_UPDATE)) {
                prefs.getBoolean(KEY_AUTO_CHECK_UPDATE, false)
            } else {
                prefs.getBoolean(KEY_DICT_AUTO_CHECK_UPDATE, false)
            }
        }
        set(value) {
            prefs.edit()
                .putBoolean(KEY_AUTO_CHECK_UPDATE, value)
                .putBoolean(KEY_DICT_AUTO_CHECK_UPDATE, value)
                .apply()
        }

    /** GitHub 加速线路模式（默认直连） */
    var githubMirrorMode: com.osfans.trime.wanwen.net.GitHubMirrorMode
        get() = com.osfans.trime.wanwen.net.GitHubMirrorMode.fromKey(prefs.getString(KEY_GITHUB_MIRROR_MODE, null))
        set(value) {
            prefs.edit().putString(KEY_GITHUB_MIRROR_MODE, value.key).apply()
        }

    /** 应用更新通道（正式版 / Beta / 测试版；未显式设置时随当前 versionName 自动推导） */
    var updateChannel: com.osfans.trime.wanwen.net.UpdateChannel
        get() {
            val raw = prefs.getString(KEY_UPDATE_CHANNEL, null)
            return if (raw != null) {
                com.osfans.trime.wanwen.net.UpdateChannel.fromKey(raw)
            } else {
                com.osfans.trime.wanwen.net.UpdateChannel.defaultForVersionName(appVersionName)
            }
        }
        set(value) {
            prefs.edit().putString(KEY_UPDATE_CHANNEL, value.key).apply()
        }

    /** 自定义 HTTPS GitHub 加速镜像前缀 */
    var githubMirrorCustomUrl: String
        get() = prefs.getString(KEY_GITHUB_MIRROR_CUSTOM, "").orEmpty()
        set(value) {
            prefs.edit().putString(KEY_GITHUB_MIRROR_CUSTOM, value.trim()).apply()
        }

    /** 后台检查发现的最新版 versionCode（仅作轻量提示，绝不静默下载安装） */
    var lastFoundAppVersionCode: Int
        get() = prefs.getInt(KEY_LAST_FOUND_APP_VERSION_CODE, 0)
        set(value) {
            prefs.edit().putInt(KEY_LAST_FOUND_APP_VERSION_CODE, value.coerceAtLeast(0)).apply()
        }

    /** 后台检查发现的最新版 versionName（首页更新横幅展示） */
    var lastFoundAppVersionName: String
        get() = prefs.getString(KEY_LAST_FOUND_APP_VERSION_NAME, "").orEmpty()
        set(value) {
            prefs.edit().putString(KEY_LAST_FOUND_APP_VERSION_NAME, value.trim()).apply()
        }

    /** 后台检查发现的最新版更新摘要（首页更新横幅展示） */
    var lastFoundAppChangelog: String
        get() = prefs.getString(KEY_LAST_FOUND_APP_CHANGELOG, "").orEmpty()
        set(value) {
            prefs.edit().putString(KEY_LAST_FOUND_APP_CHANGELOG, value.trim()).apply()
        }

    /** 用户在首页横幅点击「稍后」忽略的 versionCode（避免同一版本反复打扰） */
    var ignoredAppVersionCode: Int
        get() = prefs.getInt(KEY_IGNORED_APP_VERSION_CODE, 0)
        set(value) {
            prefs.edit().putInt(KEY_IGNORED_APP_VERSION_CODE, value.coerceAtLeast(0)).apply()
        }

    /** 后台检查发现的可更新语法模型数量（仅作轻量提示，绝不静默下载大模型） */
    var lastFoundModelUpdateCount: Int
        get() = prefs.getInt(KEY_LAST_FOUND_MODEL_UPDATE_COUNT, 0)
        set(value) {
            prefs.edit().putInt(KEY_LAST_FOUND_MODEL_UPDATE_COUNT, value.coerceAtLeast(0)).apply()
        }

    /** 上次检查应用更新的时间戳（毫秒，0 = 未检查） */
    var appLastCheckAt: Long
        get() = prefs.getLong(KEY_APP_LAST_CHECK_AT, 0L)
        set(value) {
            prefs.edit().putLong(KEY_APP_LAST_CHECK_AT, value.coerceAtLeast(0L)).apply()
        }

    /** 上次检查语法模型更新的时间戳（毫秒，0 = 未检查） */
    var modelLastCheckAt: Long
        get() = prefs.getLong(KEY_MODEL_LAST_CHECK_AT, 0L)
        set(value) {
            prefs.edit().putLong(KEY_MODEL_LAST_CHECK_AT, value.coerceAtLeast(0L)).apply()
        }

    /** 汇总上次任意在线检查的时间戳（兼容旧读点，取三域最大值） */
    var lastOnlineUpdateCheckAt: Long
        get() =
            maxOf(
                prefs.getLong(KEY_LAST_ONLINE_UPDATE_CHECK_AT, 0L),
                appLastCheckAt,
                dictLastCheckAt,
                modelLastCheckAt,
            )
        set(value) {
            prefs.edit().putLong(KEY_LAST_ONLINE_UPDATE_CHECK_AT, value.coerceAtLeast(0L)).apply()
        }

    /** 词库自动检查更新（统一委托给 [autoCheckUpdate]，避免双键漂移） */
    var dictAutoCheckUpdate: Boolean
        get() = autoCheckUpdate
        set(value) {
            autoCheckUpdate = value
        }

    /** 上次检查词库更新的时间戳（毫秒，0 = 未检查） */
    var dictLastCheckAt: Long
        get() = prefs.getLong(KEY_DICT_LAST_CHECK_AT, 0L)
        set(value) {
            prefs.edit().putLong(KEY_DICT_LAST_CHECK_AT, value).apply()
        }

    /** 内置词库在线更新清单地址（默认指向官方开源词库索引） */
    var dictUpdateManifestUrl: String
        get() = prefs.getString(KEY_DICT_MANIFEST_URL, DEFAULT_DICT_MANIFEST_URL).orEmpty().ifBlank { DEFAULT_DICT_MANIFEST_URL }
        set(value) {
            prefs.edit().putString(KEY_DICT_MANIFEST_URL, value.trim()).apply()
        }

    /** 在线语音识别，默认关 */
    var asrOnline: Boolean
        get() = prefs.getBoolean(KEY_ASR_ONLINE, false)
        set(value) {
            prefs.edit().putBoolean(KEY_ASR_ONLINE, value).apply()
        }

    /** OpenAI 兼容的识别接口地址，如 `https://example.com/v1`；空 = 没配 */
    var asrBaseUrl: String
        get() = prefs.getString(KEY_ASR_BASE_URL, "").orEmpty()
        set(value) {
            prefs.edit().putString(KEY_ASR_BASE_URL, value).apply()
        }

    /** 接口密钥；局域网自建服务多半不校验，允许留空（Keystore AES-GCM 加密存储） */
    var asrApiKey: String
        get() = com.osfans.trime.wanwen.account.SecretPrefs.getString(prefs, KEY_ASR_API_KEY)
        set(value) {
            com.osfans.trime.wanwen.account.SecretPrefs.putString(prefs, KEY_ASR_API_KEY, value)
        }

    /** 模型名，如 `whisper-1` / `sensevoice` */
    var asrModel: String
        get() = prefs.getString(KEY_ASR_MODEL, "").orEmpty()
        set(value) {
            prefs.edit().putString(KEY_ASR_MODEL, value).apply()
        }

    /** 语音是否使用独立接口（默认关闭 = 与文本重写共用通用接口） */
    var asrUseIndependent: Boolean
        get() = prefs.getBoolean(KEY_ASR_USE_INDEPENDENT, false)
        set(value) {
            prefs.edit().putBoolean(KEY_ASR_USE_INDEPENDENT, value).apply()
        }

    /** 独立语音接口地址；空 = 仍复用通用接口 */
    var asrIndependentBaseUrl: String
        get() = prefs.getString(KEY_ASR_INDEPENDENT_BASE_URL, "").orEmpty()
        set(value) {
            prefs.edit().putString(KEY_ASR_INDEPENDENT_BASE_URL, value.trim()).apply()
        }

    /** 独立语音接口密钥（Keystore AES-GCM 加密存储，绝不进 config.json） */
    var asrIndependentApiKey: String
        get() = com.osfans.trime.wanwen.account.SecretPrefs.getString(prefs, KEY_ASR_INDEPENDENT_API_KEY)
        set(value) {
            com.osfans.trime.wanwen.account.SecretPrefs.putString(prefs, KEY_ASR_INDEPENDENT_API_KEY, value.trim())
        }

    /** 实际用于语音识别的地址：独立接口开启且已填地址时优先 */
    val asrEffectiveBaseUrl: String
        get() = if (asrUseIndependent && asrIndependentBaseUrl.isNotBlank()) asrIndependentBaseUrl else asrBaseUrl

    /** 实际用于语音识别的密钥：独立接口开启且已填密钥时优先 */
    val asrEffectiveApiKey: String
        get() = if (asrUseIndependent && asrIndependentApiKey.isNotBlank()) asrIndependentApiKey else asrApiKey

    /** AI 重写与翻译（LLM）开关，默认关 */
    var llmEnabled: Boolean
        get() = prefs.getBoolean(KEY_LLM_ENABLED, false)
        set(value) {
            prefs.edit().putBoolean(KEY_LLM_ENABLED, value).apply()
        }

    /** 对话模型名，如 `gpt-4o-mini` / `deepseek-chat` */
    var llmModel: String
        get() = prefs.getString(KEY_LLM_MODEL, "").orEmpty()
        set(value) {
            prefs.edit().putString(KEY_LLM_MODEL, value.trim()).apply()
        }

    /** 默认翻译目标语言 id（TranslateLanguage.id） */
    var aiTargetLang: String
        get() = prefs.getString(KEY_AI_TARGET_LANG, "en").orEmpty().ifBlank { "en" }
        set(value) {
            prefs.edit().putString(KEY_AI_TARGET_LANG, value.trim()).apply()
        }

    /**
     * 悬浮键盘窗口左上角的 x / y（px，相对屏幕左上角）；-1 = 没存过，按默认位置摆。
     *
     * 只记位置，不记「开没开」：开关状态一律以窗口真的挂没挂上 WindowManager 为准，
     * 存一个本地布尔值会出现「开关是开的、屏幕上什么都没有」的假象。
     */
    var floatingX: Int
        get() = prefs.getInt(KEY_FLOATING_X, -1)
        set(value) {
            prefs.edit().putInt(KEY_FLOATING_X, value).apply()
        }

    var floatingY: Int
        get() = prefs.getInt(KEY_FLOATING_Y, -1)
        set(value) {
            prefs.edit().putInt(KEY_FLOATING_Y, value).apply()
        }

    /** 悬浮键盘缩放比例（默认 1.0，范围 0.78–1.22），与窗口底角拖拽缩放双向同步 */
    var floatingScale: Float
        get() =
            prefs.getFloat(KEY_FLOATING_SCALE, FloatingKeyboardSpec.DEFAULT_SCALE)
                .coerceIn(FloatingKeyboardSpec.MIN_SCALE, FloatingKeyboardSpec.MAX_SCALE)
        set(value) {
            val clamped = value.coerceIn(FloatingKeyboardSpec.MIN_SCALE, FloatingKeyboardSpec.MAX_SCALE)
            prefs.edit().putFloat(KEY_FLOATING_SCALE, clamped).apply()
        }

    /** 悬浮键盘离屏幕安全边缘的留白（dp，默认 12，范围 4–28） */
    var floatingMarginDp: Int
        get() =
            prefs.getInt(KEY_FLOATING_MARGIN_DP, FloatingKeyboardSpec.WINDOW_MARGIN_DP.toInt())
                .coerceIn(FloatingKeyboardSpec.MIN_MARGIN_DP, FloatingKeyboardSpec.MAX_MARGIN_DP)
        set(value) {
            val clamped = value.coerceIn(FloatingKeyboardSpec.MIN_MARGIN_DP, FloatingKeyboardSpec.MAX_MARGIN_DP)
            prefs.edit().putInt(KEY_FLOATING_MARGIN_DP, clamped).apply()
        }

    /** 恢复悬浮键盘默认位置、缩放与边距 */
    fun resetFloatingDefaults() {
        prefs.edit()
            .putInt(KEY_FLOATING_X, -1)
            .putInt(KEY_FLOATING_Y, -1)
            .putFloat(KEY_FLOATING_SCALE, FloatingKeyboardSpec.DEFAULT_SCALE)
            .putInt(KEY_FLOATING_MARGIN_DP, FloatingKeyboardSpec.WINDOW_MARGIN_DP.toInt())
            .apply()
    }

    /**
     * 横屏进入输入框时**自动**弹悬浮键盘，默认开。
     *
     * 横屏用普通键盘会占掉下半屏，正文只剩一条缝；浮窗右对齐、半屏宽，打字时还看得见内容。
     * 用户在键盘选择里把「悬浮键盘」关掉 → 这里置 false 并留在普通键盘，自动逻辑不再把它弹回来。
     */
    var landscapeAutoFloating: Boolean
        get() = prefs.getBoolean(KEY_LANDSCAPE_AUTO_FLOATING, DEFAULT_LANDSCAPE_AUTO_FLOATING)
        set(value) {
            prefs.edit().putBoolean(KEY_LANDSCAPE_AUTO_FLOATING, value).apply()
        }

    /** 横屏非悬浮 26 键 / 密码键盘启用左右分体布局，默认开启 */
    var landscapeSplitKeyboard: Boolean
        get() = prefs.getBoolean(KEY_LANDSCAPE_SPLIT_KEYBOARD, DEFAULT_LANDSCAPE_SPLIT_KEYBOARD)
        set(value) {
            prefs.edit().putBoolean(KEY_LANDSCAPE_SPLIT_KEYBOARD, value).apply()
        }

    /**
     * 恢复默认：只清本页管的那几项。
     *
     * 以前是整份 `clear()`——引导进度、方案选择、服务器地址都在同一个文件里，
     * 一并清掉会让用户下次启动又回到引导三屏。
     *
     * 语音那几项（开关 / 地址 / 密钥 / 模型名）**故意不在这里**：「恢复默认」是给手感与
     * 外观用的，顺手把 API 密钥删掉等于让用户重填一遍，不是他按这个按钮的意图。
     */
    fun reset() {
        prefs.edit()
            .remove(KEY_KEYBOARD_HEIGHT)
            .remove(KEY_BOTTOM_AREA)
            .remove(KEY_SIDE_PADDING)
            .remove(KEY_GAP_H)
            .remove(KEY_RADIUS)
            .remove(KEY_BUBBLE)
            .remove(KEY_DEFORM)
            .remove(KEY_TOUCH_ENHANCE)
            .remove(KEY_TOUCH_BIAS)
            .remove(KEY_NINE_KEY)
            .remove(KEY_ONE_HAND)
            .remove(KEY_NUMBER_ROW)
            .remove(KEY_FUZZY)
            .remove(KEY_CORRECTION)
            .remove(KEY_PREDICTION)
            .remove(KEY_HAPTIC)
            .remove(KEY_HAPTIC_COMPAT)
            .remove(KEY_CLIP_HISTORY)
            .remove(KEY_CLIP_HISTORY_ITEMS)
            .remove(KEY_CLIP_PROMPTED)
            .remove(KEY_PHRASE_LIMIT)
            .apply()
    }

    companion object {
        private val phraseLock = Any()

        const val PREFS_NAME = "wanwen_settings"

        const val KEY_KEYBOARD_HEIGHT = "keyboard_height_dp"
        const val KEY_BOTTOM_AREA = "bottom_area_dp"
        const val KEY_SIDE_PADDING = "side_padding_dp"
        const val KEY_GAP_H = "key_gap_h_dp"
        const val KEY_RADIUS = "key_radius_dp"
        const val KEY_BUBBLE = "bubble_enabled"
        const val KEY_DEFORM = "deform_enabled"
        const val KEY_TOUCH_ENHANCE = "touch_enhance"
        const val KEY_TOUCH_BIAS = "touch_bias"
        const val KEY_TOUCH_GUARD = "touch_guard"
        const val KEY_JOINT_CORRECTION = "joint_correction"

        /** C1：alpha65 特别授权默认开启动态纠偏 */
        const val DEFAULT_TOUCH_BIAS = true
        const val DEFAULT_LANDSCAPE_AUTO_FLOATING = true
        const val DEFAULT_LANDSCAPE_SPLIT_KEYBOARD = true
        const val KEY_NINE_KEY = "nine_key"
        const val KEY_ONE_HAND = "one_hand"
        const val KEY_NUMBER_ROW = "number_row"
        const val KEY_SYNC_CLIPBOARD = "sync_clipboard"
        const val KEY_SYNC_PASSPHRASE = "sync_passphrase"
        const val KEY_WEBDAV_URL = "webdav_url"
        const val KEY_WEBDAV_USER = "webdav_user"
        const val KEY_WEBDAV_PASSWORD = "webdav_password"
        const val KEY_SOUND = "key_sound_enabled"
        const val KEY_SPACE_SLIDE = "space_slide_cursor"
        const val KEY_BACKSPACE_SWIPE = "backspace_swipe_delete"
        const val KEY_DOUBLE_SPACE_PERIOD = "double_space_period"
        const val KEY_ENGLISH_SUGGEST = "english_suggest"
        const val DEFAULT_ENGLISH_SUGGEST = true
        const val KEY_ENGLISH_AUTO_SPACE = "english_auto_space"
        const val DEFAULT_ENGLISH_AUTO_SPACE = true
        const val KEY_ENGLISH_AUTO_CAP = "english_auto_cap"
        const val KEY_ENGLISH_RAW_MODE = "english_raw_mode"
        const val DEFAULT_ENGLISH_RAW_MODE = false
        const val KEY_BACKSPACE_DISMISS_PREDICTION = "backspace_dismiss_prediction"
        const val KEY_CONTEXT_RERANK = "context_rerank"
        const val KEY_NEURAL_RERANK = "neural_rerank"
        const val KEY_GRAM_CONTEXT_ENABLED = "gram_context_enabled"
        const val KEY_GRAM_MODEL_BADGES = "gram_model_badges"
        const val KEY_NEURAL_MODEL_BADGES = "neural_model_badges"
        const val KEY_NEURAL_LONG_ENABLED = "neural_long_enabled"
        const val KEY_NEURAL_CONTEXT_ENABLED = "neural_context_enabled"
        const val KEY_NEURAL_PREDICTION_ENABLED = "neural_prediction_enabled"
        const val KEY_NEURAL_IDLE_DELAY_MS = "neural_idle_delay_ms"
        const val KEY_MODEL_BADGES = "model_badges"
        const val KEY_QUICK_CALC = "quick_calculator"
        const val KEY_EMOJI_PANEL = "emoji_panel_enabled"
        const val KEY_SYNC_WEBDAV = "sync_webdav"
        const val KEY_SYNC_MODE = "sync_mode"
        const val SYNC_MODE_CLOSED = "closed"
        const val SYNC_MODE_WANWEN = "wanwen"
        const val SYNC_MODE_WEBDAV = "webdav"
        const val KEY_MIXED_INPUT = "mixed_input"
        const val KEY_FUZZY = "fuzzy"
        const val KEY_CORRECTION = "correction"
        const val KEY_PREDICTION = "prediction"
        const val KEY_HAPTIC = "haptic_mode"
        const val KEY_HAPTIC_COMPAT = "haptic_compat_mode"
        const val KEY_CLIP_HISTORY = "clipboard_history"
        const val KEY_CLIP_HISTORY_ITEMS = "clipboard_history_items"
        const val KEY_CLIP_PROMPTED = "clipboard_prompted_hash"
        const val KEY_PHRASE_LIMIT = "phrase_limit"
        const val KEY_PHRASES = "phrases"
        const val KEY_ONBOARDING_DONE = "onboarding_done"
        const val KEY_SYNC_PERSONAL = "sync_personal"
        const val KEY_SYNC_SUBSCRIPTION = "sync_subscription"
        const val KEY_SYNC_PHRASE = "sync_phrase"
        const val KEY_ASR_ONLINE = "asr_online"
        const val KEY_ASR_BASE_URL = "asr_base_url"
        const val KEY_ASR_API_KEY = "asr_api_key"
        const val KEY_ASR_MODEL = "asr_model"
        const val KEY_ASR_USE_INDEPENDENT = "asr_use_independent"
        const val KEY_ASR_INDEPENDENT_BASE_URL = "asr_independent_base_url"
        const val KEY_ASR_INDEPENDENT_API_KEY = "asr_independent_api_key"
        const val KEY_LLM_ENABLED = "llm_enabled"
        const val KEY_LLM_MODEL = "llm_model"
        const val KEY_AI_TARGET_LANG = "ai_target_lang"
        const val KEY_FLOATING_X = "floating_x_px"
        const val KEY_FLOATING_Y = "floating_y_px"
        const val KEY_FLOATING_SCALE = "floating_scale"
        const val KEY_FLOATING_MARGIN_DP = "floating_margin_dp"
        const val KEY_LANDSCAPE_AUTO_FLOATING = "landscape_auto_floating"
        const val KEY_LANDSCAPE_SPLIT_KEYBOARD = "landscape_split_keyboard"
        const val KEY_ONLINE_FEATURES = "online_features_enabled"
        const val KEY_AUTO_CHECK_UPDATE = "auto_check_update"
        const val KEY_GITHUB_MIRROR_MODE = "github_mirror_mode"
        const val KEY_GITHUB_MIRROR_CUSTOM = "github_mirror_custom_url"
        const val KEY_UPDATE_CHANNEL = "update_channel"
        const val KEY_LAST_FOUND_APP_VERSION_CODE = "last_found_app_version_code"
        const val KEY_LAST_FOUND_APP_VERSION_NAME = "last_found_app_version_name"
        const val KEY_LAST_FOUND_APP_CHANGELOG = "last_found_app_changelog"
        const val KEY_IGNORED_APP_VERSION_CODE = "ignored_app_version_code"
        const val KEY_LAST_FOUND_MODEL_UPDATE_COUNT = "last_found_model_update_count"
        const val KEY_LAST_ONLINE_UPDATE_CHECK_AT = "last_online_update_check_at"
        const val KEY_APP_LAST_CHECK_AT = "app_last_check_at"
        const val KEY_MODEL_LAST_CHECK_AT = "model_last_check_at"
        const val KEY_DICT_AUTO_CHECK_UPDATE = "dict_auto_check_update"
        const val KEY_DICT_LAST_CHECK_AT = "dict_last_check_at"
        const val KEY_DICT_MANIFEST_URL = "dict_manifest_url"
        const val KEY_PASSWORD_SHUFFLE_DIGITS = "password_shuffle_digits"
        const val KEY_KEY_FONT_SCALE = "key_font_scale"
        const val KEY_CANDIDATE_FONT_SCALE = "candidate_font_scale"
        const val KEY_KEY_FONT_WEIGHT = "key_font_weight"
        const val KEY_KEY_CAP_STYLE = "key_cap_style"
        const val KEY_LETTER_CASE_FOLLOW_SHIFT = "letter_case_follow_shift"
        const val KEY_SHOW_CORNER_HINTS = "show_key_corner_hints"
        const val KEY_SHUANGPIN_KEY_HINTS = "shuangpin_key_hints"
        const val KEY_THEME_MODE = "ime_theme_mode"
        const val KEY_DARK_STYLE = "ime_dark_style"
        const val KEY_TOP_BAR_ACTIONS = "ime_top_bar_actions"
        const val KEY_SURFACE_STYLE = "ime_surface_style"
        const val KEY_ACCENT_PRESET = "ime_accent_preset"
        const val KEY_CUSTOM_ACCENT = "ime_custom_accent"
        const val KEY_WALLPAPER_ENABLED = "ime_wallpaper_enabled"
        const val KEY_WALLPAPER_BLUR_DP = "ime_wallpaper_blur_dp"
        const val KEY_WALLPAPER_DIM_PERCENT = "ime_wallpaper_dim_percent"
        const val KEY_WALLPAPER_KEY_ALPHA = "ime_wallpaper_key_alpha"
        const val KEY_WALLPAPER_LUMA = "ime_wallpaper_luma"
        const val KEY_WALLPAPER_VERSION = "ime_wallpaper_version"
        const val KEY_WALLPAPER_CROP_ALIGN = "ime_wallpaper_crop_align"
        /** 内置词库在线更新清单默认 URL（唯一真相源：[com.osfans.trime.wanwen.net.GitHubMirror.DICT_UPDATE_MANIFEST_URL]） */
        const val DEFAULT_DICT_MANIFEST_URL =
            com.osfans.trime.wanwen.net.GitHubMirror.DICT_UPDATE_MANIFEST_URL

        private val SILENT_RUNTIME_KEYS =
            setOf(
                KEY_CLIP_PROMPTED,
                KEY_FLOATING_X,
                KEY_FLOATING_Y,
                KEY_LAST_FOUND_APP_VERSION_CODE,
                KEY_LAST_FOUND_APP_VERSION_NAME,
                KEY_LAST_FOUND_APP_CHANGELOG,
                KEY_IGNORED_APP_VERSION_CODE,
                KEY_LAST_FOUND_MODEL_UPDATE_COUNT,
                KEY_LAST_ONLINE_UPDATE_CHECK_AT,
                KEY_APP_LAST_CHECK_AT,
                KEY_MODEL_LAST_CHECK_AT,
                KEY_DICT_LAST_CHECK_AT,
            )

        internal fun isSilentRuntimeKey(key: String?): Boolean {
            if (key.isNullOrEmpty()) return false
            return key in SILENT_RUNTIME_KEYS
        }
    }
}
