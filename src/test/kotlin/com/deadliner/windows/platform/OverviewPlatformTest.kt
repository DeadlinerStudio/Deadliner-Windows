package com.deadliner.windows.platform

import java.util.TimeZone
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** 05 用到的平台端口：凭据的内存替身与命名（C5）、时区轮询（gaps §2.1-1）。Windows 凭据管理器只能在 Windows 上验证。 */
class OverviewPlatformTest {
    @Test
    fun inMemoryCredentialsRoundTrip() {
        val store: CredentialStore = InMemoryCredentialStore()
        assertNull(store.read("svc", "api@https://a.test"))
        assertTrue(store.write("svc", "api@https://a.test", "secret"))
        assertEquals("secret", store.read("svc", "api@https://a.test"))
        assertNull(store.read("svc", "api@https://b.test"))
        assertTrue(store.delete("svc", "api@https://a.test"))
        assertTrue(store.delete("svc", "api@https://a.test"), "没有这一项也算成功")
        assertNull(store.read("svc", "api@https://a.test"))
        assertEquals("com.deadliner.windows.monthly-ai/api@https://a.test", CredentialStore.target("com.deadliner.windows.monthly-ai", "api@https://a.test"))
        assertFalse(CredentialStore.platformDefault() is WindowsCredentialStore && !isWindows)
    }

    @Test
    fun explicitTimeZoneIsNeverPolled() {
        // Gradle 测试以 -Duser.timezone=GMT+01:00 启动。
        assertTrue(TimeZoneWatch.explicitFromLaunch())
        val before = TimeZone.getDefault().id
        val watch = TimeZoneWatch()
        assertFalse(watch.poll())
        assertEquals(before, TimeZone.getDefault().id)
        assertEquals("GMT+01:00", System.getProperty("user.timezone"))
    }
}
