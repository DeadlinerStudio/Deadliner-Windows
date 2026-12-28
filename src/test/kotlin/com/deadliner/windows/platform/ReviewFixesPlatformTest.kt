package com.deadliner.windows.platform

import com.deadliner.windows.ai.AiServiceSettings
import com.deadliner.windows.ai.JdkProbeTransport
import java.net.ProxySelector
import java.util.TimeZone
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertSame
import kotlin.test.assertTrue

/** 05 数据层审查修复的平台部分：时区轮询（gaps §2.1-1）、系统代理、地址校验。 */
class ReviewFixesPlatformTest {
    /**
     * 没有显式 `-Duser.timezone` 时，系统时区变了 poll 返回 true。测试 JVM 是显式的 GMT+01:00，这里先把默认时区和属性
     * 改成一个操作系统不会报告的 id（`GMT+01:00` 这种偏移写法），poll 之后重新向系统要，id 一定不同；结束时恢复。
     */
    @Test
    fun pollNoticesASystemTimeZoneChange() {
        val savedZone = TimeZone.getDefault()
        val savedProperty = System.getProperty("user.timezone")
        try {
            TimeZone.setDefault(TimeZone.getTimeZone("GMT-11:00"))
            System.setProperty("user.timezone", "GMT-11:00")
            val watch = TimeZoneWatch(explicit = false)
            assertTrue(watch.poll(), "从系统重新读到的时区与之前不同")
            val system = TimeZone.getDefault().id
            assertNotEquals("GMT-11:00", system)
            assertEquals(system, System.getProperty("user.timezone"), "重新初始化时按系统写回属性")
            assertFalse(watch.poll(), "没有变化时不再报告")
        } finally {
            TimeZone.setDefault(savedZone)
            if (savedProperty != null) System.setProperty("user.timezone", savedProperty) else System.clearProperty("user.timezone")
        }
    }

    @Test
    fun systemProxiesAreEnabledUnlessSetExplicitly() {
        val saved = System.getProperty(SystemProxy.PROPERTY)
        try {
            System.clearProperty(SystemProxy.PROPERTY)
            assertTrue(SystemProxy.enable())
            assertEquals("true", System.getProperty(SystemProxy.PROPERTY))
            System.setProperty(SystemProxy.PROPERTY, "false")
            assertFalse(SystemProxy.enable(), "启动参数显式关掉时不覆盖")
        } finally {
            if (saved != null) System.setProperty(SystemProxy.PROPERTY, saved) else System.clearProperty(SystemProxy.PROPERTY)
        }
        assertSame(ProxySelector.getDefault(), JdkProbeTransport.build().proxy().orElse(null), "连接测试显式用系统的代理选择器")
    }

    /** Swift `URL(string:)` 接受 IDN 主机名；scheme 区分大小写（MonthlyInsightStore.swift:91）。 */
    @Test
    fun httpsCheckHandlesIdnAndSchemeCase() {
        assertTrue(AiServiceSettings.isHttpsUrl("https://例子.com/v1"))
        assertTrue(AiServiceSettings.isHttpsUrl("https://my_host.example/v1"))
        assertFalse(AiServiceSettings.isHttpsUrl("HTTPS://a.com"))
        assertFalse(AiServiceSettings.isHttpsUrl("https:///v1"))
    }
}
