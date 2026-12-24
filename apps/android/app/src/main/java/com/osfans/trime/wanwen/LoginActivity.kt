/*
 * SPDX-FileCopyrightText: 2026 Wanwen IME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.wanwen

import android.app.Activity
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.osfans.trime.wanwen.account.AccountStore
import com.osfans.trime.wanwen.net.WanwenApi
import com.osfans.trime.wanwen.ui2.Segmented
import com.osfans.trime.wanwen.ui2.SquircleCard
import com.osfans.trime.wanwen.ui2.WanwenAppUi
import com.osfans.trime.wanwen.ui2.WanwenButtonStyle
import com.osfans.trime.wanwen.ui2.WanwenIcon
import com.osfans.trime.wanwen.ui2.WanwenTextField
import com.osfans.trime.wanwen.ui2.WanwenTheme
import com.osfans.trime.wanwen.ui2.column
import com.osfans.trime.wanwen.ui2.dp
import com.osfans.trime.wanwen.ui2.fullWidth
import com.osfans.trime.wanwen.ui2.iconView
import com.osfans.trime.wanwen.ui2.pageTitle
import com.osfans.trime.wanwen.ui2.pressable
import com.osfans.trime.wanwen.ui2.row
import com.osfans.trime.wanwen.ui2.shape
import com.osfans.trime.wanwen.ui2.text
import com.osfans.trime.wanwen.ui2.wanwenButton
import timber.log.Timber
import java.io.IOException
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger

/**
 * 登录 / 注册（与主界面统一的 `ui2` 视觉语言）。
 *
 * 三个输入框：服务器地址、用户名、密码（支持显隐切换与回车提交）。
 * 「注册」分段只在服务端 `registration_open` 为真时出现——地址填好后自动探查。
 *
 * 所有请求走后台单线程池，超时 5 s；错误按后端 `error.code` 翻成中文并以危险红提示。
 */
class LoginActivity : Activity() {
    private enum class Tab { LOGIN, REGISTER }

    private lateinit var account: AccountStore

    private var tab = Tab.LOGIN
    private var registrationOpen = false
    private var busy = false
    private var passwordVisible = false

    private lateinit var addressField: WanwenTextField
    private lateinit var usernameField: WanwenTextField
    private lateinit var passwordField: WanwenTextField
    private lateinit var passwordToggle: TextView
    private lateinit var errorLine: TextView
    private lateinit var submit: TextView
    private lateinit var modeSegment: Segmented
    private lateinit var modeSegmentWrap: FrameLayout

    private val handler = Handler(Looper.getMainLooper())
    private val configCheck = Runnable { checkRegistration() }
    private val configCheckGen = AtomicInteger(0)
    private val netExecutor =
        Executors.newSingleThreadExecutor { r ->
            Thread(r, "wanwen-login").apply { isDaemon = true }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        account = AccountStore(this)
        WanwenAppUi.makeEdgeToEdge(this)

        val content =
            column().apply {
                clipToPadding = false
                clipChildren = false
                setPadding(
                    dp(WanwenTheme.PAD_PAGE),
                    dp(WanwenTheme.S2),
                    dp(WanwenTheme.PAD_PAGE),
                    dp(WanwenTheme.S6),
                )
            }
        content.addView(topBar(), fullWidth(0))
        content.addView(pageTitle("登录"), fullWidth(dp(WanwenTheme.S2)))
        content.addView(
            text("登录后同步配置、词库和常用语；不登录也可离线打字。", WanwenTheme.caption, WanwenTheme.inkSecondary),
            fullWidth(0),
        )
        content.addView(formCard(), fullWidth(dp(WanwenTheme.GAP_CARD)))
        content.addView(
            text(
                "同步需填写自建服务器地址（如 https://example.com）。若仅本机使用，返回即可离线打字。",
                WanwenTheme.caption,
                WanwenTheme.inkSecondary,
            ),
            fullWidth(dp(WanwenTheme.S3)),
        )

        val scroll =
            ScrollView(this).apply {
                setBackgroundColor(WanwenTheme.canvas)
                isFillViewport = true
                clipToPadding = false
                clipChildren = false
                addView(
                    content,
                    ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT),
                )
            }
        setContentView(scroll)

