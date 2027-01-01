/*
 * SPDX-FileCopyrightText: 2026 Wanwen IME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.wanwen.stats

import android.content.Context
import android.content.SharedPreferences
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.TimeUnit

/** 平均速度的最小分母：有效打字时间不足 1 秒算出来是噪音，直接给 0（界面显示「—」） */
private const val MIN_ACTIVE_MS = 1000

/**
 * 本机统计：按天记「打了多少字 / 上屏多少词 / 各词出现几次」，外加一份累计词表。
 *
 * 两份存储各管一件事：
 * - 按天明细落在 `SharedPreferences("wanwen_stats")`，键形如 `d.<yyyy-MM-dd>.typed`；
 * - 累计词表落在 `files/wanwen_userdict.json`（`{"词":次数}`），是词库同步的中间层——
 *   RIME 的 `*.userdb` 是二进制、不解析，客户端自己维护一份「上屏词 + 次数」。
 *
 * 进程级共享守护线程池与内存增量队列：
 * - 多处 `LocalStats(ctx)` 不再反复创建新线程池，也不再并发争写同一份 `wanwen_userdict.json`；
 * - 按键 / 上屏 / 触控救回全部在内存增量更新，700ms 防抖后合批落盘（原子 `.tmp` → `rename`），
 *   彻底避免在输入法主线程做全量 JSON 解析/序列化或拷贝词表。
 */
