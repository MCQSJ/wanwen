/*
 * SPDX-FileCopyrightText: 2026 Wanwen IME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.core

import com.osfans.trime.util.appContext
import java.io.File

/**
 * 引擎层（`core/`）向应用宿主层（`wanwen/`）反转依赖的唯一接缝。
 *
 * 遵守 `docs/architecture.md` 边界约束：`core/` 不得 import `wanwen/`；
 * 宿主在 `Application.onCreate()` 里把外部目录、配置生成器和性能打点注入到这里。
 */
object CoreHost {
    @Volatile
    var externalFilesDirProvider: () -> File = {
        appContext.getExternalFilesDir(null) ?: appContext.filesDir
    }

    @Volatile
    var regenerateSchemaPatch: () -> Unit = {}

    @Volatile
    var onEngineStart: () -> Unit = {}

    @Volatile
    var onEngineEnd: (Long) -> Unit = {}

    @Volatile
    var onResponse: (Long, Int) -> Unit = { _, _ -> }
}
