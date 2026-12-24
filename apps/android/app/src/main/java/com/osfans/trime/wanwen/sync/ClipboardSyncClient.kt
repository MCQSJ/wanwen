/*
 * SPDX-FileCopyrightText: 2026 Wanwen IME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.wanwen.sync

import com.osfans.trime.wanwen.WanwenSettings
import com.osfans.trime.wanwen.account.AccountStore
import com.osfans.trime.wanwen.net.WanwenApi
import org.json.JSONObject

/**
 * 跨设备 E2EE 剪贴板同步（alpha76）。明文绝不离开设备；借键盘开合窗口触发，零后台常驻。
 */
object ClipboardSyncClient {
    private const val PATH = "clipboard.wanwen"
    private const val API_KIND = "clipboard"

    private fun webdav(settings: WanwenSettings): WebDavClient? {
        val url = settings.webdavUrl
        if (url.isBlank()) return null
        return WebDavClient(url, settings.webdavUser, settings.webdavPassword, HttpWebDavTransport(1500))
    }

    /** 推送一次（异步调用方负责线程）；严格服从 syncMode，跳过敏感/密码框/超长文本 */
    fun push(
        settings: WanwenSettings,
        account: AccountStore,
        text: String?,
        sensitive: Boolean,
        passwordField: Boolean,
        nowMs: Long = System.currentTimeMillis(),
    ): Boolean {
        val mode = settings.syncMode
        if (!settings.onlineFeaturesEnabled || mode == WanwenSettings.SYNC_MODE_CLOSED || !settings.syncClipboard) return false
        val pass = settings.syncPassphrase
        if (pass.isEmpty()) return false
        if (E2eeBox.shouldSkipClipboard(text, sensitive, passwordField)) return false
        val sealed = E2eeBox.sealClipboard(text!!, pass, nowMs) ?: return false
        if (mode == WanwenSettings.SYNC_MODE_WEBDAV) {
            val dav = webdav(settings) ?: return false
            val body = JSONObject().put("sealed", sealed).toString().toByteArray(Charsets.UTF_8)
            return dav.put(PATH, body)
        }
        if (mode != WanwenSettings.SYNC_MODE_WANWEN || !account.isLoggedIn) return false
        return runCatching {
            val api = WanwenApi(account.baseUrl, account.token)
            val doc = api.syncGet(API_KIND)
            val next = JSONObject(doc.payload.toString()).put("sealed", sealed)
            api.syncPut(API_KIND, next, doc.version).ok
        }.getOrDefault(false)
    }

    /** 拉取一次：严格服从 syncMode；断网/超时静默放弃；过期 10 分钟 TTL 返回 null */
    fun pull(
        settings: WanwenSettings,
        account: AccountStore,
        nowMs: Long = System.currentTimeMillis(),
    ): String? {
        val mode = settings.syncMode
        if (!settings.onlineFeaturesEnabled || mode == WanwenSettings.SYNC_MODE_CLOSED || !settings.syncClipboard) return null
        val pass = settings.syncPassphrase
        if (pass.isEmpty()) return null
        val sealed =
            runCatching {
                when (mode) {
                    WanwenSettings.SYNC_MODE_WEBDAV -> {
                        val dav = webdav(settings) ?: return null
                        val bytes = dav.get(PATH) ?: return null
                        JSONObject(String(bytes, Charsets.UTF_8)).optString("sealed", "")
                    }
                    WanwenSettings.SYNC_MODE_WANWEN -> {
                        if (!account.isLoggedIn) return null
                        val api = WanwenApi(account.baseUrl, account.token)
                        openCatching { api.syncGet(API_KIND).payload.optString("sealed", "") } ?: ""
                    }
                    else -> ""
                }
            }.getOrDefault("")
        if (sealed.isBlank()) return null
        return E2eeBox.openClipboard(sealed, pass, nowMs)
    }

    // 极简包装，避免 JVM 单测里碰 org.json 桩
    private inline fun <T> openCatching(block: () -> T): T? = runCatching(block).getOrNull()
}
