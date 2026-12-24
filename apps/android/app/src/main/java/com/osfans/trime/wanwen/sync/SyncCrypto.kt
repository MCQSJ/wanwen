/*
 * SPDX-FileCopyrightText: 2026 Wanwen IME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.wanwen.sync

import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/**
 * 跨设备 E2EE / 本地加密备份共用加密盒（alpha76；已升级 v2 随机盐并兼容 v1 解密）。
 *
 * AES-256-GCM，密钥由用户口令经 PBKDF2-HMAC-SHA256（12 万次）派生；
 * - 新格式 `v2:<salt b64>:<iv b64>:<ct b64>`：每次加密生成 16 字节随机盐 + 12 字节随机 IV；
 * - 旧格式 `v1:<iv b64>:<ct b64>`：解密向后兼容固定盐 `wanwen-sync-v1`。
 * 纯 Kotlin/JVM 实现（使用 [Base64Compat]），兼容 `minSdk = 21` 与 JVM 单测。
 */
object E2eeBox {
    private const val ITERATIONS = 120_000
    private const val KEY_BITS = 256
    private const val SALT_BYTES = 16
    private const val IV_BYTES = 12
    private const val TAG_BITS = 128
    private val LEGACY_SALT = "wanwen-sync-v1".toByteArray(Charsets.UTF_8)
    private val random = SecureRandom()

    fun encrypt(
        plaintext: String,
        passphrase: String,
    ): String {
        require(passphrase.isNotEmpty()) { "passphrase required" }
        val salt = ByteArray(SALT_BYTES).also { random.nextBytes(it) }
        val key = deriveKey(passphrase, salt)
        val iv = ByteArray(IV_BYTES).also { random.nextBytes(it) }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(TAG_BITS, iv))
        val ct = cipher.doFinal(plaintext.toByteArray(Charsets.UTF_8))
        return "v2:${Base64Compat.encodeUrlNoPadding(salt)}:${Base64Compat.encodeUrlNoPadding(iv)}:${Base64Compat.encodeUrlNoPadding(ct)}"
    }

    fun decrypt(
        sealed: String,
        passphrase: String,
    ): String? {
        if (passphrase.isEmpty()) return null
        val parts = sealed.split(':')
        return runCatching {
            val (salt, iv, ct) =
                when {
                    parts.size == 4 && parts[0] == "v2" ->
                        Triple(
                            Base64Compat.decodeUrl(parts[1]),
                            Base64Compat.decodeUrl(parts[2]),
                            Base64Compat.decodeUrl(parts[3]),
                        )
                    parts.size == 3 && parts[0] == "v1" ->
                        Triple(
                            LEGACY_SALT,
                            Base64Compat.decodeUrl(parts[1]),
                            Base64Compat.decodeUrl(parts[2]),
                        )
                    else -> return null
                }
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, deriveKey(passphrase, salt), GCMParameterSpec(TAG_BITS, iv))
            String(cipher.doFinal(ct), Charsets.UTF_8)
        }.getOrNull()
    }

    private fun deriveKey(
        passphrase: String,
        salt: ByteArray,
    ): SecretKeySpec {
        val spec = PBEKeySpec(passphrase.toCharArray(), salt, ITERATIONS, KEY_BITS)
        val factory = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
        val raw = factory.generateSecret(spec).encoded
        return SecretKeySpec(raw, "AES")
    }

    /** 剪贴板同步载荷：明文绝不离开设备；附 10 分钟 TTL */
    data class ClipboardPayload(
        val sealedText: String,
        val createdAtMs: Long,
        val ttlMs: Long = CLIP_TTL_MS,
    ) {
        fun encode(): String = "wclip:v1:$createdAtMs:$ttlMs:$sealedText"

        fun isExpired(nowMs: Long): Boolean = nowMs - createdAtMs > ttlMs || nowMs < createdAtMs
    }

    const val CLIP_TTL_MS = 10 * 60 * 1000L
    const val CLIP_MAX_BYTES = 10 * 1024

    /** 不应同步的剪贴板：敏感标记 / 密码框 / 超长文本 */
    fun shouldSkipClipboard(
        text: String?,
        sensitiveFlag: Boolean = false,
        passwordField: Boolean = false,
    ): Boolean {
        if (sensitiveFlag || passwordField) return true
        val value = text?.trim().orEmpty()
        if (value.isEmpty()) return true
        return value.toByteArray(Charsets.UTF_8).size > CLIP_MAX_BYTES
    }

    fun sealClipboard(
        text: String,
        passphrase: String,
        nowMs: Long,
    ): String? {
        if (shouldSkipClipboard(text)) return null
        val sealed = encrypt(text, passphrase)
        return ClipboardPayload(sealed, nowMs).encode()
    }

    fun openClipboard(
        encoded: String?,
        passphrase: String,
        nowMs: Long,
    ): String? {
        val raw = encoded?.takeIf { it.startsWith("wclip:v1:") } ?: return null
        val parts = raw.split(':', limit = 5)
        if (parts.size != 5) return null
        val created = parts[2].toLongOrNull() ?: return null
        val ttl = parts[3].toLongOrNull() ?: return null
        val payload = ClipboardPayload(parts[4], created, ttl)
        if (payload.isExpired(nowMs)) return null
        return decrypt(parts[4], passphrase)
    }
}
