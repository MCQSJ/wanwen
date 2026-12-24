/*
 * SPDX-FileCopyrightText: 2026 Wanwen IME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.wanwen.sync

/**
 * 纯 Kotlin RFC 4648 Base64 编解码器（标准与 URL-safe 无填充）。
 *
 * 替代 API 26+ 才引入的 `java.util.Base64`，同时兼容 `minSdk = 21` 真机与纯 JVM 单测（无 Android 桩依赖）。
 */
internal object Base64Compat {
    private const val STD_ALPHABET = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/"
    private const val URL_ALPHABET = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_"

    private val STD_DECODE = buildDecodeTable(STD_ALPHABET)
    private val URL_DECODE = buildDecodeTable(URL_ALPHABET)

    fun encode(bytes: ByteArray): String = encodeInternal(bytes, STD_ALPHABET, pad = true)

    fun encodeUrlNoPadding(bytes: ByteArray): String = encodeInternal(bytes, URL_ALPHABET, pad = false)

    fun decodeUrl(input: String): ByteArray = decodeInternal(input, URL_DECODE)

    private fun buildDecodeTable(alphabet: String): IntArray =
        IntArray(128) { -1 }.also { table ->
            for (i in alphabet.indices) table[alphabet[i].code] = i
        }

    private fun encodeInternal(
        bytes: ByteArray,
        alphabet: String,
        pad: Boolean,
    ): String {
        if (bytes.isEmpty()) return ""
        val sb = StringBuilder(((bytes.size + 2) / 3) * 4)
        var i = 0
        while (i < bytes.size) {
            val b0 = bytes[i].toInt() and 0xFF
            val has1 = i + 1 < bytes.size
            val has2 = i + 2 < bytes.size
            val b1 = if (has1) bytes[i + 1].toInt() and 0xFF else 0
            val b2 = if (has2) bytes[i + 2].toInt() and 0xFF else 0
            val triple = (b0 shl 16) or (b1 shl 8) or b2
            sb.append(alphabet[(triple ushr 18) and 0x3F])
            sb.append(alphabet[(triple ushr 12) and 0x3F])
            if (has1) sb.append(alphabet[(triple ushr 6) and 0x3F]) else if (pad) sb.append('=')
            if (has2) sb.append(alphabet[triple and 0x3F]) else if (pad) sb.append('=')
            i += 3
        }
        return sb.toString()
    }

    private fun decodeInternal(
        input: String,
        table: IntArray,
    ): ByteArray {
        val cleaned = input.trim().trimEnd('=')
        if (cleaned.isEmpty()) return ByteArray(0)
        val out = ByteArray((cleaned.length * 3) / 4)
        var outLen = 0
        var buf = 0
        var bits = 0
        for (ch in cleaned) {
            val code = ch.code
            val value = if (code < table.size) table[code] else -1
            require(value >= 0) { "Invalid Base64 character" }
            buf = (buf shl 6) or value
            bits += 6
            if (bits >= 8) {
                bits -= 8
                out[outLen++] = ((buf ushr bits) and 0xFF).toByte()
            }
        }
        require(bits < 6) { "Truncated Base64 input" }
        return if (outLen == out.size) out else out.copyOf(outLen)
    }
}
