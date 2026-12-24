/*
 * SPDX-FileCopyrightText: 2026 Wanwen IME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.wanwen.ui2

import android.app.Activity
import android.app.Dialog
import android.content.Context
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

/** 短提示：一行、2.5 s、不挡键盘；不用红色报错，错误也走一行文字 */
object WanwenToast {
    private var currentRef: java.lang.ref.WeakReference<View>? = null
    private var dismissRunnable: Runnable? = null
    private val handler = Handler(Looper.getMainLooper())

    fun show(
        activity: Activity,
        text: String,
    ) {
        if (activity.isDestroyed || activity.isFinishing) return
        val root = activity.findViewById<ViewGroup>(android.R.id.content) ?: return
        dismissRunnable?.let { handler.removeCallbacks(it) }
        dismissRunnable = null
        currentRef?.get()?.let { old ->
            old.animate().cancel()
            (old.parent as? ViewGroup)?.removeView(old)
        }
        currentRef = null

        val bar =
            TextView(activity).apply {
                this.text = text
                WanwenTheme.applyText(this, WanwenTheme.label, WanwenTheme.ink)
                gravity = Gravity.CENTER
                maxLines = 2
                ellipsize = android.text.TextUtils.TruncateAt.END
                setPadding(
                    WanwenTheme.dp(activity, WanwenTheme.S5.toFloat()),
                    WanwenTheme.dp(activity, WanwenTheme.S3.toFloat()),
                    WanwenTheme.dp(activity, WanwenTheme.S5.toFloat()),
                    WanwenTheme.dp(activity, WanwenTheme.S3.toFloat()),
                )
                background = shape(activity, WanwenTheme.toastSurface, WanwenTheme.R_PILL)
                elevation = WanwenTheme.dp(activity, WanwenTheme.ELEV_FLOAT).toFloat()
            }
        val wrap =
            FrameLayout(activity).apply {
                isClickable = false
                addView(
                    bar,
                    FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                        Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL,
                    ).apply {
                        leftMargin = WanwenTheme.dp(activity, 20f)
                        rightMargin = WanwenTheme.dp(activity, 20f)
                        bottomMargin = WanwenTheme.dp(activity, 96f)
                    },
                )
            }
        val weakWrap = java.lang.ref.WeakReference<View>(wrap)
        val hideTask =
            Runnable {
                val view = weakWrap.get() ?: return@Runnable
                if (!view.isAttachedToWindow) {
                    if (currentRef?.get() === view) currentRef = null
                    return@Runnable
                }
                view.animate()
                    .alpha(0f)
                    .setDuration(WanwenTheme.duration(view.context, WanwenTheme.T_FADE))
                    .withEndAction {
                        (view.parent as? ViewGroup)?.removeView(view)
                        if (currentRef?.get() === view) currentRef = null
                    }
                    .start()
            }
        wrap.addOnAttachStateChangeListener(
            object : View.OnAttachStateChangeListener {
                override fun onViewAttachedToWindow(v: View) = Unit

                override fun onViewDetachedFromWindow(v: View) {
                    handler.removeCallbacks(hideTask)
                    v.animate().cancel()
                    if (currentRef?.get() === v) currentRef = null
                }
            },
        )
        root.addView(
            wrap,
            ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT),
        )
        currentRef = weakWrap
        dismissRunnable = hideTask
        wrap.alpha = 0f
        wrap.animate()
            .alpha(1f)
            .setDuration(WanwenTheme.duration(activity, WanwenTheme.T_FADE))
            .start()
        handler.postDelayed(hideTask, 2500L)
    }
}

/**
 * 对话框：白卡 24、标题 17/600、正文 15/400、按钮右对齐（次左主右）。
 *
 * 只有「真的需要用户确认」时才用：危险操作、恢复默认。
 */
object WanwenDialog {
    fun show(
        context: Context,
        title: String,
        body: String? = null,
        confirm: String = "确定",
        cancel: String = "取消",
        destructive: Boolean = false,
        onConfirm: () -> Unit,
    ) {
        val dialog = Dialog(context)
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
        val card =
            SquircleCard(context).apply {
                addView(context.text(title, WanwenTheme.section, WanwenTheme.ink))
                if (body != null) {
                    addView(
                        context.text(body, WanwenTheme.body, WanwenTheme.inkSecondary).apply {
                            setPadding(0, WanwenTheme.dp(context, WanwenTheme.S2), 0, 0)
                        },
                    )
                }
                addView(
                    row().apply {
                        gravity = Gravity.END
                        if (cancel.isNotEmpty()) {
                            addView(
                                textButton(context, cancel) { dialog.dismiss() },
                                LinearLayout.LayoutParams(
                                    ViewGroup.LayoutParams.WRAP_CONTENT,
                                    WanwenTheme.dp(context, WanwenTheme.H_CONTROL),
                                ),
                            )
                        }
                        addView(
                            wanwenButton(
                                context,
                                confirm,
                                if (destructive) WanwenButtonStyle.DESTRUCTIVE else WanwenButtonStyle.PRIMARY,
                            ) {
                                dialog.dismiss()
                                onConfirm()
                            },
                            LinearLayout.LayoutParams(
                                ViewGroup.LayoutParams.WRAP_CONTENT,
                                WanwenTheme.dp(context, WanwenTheme.H_CONTROL),
                            ).apply {
                                if (cancel.isNotEmpty()) marginStart = WanwenTheme.dp(context, WanwenTheme.S2)
                            },
                        )
                    },
                    fullWidth(WanwenTheme.dp(context, WanwenTheme.S6)),
                )
            }
        dialog.setContentView(card)
        dialog.window?.apply {
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            setLayout(
                (context.resources.displayMetrics.widthPixels * 0.86f).toInt(),
                WindowManager.LayoutParams.WRAP_CONTENT,
            )
        }
        dialog.show()
    }
}

