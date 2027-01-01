/*
 * SPDX-FileCopyrightText: 2026 Wanwen IME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.wanwen

/**
 * 键盘顶栏右侧自定义动作池（纯 Kotlin，严禁 import android.*，JVM 单测直跑）。
 *
 * 共 14 项全部复用输入法现有功能（零空壳）；其中 [HIDE] 固定锁在最右不可移除，
 * 用户最多可自定义前 [MAX_CUSTOMIZABLE] 项（总可见 1..[MAX_VISIBLE] 项）。
 */
enum class TopBarAction(
    val key: String,
    val label: String,
    val locked: Boolean = false,
) {
    KEYBOARD("keyboard", "键盘选择"),
    EDIT("edit", "编辑"),
    EMOJI("emoji", "表情"),
    VOICE("voice", "语音"),
    CLIPBOARD("clipboard", "剪贴板"),
    PHRASE("phrase", "常用语"),
    SYMBOL("symbol", "符号"),
    ONE_HAND("one_hand", "单手模式"),
    FLOATING("floating", "悬浮键盘"),
    TRADITIONAL("traditional", "简繁转换"),
    AI_ASSIST("ai_assist", "智能助手"),
    APPEARANCE("appearance", "外观主题"),
    SETTINGS("settings", "更多设置"),
    HIDE("hide", "收起", locked = true),
    ;

    companion object {
        fun fromKey(raw: String?): TopBarAction? {
            val clean = raw?.trim()?.lowercase().orEmpty()
            if (clean.isEmpty()) return null
            return entries.firstOrNull { it.key == clean }
        }
    }
}

/** 顶栏右侧动作列表的解析、清洗、排序与增删纯逻辑 */
object TopBarPolicy {
    /** 含固定最右「收起」在内的最大按钮总数 */
    const val MAX_VISIBLE = 6

    /** 除固定「收起」外最多可自定义放置的按钮数 */
    const val MAX_CUSTOMIZABLE = MAX_VISIBLE - 1

    /** 默认 5 枚（与改造前行为严格一致，老用户零感知） */
    val DEFAULT_ACTIONS: List<TopBarAction> =
        listOf(
            TopBarAction.KEYBOARD,
            TopBarAction.EDIT,
            TopBarAction.EMOJI,
            TopBarAction.VOICE,
            TopBarAction.HIDE,
        )

    /** 全部 14 项动作清单 */
    val ALL_ACTIONS: List<TopBarAction> = TopBarAction.entries.toList()

    /**
     * 规范化任意列表：
     * 1. 去重；2. 移除中间位置的 [TopBarAction.HIDE]；3. 最多保留前 [MAX_CUSTOMIZABLE] 项；
     * 4. 永远在末尾补齐唯一的 [TopBarAction.HIDE]。
     */
    fun sanitize(raw: List<TopBarAction>): List<TopBarAction> {
        val out = ArrayList<TopBarAction>(MAX_VISIBLE)
        val seen = HashSet<TopBarAction>()
        for (action in raw) {
            if (action.locked) continue
            if (seen.add(action)) {
                out += action
                if (out.size >= MAX_CUSTOMIZABLE) break
            }
        }
        out += TopBarAction.HIDE
        return out
    }

    /** 从 SharedPreferences 读取并清洗；`null`（未配置过）返回默认 5 项，显式空串返回仅 `[HIDE]` */
    fun parse(raw: String?): List<TopBarAction> {
        if (raw == null) return DEFAULT_ACTIONS
        if (raw.isBlank()) return listOf(TopBarAction.HIDE)
        val items =
            raw.split(',')
                .mapNotNull { TopBarAction.fromKey(it) }
        return sanitize(items)
    }

    fun encode(actions: List<TopBarAction>): String =
        sanitize(actions).joinToString(",") { it.key }

    fun canAdd(actions: List<TopBarAction>): Boolean =
        sanitize(actions).size < MAX_VISIBLE

    fun add(
        actions: List<TopBarAction>,
        action: TopBarAction,
    ): List<TopBarAction> {
        val cur = sanitize(actions)
        if (action.locked || action in cur || cur.size >= MAX_VISIBLE) return cur
        val next = cur.dropLast(1) + action
        return sanitize(next)
    }

    fun remove(
        actions: List<TopBarAction>,
        action: TopBarAction,
    ): List<TopBarAction> {
        val cur = sanitize(actions)
        if (action.locked) return cur
        return sanitize(cur.filterNot { it == action })
    }

    fun move(
        actions: List<TopBarAction>,
        fromIndex: Int,
        toIndex: Int,
    ): List<TopBarAction> {
        val cur = sanitize(actions)
        val custom = cur.dropLast(1).toMutableList()
        if (fromIndex !in custom.indices || toIndex !in custom.indices || fromIndex == toIndex) return cur
        val item = custom.removeAt(fromIndex)
        custom.add(toIndex, item)
        return sanitize(custom)
    }

    /** 尚未显示的可添加动作（按目录顺序） */
    fun availableToAdd(actions: List<TopBarAction>): List<TopBarAction> {
        val shown = sanitize(actions).toSet()
        return ALL_ACTIONS.filter { !it.locked && it !in shown }
    }
}
