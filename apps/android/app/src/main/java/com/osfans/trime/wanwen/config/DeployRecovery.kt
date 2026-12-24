/*
 * SPDX-FileCopyrightText: 2026 Wanwen IME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.wanwen.config

import java.io.File

/**
 * 词库部署中断自愈（alpha76）。
 *
 * 部署开始前在 `build/` 写 `.deploying`，只有收到 DeployMessage.Success 才删；若启动 / 弹键盘时
 * 还看到残留标记，说明上次编译被系统冻结或强杀中断——删掉残缺的 `.bin` / `.prism.bin` 并静默重编。
 */
object DeployRecovery {
    const val MARKER_NAME = ".deploying"
    const val PROGRESS_LONG_MS = 15_000L
    const val PROGRESS_LONG_TEXT = "首次准备词库约 1 分钟，仅需一次…"

    fun marker(buildDir: File): File = File(buildDir, MARKER_NAME)

    fun begin(buildDir: File) {
        runCatching {
            buildDir.mkdirs()
            marker(buildDir).writeText(System.currentTimeMillis().toString(), Charsets.UTF_8)
        }
    }

    fun finish(buildDir: File) {
        runCatching { marker(buildDir).delete() }
    }

    /**
     * 发现残留 `.deploying` 时清理残缺编译产物并返回 true（调用方据此静默重编）。
     * 没标记返回 false（不动任何文件）。
     */
    fun recoverIfStale(buildDir: File): Boolean {
        val mark = marker(buildDir)
        if (!mark.exists()) return false
        runCatching { mark.delete() }
        val files = buildDir.listFiles() ?: return true
        for (file in files) {
            if (!file.isFile) continue
            val name = file.name
            if (name.endsWith(".bin")) runCatching { file.delete() }
        }
        return true
    }

    /** 候选栏部署文案：15 秒后温柔切换，降低首次部署的焦虑 */
    fun progressText(elapsedMs: Long): String =
        if (elapsedMs >= PROGRESS_LONG_MS) PROGRESS_LONG_TEXT else "正在准备词库…"
}
