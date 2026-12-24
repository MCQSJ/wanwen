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

    /** 服务器地址的真相源（登录页与设置页共用） */
    private val account = AccountStore(context.applicationContext)

    private val listeners = java.util.concurrent.CopyOnWriteArrayList<() -> Unit>()
    private val listenerLock = Any()

    private val prefListener =
        SharedPreferences.OnSharedPreferenceChangeListener { _, _ ->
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

    /** 按键音效，默认开启 */
    var keySoundEnabled: Boolean
        get() = prefs.getBoolean(KEY_SOUND, true)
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

    /** 英文句首自动大写，默认开启 */
    var englishAutoCap: Boolean
        get() = prefs.getBoolean(KEY_ENGLISH_AUTO_CAP, true)
        set(value) {
            prefs.edit().putBoolean(KEY_ENGLISH_AUTO_CAP, value).apply()
        }

    /** 退格优先关闭联想（不删字），默认关闭 */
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

    /** 词库自动检查更新（仅覆盖内置基础词库、自带扩展词库、通用联想词库及已订阅的远程词库），默认开 */
    var dictAutoCheckUpdate: Boolean
        get() = prefs.getBoolean(KEY_DICT_AUTO_CHECK_UPDATE, true)
        set(value) {
            prefs.edit().putBoolean(KEY_DICT_AUTO_CHECK_UPDATE, value).apply()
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
     * 读取持久化保存的 EMA 拇指落点校准（按竖屏 / 横屏分槽存 dp，重启不丢）。
     */
    fun loadTouchCalibration(
        landscape: Boolean,
        density: Float,
        slot: com.osfans.trime.wanwen.touch.TouchCalibrationSlot =
            com.osfans.trime.wanwen.touch.TouchCalibrationSlot.LETTERS,
    ): com.osfans.trime.wanwen.touch.ThumbOffsetCalibrator.State? {
        if (density <= 0f) return null
        val prefix = calibrationPrefix(landscape, slot)
        val leftN = prefs.getInt("${prefix}ln", 0)
        val rightN = prefs.getInt("${prefix}rn", 0)
        if (leftN <= 0 && rightN <= 0) return null
        return com.osfans.trime.wanwen.touch.ThumbOffsetCalibrator.State(
            leftDx = prefs.getFloat("${prefix}ldx", 0f) * density,
            leftDy = prefs.getFloat("${prefix}ldy", 0f) * density,
            leftSamples = leftN,
            rightDx = prefs.getFloat("${prefix}rdx", 0f) * density,
            rightDy = prefs.getFloat("${prefix}rdy", 0f) * density,
            rightSamples = rightN,
        )
    }

    fun saveTouchCalibration(
        landscape: Boolean,
        density: Float,
        state: com.osfans.trime.wanwen.touch.ThumbOffsetCalibrator.State,
        slot: com.osfans.trime.wanwen.touch.TouchCalibrationSlot =
            com.osfans.trime.wanwen.touch.TouchCalibrationSlot.LETTERS,
    ) {
        if (density <= 0f) return
        val prefix = calibrationPrefix(landscape, slot)
        prefs.edit()
            .putFloat("${prefix}ldx", state.leftDx / density)
            .putFloat("${prefix}ldy", state.leftDy / density)
            .putInt("${prefix}ln", state.leftSamples)
            .putFloat("${prefix}rdx", state.rightDx / density)
            .putFloat("${prefix}rdy", state.rightDy / density)
            .putInt("${prefix}rn", state.rightSamples)
            .apply()
    }

    private fun calibrationPrefix(
        landscape: Boolean,
        slot: com.osfans.trime.wanwen.touch.TouchCalibrationSlot,
    ): String {
        val port = if (landscape) KEY_CAL_LAND_PREFIX else KEY_CAL_PORT_PREFIX
        return if (slot == com.osfans.trime.wanwen.touch.TouchCalibrationSlot.T9) {
            "${port}t9_"
        } else {
            port
        }
    }

    fun clearTouchCalibration(
        slot: com.osfans.trime.wanwen.touch.TouchCalibrationSlot? = null,
    ) {
        val edit = prefs.edit()
        val t9Port = "${KEY_CAL_PORT_PREFIX}t9_"
        val t9Land = "${KEY_CAL_LAND_PREFIX}t9_"
        val prefixes =
            when (slot) {
                com.osfans.trime.wanwen.touch.TouchCalibrationSlot.LETTERS ->
                    listOf(KEY_CAL_PORT_PREFIX, KEY_CAL_LAND_PREFIX)
                com.osfans.trime.wanwen.touch.TouchCalibrationSlot.T9 -> listOf(t9Port, t9Land)
                null -> listOf(KEY_CAL_PORT_PREFIX, KEY_CAL_LAND_PREFIX, t9Port, t9Land)
            }
        for (prefix in prefixes) {
            edit.remove("${prefix}ldx")
                .remove("${prefix}ldy")
                .remove("${prefix}ln")
                .remove("${prefix}rdx")
                .remove("${prefix}rdy")
                .remove("${prefix}rn")
        }
        edit.apply()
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
        const val KEY_ENGLISH_AUTO_CAP = "english_auto_cap"
        const val KEY_BACKSPACE_DISMISS_PREDICTION = "backspace_dismiss_prediction"
        const val KEY_CONTEXT_RERANK = "context_rerank"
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
        const val KEY_DICT_AUTO_CHECK_UPDATE = "dict_auto_check_update"
        const val KEY_DICT_LAST_CHECK_AT = "dict_last_check_at"
        const val KEY_DICT_MANIFEST_URL = "dict_manifest_url"
        const val KEY_PASSWORD_SHUFFLE_DIGITS = "password_shuffle_digits"
        const val DEFAULT_DICT_MANIFEST_URL = ""
        private const val KEY_CAL_PORT_PREFIX = "touch_cal_p_"
        private const val KEY_CAL_LAND_PREFIX = "touch_cal_l_"
    }
}
