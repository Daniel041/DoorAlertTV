// Copyright (C) 2026 DoorAlertTV contributors
// SPDX-License-Identifier: GPL-3.0-only

package com.dooralert.tv.core

import org.junit.Assert.*
import org.junit.Test
import java.util.Base64
import kotlin.math.roundToInt

class CoreLogicTest {

    private val ssecurity = "c3NzZWN1cml0eTAxMjM0NTY3ODk="
    private val fixedNonce = "MDEyMzQ1Njc4OWFiY2RlZgAAAg=="
    private val expectedSigned = "itaMJHmRXcgnBOFc5+jsZJM880IO5aS97QebY6iYBYk="

    @Test
    fun signedNonceMatchesIndependentVector() {
        assertEquals(expectedSigned, MijiaCrypto.signedNonce(ssecurity, fixedNonce))
    }

    @Test
    fun rc4Drop1024MatchesIndependentVector() {
        assertEquals("hello mihome",
            String(MijiaCrypto.rc4DecryptString(expectedSigned, "7y3N6VqrrW2f3FYx"), Charsets.UTF_8))
    }

    @Test
    fun buildEncParamsProducesSignatureAndEncryptedData() {
        val params = MijiaCrypto.buildEncParams(
            uri = "/common/app/get/eventlist",
            method = "GET",
            ssecurityB64 = ssecurity,
            nonceB64 = fixedNonce,
            plainParams = mapOf("data" to "{\"a\":1}")
        )
        assertEquals(ssecurity, params["ssecurity"])
        assertEquals(fixedNonce, params["_nonce"])
        assertTrue(params.containsKey("rc4_hash__"))
        assertNotNull(params["signature"])
        assertNotEquals("{\"a\":1}", params["data"])
        val plain = String(MijiaCrypto.rc4DecryptString(expectedSigned, params["data"]!!), Charsets.UTF_8)
        assertEquals("{\"a\":1}", plain)
    }

    @Test
    fun genNonceHasMinimalBigEndianMinuteTail() {
        val nonce = MijiaCrypto.genNonce(nowMillis = 123_456L, randomSuffix = ByteArray(8))
        val bytes = Base64.getDecoder().decode(nonce)
        assertEquals(8 + 1, bytes.size)
        assertEquals(2, bytes[8].toInt())
    }

    @Test
    fun eventTypeMappingPrefersSpecificOverGeneric() {
        assertEquals("有人", EventTypeMapper.map("ObjectMotion:PeopleMotion"))
        assertEquals("开锁", EventTypeMapper.map("Undefined:Unlock"))
        assertEquals("门铃", EventTypeMapper.map("DoorbellRing"))
        assertEquals("画面变化", EventTypeMapper.map("ObjectMotion"))
        assertEquals("报警事件", EventTypeMapper.map("SomethingUnknown", true))
        assertEquals("事件", EventTypeMapper.map("SomethingUnknown", false))
        assertEquals("有人移动", EventTypeMapper.map("有人移动"))
    }

    @Test
    fun watchDedupesByFileIdAndFiltersWindow() {
        var now = 1_000_000L
        val watch = CameraEventWatch(pollSeconds = 5, lookbackSeconds = 90, nowProvider = { now })
        val fresh = CameraCloudEvent(fileId = "f1", eventType = "PeopleMotion", createTimeMs = now - 5_000L)
        val old = CameraCloudEvent(fileId = "old", eventType = "PeopleMotion", createTimeMs = now - 200_000L)
        val generic = CameraCloudEvent(fileId = "f2", eventType = "ObjectMotion", createTimeMs = now - 8_000L)

        val first = watch.processPoll(CameraDevice("did1", "门口"), listOf(fresh, old, generic))
        assertEquals("f1", first?.event?.fileId)
        assertEquals("有人", first?.event?.typeText)
        assertNull(watch.processPoll(CameraDevice("did1", "门口"), listOf(fresh, generic)))
        // 同 DID 不影响其他 DID；不同 DID 独立去重
        assertNotNull(watch.processPoll(CameraDevice("did2", "门口2"), listOf(fresh)))
    }

    @Test
    fun watchAppliesTypeWhitelistAndBaseline() {
        val now = 2_000_000L
        val watch = CameraEventWatch(nowProvider = { now })
        val bell = CameraCloudEvent(fileId = "b1", eventType = "Doorbell", createTimeMs = now - 1000L)
        val person = CameraCloudEvent(fileId = "p1", eventType = "PeopleMotion", createTimeMs = now - 2000L)
        val hit = watch.processPoll(CameraDevice("did1", "门口"), listOf(bell, person), setOf("门铃"))
        assertEquals("门铃", hit?.event?.typeText)
        assertNull(watch.processPoll(CameraDevice("did1", "门口"), listOf(person), setOf("门铃")))

        watch.seedBaseline("did2", listOf(person))
        assertNull(watch.processPoll(CameraDevice("did2", "门口2"), listOf(person), emptySet()))
    }

    @Test
    fun alertEngineEnforcesCameraFilterAndCooldown() {
        var now = 5_000_000L
        val engine = AlertEngine(nowProvider = { now })
        val settings = AppSettings(cameraDids = setOf("door"), cooldownSeconds = 10)
        val c1 = AlertCandidate(CameraDevice("door", "门口"), CameraCloudEvent(eventType = "PeopleMotion", createTimeMs = now))
        val c2 = AlertCandidate(CameraDevice("garden", "院子"), CameraCloudEvent(eventType = "PeopleMotion", createTimeMs = now))
        assertTrue(engine.shouldPopup(c1, settings))
        assertFalse(engine.shouldPopup(c1, settings))
        assertFalse(engine.shouldPopup(c2, settings))
        now += 11_000L
        assertTrue(engine.shouldPopup(c1, settings))
    }

