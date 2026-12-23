// Copyright (C) 2026 DoorAlertTV contributors
// SPDX-License-Identifier: GPL-3.0-only
//
// 协议设计参考：Feiyudevs/MiHomeHub (GPL-3.0-only, commit a73bd593)
//   Services/MijiaAuth.cs / MijiaClient.cs / CameraMedia/CameraCloudClient.cs
// 本文件为 Kotlin 独立实现，未复制 C# 源码；详见 assets/NOTICE.md。

package com.dooralert.tv.core

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URI
import java.net.URLDecoder
import java.security.SecureRandom
import java.util.concurrent.TimeUnit
import java.util.zip.GZIPInputStream

data class MijiaAuth(
    val ssecurity: String = "",
    val userId: String = "",
    val cUserId: String = "",
    val serviceToken: String = "",
    val passToken: String = "",
    val deviceId: String = "",
    val passO: String = "",
    val ua: String = "",
    val expireTime: Long = 0L
) {
    val isUsable: Boolean get() = ssecurity.isNotEmpty() && serviceToken.isNotEmpty()

    fun toJson(): JSONObject = JSONObject().apply {
        put("ssecurity", ssecurity)
        put("userId", userId)
        put("cUserId", cUserId)
        put("serviceToken", serviceToken)
        put("passToken", passToken)
        put("deviceId", deviceId)
        put("pass_o", passO)
        put("ua", ua)
        put("expireTime", expireTime)
    }

    companion object {
        private val secureRandom = SecureRandom()
        private val base64Alphabet = "0123456789abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ_-"
        private val hexAlphabet = "0123456789abcdef"

        private fun randomBase64(n: Int): String = (0 until n)
            .map { base64Alphabet[secureRandom.nextInt(base64Alphabet.length)] }
            .joinToString("")

        private fun randomHex(n: Int): String = (0 until n)
            .map { hexAlphabet[secureRandom.nextInt(hexAlphabet.length)] }
            .joinToString("")

        fun fromJson(raw: String?): MijiaAuth {
            if (raw.isNullOrBlank()) return MijiaAuth()
            return try {
                val j = JSONObject(raw)
                MijiaAuth(
                    ssecurity = j.optString("ssecurity"),
                    userId = j.optString("userId"),
                    cUserId = j.optString("cUserId"),
                    serviceToken = j.optString("serviceToken"),
                    passToken = j.optString("passToken"),
                    deviceId = j.optString("deviceId"),
                    passO = j.optString("pass_o"),
                    ua = j.optString("ua"),
                    expireTime = j.optLong("expireTime")
                )
            } catch (_: Exception) {
                MijiaAuth()
            }
        }

        fun createIdentity(): MijiaAuth {
            val deviceId = randomBase64(16)
            val passO = randomHex(16)
            val ua = "Android-15-11.0.701-Xiaomi-23046RP50C-OS2.0-" +
                "${randomHex(40)}-CN-${randomHex(32)}-${randomHex(32)}-" +
                "SmartHome-MI_APP_STORE-${randomHex(40)}|${randomHex(40)}|$passO-64"
            return MijiaAuth(deviceId = deviceId, passO = passO, ua = ua)
        }
    }
}

/** 米家云 API + 扫码登录 + 看家事件查询。所有网络调用都切到 IO 线程。 */
class MijiaApi {

    private val random = SecureRandom()
    // 实测部分米家账号在 io.mi.com 事件域名返回 401 serviceToken invalid，而 mijia.tech 正常，故优先 mijia.tech
    private val eventHosts = listOf(
        "https://app.business.smartcamera.api.mijia.tech",
        "https://business.smartcamera.api.io.mi.com"
    )
    private var preferredEventHost: String? = null
    private val defaultClient = newClient(25)

    // 扫码登录是单会话流程：serviceLogin → longPolling/loginUrl → lp → callback
    // 必须全程复用同一个 deviceId/pass_o/ua 与 Cookie 会话，否则签发的 serviceToken 会被判 invalid。
    private var loginSession: MijiaAuth? = null
    private var loginClient: OkHttpClient? = null

