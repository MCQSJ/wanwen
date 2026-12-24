/*
 * SPDX-FileCopyrightText: 2026 Wanwen IME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.wanwen

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import java.util.Locale

/**
 * 省电优化状态检测与系统设置跳转辅助（用于引导页与「我的 → 后台运行与省电优化」）。
 *
 * 仅用于闲时词库更新、同步落盘与避免重新弹出键盘时的冷启动卡顿，不声明敏感直弹权限。
 */
object BatteryOptimizationHelper {
    fun isIgnoring(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) return true
        val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return true
        return runCatching { pm.isIgnoringBatteryOptimizations(context.packageName) }.getOrDefault(false)
    }

    /** 优先打开系统电池优化列表，不支持时回退到本应用详情页 */
    fun openBatterySettings(context: Context): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            val intent =
                Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
            if (runCatching { context.startActivity(intent) }.isSuccess) return true
        }
        return openAppDetails(context)
    }

    /** 直接打开本应用系统详情页（国产 ROM 省电策略通常位于应用信息内） */
    fun openAppDetails(context: Context): Boolean {
        val intent =
            Intent(
                Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                Uri.parse("package:${context.packageName}"),
            ).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        return runCatching { context.startActivity(intent) }.isSuccess
    }

    /** 按当前设备品牌返回极简设置路径指引（品牌名 + 1 句操作路径） */
    fun oemGuide(): Pair<String, String> {
        val brand =
            "${Build.MANUFACTURER.orEmpty()} ${Build.BRAND.orEmpty()}"
                .lowercase(Locale.ROOT)
        return when {
            brand.contains("xiaomi") || brand.contains("redmi") || brand.contains("poco") ->
                "小米 / HyperOS" to "打开应用详情，进入「电量消耗」并将省电策略设为「无限制」"
            brand.contains("oppo") || brand.contains("oneplus") || brand.contains("realme") ->
                "OPPO / 一加 / ColorOS" to "打开应用详情，进入「耗电管理」并开启「允许完全后台行为」"
            brand.contains("vivo") || brand.contains("iqoo") ->
                "vivo / iQOO / OriginOS" to "打开应用详情，进入「耗电」并允许「后台高耗电」或设为「无限制」"
            brand.contains("huawei") || brand.contains("honor") ->
                "华为 / 荣耀" to "打开应用详情，进入「应用启动管理」关闭自动管理并允许后台活动"
            brand.contains("samsung") ->
                "三星 / One UI" to "打开应用详情，进入「电池」并选择「不受限制」"
            else ->
                "当前设备" to "在系统电池优化列表中找到「万文输入法」，选择「不优化」或「不受限制」"
        }
    }
}
