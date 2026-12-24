/*
 * SPDX-FileCopyrightText: 2026 Wanwen IME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.data.prefs

import android.content.SharedPreferences
import androidx.core.content.edit
import com.osfans.trime.core.InlinePreeditMode
import com.osfans.trime.core.data.DataStorageMode

/**
 * 引擎需要的极简偏好存储。
 *
 * 原 Trime 的偏好系统是给设置页自动生成界面用的（每项带标题资源、开关联动、
 * 变更监听），随设置页一起删除了；这里只保留引擎真正读写的几项。
 */
class AppPrefs(
    private val shared: SharedPreferences,
) {
    val internal = Internal(shared)
    val general = General(shared)
    val profile = Profile(shared)

    class Internal(
        private val shared: SharedPreferences,
    ) {
        /** 上一次运行的进程号，崩溃日志用来判断是否连续崩溃 */
        var pid: Int
            get() = shared.getInt(KEY_PID, 0)
            set(value) = shared.edit { putInt(KEY_PID, value) }

        private companion object {
            const val KEY_PID = "general__pid"
        }
    }

    class General(
        private val shared: SharedPreferences,
    ) {
        var inlinePreeditMode: InlinePreeditMode
            get() =
                shared.getString(KEY_INLINE_PREEDIT_MODE, null)
                    ?.let { runCatching { InlinePreeditMode.valueOf(it) }.getOrNull() }
                    ?: InlinePreeditMode.DISABLE
            set(value) = shared.edit { putString(KEY_INLINE_PREEDIT_MODE, value.name) }

        /** 中英切换提示：v1 没有工具条，默认关闭 */
        var asciiSwitchTips: Boolean
            get() = shared.getBoolean(KEY_ASCII_SWITCH_TIPS, false)
            set(value) = shared.edit { putBoolean(KEY_ASCII_SWITCH_TIPS, value) }

        private companion object {
            const val KEY_INLINE_PREEDIT_MODE = "inline_preedit_mode"
            const val KEY_ASCII_SWITCH_TIPS = "ascii_switch_tips"
        }
    }

    class Profile(
        private val shared: SharedPreferences,
    ) {
        /** v1 固定应用私有目录，不走系统文件夹授权 */
        var dataStorageMode: DataStorageMode
            get() =
                shared.getString(KEY_DATA_STORAGE_MODE, null)
                    ?.let { runCatching { DataStorageMode.valueOf(it) }.getOrNull() }
                    ?: DataStorageMode.APP_STORAGE
            set(value) = shared.edit { putString(KEY_DATA_STORAGE_MODE, value.name) }

        var externalRimeTreeUri: String
            get() = shared.getString(KEY_EXTERNAL_RIME_TREE_URI, "") ?: ""
            set(value) = shared.edit { putString(KEY_EXTERNAL_RIME_TREE_URI, value) }

        private companion object {
            const val KEY_DATA_STORAGE_MODE = "profile_data_storage_mode"
            const val KEY_EXTERNAL_RIME_TREE_URI = "profile_external_rime_tree_uri"
        }
    }

    companion object {
        private var defaultInstance: AppPrefs? = null

        fun initDefault(sharedPreferences: SharedPreferences): AppPrefs =
            AppPrefs(sharedPreferences).also { defaultInstance = it }

        fun defaultInstance(): AppPrefs =
            defaultInstance
                ?: throw UninitializedPropertyAccessException("AppPrefs.initDefault() was not called")
    }
}