    private fun ensureLoginSession(): Pair<MijiaAuth, OkHttpClient> {
        val auth = loginSession ?: MijiaAuth.createIdentity().also { loginSession = it }
        val client = loginClient ?: OkHttpClient.Builder()
            .connectTimeout(25, TimeUnit.SECONDS)
            .readTimeout(150, TimeUnit.SECONDS)
            .callTimeout(180, TimeUnit.SECONDS)
            .followRedirects(false)
            .followSslRedirects(false)
            // 统一通过 header("Cookie", ...) 显式传递凭证，避免 CookieJar 叠加过期 Cookie 形成重复请求头
            .build().also { loginClient = it }
        return auth to client
    }

    private fun newClient(timeoutSec: Long = 25, followRedirects: Boolean = false): OkHttpClient =
        OkHttpClient.Builder()
            .connectTimeout(timeoutSec, TimeUnit.SECONDS)
            .readTimeout(timeoutSec, TimeUnit.SECONDS)
            .callTimeout(timeoutSec, TimeUnit.SECONDS)
            .followRedirects(followRedirects)
            .followSslRedirects(followRedirects)
            .build()

    private fun passportCookie(auth: MijiaAuth): String =
        "deviceId=${auth.deviceId};pass_o=${auth.passO};passToken=${auth.passToken};" +
            "userId=${auth.userId};cUserId=${auth.cUserId};uLocale=zh_CN;"

    private fun cameraCookie(auth: MijiaAuth): String =
        "userId=${auth.userId}; cUserId=${auth.cUserId}; yetAnotherServiceToken=${auth.serviceToken}; " +
            "serviceToken=${auth.serviceToken}; channel=MI_APP_STORE; countryCode=CN; " +
            "PassportDeviceId=${auth.deviceId}; locale=zh_CN"

    private fun parseJson(text: String): JSONObject =
        JSONObject(text.replace("&&&START&&&", "").trim())

    private fun textOf(j: JSONObject, key: String): String {
        if (!j.has(key) || j.isNull(key)) return ""
        val v = j.get(key)
        return if (v is String) v else v.toString()
    }

    private fun readServiceToken(resp: Response): String {
        var token = ""
        for (cookie in resp.headers("Set-Cookie")) {
            val kv = cookie.substringBefore(';')
            val idx = kv.indexOf('=')
            if (idx > 0 && kv.substring(0, idx) == "serviceToken") {
                token = kv.substring(idx + 1)
            }
        }
        return token
    }

    private fun queryParams(url: String): Map<String, String> {
        val q = URI(url).rawQuery ?: return emptyMap()
        return q.split('&').filter { it.contains('=') }.associate {
            val k = it.substringBefore('=')
            k to URLDecoder.decode(it.substringAfter('='), Charsets.UTF_8.name())
        }
    }

    /** 扫码第一步：取二维码内容与长轮询地址。 */
    suspend fun startQrLogin(): Pair<String, String> = withContext(Dispatchers.IO) {
        val (auth, client) = ensureLoginSession()
        val loginUrl0 = "https://account.xiaomi.com/pass/serviceLogin?_json=true&sid=mijia&_locale=zh_CN"
        val req1 = Request.Builder()
            .url(loginUrl0)
            .header("User-Agent", auth.ua)
            .header("Cookie", passportCookie(auth))
            .get().build()
        val loc = client.newCall(req1).execute().use { resp ->
            val j = parseJson(resp.body?.string().orEmpty())
            textOf(j, "location")
        }
        require(loc.isNotEmpty()) { "serviceLogin 未返回 location" }

        val qs = queryParams(loc).entries.joinToString("&") { (k, v) ->
            "${encode(k)}=${encode(v)}"
        }
        val url2 = "https://account.xiaomi.com/longPolling/loginUrl?$qs" +
            "&theme=&bizDeviceType=&_hasLogo=false&_qrsize=240&_dc=${System.currentTimeMillis()}"
        val req2 = Request.Builder()
            .url(url2)
            .header("User-Agent", auth.ua)
            .header("Cookie", passportCookie(auth))
            .get().build()
        val j2 = parseJson(client.newCall(req2).execute().use { it.body?.string().orEmpty() })
        val code = j2.optInt("code", 0)
        require(code == 0) { "loginUrl 返回 code=$code ${textOf(j2, "description")}" }
        textOf(j2, "loginUrl") to textOf(j2, "lp")
    }

