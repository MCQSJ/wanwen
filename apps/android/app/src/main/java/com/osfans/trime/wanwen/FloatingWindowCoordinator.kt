/*
 * SPDX-FileCopyrightText: 2026 Wanwen IME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.wanwen

import android.content.Context
import android.content.Intent
import com.osfans.trime.wanwen.touch.BackspaceSwipePhase
import com.osfans.trime.wanwen.ui2.WanwenAppUi
import timber.log.Timber

/**
 * 悬浮键盘窗口协调器（从 [WanwenImeService] 阶段二抽出）。
 *
 * 独占维护悬浮窗口实例、横屏自动悬浮 / 用户偏好状态与重入防护，
 * 所有与主键盘窗口、引擎及输入连接交互的能力均经 [Host] 回调解耦注入。
 */
internal class FloatingWindowCoordinator(
    private val context: Context,
    private val settings: WanwenSettings,
    private val host: Host,
) {
    /** 宿主服务提供的最小协作面，避免协调器直接耦合 [WanwenImeService] 内部字段 */
    interface Host {
        fun isPortrait(): Boolean

        fun hasLiveConnection(): Boolean

        fun baseLayout(): KeyLayout?

        fun floatingLettersLayout(): KeyLayout

        fun dockedLettersLayout(): KeyLayout

        fun setDockedLayout(layout: KeyLayout)

        fun isAsciiMode(): Boolean

        fun isShiftArmed(): Boolean

        fun isShiftLocked(): Boolean

        fun enterIsAction(): Boolean

        fun enterLabel(): String

        fun currentShuangpinHints(): Map<Char, String>

        fun closeHostOverlaysBeforeFloating()

        fun syncSlotOverlayState()

        fun applyHostSizes()

        fun requestShowSelf()

        fun hideHostKeyboard()

        fun onFloatingExpandRequest(
            offset: Int,
            count: Int,
        )

        fun onFloatingExpandDismissed()

        fun onDispatchKey(key: Key)

        fun onSelectCandidateOnPage(index: Int)

        fun onSelectCandidateGlobal(globalIndex: Int)

        fun onChangePage(backward: Boolean)

        fun onCursorSlide(delta: Int): Boolean

        fun onT9RailPick(item: String)

        fun onLoadMoreCandidates(): Boolean

        fun onDeleteSwipe(
            phase: BackspaceSwipePhase,
            steps: Int,
            cancelled: Boolean,
        )

        fun onCandidateLongPressAction(
            index: Int,
            action: CandidateAction,
            global: Boolean,
        )

        fun onEnglishModeToggle()

        fun syncEnglishModePill()

        fun refreshT9RailIfNeeded(layout: KeyLayout)

        fun toast(message: String)

        fun openAppRoute(route: String)
    }

    var window: FloatingKeyboardWindow? = null
        private set

    /** 这个浮窗是**自动**弹出来的（横屏策略）：竖屏时只收它，用户手动开的不动 */
    private var floatingByAuto = false

    /** 用户主动开启过悬浮（区别于横屏自动策略）；停靠 / 隐藏后清零，下次输入框沿用 */
    private var floatingUserPreferred = false

    /** 正在执行自动显示 / 收起：挡掉 requestShowSelf 引起的 onStartInputView 递归 */
    private var applyingFloating = false

    val isShown: Boolean get() = window?.isShowing == true

    val isByAuto: Boolean get() = floatingByAuto

    /** 菜单一键开关悬浮键盘（与键盘选择面板同口径） */
    fun toggleFromMenu() {
        if (isShown) {
            hide(byUser = true)
            host.toast("已关闭悬浮键盘")
        } else {
            enableFromUser()
        }
    }

    /** 用户主动开启悬浮键盘：未授权时引导系统悬浮窗授权页，成功后同步外观与主题 */
    fun enableFromUser() {
        if (!FloatingKeyboardPermission.canDraw(context)) {
            host.toast("请先开启悬浮窗权限")
            val opened =
                runCatching {
                    context.startActivity(
                        WanwenAppUi.overlayIntent(context.packageName)
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                    )
                }.isSuccess
            if (!opened) host.openAppRoute("keyboard/floating")
            return
        }
        if (show()) {
            floatingUserPreferred = true
            floatingByAuto = false
            window?.applySettings(host.currentShuangpinHints())
        } else {
            host.toast("无法开启悬浮键盘，请检查悬浮窗权限")
        }
    }

    /** 设置页 / 内部调用：真的把窗口加进 WindowManager。没权限 / 系统拒绝都返回 false */
    fun show(): Boolean {
        if (!FloatingKeyboardPermission.canDraw(context)) {
            Timber.d("floating show refused: no overlay permission")
            return false
        }
        val win =
            window
                ?: FloatingKeyboardWindow(
                    context = context,
                    settings = settings,
                    onKey = ::dispatchKey,
                    onSelectCandidate = host::onSelectCandidateOnPage,
                    onPage = host::onChangePage,
                    onClose = { hide(byUser = true) },
                    onVoiceUnavailable = { host.toast("悬浮键盘暂不支持语音，请用完整键盘") },
                    onHideIme = { dismissWindowAndIme() },
                    onCursorSlide = host::onCursorSlide,
                    onT9RailPick = host::onT9RailPick,
                    onLoadMore = host::onLoadMoreCandidates,
                ).also { created ->
                    window = created
                    val baseLayout = host.baseLayout()
                    created.layout =
                        if (baseLayout == null || baseLayout.id == KeyLayout.letters.id) {
                            host.floatingLettersLayout()
                        } else {
                            baseLayout
                        }
                    created.onDeleteSwipe = host::onDeleteSwipe
                    created.asciiMode = host.isAsciiMode()
                    created.setShiftVisual(armed = host.isShiftArmed(), locked = host.isShiftLocked())
                    created.setEnterKey(host.enterIsAction(), host.enterLabel())
                    created.onExpandRequest = host::onFloatingExpandRequest
                    created.onExpandDismissed = host::onFloatingExpandDismissed
                    created.onSelectGlobal = host::onSelectCandidateGlobal
                    created.onLongPressAction = host::onCandidateLongPressAction
                    created.onEnglishModeToggle = host::onEnglishModeToggle
                    host.syncEnglishModePill()
                    if (created.layout === KeyLayout.t9) host.refreshT9RailIfNeeded(created.layout)
                }
        host.closeHostOverlaysBeforeFloating()
        val shown = win.show(hasConnection = host.hasLiveConnection())
        if (!shown) {
            Timber.w("floating show failed")
            return false
        }
        host.syncSlotOverlayState()
        // 输入法窗口缩到 1px：键盘不再占屏幕下半屏，同一个键盘不会出现两份
        host.applyHostSizes()
        host.requestShowSelf()
        Timber.d("floating shown; ime window collapsed")
        return true
    }

    /**
     * F2：悬浮窗关闭按钮（✕）的唯一服务端兜底。
     *
     * 先无条件把浮窗从 WindowManager 摘掉并清自动/偏好状态，再收起输入法窗口。
     */
    fun dismissWindowAndIme() {
        window?.hide()
        floatingByAuto = false
        floatingUserPreferred = false
        host.applyHostSizes()
        host.hideHostKeyboard()
    }

    /** 关掉浮窗并把输入法窗口还回正常高度 */
    fun hide(byUser: Boolean = true) {
        val win = window ?: return
        win.hide()
        if (byUser) {
            // 仅在横屏且当前由自动策略触发时关闭「横屏自动悬浮」，避免竖屏手动停靠误伤横屏偏好
            if (!host.isPortrait() && floatingByAuto) {
                settings.landscapeAutoFloating = false
            }
            floatingUserPreferred = false
            floatingByAuto = false
        }
        host.syncSlotOverlayState()
        if (host.baseLayout()?.id == KeyLayout.letters.id) {
            val desired = host.dockedLettersLayout()
            if (host.baseLayout() !== desired) host.setDockedLayout(desired)
        }
        host.applyHostSizes()
        Timber.d("floating hidden byUser=%s userPreferred=%s", byUser, floatingUserPreferred)
    }

    /** 输入会话结束（窗口隐藏 / finishInput / finishInputView）：立刻隐藏浮窗本身 */
    fun hideForSessionEnd() {
        val win = window ?: return
        if (!FloatingLandscapePolicy.shouldHideOnSessionEnd(win.isShowing)) return
        win.hide()
        floatingByAuto = false
        host.applyHostSizes()
        Timber.d("floating hidden: input session ended (userPreferred=%s)", floatingUserPreferred)
    }

    /** 横屏自动悬浮 / 竖屏收起 / 恢复用户悬浮偏好（策略见 [FloatingLandscapePolicy]） */
    fun applyLandscapePolicy() {
        if (applyingFloating) return
        val landscape = !host.isPortrait()
        val permission = FloatingKeyboardPermission.canDraw(context)
        val showing = isShown
        if (FloatingLandscapePolicy.shouldShowOnStart(
                landscape,
                permission,
                settings.landscapeAutoFloating,
                showing,
                floatingUserPreferred,
                host.hasLiveConnection(),
            )
        ) {
            applyingFloating = true
            try {
                val byAuto = !floatingUserPreferred
                if (show()) floatingByAuto = byAuto
            } finally {
                applyingFloating = false
            }
            Timber.d(
                "floating shown on input start (landscape=%s permission=%s userPreferred=%s byAuto=%s)",
                landscape, permission, floatingUserPreferred, floatingByAuto,
            )
            return
        }
        if (FloatingLandscapePolicy.shouldHideOnPortrait(landscape, showing, floatingByAuto)) {
            applyingFloating = true
            try {
                hide(byUser = false)
            } finally {
                applyingFloating = false
            }
            floatingByAuto = false
            Timber.d("floating auto-hidden (portrait)")
        }
    }

    /** 浮窗里的键：没有输入连接就不收，并把浮窗切回「先点输入框」 */
    fun dispatchKey(key: Key) {
        val live = host.hasLiveConnection()
        if (!FloatingKeyboardRules.acceptKey(isShown, live)) {
            window?.setConnection(false)
            Timber.d("floating key rejected: hasConnection=%s", live)
            return
        }
        host.onDispatchKey(key)
    }

    /** 把「这一段输入活不活」同步给浮窗（窗口状态 + 连接状态一起判） */
    fun refreshConnection() {
        window?.setConnection(host.hasLiveConnection())
    }

    /** 配置变更通知（如横竖屏/字号） */
    fun onConfigurationChanged() {
        window?.onConfigurationChanged()
        applyLandscapePolicy()
        Timber.d("onConfigurationChanged floatingByAuto=%s", floatingByAuto)
    }

    /** 宿主销毁：先从 WindowManager 摘掉并清空引用 */
    fun destroy() {
        window?.hide()
        window = null
    }
}
