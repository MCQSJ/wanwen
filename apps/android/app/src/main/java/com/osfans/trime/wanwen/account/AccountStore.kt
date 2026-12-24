/*
 * SPDX-FileCopyrightText: 2026 Wanwen IME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.wanwen.account

import android.content.Context
import android.content.SharedPreferences
import android.os.Build
import org.json.JSONArray
import java.util.UUID

/**
 * 账号状态：服务器地址、登录令牌、用户资料、权限、设备标识。
 *
 * 全部落在 `SharedPreferences("wanwen_account")`，键名只出现在本文件里。
 * **未登录也能打字**——这里没有令牌不代表输入法不可用，只代表同步与 AI 不可用。
 *
 * 服务器地址是**唯一真相源**：设置页旧「服务端」页的地址框读写的也是这几项
 * （`WanwenSettings.serverBaseUrl` 转发到这里），全应用只有一处存地址。
 */
class AccountStore(
    context: Context,
) {
    private val app = context.applicationContext

    private val prefs: SharedPreferences =
        app.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    /** 服务器地址；空 = 只用本机，不发任何请求 */
    var baseUrl: String
        get() = prefs.getString(KEY_BASE_URL, "").orEmpty().trim().trimEnd('/')
        set(value) {
            prefs.edit().putString(KEY_BASE_URL, value.trim().trimEnd('/')).apply()
        }

    /** 登录令牌；空 = 未登录（Android Keystore AES-GCM 加密存储） */
    var token: String
        get() = SecretPrefs.getString(prefs, KEY_TOKEN)
        set(value) {
            SecretPrefs.putString(prefs, KEY_TOKEN, value)
        }

    var userId: String
        get() = prefs.getString(KEY_USER_ID, "").orEmpty()
        set(value) {
            prefs.edit().putString(KEY_USER_ID, value).apply()
        }

    var username: String
        get() = prefs.getString(KEY_USERNAME, "").orEmpty()
        set(value) {
            prefs.edit().putString(KEY_USERNAME, value).apply()
        }

    /** 角色：admin / user */
    var role: String
        get() = prefs.getString(KEY_ROLE, "").orEmpty()
        set(value) {
            prefs.edit().putString(KEY_ROLE, value).apply()
        }

    /** 组名（契约 `user.group.name`）：界面「我的」里显示的就是它 */
    var groupName: String
        get() = prefs.getString(KEY_GROUP_NAME, "").orEmpty()
        set(value) {
            prefs.edit().putString(KEY_GROUP_NAME, value).apply()
        }

    /** 权限键集合，存 JSON 数组；`*` 表示全开 */
    var permissions: Set<String>
        get() {
            val raw = prefs.getString(KEY_PERMISSIONS, null) ?: return emptySet()
            return runCatching {
                val array = JSONArray(raw)
                (0 until array.length()).mapNotNull { index -> array.optString(index, "").ifBlank { null } }.toSet()
            }.getOrDefault(emptySet())
        }
        set(value) {
            val array = JSONArray()
            value.sorted().forEach { array.put(it) }
            prefs.edit().putString(KEY_PERMISSIONS, array.toString()).apply()
        }

    /**
     * 设备标识：首次取时生成一个 UUID 并落盘。
     *
     * 服务端用它区分「这台手机」，与用户名解耦——换账号不换设备号。
     */
    val deviceUid: String
        get() =
            synchronized(uidLock) {
                val existing = prefs.getString(KEY_DEVICE_UID, null)
                if (!existing.isNullOrBlank()) return existing
                val created = UUID.randomUUID().toString()
                prefs.edit().putString(KEY_DEVICE_UID, created).apply()
                created
            }

    /** 设备名：用户改过就用改过的，没改过用机型 */
    var deviceName: String
        get() = prefs.getString(KEY_DEVICE_NAME, null)?.takeIf { it.isNotBlank() } ?: Build.MODEL.orEmpty()
        set(value) {
            prefs.edit().putString(KEY_DEVICE_NAME, value.trim()).apply()
        }

    /** 上次同步成功的时刻（毫秒）；0 = 从未同步 */
    var lastSyncAt: Long
        get() = prefs.getLong(KEY_LAST_SYNC_AT, 0L)
        set(value) {
            prefs.edit().putLong(KEY_LAST_SYNC_AT, value).apply()
        }

    /** 上次同步失败的原因；空 = 上次是成功的（或还没同步过） */
    var lastSyncError: String
        get() = prefs.getString(KEY_LAST_SYNC_ERROR, "").orEmpty()
        set(value) {
            prefs.edit().putString(KEY_LAST_SYNC_ERROR, value).apply()
        }

    /** 同步「配置」这一项（几何与效果键）；词库 / 常用语沿用 [com.osfans.trime.wanwen.WanwenSettings] 的两个开关 */
    var syncConfig: Boolean
        get() = prefs.getBoolean(KEY_SYNC_CONFIG, true)
        set(value) {
            prefs.edit().putBoolean(KEY_SYNC_CONFIG, value).apply()
        }

    /** 今日统计是否已经上报过（按本地日期去重） */
    var lastIngestedDate: String
        get() = prefs.getString(KEY_LAST_INGESTED_DATE, "").orEmpty()
        set(value) {
            prefs.edit().putString(KEY_LAST_INGESTED_DATE, value).apply()
        }

    val isLoggedIn: Boolean get() = token.isNotEmpty() && baseUrl.isNotEmpty()

    /** 权限判定：`*` 全开；其余按键名精确匹配 */
    fun hasPermission(key: String): Boolean {
        val granted = permissions
        return granted.contains("*") || granted.contains(key)
    }

    /** 登录 / 注册成功后单事务原子写入整份会话（避免新 baseUrl + 旧 token 的撕裂状态） */
    fun saveSession(
        baseUrl: String,
        token: String,
        userId: String,
        username: String,
        role: String,
        groupName: String,
        permissions: Set<String>,
    ) {
        val editor =
            prefs.edit()
                .putString(KEY_BASE_URL, baseUrl.trim().trimEnd('/'))
                .putString(KEY_USER_ID, userId)
                .putString(KEY_USERNAME, username)
                .putString(KEY_ROLE, role)
                .putString(KEY_GROUP_NAME, groupName)
                .putString(
                    KEY_PERMISSIONS,
                    JSONArray().also { array -> permissions.sorted().forEach { array.put(it) } }.toString(),
                )
                .remove(KEY_LAST_SYNC_ERROR)
        SecretPrefs.putInto(editor, KEY_TOKEN, token)
        editor.apply()
    }

    /** 退出登录：只清会话与当日上报去重标记，**保留**服务器地址与设备号（下次登录不用重填） */
    fun logout() {
        prefs.edit()
            .remove(KEY_TOKEN)
            .remove(KEY_USER_ID)
            .remove(KEY_USERNAME)
            .remove(KEY_ROLE)
            .remove(KEY_GROUP_NAME)
            .remove(KEY_PERMISSIONS)
            .remove(KEY_LAST_SYNC_AT)
            .remove(KEY_LAST_SYNC_ERROR)
            .remove(KEY_LAST_INGESTED_DATE)
            .apply()
    }

    /**
     * 旧版设置页把地址存在 `wanwen_settings/server_base_url`；首次读到空地址时搬过来。
     *
     * 只搬一次：搬完就删旧键，之后两边不会再各存一份。
     */
    fun migrateLegacyBaseUrl() {
        if (baseUrl.isNotEmpty()) return
        val legacy =
            app.getSharedPreferences(WanwenSettingsPrefs, Context.MODE_PRIVATE)
                .getString(WanwenSettingsKey, null)
                ?.trim()
                .orEmpty()
        if (legacy.isEmpty()) return
        baseUrl = legacy
        app.getSharedPreferences(WanwenSettingsPrefs, Context.MODE_PRIVATE)
            .edit()
            .remove(WanwenSettingsKey)
            .apply()
    }

    init {
        // 老版本把地址存在设置页的 prefs 里：谁先构造都能搬到新家，不用等用户去打开登录页
        migrateLegacyBaseUrl()
    }

    companion object {
        private val uidLock = Any()

        const val PREFS_NAME = "wanwen_account"

        const val KEY_BASE_URL = "base_url"
        const val KEY_TOKEN = "token"
        const val KEY_USER_ID = "user_id"
        const val KEY_USERNAME = "username"
        const val KEY_ROLE = "role"
        const val KEY_GROUP_NAME = "group_name"
        const val KEY_PERMISSIONS = "permissions"
        const val KEY_DEVICE_UID = "device_uid"
        const val KEY_DEVICE_NAME = "device_name"
        const val KEY_LAST_SYNC_AT = "last_sync_at"
        const val KEY_LAST_SYNC_ERROR = "last_sync_error"
        const val KEY_SYNC_CONFIG = "sync_config"
        const val KEY_LAST_INGESTED_DATE = "last_ingested_date"

        /** 权限键：同步配置 / 词库 / 常用语，AI 统一通道，统计上报 */
        const val PERM_SYNC_CONFIG = "sync.config"
        const val PERM_SYNC_DICT = "sync.dict"
        const val PERM_SYNC_PHRASES = "sync.phrases"
        const val PERM_STATS_VIEW = "stats.view"
        const val PERM_LLM_PROXY = "llm.proxy"

        /** 旧版设置页的 prefs（只用于搬家） */
        private const val WanwenSettingsPrefs = "wanwen_settings"
        private const val WanwenSettingsKey = "server_base_url"
    }
}