class LocalStats(
    context: Context,
) {
    private val app = context.applicationContext

    private val prefs: SharedPreferences =
        app.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private val dictFile: File get() = File(app.filesDir, USERDICT_FILE)

    /**
     * 一天的量。
     *
     * 速度三项（[keyPresses] / [activeMs] / [backspaces]）是后加的，带默认值——
     * 老数据没有这三个键时 [keyPresses] 退回 [typedChars]（那时一个字母键就是一个字），
     * 时间与退格按 0，于是「平均速度 / 准确率」显示空值，不编数字。
     */
    data class Day(
        val date: String,
        val typedChars: Int,
        val committedWords: Int,
        val words: Map<String, Int>,
        /** 0..23 点各打了多少字（热力图用；真实计数，不是估的） */
        val hourly: List<Int> = List(24) { 0 },
        /** 当日峰值速度：10 秒窗口内**按键数** × 6 折算成「键/分」，取当日最大 */
        val peakCpm: Int = 0,
        /** 当日按键次数（字母 / 数字 / 符号 / 空格 / 退格都算） */
        val keyPresses: Int = typedChars,
        /** 当日**有效打字时间**（毫秒）：只累计两次按键间隔 ≤ 3 秒的那部分 */
        val activeMs: Int = 0,
        /** 当日退格次数（准确率的分子） */
        val backspaces: Int = 0,
        /** 是否有新的 k./a./b. 三键；老数据只有 typedChars，不能拿它冒充准确率 */
        val speedTracked: Boolean = true,
        /** alpha77 输入构成：中文 / 英文 / 符号 / 语音字数（同样只来自真实上屏） */
        val chineseChars: Int = 0,
        val englishChars: Int = 0,
        val symbolChars: Int = 0,
        val voiceChars: Int = 0,
        val candidatePicks: Int = 0,
        val firstCandidatePicks: Int = 0,
    ) {
        /** 平均速度（键/分）：没有新口径数据或有效时间不足 1 秒就是 0 */
        val avgCpm: Int
            get() = if (speedTracked && activeMs >= MIN_ACTIVE_MS) {
                (keyPresses.toLong() * 60_000L / activeMs).toInt()
            } else {
                0
            }

        /**
         * 准确率（%）= 1 − 退格 / 按键。
         *
         * 没有按键时返回 **−1**（界面据此显示「—」，而不是拿 0 冒充 0%）。
         */
        val accuracyPercent: Int
            get() {
                if (!speedTracked || keyPresses <= 0) return -1
                val raw = (keyPresses.toLong() - backspaces) * 100L / keyPresses
                return raw.toInt().coerceIn(0, 100)
            }
    }

    // ---- 写：输入法调用 ----

    /** 速度窗口：最近 10 秒的按键时间戳（进程内，不落盘） */
    private val speedWindow = ArrayDeque<Long>()

    /** 上一次按键的时刻 / 日期（进程内）：间隔 ≤ [SESSION_GAP_MS] 才算「正在打字」 */
    private var lastKeyAt = 0L
    private var lastKeyDate = ""

    /**
     * 按了一个键（字母 / 数字 / 符号 / 空格 / 退格 / 功能键，见 `WanwenImeService.dispatchKey`）。
     *
     * @param backspace 这一下是不是退格
     */
    @Synchronized
    fun onKeyPress(backspace: Boolean = false) {
        val now = System.currentTimeMillis()
        val date = todayKey(now)
        // 跨天：窗口与「上一键」都作废（不然昨天的峰值会算进今天）
        if (lastKeyDate != date) {
            lastKeyDate = date
            lastKeyAt = 0L
            speedWindow.clear()
        }
        val gap = if (lastKeyAt > 0L) now - lastKeyAt else 0L
        lastKeyAt = now

        // 速度：10 秒窗口内的**按键数** × 6 = 键/分
        speedWindow.addLast(now)
        while (speedWindow.isNotEmpty() && now - speedWindow.first() > SPEED_WINDOW_MS) speedWindow.removeFirst()
        val cpm = speedWindow.size * (60_000 / SPEED_WINDOW_MS).toInt()

        synchronized(stateLock) {
            bump(keyKeyPresses(date), 1)
            if (backspace) bump(keyBackspaces(date), 1)
            if (gap in 1..SESSION_GAP_MS) bump(keyActiveMs(date), gap.toInt())
            val prevPeak = pendingPeaks[date] ?: 0
            if (cpm > prevPeak) pendingPeaks[date] = cpm
            scheduleFlush(prefs, dictFile)
        }
    }

    /** 只有「字数 + 时段」：速度那三笔账在 [onKeyPress] 里，别在这里重复算 */
    @Synchronized
    fun onCharTyped(count: Int = 1) {
        if (count <= 0) return
        val now = System.currentTimeMillis()
        val date = todayKey(now)
        val hour = currentHour(now)
        synchronized(stateLock) {
            bump(keyTyped(date), count)
            bump(keyHour(date, hour), count)
            scheduleFlush(prefs, dictFile)
        }
    }

    /** 上屏一个词：按真实可见字符计入今日字数 / 时段 / 输入构成，同时累进累计词表（全内存增量，700ms 防抖合批落盘） */
    fun onWordCommitted(text: String) {
        val word = text.trim()
        if (word.isEmpty()) return
        val now = System.currentTimeMillis()
        val date = todayKey(now)
        val hour = currentHour(now)
        val statWord = sanitizeWordForStats(word)
        var cn = 0
        var en = 0
        var sym = 0
        for (ch in word) {
            when {
                ch.code in 0x4E00..0x9FFF || ch.code in 0x3400..0x4DBF -> cn++
                ch.isLetter() && ch.code < 128 -> en++
                !ch.isWhitespace() -> sym++
            }
        }
        val visibleLen = cn + en + sym
        synchronized(stateLock) {
            if (visibleLen > 0) {
                bump(keyTyped(date), visibleLen)
                bump(keyHour(date, hour), visibleLen)
            }
            if (cn > 0) bump(keyComp(date, 0), cn)
            if (en > 0) bump(keyComp(date, 1), en)
            if (sym > 0) bump(keyComp(date, 2), sym)
            bump(keyWordCount(date), 1)
            if (statWord != null) {
                val dayMap = pendingWords.getOrPut(date) { HashMap() }
                dayMap[statWord] = (dayMap[statWord] ?: 0) + 1
                val cache = dictCache
                if (cache != null) {
                    cache[statWord] = (cache[statWord] ?: 0) + 1
                    trimDictLocked(cache)
                } else {
                    unappliedDictDeltas[statWord] = (unappliedDictDeltas[statWord] ?: 0) + 1
                }
                dictDirty = true
            }
            scheduleFlush(prefs, dictFile)
        }
    }

    /** 候选选择：记录总选择与首候选选中次数，供首候选率统计 */
    @Synchronized
    fun onCandidatePicked(first: Boolean) {
        val date = todayKey()
        synchronized(stateLock) {
            bump(keyCandidate(date, 0), 1)
            if (first) bump(keyCandidate(date, 1), 1)
            scheduleFlush(prefs, dictFile)
        }
    }

    /** 语音一次真实上屏：按非空白字符同步计入语音构成、今日字数与时段，不改词频学习 */
    @Synchronized
    fun onVoiceText(text: String) {
        val visibleLen = text.count { !it.isWhitespace() }
        if (visibleLen <= 0) return
        val now = System.currentTimeMillis()
        val date = todayKey(now)
        val hour = currentHour(now)
        synchronized(stateLock) {
            bump(keyComp(date, 3), visibleLen)
            bump(keyTyped(date), visibleLen)
            bump(keyHour(date, hour), visibleLen)
            scheduleFlush(prefs, dictFile)
        }
    }

    /** 服务端拉下来的词表并进本地（取较大者），供「同步后再打这个词」时计数不倒退 */
    fun mergeUserDict(remote: Map<String, Int>) {
        if (remote.isEmpty()) return
        val file = dictFile
        val snapshot: Map<String, Int>?
        synchronized(stateLock) {
            val dict = ensureDictLocked(file)
            var changed = false
            for ((rawWord, count) in remote) {
                val word = sanitizeWordForStats(rawWord) ?: continue
                if (count <= 0) continue
                val local = dict[word] ?: 0
                if (count > local) {
                    dict[word] = count
                    changed = true
                }
            }
            if (changed) {
                trimDictLocked(dict)
                snapshot = HashMap(dict)
            } else {
                snapshot = null
            }
        }
        if (snapshot != null) {
            writer.execute { writeDictAtomically(file, snapshot) }
        }
    }

    // ---- 触控增强：救回来的点按 ----

    /** 一次「落在键帽外、命中区内」的点击（合并进批处理，不每击写盘） */
    fun onTouchRescue() {
        val date = todayKey()
        synchronized(stateLock) {
            bump(keyRescue(date), 1)
            bump(KEY_RESCUE_TOTAL, 1)
            scheduleFlush(prefs, dictFile)
        }
    }

    /** 今天救回几次（设置页「触控增强」显示；合并未落盘增量保证读数实时） */
    fun touchRescuesToday(): Int {
        val key = keyRescue(todayKey())
        val pending = synchronized(stateLock) { pendingCounters[key] ?: 0 }
        return prefs.getInt(key, 0) + pending
    }

    /** 累计救回几次 */
    fun touchRescuesTotal(): Int {
        val pending = synchronized(stateLock) { pendingCounters[KEY_RESCUE_TOTAL] ?: 0 }
        return prefs.getInt(KEY_RESCUE_TOTAL, 0) + pending
    }

    private fun keyRescue(date: String): String = "r.$date"

    // ---- 读：首页 / 我的调用 ----

    /** 今天这一份；没有记录就是全 0（界面据此给空态，不编数字） */
    fun today(): Day = day(todayKey())

    /** 最近 [days] 天，按日期正序（最早在前）；缺失的日子补 0 */
    fun recent(days: Int): List<Day> {
        if (days <= 0) return emptyList()
        val formatter = dateFormatter()
        val now = System.currentTimeMillis()
        return (days - 1 downTo 0).map { offset ->
            val date = formatter.format(Date(now - offset * DAY_MS))
            day(date)
        }
    }

    /** 累计词表（副本，调用方可随意排序；线程安全） */
    fun userDict(): Map<String, Int> =
        synchronized(stateLock) {
            HashMap(ensureDictLocked(dictFile))
        }

    /**
     * 词库管理「个人词库」：编辑一条词条（词条名与频次），立即写入 `wanwen_userdict.json`。
     *
     * 只改本机累计词表（同步引擎读的就是这份）；历史当天统计不改写。失败返回可读原因。
     */
    fun replaceUserWord(
        oldWord: String,
        newWord: String,
        count: Int,
    ): Result<Unit> {
        val file = dictFile
        val snapshot: Map<String, Int>
        synchronized(stateLock) {
            val dict = ensureDictLocked(file)
            UserDictEdit.replace(dict, oldWord, newWord, count).getOrElse { return Result.failure(it) }
            trimDictLocked(dict)
            dictDirty = false
            snapshot = HashMap(dict)
        }
        writeDictAtomically(file, snapshot)
        return Result.success(Unit)
    }

    /** 词库管理「个人词库」：删除一条词条并立即落盘 */
    fun removeUserWord(word: String): Boolean {
        val file = dictFile
        val snapshot: Map<String, Int>
        synchronized(stateLock) {
            val dict = ensureDictLocked(file)
            val removed = UserDictEdit.remove(dict, word)
            if (!removed) return false
            dictDirty = false
            snapshot = HashMap(dict)
        }
        writeDictAtomically(file, snapshot)
        return true
    }

    /** 今日 Top N 词 */
    fun topWords(
        date: String = todayKey(),
        limit: Int = 5,
    ): List<Pair<String, Int>> =
        day(date).words.entries
            .sortedWith(compareByDescending<Map.Entry<String, Int>> { it.value }.thenBy { it.key })
            .take(limit)
            .map { it.key to it.value }

    /** 指定区间（最近 [days] 天）合并高频词；区间尚无记录时可由调用方决定是否回退累计词表 */
    fun periodTopWords(
        days: Int,
        limit: Int = 8,
    ): List<Pair<String, Int>> {
        val merged = HashMap<String, Int>()
        for (d in recent(days)) {
            d.words.forEach { (w, c) -> merged[w] = (merged[w] ?: 0) + c }
        }
        return merged.entries
            .sortedWith(compareByDescending<Map.Entry<String, Int>> { it.value }.thenBy { it.key })
            .take(limit)
            .map { it.key to it.value }
    }

    /** 累计词表 Top N（历史汇总兜底） */
    fun allTimeTopWords(limit: Int = 8): List<Pair<String, Int>> =
        userDict().entries
            .sortedWith(compareByDescending<Map.Entry<String, Int>> { it.value }.thenBy { it.key })
            .take(limit)
            .map { it.key to it.value }

    /** 区间汇总指标（含环比、连续打卡天数、24 小时节律、码效与准确率） */
    fun summarize(days: Int): StatsSummary {
        val window = recent(days * 2)
        val current = if (window.size >= days) window.takeLast(days) else window
        val prior = if (window.size > days) window.dropLast(days) else emptyList()
        val streakWindow = if (days >= 30) current else recent(30)
        return StatsAnalytics.summarize(current, prior, streakWindow)
    }

    /** 今天有没有任何记录——首页据此区分「空态」与「有数据」 */
    fun hasTodayData(): Boolean {
        val day = today()
        return day.typedChars > 0 || day.committedWords > 0
    }

    private fun day(date: String): Day {
        val typedKey = keyTyped(date)
        val wordCountKey = keyWordCount(date)
        val kpKey = keyKeyPresses(date)
        val activeKey = keyActiveMs(date)
        val bsKey = keyBackspaces(date)

        val pendingCounterSnapshot: Map<String, Int>
        val pendingPeakVal: Int
        val pendingWordMap: Map<String, Int>?
        synchronized(stateLock) {
            pendingCounterSnapshot = HashMap(pendingCounters)
            pendingPeakVal = pendingPeaks[date] ?: 0
            pendingWordMap = pendingWords[date]?.let { HashMap(it) }
        }

        val typed = prefs.getInt(typedKey, 0) + (pendingCounterSnapshot[typedKey] ?: 0)
        val words = prefs.getInt(wordCountKey, 0) + (pendingCounterSnapshot[wordCountKey] ?: 0)
        val map =
            runCatching {
                val json = JSONObject(prefs.getString(keyWords(date), null) ?: "{}")
                val merged = LinkedHashMap<String, Int>()
                json.keys().asSequence().forEach { k -> merged[k] = json.optInt(k, 0) }
                pendingWordMap?.forEach { (k, delta) -> merged[k] = (merged[k] ?: 0) + delta }
                merged
            }.getOrDefault(emptyMap())
        val hourly =
            (0..23).map { h ->
                val hk = keyHour(date, h)
                prefs.getInt(hk, 0) + (pendingCounterSnapshot[hk] ?: 0)
            }
        val kpPending = pendingCounterSnapshot[kpKey] ?: 0
        val hasTracked = prefs.contains(kpKey) || kpPending > 0
        val keyPresses =
            if (hasTracked) {
                prefs.getInt(kpKey, 0) + kpPending
            } else {
                typed
            }
        val comps = (0..3).map { k ->
            val ck = keyComp(date, k)
            prefs.getInt(ck, 0) + (pendingCounterSnapshot[ck] ?: 0)
        }
        val pickTotal = prefs.getInt(keyCandidate(date, 0), 0) + (pendingCounterSnapshot[keyCandidate(date, 0)] ?: 0)
        val pickFirst = prefs.getInt(keyCandidate(date, 1), 0) + (pendingCounterSnapshot[keyCandidate(date, 1)] ?: 0)
        return Day(
            date = date,
            typedChars = typed,
            committedWords = words,
            words = map,
            hourly = hourly,
            chineseChars = comps[0],
            englishChars = comps[1],
            symbolChars = comps[2],
            voiceChars = comps[3],
            candidatePicks = pickTotal,
            firstCandidatePicks = pickFirst,
            peakCpm = maxOf(prefs.getInt(keyPeakCpm(date), 0), pendingPeakVal),
            keyPresses = keyPresses,
            activeMs = prefs.getInt(activeKey, 0) + (pendingCounterSnapshot[activeKey] ?: 0),
            backspaces = prefs.getInt(bsKey, 0) + (pendingCounterSnapshot[bsKey] ?: 0),
            speedTracked = hasTracked,
        )
    }

    // ---- 日期（缓存当天午夜边界，避免每键创建 SimpleDateFormat / Calendar）----

    /** 本地时区的今天（`yyyy-MM-dd`） */
    fun todayKey(): String = todayKey(System.currentTimeMillis())

    private fun todayKey(nowMs: Long): String {
        synchronized(dateCacheLock) {
            if (nowMs in cachedDayStartMs until cachedDayEndMs && cachedDateKey.isNotEmpty()) {
                return cachedDateKey
            }
            val cal = Calendar.getInstance().apply { timeInMillis = nowMs }
            val y = cal.get(Calendar.YEAR)
            val m = cal.get(Calendar.MONTH) + 1
            val d = cal.get(Calendar.DAY_OF_MONTH)
            cachedDateKey = String.format(Locale.US, "%04d-%02d-%02d", y, m, d)
            cal.set(Calendar.HOUR_OF_DAY, 0)
            cal.set(Calendar.MINUTE, 0)
            cal.set(Calendar.SECOND, 0)
            cal.set(Calendar.MILLISECOND, 0)
            cachedDayStartMs = cal.timeInMillis
            cal.add(Calendar.DAY_OF_MONTH, 1)
            cachedDayEndMs = cal.timeInMillis
            return cachedDateKey
        }
    }

    private fun currentHour(nowMs: Long): Int {
        synchronized(dateCacheLock) {
            if (nowMs in cachedDayStartMs until cachedDayEndMs) {
                val h = ((nowMs - cachedDayStartMs) / HOUR_MS).toInt()
                if (h in 0..23) return h
            }
            val cal = Calendar.getInstance().apply { timeInMillis = nowMs }
            return cal.get(Calendar.HOUR_OF_DAY).coerceIn(0, 23)
        }
    }

    private fun dateFormatter(): SimpleDateFormat = SimpleDateFormat(DATE_PATTERN, Locale.US)

    private fun keyTyped(date: String): String = "$KEY_DAY_PREFIX$date$KEY_TYPED_SUFFIX"

    private fun keyWordCount(date: String): String = "$KEY_DAY_PREFIX$date$KEY_WORDS_COUNT_SUFFIX"

    private fun keyWords(date: String): String = "$KEY_DAY_PREFIX$date$KEY_WORDS_SUFFIX"

    private fun keyHour(
        date: String,
        hour: Int,
    ): String = "h.$date.$hour"

    private fun keyComp(date: String, kind: Int): String = "c.$date.$kind"

    private fun keyCandidate(date: String, kind: Int): String = "p.$date.$kind"

    private fun keyPeakCpm(date: String): String = "s.$date.peak"

    /** 按键数（`k.`，后加） */
    private fun keyKeyPresses(date: String): String = "k.$date"

    /** 有效打字时间毫秒（`a.`，后加） */
    private fun keyActiveMs(date: String): String = "a.$date"

    /** 退格数（`b.`，后加） */
    private fun keyBackspaces(date: String): String = "b.$date"

    companion object {
        const val PREFS_NAME = "wanwen_stats"

        /** 累计词表文件名（`files/` 下） */
        const val USERDICT_FILE = "wanwen_userdict.json"

        const val DATE_PATTERN = "yyyy-MM-dd"

        private const val HOUR_MS = 60L * 60 * 1000
        private const val DAY_MS = 24L * HOUR_MS

        /** 速度窗口（毫秒）：10 秒内按了几个键 × 6 = 键/分 */
        private const val SPEED_WINDOW_MS = 10_000L

        /** 有效打字时间的判定间距：两次按键隔得比这更久，中间那段不算「在打字」 */
        private const val SESSION_GAP_MS = 3_000L

        /** 累计词表容量上限：超过时保留高频词，避免 JSON 无限膨胀 */
        private const val MAX_USERDICT_WORDS = 20_000

        /** 计入词频统计的单条词最大字符数：避免长段粘贴文本/URL/凭据进统计表 */
        private const val MAX_STAT_WORD_CHARS = 16

        private const val KEY_DAY_PREFIX = "d."
        private const val KEY_TYPED_SUFFIX = ".typed"
        private const val KEY_WORDS_COUNT_SUFFIX = ".words"
        private const val KEY_WORDS_SUFFIX = ".w"

        /** 触控增强累计救回次数 */
        private const val KEY_RESCUE_TOTAL = "touch_rescue_total"

        // ---- 进程级共享状态与守护线程池（避免多实例泄漏线程与并发写坏文件）----

        private val stateLock = Any()
        private val saveLock = Any()
        private val dateCacheLock = Any()

        private var cachedDateKey: String = ""
        private var cachedDayStartMs: Long = 0L
        private var cachedDayEndMs: Long = 0L

        private var dictCache: MutableMap<String, Int>? = null
        private var lastPrunedDate: String = ""
        private val pendingCounters = HashMap<String, Int>()
        private val pendingPeaks = HashMap<String, Int>()
        private val pendingWords = HashMap<String, HashMap<String, Int>>()
        /** dictCache 尚未加载时暂存的词表增量；一旦 ensureDictLocked 加载磁盘立即合入并清空 */
        private val unappliedDictDeltas = HashMap<String, Int>()
        private var dictDirty = false
        private var flushScheduled = false

        private val writer =
            Executors.newSingleThreadExecutor { runnable ->
                Thread(runnable, "wanwen-stats").apply { isDaemon = true }
            }

        private val flusher: ScheduledExecutorService =
            Executors.newSingleThreadScheduledExecutor { runnable ->
                Thread(runnable, "wanwen-stats-flush").apply { isDaemon = true }
            }

        private fun bump(
            key: String,
            delta: Int,
        ) {
            pendingCounters[key] = (pendingCounters[key] ?: 0) + delta
        }

        private fun scheduleFlush(
            prefs: SharedPreferences,
            dictFile: File,
        ) {
            if (flushScheduled) return
            flushScheduled = true
            flusher.schedule({ flushAll(prefs, dictFile) }, 700, TimeUnit.MILLISECONDS)
        }

        private fun flushAll(
            prefs: SharedPreferences,
            dictFile: File,
        ) {
            val counters: Map<String, Int>
            val peaks: Map<String, Int>
            val dayWords: Map<String, Map<String, Int>>
            val shouldWriteDict: Boolean
            synchronized(stateLock) {
                flushScheduled = false
                if (pendingCounters.isEmpty() && pendingPeaks.isEmpty() &&
                    pendingWords.isEmpty() && !dictDirty
                ) {
                    return
                }
                counters = HashMap(pendingCounters)
                pendingCounters.clear()
                peaks = HashMap(pendingPeaks)
                pendingPeaks.clear()
                dayWords = HashMap<String, Map<String, Int>>(pendingWords.size).apply {
                    pendingWords.forEach { (d, m) -> put(d, HashMap(m)) }
                }
                pendingWords.clear()
                shouldWriteDict = dictDirty
                dictDirty = false
            }

            // 1. 合批写入 SharedPreferences（含当日词频 JSON）
            if (counters.isNotEmpty() || peaks.isNotEmpty() || dayWords.isNotEmpty()) {
                val editor = prefs.edit()
                for ((key, delta) in counters) {
                    editor.putInt(key, prefs.getInt(key, 0) + delta)
                }
                for ((date, peak) in peaks) {
                    val peakKey = "s.$date.peak"
                    editor.putInt(peakKey, maxOf(prefs.getInt(peakKey, 0), peak))
                }
                for ((date, deltas) in dayWords) {
                    val wordsKey = "$KEY_DAY_PREFIX$date$KEY_WORDS_SUFFIX"
                    val current =
                        runCatching { JSONObject(prefs.getString(wordsKey, null) ?: "{}") }.getOrDefault(JSONObject())
                    for ((word, delta) in deltas) {
                        current.put(word, current.optInt(word, 0) + delta)
                    }
                    editor.putString(wordsKey, current.toString())
                }
                editor.apply()
            }

            // 1b. 每天最多执行一次过期按天统计清理（默认保留 180 天），防 SP 无限膨胀
            val todayKey = cachedDateKey
            if (todayKey.length == 8 && todayKey != lastPrunedDate) {
                lastPrunedDate = todayKey
                pruneExpiredDays(prefs, todayKey)
            }

            // 2. 合批写入累计词表（磁盘读取移出 stateLock，防后台首读拖住主线程 onKeyPress）
            if (shouldWriteDict) {
                val needLoad = synchronized(stateLock) { dictCache == null }
                val preloaded =
                    if (needLoad) {
                        readDictFromDisk(dictFile)
                    } else {
                        null
                    }
                val snapshot =
                    synchronized(stateLock) {
                        val dict =
                            dictCache ?: (preloaded ?: linkedMapOf()).also { loaded ->
                                if (unappliedDictDeltas.isNotEmpty()) {
                                    for ((word, delta) in unappliedDictDeltas) {
                                        loaded[word] = (loaded[word] ?: 0) + delta
                                    }
                                    unappliedDictDeltas.clear()
                                    trimDictLocked(loaded)
                                }
                                dictCache = loaded
                            }
                        HashMap(dict)
                    }
                writeDictAtomically(dictFile, snapshot)
            }
        }

        /** 清理超过 [MAX_RETENTION_DAYS] 天的按天统计键（d.<yyyyMMdd>.* / s.<yyyyMMdd>.*） */
        private fun pruneExpiredDays(
            prefs: SharedPreferences,
            todayKey: String,
        ) {
            runCatching {
                val fmt = java.text.SimpleDateFormat("yyyyMMdd", java.util.Locale.US)
                val today = fmt.parse(todayKey) ?: return
                val cutoff = fmt.format(java.util.Date(today.time - MAX_RETENTION_DAYS * 86_400_000L))
                val toRemove =
                    prefs.all.keys.filter { key ->
                        val date =
                            when {
                                key.startsWith(KEY_DAY_PREFIX) && key.length >= KEY_DAY_PREFIX.length + 8 ->
                                    key.substring(KEY_DAY_PREFIX.length, KEY_DAY_PREFIX.length + 8)
                                key.startsWith("s.") && key.length >= 10 ->
                                    key.substring(2, 10)
                                else -> null
                            }
                        date != null && date.length == 8 && date.all(Char::isDigit) && date < cutoff
                    }
                if (toRemove.isNotEmpty()) {
                    val ed = prefs.edit()
                    toRemove.forEach { ed.remove(it) }
                    ed.apply()
                }
            }
        }

        private const val MAX_RETENTION_DAYS = 180L

        private fun readDictFromDisk(dictFile: File): MutableMap<String, Int> {
            val loaded = linkedMapOf<String, Int>()
            if (dictFile.isFile) {
                runCatching {
                    val json = JSONObject(dictFile.readText(Charsets.UTF_8))
                    json.keys().asSequence().forEach { word -> loaded[word] = json.optInt(word, 0) }
                }
            }
            return loaded
        }

        private fun ensureDictLocked(dictFile: File): MutableMap<String, Int> {
            dictCache?.let { return it }
            val loaded = readDictFromDisk(dictFile)
            if (unappliedDictDeltas.isNotEmpty()) {
                for ((word, delta) in unappliedDictDeltas) {
                    loaded[word] = (loaded[word] ?: 0) + delta
                }
                unappliedDictDeltas.clear()
                trimDictLocked(loaded)
            }
            dictCache = loaded
            return loaded
        }

        private fun trimDictLocked(dict: MutableMap<String, Int>) {
            if (dict.size <= MAX_USERDICT_WORDS + 500) return
            val keep =
                dict.entries
                    .sortedWith(compareByDescending<Map.Entry<String, Int>> { it.value }.thenBy { it.key })
                    .take(MAX_USERDICT_WORDS)
            dict.clear()
            for ((k, v) in keep) dict[k] = v
        }

        private fun writeDictAtomically(
            dictFile: File,
            snapshot: Map<String, Int>,
        ) {
            synchronized(saveLock) {
                runCatching {
                    val parent = dictFile.parentFile
                    if (parent != null && !parent.isDirectory) parent.mkdirs()
                    val json = JSONObject()
                    snapshot.forEach { (word, count) -> json.put(word, count) }
                    val tmp = File.createTempFile("wanwen_userdict_", ".tmp", parent)
                    try {
                        tmp.writeText(json.toString(), Charsets.UTF_8)
                        if (!tmp.renameTo(dictFile)) {
                            dictFile.delete()
                            if (!tmp.renameTo(dictFile)) {
                                tmp.delete()
                            }
                        }
                    } catch (e: Exception) {
                        tmp.delete()
                        throw e
                    }
                }
            }
        }

        /**
         * 统计词安全过滤：过滤超长文本、含控制字符、疑似邮箱/网址/纯数字串（如验证码、手机号），
         * 避免敏感明文落进统计与累计词表。
         */
        private fun sanitizeWordForStats(raw: String): String? {
            val word = raw.trim()
            if (word.isEmpty() || word.length > MAX_STAT_WORD_CHARS) return null
            if (word.any { it == '\n' || it == '\r' || it == '\t' || it == '@' || it == '/' || it == ':' }) return null
            if (word.all { it.isDigit() }) return null
            return word
        }
    }
}

