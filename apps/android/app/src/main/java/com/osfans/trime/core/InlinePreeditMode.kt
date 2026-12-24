/*
 * SPDX-FileCopyrightText: 2026 Wanwen IME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.core

/**
 * 预编辑（正在输入的拼音串）呈现方式。
 *
 * v1 只用 [DISABLE]：预编辑留在候选栏里，不写进编辑框；
 * 另两档保留给以后做行内预编辑时使用。
 */
enum class InlinePreeditMode {
    DISABLE,
    COMPOSING_TEXT,
    COMMIT_TEXT_PREVIEW,
}
