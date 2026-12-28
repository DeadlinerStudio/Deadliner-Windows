package com.deadliner.windows.sync

import com.deadliner.sync.transport.SyncTransportPreconditionFailedException
import com.deadliner.sync.webdav.WebDavCredentials
import com.deadliner.sync.webdav.WebDavTransportConfiguration
import com.deadliner.windows.TestDirs
import com.deadliner.windows.core.SettingsStore
import com.deadliner.windows.i18n.AppLanguage
import com.deadliner.windows.i18n.Strings
import com.deadliner.windows.platform.InMemoryCredentialStore
import kotlinx.coroutines.runBlocking
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** 同步设置的检查与存取（Mac `Sync/SyncSettings.swift:5-96`），以及拒绝联网的默认端口（gaps C4）。 */
class SyncSettingsTest {
    private val file = TestDirs.newTempDir("sync-settings").resolve(SettingsStore.FILE_NAME)
    private val previousLanguage = Strings.language

    @BeforeTest
    fun setUp() {
        Strings.language = AppLanguage.ZH_HANS
    }

    @AfterTest
    fun tearDown() {
        Strings.language = previousLanguage
    }

    @Test
    fun normalizesTheAddress() {
        assertEquals("https://dav.example.com/dav/", SyncSettings(" https://dav.example.com/dav\n").normalizedURL)
        assertEquals("https://dav.example.com/dav/", SyncSettings("https://dav.example.com/dav/").normalizedURL)
        assertEquals("https://dav.example.com/dav/Deadliner/kmp-changelog-v1.json", SyncSettings("https://dav.example.com/dav").remoteFileURL)
    }

    @Test
    fun validatesInOrder() {
        fun error(url: String, user: String = "u") = SyncSettings(url, user).validationError
        assertEquals("请填写服务器地址", error("  \n", ""))
        listOf("dav.example.com", "ftp://dav.example.com", "https://", "https:///dav", "file:///etc").forEach {
            assertEquals("服务器地址需要以 https:// 开头", error(it, ""), it)
        }
        assertEquals("请填写用户名", error("https://dav.example.com", "  "))
        listOf("https://dav.example.com", "http://127.0.0.1:8080/dav", "HTTPS://dav.example.com/", "https://dav.example.com/我的 文件/").forEach {
            assertNull(error(it), it)
        }
        assertTrue(SyncSettings(" HTTPS://a.example").usesHTTPS)
        assertFalse(SyncSettings("http://a.example").usesHTTPS)
    }

    @Test
    fun transportFailuresKeepTheExpectedUserFacingReason() {
        val denied = "Sync transport HTTP 401: GET Deadliner/kmp-changelog-v1.json"
        assertEquals("用户名或应用密码不正确（$denied）", SyncErrors.friendly(denied))
        assertFalse(SyncErrors.isTransient(denied))
        assertEquals("云端数据刚被其他设备更新，稍后会自动重试", SyncErrors.friendly(SyncTransportPreconditionFailedException().message))
        assertEquals("连接超时，请检查网络", SyncErrors.friendly(TransientNetworkException("read timed out").message))
    }

    @Test
    fun savesFourKeysAtOnceAndKeepsUnknownIntervals() {
        val settings = SettingsStore(file)
        assertEquals(SyncSettings(), SyncSettings.load(settings))
        assertEquals(15, SyncSettings().backgroundInterval)
        val saved = SyncSettings("https://dav.example.com", "user", enabled = true, backgroundInterval = 7)
        val revision = settings.revision.value
        saved.save(settings)
        assertEquals(revision + 1, settings.revision.value)
        assertEquals(saved, SyncSettings.load(SettingsStore(file)))
        assertEquals(listOf(0, 15, 30, 60, 180, 360, 720, 1440), SyncSettings.INTERVAL_OPTIONS.map { it.first })
    }

    /** 密码只进凭据存储；换了用户名或地址就是另一条。 */
    @Test
    fun passwordsLiveOnlyInTheCredentialStore() {
        val settings = SettingsStore(file)
        val credentials = InMemoryCredentialStore()
        val form = SyncSettings("https://dav.example.com", "user", enabled = true)
        form.save(settings)
        assertTrue(SyncCredentials.setPassword(credentials, form, "test-app-password"))
        assertEquals("user@https://dav.example.com/", SyncCredentials.account(form))
        assertEquals("test-app-password", SyncCredentials.password(credentials, form.copy(serverURL = "https://dav.example.com/")))
        assertNull(SyncCredentials.password(credentials, form.copy(username = "other")))
        assertFalse(Files.readString(file).contains("test-app-password"))
    }

    @Test
    fun refusingPortsThrowInsteadOfConnecting() {
        val ports = SyncPorts.refusing()
        assertFailsWith<IllegalStateException> {
            runBlocking { ports.http.send("GET", "http://127.0.0.1:9/", BasicAuth("u", "p"), emptyMap(), null, 1000) }
        }
        assertFailsWith<IllegalStateException> {
            ports.transport(WebDavTransportConfiguration("http://127.0.0.1:9/", WebDavCredentials("u", "p"), 1000))
        }
    }
}
