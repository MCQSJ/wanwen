/*
 * SPDX-FileCopyrightText: 2026 Wanwen IME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.wanwen.sync

import android.content.Context
import com.osfans.trime.wanwen.WanwenImeService
import com.osfans.trime.wanwen.WanwenSettings
import com.osfans.trime.wanwen.WanwenSpec
import com.osfans.trime.wanwen.account.AccountStore
import com.osfans.trime.wanwen.net.SyncEngineReason
import com.osfans.trime.wanwen.net.WanwenApi
import com.osfans.trime.wanwen.predict.BigramExport
import com.osfans.trime.wanwen.predict.LocalBigramStore
import com.osfans.trime.wanwen.stats.LocalStats
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException

/**
 * 同步客户端：把本机的三样东西打包成契约里的三种负载，先拉后推。
 *
 * - `config`：几何与效果键（不含账号与同步开关本身）
 * - `dict`：上屏词 + 次数（来自 [LocalStats]，RIME 的 `*.userdb` 是二进制、不解析）
 * - `phrases`：常用语数组
 *
 * 策略是**本地优先**：每次先 `GET` 拿服务端版本，合并完再 `PUT` 带 `If-Match`；
 * 版本冲突（409）时按「词条级合并、取 count 较大者」重试一次，再冲突就放弃并如实报错。
 *
 * **全部方法是阻塞的**——调用方放到后台线程（`Thread` / `Executor`）里跑。
 */
