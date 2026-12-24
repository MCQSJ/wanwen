/*
 * SPDX-FileCopyrightText: 2026 Wanwen IME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.wanwen.config

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import timber.log.Timber
import java.io.File
import java.security.MessageDigest

/** 模型包里的一个文件（当前只有 `.gram` 本体；本体不进仓库，走 release 资产） */
data class ModelFile(
    /** 相对模型包根目录的路径，`payload/wanxiang-lts-zh-hans.gram` */
    val path: String,
    val sha256: String,
    val size: Long,
)

/**
 * 模型包里的一条官方参数。
 *
 * [value] 为 `null` = 官方文件里**没有**这个键（生成时整行不写）；
 * [source] 是出处（`文件:行号` 或「未确证」），只用于复核与界面标注。
 */
data class ModelParam(
    val key: String,
    val value: String?,
    val source: String,
)

/**
 * 一个模型包（v2 §3 的 v1 格式）。
 *
 * ```
 * models/<id>/
 * ├─ model.json      ← 唯一入口：元数据 + 参数 + 校验（程序只读它）
 * └─ payload/        ← 本体文件，文件名保持上游原名
 * ```
 *
 * `model.json` 里 `format` 必须是 [ModelPackageLoader.FORMAT]；打包器
 * `tools/pack-model.py` 负责生成并校验。
 */
data class ModelPackage(
    val format: Int,
    val id: String,
    val name: String,
    val version: String,
    val language: String,
    val files: List<ModelFile>,
    val repo: String,
    val commit: String,
    val tag: String,
    val minAppVersion: String,
    val params: List<ModelParam>,
) {
    /** 写进 `wanwen:insert:model:<id>` 段的行（已带两格缩进）；空值参数整行不写 */
    fun segmentLines(): List<String> {
        val lines = ArrayList<String>()
        params.forEach { p ->
            val v = p.value ?: return@forEach
            lines += "${CustomYaml.INDENT}${p.key}: ${CustomYaml.literal(v)}"
        }
        return lines
    }

    /** 本体文件（第一个条目）；没有条目返回 null */
    fun primaryFile(): ModelFile? = files.firstOrNull()

    /** 参数字典（生成/自检用） */
    fun paramMap(): Map<String, String> =
        params.mapNotNull { p -> p.value?.let { p.key to it } }.toMap()
}

object ModelPackageLoader {
    /** 随包清单的根目录（APK assets） */
    private const val ROOT = com.osfans.trime.core.data.Paths.MODELS

    /** 我们的模型包格式版本；不认识就拒绝（不猜） */
    const val FORMAT = 1

    /**
     * 解析 `model.json`。
     *
     * 严格：`format` 不认识、缺 `id`/`language`、文件条目缺 `sha256` 或 `size<=0`、
     * 参数为空 —— 一律返回 null（调用方据此**拒绝启用**并报错，不静默降级）。
     */
    fun parse(
        json: String,
        expectedId: String? = null,
    ): ModelPackage? {
        val root =
            runCatching { Json.parseToJsonElement(json) as? JsonObject }.getOrNull() ?: run {
                Timber.e("model.json 不是合法 JSON 对象")
                return null
            }
        val format = text(root["format"])?.toIntOrNull() ?: 0
        if (format != FORMAT) {
            Timber.e("模型包 format=%d 不是我们的格式 %d，拒绝加载", format, FORMAT)
            return null
        }
        val id = text(root["id"]).orEmpty()
        if (id.isBlank() || id.contains("..") || id.contains('/') || id.contains('\\')) {
            Timber.e("model.json id 缺失或非法：%s", id)
            return null
        }
        if (expectedId != null && id != expectedId) {
            Timber.e("模型包 id=%s 与目录 %s 不一致，拒绝加载", id, expectedId)
            return null
        }
        val language = text(root["language"]).orEmpty()
        if (language.isBlank()) {
            Timber.e("model.json 缺 language")
            return null
        }
        val filesJson = root["files"] as? kotlinx.serialization.json.JsonArray ?: return null
        val files = ArrayList<ModelFile>()
        filesJson.forEach { element ->
            val f = element as? JsonObject ?: return@forEach
            val path = text(f["path"]).orEmpty()
            val sha = text(f["sha256"]).orEmpty()
            val size = text(f["size"])?.toLongOrNull() ?: 0L
            if (path.isBlank() || sha.isBlank() || size <= 0L ||
                !com.osfans.trime.wanwen.pack.PackManifest.isSafeRelativePath(path)
            ) {
                Timber.e("模型包文件条目不完整或路径非法（path/sha256/size）：%s", element)
                return null
            }
            files += ModelFile(path = path, sha256 = sha.lowercase(), size = size)
        }
        if (files.isEmpty()) {
            Timber.e("模型包 files 为空")
            return null
        }

        val paramsObj = root["params"] as? JsonObject ?: run {
            Timber.e("模型包缺 params")
            return null
        }
        val sourceByKey = HashMap<String, String>()
        (root["paramsSource"] as? kotlinx.serialization.json.JsonArray)?.forEach { element ->
            val s = element as? JsonObject ?: return@forEach
            val key = text(s["key"]).orEmpty()
            if (key.isBlank()) return@forEach
            val file = text(s["file"]).orEmpty()
            val line = text(s["line"])?.toIntOrNull() ?: 0
            sourceByKey[key] = if (line > 0) "$file:$line" else file.ifBlank { "未确证" }
        }
        val params = ArrayList<ModelParam>()
        paramsObj.forEach { (key, element) ->
            params += ModelParam(key = key, value = text(element), source = sourceByKey[key].orEmpty())
        }
        if (params.isEmpty()) {
            Timber.e("模型包 params 为空")
            return null
        }
        if (params.none { it.key == "grammar/language" }) {
            Timber.w("模型包 %s 参数里没有 grammar/language，模型不会生效", id)
        }

        val src = root["source"] as? JsonObject
        return ModelPackage(
            format = format,
            id = id,
            name = text(root["name"]) ?: id,
            version = text(root["version"]).orEmpty(),
            language = language,
            files = files,
            repo = text(src?.get("repo")).orEmpty(),
            commit = text(src?.get("commit")).orEmpty(),
            tag = text(src?.get("tag")).orEmpty(),
            minAppVersion = text(root["minAppVersion"]).orEmpty(),
            params = params,
        )
    }

