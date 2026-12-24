/*
 * SPDX-FileCopyrightText: 2026 Wanwen IME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.wanwen.pack

import com.osfans.trime.wanwen.config.DictCatalog

import timber.log.Timber
import java.io.File
import java.security.MessageDigest
import java.util.zip.ZipEntry
import java.util.zip.ZipFile

/**
 * 装一个 Pack（`docs/设计-地基规范.md` §17.2）。
 *
 * `.wwp` 外层是 zip 容器，对外只认这一个扩展名；容器里固定是
 * `manifest.json` + `payload/…`。**四道校验，缺一拒绝**：
 *
 * | # | 判据 | 拒绝码 |
 * |:--:|:---|:---|
 * | ① | 扩展名必须是 `.wwp`（`.zip` / `.apk` / 无扩展名一律拒） | [PackError.EXTENSION] |
 * | ② | `manifest.format == 1` | [PackError.FORMAT] |
 * | ③ | `kind ∈ {plugin,dict,model}` | [PackError.KIND] |
 * | ④ | 每个 `files[].sha256` 逐个比对，**任一不符即拒绝** | [PackError.CHECKSUM] |
 *
 * **不落盘任何文件**：四道全过之前只在内存里算哈希；落盘先解到 `<id>.tmp`，
 * 全部写成功才换成正式目录，所以「装了一半」这种状态不存在。
 *
 * 这个类**不碰 Android**（只用 `java.io` / `java.util.zip` / `MessageDigest`），
 * 因此装包规则可以在 JVM 单测里逐条钉死，不用起模拟器。
 */