/** 一行说明弹窗（「？」用）：单按钮「知道了」，不摆冗余双按钮 */
fun infoDialog(
    context: Context,
    title: String,
    body: String,
) {
    WanwenDialog.show(context, title, body, confirm = "知道了", cancel = "") {}
}

/**
 * 底部 sheet：仅顶部 24 圆角 + 把手 36×4 + 实底内容（支持软键盘上推）。
 */
object WanwenSheet {
    fun show(
        context: Context,
        title: String?,
        builder: LinearLayout.() -> Unit,
    ): Dialog {
        val dialog = Dialog(context)
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
        val topR = WanwenTheme.dp(context, WanwenTheme.R_CARD).toFloat()
        val sheetBg =
            android.graphics.drawable.GradientDrawable().apply {
                setColor(WanwenTheme.card)
                cornerRadii = floatArrayOf(topR, topR, topR, topR, 0f, 0f, 0f, 0f)
            }
        val column =
            LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                background = sheetBg
                setPadding(0, WanwenTheme.dp(context, WanwenTheme.S1), 0, WanwenTheme.dp(context, WanwenTheme.S6))
                addView(
                    View(context).apply {
                        background = shape(context, WanwenTheme.inkTertiary, WanwenTheme.R_PILL)
                    },
                    LinearLayout.LayoutParams(
                        WanwenTheme.dp(context, 36),
                        WanwenTheme.dp(context, 4),
                    ).apply {
                        gravity = Gravity.CENTER_HORIZONTAL
                        topMargin = WanwenTheme.dp(context, WanwenTheme.S2)
                    },
                )
                if (title != null) {
                    addView(
                        context.text(title, WanwenTheme.section, WanwenTheme.ink).apply {
                            setPadding(
                                WanwenTheme.dp(context, WanwenTheme.PAD_CARD),
                                WanwenTheme.dp(context, WanwenTheme.S4),
                                WanwenTheme.dp(context, WanwenTheme.PAD_CARD),
                                WanwenTheme.dp(context, WanwenTheme.S2),
                            )
                        },
                    )
                }
                val body = column()
                body.setPadding(
                    WanwenTheme.dp(context, WanwenTheme.PAD_CARD),
                    WanwenTheme.dp(context, WanwenTheme.S2),
                    WanwenTheme.dp(context, WanwenTheme.PAD_CARD),
                    0,
                )
                body.builder()
                val scroll =
                    ScrollView(context).apply {
                        isFillViewport = false
                        clipToPadding = false
                        addView(body, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
                    }
                addView(scroll, fullWidth(0))
            }
        dialog.setContentView(column)
        dialog.window?.apply {
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            setGravity(Gravity.BOTTOM)
            setLayout(ViewGroup.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.WRAP_CONTENT)
            setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
            attributes =
                attributes.apply {
                    dimAmount = 0.28f
                    flags = flags or WindowManager.LayoutParams.FLAG_DIM_BEHIND
                }
        }
        dialog.setOnShowListener {
            column.translationY = WanwenTheme.dp(context, 48).toFloat()
            column.animate()
                .translationY(0f)
                .setDuration(WanwenTheme.duration(context, WanwenTheme.T_SHEET))
                .start()
        }
        dialog.show()
        return dialog
    }
}

/** 选择器：把若干个选项摆进 sheet，点一项回调并关闭 */
fun pickerSheet(
    context: Context,
    title: String,
    options: List<String>,
    selected: Int,
    onPick: (Int) -> Unit,
) {
    var sheet: Dialog? = null
    sheet =
        WanwenSheet.show(context, title) {
            options.forEachIndexed { index, option ->
                if (index > 0) addView(hairline(0))
                addView(
                    row().apply {
                        minimumHeight = WanwenTheme.dp(context, WanwenTheme.H_ROW)
                        setPadding(WanwenTheme.dp(context, WanwenTheme.S2), 0, WanwenTheme.dp(context, WanwenTheme.S2), 0)
                        background = pressable(context, WanwenTheme.transparent, WanwenTheme.sunken, WanwenTheme.R_CONTROL)
                        isClickable = true
                        isFocusable = true
                        setOnClickListener {
                            sheet?.dismiss()
                            onPick(index)
                        }
                        addView(
                            context.text(
                                option,
                                WanwenTheme.body,
                                if (index == selected) WanwenTheme.accentText else WanwenTheme.ink,
                            ),
                            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f),
                        )
                        if (index == selected) {
                            addView(iconView(context, WanwenIcon.CHECK, WanwenTheme.D_ICON_S, WanwenTheme.accentText))
                        }
                    },
                    fullWidth(),
                )
            }
        }
}
