/*
 * SPDX-FileCopyrightText: 2026 Wanwen IME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.core.data

import android.content.Context
import java.io.File

/**
 * 万文的**文件系统布局**唯一来源。
 *
 * 目录名以前散在 `UserDataManager` / `PackInstaller` / `ModelPackage` / `PerfTrace` 里，
 * 各自写一份字面量——改一个目录要全仓搜字符串，漏一处就变成「写进 A、读的是 B」。
 * 这里只放**名字与根**，不放业务：谁该读哪个目录仍由各模块决定。
 *
 * ```
 * <externalFilesDir>/
 *   rime/       RIME 用户目录（方案、dict、build/、userdb）
 *   shared/     随包资源铺出来的只读区
 *   packs/      .wwp 包（插件 / 词库 / 主题）
 *   models/     随包的模型包（models/<id>/model.json + payload/）
 *   wanwen/     config.json / 统计 / 缓存
 * ```
 */
object Paths {
    const val RIME = "rime"
    const val SHARED = "shared"
    const val PACKS = "packs"
    const val MODELS = "models"
    const val WANWEN = "wanwen"
    const val BUILD = "build"

    fun base(context: Context): File = context.getExternalFilesDir(null) ?: context.filesDir

    fun rime(context: Context): File = File(base(context), RIME)

    fun shared(context: Context): File = File(base(context), SHARED)

    fun packs(context: Context): File = File(base(context), PACKS)

    fun models(context: Context): File = File(base(context), MODELS)

    fun wanwen(context: Context): File = File(base(context), WANWEN)

    /** 部署产物：`rime/build/` */
    fun build(context: Context): File = File(rime(context), BUILD)
}
