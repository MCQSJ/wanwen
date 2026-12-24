/*
 * SPDX-FileCopyrightText: 2026 Wanwen IME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.wanwen.sync

import java.io.File

/**
 * 本地单文件加密备份（`.wanwen-backup`，AES-256-GCM）。
 * 含配置 + 常用语 + 个人联想词对 + 触控校准。先写 `.tmp` 再原子 rename。
 */
data class BackupBundle(
    val configJson: String,
    val phrases: List<String>,
    val bigram: List<String>,
    val calibration: String,
) {
    fun encode(): String =
        buildString {
            append("wanwen-backup-v1\n")
            append(b64(configJson)).append('\n')
            append(phrases.joinToString("\u0001") { b64(it) }).append('\n')
            append(bigram.joinToString("|") { b64(it) }).append('\n')
            append(b64(calibration)).append('\n')
        }

    fun decodePayload(): BackupBundle? = null

    companion object {
        fun decode(text: String): BackupBundle? {
            val lines = text.split('\n')
            if (lines.size < 5 || lines[0].trim() != "wanwen-backup-v1") return null
            val dec = java.util.Base64.getUrlDecoder()
            fun unb64(s: String): String? = runCatching { String(dec.decode(s), Charsets.UTF_8) }.getOrNull()
            val cfg = unb64(lines[1]) ?: return null
            val phrases =
                lines[2].ifBlank { "" }.split('\u0001').filter { it.isNotBlank() }.mapNotNull { unb64(it) }
            val bigram = lines[3].split('|').filter { it.isNotBlank() }.mapNotNull { unb64(it) }
            val cal = unb64(lines[4]) ?: return null
            return BackupBundle(cfg, phrases, bigram, cal)
        }

        private fun b64(s: String): String =
            java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(s.toByteArray(Charsets.UTF_8))
    }
}

object LocalBackup {
    const val EXTENSION = "wanwen-backup"

    fun seal(
        bundle: BackupBundle,
        passphrase: String,
    ): String = E2eeBox.encrypt(bundle.encode(), passphrase)

    fun unseal(
        sealed: String,
        passphrase: String,
    ): BackupBundle? {
        val plain = E2eeBox.decrypt(sealed, passphrase) ?: return null
        return BackupBundle.decode(plain)
    }

    fun write(
        file: File,
        sealed: String,
    ) {
        val parent = file.parentFile
        if (parent != null && !parent.isDirectory) parent.mkdirs()
        val tmp = File(parent, file.name + ".tmp")
        tmp.writeText(sealed, Charsets.UTF_8)
        if (tmp.renameTo(file)) return
        if (file.exists()) file.delete()
        if (!tmp.renameTo(file)) {
            tmp.delete()
            error("cannot rename backup")
        }
    }

    fun read(file: File): String? = if (file.isFile) runCatching { file.readText(Charsets.UTF_8) }.getOrNull() else null
}
