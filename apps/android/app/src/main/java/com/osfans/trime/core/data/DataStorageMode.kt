/*
 * SPDX-FileCopyrightText: 2015 - 2026 Rime community
 *
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.core.data

/**
 * RIME 用户数据的落盘位置。
 *
 * - [EXTERNAL_SYNC]：写到用户授权的系统文件夹（原 Trime 设置页里的选项）
 * - [APP_STORAGE]：写应用私有目录。v1 固定用这一档。
 */
enum class DataStorageMode {
    EXTERNAL_SYNC,
    APP_STORAGE,
}
