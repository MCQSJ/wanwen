/*
 * SPDX-FileCopyrightText: 2026 Wanwen IME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.wanwen

import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.SystemClock
import android.view.inputmethod.InputConnection
import com.osfans.trime.wanwen.account.AccountStore
import com.osfans.trime.wanwen.sync.ClipboardSyncClient
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import timber.log.Timber

/**
 * 剪贴板提示条与撤销条协调器（从 [WanwenImeService] 阶段二抽出）。
 *
 * 只做三件事：输入视图出现时读一次、输入视图活着时监听一次变化、候选槽空闲时显示一次。
 * 密码框 / 敏感框一次都不读；日志只记 len 与 hash，不记原文；落盘只存哈希。
 */
internal class ClipboardHintCoordinator(
    private val context: Context,
    private val settings: WanwenSettings,
    private val uiHandler: Handler,
    private val scope: CoroutineScope,
    private val host: Host,
) {
    interface Host {
        fun isInputViewLive(): Boolean

        fun isSensitiveInput(): Boolean

        fun currentInputConnection(): InputConnection?

        fun isSlotBusyForClipboard(): Boolean

        fun isFullOverlayOpen(): Boolean

        fun suggestionStrip(): SuggestionStrip?

        fun slotBar(): SlotBar?

        fun recordPanelClipboardText(text: String)

        fun getDeleteSwipeUndoText(): String?

        fun clearDeleteSwipeUndoText()

        fun clearLocalPredictions()

        fun commitText(
            text: String,
            trackStats: Boolean = true,
        )

        fun updateSlot()

        fun applyHostSizes()
    }

    private var policy = ClipboardSuggestionPolicy()
    private var readThisSession = false
    private var currentSuggestion: ClipboardSuggestion? = null
    private var pendingSuggestion: ClipboardSuggestion? = null
    private var pendingAt = 0L
    private var undoText: String? = null
    private var undoChars = 0
    private var listener: ClipboardManager.OnPrimaryClipChangedListener? = null
    private var dismissToken = 0

    val isShowingSuggestion: Boolean get() = currentSuggestion != null

    val hasFreshPending: Boolean
        get() = pendingSuggestion != null && isPendingFresh()

    fun initFromSettings() {
        policy = ClipboardSuggestionPolicy(initialSeenHash = settings.clipboardPromptedHash)
    }

    /** 弹键盘时异步拉一次跨设备剪贴板（1.5s 超时，断网静默放弃） */
    fun pullFromSync() {
        if (!settings.syncClipboard || settings.syncPassphrase.isEmpty()) return
        val account = AccountStore(context)
        if (!account.isLoggedIn && settings.webdavUrl.isBlank()) return
        scope.launch(Dispatchers.IO) {
            val text = runCatching { ClipboardSyncClient.pull(settings, account) }.getOrNull() ?: return@launch
            uiHandler.post {
                if (!host.isInputViewLive() || host.isSensitiveInput()) return@post
                val now = System.currentTimeMillis()
                val current =
                    runCatching { host.currentInputConnection()?.getTextBeforeCursor(200, 0)?.toString() }.getOrNull()
                val suggestion =
                    policy.evaluate(
                        text = text,
                        sensitive = false,
                        passwordField = host.isSensitiveInput(),
                        currentInput = current,
                        clipTimestampMs = now,
                        nowMs = now,
                    ) ?: return@post
                if (host.isSlotBusyForClipboard()) {
                    pendingSuggestion = suggestion
                    pendingAt = SystemClock.uptimeMillis()
                } else {
                    showSuggestion(suggestion)
                }
            }
        }
    }

    /** 开始监听剪贴板；每个输入视图会话一次 */
    fun startWatch() {
        stopWatch()
        readThisSession = false
        clear()
        val manager = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
        val l =
            ClipboardManager.OnPrimaryClipChangedListener {
                // 通知栏点「复制验证码」时焦点可能短暂还在通知栏，200ms 读空则 850ms 补读一次
                uiHandler.postDelayed(
                    {
                        if (!readOnce(repeat = true)) {
                            uiHandler.postDelayed({ readOnce(repeat = true) }, 650L)
                        }
                    },
                    200L,
                )
            }
        runCatching { manager.addPrimaryClipChangedListener(l) }
        listener = l
        if (!readOnce(repeat = false)) {
            uiHandler.postDelayed({ readOnce(repeat = true) }, 220L)
        }
    }

    /** 停止监听；收键盘 / 换框 / 销毁都要调，否则会跨会话读剪贴板 */
    fun stopWatch() {
        val l = listener ?: return
        listener = null
        val manager = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
        runCatching { manager.removePrimaryClipChangedListener(l) }
    }

    fun readOnce(repeat: Boolean): Boolean {
        if (!host.isInputViewLive()) return true
        if (host.isSensitiveInput()) return true
        if (!repeat) {
            if (readThisSession) return true
            readThisSession = true
        }
        val manager = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return true
        val description = runCatching { manager.primaryClipDescription }.getOrNull()
        val markedSensitive = description?.extras?.getBoolean(ClipDescription.EXTRA_IS_SENSITIVE, false) == true
        if (markedSensitive) return true
        val clip = runCatching { manager.primaryClip }.getOrNull() ?: return false
        val clipDescription = clip.description
        val sensitive = clipDescription?.extras?.getBoolean(ClipDescription.EXTRA_IS_SENSITIVE, false) == true
        if (sensitive) return true
        val text =
            runCatching {
                if (clip.itemCount <= 0) null else clip.getItemAt(0).coerceToText(context)?.toString()
            }.getOrNull()
        if (!text.isNullOrBlank() && settings.clipboardHistoryEnabled && !host.isSensitiveInput()) {
            settings.recordClipboardHistory(text)
            host.recordPanelClipboardText(text)
        }
        if (!text.isNullOrBlank() && settings.syncClipboard && !sensitive && !host.isSensitiveInput()) {
            val account = AccountStore(context)
            scope.launch(Dispatchers.IO) {
                runCatching { ClipboardSyncClient.push(settings, account, text, false, host.isSensitiveInput()) }
            }
        }
        val clipTimestamp = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) clipDescription?.timestamp else null
        val current =
            runCatching { host.currentInputConnection()?.getTextBeforeCursor(200, 0)?.toString() }.getOrNull()
        val suggestion =
            policy.evaluate(
                text = text,
                sensitive = sensitive,
                passwordField = host.isSensitiveInput(),
                currentInput = current,
                clipTimestampMs = clipTimestamp,
            ) ?: return true
        if (host.isSlotBusyForClipboard()) {
            pendingSuggestion = suggestion
            pendingAt = SystemClock.uptimeMillis()
            Timber.d("clip pending hash=%d len=%d", suggestion.hash, suggestion.charCount)
            return true
        }
        showSuggestion(suggestion)
        return true
    }

    private fun isPendingFresh(): Boolean {
        val pending = pendingSuggestion ?: return false
        val age = SystemClock.uptimeMillis() - pendingAt
        if (age in 0 until WanwenSpec.CLIPBOARD_PENDING_TTL_MS) return true
        pendingSuggestion = null
        pendingAt = 0L
        Timber.d("clip pending expired hash=%d", pending.hash)
        return false
    }

    fun showSuggestion(suggestion: ClipboardSuggestion) {
        if (host.isSlotBusyForClipboard()) {
            pendingSuggestion = suggestion
            pendingAt = SystemClock.uptimeMillis()
            return
        }
        pendingSuggestion = null
        pendingAt = 0L
        currentSuggestion = suggestion
        host.suggestionStrip()?.showClipboard(suggestion.text, suggestion.preview, suggestion.label)
        host.slotBar()?.showSuggestion(true)
        host.updateSlot()
        host.applyHostSizes()
        scheduleDismiss(WanwenSpec.CLIPBOARD_HINT_HOLD_MS)
        Timber.d("clip show hash=%d len=%d", suggestion.hash, suggestion.charCount)
    }

    /** 退格快删后的撤回条：复用同一个提示槽与自动收起计时 */
    fun showDeleteSwipeUndo(deletedText: String) {
        val preview = deletedText.replace('\n', ' ').let { if (it.length > 18) it.take(18) + "…" else it }
        currentSuggestion = null
        host.suggestionStrip()?.showClipboard(deletedText, preview, "撤回删除")
        host.slotBar()?.showSuggestion(true, undo = true)
        host.updateSlot()
        scheduleDismiss(WanwenSpec.CLIPBOARD_UNDO_HOLD_MS)
    }

    /** 有候选占槽时把当前提示退回 pending，等空槽再露 */
    fun parkActiveToPending() {
        dismissToken++
        currentSuggestion?.let {
            pendingSuggestion = it
            pendingAt = SystemClock.uptimeMillis()
        }
        currentSuggestion = null
        host.suggestionStrip()?.hide()
        host.slotBar()?.showSuggestion(false)
    }

    /** 槽位空闲时释放尚未过期的 pending */
    fun revealPendingIfIdle(slot: SlotBar) {
        val pending = pendingSuggestion
        if (pending != null && !host.isFullOverlayOpen() && !slot.isShowingSuggestion && !slot.isShowingInline && isPendingFresh()) {
            showSuggestion(pending)
        }
    }

    /** 收起正在显示的提示条（不动 pending） */
    fun hide() {
        dismissToken++
        val had = currentSuggestion != null || host.getDeleteSwipeUndoText() != null || host.suggestionStrip()?.isActive == true
        currentSuggestion = null
        host.clearDeleteSwipeUndoText()
        host.suggestionStrip()?.hide()
        host.slotBar()?.showSuggestion(false)
        if (!had) return
        host.updateSlot()
        host.applyHostSizes()
    }

    fun markCurrentSeen() {
        val s = currentSuggestion ?: return
        policy.markSeen(s)
        settings.clipboardPromptedHash = s.hash
    }

    fun markCurrentSeenAndHide() {
        if (currentSuggestion != null) {
            markCurrentSeen()
            hide()
        }
    }

    /** 会话结束 / 换输入框：显示中的和待显示的一起清掉 */
    fun clear() {
        pendingSuggestion = null
        pendingAt = 0L
        hide()
    }

    fun scheduleDismiss(delayMs: Long) {
        val token = ++dismissToken
        uiHandler.postDelayed(
            {
                if (token == dismissToken) {
                    markCurrentSeen()
                    hide()
                }
            },
            delayMs,
        )
    }

    fun onPaste() {
        val restore = host.getDeleteSwipeUndoText()
        if (restore != null && currentSuggestion == null) {
            host.clearDeleteSwipeUndoText()
            hide()
            host.commitText(restore, trackStats = false)
            return
        }
        val suggestion = currentSuggestion ?: return
        val text = suggestion.text
        undoText = text
        undoChars = text.length
        policy.markSeen(suggestion)
        settings.clipboardPromptedHash = suggestion.hash
        pendingSuggestion = null
        pendingAt = 0L
        hide()
        host.commitText(text)
        host.clearLocalPredictions()
        host.suggestionStrip()?.showUndo(text.length)
        host.slotBar()?.showSuggestion(true, undo = true)
        host.updateSlot()
        scheduleDismiss(WanwenSpec.CLIPBOARD_UNDO_HOLD_MS)
        Timber.d("clip paste len=%d", text.length)
    }

    fun onDismiss() {
        markCurrentSeen()
        pendingSuggestion = null
        pendingAt = 0L
        hide()
    }

    fun onUndo() {
        val text = undoText
        val count = undoChars
        undoText = null
        undoChars = 0
        if (text == null || count <= 0) {
            hide()
            return
        }
        val ic = host.currentInputConnection()
        val before = runCatching { ic?.getTextBeforeCursor(count, 0)?.toString() }.getOrNull()
        if (ic != null && before == text) {
            runCatching { ic.deleteSurroundingText(count, 0) }
            Timber.d("clip undo len=%d", count)
        } else {
            Timber.d("clip undo skipped: cursor moved")
        }
        hide()
    }
}
