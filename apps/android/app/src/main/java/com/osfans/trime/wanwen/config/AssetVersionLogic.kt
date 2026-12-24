/*
 * SPDX-FileCopyrightText: 2026 Wanwen IME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.wanwen.config

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/** 随包资产版本清单（对应 `assets/shared/bundled-versions.json`） */
data class BundledVersions(
    val version: String = "",
    val dictsVersion: String = "",
    val predictVersion: String = "",
    val modelVersion: String = "",
    val modelFile: String = "",
    val files: Map<String, String> = emptyMap(),
) {
    fun versionForTarget(targetRelPath: String): String {
        val normalized = targetRelPath.replace('\\', '/').trimStart('/')
        return files[normalized]
            ?: if (normalized == "predict/word-next.tsv") predictVersion.ifBlank { version } else dictsVersion.ifBlank { version }
    }
}

/** 词库或模型的当前生效版本信息 */
data class EffectiveVersion(
    val version: String,
    val isOta: Boolean,
    val updatedAt: Long = 0L,
) {
    fun displayTag(): String = AssetVersionLogic.formatVersionTag(version, isOta)
}

/**
 * 纯 Kotlin 版本比较与随包/云端生命周期裁决逻辑（严禁 import android.*）。
 *
 * 规则：
 * 1. 版本号按 `.` 拆段做数值比较（支持 `2026.12.27`、`2026.12.27.1`、`1.0.0`、`v2026.12.27`）；
 * 2. App 覆盖升级时：若随包版本 >= 已下载的云端 OTA 版本（或旧 OTA 缺失版本号），清除旧 OTA 回切到新版随包资产；
 * 3. 在线检查更新时：若双方版本号均非空，必须同时满足 `remote > local` 且 `sha256` 不同才算新版，防止云端旧版倒退覆盖。
 */
object AssetVersionLogic {
    fun normalizeVersion(raw: String?): String =
        raw.orEmpty().trim().removePrefix("v").removePrefix("V").trim()

    fun compareVersions(
        a: String,
        b: String,
    ): Int {
        val normA = normalizeVersion(a)
        val normB = normalizeVersion(b)
        if (normA.isEmpty() && normB.isEmpty()) return 0
        if (normA.isEmpty()) return -1
        if (normB.isEmpty()) return 1
        val segA = normA.split('.').map { it.takeWhile { ch -> ch.isDigit() }.toLongOrNull() ?: 0L }
        val segB = normB.split('.').map { it.takeWhile { ch -> ch.isDigit() }.toLongOrNull() ?: 0L }
        val maxLen = maxOf(segA.size, segB.size)
        for (i in 0 until maxLen) {
            val va = segA.getOrElse(i) { 0L }
            val vb = segB.getOrElse(i) { 0L }
            if (va != vb) return va.compareTo(vb)
        }
        return 0
    }

    /** App 启动对账：当随包版本 >= 云端 OTA 版本（或 OTA 未记录版本号）时清除过期 OTA 覆写 */
    fun shouldClearOtaOverride(
        bundledVersion: String,
        otaVersion: String?,
    ): Boolean {
        val bundled = normalizeVersion(bundledVersion)
        if (bundled.isEmpty()) return false
        val ota = normalizeVersion(otaVersion)
        if (ota.isEmpty()) return true
        return compareVersions(bundled, ota) >= 0
    }

    /** 在线更新判定：杜绝云端旧版覆盖随包新版 */
    fun isRemoteNewer(
        remoteVersion: String,
        localVersion: String,
        remoteSha: String,
        localSha: String,
    ): Boolean {
        val rSha = remoteSha.trim().lowercase()
        val lSha = localSha.trim().lowercase()
        if (rSha.isEmpty()) return false
        if (lSha.isNotEmpty() && rSha == lSha) return false
        val rVer = normalizeVersion(remoteVersion)
        val lVer = normalizeVersion(localVersion)
        if (rVer.isNotEmpty() && lVer.isNotEmpty()) {
            return compareVersions(rVer, lVer) > 0
        }
        return true
    }

    fun parseBundledVersions(jsonText: String): BundledVersions {
        val root = runCatching { Json.parseToJsonElement(jsonText) as? JsonObject }.getOrNull() ?: return BundledVersions()
        fun str(key: String): String = (root[key] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
        val filesObj = root["files"] as? JsonObject
        val files =
            if (filesObj != null) {
                LinkedHashMap<String, String>(filesObj.size).apply {
                    for ((k, v) in filesObj) {
                        val ver = (v as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
                        if (ver.isNotEmpty()) put(k.replace('\\', '/').trimStart('/'), ver)
                    }
                }
            } else {
                emptyMap()
            }
        val version = str("version")
        return BundledVersions(
            version = version,
            dictsVersion = str("dicts_version").ifBlank { version },
            predictVersion = str("predict_version").ifBlank { version },
            modelVersion = str("model_version").ifBlank { version },
            modelFile = str("model_file"),
            files = files,
        )
    }

    fun formatVersionTag(
        version: String,
        isOta: Boolean,
    ): String {
        val source = if (isOta) "已更新" else "内置"
        val clean = normalizeVersion(version)
        return if (clean.isNotEmpty()) "$clean · $source" else source
    }
}
