/*
 * SPDX-FileCopyrightText: 2026 Wanwen IME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.wanwen.pack

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * 拒绝码。**四道校验各一个码**，界面据此说清「哪一道没过」——`docs/设计-地基规范.md`
 * §17.2 的 ①–④ 与这里的 [EXTENSION] / [FORMAT] / [KIND] / [CHECKSUM] 一一对应。
 *
 * 为什么要码而不是只有文案：文案会改，判据不能改。单测与验收脚本按码断言，
 * 界面按码决定「是用户选错了文件（可重试）」还是「包本身坏了（别重试）」。
 */
enum class PackError(
    /** 界面上的第一句：这是哪一道校验 */
    val label: String,
) {
    EXTENSION("① 扩展名必须是 .wwp"),
    FORMAT("② manifest.format 必须是 1"),
    KIND("③ manifest.kind 必须是 plugin/dict/model"),
    CHECKSUM("④ files[].sha256 必须逐个匹配"),
    MANIFEST("清单缺失或不是合法 JSON"),
    STRUCTURE("包内容与清单对不上"),
    TOO_BIG("包体超过上限"),
    BUILTIN("内置项不可卸载"),
    REFERENCED("仍被引用，不能卸载"),
    NOT_FOUND("没有这个包"),
}

/** 带拒绝码的失败：`Result.failure(PackException(...))` 后界面仍能拿到「第几道」 */
class PackException(
    val code: PackError,
    message: String,
) : Exception(message)

/** 包的种类（§17.1）：`plugin` 能力数据 / `dict` 词库 / `model` 语言模型 */
enum class PackKind(val id: String) {
    PLUGIN("plugin"),
    DICT("dict"),
    MODEL("model"),
    ;

    companion object {
        fun of(id: String): PackKind? = entries.firstOrNull { it.id == id }
    }
}

/** 包内一个文件：路径相对包根、字节数、sha256 */
data class PackFile(
    val path: String,
    val size: Long,
    val sha256: String,
)

/** 依赖声明：缺任何一项就**拒绝启用**，不摆假开关（§4.1b） */
data class PackRequires(
    /** 相对用户数据目录（`files/rime/`）的路径，如 `opencc/emoji.json` */
    val data: List<String>,
    val lua: List<String>,
    val minAppVersion: String,
)

/** 出处：仓库 + 提交（参数与本体都要可回溯，§五） */
data class PackSource(
    val repo: String,
    val commit: String,
)

/**
 * `manifest.json`（包的唯一入口，`docs/设计-地基规范.md` §17.2）。
 *
 * 字段严格按 §五 / §17.2：`format / id / kind / version / source{repo,commit} / license /
 * files[{path,size,sha256}] / requires{data,lua,minAppVersion} / platforms`。
 * [name] 是可选的显示名（缺省用 id），只有界面用，判据不读。
 *
 * 解析**只做结构判定**，不碰 IO；四道校验里的 ②③ 在这里抛 [PackError.FORMAT] /
 * [PackError.KIND]，①④ 在 [PackInstaller]（要读文件、算哈希）。
 */
