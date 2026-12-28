package com.deadliner.windows.cli

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import com.deadliner.windows.app.CliTasksContent
import com.deadliner.windows.i18n.AppLanguage
import com.deadliner.windows.i18n.Strings
import com.deadliner.windows.i18n.tr
import com.deadliner.windows.theme.AppearancePrefs
import com.deadliner.windows.theme.DeadlinerTheme
import kotlinx.coroutines.runBlocking
import kotlin.test.*

class CliTasksTest {
    @Test
    fun instructionsRequireACompatibleServiceInsteadOfAnUnavailableCommand() {
        val key = "在终端运行 deadliner serve，粘贴连接码以查看 CLI 任务。"
        for (language in AppLanguage.entries) {
            val text = Strings.template(key, language)
            assertFalse("deadliner serve" in text)
            assertTrue((if (language.isEnglish) "connection code" else "连接码") in text)
        }
    }

    private val token = "ab".repeat(32)
    private val snapshot = """{"version":1,"items":[{"uid":"one","title":"Read","note":"Friday review","state":"active"},{"uid":"two","title":"Send","note":"","state":"newState","dueAt":"2026-03-19"}]}"""

    @Test
    fun codeIsRestrictedToALocalPortAndLowercaseToken() {
        val connection = assertNotNull(CliConnection.parse("  000443.$token  "))
        for (port in listOf("0", "65536", "127.0.0.1", "localhost:80", "-1", "999999999999999")) {
            assertNull(CliConnection.parse("$port.$token"))
        }
        for (bad in listOf(token.uppercase(), token.dropLast(1), "$token/extra")) assertNull(CliConnection.parse("80.$bad"))
        val request = connection.request("rev-A")
        assertEquals("http://127.0.0.1:443/v1/tasks", request.uri().toString())
        assertEquals("GET", request.method())
        assertEquals("rev-A", request.headers().firstValue("If-None-Match").get())
        assertEquals("Bearer $token", request.headers().firstValue("Authorization").get())
        assertFalse(connection.toString().contains(token))
        assertFalse(connection.request(null).headers().firstValue("If-None-Match").isPresent)
    }

    @Test
    fun pollsConditionallyAndKeepsLastSnapshotDuringAnOutage() = runBlocking {
        val state = CliTasksState()
        state.code = "11001.$token"
        state.connect()
        assertEquals("", state.code)
        val selected = assertNotNull(state.connection)
        val revisions = mutableListOf<String?>()
        state.observe(selected, CliTransport { _, revision ->
            revisions += revision
            when (revisions.size) {
                1 -> CliReply(200, snapshot, "one")
                2 -> CliReply(304, "")
                3 -> CliReply(503, "")
                4 -> {
                    assertEquals(2, state.rows.size)
                    assertEquals(tr("服务暂不可用，正在重试。列表保留上次读取的内容。"), state.status)
                    CliReply(200, "invalid", "ignored")
                }
                5 -> CliReply(401, "")
                else -> error("polled after rejected credentials")
            }
        }, intervalMillis = 0)
        assertEquals(listOf(null, "one", "one", "one", "one"), revisions)
        assertEquals(tr("连接码已失效，请断开并使用终端的新连接码。"), state.status)
        state.search = "FRIDAY"
        assertEquals(listOf("one"), state.filtered.map { it.uid })
        state.search = "send"
        assertEquals("newState", state.filtered.single().statusText)
        state.disconnect()
        assertNull(state.connection)
        assertTrue(state.rows.isEmpty())
        assertEquals("", state.search)
    }

    @Test
    fun searchMatchesUnicodeInBothTitleAndNoteWithoutTrimmingTheQuery() = runBlocking {
        val state = CliTasksState()
        state.code = "11001.$token"
        state.connect()
        val selected = assertNotNull(state.connection)
        val data = snapshot.replace("Friday review", "Mu\u0308nchen").replace("Send", "Straße")
        state.observe(selected, CliTransport { _, revision ->
            if (revision == null) CliReply(200, data, "one") else CliReply(401, "")
        }, intervalMillis = 0)
        state.search = "MÜNCHEN"
        assertEquals("one", state.filtered.single().uid)
        state.search = "STRASSE"
        assertEquals("two", state.filtered.single().uid)
        state.search = " STRASSE "
        assertTrue(state.filtered.isEmpty())
    }

    @Test
    fun versionMismatchStopsPollingAndADisconnectedResponseIsIgnored() = runBlocking {
        val state = CliTasksState()
        state.code = "incorrect"
        state.connect()
        assertNull(state.connection)
        assertEquals(tr("连接码格式有误，请完整复制终端显示的连接码。"), state.status)
        state.code = "65535.$token"
        state.connect()
        val selected = assertNotNull(state.connection)
        state.observe(selected, CliTransport { _, _ -> CliReply(200, """{"version":2,"items":[]}""") }, 0)
        assertEquals(tr("服务协议不兼容，请断开后更新客户端。"), state.status)
        state.observe(selected, CliTransport { _, _ ->
            state.disconnect()
            CliReply(200, snapshot)
        }, 0)
        assertTrue(state.rows.isEmpty())
        assertEquals("", state.status)
    }

    @OptIn(ExperimentalTestApi::class)
    @Test
    fun connectedCliUsesTheSelectedLanguageForDueDates() {
        val previous = Strings.language
        try {
            for ((language, expected) in listOf(AppLanguage.EN to "Due", AppLanguage.ZH_HANS to "截止")) {
                Strings.language = language
                runDesktopComposeUiTest(460, 260) {
                    val state = CliTasksState().apply { code = "15000.$token"; connect() }
                    val transport = CliTransport { _, _ -> CliReply(200, snapshot, "synthetic") }
                    setContent { DeadlinerTheme(AppearancePrefs()) { CliTasksContent(state, transport) } }
                    waitUntil { state.rows.size == 2 }
                    onNodeWithText("$expected  2026-03-19").assertExists()
                }
            }
        } finally { Strings.language = previous }
    }

    @OptIn(ExperimentalTestApi::class)
    @Test
    fun windowConnectsFiltersTheReadOnlyListAndDisconnects() = runDesktopComposeUiTest(620, 440) {
        val state = CliTasksState()
        val transport = CliTransport { _, _ -> CliReply(200, snapshot, "synthetic") }
        setContent { DeadlinerTheme(AppearancePrefs()) { CliTasksContent(state, transport) } }
        onNodeWithContentDescription(tr("连接码")).performTextInput("15000.$token")
        onNodeWithText(tr("连接")).performClick()
        waitUntil { state.rows.size == 2 }
        onNodeWithText("Read").assertExists()
        onNodeWithText("Send").assertExists()
        onNode(hasSetTextAction()).performTextInput("FRIDAY")
        onNodeWithText("Read").assertExists()
        onNodeWithText("Send").assertDoesNotExist()
        onNodeWithText(tr("断开")).performClick()
        onNodeWithContentDescription(tr("连接码")).assertExists()
        assertTrue(state.rows.isEmpty())
        assertTrue(state.code.isEmpty())
    }
}