        ViewCompat.setOnApplyWindowInsetsListener(scroll) { view, insets ->
            val bars =
                insets.getInsets(
                    WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout(),
                )
            val ime = insets.getInsets(WindowInsetsCompat.Type.ime())
            val bottom = maxOf(bars.bottom, ime.bottom)
            view.setPadding(bars.left, bars.top, bars.right, bottom)
            insets
        }
        ViewCompat.requestApplyInsets(scroll)

        applyTab()
        if (account.baseUrl.isNotEmpty()) handler.postDelayed(configCheck, 300L)
    }

    override fun onDestroy() {
        handler.removeCallbacks(configCheck)
        configCheckGen.incrementAndGet()
        netExecutor.shutdownNow()
        super.onDestroy()
    }

    // ---- 版面 ----

    private fun topBar(): LinearLayout =
        row().apply {
            minimumHeight = dp(WanwenTheme.H_HIT)
            val back =
                FrameLayout(this@LoginActivity).apply {
                    isClickable = true
                    isFocusable = true
                    contentDescription = "返回"
                    background = pressable(this@LoginActivity, WanwenTheme.transparent, WanwenTheme.sunken, WanwenTheme.R_PILL)
                    setOnClickListener { finish() }
                    addView(
                        iconView(this@LoginActivity, WanwenIcon.ARROW_LEFT, WanwenTheme.D_ICON_M, WanwenTheme.ink),
                        FrameLayout.LayoutParams(dp(WanwenTheme.D_ICON_M), dp(WanwenTheme.D_ICON_M), Gravity.CENTER),
                    )
                }
            addView(back, LinearLayout.LayoutParams(dp(WanwenTheme.H_HIT), dp(WanwenTheme.H_HIT)))
        }

    private fun formCard(): SquircleCard {
        val card = SquircleCard(this)

        modeSegment =
            Segmented(this).apply {
                setItems(listOf("登录", "注册"), 0) { index ->
                    if (busy) {
                        select(if (tab == Tab.LOGIN) 0 else 1)
                        return@setItems
                    }
                    tab = if (index == 0) Tab.LOGIN else Tab.REGISTER
                    showError("")
                    applyTab()
                }
            }
        modeSegmentWrap =
            FrameLayout(this).apply {
                visibility = View.GONE
                setPadding(0, 0, 0, dp(WanwenTheme.S4))
                addView(
                    modeSegment,
                    FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                    ),
                )
            }
        card.addView(modeSegmentWrap, fullWidth(0))

        addressField =
            WanwenTextField(this).apply {
                hint = "服务器地址（如 https://example.com）"
                inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
                imeOptions = EditorInfo.IME_ACTION_NEXT
                if (account.baseUrl.isNotEmpty()) setText(account.baseUrl)
            }
        usernameField =
            WanwenTextField(this).apply {
                hint = "用户名"
                inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
                imeOptions = EditorInfo.IME_ACTION_NEXT
                if (account.username.isNotEmpty()) setText(account.username)
            }
        passwordField =
            WanwenTextField(this).apply {
                hint = "密码"
                asPassword()
                imeOptions = EditorInfo.IME_ACTION_DONE
                setPadding(dp(WanwenTheme.S4), 0, dp(64), 0)
                setOnEditorActionListener { _, actionId, _ ->
                    if (actionId == EditorInfo.IME_ACTION_DONE) {
                        submitForm()
                        true
                    } else {
                        false
                    }
                }
            }
        passwordToggle =
            text("显示", WanwenTheme.caption, WanwenTheme.inkSecondary).apply {
                gravity = Gravity.CENTER
                isClickable = true
                isFocusable = true
                contentDescription = "切换密码显示"
                background = pressable(this@LoginActivity, WanwenTheme.transparent, WanwenTheme.track, WanwenTheme.R_PILL)
                setOnClickListener { togglePasswordVisibility() }
            }
        val passwordWrap =
            FrameLayout(this).apply {
                addView(
                    passwordField,
                    FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        dp(WanwenTheme.H_CONTROL),
                    ),
                )
                addView(
                    passwordToggle,
                    FrameLayout.LayoutParams(
                        dp(56),
                        dp(WanwenTheme.H_HIT),
                        Gravity.END or Gravity.CENTER_VERTICAL,
                    ).apply { marginEnd = dp(WanwenTheme.S1) },
                )
            }

        card.addView(
            addressField,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(WanwenTheme.H_CONTROL)),
        )
        card.addView(
            usernameField,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(WanwenTheme.H_CONTROL)).apply {
                topMargin = dp(WanwenTheme.S3)
            },
        )
        card.addView(
            passwordWrap,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(WanwenTheme.H_CONTROL)).apply {
                topMargin = dp(WanwenTheme.S3)
            },
        )

        errorLine =
            text("", WanwenTheme.caption, WanwenTheme.dangerText).apply {
                background = shape(this@LoginActivity, WanwenTheme.dangerSoft, WanwenTheme.R_CONTROL)
                setPadding(dp(WanwenTheme.S3), dp(WanwenTheme.S2), dp(WanwenTheme.S3), dp(WanwenTheme.S2))
                visibility = View.GONE
            }
        card.addView(errorLine, fullWidth(dp(WanwenTheme.S3)))

        submit = wanwenButton(this, "登录", WanwenButtonStyle.PRIMARY) { submitForm() }
        card.addView(submit, fullWidth(dp(WanwenTheme.S4)))

        addressField.addTextChangedListener(
            object : TextWatcher {
                override fun beforeTextChanged(
                    s: CharSequence?,
                    start: Int,
                    count: Int,
                    after: Int,
                ) = Unit

                override fun onTextChanged(
                    s: CharSequence?,
                    start: Int,
                    before: Int,
                    count: Int,
                ) = Unit

                override fun afterTextChanged(s: Editable?) {
                    handler.removeCallbacks(configCheck)
                    if (!s.isNullOrBlank()) handler.postDelayed(configCheck, 700L)
                }
            },
        )
        return card
    }

    private fun togglePasswordVisibility() {
        val selStart = passwordField.selectionStart
        val selEnd = passwordField.selectionEnd
        passwordVisible = !passwordVisible
        passwordField.inputType =
            if (passwordVisible) {
                InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
            } else {
                InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            }
        // inputType 变更会重置字体为 monospace，重新套 MiSans
        WanwenTheme.applyText(passwordField, WanwenTheme.body, WanwenTheme.ink)
        if (selStart >= 0 && selEnd >= 0) {
            passwordField.setSelection(selStart.coerceAtMost(passwordField.length()), selEnd.coerceAtMost(passwordField.length()))
        }
        passwordToggle.text = if (passwordVisible) "隐藏" else "显示"
    }

    private fun applyTab() {
        modeSegmentWrap.visibility = if (registrationOpen) View.VISIBLE else View.GONE
        modeSegment.select(if (tab == Tab.LOGIN) 0 else 1)
        if (!busy) {
            submit.text = if (tab == Tab.LOGIN) "登录" else "注册并登录"
        }
    }

    // ---- 注册开关 ----

    private fun checkRegistration() {
        val gen = configCheckGen.incrementAndGet()
        val base = WanwenApi.normalizeBaseUrl(addressField.text?.toString().orEmpty())
        if (base.isEmpty() || !WanwenApi.isValidHttpUrl(base)) {
            registrationOpen = false
            if (tab == Tab.REGISTER) tab = Tab.LOGIN
            applyTab()
            return
        }
        runCatching {
            netExecutor.execute {
                var open = false
                try {
                    open = WanwenApi(base).publicConfig().registrationOpen
                } catch (e: Exception) {
                    Timber.tag(TAG).d("public config failed: %s", e.javaClass.simpleName)
                }
                if (gen != configCheckGen.get()) return@execute
                runOnUiThread {
                    if (isFinishing || isDestroyed || gen != configCheckGen.get()) return@runOnUiThread
                    registrationOpen = open
                    if (!open && tab == Tab.REGISTER) tab = Tab.LOGIN
                    applyTab()
                }
            }
        }
    }

    // ---- 提交 ----

    private fun submitForm() {
        if (busy) return
        val currentTab = tab
        val username = usernameField.text?.toString()?.trim().orEmpty()
        val password = passwordField.text?.toString().orEmpty()
        val rawAddress = addressField.text?.toString()?.trim().orEmpty()
        if (rawAddress.isEmpty()) {
            showError("请填写服务器地址")
            addressField.requestFocus()
            Timber.tag(TAG).d("submit blocked: empty server address")
            return
        }
        if (username.isEmpty() || password.isEmpty()) {
            showError("请填写用户名和密码")
            if (username.isEmpty()) usernameField.requestFocus() else passwordField.requestFocus()
            return
        }
        val base = WanwenApi.normalizeBaseUrl(rawAddress)
        if (!WanwenApi.isValidHttpUrl(base)) {
            showError("服务器地址格式不对，请以 http:// 或 https:// 开头")
            addressField.requestFocus()
            return
        }
        setBusy(true)
        showError("")
        Timber.tag(TAG).d("submit %s", if (currentTab == Tab.LOGIN) "login" else "register")
        val submitted =
            runCatching {
                netExecutor.execute {
                    var message = ""
                    var done = false
                    try {
                        val api = WanwenApi(base)
                        val session =
                            if (currentTab == Tab.LOGIN) {
                                api.login(username, password, account.deviceUid, account.deviceName)
                            } else {
                                api.register(username, password, account.deviceUid, account.deviceName)
                            }
                        account.saveSession(
                            baseUrl = base,
                            token = session.token,
                            userId = session.userId,
                            username = session.username.ifBlank { username },
                            role = session.role,
                            groupName = session.groupName,
                            permissions = session.permissions,
                        )
                        done = true
                        Timber.tag(TAG).d("auth ok: perms=%d", session.permissions.size)
                    } catch (e: WanwenApi.ApiException) {
                        message = messageOf(e)
                        Timber.tag(TAG).d("auth failed: %s", e.code)
                    } catch (e: UnknownHostException) {
                        message = "服务器地址不通"
                        Timber.tag(TAG).d("auth failed: unknown host")
                    } catch (e: ConnectException) {
                        message = "服务器地址不通"
                        Timber.tag(TAG).d("auth failed: connect refused")
                    } catch (e: SocketTimeoutException) {
                        message = "服务器地址不通（超时）"
                        Timber.tag(TAG).d("auth failed: timeout")
                    } catch (e: IOException) {
                        message = "服务器地址不通"
                        Timber.tag(TAG).d("auth failed: io %s", e.javaClass.simpleName)
                    } catch (e: Exception) {
                        message = "登录失败，请稍后再试"
                        Timber.tag(TAG).w(e, "auth unexpected error")
                    } finally {
                        val ok = done
                        val err = message
                        runOnUiThread {
                            if (isFinishing || isDestroyed) return@runOnUiThread
                            setBusy(false)
                            if (ok) {
                                finish()
                            } else {
                                showError(err.ifEmpty { "登录失败，请稍后再试" })
                            }
                        }
                    }
                }
            }.isSuccess
        if (!submitted) {
            setBusy(false)
            showError("登录失败，请稍后再试")
        }
    }

    /** 按后端 `error.code` 给中文；认不出的码才把状态码露出来 */
    private fun messageOf(error: WanwenApi.ApiException): String =
        when {
            error.code == "unauthorized" || error.httpStatus == 401 -> "账号或密码不对"
            error.code == "conflict" || error.httpStatus == 409 -> "用户名已存在"
            error.code == "registration_closed" -> "服务端没有开放注册"
            error.code == "forbidden" || error.httpStatus == 403 -> "管理员未开放这项"
            error.httpStatus == 404 -> "这个地址上没有万文服务"
            error.httpStatus >= 500 -> "服务端出错了（${error.httpStatus}）"
            else -> "服务端返回 ${error.httpStatus}"
        }

    private fun showError(text: String) {
        errorLine.text = text
        errorLine.visibility = if (text.isEmpty()) View.GONE else View.VISIBLE
    }

    private fun setBusy(value: Boolean) {
        busy = value
        addressField.isEnabled = !value
        usernameField.isEnabled = !value
        passwordField.isEnabled = !value
        submit.isEnabled = !value
        submit.alpha = if (value) 0.6f else 1f
        submit.text =
            when {
                value -> "处理中…"
                tab == Tab.LOGIN -> "登录"
                else -> "注册并登录"
            }
    }

    companion object {
        private const val TAG = "WanwenLogin"
    }
}
