/*
 * SPDX-FileCopyrightText: 2015 - 2024 Rime community
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.util

import android.content.Context
import com.osfans.trime.wanwen.WanwenApplication

val appContext: Context get() = WanwenApplication.getInstance().applicationContext
