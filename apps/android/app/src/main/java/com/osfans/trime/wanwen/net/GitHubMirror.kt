/*
 * SPDX-FileCopyrightText: 2026 Wanwen IME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.wanwen.net

import java.net.URI

/** GitHub 加速线路模式（纯静态 Release 下载，无自建域名依赖） */
enum class GitHubMirrorMode(
    val key: String,
    val label: String,
    val prefix: String,
) {
    DIRECT("direct", "GitHub 直连", ""),
    GH_PROXY("gh_proxy", "镜像线路 1", "https://gh-proxy.com/"),
    GH_FAST("gh_fast", "镜像线路 2", "https://ghfast.top/"),
    CUSTOM("custom", "自定义镜像", ""),
    ;

    companion object {
        fun fromKey(raw: String?): GitHubMirrorMode =
            entries.firstOrNull { it.key == raw } ?: DIRECT
    }
}

/** 应用更新通道：正式版走 /releases/latest/，Beta 与测试版走固定指针 Tag */
enum class UpdateChannel(
    val key: String,
    val label: String,
    val manifestUrl: String,
) {
    STABLE(
        "stable",
        "正式版",
        "https://github.com/MCQSJ/wanwen/releases/latest/download/app-latest.json",
    ),
    BETA(
        "beta",
        "Beta 版",
        "https://github.com/MCQSJ/wanwen/releases/download/channel-beta/app-latest.json",
    ),
    ALPHA(
        "alpha",
        "测试版",
        "https://github.com/MCQSJ/wanwen/releases/download/channel-alpha/app-latest.json",
    ),
    ;

    companion object {
        fun fromKey(raw: String?): UpdateChannel =
            entries.firstOrNull { it.key == raw } ?: STABLE

        fun defaultForVersionName(versionName: String): UpdateChannel {
            val lower = versionName.lowercase()
            return when {
                "alpha" in lower || "dev" in lower || "nightly" in lower -> ALPHA
                "beta" in lower || "rc" in lower -> BETA
                else -> STABLE
            }
        }
    }
}

/**
 * 纯 Kotlin GitHub 官方下载与加速镜像 URL 重写器。
 *
 * 正式发布物走 `/releases/latest/download/` 静态资产，Beta/测试版走固定指针 Tag，
 * 不消耗 `api.github.com` 限流；重写仅限于 `https://github.com/` 与
 * `https://raw.githubusercontent.com/`，自定义镜像强制 `https://` 且非法前缀安全回退直连 URL。
 */
object GitHubMirror {
    const val APP_REPO = "MCQSJ/wanwen"
    const val DICTS_REPO = "MCQSJ/wanwen-dicts"

    val APP_UPDATE_MANIFEST_URL: String = UpdateChannel.STABLE.manifestUrl
    const val DICT_UPDATE_MANIFEST_URL =
        "https://github.com/MCQSJ/wanwen-dicts/releases/latest/download/dicts-manifest.json"
    const val DICT_STORE_MANIFEST_URL =
        "https://github.com/MCQSJ/wanwen-dicts/releases/latest/download/store-dicts-manifest.json"
    const val MODEL_UPDATE_MANIFEST_URL =
        "https://github.com/MCQSJ/wanwen-dicts/releases/latest/download/models-manifest.json"

    private val GITHUB_HOSTS = setOf("github.com", "raw.githubusercontent.com")

    fun isValidCustomPrefix(raw: String): Boolean {
        val trimmed = raw.trim()
        if (trimmed.isEmpty() || trimmed.any { it.isWhitespace() }) return false
        if (!trimmed.lowercase().startsWith("https://")) return false
        val uri = runCatching { URI(trimmed) }.getOrNull() ?: return false
        if (uri.host.isNullOrBlank()) return false
        if (!uri.userInfo.isNullOrEmpty()) return false
        return true
    }

    fun normalizePrefix(raw: String): String {
        val trimmed = raw.trim()
        return if (trimmed.endsWith('/')) trimmed else "$trimmed/"
    }

    fun isGitHubDownloadUrl(rawUrl: String): Boolean {
        val uri = runCatching { URI(rawUrl.trim()) }.getOrNull() ?: return false
        if (!uri.scheme.equals("https", ignoreCase = true)) return false
        val host = uri.host?.lowercase() ?: return false
        return host in GITHUB_HOSTS
    }

    fun rewriteUrl(
        rawUrl: String,
        mode: GitHubMirrorMode,
        customPrefix: String = "",
    ): String {
        val trimmed = rawUrl.trim()
        if (mode == GitHubMirrorMode.DIRECT || !isGitHubDownloadUrl(trimmed)) return trimmed
        val prefix =
            when (mode) {
                GitHubMirrorMode.DIRECT -> return trimmed
                GitHubMirrorMode.GH_PROXY, GitHubMirrorMode.GH_FAST -> mode.prefix
                GitHubMirrorMode.CUSTOM -> {
                    if (!isValidCustomPrefix(customPrefix)) return trimmed
                    normalizePrefix(customPrefix)
                }
            }
        return "$prefix$trimmed"
    }

    /** 线路连通性测速目标：复用恒为非 prerelease Latest 的词库清单（3.7KB，避免仅存在 beta 时 404） */
    fun probeTarget(
        mode: GitHubMirrorMode,
        customPrefix: String = "",
    ): String = rewriteUrl(DICT_UPDATE_MANIFEST_URL, mode, customPrefix)
}