class PackInstaller(
    /** 用户数据根目录（`context.getExternalFilesDir(null)`）；包落在 `<baseDir>/packs/<kind>/<id>/` */
    private val baseDir: File,
    /** 单包解压后体积上限，防 zip 炸弹（模型包最大 418 MB，留足余量） */
    private val maxTotalBytes: Long = 2L * 1024 * 1024 * 1024,
) {
    /** `packs/` 根 */
    fun packsRoot(): File = File(baseDir, DIR_PACKS)

    /** 某类包的目录：`packs/<kind>/` */
    fun kindDir(kind: PackKind): File = File(packsRoot(), kind.id)

    /** 某个包的安装目录：`packs/<kind>/<id>/` */
    fun targetDir(manifest: PackManifest): File = File(kindDir(manifest.kind), manifest.id)

    fun install(file: File): Result<InstalledPack> = runCatching { installOrThrow(file) }

    /**
     * 直接装一份 `.dict.yaml`（不要求 `.wwp` 容器）。
     *
     * Rime 引擎本来只认 `*.dict.yaml` + 同名 `name:` 头；manifest 是为了列表、校验、
     * 卸载、多文件包才加的壳。单文件词库不该被迫打包：这里在 `packs/dict/<name>/`
     * 里补一份**合成清单**，后面的启用/停用/卸载与 `.wwp` 完全同一条路。
     *
     * 文件名与头部 `name:` 必须一致；不一致时**以头部为准**给文件改名，并让界面提示。
     */
    fun installYaml(file: File): Result<InstalledPack> = runCatching {
        val lower = file.name.lowercase()
        val isYaml =
            lower.endsWith(".dict.yaml") || lower.endsWith(".yaml") || lower.endsWith(".yml")
        if (!isYaml) {
            throw PackException(PackError.EXTENSION, "只接受 .dict.yaml / .yaml / .yml：${file.name}")
        }
        val header = DictPacks.headerOf(file)
        val rawName =
            header["name"]?.takeIf { it.isNotBlank() }
                ?: file.name
                    .removeSuffix(".dict.yaml")
                    .removeSuffix(".yaml")
                    .removeSuffix(".yml")
                    .ifBlank { throw PackException(PackError.STRUCTURE, "读不出词库名（头部缺 name:）") }
        // 严格防路径穿越：词库名不许含路径分隔符、.. 或特殊字符
        if (!SAFE_DICT_NAME.matches(rawName) || rawName.contains("..")) {
            throw PackException(PackError.STRUCTURE, "词库名非法（禁止路径或特殊字符）：$rawName")
        }
        val dictName = rawName
        // 合成包 id 必须符合 PackManifest.ID_PATTERN，否则后续 PackRegistry 无法读回/卸载
        val id =
            dictName.lowercase()
                .replace(Regex("[^a-z0-9-]+"), "-")
                .trim('-')
                .takeIf { it.isNotEmpty() && PackManifest.ID_PATTERN.matches(it) }
                ?: throw PackException(PackError.STRUCTURE, "无法生成合法包 id：$dictName")

        val kindRoot = kindDir(PackKind.DICT).apply { mkdirs() }
        val kindCanonical = kindRoot.canonicalPath + File.separator
        val dir = File(kindRoot, id)
        if (!dir.canonicalPath.startsWith(kindCanonical)) {
            throw PackException(PackError.STRUCTURE, "词库目录逃出 packs/dict：$id")
        }
        val tmp = File(kindRoot, "$id$TMP_SUFFIX-${System.nanoTime()}")
        if (!tmp.mkdirs()) {
            throw PackException(PackError.STRUCTURE, "建不了临时目录：${tmp.absolutePath}")
        }
        try {
            val payloadDir = File(tmp, DictCatalog.PAYLOAD_DIR).apply { mkdirs() }
            val target = File(payloadDir, "$dictName.dict.yaml")
            if (!target.canonicalPath.startsWith(payloadDir.canonicalPath + File.separator)) {
                throw PackException(PackError.STRUCTURE, "词库文件路径非法：$dictName")
            }
            file.copyTo(target, overwrite = true)
            val digest = target.toFileDigest()
            val manifest =
                PackManifest(
                    format = PackManifest.FORMAT,
                    id = id,
                    kind = PackKind.DICT,
                    version = header["version"]?.takeIf { it.isNotBlank() } ?: "local",
                    source = PackSource("local", "-"),
                    license = header["license"]?.takeIf { it.isNotBlank() } ?: "unspecified",
                    files = listOf(PackFile("${DictCatalog.PAYLOAD_DIR}/$dictName.dict.yaml", digest.size, digest.sha256)),
                    requires = PackRequires(emptyList(), emptyList(), "0"),
                    platforms = listOf("android"),
                    name = dictName,
                )
            File(tmp, PackManifest.manifestName()).writeText(manifestJson(manifest))
            replaceDirectoryAtomically(tmp, dir)
            InstalledPack(manifest, dir, builtin = false)
        } catch (e: Throwable) {
            tmp.deleteRecursively()
            throw e
        }
    }

    /** 合成清单：字段与 `.wwp` 里的 manifest.json 完全一致，`PackManifest.parse` 能原样读回 */
    private fun manifestJson(m: PackManifest): String =
        buildString {
            append("{\n")
            append("  \"format\": ${m.format},\n")
            append("  \"id\": \"${m.id.jsonEscape()}\",\n")
            append("  \"kind\": \"${m.kind.id}\",\n")
            append("  \"version\": \"${m.version.jsonEscape()}\",\n")
            append("  \"source\": {\"repo\": \"${m.source.repo.jsonEscape()}\", \"commit\": \"${m.source.commit.jsonEscape()}\"},\n")
            append("  \"license\": \"${m.license.jsonEscape()}\",\n")
            append("  \"files\": [")
            m.files.forEachIndexed { index, f ->
                if (index > 0) append(", ")
                append("{\"path\": \"${f.path.jsonEscape()}\", \"size\": ${f.size}, \"sha256\": \"${f.sha256}\"}")
            }
            append("],\n")
            append("  \"requires\": {\"data\": [], \"lua\": [], \"minAppVersion\": \"${m.requires.minAppVersion.jsonEscape()}\"},\n")
            append("  \"platforms\": [")
            m.platforms.forEachIndexed { index, p -> if (index > 0) append(", "); append("\"${p.jsonEscape()}\"") }
            append("],\n")
            append("  \"name\": \"${m.name.jsonEscape()}\"\n")
            append("}\n")
        }

    private fun String.jsonEscape(): String =
        buildString {
            this@jsonEscape.forEach { ch ->
                when (ch) {
                    '\\' -> append("\\\\")
                    '"' -> append("\\\"")
                    '\n' -> append("\\n")
                    '\r' -> append("\\r")
                    '\t' -> append("\\t")
                    else -> {
                        if (ch.code < 0x20) {
                            append("\\u")
                            append(ch.code.toString(16).padStart(4, '0'))
                        } else {
                            append(ch)
                        }
                    }
                }
            }
        }

    private fun installOrThrow(file: File): InstalledPack {
        // ① 扩展名
        if (!file.isFile) {
            throw PackException(PackError.NOT_FOUND, "文件不存在：${file.absolutePath}")
        }
        val ext = file.extension.lowercase()
        if (ext != EXTENSION) {
            throw PackException(
                PackError.EXTENSION,
                "只接受 .$EXTENSION（收到 ${if (ext.isEmpty()) "无扩展名" else ".$ext"}）：${
                    file.name
                }",
            )
        }

        val zip =
            runCatching { ZipFile(file) }.getOrElse {
                throw PackException(PackError.STRUCTURE, "不是合法的 zip 容器：${it.message}")
            }
        zip.use { open -> return installFrom(open, file) }
    }

    private fun installFrom(
        zip: ZipFile,
        file: File,
    ): InstalledPack {
        val entries = zip.entries().toList().filterNot { it.isDirectory }
        val byName = LinkedHashMap<String, ZipEntry>(entries.size)
        for (entry in entries) {
            if (byName.put(entry.name, entry) != null) {
                throw PackException(PackError.STRUCTURE, "包里有重复条目：${entry.name}")
            }
        }

        // ②③ 清单结构 + format + kind（parse 内部抛 FORMAT / KIND）
        val manifestEntry = byName[PackManifest.manifestName()]
            ?: throw PackException(PackError.STRUCTURE, "包根没有 ${PackManifest.manifestName()}")
        val manifestBytes = readBounded(zip, manifestEntry, MAX_MANIFEST_BYTES)
        val manifestText = manifestBytes.toString(Charsets.UTF_8)
        val manifest = PackManifest.parse(manifestText)

        // 结构：清单声明的每个文件都得在包里；包里也不许有清单之外的东西
        val declared = manifest.files.map { it.path }.toSet()
        manifest.files.forEach { f ->
            if (!byName.containsKey(f.path)) {
                throw PackException(PackError.STRUCTURE, "清单声明了 ${f.path}，但包里没有这个文件")
            }
        }
        entries.forEach { entry ->
            if (entry.name != PackManifest.manifestName() && entry.name !in declared) {
                throw PackException(PackError.STRUCTURE, "包里有清单之外的条目：${entry.name}")
            }
        }

        if (manifest.totalBytes > maxTotalBytes) {
            throw PackException(
                PackError.TOO_BIG,
                "解压后 ${manifest.totalBytes} 字节，超过上限 $maxTotalBytes",
            )
        }

        // ④ 逐个比对 sha256 —— 全部通过之前不写一个字节，并实时限流防 zip 炸弹
        var remainingTotal = maxTotalBytes
        manifest.files.forEach { f ->
            val entry = byName.getValue(f.path)
            val actual = digest(zip, entry, maxBytes = remainingTotal)
            remainingTotal -= actual.size
            if (actual.size != f.size) {
                throw PackException(
                    PackError.CHECKSUM,
                    "${f.path} 字节数不符（清单 ${f.size}，实际 ${actual.size}）",
                )
            }
            if (!actual.sha256.equals(f.sha256, ignoreCase = true)) {
                throw PackException(
                    PackError.CHECKSUM,
                    "${f.path} 的 sha256 不符（清单 ${f.sha256}，实际 ${actual.sha256}）",
                )
            }
        }

        return extract(zip, entries, manifest, manifestBytes, file)
    }

    /** 解到 `<id>.tmp`，全写完再原子换成正式目录；中途失败不留半个包且回滚旧包 */
    private fun extract(
        zip: ZipFile,
        entries: List<ZipEntry>,
        manifest: PackManifest,
        manifestBytes: ByteArray,
        source: File,
    ): InstalledPack {
        val target = targetDir(manifest)
        target.parentFile?.mkdirs()
        val tmp = File(target.parentFile, "${manifest.id}$TMP_SUFFIX-${System.nanoTime()}")
        if (!tmp.mkdirs()) {
            throw PackException(PackError.STRUCTURE, "建不了临时目录：${tmp.absolutePath}")
        }
        try {
            // 清单原样落盘（复用已校验字节，不二次读盘）
            File(tmp, PackManifest.manifestName()).writeBytes(manifestBytes)

            var extractedTotal = 0L
            val root = tmp.canonicalPath + File.separator
            entries.forEach { entry ->
                if (entry.name == PackManifest.manifestName()) return@forEach
                val out = File(tmp, entry.name)
                // zip-slip 第二道闸：解析后的真实路径必须还在 tmp 之下
                if (!out.canonicalPath.startsWith(root)) {
                    throw PackException(PackError.STRUCTURE, "条目路径逃出包目录：${entry.name}")
                }
                out.parentFile?.mkdirs()
                zip.getInputStream(entry).use { input ->
                    out.outputStream().use { output ->
                        val buf = ByteArray(1 shl 16)
                        while (true) {
                            val n = input.read(buf)
                            if (n <= 0) break
                            extractedTotal += n
                            if (extractedTotal > maxTotalBytes) {
                                throw PackException(PackError.TOO_BIG, "解压总字节超过上限 $maxTotalBytes")
                            }
                            output.write(buf, 0, n)
                        }
                    }
                }
            }

            replaceDirectoryAtomically(tmp, target)
        } catch (e: Throwable) {
            tmp.deleteRecursively()
            throw e
        }

        Timber.i("PACK 已安装：%s/%s（%d 个文件）from %s", manifest.kind.id, manifest.id, manifest.files.size, source.name)
        return InstalledPack(manifest = manifest, dir = target, builtin = false)
    }

    /** 替换目录：先把旧目录改名为 `.old` 备份，新目录就位后再删旧备份，失败时回滚 */
    private fun replaceDirectoryAtomically(
        tmp: File,
        target: File,
    ) {
        target.parentFile?.mkdirs()
        val backup = File(target.parentFile, "${target.name}.old-${System.nanoTime()}")
        val hadOld = target.exists()
        if (hadOld && !target.renameTo(backup)) {
            throw PackException(PackError.STRUCTURE, "无法备份旧包目录：${target.absolutePath}")
        }
        try {
            if (!tmp.renameTo(target)) {
                tmp.copyRecursively(target, overwrite = true)
                tmp.deleteRecursively()
            }
            if (hadOld) backup.deleteRecursively()
        } catch (e: Throwable) {
            target.deleteRecursively()
            if (hadOld) backup.renameTo(target)
            throw e
        }
    }

    private fun readBounded(
        zip: ZipFile,
        entry: ZipEntry,
        limit: Long,
    ): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        zip.getInputStream(entry).use { input ->
            val buf = ByteArray(8192)
            var total = 0L
            while (true) {
                val n = input.read(buf)
                if (n <= 0) break
                total += n
                if (total > limit) {
                    throw PackException(PackError.TOO_BIG, "${entry.name} 超过上限 $limit 字节")
                }
                out.write(buf, 0, n)
            }
        }
        return out.toByteArray()
    }

    private data class Digest(
        val sha256: String,
        val size: Long,
    )

    private fun digest(
        zip: ZipFile,
        entry: ZipEntry,
        maxBytes: Long,
    ): Digest {
        val md = MessageDigest.getInstance("SHA-256")
        var size = 0L
        zip.getInputStream(entry).use { input ->
            val buf = ByteArray(1 shl 16)
            while (true) {
                val n = input.read(buf)
                if (n <= 0) break
                size += n
                if (size > maxBytes) {
                    throw PackException(PackError.TOO_BIG, "${entry.name} 实际体积超过声明/上限")
                }
                md.update(buf, 0, n)
            }
        }
        return Digest(md.digest().joinToString("") { "%02x".format(it) }, size)
    }

    private fun File.toFileDigest(): Digest =
        inputStream().use { input ->
            val md = MessageDigest.getInstance("SHA-256")
            var size = 0L
            val buf = ByteArray(1 shl 16)
            while (true) {
                val n = input.read(buf)
                if (n <= 0) break
                md.update(buf, 0, n)
                size += n
            }
            Digest(md.digest().joinToString("") { "%02x".format(it) }, size)
        }

    companion object {
        /** 唯一认可的扩展名（`.wwp` = wanwen pack） */
        const val EXTENSION = "wwp"

        /** 安装目录名（`packs/`） */
        const val DIR_PACKS = com.osfans.trime.core.data.Paths.PACKS

        private const val TMP_SUFFIX = ".tmp"
        private const val MAX_MANIFEST_BYTES = 1L * 1024 * 1024
        private val SAFE_DICT_NAME = Regex("^[A-Za-z0-9][A-Za-z0-9._-]*$")
    }
}

/**
 * 一个**已安装**的包。
 *
 * [builtin] 为 true 时 [dir] 是 null —— 内置项在 APK 的 assets 里（`builtin_plugins.json`
 * 声明），没有可删的目录，所以不可卸载（§17.3）。
 */
data class InstalledPack(
    val manifest: PackManifest,
    val dir: File?,
    val builtin: Boolean,
) {
    val id: String get() = manifest.id
    val kind: PackKind get() = manifest.kind
    val displayName: String get() = manifest.name
}
