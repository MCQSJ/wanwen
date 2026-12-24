/*
 * SPDX-FileCopyrightText: 2026 Wanwen IME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.wanwen.pack

import android.content.Context
import android.net.Uri
import com.osfans.trime.BuildConfig
import com.osfans.trime.wanwen.config.ConfigEngine
import com.osfans.trime.wanwen.config.ConfigStore
import timber.log.Timber
import java.io.File

/**
 * Pack 与 Android 的接缝：**只做「取路径 / 读 assets / 拷 content://」**，
 * 判定逻辑一律留在 [PackRegistry] / [PackInstaller]（那两个类能在 JVM 单测里跑）。
 *
 * 落点（§十四 目录边界）：
 * ```
 * <getExternalFilesDir>/
 * ├─ packs/<kind>/<id>/manifest.json + payload/…    ← 外部包（本类管）
 * ├─ rime/rime_mint.custom.yaml                     ← 生成物（状态反查读它）
 * ├─ rime/opencc/…                                  ← 随包 OpenCC 数据（requires.data）
 * └─ wanwen/config.json                             ← 唯一用户配置
 * ```
 */
object PackBridge {
    /** 安装根：与 `config.json` / `rime/` 同一个 external files 根，搬家时一起搬 */
    fun baseDir(context: Context): File = ConfigEngine.baseDir(context)

    /** 引擎用户目录（`files/rime`）：`requires.data` 的路径都以它为根 */
    fun userDataDir(context: Context): File = File(baseDir(context), "rime")

    fun registry(context: Context): PackRegistry {
        val base = baseDir(context)
        return PackRegistry(
            baseDir = base,
            builtin = builtin(context),
            generatedFile = ConfigEngine.generatedFile(context),
            config = { ConfigStore.read(base) },
        )
    }

    /** `assets/builtin_plugins.json` → 内置包；读不到就空（设置页少一项，不崩） */
    fun builtin(context: Context): List<PackManifest> {
        val json =
            runCatching {
                context.assets.open(BuiltinPacks.ASSET).bufferedReader().use { it.readText() }
            }.getOrNull()
        if (json == null) {
            Timber.w("assets 里没有 ${BuiltinPacks.ASSET}，插件区只显示外部包")
            return emptyList()
        }
        return runCatching { BuiltinPacks.parse(json) }
            .onFailure { Timber.e(it, "${BuiltinPacks.ASSET} 解析失败") }
            .getOrDefault(emptyList())
    }

    /** 依赖自查：`requires.data` 里缺哪些（相对 `files/rime/`）；null＝齐了 */
    fun missingData(
        context: Context,
        pack: InstalledPack,
    ): String? {
        val root = userDataDir(context)
        val missing = pack.manifest.requires.data.filterNot { File(root, it).isFile }
        if (missing.isEmpty()) return null
        return "缺少数据 ${missing.joinToString("、")}（应在 ${root.absolutePath}/ 下），拒绝启用"
    }