class SyncEngine(
    context: Context,
) {
    private val settings = WanwenSettings(context)
    private val account = AccountStore(context)
    private val stats = LocalStats(context)
    private val appContext = context.applicationContext

    /** 优先复用 IME 进程内共享实例，避免线程泄漏及与 IME 内存缓存互相覆盖 */
    private inline fun <T> withBigram(block: (LocalBigramStore) -> T): T {
        val active = WanwenImeService.activeBigramStore()
        if (active != null) return block(active)
        val temp = LocalBigramStore(File(appContext.filesDir, LocalBigramStore.FILE_NAME))
        return try {
            block(temp)
        } finally {
            runCatching { temp.close() }
        }
    }

    /** 一次同步的结论；`message` 是给界面看的一行中文，成功时为空 */
    data class Outcome(
        val ok: Boolean,
        val message: String,
    )

    /**
     * 同步所有「有权限且开着开关」的项。
     *
     * 某一项失败不影响其它项：按顺序做，第一个失败的原因带回界面，已成功的项照样落盘。
     */
    fun syncAll(): Outcome =
        synchronized(syncLock) {
            if (!settings.onlineFeaturesEnabled) {
                return Outcome(false, "当前处于纯离线模式，请先开启在线功能")
            }
            if (settings.syncMode == WanwenSettings.SYNC_MODE_CLOSED) {
                return Outcome(false, "云同步未开启")
            }
            if (settings.syncMode == WanwenSettings.SYNC_MODE_WEBDAV) {
                if (settings.webdavUrl.isBlank()) return Outcome(false, "WebDAV 未配置")
                val result = syncWebDavAll()
                if (result.ok) {
                    account.lastSyncAt = System.currentTimeMillis()
                    account.lastSyncError = ""
                } else {
                    account.lastSyncError = result.message
                }
                return result
            }
            if (!account.isLoggedIn) return Outcome(false, "请先登录账号")
            val api = WanwenApi(account.baseUrl, account.token)
            val kinds =
                buildList {
                    if (account.syncConfig && account.hasPermission(AccountStore.PERM_SYNC_CONFIG)) add(KIND_CONFIG)
                    if (settings.syncPersonal && account.hasPermission(AccountStore.PERM_SYNC_DICT)) add(KIND_DICT)
                    if (settings.syncPhrase && account.hasPermission(AccountStore.PERM_SYNC_PHRASES)) add(KIND_PHRASES)
                }
            if (kinds.isEmpty()) {
                return Outcome(false, "没有可同步的项")
            }
            var firstFailure: Outcome? = null
            for (kind in kinds) {
                val result = syncOne(api, kind)
                if (!result.ok && firstFailure == null) {
                    firstFailure = result
                }
            }
            if (firstFailure != null) {
                account.lastSyncError = firstFailure.message
                return firstFailure
            }
            account.lastSyncAt = System.currentTimeMillis()
            account.lastSyncError = ""
            Outcome(true, "")
        }

    /**
     * 上报今天的统计。
     *
     * 一天只发一次（按本地日期去重）：同一天重复进 App 不会重复计数。
     * 未登录、没权限、没数据都直接返回，不发请求。
     */
    fun ingestStatsIfNeeded(): Outcome =
        synchronized(ingestLock) {
            if (!account.isLoggedIn) return Outcome(false, "未登录")
            if (!account.hasPermission(AccountStore.PERM_STATS_VIEW)) return Outcome(false, "没有上报权限")
            val today = stats.todayKey()
            if (account.lastIngestedDate == today) return Outcome(true, "")
            if (!stats.hasTodayData()) return Outcome(false, "今天还没有数据")
            val day = stats.today()
            val words = JSONArray()
            day.words.entries.sortedByDescending { it.value }.forEach { (word, count) ->
                words.put(JSONObject().put("word", word).put("count", count))
            }
            val body =
                JSONObject()
                    .put("date", today)
                    .put("typed_chars", day.typedChars)
                    .put("committed_words", day.committedWords)
                    .put("words", words)
            try {
                WanwenApi(account.baseUrl, account.token).statsIngest(body)
                account.lastIngestedDate = today
                Outcome(true, "")
            } catch (e: IOException) {
                Outcome(false, "服务器地址不通")
            } catch (e: WanwenApi.ApiException) {
                Outcome(false, reasonOf(e))
            }
        }

    // ---- 单类同步 ----

    private fun syncOne(
        api: WanwenApi,
        kind: String,
    ): Outcome {
        val local = buildPayload(kind)
        val remote =
            try {
                api.syncGet(kind)
            } catch (e: IOException) {
                return Outcome(false, "服务器地址不通")
            } catch (e: WanwenApi.ApiException) {
                return Outcome(false, reasonOf(e))
            }
        var merged = merge(kind, local, remote.payload)
        var version = remote.version
        var attempt = 0
        while (true) {
            val put =
                try {
                    api.syncPut(kind, merged, version)
                } catch (e: IOException) {
                    return Outcome(false, "服务器地址不通")
                } catch (e: WanwenApi.ApiException) {
                    return Outcome(false, reasonOf(e))
                }
            when {
                put.ok -> {
                    applyMerged(kind, merged)
                    return Outcome(true, "")
                }

                put.reason == SyncEngineReason.CONFLICT && attempt < WanwenSpec.SYNC_CONFLICT_RETRY -> {
                    attempt += 1
                    // 别人刚写过：重新拉一遍，词条级合并，取 count 较大者，再推一次
                    val latest =
                        try {
                            api.syncGet(kind)
                        } catch (e: IOException) {
                            return Outcome(false, "服务器地址不通")
                        } catch (e: WanwenApi.ApiException) {
                            return Outcome(false, reasonOf(e))
                        }
                    merged = merge(kind, merged, latest.payload)
                    version = latest.version
                }

                else -> return Outcome(false, "服务端版本冲突，请稍后再试")
            }
        }
    }

    /** 打包本地数据；`config` 不含账号与同步开关本身 */
    private fun buildPayload(kind: String): JSONObject {
        val nowSec = System.currentTimeMillis() / 1000L
        return when (kind) {
            KIND_DICT -> {
                // 契约：{version, entries:[{key,count,updated_at}]}
                val entries = JSONArray()
                stats.userDict().entries
                    .sortedByDescending { it.value }
                    .forEach { (word, count) ->
                        entries.put(
                            JSONObject()
                                .put("key", word)
                                .put("count", count)
                                .put("updated_at", nowSec),
                        )
                    }
                val stable = withBigram { it.exportStable(2) }
                val bigramEntries = JSONArray()
                stable.forEach { item ->
                    bigramEntries.put(
                        JSONObject()
                            .put("prev", item.prev)
                            .put("next", item.next)
                            .put("count", item.count)
                            .put("updated_at", if (item.updatedAtMs > 0L) item.updatedAtMs / 1000L else 0L),
                    )
                }
                val tombstones = JSONObject()
                withBigram { store ->
                    store.tombstonesSnapshot().forEach { (key, ts) -> tombstones.put(key, ts / 1000L) }
                }
                JSONObject()
                    .put("entries", entries)
                    .put("bigram_entries", bigramEntries)
                    .put("bigram_tombstones", tombstones)
            }

            KIND_PHRASES -> {
                // 契约：{version, items:[{text,created_at}]}
                val items = JSONArray()
                settings.phrases.forEach { text ->
                    items.put(
                        JSONObject()
                            .put("text", text)
                            .put("created_at", nowSec),
                    )
                }
                JSONObject().put("items", items)
            }

            else -> {
                val geometry =
                    JSONObject()
                        .put(WanwenSettings.KEY_KEYBOARD_HEIGHT, settings.keyboardHeightDp)
                        .put(WanwenSettings.KEY_BOTTOM_AREA, settings.bottomAreaDp)
                        .put(WanwenSettings.KEY_SIDE_PADDING, settings.sidePaddingDp.toDouble())
                        .put(WanwenSettings.KEY_GAP_H, settings.keyGapDp.toDouble())
                        .put(WanwenSettings.KEY_RADIUS, settings.keyRadiusDp.toDouble())
                val effects =
                    JSONObject()
                        .put(WanwenSettings.KEY_BUBBLE, settings.bubbleEnabled)
                        .put(WanwenSettings.KEY_HAPTIC, settings.hapticMode.name)
                val touch = JSONObject()
                for ((lane, landscape) in listOf("portrait" to false, "landscape" to true)) {
                    for (slot in listOf("letters", "t9")) {
                        val calSlot =
                            if (slot == "t9") {
                                com.osfans.trime.wanwen.touch.TouchCalibrationSlot.T9
                            } else {
                                com.osfans.trime.wanwen.touch.TouchCalibrationSlot.LETTERS
                            }
                        val state = settings.loadTouchCalibration(landscape, 1f, calSlot) ?: continue
                        touch.put(
                            "${lane}_$slot",
                            JSONObject()
                                .put("ldx", state.leftDx.toDouble())
                                .put("ldy", state.leftDy.toDouble())
                                .put("ln", state.leftSamples)
                                .put("rdx", state.rightDx.toDouble())
                                .put("rdy", state.rightDy.toDouble())
                                .put("rn", state.rightSamples),
                        )
                    }
                }
                JSONObject().put("geometry", geometry).put("effects", effects).put("touch_calibration", touch)
            }
        }
    }

    private fun merge(
        kind: String,
        local: JSONObject,
        remote: JSONObject,
    ): JSONObject =
        when (kind) {
            KIND_DICT -> {
                val merged = JSONObject()
                val counts = linkedMapOf<String, Int>()
                val updatedAt = linkedMapOf<String, Long>()
                val nowSec = System.currentTimeMillis() / 1000L
                fun absorb(source: JSONObject?) {
                    val entries = source?.optJSONArray("entries") ?: return
                    for (index in 0 until entries.length()) {
                        val entry = entries.optJSONObject(index) ?: continue
                        val word = entry.optString("key", entry.optString("word", "")).trim()
                        if (word.isEmpty()) continue
                        val count = entry.optInt("count", 0)
                        val ts = entry.optLong("updated_at", nowSec)
                        if (count > (counts[word] ?: 0)) counts[word] = count
                        if (ts > (updatedAt[word] ?: 0L)) updatedAt[word] = ts
                    }
                }
                absorb(remote)
                absorb(local)
                val entries = JSONArray()
                counts.entries.sortedByDescending { it.value }.forEach { (word, count) ->
                    // 严格遵循同步契约：{key, count, updated_at}
                    entries.put(
                        JSONObject()
                            .put("key", word)
                            .put("count", count)
                            .put("updated_at", updatedAt[word] ?: nowSec),
                    )
                }
                merged.put("entries", entries)
                // alpha76 个人联想词对：count>=2 + 30 天删除墓碑，按 (prev,next) 取 max(count)
                val localPairs = readBigramPairs(local, nowSec)
                val remotePairs = readBigramPairs(remote, nowSec)
                val localTombs = readTombstones(local)
                val remoteTombs = readTombstones(remote)
                val mergedBigram =
                    BigramSyncMerge.merge(
                        localPairs,
                        remotePairs,
                        localTombs,
                        remoteTombs,
                        nowSec * 1000L,
                    )
                val outPairs = JSONArray()
                mergedBigram.pairs.forEach { e ->
                    outPairs.put(
                        JSONObject()
                            .put("prev", e.prev)
                            .put("next", e.next)
                            .put("count", e.count)
                            .put("updated_at", e.updatedAtMs / 1000L),
                    )
                }
                val outTombs = JSONObject()
                mergedBigram.tombstones.forEach { (k, ts) -> outTombs.put(k, ts / 1000L) }
                merged.put("bigram_entries", outPairs)
                merged.put("bigram_tombstones", outTombs)
            }

            KIND_PHRASES -> {
                // 双向保序去重合并常用语（本地优先，保留远端新增项）
                val mergedItems = JSONArray()
                val seen = LinkedHashSet<String>()
                for (arr in listOf(local.optJSONArray("items"), remote.optJSONArray("items"))) {
                    if (arr == null) continue
                    for (i in 0 until arr.length()) {
                        val obj = arr.optJSONObject(i) ?: continue
                        val text = obj.optString("text", "")
                        if (text.isNotEmpty() && seen.add(text)) {
                            mergedItems.put(obj)
                        }
                    }
                }
                JSONObject().put("items", mergedItems)
            }

            else -> {
                // 新设备尚未同步过（lastSyncAt == 0）且云端有配置时优先拉取云端，避免本机默认值覆盖云端
                if (account.lastSyncAt == 0L && remote.length() > 0) remote else local
            }
        }

    /** 把合并后的服务端内容回写到本地（词库、常用语、以及新设备首次拉取的配置） */
    private fun applyMerged(
        kind: String,
        merged: JSONObject,
    ) {
        when (kind) {
            KIND_DICT -> {
                val entries = merged.optJSONArray("entries") ?: return
                val map = linkedMapOf<String, Int>()
                for (index in 0 until entries.length()) {
                    val entry = entries.optJSONObject(index) ?: continue
                    val word = entry.optString("key", entry.optString("word", "")).trim()
                    if (word.isEmpty()) continue
                    map[word] = entry.optInt("count", 0)
                }
                stats.mergeUserDict(map)
                val pairs = readBigramPairs(merged, System.currentTimeMillis() / 1000L)
                val tombs = readTombstones(merged)
                withBigram { store ->
                    store.mergeSynced(
                        pairs.map { BigramExport(it.prev, it.next, it.count) },
                        tombs,
                    )
                }
            }

            KIND_PHRASES -> {
                val items = merged.optJSONArray("items") ?: return
                val remote = (0 until items.length()).mapNotNull { index ->
                    val raw = items.opt(index)
                    val text =
                        when (raw) {
                            is JSONObject -> raw.optString("text", "")
                            else -> raw?.toString().orEmpty()
                        }
                    text.ifBlank { null }
                }
                if (settings.phrases.isEmpty() && remote.isNotEmpty()) {
                    settings.phrases = remote
                }
            }

            KIND_CONFIG -> {
                if (account.lastSyncAt != 0L) return
                merged.optJSONObject("geometry")?.let { g ->
                    if (g.has(WanwenSettings.KEY_KEYBOARD_HEIGHT)) {
                        settings.keyboardHeightDp = g.optInt(WanwenSettings.KEY_KEYBOARD_HEIGHT, settings.keyboardHeightDp)
                    }
                    if (g.has(WanwenSettings.KEY_BOTTOM_AREA)) {
                        settings.bottomAreaDp = g.optInt(WanwenSettings.KEY_BOTTOM_AREA, settings.bottomAreaDp)
                    }
                    if (g.has(WanwenSettings.KEY_SIDE_PADDING)) {
                        settings.sidePaddingDp = g.optDouble(WanwenSettings.KEY_SIDE_PADDING, settings.sidePaddingDp.toDouble()).toFloat()
                    }
                    if (g.has(WanwenSettings.KEY_GAP_H)) {
                        settings.keyGapDp = g.optDouble(WanwenSettings.KEY_GAP_H, settings.keyGapDp.toDouble()).toFloat()
                    }
                    if (g.has(WanwenSettings.KEY_RADIUS)) {
                        settings.keyRadiusDp = g.optDouble(WanwenSettings.KEY_RADIUS, settings.keyRadiusDp.toDouble()).toFloat()
                    }
                }
                merged.optJSONObject("touch_calibration")?.let { t ->
                    for ((lane, landscape) in listOf("portrait" to false, "landscape" to true)) {
                        for (slot in listOf("letters", "t9")) {
                            val o = t.optJSONObject("${lane}_$slot") ?: continue
                            val calSlot =
                                if (slot == "t9") {
                                    com.osfans.trime.wanwen.touch.TouchCalibrationSlot.T9
                                } else {
                                    com.osfans.trime.wanwen.touch.TouchCalibrationSlot.LETTERS
                                }
                            settings.saveTouchCalibration(
                                landscape,
                                1f,
                                com.osfans.trime.wanwen.touch.ThumbOffsetCalibrator.State(
                                    leftDx = o.optDouble("ldx", 0.0).toFloat(),
                                    leftDy = o.optDouble("ldy", 0.0).toFloat(),
                                    leftSamples = o.optInt("ln", 0),
                                    rightDx = o.optDouble("rdx", 0.0).toFloat(),
                                    rightDy = o.optDouble("rdy", 0.0).toFloat(),
                                    rightSamples = o.optInt("rn", 0),
                                ),
                                calSlot,
                            )
                        }
                    }
                }
                merged.optJSONObject("effects")?.let { e ->
                    if (e.has(WanwenSettings.KEY_BUBBLE)) {
                        settings.bubbleEnabled = e.optBoolean(WanwenSettings.KEY_BUBBLE, settings.bubbleEnabled)
                    }
                    if (e.has(WanwenSettings.KEY_HAPTIC)) {
                        val name = e.optString(WanwenSettings.KEY_HAPTIC, "")
                        com.osfans.trime.wanwen.HapticMode.entries.firstOrNull { it.name == name }?.let {
                            settings.hapticMode = it
                        }
                    }
                }
            }
        }
    }

    private fun readBigramPairs(
        root: JSONObject?,
        nowSec: Long,
    ): List<BigramSyncMerge.PairEntry> {
        val arr = root?.optJSONArray("bigram_entries") ?: return emptyList()
        val out = ArrayList<BigramSyncMerge.PairEntry>(arr.length())
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val prev = o.optString("prev", "")
            val next = o.optString("next", "")
            if (prev.isBlank() || next.isBlank()) continue
            out += BigramSyncMerge.PairEntry(prev, next, o.optInt("count", 0), o.optLong("updated_at", nowSec) * 1000L)
        }
        return out
    }

    private fun readTombstones(root: JSONObject?): Map<String, Long> {
        val obj = root?.optJSONObject("bigram_tombstones") ?: return emptyMap()
        val out = HashMap<String, Long>()
        obj.keys().forEach { key ->
            val sec = obj.optLong(key, 0L)
            if (sec > 0L) out[key] = sec * 1000L
        }
        return out
    }

    /** WebDAV 传输层：先 MKCOL，严格区分 404 与网络/鉴权/解密错误，严禁失败时 PUT 覆盖云端 */
    private fun syncWebDavAll(): Outcome {
        val client = WebDavClient(settings.webdavUrl, settings.webdavUser, settings.webdavPassword)
        val pass = settings.syncPassphrase
        runCatching { client.mkcol("wanwen-sync") }
        val kinds =
            buildList {
                add(KIND_CONFIG)
                if (settings.syncPersonal) add(KIND_DICT)
                if (settings.syncPhrase) add(KIND_PHRASES)
            }
        var firstFailure: Outcome? = null
        for (kind in kinds) {
            val path = "wanwen-sync/$kind.wanwen"
            val local = buildPayload(kind)
            val resp =
                runCatching { client.getWithStatus(path) }.getOrElse { err ->
                    if (firstFailure == null) firstFailure = Outcome(false, "WebDAV 拉取失败：${err.message ?: "网络异常"}")
                    continue
                }
            val remote: JSONObject =
                when {
                    resp.status == 404 -> JSONObject()
                    resp.status !in 200..299 -> {
                        if (firstFailure == null) firstFailure = Outcome(false, "WebDAV 拉取失败（HTTP ${resp.status}）")
                        continue
                    }
                    resp.body == null -> {
                        if (firstFailure == null) firstFailure = Outcome(false, "WebDAV 返回为空")
                        continue
                    }
                    else -> {
                        val text = String(resp.body, Charsets.UTF_8)
                        val jsonText =
                            if (pass.isNotEmpty()) {
                                E2eeBox.decrypt(text, pass) ?: run {
                                    if (firstFailure == null) firstFailure = Outcome(false, "WebDAV 解密失败（口令不匹配或数据损坏）")
                                    continue
                                }
                            } else {
                                text
                            }
                        runCatching { JSONObject(jsonText) }.getOrElse {
                            if (firstFailure == null) firstFailure = Outcome(false, "WebDAV 云端数据格式异常")
                            continue
                        }
                    }
                }
            val merged = merge(kind, local, remote)
            val mergedText =
                if (pass.isNotEmpty()) {
                    E2eeBox.encrypt(merged.toString(), pass)
                } else {
                    merged.toString()
                }
            val ok = runCatching { client.put(path, mergedText.toByteArray(Charsets.UTF_8)) }.getOrDefault(false)
            if (!ok) {
                if (firstFailure == null) firstFailure = Outcome(false, "WebDAV 写入失败")
            } else {
                applyMerged(kind, merged)
            }
        }
        return firstFailure ?: Outcome(true, "")
    }

    private fun reasonOf(error: WanwenApi.ApiException): String =
        when {
            error.httpStatus == 401 || error.code == SyncEngineReason.UNAUTHORIZED -> "登录状态已失效，请重新登录"
            error.httpStatus == 403 -> "管理员未开放这项权限"
            else -> "服务端返回 ${error.httpStatus}"
        }

    private fun JSONArray?.isNullOrEmpty(): Boolean = this == null || length() == 0

    companion object {
        const val KIND_CONFIG = "config"
        const val KIND_DICT = "dict"
        const val KIND_PHRASES = "phrases"

        private val syncLock = Any()
        private val ingestLock = Any()
    }
}
