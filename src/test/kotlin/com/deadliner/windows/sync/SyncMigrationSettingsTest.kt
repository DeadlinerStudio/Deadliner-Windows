package com.deadliner.windows.sync

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import androidx.compose.ui.unit.dp
import com.deadliner.windows.FakeFileDialogs
import com.deadliner.windows.ReferenceShots
import com.deadliner.windows.TestAppModels
import com.deadliner.windows.TestCore
import com.deadliner.windows.app.SettingsCategory
import com.deadliner.windows.app.SettingsWindowBody
import com.deadliner.windows.app.SyncStatus
import com.deadliner.windows.core.SettingsStore
import com.deadliner.windows.i18n.AppLanguage
import com.deadliner.windows.i18n.Strings
import com.deadliner.windows.stores.TaskCommands
import com.deadliner.windows.stores.TaskDraft
import com.deadliner.windows.theme.AppearancePrefs
import com.deadliner.windows.theme.DeadlinerTheme
import com.deadliner.windows.ui.components.ModalLayer
import com.deadliner.windows.ui.components.SheetHostState
import com.deadliner.windows.ui.settings.SettingsPage
import java.nio.file.Files
import java.time.Instant
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.runBlocking
import kotlin.test.*

@OptIn(ExperimentalTestApi::class)
class SyncMigrationSettingsTest {
    private val core = TestCore.open()
    private val settings = SettingsStore(core.databasePath.resolveSibling(SettingsStore.FILE_NAME))
    private val form = SyncSettings("https://dav.example.com/dav/", "user@example.com")
    private val dialogs = FakeFileDialogs()
    private val preflightUrls = CopyOnWriteArrayList<String>()
    private val ports = SyncPorts(
        transport = SyncPorts.refusing().transport,
        http = object : WebDavHttp {
            override suspend fun send(method: String, url: String, auth: BasicAuth, headers: Map<String, String>, body: ByteArray?, timeoutMillis: Long): WebDavHttp.Response {
                assertEquals("GET", method)
                preflightUrls.add(url)
                return WebDavHttp.Response(404)
            }
        },
    )
    private val model = run {
        form.save(settings)
        TestAppModels.create(settings, core, fileDialogs = dialogs, syncPorts = ports)
    }

    @AfterTest fun close() { model.close(); core.close() }

    @Test fun bothFormsRenderInEachLocaleAndTheme() {
        for (category in listOf(SettingsCategory.SYNC, SettingsCategory.BACKUP)) {
            settings.putString(SettingsCategory.STORAGE_KEY, category.storageValue)
            ReferenceShots.renderAll("settings-${category.storageValue}", 820, 720) { SettingsWindowBody(model) }
        }
    }

    @Test fun serverFormSavesWithoutSendingWhenDisabled() {
        val previous = Strings.language
        settings.putString(SettingsCategory.STORAGE_KEY, SettingsCategory.SYNC.storageValue)
        Strings.language = AppLanguage.ZH_HANS
        try {
            runDesktopComposeUiTest {
                setContent { DeadlinerTheme(AppearancePrefs()) { SettingsWindowBody(model) } }
                onNodeWithText("检测服务器").assertIsNotEnabled()
                onNodeWithText("第三方应用密码", useUnmergedTree = true).assertExists()
                onNodeWithContentDescription("应用密码").performTextInput("fake-for-test")
                onNodeWithText("检测服务器").assertIsEnabled()
                onNodeWithText("保存").performClick()
                waitUntil(timeoutMillis = 4_000) { model.sync.hasPassword }
                onNodeWithText("已保存，同步已关闭").assertExists()
                onNodeWithText("已保存在 Windows 凭据管理器（留空则不修改）", useUnmergedTree = true).assertExists()
                onNodeWithText("同步未启用").assertExists()
                onNodeWithText("立即同步").assertIsNotEnabled()
                assertTrue(preflightUrls.isEmpty())
                assertFalse(Files.readString(core.databasePath.resolveSibling(SettingsStore.FILE_NAME)).contains("fake-for-test"))
            }
        } finally {
            Strings.language = previous
        }
    }

