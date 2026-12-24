/*
 * SPDX-FileCopyrightText: 2026 Wanwen IME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.wanwen.sync

import android.content.Context
import android.net.Uri
import com.osfans.trime.wanwen.OneHandSetting
import com.osfans.trime.wanwen.WanwenSettings
import com.osfans.trime.wanwen.predict.LocalBigramStore
import java.io.File

/** 把设置 / 常用语 / 个人联想词对 / 触控校准拼成单文件加密备份并恢复（alpha76） */
object LocalBackupManager {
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
        val store = LocalBigramStore(File(context.filesDir, LocalBigramStore.FILE_NAME))
        val bigram =
            try {
                store.exportStable(1).map { "${it.prev}\t${it.next}\t${it.count}" }
            } finally {
                runCatching { store.close() }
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
            val text = context.contentResolver.openInputStream(uri)?.use { it.readBytes().toString(Charsets.UTF_8) }
                ?: return@runCatching false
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
        map["oneHand"]?.let { s.oneHand = OneHandSetting.fromKey(it) }
        map["numberRow"]?.toBooleanStrictOrNull()?.let { s.numberRow = it }
        if (bundle.phrases.isNotEmpty()) s.phrases = bundle.phrases
        val store = LocalBigramStore(File(context.filesDir, LocalBigramStore.FILE_NAME))
        try {
            val pairs =
                bundle.bigram.mapNotNull { line ->
                    val p = line.split('\t')
                    if (p.size < 3) return@mapNotNull null
                    val c = p[2].toIntOrNull() ?: return@mapNotNull null
                    com.osfans.trime.wanwen.predict.BigramExport(p[0], p[1], c)
                }
            store.mergeSynced(pairs, emptyMap(), minCount = 1)
        } finally {
            runCatching { store.close() }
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
