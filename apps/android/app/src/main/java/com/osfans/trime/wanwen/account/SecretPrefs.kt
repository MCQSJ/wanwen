/*
 * SPDX-FileCopyrightText: 2026 Wanwen IME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.wanwen.account

import android.content.SharedPreferences
import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import timber.log.Timber
import java.nio.charset.StandardCharsets
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * 敏感凭据（登录 Token、AI / ASR API Key）的透明加密读写层。
 *
 * - 零额外第三方依赖：直接用 Android SDK 内置 `AndroidKeyStore` + `AES/GCM/NoPadding`（API 23+）；
 * - 密文带 `enc:v1:` 前缀；读到旧版明文时自动返回并原地迁移成密文，升级无感；
 * - API 21–22 或无 Keystore 环境（纯 JVM 单测）安全降级，绝不崩溃。
 */
internal object SecretPrefs {
    private const val PREFIX = "enc:v1:"
    private const val KEY_ALIAS = "wanwen_secret_prefs_aes_v1"
    private const val ANDROID_KEYSTORE = "AndroidKeyStore"
    private const val TRANSFORMATION = "AES/GCM/NoPadding"
    private const val IV_LENGTH = 12
    private const val TAG_BITS = 128

    private val lock = Any()

    fun getString(
        prefs: SharedPreferences,
        key: String,
    ): String {
        val raw = prefs.getString(key, null).orEmpty()
        if (raw.isEmpty()) return ""
        if (!raw.startsWith(PREFIX)) {
            // 兼容旧版明文：尝试就地迁移为密文
            val encrypted = encryptOrNull(raw)
            if (encrypted != null) {
                prefs.edit().putString(key, encrypted).apply()
            }
            return raw
        }
        return decryptOrNull(raw) ?: ""
    }

    fun putString(
        prefs: SharedPreferences,
        key: String,
        value: String,
    ) {
        val editor = prefs.edit()
        putInto(editor, key, value)
        editor.apply()
    }

    fun putInto(
        editor: SharedPreferences.Editor,
        key: String,
        value: String,
    ) {
        if (value.isEmpty()) {
            editor.remove(key)
            return
        }
        val stored = encryptOrNull(value) ?: value
        editor.putString(key, stored)
    }

    private fun encryptOrNull(plain: String): String? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) return null
        return runCatching {
            val secretKey = getOrCreateKey() ?: return null
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.ENCRYPT_MODE, secretKey)
            val iv = cipher.iv
            val cipherText = cipher.doFinal(plain.toByteArray(StandardCharsets.UTF_8))
            val combined = ByteArray(iv.size + cipherText.size)
            System.arraycopy(iv, 0, combined, 0, iv.size)
            System.arraycopy(cipherText, 0, combined, iv.size, cipherText.size)
            PREFIX + Base64.encodeToString(combined, Base64.NO_WRAP)
        }.onFailure { Timber.w(it, "secret encrypt fallback") }.getOrNull()
    }

    private fun decryptOrNull(encoded: String): String? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) return null
        return runCatching {
            val payload = Base64.decode(encoded.removePrefix(PREFIX), Base64.NO_WRAP)
            if (payload.size <= IV_LENGTH) return null
            val iv = payload.copyOfRange(0, IV_LENGTH)
            val cipherText = payload.copyOfRange(IV_LENGTH, payload.size)
            val secretKey = getOrCreateKey() ?: return null
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, secretKey, GCMParameterSpec(TAG_BITS, iv))
            String(cipher.doFinal(cipherText), StandardCharsets.UTF_8)
        }.onFailure { Timber.w(it, "secret decrypt failed") }.getOrNull()
    }

    private fun getOrCreateKey(): SecretKey? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) return null
        synchronized(lock) {
            val ks = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
            (ks.getKey(KEY_ALIAS, null) as? SecretKey)?.let { return it }
            val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
            val spec =
                KeyGenParameterSpec.Builder(
                    KEY_ALIAS,
                    KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
                )
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .setKeySize(256)
                    .build()
            gen.init(spec)
            return gen.generateKey()
        }
    }
}