    @Test fun serverFormValidatesBeforeCheckingForTheRemoteFileAndEscapeKeepsItMissing() {
        val previous = Strings.language
        Strings.language = AppLanguage.ZH_HANS
        try {
            runDesktopComposeUiTest(820, 720) {
                setContent { DeadlinerTheme(AppearancePrefs()) { SettingsWindowBody(model) } }
                val url = onNodeWithContentDescription("服务器地址")
                val user = onNodeWithContentDescription("用户名")
                val password = onNodeWithContentDescription("应用密码")
                val probe = onNodeWithText("检测服务器")
                val save = onNodeWithText("保存")
                fun saveWithError(message: String) {
                    probe.assertIsNotEnabled()
                    save.performClick()
                    waitUntil(timeoutMillis = 4_000) { onAllNodesWithText(message).fetchSemanticsNodes().isNotEmpty() }
                    assertTrue(preflightUrls.isEmpty())
                }
                onNodeWithContentDescription("启用同步").performClick()
                url.performTextClearance()
                user.performTextClearance()
                onNodeWithText("https://dav.jianguoyun.com/dav/", useUnmergedTree = true).assertExists()
                onNodeWithText("账号邮箱", useUnmergedTree = true).assertExists()
                saveWithError("请填写服务器地址")
                url.performTextReplacement("dav.example.test")
                probe.assertIsNotEnabled()
                url.performTextReplacement("ftp://dav.example.test")
                saveWithError("服务器地址需要以 https:// 开头")
                url.performTextReplacement("https://dav.example.test/folder")
                user.performTextReplacement("   ")
                saveWithError("请填写用户名")
                user.performTextReplacement("tester")
                saveWithError("请填写应用密码")
                password.performTextInput("synthetic-password")
                probe.assertIsEnabled()
                save.performClick()
                val title = "云端没有找到同步文件"
                waitUntil(timeoutMillis = 4_000) { onAllNodesWithText(title).fetchSemanticsNodes().isNotEmpty() }
                val remote = "https://dav.example.test/folder/Deadliner/kmp-changelog-v1.json"
                onNodeWithText(remote, substring = true).assertExists()
                onNodeWithText(title).performKeyInput { pressKey(Key.Enter) }
                onNodeWithText(title).assertExists()
                assertEquals(SyncStatus.AwaitingConfirmation, model.sync.status)
                onNodeWithText(title).performKeyInput { pressKey(Key.Escape) }
                onNodeWithText(title).assertDoesNotExist()
                onNodeWithContentDescription("启用同步").assertIsOff()
                onNodeWithText("同步已关闭，请确认服务器地址与手机一致").assertExists()
                assertEquals(SyncStatus.Disabled, model.sync.status)
                assertFalse(SyncSettings.load(settings).enabled)
                assertEquals(listOf(remote), preflightUrls.toList())
            }
        } finally { Strings.language = previous }
    }