/** 个人词库编辑的纯逻辑（JVM 单测直接覆盖；LocalStats 负责加锁与落盘） */
internal object UserDictEdit {
    const val MAX_WORD_CHARS = 16

    fun replace(
        dict: MutableMap<String, Int>,
        oldWord: String,
        newWord: String,
        count: Int,
    ): Result<Unit> {
        val old = oldWord.trim()
        val new = newWord.trim()
        if (old.isEmpty() || !dict.containsKey(old)) return Result.failure(NoSuchElementException("词条不存在：$oldWord"))
        if (new.isEmpty()) return Result.failure(IllegalArgumentException("词条不能为空"))
        if (new.length > MAX_WORD_CHARS) return Result.failure(IllegalArgumentException("词条最多 $MAX_WORD_CHARS 个字"))
        if (count <= 0) return Result.failure(IllegalArgumentException("频次必须大于 0"))
        if (new != old && dict.containsKey(new)) return Result.failure(IllegalStateException("已存在同名词条：$new"))
        dict.remove(old)
        dict[new] = count
        return Result.success(Unit)
    }

    fun remove(
        dict: MutableMap<String, Int>,
        word: String,
    ): Boolean {
        val key = word.trim()
        if (key.isEmpty()) return false
        return dict.remove(key) != null
    }
}

