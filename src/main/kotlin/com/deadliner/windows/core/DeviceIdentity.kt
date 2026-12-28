package com.deadliner.windows.core

import java.util.UUID

/**
 * 本机设备 ID（A5，2026-12-08 决定）：`windows-<小写 UUID>`，第一次启动生成并写进 settings.json，之后不再改。
 * key 与 Mac 的 UserDefaults 相同。Core 不解析前缀，只按字符串比较。
 */
object DeviceIdentity {
    const val KEY = "deadliner.deviceId"
    const val PREFIX = "windows-"

    fun current(settings: SettingsStore): String {
        settings.string(KEY)?.takeIf { it.isNotEmpty() }?.let { return it }
        val created = PREFIX + UUID.randomUUID().toString().lowercase()
        settings.putString(KEY, created)
        return created
    }
}