data class PackManifest(
    val format: Int,
    val id: String,
    val kind: PackKind,
    val version: String,
    val source: PackSource,
    val license: String,
    val files: List<PackFile>,
    val requires: PackRequires,
    val platforms: List<String>,
    val name: String = id,
) {
    /** 包体积（清单声明值之和），界面显示用 */
    val totalBytes: Long get() = files.sumOf { it.size }

    companion object {
        /** 我们的包格式版本；升版必须能同时读 v1（§十二） */
        const val FORMAT = 1

        private const val MANIFEST_NAME = "manifest.json"

        /** 包根下唯一的元数据文件名 */
        fun manifestName(): String = MANIFEST_NAME

        /** 解析 `manifest.json`；不符合就抛 [PackException]（调用方**不猜、不降级**） */
        fun parse(json: String): PackManifest {
            val root =
                runCatching { Json.parseToJsonElement(json) as? JsonObject }.getOrNull()
                    ?: throw PackException(PackError.MANIFEST, "manifest.json 不是合法的 JSON 对象")

            // ② format：不认识就拒绝——绝不「按 v1 猜着读」
            val format = text(root["format"])?.toIntOrNull()
                ?: throw PackException(PackError.FORMAT, "manifest.format 缺失或不是整数")
            if (format != FORMAT) {
                throw PackException(PackError.FORMAT, "manifest.format=$format，只认 $FORMAT")
            }

            // ③ kind：三选一
            val kindId = text(root["kind"]).orEmpty()
            val kind = PackKind.of(kindId)
                ?: throw PackException(
                    PackError.KIND,
                    "manifest.kind=\"$kindId\"，只认 ${PackKind.entries.joinToString("/") { it.id }}",
                )

            val id = text(root["id"]).orEmpty()
            if (!ID_PATTERN.matches(id)) {
                throw PackException(PackError.MANIFEST, "manifest.id=\"$id\" 不合规（小写字母数字与连字符）")
            }

            val version = text(root["version"]).orEmpty()
            if (version.isBlank()) throw PackException(PackError.MANIFEST, "manifest.version 缺失")

            val license = text(root["license"]).orEmpty()
            if (license.isBlank()) throw PackException(PackError.MANIFEST, "manifest.license 缺失（许可未写不许分发）")

            val src = root["source"] as? JsonObject
                ?: throw PackException(PackError.MANIFEST, "manifest.source{repo,commit} 缺失")
            val repo = text(src["repo"]).orEmpty()
            val commit = text(src["commit"]).orEmpty()
            if (repo.isBlank() || commit.isBlank()) {
                throw PackException(PackError.MANIFEST, "manifest.source 的 repo/commit 必须都写")
            }

            val filesJson = root["files"] as? JsonArray
                ?: throw PackException(PackError.MANIFEST, "manifest.files[] 缺失")
            if (filesJson.isEmpty()) throw PackException(PackError.MANIFEST, "manifest.files[] 为空")
            val files = filesJson.map { parseFile(it) }

            val requiresJson = root["requires"] as? JsonObject
                ?: throw PackException(PackError.MANIFEST, "manifest.requires{data,lua,minAppVersion} 缺失")
            val reqData = strings(requiresJson["data"])
            val reqLua = strings(requiresJson["lua"])
            reqData.forEach { path ->
                if (!isSafeRelativePath(path)) {
                    throw PackException(PackError.MANIFEST, "requires.data=\"$path\" 不是安全的相对路径")
                }
            }
            reqLua.forEach { path ->
                if (!isSafeRelativePath(path)) {
                    throw PackException(PackError.MANIFEST, "requires.lua=\"$path\" 不是安全的相对路径")
                }
            }
            val requires =
                PackRequires(
                    data = reqData,
                    lua = reqLua,
                    minAppVersion = text(requiresJson["minAppVersion"]).orEmpty(),
                )
            if (requires.minAppVersion.isBlank()) {
                throw PackException(PackError.MANIFEST, "manifest.requires.minAppVersion 缺失")
            }

            val platforms = strings(root["platforms"])
            if (platforms.isEmpty()) throw PackException(PackError.MANIFEST, "manifest.platforms[] 为空")

            return PackManifest(
                format = format,
                id = id,
                kind = kind,
                version = version,
                source = PackSource(repo = repo, commit = commit),
                license = license,
                files = files,
                requires = requires,
                platforms = platforms,
                name = text(root["name"]) ?: id,
            )
        }

        /** `^[a-z0-9][a-z0-9-]*$`：小写连字符命名，禁止大写与下划线（§十四 命名规则） */
        internal val ID_PATTERN = Regex("^[a-z0-9][a-z0-9-]*$")

        private fun parseFile(element: JsonElement): PackFile {
            val obj = element as? JsonObject
                ?: throw PackException(PackError.MANIFEST, "files[] 里有非对象条目")
            val path = text(obj["path"]).orEmpty()
            if (!isSafeRelativePath(path)) {
                throw PackException(PackError.MANIFEST, "files[].path=\"$path\" 不是安全的相对路径")
            }
            val size = text(obj["size"])?.toLongOrNull()
                ?: throw PackException(PackError.MANIFEST, "files[].size 缺失或不是整数（$path）")
            if (size <= 0L) throw PackException(PackError.MANIFEST, "files[].size 必须大于 0（$path）")
            val sha = text(obj["sha256"]).orEmpty().lowercase()
            if (!SHA256_PATTERN.matches(sha)) {
                throw PackException(PackError.MANIFEST, "files[].sha256 不是 64 位十六进制（$path）")
            }
            return PackFile(path = path, size = size, sha256 = sha)
        }

        private val SHA256_PATTERN = Regex("^[0-9a-f]{64}$")

        /**
         * 相对路径判定：不许绝对路径、不许 `..`、不许反斜杠、不许盘符。
         * 这是 zip-slip 的第一道闸——第二道在 [PackInstaller] 写盘时按 canonicalPath 再核一次。
         */
        fun isSafeRelativePath(path: String): Boolean {
            if (path.isBlank()) return false
            if (path.startsWith("/") || path.startsWith("\\")) return false
            if (path.contains('\\')) return false
            if (path.contains(':')) return false
            val parts = path.split('/')
            if (parts.any { it.isEmpty() || it == "." || it == ".." }) return false
            return true
        }

        private fun strings(element: JsonElement?): List<String> =
            (element as? JsonArray)?.mapNotNull { text(it) } ?: emptyList()

        /** 标量 → 文本（`1` → `"1"`、`true` → `"true"`）；null 与复合值返回 null */
        private fun text(element: JsonElement?): String? =
            when (element) {
                null, is JsonNull -> null
                is JsonPrimitive -> element.content
                else -> null
            }
    }
}

/**
 * 版本比较：`minAppVersion` 只用来挡「装到旧客户端上」，所以按**数字段**比，
 * 后缀（`-alpha21`）不参与——否则 `0.7.0` 与 `0.7.0-alpha21` 会被判成不同代。
 *
 * 无法解析时返回 null（调用方按「不拦」处理并在日志里说明，不假装拦住了）。
 */
object PackVersion {
    fun compare(
        candidate: String,
        minimum: String,
    ): Int? {
        val a = numbers(candidate) ?: return null
        val b = numbers(minimum) ?: return null
        val n = maxOf(a.size, b.size)
        for (i in 0 until n) {
            val x = a.getOrElse(i) { 0 }
            val y = b.getOrElse(i) { 0 }
            if (x != y) return x.compareTo(y)
        }
        return 0
    }

    fun satisfies(
        appVersion: String,
        minimum: String,
    ): Boolean = compare(appVersion, minimum)?.let { it >= 0 } ?: true

    private fun numbers(version: String): List<Int>? {
        val head = version.trim().takeWhile { it.isDigit() || it == '.' }
        val parts = head.split('.').filter { it.isNotEmpty() }
        if (parts.isEmpty()) return null
        return parts.map { it.toIntOrNull() ?: return null }
    }
}