    /** 扫码第二步：长轮询等待手机米家 App 确认，获取并保存 serviceToken。 */
    suspend fun waitForScan(lp: String): MijiaAuth = withContext(Dispatchers.IO) {
        val (auth, client) = ensureLoginSession()
        val req = Request.Builder()
            .url(lp)
            .header("User-Agent", auth.ua)
            .header("Cookie", passportCookie(auth))
            .get().build()
        val raw = client.newCall(req).execute().use { it.body?.string().orEmpty() }
        val root = parseJson(raw)
        val code = root.optInt("code", 0)
        require(code == 0) { "扫码长轮询 code=$code ${textOf(root, "description")}" }

        val scanned = auth.copy(
            ssecurity = textOf(root, "ssecurity"),
            userId = textOf(root, "userId"),
            cUserId = textOf(root, "cUserId"),
            passToken = textOf(root, "passToken"),
            expireTime = System.currentTimeMillis() + 30L * 24 * 3600 * 1000
        )
        val callback = textOf(root, "location")
        var token = ""
        var url = callback
        for (hop in 0 until 6) {
            if (url.isEmpty()) break
            val r = Request.Builder()
                .url(url)
                .header("User-Agent", scanned.ua)
                .header("Cookie", passportCookie(scanned))
                .get().build()
            client.newCall(r).execute().use { resp ->
                token = readServiceToken(resp)
                val status = resp.code
                val next = resp.header("Location")
                if (token.isEmpty() && status in 300..399 && !next.isNullOrEmpty()) {
                    url = if (next.startsWith("http")) next else URI(url).resolve(next).toString()
                } else {
                    url = ""
                }
            }
            if (token.isNotEmpty()) break
        }
        if (token.isNotEmpty()) return@withContext scanned.copy(serviceToken = token)
        // 回调未直接下发 serviceToken 时用 passToken 静默续期
        refreshServiceToken(scanned)
    }

    /** 用 passToken 换取与服务配对的 ssecurity + serviceToken。 */
    suspend fun refreshServiceToken(auth: MijiaAuth): MijiaAuth = withContext(Dispatchers.IO) {
        require(auth.passToken.isNotEmpty()) { "缺少 passToken，需要重新扫码" }
        val client = newClient(30)
        val serviceLogin = "https://account.xiaomi.com/pass/serviceLogin?_json=true&sid=mijia&_locale=zh_CN"
        val req1 = Request.Builder()
            .url(serviceLogin)
            .header("User-Agent", auth.ua)
            .header("Cookie", passportCookie(auth))
            .get().build()
        val j1 = parseJson(client.newCall(req1).execute().use { it.body?.string().orEmpty() })
        val code = j1.optInt("code", 0)
        require(code == 0) { "续期 serviceLogin code=$code ${textOf(j1, "description")}" }
        val ssecurity = textOf(j1, "ssecurity")
        val location = textOf(j1, "location")
        require(ssecurity.isNotEmpty() && location.isNotEmpty()) { "续期响应缺少 ssecurity/location" }

        val req2 = Request.Builder()
            .url(location)
            .header("User-Agent", auth.ua)
            .header("Cookie", passportCookie(auth))
            .get().build()
        val token = client.newCall(req2).execute().use { readServiceToken(it) }
        require(token.isNotEmpty()) { "续期 location 未下发 serviceToken" }
        auth.copy(
            ssecurity = ssecurity,
            serviceToken = token,
            expireTime = System.currentTimeMillis() + 30L * 24 * 3600 * 1000
        )
    }