    @Test fun changedConnectionFieldsInvalidateDisplayedAndInFlightProbeResults() {
        val previous = Strings.language
        Strings.language = AppLanguage.ZH_HANS
        settings.putString(SettingsCategory.STORAGE_KEY, SettingsCategory.SYNC.storageValue)
        val started = kotlinx.coroutines.CompletableDeferred<Unit>()
        val release = kotlinx.coroutines.CompletableDeferred<Unit>()
        val fake = object : WebDavHttp {
            override suspend fun send(method: String, url: String, auth: BasicAuth, headers: Map<String, String>, body: ByteArray?, timeoutMillis: Long): WebDavHttp.Response {
                assertEquals("PROPFIND", method)
                started.complete(Unit)
                release.await()
                return WebDavHttp.Response(401)
            }
        }
        val isolated = TestAppModels.create(settings, core, syncPorts = SyncPorts(SyncPorts.refusing().transport, fake))
        try {
            runDesktopComposeUiTest(820, 720) {
                setContent { DeadlinerTheme(AppearancePrefs()) { SettingsWindowBody(isolated) } }
                val password = onNodeWithContentDescription("应用密码")
                password.performTextInput("fixture")
                onNodeWithText("检测服务器").performClick()
                waitUntil(timeoutMillis = 4_000) { started.isCompleted }
                onNodeWithContentDescription("服务器地址").performTextReplacement("https://new.example.test/dav/")
                release.complete(Unit)
                waitUntil(timeoutMillis = 4_000) { onAllNodesWithText("检测中…").fetchSemanticsNodes().isEmpty() }
                onNodeWithText("检测结果").assertDoesNotExist()
                onNodeWithText("检测服务器").assertIsNotEnabled()
                password.performTextReplacement("fixture-at-new-address")
                onNodeWithText("检测服务器").performClick()
                waitUntil(timeoutMillis = 4_000) { onAllNodesWithText("检测结果").fetchSemanticsNodes().isNotEmpty() }
                onNodeWithText("用户名或应用密码不正确（HTTP 401）").assertExists()
                password.performTextReplacement("new-fixture")
                onNodeWithText("检测结果").assertDoesNotExist()
                onNodeWithContentDescription("用户名").performTextReplacement("other-user")
                onNodeWithText("检测服务器").assertIsNotEnabled()
            }
        } finally {
            release.complete(Unit)
            isolated.close()
            Strings.language = previous
        }
    }

    @Test fun theSameMissingFilePromptClosesInBothSettingsSurfaces() {
        val previous = Strings.language
        Strings.language = AppLanguage.ZH_HANS
        try {
            runDesktopComposeUiTest(1640, 720) {
                setContent {
                    DeadlinerTheme(AppearancePrefs()) {
                        Row {
                            Box(Modifier.width(820.dp).fillMaxHeight()) { SettingsWindowBody(model) }
                            ModalLayer(remember { SheetHostState() }, Modifier.width(820.dp).fillMaxHeight()) { SettingsPage(model) }
                        }
                    }
                }
                runBlocking { model.sync.save(form.copy(enabled = true), "fixture") }
                val titles = onAllNodesWithText("云端没有找到同步文件")
                waitUntil(timeoutMillis = 4_000) { titles.fetchSemanticsNodes().size == 2 }
                onAllNodesWithText("先检查地址")[1].performClick()
                titles.assertCountEquals(0)
                assertFalse(SyncSettings.load(settings).enabled)
                assertEquals(listOf(form.remoteFileURL), preflightUrls.toList())
            }
        } finally { Strings.language = previous }
    }

    @Test fun syncStatusShowsTheBackupAndEightNewestResultsAndPersistsTheInterval() {
        val previous = Strings.language
        Strings.language = AppLanguage.ZH_HANS
        try {
            runDesktopComposeUiTest(820, 1080) {
                setContent { DeadlinerTheme(AppearancePrefs()) { SettingsWindowBody(model) } }
                val picker = onNodeWithContentDescription("后台同步")
                picker.performClick()
                listOf("仅手动", "每 30 分钟", "每 1 小时", "每 3 小时", "每 6 小时", "每 12 小时", "每 24 小时").forEach {
                    onNodeWithText(it).assertExists()
                }
                onNodeWithText("每 6 小时").performClick()
                assertEquals(360, SyncSettings.load(SettingsStore(core.databasePath.resolveSibling(SettingsStore.FILE_NAME))).backgroundInterval)
                val now = Instant.parse("2026-12-11T13:08:00Z")
                for ((status, label) in listOf(SyncStatus.BackingUp to "正在备份云端数据…", SyncStatus.Syncing to "正在同步…")) {
                    runOnIdle { model.sync.status = status }
                    onNodeWithText(label).assertExists()
                    onNodeWithText("立即同步").assertIsNotEnabled()
                }
                val file = core.databasePath.resolveSibling("kmp-changelog-v1-2026-12-11T13-08-00Z.json")
                runOnIdle {
                    model.sync.status = SyncStatus.Succeeded(now)
                    model.sync.lastBackup = file
                    model.sync.log = listOf(
                        LogEntry(now, true, 0, null), LogEntry(now.minusSeconds(1), true, 2, null),
                        LogEntry(now.minusSeconds(2), false, 0, SyncController.transientMessage),
                    ) + (3..8).map { LogEntry(now.minusSeconds(it.toLong()), false, 0, "failure-$it") }
                }
                onNodeWithText("上次同步：", substring = true).assertExists()
                onNodeWithText("立即同步").assertIsEnabled()
                onNodeWithText("启用前的云端备份").assertExists()
                onNodeWithText(file.fileName.toString()).assertExists()
                val displayed = listOf("成功", "成功，合并了 2 项云端修改", SyncController.transientMessage) + (3..7).map { "failure-$it" }
                val tops = displayed.map { onNodeWithText(it).getBoundsInRoot().top }
                assertEquals(tops.sorted(), tops)
                onNodeWithText("failure-8").assertDoesNotExist()
            }
        } finally { Strings.language = previous }
    }

