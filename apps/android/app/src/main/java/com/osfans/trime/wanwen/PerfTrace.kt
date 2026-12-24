package com.osfans.trime.wanwen

import android.content.Context
import android.os.SystemClock
import android.util.Log
import android.view.View
import android.view.ViewTreeObserver
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean

/**
 * T-154 · 按键路径分段计时。
 *
 * **只读打点**：所有方法只记时间与输出日志，不改变任何加锁顺序、调用顺序或返回值；
 * 没有活动按键时全部是空操作。
 *
 * 输出到 logcat，tag `WanwenPerf`，一行一个 JSON。同一个键的两行 `k` 相同：
 *
 * ```
 * {"k":12,"ph":"eng","keyIn":0,"lock":37,"ready":0,"engine":41,"resp":11,"cand":9,"other":1,"q":0}
 * {"k":12,"ph":"ui","ui":7,"total":97,"drawn":true}
 * ```
 *
 * 字段（全部毫秒）：
 * - `keyIn`  进入 `dispatchKey` → 入队（这段含本地回显 `echoLetter`）
 * - `lock`   入队 → 拿到引擎串行槽位（`Dispatchers.Default.limitedParallelism(1)`）
 * - `ready`  拿到槽位 → `runOnReady` 放行（引擎生命周期就绪门）
 * - `engine` `processRimeKey` JNI 纯耗时（-1 = 没走到）
 * - `resp`   `getRimeResponse` JNI 纯耗时；`cand` = 本次返回候选条数
 * - `other`  引擎协程内除上面几段之外剩下的时间（消息投递等）
 * - `q`      入队时队列里已有几个键（>0 说明上一键还没跑完）
 * - `ui`     `submit` → 候选栏下一次 pre-draw（即该帧绘制前，含布局）
 * - `total`  该键从 `dispatchKey` 到候选栏可见的总时长
 * - `drawn`  false = 等不到帧（视图没挂上），`ui` 是兜底计时，不代表已画出来
 *
 * 引擎严格串行，所以 [active] 同一时刻只有一个；UI 侧用 [claim] 认领，超过
 * [PENDING_TTL_MS] 的旧记录不再认领（避免把上一键的时延记到别的刷新上）。
 */
object PerfTrace {
    private const val TAG = "WanwenPerf"

    /**
     * 诊断日志落盘口。主人不在电脑旁、拿不到 logcat，所以必须写文件。
     * 由 [attach] 在 Application 启动时注入；为 null 时只写 logcat（正式包即如此）。
     */
    @Volatile
    private var sink: File? = null

    /** 把每行打点同步追加到 Android/data/<包名>/files/logs/perf-<时间戳>.log */
    fun attach(context: Context) {
        runCatching {
            val dir = File(context.getExternalFilesDir(null), "logs")
            dir.mkdirs()
            val f = File(dir, "perf-" + System.currentTimeMillis() + ".log")
            sink = f
            Log.i(TAG, "perf file: " + f.absolutePath)
        }
    }

    /** 认领窗口：响应落到 UI 线程的正常间隔是同一帧内，超过这个值说明不是本次响应的刷新 */
    private const val PENDING_TTL_MS = 500L

    /** 等帧的兜底：1s 还没画就按「没画出来」收口，不留悬挂的监听 */
    private const val DRAW_FALLBACK_MS = 1000L

    /** 一次按键的记录 */
    class Rec(val id: Long, val keyInAt: Long) {
        var enqueueAt = 0L
        var acquiredAt = 0L
        var readyAt = 0L
        var engineMs = -1L
        var respMs = -1L
        var cand = -1
        var queueDepth = 0
        var respAt = 0L
        var submitAt = 0L
        var doneAt = 0L
    }

    private var seq = 0L

    /** 最近 8 个键：UI 收口要按 id 找到它，收口后移除 */
    private val live = ArrayDeque<Rec>()

    /** 引擎线程当前正在处理的键（由 [acquired] 设置、[finishEngine] 清空） */
    @Volatile
    private var active: Rec? = null

    /** 最近一次响应对应的键，等 UI 线程的候选刷新来认领 */
    @Volatile
    private var pending: Rec? = null

    private fun now() = SystemClock.uptimeMillis()

    @Synchronized
    fun begin(keyInAt: Long): Rec {
        val rec = Rec(++seq, keyInAt)
        live.addLast(rec)
        while (live.size > 8) live.removeFirst()
        return rec
    }

    /** 入队（`scope.launch(engineThread)` 之前） */
    fun enqueued(rec: Rec, queueDepth: Int) {
        rec.queueDepth = queueDepth
        rec.enqueueAt = now()
    }

