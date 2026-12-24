/*
 * SPDX-FileCopyrightText: 2026 Wanwen IME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.wanwen.config

import android.content.Context
import android.net.Uri
import java.io.ByteArrayOutputStream
import java.io.File

/**
 * 「词库管理」4 分组的写入端：自带扩展开关、自定义扩展导入/启停/删除。
 *
 * 所有变化都落到 userDir：
 * - `rime/rime_mint.dict.yaml`（由 ConfigEngine.regenerate 生成，覆盖 import_tables）
 * - `rime/dicts/<name>.dict.yaml`（自定义扩展词库，import_tables 最底部引用）
 * 绝不改 assets/shared。
 */
object DictManager {
    private val lock = Any()

    const val MAX_IMPORT_BYTES = 64L * 1024 * 1024

    data class CustomRow(
        val dictName: String,
        val file: File,
        val enabled: Boolean,
        val sizeBytes: Long,
    )

    fun baseDir(context: Context): File = ConfigEngine.baseDir(context)

    fun customDir(context: Context): File = DictFileBuilder.customDictDir(baseDir(context))

    fun overrideFile(context: Context): File =
        File(File(baseDir(context), DictFileBuilder.DIR_RIME), DictFileBuilder.RIME_MINT_DICT_FILE)

    fun customRows(
        context: Context,
        cfg: WanwenConfig = ConfigEngine.current(context),
    ): List<CustomRow> {
        val dir = customDir(context)
        return DictFileBuilder.customDictNames(baseDir(context)).mapNotNull { name ->
            val file = File(dir, "$name${DictFileBuilder.DICT_SUFFIX}")
            if (!file.isFile) return@mapNotNull null
            CustomRow(dictName = name, file = file, enabled = cfg.isCustomDictOn(name), sizeBytes = file.length())
        }
    }

    /** 读入系统文件选择器给的文件并做格式校验/清洗/补头，返回待确认的导入稿（不写盘） */
    fun prepareImport(
        context: Context,
        uri: Uri,
        displayName: String?,
    ): Result<DictFileBuilder.PreparedDict> =
        runCatching {
            val name = displayName?.takeIf { it.isNotBlank() } ?: (uri.lastPathSegment ?: "unnamed")
            val text =
                context.contentResolver.openInputStream(uri)?.use { input -> readBounded(input) }
                    ?: error("打不开这个文件：$name")
            val existing = DictFileBuilder.customDictNames(baseDir(context)).toSet()
            DictFileBuilder.prepareImport(name, text, existing).getOrThrow()
        }

    /** 确认后的落盘：写 rime/dicts/<name>.dict.yaml → 写配置 → regenerate → 部署；失败回滚 */
    fun commitImport(
        context: Context,
        prepared: DictFileBuilder.PreparedDict,
    ): Result<Unit> =
        synchronized(lock) {
            runCatching {
                val cfg = ConfigEngine.current(context)
                val dir = customDir(context).apply { mkdirs() }
                val target = File(dir, "${prepared.dictName}${DictFileBuilder.DICT_SUFFIX}")
                if (target.exists()) throw IllegalStateException("已存在同名词库：${prepared.dictName}")
                atomicWrite(target, prepared.text)
                val prevExists = cfg.dictCustom.containsKey(prepared.dictName)
                cfg.putCustomDict(prepared.dictName, true)
                ConfigStore.write(baseDir(context), cfg)
                ConfigEngine.regenerate(context)
                DeployRunner.deploy(context).getOrElse { error ->
                    target.delete()
                    if (prevExists) cfg.dictCustom[prepared.dictName] = false else cfg.putCustomDict(prepared.dictName, true)
                    ConfigStore.write(baseDir(context), cfg)
                    ConfigEngine.regenerate(context)
                    throw error
                }
                Unit
            }
        }

    fun setBuiltinEnabled(
        context: Context,
        id: String,
        on: Boolean,
    ): Result<Unit> =
        synchronized(lock) {
            runCatching {
                val part =
                    DictFileBuilder.BUILTIN_EXTENSIONS.firstOrNull { it.id == id }
                        ?: throw IllegalArgumentException("未知自带词库：$id")
                val cfg = ConfigEngine.current(context)
                val prev = cfg.isBuiltinDictOn(part.id)
                if (prev == on) return@runCatching
                cfg.putBuiltinDict(part.id, on)
                applyWithDeploy(context, cfg) {
                    cfg.putBuiltinDict(part.id, prev)
                }
            }
        }