    /** 家庭设备清单，筛出摄像头/猫眼/可视门铃。 */
    suspend fun fetchCameraDevices(auth: MijiaAuth): List<CameraDevice> = withContext(Dispatchers.IO) {
        val base = "https://api.mijia.tech/app"
        val uri = "/home/home_device_list"
        val data = JSONObject().apply {
            put("home_owner", auth.userId)
            put("limit", 200)
            put("start_did", "")
            put("get_split_device", true)
            put("support_smart_home", true)
            put("get_cariot_device", true)
            put("get_third_device", true)
        }
        val homeId = firstHomeId(auth, base)
        if (homeId > 0) data.put("home_id", homeId)

        val result = signedPost(base, uri, auth, data)
        val arr = result.optJSONArray("device_info") ?: return@withContext emptyList()
        val out = ArrayList<CameraDevice>()
        for (i in 0 until arr.length()) {
            val dev = arr.optJSONObject(i) ?: continue
            val did = textOf(dev, "did")
            val model = textOf(dev, "model").lowercase()
            val name = textOf(dev, "name").ifEmpty { did }
            val category = textOf(dev, "category").lowercase()
            val spec = dev.optJSONObject("spec")
            val cap = spec?.optJSONArray("capabilities")?.toString().orEmpty().lowercase()
            if (did.isNotEmpty() && isSupportedCameraModel(model, name, category, cap)) {
                out.add(CameraDevice(did, name, textOf(dev, "model"), textOf(dev, "localip")))
            }
        }
        out
    }

    private suspend fun firstHomeId(auth: MijiaAuth, base: String): Long = withContext(Dispatchers.IO) {
        try {
            val data = JSONObject().apply {
                put("fg", true)
                put("fetch_share", true)
                put("fetch_share_dev", true)
                put("fetch_cariot", true)
                put("limit", 300)
                put("app_ver", 7)
                put("plat_form", 0)
            }
            val r = signedPost(base, "/v2/homeroom/gethome_merged", auth, data)
            val homes = r.optJSONArray("homelist")
            if (homes != null && homes.length() > 0) {
                homes.optJSONObject(0)?.optLong("id", 0L) ?: 0L
            } else 0L
        } catch (_: Exception) {
            0L
        }
    }

    /** 拉取最近 lookbackSeconds 内的看家事件。 */
    suspend fun fetchRecentEvents(
        auth: MijiaAuth,
        device: CameraDevice,
        lookbackSeconds: Int
    ): List<CameraCloudEvent> = withContext(Dispatchers.IO) {
        val nowMs = System.currentTimeMillis()
        val beginMs = nowMs - maxOf(30, lookbackSeconds) * 1000L
        val data = JSONObject().apply {
            put("did", device.did)
            put("model", device.model)
            put("doorBell", isDoorbell(device.model))
            put("eventType", "Default")
            put("needMerge", true)
            put("sortType", "DESC")
            put("region", "CN")
            put("language", "zh_CN")
            put("beginTime", beginMs.toString())
            put("endTime", nowMs.toString())
            put("limit", 50)
        }
        val path = "/common/app/get/eventlist"
        val text = getSigned(path, auth, mapOf("data" to data.toString()), mapOf(
            "miot-encrypt-algorithm" to "ENCRYPT-RC4"
        ), useEventHosts = true)
        val root = JSONObject(text)
        val code = root.optInt("code", 0)
        if (code != 0) throw IllegalStateException("eventlist code=$code ${root.optString("message").ifEmpty { root.optString("description") }}")
        val units = extractEventUnits(root) ?: return@withContext emptyList()

        val list = ArrayList<CameraCloudEvent>()
        for (i in 0 until units.length()) {
            val u = units.optJSONObject(i) ?: continue
            var create = u.optLong("createTime", 0L)
            if (create <= 0) create = u.optLong("time", 0L)
            if (create in 1..9_999_999_999L) create *= 1000L
            var eventType = textOf(u, "eventType")
            if (eventType.isEmpty() || eventType.equals("Undefined", ignoreCase = true)) {
                eventType = detailEvents(u)
            }
            val stoId = textOf(u, "imgStoreId").ifEmpty { detailImgStoreId(u) }
            list.add(CameraCloudEvent(
                fileId = textOf(u, "fileId"),
                imgStoreId = stoId,
                eventType = eventType,
                createTimeMs = create,
                isAlarm = u.optBoolean("isAlarm", true),
                durationSeconds = u.optDouble("duration", 0.0)
            ))
        }
        list.distinctBy { it.dedupeKey }.sortedByDescending { it.createTimeMs }
    }