    /** 从 assets 读一个模型包；缺清单或格式不对返回 null（调用方报错，不猜） */
    fun load(
        loader: (String) -> String?,
        id: String,
    ): ModelPackage? {
        val json = loader("$ROOT/$id/model.json") ?: run {
            Timber.e("assets 里没有 models/%s/model.json", id)
            return null
        }
        return parse(json, expectedId = id)
    }

    /**
     * 按语言名匹配随包官方清单，返回完整参数字典。
     *
     * 裸 `.gram`（没有 `model.json`）和旧 `plugins.json` 缺 `params` 的存量条目都走这里；
     * 匹配不到才回退通用安全默认（调用方负责）。
     */
    fun officialParamsFor(
        loader: (String) -> String?,
        language: String,
    ): Map<String, String>? {
        for (id in com.osfans.trime.wanwen.config.InsertRegistry.MODEL_IDS) {
            val json = loader("$ROOT/$id/model.json") ?: continue
            val pkg = parse(json, expectedId = id) ?: continue
            if (pkg.language == language) return pkg.paramMap()
        }
        return null
    }

    /** 标量 → 文本（`5` → `"5"`、`false` → `"false"`）；`null` 与复合值返回 null */
    private fun text(element: JsonElement?): String? =
        when (element) {
            null, is JsonNull -> null
            is JsonPrimitive -> element.content
            else -> null
        }
}

/**
 * 模型包在设备上的落点与**校验**。
 *
 * 布局（用户目录 `files/` 下）：
 * ```
 * files/models/<id>/payload/<上游文件名>
 * ```
 * `model.json` 随包（APK assets，受版本控制），本体（418 MB）走 release 资产放进上面这个
 * 目录。启用前必须过 [verify]：文件存在、字节数一致、**sha256 一致**——任一不满足就
 * 拒绝启用（v2 §3 / §六.4）。
 */
object ModelStore {
    fun dir(
        baseDir: File,
        id: String,
    ): File = File(File(baseDir, "models"), id)

    fun file(
        baseDir: File,
        id: String,
        path: String,
    ): File = File(dir(baseDir, id), path)

    private const val DIR_RIME = com.osfans.trime.core.data.Paths.RIME

    /**
     * 本体文件在设备上的**候选路径**：
     * 1. `files/models/<id>/payload/<name>`——标准包布局（下载后解压到包目录）；
     * 2. `files/rime/<name>`——引擎布局：librime 的 octagram 只按 `grammar/language`
     *    在用户目录/随包目录里找 `<language>.gram`（`librime-octagram/src/octagram.cc:172-186`
     *    → `gram_db.cc`），文件不在用户目录里模型就加载不到。
     */
    fun candidates(
        baseDir: File,
        pkg: ModelPackage,
        f: ModelFile,
    ): List<File> =
        listOf(
            file(baseDir, pkg.id, f.path),
            File(File(baseDir, DIR_RIME), File(f.path).name),
        )

    /** 实际命中的本体路径（第一个存在的候选）；都没有返回 null */
    fun locate(
        baseDir: File,
        pkg: ModelPackage,
        f: ModelFile,
    ): File? = candidates(baseDir, pkg, f).firstOrNull { it.isFile }

    /** 推荐安装位置：引擎布局（`files/rime/<name>`），让 librime 直接找得到 */
    fun installTarget(
        baseDir: File,
        f: ModelFile,
    ): File = File(File(baseDir, DIR_RIME), File(f.path).name)

    /** 只查「在不在 + 字节数」（不读全文）：界面每帧都要用，哈希留给启用那一刻 */
    fun presenceError(
        baseDir: File,
        pkg: ModelPackage,
    ): String? {
        pkg.files.forEach { f ->
            val target = locate(baseDir, pkg, f)
                ?: return "缺少本体 ${f.path}（约 ${f.size} 字节）：放到 files/${DIR_RIME}/ 或 files/models/${pkg.id}/${f.path}"
            if (target.length() != f.size) {
                return "本体字节数不符（${target.name} 清单 ${f.size}，实际 ${target.length()}）"
            }
        }
        return null
    }

    /** 校验全部文件：存在 + 字节数 + sha256 */
    fun verify(
        baseDir: File,
        pkg: ModelPackage,
    ): Result<Unit> {
        presenceError(baseDir, pkg)?.let { return Result.failure(IllegalStateException(it)) }
        pkg.files.forEach { f ->
            val target = locate(baseDir, pkg, f) ?: return Result.failure(IllegalStateException("缺少本体 ${f.path}"))
            val actual = runCatching { sha256(target) }.getOrElse {
                return Result.failure(IllegalStateException("读取模型本体失败：${it.message}"))
            }
            if (!actual.equals(f.sha256, ignoreCase = true)) {
                return Result.failure(
                    IllegalStateException(
                        "模型本体 ${f.path} 的 sha256 与清单不一致（清单 ${f.sha256}，实际 $actual），拒绝启用",
                    ),
                )
            }
        }
        return Result.success(Unit)
    }

    fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buf = ByteArray(1 shl 20)
            while (true) {
                val n = input.read(buf)
                if (n <= 0) break
                digest.update(buf, 0, n)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }
}
