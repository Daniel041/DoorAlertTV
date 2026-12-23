// Copyright (C) 2026 DoorAlertTV contributors
// SPDX-License-Identifier: GPL-3.0-only
// 设计参考：Feiyudevs/MiHomeHub CameraCloudEvent.TypeText / CameraEventWatch.KnownAlertTypes

package com.dooralert.tv.core

/** 云端原始事件类型 → 中文标签；按「具体 → 笼统」匹配，避免把「有人」误判为「画面变化」。 */
object EventTypeMapper {

    val KNOWN_ALERT_TYPES: Set<String> = setOf(
        "有人", "画面变化", "门铃", "人脸", "访客", "哭声", "宠物", "车辆", "包裹",
        "逗留", "经过", "跌倒", "区域入侵", "开锁", "上锁", "报警", "声音"
    )

    /** 门口场景默认关注的类型；用户可在设置里调整。 */
    val DEFAULT_ALERT_TYPES: Set<String> = setOf(
        "有人", "画面变化", "门铃", "人脸", "访客", "包裹", "逗留", "区域入侵", "报警"
    )

    private val RULES: List<Pair<List<String>, String>> = listOf(
        listOf("PeopleMotion", "People", "Person", "Human", "Body") to "有人",
        listOf("BabyCry", "Baby", "Cry") to "哭声",
        listOf("PetMotion", "Pet", "Cat", "Dog") to "宠物",
        listOf("CarMotion", "Vehicle", "Car") to "车辆",
        listOf("Package", "Express", "Delivery") to "包裹",
        listOf("Face") to "人脸",
        listOf("Doorbell", "DoorBell", "Ring", "Bell") to "门铃",
        listOf("Visitor", "Visit") to "访客",
        listOf("Stay", "Loiter", "Wander") to "逗留",
        listOf("Pass") to "经过",
        listOf("Fall", "FallDown") to "跌倒",
        listOf("Intrusion", "Intrude", "AreaIntrusion") to "区域入侵",
        listOf("Unlock") to "开锁",
        listOf("Lock") to "上锁",
        listOf("Alarm") to "报警",
        listOf("Sound", "Audio", "Voice", "Noise") to "声音",
        listOf("ObjectMotion", "Motion", "Move", "Movement") to "画面变化"
    )

    fun map(rawEventType: String?, isAlarm: Boolean = true): String {
        val raw = rawEventType?.trim().orEmpty()
        if (raw.isEmpty()) return fallback(isAlarm)
        val tokens = raw.split(':', '|', '/', ';', ',').map { it.trim() }.filter { it.isNotEmpty() }
        // 个别机型云端已下发中文文案
        tokens.firstOrNull { token -> token.any { it.code > 0x2E7F } }?.let { return it }
        for ((keys, label) in RULES) {
            if (tokens.any { token -> keys.any { token.contains(it, ignoreCase = true) } }) return label
        }
        return fallback(isAlarm)
    }

    private fun fallback(isAlarm: Boolean) = if (isAlarm) "报警事件" else "事件"
}