    /** 拉取云端事件抓拍缩略图（/common/app/v1/img + AES-128-CBC 解密），返回 JPEG 字节。 */
    suspend fun fetchThumbnail(
        auth: MijiaAuth,
        device: CameraDevice,
        imgStoreId: String
    ): ByteArray? = withContext(Dispatchers.IO) {
        if (imgStoreId.isBlank()) return@withContext null
        val iv = ByteArray(16).also { random.nextBytes(it) }
        val data = JSONObject().apply {
            put("did", device.did)
            put("stoId", imgStoreId)
            put("region", "CN")
            put("segmentIv", android.util.Base64.encodeToString(iv, android.util.Base64.NO_WRAP))
        }.toString()
        val path = "/common/app/v1/img"
        val host = "https://app.processor.smartcamera.api.mijia.tech"
        val nonce = MijiaCrypto.genNonce()
        val params = MijiaCrypto.buildEncParams(path, "GET", auth.ssecurity, nonce, mapOf("data" to data))
        val url = host + path + "?" + params.entries.joinToString("&") { (k, v) -> "${encode(k)}=${encode(v)}" }
        val req = Request.Builder()
            .url(url)
            .header("User-Agent", auth.ua)
            .header("Accept", "image/jpeg, image/*, */*")
            .header("Accept-Encoding", "identity")
            .header("Cookie", cameraCookie(auth))
            .header("miot-encrypt-algorithm", "ENCRYPT-RC4")
            .header("MIOT-REQUEST-MODEL", device.model)
            .get().build()
        // 部分机型（如 xiaomi.lock.b04）会 302 到地域分片域名（alibj.app.processor...），
        // 跳转时必须保留 Cookie / miot-encrypt-algorithm / MIOT-REQUEST-MODEL 头，否则 401。
        var currentUrl = url
        var httpCode = 0
        var bytes = ByteArray(0)
        for (hop in 0..4) {
            val hopReq = req.newBuilder().url(currentUrl).build()
            val (code, bodyBytes, loc) = defaultClient.newCall(hopReq).execute().use { resp ->
                Triple(resp.code, resp.body?.bytes() ?: ByteArray(0), resp.header("Location"))
            }
            httpCode = code
            bytes = bodyBytes
            if (code in listOf(301, 302, 303, 307, 308) && !loc.isNullOrBlank()) {
                currentUrl = java.net.URI(currentUrl).resolve(loc).toString()
                continue
            }
            break
        }
        if (httpCode !in 200..299) {
            throw IllegalStateException("缩略图 HTTP $httpCode：${bytes.copyOfRange(0, minOf(120, bytes.size)).toString(Charsets.UTF_8)}")
        }
        if (bytes.size < 16) throw IllegalStateException("缩略图响应过短：${bytes.size}B")
        if (bytes[0] == 0xFF.toByte() && bytes[1] == 0xD8.toByte()) return@withContext bytes
        // 注意：图片接口返回的是原始 AES 密文字节流，不是 RC4 base64 文本
        val dec = MijiaCrypto.aesCbcDecrypt(bytes, auth.ssecurity, iv)
        if (dec == null) {
            throw IllegalStateException("缩略图 AES 解密失败：len=${bytes.size} head=${bytes.take(4).joinToString("") { "%02x".format(it) }}")
        }
        dec
    }