    @Test
    fun streamUrlResolution() {
        val s = AppSettings(go2rtcBaseUrl = "http://192.168.1.10:1984/")
        assertEquals("http://192.168.1.10:1984/api/stream.mp4?src=abc123", s.resolveStreamUrl("abc123"))
        assertEquals("", AppSettings().resolveStreamUrl("abc123").orEmpty())
    }

    @Test
    fun overlayGeometryIsConsistentAcross75Inch4kAnd1080p() {
        val hd = OverlayGeometry.compute(1920, 1080, compact = true)
        val uhd = OverlayGeometry.compute(3840, 2160, compact = true)
        assertEquals(54, hd.marginPx)
        assertEquals(108, uhd.marginPx)
        assertEquals(hd.x, hd.y)
        assertEquals(uhd.x, uhd.y)
        assertEquals(0.26, hd.cardWidthPx / 1920.0, 0.01)
        assertEquals(0.26, uhd.cardWidthPx / 3840.0, 0.01)
        assertEquals(hd.cardWidthPx / 1920.0, uhd.cardWidthPx / 3840.0, 0.001)
        assertEquals(hd.cardHeightPx / 1080.0, uhd.cardHeightPx / 2160.0, 0.002)
        assertEquals(2.0f, uhd.scale, 0.001f)
        assertTrue(uhd.cardHeightPx < 2160 - uhd.marginPx * 2)
    }

    @Test
    fun overlayVideoKeeps16by9AndStandardIsLargerThanCompact() {
        for (screen in listOf(1920 to 1080, 3840 to 2160, 2560 to 1440)) {
            val compact = OverlayGeometry.compute(screen.first, screen.second, compact = true)
            val standard = OverlayGeometry.compute(screen.first, screen.second, compact = false)
            val pad = (12f * compact.scale).roundToInt()
            val inner = compact.cardWidthPx - pad * 2
            assertEquals(inner * 9f / 16f, compact.videoHeightPx.toFloat(), 1.0f)
            assertTrue(standard.cardWidthPx > compact.cardWidthPx)
            assertTrue(compact.cardHeightPx < screen.second / 2)
            assertTrue(compact.cardWidthPx + compact.x < screen.first)
        }
    }

    @Test
    fun cameraFilterIncludesDoorLockCatEye() {
        assertTrue(MijiaApi.isSupportedCameraModel("xiaomi.lock.b04", "小米智能门锁 2 猫眼版", "", ""))
        assertTrue(MijiaApi.isSupportedCameraModel("chuangmi.camera.079ac1", "小米智能摄像机 4 4K", "", ""))
        assertTrue(MijiaApi.isSupportedCameraModel("loock.lock.t3pmax", "小米智能门锁 2 人脸识别版", "", ""))
        assertFalse(MijiaApi.isSupportedCameraModel("xiaomi.lock.fudan", "普通指纹门锁", "", ""))
        assertFalse(MijiaApi.isSupportedCameraModel("mxiang.camera.mwc10", "室内机基站", "camera", ""))
    }

    @Test
    fun aesCbcDecryptThumbnailRoundTrip() {
        val keyBytes = "0123456789abcdef".toByteArray(Charsets.UTF_8)
        val keyB64 = Base64.getEncoder().encodeToString(keyBytes)
        val iv = ByteArray(16) { (it * 3 + 1).toByte() }
        val jpegPrefix = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte())
        val sample = jpegPrefix + ByteArray(997) { (it % 251).toByte() } + byteArrayOf(0xFF.toByte(), 0xD9.toByte())

        val enc = javax.crypto.Cipher.getInstance("AES/CBC/PKCS5Padding")
        enc.init(javax.crypto.Cipher.ENCRYPT_MODE, javax.crypto.spec.SecretKeySpec(keyBytes, "AES"), javax.crypto.spec.IvParameterSpec(iv))
        val cipherBytes = enc.doFinal(sample)
        assertFalse(cipherBytes.contentEquals(sample))

        val plain = MijiaCrypto.aesCbcDecrypt(cipherBytes, keyB64, iv)
        assertNotNull(plain)
        assertTrue(sample.contentEquals(plain!!))
    }

    @Test
    fun portraitSnapshotGeometryFillsCardWithoutBlackBars() {
        // 门锁实拍 480x800，宽高比 0.6
        val ratio = 480f / 800f
        for (screen in listOf(1920 to 1080, 3840 to 2160)) {
            val std = OverlayGeometry.compute(screen.first, screen.second, compact = false, contentAspectRatio = ratio)
            val cmp = OverlayGeometry.compute(screen.first, screen.second, compact = true, contentAspectRatio = ratio)
            val pad = (12f * std.scale).roundToInt()
            assertTrue(std.isPortrait)
            // 画面内宽与按图片比例换算的宽度一致（误差 <= 1px，几乎零黑边）
            val innerW = std.cardWidthPx - pad * 2
            assertEquals(std.videoHeightPx * ratio, innerW.toFloat(), 1.5f)
            // 大尺寸比紧凑明显更高、更宽，且不会超出屏幕底部
            assertTrue(std.videoHeightPx > cmp.videoHeightPx)
            assertTrue(std.cardWidthPx > cmp.cardWidthPx)
            assertTrue(std.cardHeightPx < screen.second - std.marginPx * 2)
            assertEquals(std.videoHeightPx / screen.second.toFloat(), 0.50f, 0.01f)
        }
    }
}
