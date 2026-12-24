/*
 * SPDX-FileCopyrightText: 2026 Wanwen IME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.wanwen.sync

import android.content.Context
import android.net.Uri
import com.osfans.trime.wanwen.HapticMode
import com.osfans.trime.wanwen.OneHandSetting
import com.osfans.trime.wanwen.WanwenImeService
import com.osfans.trime.wanwen.WanwenSettings
import com.osfans.trime.wanwen.predict.LocalBigramStore
import java.io.ByteArrayOutputStream
import java.io.File

/** 把设置 / 常用语 / 个人联想词对 / 触控校准拼成单文件加密备份并恢复（alpha76） */
object LocalBackupManager {
    private const val MAX_BACKUP_BYTES = 16 * 1024 * 1024

    private inline fun <T> withBigram(
        context: Context,
        block: (LocalBigramStore) -> T,
    ): T {
        val active = WanwenImeService.activeBigramStore()
        if (active != null) return block(active)
        val store = LocalBigramStore(File(context.applicationContext.filesDir, LocalBigramStore.FILE_NAME))
        return try {
            block(store)
        } finally {
            runCatching { store.close() }
        }
    }

    fun buildBundle(context: Context): BackupBundle {
        val s = WanwenSettings(context)
        val config =
            listOf(
                "keyboardHeightDp=${s.keyboardHeightDp}",
                "bottomAreaDp=${s.bottomAreaDp}",
                "sidePaddingDp=${s.sidePaddingDp}",
                "keyGapDp=${s.keyGapDp}",
                "keyRadiusDp=${s.keyRadiusDp}",
                "haptic=${s.hapticMode.name}",
                "oneHand=${s.oneHand.key}",
                "numberRow=${s.numberRow}",
            ).joinToString("\n")
        val bigram =
            withBigram(context) { store ->
                store.exportStable(1).map { "${it.prev}\t${it.next}\t${it.count}" }
            }
        val cal = WanwenSettings(context).let { st ->
            val state = st.loadTouchCalibration(false, 1f) ?: return@let ""
            listOf(state.leftDx, state.leftDy, state.leftSamples, state.rightDx, state.rightDy, state.rightSamples)
                .joinToString(",")
        }
        return BackupBundle(config, s.phrases, bigram, cal)
    }

    fun export(
        context: Context,
        passphrase: String,
    ): Result<File> =
        runCatching {
            require(passphrase.isNotEmpty()) { "口令不能为空" }
            val dir = context.getExternalFilesDir(null) ?: context.filesDir
            val file = File(dir, "wanwen-backup-${System.currentTimeMillis()}.wanwen-backup")
            LocalBackup.write(file, LocalBackup.seal(buildBundle(context), passphrase))
            file
        }

    fun importFromUri(
        context: Context,
        uri: Uri,
        passphrase: String,
    ): Result<Boolean> =
        runCatching {
            val bytes =
                context.contentResolver.openInputStream(uri)?.use { input ->
                    val out = ByteArrayOutputStream()
                    val buf = ByteArray(16 * 1024)
                    var total = 0
                    while (true) {
                        val n = input.read(buf)
                        if (n <= 0) break
                        total += n
                        if (total > MAX_BACKUP_BYTES) throw IllegalArgumentException("备份文件超出 16MB 限制")
                        out.write(buf, 0, n)
                    }
                    out.toByteArray()
                } ?: return@runCatching false
            val text = bytes.toString(Charsets.UTF_8)
            val bundle = LocalBackup.unseal(text.trim(), passphrase) ?: return@runCatching false
            applyBundle(context, bundle)
            true
        }

    private fun applyBundle(
        context: Context,
        bundle: BackupBundle,
    ) {
        val s = WanwenSettings(context)
        val map =
            bundle.configJson.lines().mapNotNull { line ->
                val idx = line.indexOf('=')
                if (idx <= 0) null else line.substring(0, idx) to line.substring(idx + 1)
            }.toMap()
        map["keyboardHeightDp"]?.toIntOrNull()?.let { s.keyboardHeightDp = it }
        map["bottomAreaDp"]?.toIntOrNull()?.let { s.bottomAreaDp = it }
        map["sidePaddingDp"]?.toFloatOrNull()?.let { s.sidePaddingDp = it }
        map["keyGapDp"]?.toFloatOrNull()?.let { s.keyGapDp = it }
        map["keyRadiusDp"]?.toFloatOrNull()?.let { s.keyRadiusDp = it }
        map["haptic"]?.let { name -> HapticMode.entries.firstOrNull { it.name == name }?.let { s.hapticMode = it } }
        map["oneHand"]?.let { s.oneHand = OneHandSetting.fromKey(it) }
        map["numberRow"]?.toBooleanStrictOrNull()?.let { s.numberRow = it }
        if (bundle.phrases.isNotEmpty()) s.phrases = bundle.phrases
        val pairs =
            bundle.bigram.mapNotNull { line ->
                val p = line.split('\t')
                if (p.size < 3) return@mapNotNull null
                val c = p[2].toIntOrNull() ?: return@mapNotNull null
                com.osfans.trime.wanwen.predict.BigramExport(p[0], p[1], c)
            }
        withBigram(context) { store ->
            store.mergeSynced(pairs, emptyMap(), minCount = 1)
        }
        val cal = bundle.calibration.split(',').mapNotNull { it.toFloatOrNull() }
        if (cal.size >= 6) {
            s.saveTouchCalibration(
                false,
                1f,
                com.osfans.trime.wanwen.touch.ThumbOffsetCalibrator.State(
                    leftDx = cal[0],
                    leftDy = cal[1],
                    leftSamples = cal[2].toInt(),
                    rightDx = cal[3],
                    rightDy = cal[4],
                    rightSamples = cal[5].toInt(),
                ),
            )
        }
    }
}
