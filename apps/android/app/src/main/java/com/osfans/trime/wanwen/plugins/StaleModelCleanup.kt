/*
 * SPDX-FileCopyrightText: 2026 Wanwen IME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.wanwen.plugins

import android.content.Context
import com.osfans.trime.core.data.UserDataManager
import timber.log.Timber
import java.io.File

/**
 * 一次性清掉「带模型时代」留下的残渣。
 *
 * 为什么需要：模型包（alpha9，399 MB）装过一次之后，`.gram` 与 `grammar:` patch 都留在
 * **用户目录**里——后面换成不带模型的包，安装/覆盖不会删它们，引擎仍然每次按键都去
 * 那棵 400 MB 的 trie 上做搭配查询。实测：留着模型时单键 2.4–7.5 秒，清掉后 25–163 ms。
 * 表现就是「打三个字以上卡几秒」，而且新包里明明没有模型，看起来完全对不上。
 *
 * 只动本应用自己的数据：用户目录下的 `*.gram`、`*.custom.yaml` 里的 grammar 段、
 * `files/plugins/grammar/`。不碰词库、不碰用户词频。
 */
object StaleModelCleanup {
    /** 只在同一个安装里跑一次；之后要装模型走设置页导入 */
    private const val FLAG = "stale_grammar_cleaned_v1"

    @Synchronized
    fun runOnce(context: Context) {
        val prefs = context.getSharedPreferences("wanwen_settings", Context.MODE_PRIVATE)
        if (prefs.getBoolean(FLAG, false)) return
        // 防竞态误删：若新版内置轻量语法模型已导入，绝不删除 .gram 或剥掉 grammar: patch
        val bundledPrefs = context.getSharedPreferences("wanwen_bundled_grammar", Context.MODE_PRIVATE)
        if (bundledPrefs.getString("bundled_model_asset_v2", null) != null) {
            prefs.edit().putBoolean(FLAG, true).apply()
            Timber.i("stale grammar cleanup skipped: bundled v2 model already present")
            return
        }
        // 同步执行（仅首次升级跑一次，且只删旧文件 + 原子重写 custom.yaml），
        // 避免后台裸线程与紧随其后的 RimeDaemon.createSession / ConfigEngine 并发写坏 custom.yaml
        runCatching {
            val rimeDir = UserDataManager.userDataDir
            var removedFiles = 0
            var patchedFiles = 0

            // 1) 用户目录里的模型文件
            rimeDir.listFiles { file -> file.isFile && file.name.endsWith(".gram") }
                ?.forEach { gram ->
                    if (gram.delete()) removedFiles++
                }

            // 2) 方案补丁里的 grammar 段（含当年手写、没有标记的那一份）
            rimeDir.listFiles { file -> file.isFile && file.name.endsWith(".custom.yaml") }
                ?.forEach { patch ->
                    if (stripGrammar(patch)) patchedFiles++
                }

            // 3) 插件目录里那份 399 MB + 清理已失效的 grammar 清单记录
            File(context.filesDir, "plugins/grammar").deleteRecursively()
            runCatching {
                val store = PluginStore(context)
                store.list().filter { it.type == PluginStore.TYPE_GRAMMAR }.forEach { store.remove(it.id) }
            }

            Timber.i(
                "stale grammar cleaned: gram=%d patch=%d",
                removedFiles,
                patchedFiles,
            )
            prefs.edit().putBoolean(FLAG, true).apply()
        }.onFailure { Timber.w(it, "stale grammar cleanup failed") }
    }

    /**
     * 删掉 `grammar:` 整段（连同它缩进更深的子项）与 `contextual_suggestions` 那一行。
     *
     * 手写的 grammar 段不带我们的标记，所以不能靠标记找，只能按缩进块删。
     *
     * @return 是否真的改动了文件
     */
    private fun stripGrammar(file: File): Boolean {
        if (!file.exists()) return false
        val lines = runCatching { file.readLines() }.getOrDefault(emptyList())
        if (lines.isEmpty()) return false
        val kept = mutableListOf<String>()
        var skipDeeperThan = -1
        var changed = false
        for (line in lines) {
            val indent = line.indexOfFirst { !it.isWhitespace() }.let { if (it < 0) Int.MAX_VALUE else it }
            if (skipDeeperThan >= 0) {
                if (line.isBlank() || indent > skipDeeperThan) continue
                skipDeeperThan = -1
            }
            val trimmed = line.trim()
            if (trimmed == "grammar:") {
                skipDeeperThan = indent
                changed = true
                continue
            }
            if (trimmed.startsWith("translator/contextual_suggestions")) {
                changed = true
                continue
            }
            kept += line
        }
        if (!changed) return false
        val meaningful = kept.filter { it.isNotBlank() && !it.trim().startsWith("#") }
        if (meaningful.all { it.trim() == "patch:" }) {
            file.delete()
            return true
        }
        val tmp = File.createTempFile("custom-", ".tmp", file.parentFile)
        try {
            tmp.writeText(kept.joinToString("\n") + "\n")
            if (!tmp.renameTo(file)) {
                file.writeText(kept.joinToString("\n") + "\n")
                tmp.delete()
            }
        } catch (e: Throwable) {
            tmp.delete()
            throw e
        }
        return true
    }
}
