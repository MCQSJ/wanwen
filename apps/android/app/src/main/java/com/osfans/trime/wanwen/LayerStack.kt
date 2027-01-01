/*
 * SPDX-FileCopyrightText: 2026 Wanwen IME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.wanwen

/**
 * 输入法里可以「盖住键盘」的一层。
 *
 * 只有两个能力：报出自己是谁、把自己收起来。**怎么收由层自己实现**，
 * 栈只负责顺序——这样就不需要「panelKind + 各 View visibility + 600ms 时间窗」三套并列的真相。
 */
interface ImeLayer {
    /** 层 id（同一个 id 只允许在栈里出现一次） */
    val id: String

    /** 收掉这一层（被返回键调用，也可以被层自己调用） */
    fun close()
}

/**
 * 输入法的层栈（IA §5「唯一规则：所有返回走 `LayerStack.pop()`」）。
 *
 * 顺序（从下到上）：**候选展开 → 菜单 / 编辑 / 键盘选择 / 面板 → 数字层 → 语音 → 收键盘**。
 * 返回键只做一件事：把栈顶那层收掉；栈空了才让系统收键盘。
 *
 * 三条纪律：
 * 1. 同一 id 重复 push = 把它挪到栈顶（不会出现两份）；
 * 2. 层被别的路径收掉时（点空白 / 点格子 / 换输入框）**必须 `remove(id)`**，
 *    否则返回键会去关一个已经关掉的层，用户看到「按了没反应」；
 * 3. 纯数据、不碰 View，便于 JVM 单测直接断言顺序。
 */
class LayerStack {
    private val stack = ArrayList<ImeLayer>()

    /** 压一层到栈顶（同 id 先移除再压，天然去重） */
    fun push(layer: ImeLayer) {
        stack.removeAll { it.id == layer.id }
        stack.add(layer)
    }

    /** 某一层被别处收掉了：从栈里摘掉 */
    fun remove(id: String): Boolean = stack.removeAll { it.id == id }

    fun top(): ImeLayer? = stack.lastOrNull()

    /** 弹出栈顶（调用方负责真正 close，或由 [popAndClose] 代劳） */
    fun pop(): ImeLayer? = if (stack.isEmpty()) null else stack.removeAt(stack.lastIndex)

    /** 弹栈并收起那一层；栈空返回 false */
    fun popAndClose(): Boolean {
        val layer = pop() ?: return false
        layer.close()
        return true
    }

    fun contains(id: String): Boolean = stack.any { it.id == id }

    fun clear() = stack.clear()

    val depth: Int get() = stack.size

    /** 诊断 / 单测读数：从下到上的 id */
    fun ids(): List<String> = stack.map { it.id }
}