    @Test fun backupDialogsValidateBeforeReplacingAndReportTheSafetyCopy() {
        val previous = Strings.language
        Strings.language = AppLanguage.ZH_HANS
        settings.putString(SettingsCategory.STORAGE_KEY, SettingsCategory.BACKUP.storageValue)
        val saved = core.databasePath.resolveSibling("export.json")
        val invalid = core.databasePath.resolveSibling("bad.json")
        Files.writeString(invalid, "{}")
        val commands = TaskCommands(core.database) {}
        val first = runBlocking { commands.save(TaskDraft(title = "exported")) }
        try {
            runDesktopComposeUiTest {
                setContent { DeadlinerTheme(AppearancePrefs()) { SettingsWindowBody(model) } }
                dialogs.savePath = saved
                onNodeWithText("导出…").performClick()
                waitUntil(timeoutMillis = 4_000) { onAllNodesWithText("已导出到 $saved").fetchSemanticsNodes().isNotEmpty() }
                val info = dialogs.saves.single()
                assertEquals("json", info.defaultExtension)
                assertTrue(info.defaultName.matches(Regex("Deadliner-备份-[0-9]{8}-[0-9]{4}\\.json")))
                val newer = runBlocking { commands.save(TaskDraft(title = "saved before replacing")) }
                dialogs.openPath = invalid
                onNodeWithText("导入…").performClick()
                waitUntil(timeoutMillis = 4_000) { onAllNodesWithText("这不是 Deadliner 的备份文件。").fetchSemanticsNodes().isNotEmpty() }
                onNodeWithText("导入并替换").assertDoesNotExist()
                assertNotNull(runBlocking { commands.item(newer) })
                dialogs.openPath = saved
                onNodeWithText("导入…").performClick()
                waitUntil(timeoutMillis = 4_000) { onAllNodesWithText("导入并替换").fetchSemanticsNodes().isNotEmpty() }
                onNodeWithText("用「export.json」替换这台电脑上的全部数据？").assertExists()
                onNodeWithText("取消").performClick()
                assertNotNull(runBlocking { commands.item(newer) })
                onNodeWithText("导入…").performClick()
                waitUntil(timeoutMillis = 4_000) { onAllNodesWithText("导入并替换").fetchSemanticsNodes().isNotEmpty() }
                onNodeWithText("导入并替换").performClick()
                waitUntil(timeoutMillis = 4_000) { onAllNodesWithText("已导入。原来的数据保存在", substring = true).fetchSemanticsNodes().isNotEmpty() }
                val safety = Files.list(model.localBackup.safetyDirectory).use { it.findFirst().orElseThrow() }
                assertTrue(Files.readString(safety).contains("saved before replacing"))
                assertNull(runBlocking { commands.item(newer) })
                assertNotNull(runBlocking { commands.item(first) })
            }
        } finally { Strings.language = previous }
    }
}
