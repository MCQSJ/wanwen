/*
 * SPDX-FileCopyrightText: 2026 Wanwen IME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.wanwen.plugins

import com.osfans.trime.wanwen.WanwenSpec
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.Locale
import java.util.zip.ZipInputStream

/** zip 解出的模型包：第一个 `.gram` 与可选的 `model.json` 原文 */
data class ZipGrammarExtract(
    val gramFile: File,
    val gramName: String,
    val modelJson: String?,
)

/**
 * 模型包 v1 zip 的纯 JVM 读取器（不碰 Android Context，单测可直接构造临时 zip 验证）。
 *
 * - `.gram`：只取第一个，边读边写临时文件；超 [WanwenSpec.GRAMMAR_MAX_BYTES] 放弃；
 * - `model.json`：任意层级、文件名恰为 `model.json`，设 256 KB 上限，防止伪装成清单的大文件；
 * - 其它文件跳过（`nextEntry` 会消费剩余数据）。
 */
object GrammarPackageImport {
    private const val MANIFEST_NAME = "model.json"
    private const val MAX_MANIFEST_BYTES = 256 * 1024

    fun extract(
        zip: File,
        outDir: File,
        maxGramBytes: Long = WanwenSpec.GRAMMAR_MAX_BYTES,
    ): ZipGrammarExtract? {
        var gramFile: File? = null
        var gramName: String? = null
        var modelJson: String? = null
        try {
            ZipInputStream(zip.inputStream().buffered()).use { zis ->
                while (true) {
                    val entry = zis.nextEntry ?: break
                    if (entry.isDirectory) continue
                    val base = entry.name.substringAfterLast('/').substringAfterLast('\\')
                    val lower = base.lowercase(Locale.US)
                    if (gramFile == null && lower.endsWith(WanwenSpec.GRAMMAR_EXTENSION)) {
                        outDir.mkdirs()
                        val out = File(outDir, ".extract-${System.nanoTime()}.gram")
                        var total = 0L
                        var overflow = false
                        out.outputStream().use { os ->
                            val buffer = ByteArray(256 * 1024)
                            while (true) {
                                val read = zis.read(buffer)
                                if (read <= 0) break
                                total += read
                                if (total > maxGramBytes) {
                                    overflow = true
                                    break
                                }
                                os.write(buffer, 0, read)
                            }
                        }
                        if (overflow) {
                            out.delete()
                            return null
                        }
                        gramFile = out
                        gramName = base
                    } else if (modelJson == null && base.equals(MANIFEST_NAME, ignoreCase = true)) {
                        val out = ByteArrayOutputStream()
                        val buffer = ByteArray(8 * 1024)
                        var total = 0
                        var tooLarge = false
                        while (true) {
                            val read = zis.read(buffer)
                            if (read <= 0) break
                            total += read
                            if (total > MAX_MANIFEST_BYTES) {
                                tooLarge = true
                                break
                            }
                            out.write(buffer, 0, read)
                        }
                        if (!tooLarge) modelJson = out.toString(Charsets.UTF_8.name())
                    }
                }
            }
        } catch (t: Throwable) {
            gramFile?.delete()
            throw t
        }
        val file = gramFile ?: return null
        val name = gramName
        if (name == null) {
            file.delete()
            return null
        }
        return ZipGrammarExtract(file, name, modelJson)
    }
}
