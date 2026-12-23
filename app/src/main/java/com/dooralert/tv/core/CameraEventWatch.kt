// Copyright (C) 2026 DoorAlertTV contributors
// SPDX-License-Identifier: GPL-3.0-only
// 设计参考：Feiyudevs/MiHomeHub Services/CameraEventWatch.cs, CameraCloudClient.cs

package com.dooralert.tv.core

data class CameraDevice(
    val did: String,
    val name: String = "",
    val model: String = "",
    val localIp: String = ""
)

data class CameraCloudEvent(
    val fileId: String = "",
    val imgStoreId: String = "",
    val eventType: String = "",
    val createTimeMs: Long = 0L,
    val isAlarm: Boolean = true,
    val durationSeconds: Double = 0.0
) {
    val typeText: String get() = EventTypeMapper.map(eventType, isAlarm)
    val dedupeKey: String get() = fileId.ifEmpty { "$createTimeMs:$eventType" }
}

data class AlertCandidate(
    val device: CameraDevice,
    val event: CameraCloudEvent
)

/**
 * 云端看家事件轮询的去重与筛选器（纯逻辑，便于 JVM 单测）。
 *
 * 与 MiHomeHub 一致的设计：
 * - 回看窗口默认 90 秒，且不窄于 pollSeconds × 3，兼容云端上报延迟；
 * - 按 did → (fileId | createTimeMs:eventType) 去重，去重表保留 600 秒；
 * - 首拍不吞掉新鲜事件（避免「刚启动就漏掉门口有人」），靠回看窗口 + 去重避免历史事件刷屏；
 * - 只认已知告警类型，支持用户按类型白名单过滤；一拍只返回最新一条。
 */
class CameraEventWatch(
    val pollSeconds: Int = 5,
    val lookbackSeconds: Int = 90,
    private val seenKeepSeconds: Long = 600,
    private val nowProvider: () -> Long = { System.currentTimeMillis() }
) {
    init {
        require(pollSeconds >= 1)
    }

    private val effectiveLookback = maxOf(lookbackSeconds, pollSeconds * 3, 90)
    private val seen = HashMap<String, MutableMap<String, Long>>()

    /** 返回本拍最值得弹窗的新事件；没有则返回 null。 */
    fun processPoll(
        device: CameraDevice,
        events: List<CameraCloudEvent>,
        allowedTypes: Set<String> = emptySet()
    ): AlertCandidate? {
        val did = device.did
        val now = nowProvider()
        val bucket = seen.getOrPut(did) { HashMap() }
        var newest: CameraCloudEvent? = null

        for (ev in events) {
            val key = ev.dedupeKey
            if (bucket.containsKey(key)) continue
            bucket[key] = ev.createTimeMs

            if (ev.createTimeMs < now - effectiveLookback * 1000L) continue
            if (ev.createTimeMs > now + 60_000L) continue
            if (!isTypeAllowed(ev.typeText, allowedTypes)) continue
            val cur = newest
            if (cur == null || ev.createTimeMs > cur.createTimeMs) newest = ev
        }

        val cutoff = now - seenKeepSeconds * 1000L
        for (b in seen.values) {
            val expired = b.filterValues { it < cutoff }.keys.toList()
            expired.forEach { b.remove(it) }
        }
        return newest?.let { AlertCandidate(device, it) }
    }

    /** 按 did 预建基线（例如切换账号/重新登录时不把历史事件弹一遍）。 */
    fun seedBaseline(did: String, events: List<CameraCloudEvent>) {
        val bucket = seen.getOrPut(did) { HashMap() }
        for (ev in events) bucket[ev.dedupeKey] = ev.createTimeMs
    }

    fun clear() = seen.clear()

    companion object {
        fun isTypeAllowed(typeText: String, allowedTypes: Set<String>): Boolean {
            if (typeText !in EventTypeMapper.KNOWN_ALERT_TYPES) return false
            if (allowedTypes.isEmpty()) return true
            return typeText in allowedTypes
        }
    }
}
