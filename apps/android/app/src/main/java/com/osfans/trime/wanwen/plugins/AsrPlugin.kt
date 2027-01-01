/*
 * SPDX-FileCopyrightText: 2026 Wanwen IME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.wanwen.plugins

import android.content.Context
import java.io.File

/**
 * 离线语音识别插件。
 *
 * 接口照 `docs/架构-插件.md` §四 定死：16 kHz 单声道 PCM 进、文本出，不可用时返回 null。
 * 本轮**不绑任何具体模型**——sherpa-onnx / whisper.cpp 将来接进来时，只要实现本接口
 * 并在 `plugins.json` 里登记一条 `type=asr` 记录，键盘侧不用改。
 */
interface AsrPlugin {
    val id: String

    fun isReady(): Boolean

    /** 传入 16 kHz 单声道 PCM，返回识别文本；不可用返回 null */
    fun transcribe(pcm: ShortArray): String?
}

/**
 * 把清单里的一条 `asr` 记录变成可用的 [AsrPlugin]。
 *
 * 实现方自己负责模型目录结构——规格 §一 写明「格式由插件自定」，客户端不预设。
 */
fun interface AsrPluginFactory {
    fun create(
        entry: PluginEntry,
        dir: File,
    ): AsrPlugin?
}

/**
 * 按清单加载语音插件。
 *
 * 没有装插件（或装了但没有可用实现）时返回**空列表**——键盘据此不显示语音键，
 * 而不是摆一个按不动的灰键（规格 §四 / §五）。
 */
class PluginRegistry(
    context: Context,
    private val factory: AsrPluginFactory? = null,
) {
    private val store = PluginStore(context)

    @Volatile
    private var cache: List<AsrPlugin>? = null

    /** 设置页展示用：清单里登记的所有 asr 条目（含未就绪的） */
    fun asrEntries(): List<PluginEntry> = store.list().filter { it.type == PluginStore.TYPE_ASR && !it.broken }

    fun asrPlugins(): List<AsrPlugin> {
        cache?.let { return it }
        val loaded =
            asrEntries().mapNotNull { entry ->
                val dir = File(store.root, entry.file)
                if (!dir.exists()) return@mapNotNull null
                runCatching { factory?.create(entry, dir) }.getOrNull() ?: StoredAsrPlugin(entry)
            }
        cache = loaded
        return loaded
    }

    /** 第一个可用的语音插件；没有就是 null → 键盘不显示语音键 */
    fun asrPlugin(): AsrPlugin? = asrPlugins().firstOrNull { it.isReady() }

    /** 清单变了（导入 / 删除）后调一次 */
    fun invalidate() {
        cache = null
    }

    /**
     * 清单里登记了、但当前没有具体实现的占位：`isReady()` 恒为 false。
     *
     * 这样设置页能如实显示「已安装 <名字>（等待引擎支持）」，而不是假装能用。
     */
    private class StoredAsrPlugin(
        entry: PluginEntry,
    ) : AsrPlugin {
        override val id: String = entry.id

        override fun isReady(): Boolean = false

        override fun transcribe(pcm: ShortArray): String? = null
    }
}
