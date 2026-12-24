/*
 * SPDX-FileCopyrightText: 2026 Wanwen IME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.wanwen.pack

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject

/**
 * 内置项声明：`assets/builtin_plugins.json`（§17.3「内置 = 随 APK」）。
 *
 * ```jsonc
 * { "format": 1,
 *   "packs": [ { …与 manifest.json 同字段… } ] }
 * ```
 *
 * **字段含义与 `manifest.json` 完全一致**，只有 `files[].path` 指的是 APK 里的 assets
 * 路径（内置项没有安装目录，数据就在 assets 里）。因此内置与外部走同一套
 * [PackManifest] 解析与同一个界面——区别只在「能不能删」（内置不可卸载）。
 *
 * 解析失败**返回空列表**并保留原因：内置项缺失会让插件区少一项，但不该让设置页崩。
 */
object BuiltinPacks {
    const val ASSET = "builtin_plugins.json"

    private const val FORMAT = 1

    fun parse(json: String): List<PackManifest> {
        val root =
            runCatching { Json.parseToJsonElement(json) as? JsonObject }.getOrNull()
                ?: throw PackException(PackError.MANIFEST, "$ASSET 不是合法的 JSON 对象")
        val format = (root["format"] as? kotlinx.serialization.json.JsonPrimitive)?.content?.toIntOrNull()
        if (format != FORMAT) {
            throw PackException(PackError.FORMAT, "$ASSET 的 format=$format，只认 $FORMAT")
        }
        val packs = root["packs"] as? JsonArray
            ?: throw PackException(PackError.MANIFEST, "$ASSET 缺 packs[]")
        return packs.map { element ->
            val obj = element as? JsonObject
                ?: throw PackException(PackError.MANIFEST, "$ASSET 的 packs[] 里有非对象条目")
            PackManifest.parse(obj.toString())
        }
    }
}
