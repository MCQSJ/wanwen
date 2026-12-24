/*
 * SPDX-FileCopyrightText: 2026 Wanwen IME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.wanwen.config

import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import com.osfans.trime.wanwen.WanwenSettings
import com.osfans.trime.wanwen.net.GitHubMirror
import com.osfans.trime.wanwen.net.HttpStatusException
import com.osfans.trime.wanwen.net.UpdateHttpClient
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull
import timber.log.Timber
import java.io.File
import java.security.MessageDigest

/** 单个 ABI 的 APK 发行资产（强制 HTTPS + 64 位 SHA-256） */
data class AppApkAsset(
    val abi: String,
    val url: String,
    val sha256: String,
    val sizeBytes: Long = 0L,
)

/** 应用更新清单（对应 `MCQSJ/wanwen` Release `app-latest.json`） */
data class AppReleaseManifest(
    val versionCode: Int,
    val versionName: String,
    val publishedAt: String,
    val minAndroidSdk: Int,
    val changelog: String,
    val apks: List<AppApkAsset>,
)

/** 纯 Kotlin 应用更新清单解析与判定逻辑（JVM 单测直接覆盖） */
object AppUpdateLogic {
    private val SHA256_REGEX = Regex("^[0-9a-f]{64}$")

    fun parseLatestJson(jsonText: String): AppReleaseManifest? {
        val root = runCatching { Json.parseToJsonElement(jsonText) as? JsonObject }.getOrNull() ?: return null
        fun str(obj: JsonObject, key: String, def: String = ""): String =
            (obj[key] as? JsonPrimitive)?.contentOrNull?.trim() ?: def

        val versionCode = (root["version_code"] as? JsonPrimitive)?.intOrNull ?: return null
        val versionName = str(root, "version_name")
        if (versionCode <= 0 || versionName.isEmpty()) return null
        val publishedAt = str(root, "published_at")
        val minSdk = (root["min_android_sdk"] as? JsonPrimitive)?.intOrNull?.coerceAtLeast(1) ?: 21
        val changelog = str(root, "changelog")
        val rawApks = root["apks"] as? JsonArray ?: return null
        val apks = ArrayList<AppApkAsset>(rawApks.size)
        for (i in 0 until rawApks.size) {
            val obj = rawApks[i] as? JsonObject ?: continue
            val abi = str(obj, "abi")
            val url = str(obj, "url")
            val sha = str(obj, "sha256").lowercase()
            val sizeBytes = (obj["size_bytes"] as? JsonPrimitive)?.longOrNull?.coerceAtLeast(0L) ?: 0L
            if (abi.isEmpty() || !url.lowercase().startsWith("https://")) continue
            if (!SHA256_REGEX.matches(sha)) continue
            apks += AppApkAsset(abi = abi, url = url, sha256 = sha, sizeBytes = sizeBytes)
        }
        if (apks.isEmpty()) return null
        return AppReleaseManifest(
            versionCode = versionCode,
            versionName = versionName,
            publishedAt = publishedAt,
            minAndroidSdk = minSdk,
            changelog = changelog,
            apks = apks,
        )
    }

    fun selectApkForAbis(
        manifest: AppReleaseManifest,
        supportedAbis: List<String>,
    ): AppApkAsset? {
        for (abi in supportedAbis) {
            manifest.apks.firstOrNull { it.abi.equals(abi, ignoreCase = true) }?.let { return it }
        }
        return manifest.apks.firstOrNull { it.abi.equals("universal", ignoreCase = true) }
    }

    fun isNewerVersion(
        manifest: AppReleaseManifest,
        currentVersionCode: Int,
        currentSdk: Int,
    ): Boolean = manifest.versionCode > currentVersionCode && currentSdk >= manifest.minAndroidSdk
}

/**
 * 应用本体在线更新引擎（方案 2：应用内下载 + SHA-256 + 同签名证书指纹双重校验 + FileProvider 安装）。
 *
 * - 受 [WanwenSettings.onlineFeaturesEnabled] 严格门控，关闭时零网络请求；
 * - 所有 GitHub 地址自动经 [GitHubMirror.rewriteUrl] 支持直连 / 加速镜像 / 自定义 HTTPS 镜像；
 * - 下载失败、哈希不符或签名证书不匹配时立即删除临时文件，绝不拉起安装器。
 */
object AppUpdateManager {
    private const val UPDATES_DIR = "updates"
    private const val MAX_MANIFEST_BYTES = 1024 * 1024
    private const val MAX_APK_BYTES = 260L * 1024 * 1024
    private const val USER_AGENT = "WanwenIME-AppUpdater/1.0"

    fun updatesDir(context: Context): File = File(context.applicationContext.cacheDir, UPDATES_DIR).apply { mkdirs() }

    /** 启动时静默清理旧 APK 缓存，不占设备存储 */
    fun cleanupStaleApks(context: Context) {
        runCatching {
            val dir = File(context.applicationContext.cacheDir, UPDATES_DIR)
            if (!dir.isDirectory) return
            dir.listFiles()?.forEach { file ->
                if (file.isFile && (file.name.endsWith(".apk") || file.name.endsWith(".part"))) {
                    file.delete()
                }
            }
        }
    }

