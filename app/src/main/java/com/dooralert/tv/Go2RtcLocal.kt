// Copyright (C) 2026 DoorAlertTV contributors
// SPDX-License-Identifier: GPL-3.0-only

package com.dooralert.tv

import android.content.Context
import com.dooralert.tv.core.AlertLog
import com.dooralert.tv.core.CameraDevice
import com.dooralert.tv.core.MijiaAuth
import java.io.File
import java.io.StringWriter
import java.security.KeyStore
import java.security.cert.X509Certificate
import java.util.Base64
import java.util.concurrent.TimeUnit
import okhttp3.OkHttpClient
import okhttp3.Request

/**
 * 电视本机内置 go2rtc 取流引擎：无需电脑 / NAS 桥接。
 *
 * 二进制以 jniLibs/armeabi-v7a/libgo2rtc.so 形式随 APK 安装，由系统解压到 nativeLibraryDir
 * （该目录在 Android W^X 策略下具备执行权限），进程仅监听 127.0.0.1，供电视本机播放器读取。
 * 弹窗关闭后播放器断开连接，go2rtc 会自动停止对门锁的 P2P 会话以省电。
 */
object Go2RtcLocal {
    const val LOCAL_BASE = "http://127.0.0.1:1984"

    private val lock = Object()
    @Volatile private var proc: Process? = null
    @Volatile private var configHash: Int = 0
    @Volatile private var caPrepared = false

    private val probeClient = OkHttpClient.Builder()
        .connectTimeout(1200, TimeUnit.MILLISECONDS)
        .readTimeout(1500, TimeUnit.MILLISECONDS)
        .callTimeout(2000, TimeUnit.MILLISECONDS)
        .build()

    fun isLocalBase(url: String): Boolean {
        val u = url.trim()
        return u.isEmpty() || u.startsWith("http://127.0.0.1:") || u.startsWith("http://localhost:")
    }

    fun isHealthy(): Boolean {
        return runCatching {
            probeClient.newCall(Request.Builder().url("$LOCAL_BASE/api/streams").get().build())
                .execute().use { it.isSuccessful }
        }.getOrDefault(false)
    }

    /** 在 IO 线程调用。启动或复用本机 go2rtc，并把指定设备注册为以 did 命名的流。 */
    fun ensureRunning(context: Context, auth: MijiaAuth, devices: List<CameraDevice>): Boolean = synchronized(lock) {
        val app = context.applicationContext
        val valid = devices.filter { it.did.isNotBlank() && it.localIp.isNotBlank() }.distinctBy { it.did }
        if (valid.isEmpty()) {
            AlertLog.add("WARN", "本机取流：未获取到设备局域网 IP，无法拉流")
            return false
        }
        val yaml = buildYaml(auth, valid)
        val yamlFile = File(app.filesDir, "go2rtc_tv.yaml")
        val sameConfig = yamlFile.isFile && yamlFile.readText(Charsets.UTF_8).hashCode() == yaml.hashCode()

        if (isHealthy() && sameConfig && (proc == null || proc?.isAlive == true)) {
            configHash = yaml.hashCode()
            return true
        }

        if (!prepareCaBundle(app)) {
            AlertLog.add("WARN", "本机取流：系统根证书导出失败")
            return false
        }

        stopProcessLocked()

        // 若 1984 被残留进程占用（例如旧测试进程），健康但配置不一致时尝试结束后重启
        runCatching { yamlFile.writeText(yaml, Charsets.UTF_8) }
        val bin = File(app.applicationInfo.nativeLibraryDir, "libgo2rtc.so")
        if (!bin.isFile) {
            AlertLog.add("WARN", "本机取流：找不到内置程序 ${bin.absolutePath}")
            return false
        }
        runCatching { bin.setExecutable(true, false) }

        val logFile = File(app.filesDir, "go2rtc.log")
        val pb = ProcessBuilder(bin.absolutePath, "-config", yamlFile.absolutePath)
            .directory(app.filesDir)
            .redirectErrorStream(true)
            .redirectOutput(ProcessBuilder.Redirect.appendTo(logFile))
        pb.environment()["SSL_CERT_FILE"] = File(app.filesDir, "cacerts.pem").absolutePath
        // 避免 Go 读取安卓系统中其他格式证书目录导致握手失败
        pb.environment()["SSL_CERT_DIR"] = ""

        return try {
            proc = pb.start()
            configHash = yaml.hashCode()
            var ok = false
            for (i in 0 until 20) {
                if (isHealthy()) { ok = true; break }
                if (proc?.isAlive == false) break
                Thread.sleep(500L)
            }
            if (ok) {
                AlertLog.add("INFO", "本机实时取流引擎已就绪（${valid.size} 台设备，无需电脑）")
            } else {
                AlertLog.add("WARN", "本机实时取流引擎启动超时")
            }
            ok
        } catch (e: Exception) {
            AlertLog.add("WARN", "本机取流启动失败：${e.message}")
            false
        }
    }

    private fun stopProcessLocked() {
        proc?.let { p ->
            runCatching { p.destroy() }
            if (!p.waitFor(1200, TimeUnit.MILLISECONDS)) {
                runCatching { p.destroyForcibly() }
            }
        }
        proc = null
    }

    private fun buildYaml(auth: MijiaAuth, devices: List<CameraDevice>): String {
        val sb = StringBuilder()
        sb.append("api:\n  listen: \"127.0.0.1:1984\"\n")
        sb.append("rtsp:\n  listen: \"127.0.0.1:8554\"\n")
        sb.append("webrtc:\n  listen: \"127.0.0.1:8555\"\n")
        sb.append("log:\n  level: info\n")
        sb.append("xiaomi:\n  ").append(auth.userId).append(": ").append(auth.passToken).append("\n")
        sb.append("streams:\n")
        for (d in devices) {
            val src = "xiaomi://${auth.userId}:cn@${d.localIp}?did=${d.did}&model=${d.model}&subtype=2"
            sb.append("  ").append(d.did).append(": \"").append(src).append("\"\n")
        }
        return sb.toString()
    }

    /** 从 AndroidCAStore 导出 PEM 根证书包，供 Go 的 crypto/x509 通过 SSL_CERT_FILE 加载。 */
    private fun prepareCaBundle(app: Context): Boolean {
        val out = File(app.filesDir, "cacerts.pem")
        if (caPrepared && out.isFile && out.length() > 10000) return true
        return try {
            val ks = KeyStore.getInstance("AndroidCAStore").apply { load(null) }
            val sw = StringWriter()
            val encoder = Base64.getMimeEncoder(64, byteArrayOf('\n'.code.toByte()))
            for (alias in ks.aliases()) {
                val cert = ks.getCertificate(alias) as? X509Certificate ?: continue
                sw.append("-----BEGIN CERTIFICATE-----\n")
                sw.append(encoder.encodeToString(cert.encoded).replace("\r", ""))
                sw.append("\n-----END CERTIFICATE-----\n")
            }
            out.writeText(sw.toString(), Charsets.UTF_8)
            caPrepared = out.length() > 10000
            caPrepared
        } catch (e: Exception) {
            // 兜底：直接合并系统 cacerts 目录文件
            runCatching {
                val certsDir = File("/system/etc/security/cacerts")
                val fos = out.outputStream()
                certsDir.listFiles()?.forEach { f -> f.inputStream().use { it.copyTo(fos) } }
                fos.close()
            }
            out.length() > 10000
        }
    }
}