/** 区间统计汇总（纯数值模型，供统计页图表与指标卡直接使用，零造假） */
data class StatsSummary(
    val typedChars: Long,
    val committedWords: Long,
    val keyPresses: Long,
    val backspaces: Long,
    val activeMs: Long,
    val activeDays: Int,
    val totalDays: Int,
    val avgCpm: Int,
    val peakCpm: Int,
    /** -1 表示无击键数据 */
    val accuracyPercent: Int,
    /** 每词平均按键数（0f 表示无上屏词；越低说明简拼 / 联想 / 词库效率越高） */
    val keysPerWord: Float,
    /** 0..23 时汇总打字量 */
    val hourlyTotals: List<Int>,
    /** 高峰时段（0..23）；无数据时 -1 */
    val peakHour: Int,
    /** 当前连续活跃天数 */
    val streakDays: Int,
    /** 相对上一同等区间的打字量环比百分比（null 表示上一区间为 0 不可比） */
    val deltaPercent: Int?,
    val chineseChars: Long = 0L,
    val englishChars: Long = 0L,
    val symbolChars: Long = 0L,
    val voiceChars: Long = 0L,
    val firstCandidateRate: Int = -1,
)

/** 统计汇总纯算法（不依赖 Android，可在 JVM 直接单测） */
object StatsAnalytics {
    fun summarize(
        days: List<LocalStats.Day>,
        priorDays: List<LocalStats.Day> = emptyList(),
        streakWindow: List<LocalStats.Day> = days,
    ): StatsSummary {
        var typed = 0L
        var committed = 0L
        var totalKeys = 0L
        var totalBs = 0L
        var activeMs = 0L
        var trackedKeys = 0L
        var trackedActiveMs = 0L
        var activeDays = 0
        var peakCpm = 0
        var cn = 0L
        var en = 0L
        var sym = 0L
        var voice = 0L
        var picks = 0L
        var firstPicks = 0L
        val hourly = IntArray(24)

        for (d in days) {
            typed += d.typedChars.coerceAtLeast(0)
            committed += d.committedWords.coerceAtLeast(0)
            activeMs += d.activeMs.coerceAtLeast(0)
            if (d.peakCpm > peakCpm) peakCpm = d.peakCpm
            if (d.typedChars > 0 || d.committedWords > 0) activeDays++
            cn += d.chineseChars.coerceAtLeast(0)
            en += d.englishChars.coerceAtLeast(0)
            sym += d.symbolChars.coerceAtLeast(0)
            voice += d.voiceChars.coerceAtLeast(0)
            picks += d.candidatePicks.coerceAtLeast(0)
            firstPicks += d.firstCandidatePicks.coerceAtLeast(0)
            if (d.speedTracked && d.keyPresses > 0) {
                totalKeys += d.keyPresses
                totalBs += d.backspaces.coerceAtLeast(0)
                if (d.activeMs > 0) {
                    trackedKeys += d.keyPresses
                    trackedActiveMs += d.activeMs
                }
            }
            for (h in 0 until minOf(24, d.hourly.size)) {
                hourly[h] += d.hourly[h].coerceAtLeast(0)
            }
        }

        val avgCpm =
            if (trackedActiveMs >= MIN_ACTIVE_MS) {
                (trackedKeys * 60_000L / trackedActiveMs).toInt()
            } else {
                0
            }
        val accuracy =
            if (totalKeys > 0L) {
                (((totalKeys - totalBs) * 100L) / totalKeys).toInt().coerceIn(0, 100)
            } else {
                -1
            }
        val keysPerWord =
            if (committed > 0L && totalKeys > 0L) {
                (totalKeys.toFloat() / committed.toFloat()).coerceIn(0.5f, 30f)
            } else {
                0f
            }
        val maxHourVal = hourly.maxOrNull() ?: 0
        val peakHour = if (maxHourVal > 0) hourly.indexOfFirst { it == maxHourVal } else -1

        val streak = computeStreak(streakWindow)
        val priorTyped = priorDays.sumOf { it.typedChars.coerceAtLeast(0).toLong() }
        val deltaPercent =
            if (priorTyped > 0L) {
                (((typed - priorTyped) * 100L) / priorTyped).toInt().coerceIn(-99, 999)
            } else {
                null
            }

        return StatsSummary(
            typedChars = typed,
            committedWords = committed,
            keyPresses = totalKeys,
            backspaces = totalBs,
            activeMs = activeMs,
            activeDays = activeDays,
            totalDays = days.size,
            avgCpm = avgCpm,
            peakCpm = peakCpm,
            accuracyPercent = accuracy,
            keysPerWord = keysPerWord,
            hourlyTotals = hourly.toList(),
            peakHour = peakHour,
            streakDays = streak,
            deltaPercent = deltaPercent,
            chineseChars = cn,
            englishChars = en,
            symbolChars = sym,
            voiceChars = voice,
            firstCandidateRate = if (picks > 0L) (firstPicks * 100L / picks).toInt().coerceIn(0, 100) else -1,
        )
    }

    /** 连续打字天数：从今天倒推（若今天还没开始打字，允许从昨天起算，避免清晨归零） */
    fun computeStreak(days: List<LocalStats.Day>): Int {
        if (days.isEmpty()) return 0
        var idx = days.lastIndex
        fun active(d: LocalStats.Day) = d.typedChars > 0 || d.committedWords > 0
        if (!active(days[idx])) {
            if (idx == 0 || !active(days[idx - 1])) return 0
            idx--
        }
        var streak = 0
        while (idx >= 0 && active(days[idx])) {
            streak++
            idx--
        }
        return streak
    }
}