    fun setCustomEnabled(
        context: Context,
        dictName: String,
        on: Boolean,
    ): Result<Unit> =
        synchronized(lock) {
            runCatching {
                val cfg = ConfigEngine.current(context)
                val file = File(customDir(context), "$dictName${DictFileBuilder.DICT_SUFFIX}")
                if (on && !file.isFile) throw IllegalStateException("词库文件不存在：$dictName")
                val prev = cfg.isCustomDictOn(dictName)
                if (prev == on) return@runCatching
                cfg.putCustomDict(dictName, on)
                applyWithDeploy(context, cfg) {
                    cfg.putCustomDict(dictName, prev)
                }
            }
        }

    fun deleteCustom(
        context: Context,
        dictName: String,
    ): Result<Unit> =
        synchronized(lock) {
            runCatching {
                val cfg = ConfigEngine.current(context)
                val file = File(customDir(context), "$dictName${DictFileBuilder.DICT_SUFFIX}")
                val existed = file.isFile
                val backup = if (existed) file.readBytes() else null
                val prevOff = cfg.dictCustom[dictName]
                if (existed && !file.delete()) throw IllegalStateException("删除失败：$dictName")
                cfg.putCustomDict(dictName, true) // 移除偏离项（导入默认开）
                cfg.dictCustom.remove(dictName)
                ConfigStore.write(baseDir(context), cfg)
                ConfigEngine.regenerate(context)
                val deploy = DeployRunner.deploy(context)
                if (deploy.isFailure) {
                    if (backup != null) atomicWrite(file, backup)
                    if (prevOff != null) cfg.dictCustom[dictName] = prevOff else cfg.dictCustom.remove(dictName)
                    ConfigStore.write(baseDir(context), cfg)
                    ConfigEngine.regenerate(context)
                    throw deploy.exceptionOrNull() ?: IllegalStateException("部署失败")
                }
                Unit
            }
        }

    private fun applyWithDeploy(
        context: Context,
        cfg: WanwenConfig,
        rollback: () -> Unit,
    ) {
        ConfigStore.write(baseDir(context), cfg)
        ConfigEngine.regenerate(context)
        val deploy = DeployRunner.deploy(context)
        if (deploy.isFailure) {
            rollback()
            ConfigStore.write(baseDir(context), cfg)
            ConfigEngine.regenerate(context)
            throw deploy.exceptionOrNull() ?: IllegalStateException("部署失败")
        }
    }

    private fun readBounded(input: java.io.InputStream): String {
        val out = ByteArrayOutputStream()
        val buf = ByteArray(16 * 1024)
        var total = 0L
        while (true) {
            val n = input.read(buf)
            if (n <= 0) break
            total += n
            if (total > MAX_IMPORT_BYTES) throw IllegalArgumentException("词库文件过大（上限 64 MB）")
            out.write(buf, 0, n)
        }
        return out.toString(Charsets.UTF_8.name())
    }

    private fun atomicWrite(
        target: File,
        text: String,
    ) {
        target.parentFile?.mkdirs()
        val tmp = File.createTempFile("dict-", ".tmp", target.parentFile)
        try {
            tmp.writeText(text, Charsets.UTF_8)
            if (!tmp.renameTo(target)) {
                if (target.exists() && !target.delete()) throw java.io.IOException("无法替换 ${target.absolutePath}")
                if (!tmp.renameTo(target)) throw java.io.IOException("原子写入 ${target.absolutePath} 失败")
            }
        } finally {
            if (tmp.exists()) tmp.delete()
        }
    }

    private fun atomicWrite(
        target: File,
        bytes: ByteArray,
    ) {
        target.parentFile?.mkdirs()
        val tmp = File.createTempFile("dict-", ".tmp", target.parentFile)
        try {
            tmp.writeBytes(bytes)
            if (!tmp.renameTo(target)) {
                if (target.exists() && !target.delete()) throw java.io.IOException("无法替换 ${target.absolutePath}")
                if (!tmp.renameTo(target)) throw java.io.IOException("原子写入 ${target.absolutePath} 失败")
            }
        } finally {
            if (tmp.exists()) tmp.delete()
        }
    }
}
