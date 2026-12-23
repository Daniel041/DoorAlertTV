// Copyright (C) 2026 DoorAlertTV contributors
// SPDX-License-Identifier: GPL-3.0-only
//
// 协议设计参考：Feiyudevs/MiHomeHub (GPL-3.0-only, commit a73bd593)
//   Services/MijiaCrypto.cs，其上游为 Do1e/mijia-api (GPL-3.0)。
// 本文件为 Kotlin 独立实现，未复制 C# 源码；详见 assets/NOTICE.md。

package com.dooralert.tv.core

import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import java.util.TreeMap

/** 米家云端请求签名：nonce + signedNonce(SHA256) + RC4-drop1024 + SHA1 签名。 */
object MijiaCrypto {

    private val secureRandom = SecureRandom()

    /**
     * 8 字节随机 + millis/60000 的最小大端编码（共 12~16 字节），Base64 输出。
     * 时间戳写成定长 8 字节会被服务端判 auth error。
     */
    fun genNonce(
        nowMillis: Long = System.currentTimeMillis(),
        randomSuffix: ByteArray? = null
    ): String {
        val head = ByteArray(8).also { secureRandom.nextBytes(it) }
        if (randomSuffix != null && randomSuffix.size >= 8) {
            System.arraycopy(randomSuffix, 0, head, 0, 8)
        }
        val minute = (nowMillis / 60000L).coerceAtLeast(0L)
        val byteCount = maxOf(1, (64 - minute.countLeadingZeroBits() + 7) / 8)
        val out = head.copyOf(8 + byteCount)
        for (i in 0 until byteCount) {
            out[8 + i] = ((minute shr (8 * (byteCount - 1 - i))) and 0xFF).toByte()
        }
        return Base64.getEncoder().encodeToString(out)
    }

    fun signedNonce(ssecurityB64: String, nonceB64: String): String {
        val ss = Base64.getDecoder().decode(ssecurityB64)
        val nc = Base64.getDecoder().decode(nonceB64)
        val digest = MessageDigest.getInstance("SHA-256").digest(ss + nc)
        return Base64.getEncoder().encodeToString(digest)
    }

    /** RC4 流加密/解密，先丢弃前 1024 字节；米家签名与响应解密共用。 */
    fun rc4Drop1024(key: ByteArray, input: ByteArray): ByteArray {
        require(key.isNotEmpty()) { "RC4 key must not be empty" }
        val s = IntArray(256) { it }
        var j = 0
        for (i in 0 until 256) {
            j = (j + s[i] + (key[i % key.size].toInt() and 0xFF)) and 0xFF
            val tmp = s[i]; s[i] = s[j]; s[j] = tmp
        }
        var i = 0
        j = 0
        fun nextKeyByte(): Int {
            i = (i + 1) and 0xFF
            j = (j + s[i]) and 0xFF
            val tmp = s[i]; s[i] = s[j]; s[j] = tmp
            return s[(s[i] + s[j]) and 0xFF]
        }
        repeat(1024) { nextKeyByte() }
        val out = ByteArray(input.size)
        for (k in input.indices) {
            out[k] = (input[k].toInt() xor nextKeyByte()).toByte()
        }
        return out
    }

    fun rc4DecryptString(keyB64: String, cipherB64: String): ByteArray {
        val key = Base64.getDecoder().decode(keyB64)
        val cipher = Base64.getDecoder().decode(cipherB64)
        return rc4Drop1024(key, cipher)
    }

    fun sign(method: String, uri: String, signedNonce: String, sortedParams: Map<String, String>): String {
        val sb = StringBuilder().append(method.uppercase()).append('&').append(uri)
        for ((k, v) in sortedParams.toSortedMap()) {
            sb.append('&').append(k).append('=').append(v)
        }
        sb.append('&').append(signedNonce)
        val digest = MessageDigest.getInstance("SHA-1").digest(sb.toString().toByteArray(Charsets.UTF_8))
        return Base64.getEncoder().encodeToString(digest)
    }

    /**
     * 生成最终请求参数：
     * 1) 业务参数 + rc4_hash__（用 signedNonce 签 SHA1）
     * 2) 所有 value 用 signedNonce 做 RC4-drop1024 加密
     * 3) 加 signature / ssecurity / _nonce
     */
    fun buildEncParams(
        uri: String,
        method: String,
        ssecurityB64: String,
        nonceB64: String,
        plainParams: Map<String, String>
    ): Map<String, String> {
        val signed = signedNonce(ssecurityB64, nonceB64)
        val step1 = TreeMap(plainParams).apply {
            this["rc4_hash__"] = sign(method, uri, signed, this)
        }
        val step2 = TreeMap<String, String>()
        for ((k, v) in step1) {
            val enc = rc4Drop1024(Base64.getDecoder().decode(signed), v.toByteArray(Charsets.UTF_8))
            step2[k] = Base64.getEncoder().encodeToString(enc)
        }
        val result = LinkedHashMap<String, String>()
        result["signature"] = sign(method, uri, signed, step2)
        result["ssecurity"] = ssecurityB64
        result["_nonce"] = nonceB64
        result.putAll(step2)
        return result
    }

    /** 云端缩略图 AES-128-CBC 解密（密钥为 ssecurity 原始 16 字节，IV 由客户端随机生成并随请求上传）。 */
    fun aesCbcDecrypt(cipher: ByteArray, ssecurityB64: String, iv: ByteArray): ByteArray? {
        if (cipher.isEmpty() || iv.size != 16) return null
        val key = runCatching {
            val norm = ssecurityB64.trim().replace('-', '+').replace('_', '/')
            Base64.getDecoder().decode(norm + "=".repeat((4 - norm.length % 4) % 4))
        }.getOrNull() ?: return null
        if (key.size != 16) return null

        runCatching {
            val c = javax.crypto.Cipher.getInstance("AES/CBC/PKCS5Padding")
            c.init(javax.crypto.Cipher.DECRYPT_MODE, javax.crypto.spec.SecretKeySpec(key, "AES"), javax.crypto.spec.IvParameterSpec(iv))
            val out = c.doFinal(cipher)
            if (out.size >= 2 && out[0] == 0xFF.toByte() && out[1] == 0xD8.toByte()) return out
        }
        // 兼容服务端补零/非标准填充：NoPadding 解密后按 PKCS7 尾字节尝试截断
        return runCatching {
            val c = javax.crypto.Cipher.getInstance("AES/CBC/NoPadding")
            c.init(javax.crypto.Cipher.DECRYPT_MODE, javax.crypto.spec.SecretKeySpec(key, "AES"), javax.crypto.spec.IvParameterSpec(iv))
            val raw = c.doFinal(cipher)
            if (raw.size >= 2 && raw[0] == 0xFF.toByte() && raw[1] == 0xD8.toByte()) return raw
            val pad = raw.last().toInt() and 0xFF
            val cut = if (pad in 1..16 && raw.size >= pad && raw.takeLast(pad).all { (it.toInt() and 0xFF) == pad }) raw.size - pad else raw.size
            val trimmed = raw.copyOf(cut)
            if (trimmed.size >= 2 && trimmed[0] == 0xFF.toByte() && trimmed[1] == 0xD8.toByte()) trimmed else null
        }.getOrNull()
    }
}