    /** 拿到串行槽位（协程体第一行） */
    fun acquired(rec: Rec) {
        rec.acquiredAt = now()
        active = rec
    }

    // ---- 引擎侧：由 core/Rime.kt 在 JNI 前后调用 ----

    /** 引擎生命周期放行、即将进 JNI */
    fun engineStart() {
        active?.readyAt = now()
    }

    fun engineEnd(ms: Long) {
        active?.engineMs = ms
    }

    fun response(ms: Long, candidates: Int) {
        val rec = active ?: return
        rec.respMs = ms
        rec.cand = candidates
        rec.respAt = now()
        pending = rec
    }

    // ---- 收口 ----

    /** 引擎协程结束：打 `eng` 行，释放 active */
    fun finishEngine(rec: Rec) {
        rec.doneAt = now()
        if (active === rec) active = null
        val readyAt = if (rec.readyAt > 0) rec.readyAt else rec.acquiredAt
        val waitMs = readyAt - rec.enqueueAt
        val engineMs = rec.engineMs.coerceAtLeast(0)
        val respMs = rec.respMs.coerceAtLeast(0)
        val other = (rec.doneAt - rec.enqueueAt - waitMs - engineMs - respMs).coerceAtLeast(0)
        line(
            "{\"k\":" + rec.id +
                ",\"ph\":\"eng\"" +
                ",\"keyIn\":" + (rec.enqueueAt - rec.keyInAt).coerceAtLeast(0) +
                ",\"lock\":" + (rec.acquiredAt - rec.enqueueAt).coerceAtLeast(0) +
                ",\"ready\":" + (readyAt - rec.acquiredAt).coerceAtLeast(0) +
                ",\"engine\":" + rec.engineMs +
                ",\"resp\":" + rec.respMs +
                ",\"cand\":" + rec.cand +
                ",\"other\":" + other +
                ",\"q\":" + rec.queueDepth + "}",
        )
    }

    /** 候选栏要刷新了：认领这次刷新对应的键（不是按键引起的刷新就返回 null） */
    fun claim(): Rec? {
        val rec = pending ?: return null
        pending = null
        return if (now() - rec.respAt <= PENDING_TTL_MS) rec else null
    }

    /** 候选栏画到屏幕上时收口：下一次 pre-draw = 本帧绘制之前（布局已完成） */
    fun attachDraw(view: View?, rec: Rec) {
        if (view == null || !view.isAttachedToWindow) {
            if (view != null) view.post { finishUi(rec, drawn = false) } else finishUi(rec, drawn = false)
            return
        }
        val fired = AtomicBoolean(false)
        val once = { drawn: Boolean ->
            if (fired.compareAndSet(false, true)) finishUi(rec, drawn)
        }
        runCatching {
            val vto = view.viewTreeObserver
            vto.addOnPreDrawListener(
                object : ViewTreeObserver.OnPreDrawListener {
                    override fun onPreDraw(): Boolean {
                        runCatching { if (vto.isAlive) vto.removeOnPreDrawListener(this) }
                        once(true)
                        return true
                    }
                },
            )
            view.postDelayed({ once(false) }, DRAW_FALLBACK_MS)
        }.onFailure { once(false) }
    }

    private fun finishUi(rec: Rec, drawn: Boolean) {
        val at = now()
        val submitAt = if (rec.submitAt > 0) rec.submitAt else rec.doneAt
        line(
            "{\"k\":" + rec.id +
                ",\"ph\":\"ui\"" +
                ",\"ui\":" + (at - submitAt).coerceAtLeast(0) +
                ",\"total\":" + (at - rec.keyInAt).coerceAtLeast(0) +
                ",\"drawn\":" + drawn + "}",
        )
        synchronized(this) { live.remove(rec) }
    }

    private val perfWriter =
        java.util.concurrent.Executors.newSingleThreadExecutor { runnable ->
            Thread(runnable, "wanwen-perf-log").apply { isDaemon = true }
        }

    private fun line(json: String) {
        // 打点失败（比如被 R8 裁掉、或 Log 被限流）绝不能影响输入
        runCatching { Log.i(TAG, json) }
        // 诊断落盘走独立异步守护线程，不在主线程 onPreDraw 上做同步磁盘 IO
        val f = sink
        if (f != null) {
            perfWriter.execute {
                runCatching {
                    if (f.length() < 4L * 1024 * 1024) f.appendText(json + "\n")
                }
            }
        }
    }
}
