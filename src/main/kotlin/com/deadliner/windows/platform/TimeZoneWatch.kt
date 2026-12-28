package com.deadliner.windows.platform

import java.util.TimeZone

/**
 * 系统时区变化的检测（gaps §2.1-1；Mac 由 `NSSystemTimeZoneDidChange` 触发，Windows 改为每分钟轮询，最多晚 60 秒）。
 *
 * JVM 第一次取默认时区时会把结果写进系统属性 `user.timezone`，之后 `TimeZone.setDefault(null)` 再取得到的还是这个属性，
 * 所以每次还要 `System.clearProperty("user.timezone")` 才会重新向系统要（Zulu 21 实测，`gapsprobe/Tz.java`）。
 * 启动参数显式给了 `-Duser.timezone`（Gradle 测试固定 `GMT+01:00`）时 [explicit] 为 true，[poll] 什么都不做。
 */
class TimeZoneWatch(private val explicit: Boolean = explicitFromLaunch()) {
    private var last: String = TimeZone.getDefault().id

    /**
     * 重新读取系统时区；与上次不同时返回 true（调用方刷新）。在 EDT 上每分钟调用一次。
     *
     * **顺序不能换**：先清属性、再 `setDefault(null)`。db 线程随时在取默认时区（`ZoneId.systemDefault()`、Core 的
     * `TimeZone.currentSystemDefault()`）。若反过来先 `setDefault(null)`，在清属性之前插进来的读取会按仍是旧值的
     * `user.timezone` 重新初始化并缓存旧时区，这一分钟的变化就漏掉了。按现在的顺序，清属性时缓存还在（并发读取拿到旧的缓存值，
     * 不重新初始化），`setDefault(null)` 之后任何一次重新初始化都去问操作系统。B8 在 Windows 上验证时照这个顺序。
     */
    fun poll(): Boolean {
        if (explicit) return false
        System.clearProperty("user.timezone")
        TimeZone.setDefault(null)
        val id = TimeZone.getDefault().id
        if (id == last) return false
        last = id
        return true
    }

    companion object {
        /**
         * 启动参数里有没有 `-Duser.timezone=`。经反射取 `RuntimeMXBean.inputArguments`：打包的运行时没有 `java.management` 模块
         * （`build.gradle.kts` 的 jlink 模块表），取不到时按「没有」处理——打包的应用不会带这个参数。
         */
        fun explicitFromLaunch(): Boolean = try {
            val factory = Class.forName("java.lang.management.ManagementFactory")
            val bean = factory.getMethod("getRuntimeMXBean").invoke(null)
            val args = Class.forName("java.lang.management.RuntimeMXBean").getMethod("getInputArguments").invoke(bean) as List<*>
            args.any { (it as? String)?.startsWith("-Duser.timezone=") == true }
        } catch (e: Throwable) {
            false
        }
    }
}