    companion object {
        /** 纯逻辑：识别摄像头/猫眼门锁/可视门铃（小米门锁 2 猫眼版型号为 xiaomi.lock.b04，名字含“猫眼”）。 */
        fun isSupportedCameraModel(model: String, name: String, category: String, capText: String): Boolean {
            val m = model.lowercase()
            if (m.startsWith("mxiang.camera.mwc10")) return false
            val hasCameraSpec = capText.contains("p2p-stream") || capText.contains("video-doorbell")
            if (category.contains("camera") || m.contains(".camera.") || m.contains(".ipc") || m.contains(".cateye.")) return true
            if (hasCameraSpec) return true
            if (m.contains(".lock.")) {
                return name.contains("猫眼") || name.contains("可视") || name.contains("摄像") ||
                    name.contains("人脸") || m in LOCK_CAMERA_MODELS
            }
            return m in LOCK_CAMERA_MODELS
        }

        private val LOCK_CAMERA_MODELS = setOf(
            "loock.lock.t1pro", "loock.lock.t3pul", "loock.lock.t3pmax",
            "loock.lock.fvl109", "loock.lock.fcl112", "xiaomi.lock.b04"
        )

        /** 米家 eventlist 业务数组在 root.data 下（部分版本在 result 或内层 data），不是 root.result 字符串。 */
        fun extractEventUnits(root: JSONObject): org.json.JSONArray? {
            val candidates = listOfNotNull(
                root.optJSONObject("data"),
                root.optJSONObject("result"),
                root
            )
            for (c in candidates) {
                val units = listOf("thirdPartPlayUnits", "playUnits", "events", "eventList")
                    .mapNotNull { c.optJSONArray(it) }.firstOrNull()
                if (units != null) return units
                c.optJSONObject("data")?.let { inner ->
                    listOf("thirdPartPlayUnits", "playUnits", "events", "eventList")
                        .mapNotNull { inner.optJSONArray(it) }.firstOrNull()?.let { return it }
                }
            }
            return null
        }

        private fun detailImgStoreId(u: JSONObject): String {
            val detail = u.optJSONArray("eventTypeDetail") ?: return ""
            for (i in 0 until detail.length()) {
                val s = textOfStatic(detail.optJSONObject(i) ?: continue, "imgStoreId")
                if (s.isNotEmpty()) return s
            }
            return ""
        }

        private fun textOfStatic(j: JSONObject, key: String): String {
            if (!j.has(key) || j.isNull(key)) return ""
            return j.get(key).toString()
        }
    }

    private fun detailEvents(u: JSONObject): String {
        val detail = u.optJSONArray("eventTypeDetail") ?: return ""
        val seen = ArrayList<String>()
        for (i in 0 until detail.length()) {
            val e = textOf(detail.optJSONObject(i) ?: continue, "event")
            if (e.isEmpty() || e.equals("Undefined", ignoreCase = true)) continue
            if (e !in seen) seen.add(e)
        }
        return seen.joinToString(":")
    }

    /** 唤醒门锁/猫眼的 Wi-Fi 视频主机（小米门锁 2 猫眼版实测 wakeup_host 方法有效，wakeup 会超时）。 */
    suspend fun wakeDoorCamera(auth: MijiaAuth, did: String): Boolean = withContext(Dispatchers.IO) {
        return@withContext try {
            val uri = "/home/rpc/$did"
            val data = JSONObject().apply {
                put("id", 1)
                put("method", "wakeup_host")
                put("params", JSONObject().apply { put("video", "1") })
            }
            signedPost("https://api.mijia.tech/app", uri, auth, data)
            true
        } catch (e: Exception) {
            AlertLog.add("WARN", "门锁唤醒失败 did=$did：${e.message}")
            false
        }
    }

    private fun isDoorbell(model: String): Boolean {
        val m = model.lowercase()
        return m.contains("doorbell") || m.contains("cateye") || m.contains("lock")
    }

