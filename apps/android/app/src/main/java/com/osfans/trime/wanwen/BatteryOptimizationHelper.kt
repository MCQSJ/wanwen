/*
 * SPDX-FileCopyrightText: 2026 Wanwen IME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.wanwen

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import java.util.Locale

/**
 * 省电优化状态检测、主流 OEM 路径指引与系统设置直达辅助（用于引导页与「我的 → 权限与后台」）。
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

    /** 直接打开本应用系统详情页（多数国产 ROM 省电策略与自启动入口均位于应用信息内） */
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

    /**
     * 用户主动点击「忽略电池优化」：
     * - 所有机型（含小米 HyperOS）：未豁免且 Android 6+ 时，优先直接拉起系统原生一键确认框
     *   `ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS`；
     * - 已豁免或弹窗被拦截时，尝试跳转厂商省电策略页，最后回退应用详情页 → 系统电池优化列表。
     */
    fun openBatteryOptimization(context: Context): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && !isIgnoring(context)) {
            val direct =
                Intent(
                    Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                    Uri.parse("package:${context.packageName}"),
                ).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
            if (runCatching { context.startActivity(direct) }.isSuccess) return true
        }
        val tag = "${Build.MANUFACTURER.orEmpty()} ${Build.BRAND.orEmpty()}".lowercase(Locale.ROOT)
        val appLabel = runCatching { context.applicationInfo.loadLabel(context.packageManager).toString() }.getOrDefault("万文输入法")
        val batteryComponents: List<Pair<String, String>> =
            when {
                tag.contains("xiaomi") || tag.contains("redmi") || tag.contains("poco") ->
                    listOf(
                        "com.miui.powerkeeper" to "com.miui.powerkeeper.ui.HiddenAppsConfigActivity",
                        "com.miui.powerkeeper" to "com.miui.powerkeeper.ui.PowerHideModeActivity",
                    )
                tag.contains("oppo") || tag.contains("oneplus") || tag.contains("realme") ->
                    listOf(
                        "com.oplus.battery" to "com.oplus.powermanager.fuelgaue.PowerUsageModelActivity",
                        "com.coloros.oppoguardelf" to "com.coloros.powermanager.fuelgaue.PowerConsumptionActivity",
                    )
                else -> emptyList()
            }
        for ((pkg, cls) in batteryComponents) {
            val intent =
                Intent().apply {
                    component = ComponentName(pkg, cls)
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    putExtra("package_name", context.packageName)
                    putExtra("package_label", appLabel)
                }
            if (runCatching { context.startActivity(intent) }.isSuccess) return true
        }
        return openAppDetails(context) || openBatterySettings(context)
    }

    /** 专用于跳转厂商「自启动管理」页面；全部不可用时回退本应用详情页 */
    fun openOemAutostart(context: Context): Boolean {
        val tag = "${Build.MANUFACTURER.orEmpty()} ${Build.BRAND.orEmpty()}".lowercase(Locale.ROOT)
        val components: List<Pair<String, String>> =
            when {
                tag.contains("xiaomi") || tag.contains("redmi") || tag.contains("poco") ->
                    listOf(
                        "com.miui.securitycenter" to "com.miui.permcenter.autostart.AutoStartManagementActivity",
                    )
                tag.contains("oppo") || tag.contains("oneplus") || tag.contains("realme") ->
                    listOf(
                        "com.coloros.safecenter" to "com.coloros.safecenter.permission.startup.StartupAppListActivity",
                    )
                tag.contains("vivo") || tag.contains("iqoo") ->
                    listOf(
                        "com.vivo.permissionmanager" to "com.vivo.permissionmanager.activity.BgStartUpManagerActivity",
                    )
                tag.contains("honor") ->
                    listOf(
                        "com.hihonor.systemmanager" to "com.hihonor.systemmanager.startupmgr.ui.StartupNormalAppListActivity",
                    )
                tag.contains("huawei") ->
                    listOf(
                        "com.huawei.systemmanager" to "com.huawei.systemmanager.startupmgr.ui.StartupNormalAppListActivity",
                    )
                else -> emptyList()
            }
        for ((pkg, cls) in components) {
            val intent =
                Intent().apply {
                    component = ComponentName(pkg, cls)
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    putExtra("package_name", context.packageName)
                }
            // Android 11+ 包可见性未声明 <queries> 时 resolveActivity 可能返回 null；直接 runCatching 启动并在失败时顺次降级
            if (runCatching { context.startActivity(intent) }.isSuccess) {
                return true
            }
        }
        return openAppDetails(context)
    }

    /** 兼容旧调用方：转调 [openOemAutostart] */
    fun openOemBatteryOrAutostart(context: Context): Boolean = openOemAutostart(context)

    /** 按当前设备品牌返回精准省电路径指引（品牌名 + 1 句操作路径） */
    fun oemGuide(): Pair<String, String> =
        oemGuideFor(Build.MANUFACTURER.orEmpty(), Build.BRAND.orEmpty())

    /** 纯 Kotlin 品牌指引映射（供 JVM 单测直接覆盖） */
    internal fun oemGuideFor(
        manufacturer: String,
        brand: String,
    ): Pair<String, String> {
        val tag = "$manufacturer $brand".lowercase(Locale.ROOT)
        return when {
            tag.contains("xiaomi") || tag.contains("redmi") || tag.contains("poco") ->
                "小米 / HyperOS" to "打开「应用详情 → 电量消耗/省电策略」设为「无限制」，并在「自启动」中允许后台启动"
            tag.contains("oppo") || tag.contains("oneplus") || tag.contains("realme") ->
                "OPPO / 一加 / ColorOS" to "打开「应用详情 → 耗电管理」开启「允许完全后台行为」与「允许自启动」"
            tag.contains("vivo") || tag.contains("iqoo") ->
                "vivo / iQOO / OriginOS" to "打开「应用详情 → 耗电」选择「允许后台高耗电」，并在「权限 → 自启动」中放行"
            tag.contains("honor") ->
                "荣耀 / MagicOS" to "打开「应用详情 → 耗电管理 → 应用启动管理」关闭自动管理，允许自启动与后台活动"
            tag.contains("huawei") ->
                "华为 / HarmonyOS" to "打开「应用详情 → 应用启动管理」关闭自动管理，并开启允许自启动与后台活动"
            tag.contains("samsung") ->
                "三星 / One UI" to "打开「应用详情 → 电池」设为「不受限制」，并排除出「从不自动休眠的应用」"
            tag.contains("meizu") ->
                "魅族 / Flyme" to "打开「应用详情 → 省电策略/后台管理」设为「允许后台运行」"
            tag.contains("google") || tag.contains("pixel") ->
                "Pixel / 类原生" to "打开「应用详情 → 应用电池用量 → 点击「允许后台使用」文字」选择「不受限制」"
            else ->
                "当前设备" to "在系统电池优化列表中找到「万文输入法」，选择「不优化」或「不受限制」"
        }
    }
}