    fun currentVersionCode(context: Context): Int =
        runCatching {
            val info = context.packageManager.getPackageInfo(context.packageName, 0)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                info.longVersionCode.toInt()
            } else {
                @Suppress("DEPRECATION")
                info.versionCode
            }
        }.getOrDefault(0)

    fun currentVersionName(context: Context): String =
        runCatching {
            context.packageManager.getPackageInfo(context.packageName, 0).versionName.orEmpty()
        }.getOrDefault("")

    fun checkLatest(context: Context): Result<AppReleaseManifest> =
        runCatching {
            val app = context.applicationContext
            val settings = WanwenSettings(app)
            if (!settings.onlineFeaturesEnabled) {
                error("当前处于纯离线模式，请先开启在线功能")
            }
            val channel = settings.updateChannel
            val url =
                GitHubMirror.rewriteUrl(
                    channel.manifestUrl,
                    settings.githubMirrorMode,
                    settings.githubMirrorCustomUrl,
                )
            val json =
                try {
                    UpdateHttpClient.fetchTextHttps(url, MAX_MANIFEST_BYTES, USER_AGENT)
                } catch (e: HttpStatusException) {
                    if (e.code == 404) {
                        error("${channel.label}通道暂无已发布版本")
                    }
                    throw e
                }
            AppUpdateLogic.parseLatestJson(json) ?: error("更新清单格式无效或缺少合法安装包")
        }

    fun downloadAndVerify(
        context: Context,
        asset: AppApkAsset,
        versionCode: Int,
        onProgress: (downloadedBytes: Long, totalBytes: Long) -> Unit = { _, _ -> },
    ): Result<File> =
        runCatching {
            val app = context.applicationContext
            val settings = WanwenSettings(app)
            if (!settings.onlineFeaturesEnabled) {
                error("当前处于纯离线模式，请先开启在线功能")
            }
            val dir = updatesDir(app)
            val requiredBytes = maxOf(asset.sizeBytes, 50L * 1024 * 1024) * 2 + 32L * 1024 * 1024
            if (!UpdateHttpClient.hasEnoughStorage(dir, requiredBytes)) {
                error("设备可用存储空间不足，无法下载安装包")
            }
            val partFile = File(dir, "wanwen-v$versionCode.apk.part")
            val finalFile = File(dir, "wanwen-v$versionCode.apk")
            if (partFile.exists()) partFile.delete()
            if (finalFile.exists()) finalFile.delete()

            val downloadUrl =
                GitHubMirror.rewriteUrl(
                    asset.url,
                    settings.githubMirrorMode,
                    settings.githubMirrorCustomUrl,
                )
            val actualSha =
                try {
                    UpdateHttpClient.streamDownloadWithSha256(
                        startUrl = downloadUrl,
                        target = partFile,
                        expectedSize = asset.sizeBytes,
                        maxBytes = MAX_APK_BYTES,
                        userAgent = USER_AGENT,
                        onProgress = onProgress,
                    )
                } catch (e: Exception) {
                    partFile.delete()
                    throw e
                }
            if (!actualSha.equals(asset.sha256, ignoreCase = true)) {
                partFile.delete()
                error("安装包 SHA-256 校验失败，已自动删除")
            }
            if (!verifyApkSignatureMatchesCurrentApp(app, partFile)) {
                partFile.delete()
                error("安装包签名证书与当前应用不一致，已拒绝安装")
            }
            if (!partFile.renameTo(finalFile)) {
                partFile.copyTo(finalFile, overwrite = true)
                partFile.delete()
            }
            finalFile
        }

    fun canInstallPackages(context: Context): Boolean =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            runCatching { context.packageManager.canRequestPackageInstalls() }.getOrDefault(false)
        } else {
            true
        }

    fun installPermissionIntent(context: Context): Intent =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Intent(
                Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                Uri.parse("package:${context.packageName}"),
            )
        } else {
            Intent(Settings.ACTION_SECURITY_SETTINGS)
        }

    fun launchInstaller(
        context: Context,
        apkFile: File,
    ): Result<Unit> =
        runCatching {
            val uri =
                FileProvider.getUriForFile(
                    context,
                    "${context.packageName}.fileprovider",
                    apkFile,
                )
            val intent =
                Intent(Intent.ACTION_VIEW).apply {
                    setDataAndType(uri, "application/vnd.android.package-archive")
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
            context.startActivity(intent)
        }

    /** 测速探测：委托给 [UpdateHttpClient] */
    fun probeLatencyMs(url: String): Result<Long> = UpdateHttpClient.probeLatencyMs(url, USER_AGENT)

    /** 比对下载 APK 与当前已安装应用的签名证书 SHA-256 指纹集合 */
    private fun verifyApkSignatureMatchesCurrentApp(
        context: Context,
        apkFile: File,
    ): Boolean =
        runCatching {
            val pm = context.packageManager
            val flags =
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    PackageManager.GET_SIGNING_CERTIFICATES
                } else {
                    @Suppress("DEPRECATION")
                    PackageManager.GET_SIGNATURES
                }
            val currentInfo = pm.getPackageInfo(context.packageName, flags)
            val archiveInfo = pm.getPackageArchiveInfo(apkFile.absolutePath, flags) ?: return@runCatching false
            val currentHashes = extractCertSha256Set(currentInfo)
            val archiveHashes = extractCertSha256Set(archiveInfo)
            currentHashes.isNotEmpty() && archiveHashes.isNotEmpty() && currentHashes == archiveHashes
        }.onFailure { Timber.w(it, "apk signature verification failed") }
            .getOrDefault(false)

    private fun extractCertSha256Set(info: PackageInfo): Set<String> {
        val sigs =
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                val signingInfo = info.signingInfo ?: return emptySet()
                if (signingInfo.hasMultipleSigners()) signingInfo.apkContentsSigners else signingInfo.signingCertificateHistory
            } else {
                @Suppress("DEPRECATION")
                info.signatures
            } ?: return emptySet()
        return sigs.map { sig ->
            val digest = MessageDigest.getInstance("SHA-256").digest(sig.toByteArray())
            digest.joinToString("") { "%02x".format(it) }
        }.toSet()
    }
}