    private fun signedPost(base: String, uri: String, auth: MijiaAuth, data: JSONObject): JSONObject {
        val nonce = MijiaCrypto.genNonce()
        val params = MijiaCrypto.buildEncParams(uri, "POST", auth.ssecurity, nonce, mapOf("data" to data.toString()))
        val body = params.entries.joinToString("&") { (k, v) -> "${encode(k)}=${encode(v)}" }
        val req = Request.Builder()
            .url(base + uri)
            .header("User-Agent", auth.ua)
            .header("Cookie", cameraCookie(auth))
            .post(body.toRequestBody("application/x-www-form-urlencoded; charset=utf-8".toMediaType()))
            .build()
        val text = defaultClient.newCall(req).execute().use { it.body?.string().orEmpty() }
        val plain = maybeDecrypt(text, auth.ssecurity, nonce)
        val root = JSONObject(plain)
        if (root.optInt("code", 0) != 0) {
            throw IllegalStateException("MIJIA API ${root.optInt("code")} ${root.optString("message")}")
        }
        return if (root.has("result")) root.optJSONObject("result") ?: root else root
    }

    private fun getSigned(
        path: String,
        auth: MijiaAuth,
        plainParams: Map<String, String>,
        extraHeaders: Map<String, String>,
        useEventHosts: Boolean
    ): String {
        val hosts = if (useEventHosts) {
            preferredEventHost?.let { listOf(it) } ?: eventHosts
        } else listOf("https://api.mijia.tech")
        var lastError: Exception? = null
        for (host in hosts) {
            try {
                val nonce = MijiaCrypto.genNonce()
                val params = MijiaCrypto.buildEncParams(path, "GET", auth.ssecurity, nonce, plainParams)
                val url = host + path + "?" + params.entries.joinToString("&") { (k, v) ->
                    "${encode(k)}=${encode(v)}"
                }
                val builder = Request.Builder()
                    .url(url)
                    .header("User-Agent", auth.ua)
                    .header("Accept", "application/json, text/plain, */*")
                    .header("Cookie", cameraCookie(auth))
                    .get()
                extraHeaders.forEach { (k, v) -> builder.header(k, v) }
                val (httpOk, httpCode, text) = defaultClient.newCall(builder.build()).execute().use { resp ->
                    val bytes = resp.body?.bytes() ?: ByteArray(0)
                    val s = bytes.toString(Charsets.UTF_8)
                    val decoded = if (s.trimStart().startsWith("{") || s.trimStart().startsWith("[")) {
                        s
                    } else {
                        runCatching { maybeDecrypt(s, auth.ssecurity, nonce) }.getOrDefault(s)
                    }
                    Triple(resp.isSuccessful, resp.code, decoded)
                }
                // 关键：HTTP 401 或业务 code!=0 必须抛出让循环继续试下一个事件域名，不能缓存坏域名
                if (!httpOk) throw IllegalStateException("eventlist HTTP $httpCode: ${text.take(80)}")
                val root = JSONObject(text)
                val code = root.optInt("code", 0)
                if (code != 0) throw IllegalStateException("eventlist code=$code ${root.optString("message")}")
                if (useEventHosts) preferredEventHost = host
                return text
            } catch (e: Exception) {
                lastError = e
            }
        }
        if (useEventHosts && preferredEventHost != null) {
            preferredEventHost = null
            return getSigned(path, auth, plainParams, extraHeaders, true)
        }
        throw lastError ?: IllegalStateException("云端请求失败")
    }

    private fun maybeDecrypt(cipherB64: String, ssecurity: String, nonce: String): String {
        val trimmed = cipherB64.trim()
        if (trimmed.startsWith("{") || trimmed.startsWith("[") || trimmed.startsWith("#EXTM3U")) return trimmed
        val plain = MijiaCrypto.rc4DecryptString(MijiaCrypto.signedNonce(ssecurity, nonce), trimmed)
        return if (plain.size >= 2 && plain[0] == 0x1F.toByte() && plain[1] == 0x8B.toByte()) {
            GZIPInputStream(plain.inputStream()).bufferedReader(Charsets.UTF_8).use { it.readText() }
        } else {
            plain.toString(Charsets.UTF_8)
        }
    }

    private fun encode(s: String): String = java.net.URLEncoder.encode(s, "UTF-8").replace("+", "%20")
}