    /**
     * 启用 / 停用：**唯一的入口**，界面与调试广播都走这里。
     *
     * 启用前四道门（缺一拒绝，绝不摆假开关）：
     * 1. 这个包**接了引擎**（[PackInserts] 白名单）；
     * 2. 依赖数据齐（`requires.data`）；
     * 3. 平台含 `android`；
     * 4. 客户端版本 ≥ `requires.minAppVersion`。
     *
     * 通过后交给 [ConfigEngine.setInsert]：它负责写 `config.json` + 重建
     * `rime_mint.custom.yaml`（段标记），部署由调用方在空闲门上做（[DeployGate] 是 UI 侧的事）。
     */
    fun setEnabled(
        context: Context,
        pack: InstalledPack,
        on: Boolean,
    ): Result<Unit> {
        val insertId =
            PackInserts.insertOf(pack.id)
                ?: return Result.failure(
                    PackException(PackError.MANIFEST, "${pack.displayName} 没接到配置段，本版只接通 emoji"),
                )
        if (on) {
            if ("android" !in pack.manifest.platforms) {
                return Result.failure(
                    PackException(
                        PackError.MANIFEST,
                        "${pack.displayName} 只支持 ${pack.manifest.platforms.joinToString("/")}",
                    ),
                )
            }
            if (!PackVersion.satisfies(BuildConfig.BUILD_VERSION_NAME, pack.manifest.requires.minAppVersion)) {
                return Result.failure(
                    PackException(
                        PackError.MANIFEST,
                        "${pack.displayName} 需要客户端 ${pack.manifest.requires.minAppVersion} 以上（当前 ${BuildConfig.BUILD_VERSION_NAME}）",
                    ),
                )
            }
            missingData(context, pack)?.let { return Result.failure(IllegalStateException(it)) }
            val luaDir = File(userDataDir(context), "lua")
            val missingLua = pack.manifest.requires.lua.filterNot { File(luaDir, it).isFile }
            if (missingLua.isNotEmpty()) {
                return Result.failure(
                    PackException(PackError.MANIFEST, "缺少 lua 组件 ${missingLua.joinToString("、")}，拒绝启用"),
                )
            }
        }
        return ConfigEngine.setInsert(insertId, on, context)
    }

    /** 从系统文件选择器拿到的东西：拷到缓存目录（保留原文件名，扩展名判定要用）再装 */
    fun importFrom(
        context: Context,
        uri: Uri,
        displayName: String?,
    ): Result<InstalledPack> {
        val safeName = displayName?.let { File(it).name }?.takeIf { it.isNotBlank() }
            ?: return Result.failure(
                PackException(PackError.EXTENSION, "读不到文件名，无法判定是不是 .${PackInstaller.EXTENSION}"),
            )
        val tempDir = File(context.cacheDir, "pack-import").apply { mkdirs() }
        val cleanName = safeName.replace(Regex("[\\\\/:*?\"<>|]"), "_")
        val uniqueDir = File(tempDir, "imp-${System.nanoTime()}").apply { mkdirs() }
        val temp = File(uniqueDir, cleanName)
        return try {
            context.contentResolver.openInputStream(uri)?.use { input ->
                temp.outputStream().use { output ->
                    copyBounded(input, output, MAX_IMPORT_BYTES)
                }
            } ?: return Result.failure(PackException(PackError.NOT_FOUND, "打不开这个文件：$safeName"))
            installFile(context, temp)
        } catch (e: Exception) {
            Result.failure(e)
        } finally {
            uniqueDir.deleteRecursively()
        }
    }

    private const val MAX_IMPORT_BYTES = 2L * 1024 * 1024 * 1024

    internal fun copyBounded(
        input: java.io.InputStream,
        output: java.io.OutputStream,
        limit: Long,
    ) {
        val buf = ByteArray(1 shl 16)
        var total = 0L
        while (true) {
            val n = input.read(buf)
            if (n <= 0) break
            total += n
            if (total > limit) {
                throw PackException(PackError.TOO_BIG, "导入文件超过大小上限 $limit 字节")
            }
            output.write(buf, 0, n)
        }
    }

    /** 装一个已经在本地磁盘上的 `.wwp`（调试广播 / 文件选择器共用同一条路径） */
    fun installFile(
        context: Context,
        file: File,
    ): Result<InstalledPack> = PackInstaller(baseDir(context)).install(file)

    /** 导入后给界面的一句话（含种类与体积） */
    fun describe(pack: InstalledPack): String =
        "${pack.displayName} · ${pack.manifest.kind.id} · ${formatSize(pack.manifest.totalBytes)}"

    fun formatSize(bytes: Long): String =
        when {
            bytes >= 1024L * 1024 -> String.format(java.util.Locale.US, "%.1f MB", bytes / 1024.0 / 1024.0)
            bytes >= 1024L -> String.format(java.util.Locale.US, "%.0f KB", bytes / 1024.0)
            else -> "$bytes B"
        }
}
