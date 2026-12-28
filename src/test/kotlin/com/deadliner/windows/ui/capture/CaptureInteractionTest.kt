package com.deadliner.windows.ui.capture

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.rightClick
import androidx.compose.ui.test.runDesktopComposeUiTest
import androidx.compose.ui.test.withKeyDown
import com.deadliner.domain.ai.model.CoreEvent
import com.deadliner.domain.capture.CaptureItem
import com.deadliner.domain.capture.CaptureSource
import com.deadliner.platform.PlatformIdentity
import com.deadliner.windows.ReferenceShots
import com.deadliner.windows.TestAppModels
import com.deadliner.windows.TestCore
import com.deadliner.windows.ai.AiServiceSettings
import com.deadliner.windows.app.AppModel
import com.deadliner.windows.app.LocalClock
import com.deadliner.windows.app.MainContent
import com.deadliner.windows.app.Page
import com.deadliner.windows.core.CoreDispatchers
import com.deadliner.windows.core.CoreTimestamps
import com.deadliner.windows.core.SettingsStore
import com.deadliner.windows.i18n.AppLanguage
import com.deadliner.windows.i18n.Strings
import com.deadliner.windows.lifi.LifiSession
import com.deadliner.windows.lifi.LifiSessionFactory
import com.deadliner.windows.lifi.LifiSettings
import com.deadliner.windows.platform.InMemoryCredentialStore
import com.deadliner.windows.share.ANDROID_V6_LINK
import com.deadliner.windows.share.TaskShareLink
import com.deadliner.windows.stores.CaptureStore
import com.deadliner.windows.stores.TaskDraft
import com.deadliner.windows.theme.AppearancePrefs
import com.deadliner.windows.theme.DeadlinerTheme
import com.deadliner.windows.ui.quickadd.QuickAddTags
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import java.sql.DriverManager
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** 灵感页、快速添加、分享导入的交互（02 验收清单「灵感」「快速添加」「分享」）。在临时库上跑完整的主窗口内容。 */
@OptIn(ExperimentalTestApi::class)
class CaptureInteractionTest {
    private val core = TestCore.open()
    private val model = AppModel(SettingsStore(core.databasePath.resolveSibling(SettingsStore.FILE_NAME)), core, InMemoryCredentialStore())
    private var previousLanguage = Strings.language

    @BeforeTest
    fun setUp() {
        previousLanguage = Strings.language
        Strings.language = AppLanguage.ZH_HANS
        model.page = Page.CAPTURE
    }

    @AfterTest
    fun tearDown() {
        Strings.language = previousLanguage
        model.close()
        core.close()
    }

    private fun androidx.compose.ui.test.ComposeUiTest.show(current: AppModel = model) {
        setContent {
            CompositionLocalProvider(LocalClock provides ReferenceShots.exportClock) {
                DeadlinerTheme(AppearancePrefs(), systemDark = false) { MainContent(current, AppearancePrefs()) }
            }
        }
    }

    /**
     * 经 Core 直接写入灵感，创建时间按参数顺序各差 1 秒（最后一条是现在）。
     * 不用 `capture.create`：连续创建可能落在同一毫秒，合并按创建时间排序时先后就不确定了。
     */
    private fun seed(vararg texts: String): List<String> = runBlocking {
        val now = Instant.now()
        val ids = withContext(CoreDispatchers.db) {
            texts.mapIndexed { index, text ->
                val at = CoreTimestamps.instant(now.minusSeconds((texts.size - 1 - index).toLong()))
                PlatformIdentity.newId().also { uid ->
                    core.database.captures.create(CaptureItem(uid, text, CaptureSource.MANUAL, at, at, false, false))
                }
            }
        }
        model.capture.reload()
        ids
    }

    private fun androidx.compose.ui.test.ComposeUiTest.card(id: String): SemanticsNodeInteraction = onNodeWithTag(CaptureTags.CARD + id)

    /** 让本次用户操作排在数据库队列里，直到切页或重复点击结束。 */
    private fun withQueuedWrites(action: () -> Unit) {
        val release = CountDownLatch(1)
        CoreDispatchers.db.executor.execute { release.await(10, TimeUnit.SECONDS) }
        try {
            action()
        } finally {
            release.countDown()
        }
    }

    @Test
    fun submittedIdeaSurvivesNavigationAndEnterDoesNotDuplicateIt() = runDesktopComposeUiTest(1280, 760) {
        show()
        val field = onNodeWithTag(CaptureTags.COMPOSER)
        field.performClick()
        field.performTextInput("切页前保存")
        withQueuedWrites {
            onNodeWithTag(CaptureTags.SAVE).performClick()
            onNodeWithTag(CaptureTags.SAVE).assertIsNotEnabled()
            field.performClick()
            field.performKeyInput { pressKey(Key.Enter) }
            onNodeWithText("归档").performClick()
            waitForIdle()
            field.assertDoesNotExist()
        }
        runBlocking { model.capture.reload() }
        waitUntil(timeoutMillis = 5_000) { model.capture.draftState == CaptureStore.DraftState.IDLE }
        assertEquals(listOf("切页前保存"), model.capture.items.value.map { it.text })
        onNodeWithText("灵感").performClick()
        onNodeWithTag(CaptureTags.SAVE).assertIsNotEnabled()
        card(model.capture.items.value.single().id).assertExists()
    }

    @Test
    fun queuedDraftStaysLockedAfterReturningAndRetrySavesOnlyTheOriginal() = runDesktopComposeUiTest(1280, 760) {
        show()
        val original = "  排队中的灵感\n第二行  "
        val field = onNodeWithTag(CaptureTags.COMPOSER)
        val save = onNodeWithTag(CaptureTags.SAVE)
        field.performClick()
        field.performTextInput(original)

        fun submitAndReturnWhileQueued() = withQueuedWrites {
            save.assertIsEnabled().performClick()
            // 输入框保持可用（不丢焦点），但排队期间的输入一律丢弃。
            field.assertIsEnabled().performTextInput("迟到")
            field.assert(hasText(original))
            onNodeWithText("归档").performClick()
            waitForIdle()
            field.assertDoesNotExist()
            onNodeWithText("灵感").performClick()
            field.assert(hasText(original)).performTextClearance()
            field.assert(hasText(original))
            save.assertIsNotEnabled()
            // 即使输入法已经发出清空、替换或追加事件，Store 仍须保留原始快照。
            for (lateInput in listOf("", "替换", original + "追加")) {
                model.capture.editDraft(lateInput)
                assertEquals(original, model.capture.draft)
            }
            model.capture.submitDraft()
        }

        DriverManager.getConnection("jdbc:sqlite:" + core.databasePath.toUri().toASCIIString()).use { db ->
            db.createStatement().use { sql ->
                sql.execute("CREATE TRIGGER reject_capture BEFORE INSERT ON capture_item BEGIN SELECT RAISE(ABORT, 'test failure'); END")
                submitAndReturnWhileQueued()
                waitUntil(timeoutMillis = 5_000) { model.capture.draftState == CaptureStore.DraftState.FAILED }
                field.assertIsEnabled().assert(hasText(original))
                onNodeWithText("灵感保存失败，文字已保留，请重试。").assertExists()
                assertTrue(model.capture.items.value.isEmpty())
                sql.execute("DROP TRIGGER reject_capture")
            }
        }
        submitAndReturnWhileQueued()
        waitUntil(timeoutMillis = 5_000) { model.capture.draftState == CaptureStore.DraftState.IDLE }
        assertEquals("", model.capture.draft)
        assertEquals(listOf(original.trim()), model.capture.items.value.map { it.text })
        field.assertIsEnabled().performClick()
        field.performTextInput("下一条")
        save.assertIsEnabled().performClick()
        waitUntil(timeoutMillis = 5_000) { model.capture.draftState == CaptureStore.DraftState.IDLE }
        runBlocking { model.capture.reload() }
        assertEquals(listOf("下一条", original.trim()).sorted(), model.capture.items.value.map { it.text }.sorted())
    }

    @Test
    fun failedSaveAfterLeavingKeepsTextForRetry() = runDesktopComposeUiTest(1280, 760) {
        show()
        val field = onNodeWithTag(CaptureTags.COMPOSER)
        field.performClick()
        field.performTextInput("保存失败也要找回")
        DriverManager.getConnection("jdbc:sqlite:" + core.databasePath.toUri().toASCIIString()).use { db ->
            db.createStatement().use { sql ->
                sql.execute("CREATE TRIGGER reject_capture BEFORE INSERT ON capture_item BEGIN SELECT RAISE(ABORT, 'test failure'); END")
                withQueuedWrites {
                    onNodeWithTag(CaptureTags.SAVE).performClick()
                    onNodeWithText("归档").performClick()
                    waitForIdle()
                    field.assertDoesNotExist()
                }
                waitUntil(timeoutMillis = 5_000) { model.capture.draftState == CaptureStore.DraftState.FAILED }
                assertTrue(model.capture.items.value.isEmpty())
                sql.execute("DROP TRIGGER reject_capture")
            }
        }
        onNodeWithText("灵感").performClick()
        field.assert(hasText("保存失败也要找回"))
        onNodeWithText("灵感保存失败，文字已保留，请重试。").assertExists()
        onNodeWithTag(CaptureTags.SAVE).assertIsEnabled().performClick()
        waitUntil(timeoutMillis = 5_000) { model.capture.draftState == CaptureStore.DraftState.IDLE }
        onNodeWithText("灵感保存失败，文字已保留，请重试。").assertDoesNotExist()
        assertEquals(listOf("保存失败也要找回"), model.capture.items.value.map { it.text })
        onNodeWithTag(CaptureTags.SAVE).assertIsNotEnabled()
    }

    @Test
    fun composerEnterSavesAndShiftEnterInsertsNewline() = runDesktopComposeUiTest(1280, 760) {
        show()
        onNodeWithTag(CaptureTags.SAVE).assertIsNotEnabled()
        val field = onNodeWithTag(CaptureTags.COMPOSER)
        field.performClick()
        field.performTextInput("第一行")
        field.performKeyInput { withKeyDown(Key.ShiftLeft) { pressKey(Key.Enter) } }
        field.performTextInput("第二行")
        waitForIdle()
        onNodeWithText("第一行\n第二行").assertExists()
        onNodeWithTag(CaptureTags.SAVE).assertIsEnabled()
        field.performKeyInput { pressKey(Key.Enter) }
        waitUntil(timeoutMillis = 5_000) { model.capture.items.value.size == 1 }
        assertEquals("第一行\n第二行", model.capture.items.value.single().text)
        // 保存后输入框清空，卡片出现（卡片正文与刚才的输入相同，所以按标签找）。
        val id = model.capture.items.value.single().id
        waitUntil(timeoutMillis = 5_000) { runCatching { card(id).assertExists() }.isSuccess }
        onNodeWithTag(CaptureTags.SAVE).assertIsNotEnabled()

        // Ctrl+Enter 也保存。
        field.performClick()
        field.performTextInput("第三条")
        field.performKeyInput { withKeyDown(Key.CtrlLeft) { pressKey(Key.Enter) } }
        waitUntil(timeoutMillis = 5_000) { model.capture.items.value.size == 2 }
    }

    /**
     * Mac `CaptureView.swift:212-216`：保存后输入框保持焦点，直接接着打下一条（finding 02-03-tasks-today/1）。
     * 第二条只用按键输入（不点按、不用 performTextInput：它会先替节点请求焦点），也覆盖写入排队较久的情况。
     */
    @Test
    fun composerKeepsKeyboardFocusAfterEachSave() = runDesktopComposeUiTest(1280, 760) {
        show()
        val field = onNodeWithTag(CaptureTags.COMPOSER)
        field.performClick()
        field.performTextInput("第一条")
        field.assertIsFocused()
        field.performKeyInput { pressKey(Key.Enter) }
        waitUntil(timeoutMillis = 5_000) { model.capture.items.value.size == 1 && model.capture.draftState == CaptureStore.DraftState.IDLE }
        waitForIdle()
        field.assertIsFocused()
        // 按键送给当前焦点：Shift+Enter 在输入框里换行，说明下一条可以直接输入。
        onRoot().performKeyInput { withKeyDown(Key.ShiftLeft) { pressKey(Key.Enter) } }
        waitForIdle()
        assertEquals("\n", model.capture.draft)
        model.capture.editDraft("第二条")

        withQueuedWrites {
            onRoot().performKeyInput { pressKey(Key.Enter) }
            waitUntil(timeoutMillis = 5_000) { model.capture.draftState == CaptureStore.DraftState.SAVING }
            waitForIdle()
            field.assertIsFocused()
            // 排队期间仍锁定：按键改不了已提交的原文。
            onRoot().performKeyInput { withKeyDown(Key.ShiftLeft) { pressKey(Key.Enter) } }
            waitForIdle()
            assertEquals("第二条", model.capture.draft)
            field.assert(hasText("第二条"))
        }
        waitUntil(timeoutMillis = 5_000) { model.capture.draftState == CaptureStore.DraftState.IDLE }
        waitForIdle()
        field.assertIsFocused()
        onRoot().performKeyInput { withKeyDown(Key.ShiftLeft) { pressKey(Key.Enter) } }
        waitForIdle()
        assertEquals("\n", model.capture.draft)
        runBlocking { model.capture.reload() }
        assertEquals(listOf("第一条", "第二条").sorted(), model.capture.items.value.map { it.text }.sorted())
    }

    /** 排队期间被丢弃的输入不能留在文本框里：写入失败后再打出同样的文字，要照常进入草稿。 */
    @Test
    fun inputRejectedWhileQueuedIsAcceptedAgainAfterAFailedSave() = runDesktopComposeUiTest(1280, 760) {
        show()
        val field = onNodeWithTag(CaptureTags.COMPOSER)
        field.performClick()
        field.performTextInput("原文")
        DriverManager.getConnection("jdbc:sqlite:" + core.databasePath.toUri().toASCIIString()).use { db ->
            db.createStatement().use { sql ->
                sql.execute("CREATE TRIGGER reject_capture BEFORE INSERT ON capture_item BEGIN SELECT RAISE(ABORT, 'test failure'); END")
                withQueuedWrites {
                    field.performKeyInput { pressKey(Key.Enter) }
                    waitUntil(timeoutMillis = 5_000) { model.capture.draftState == CaptureStore.DraftState.SAVING }
                    field.performTextInput("迟到")
                    waitForIdle()
                    assertEquals("原文", model.capture.draft)
                    field.assert(hasText("原文"))
                }
                waitUntil(timeoutMillis = 5_000) { model.capture.draftState == CaptureStore.DraftState.FAILED }
                sql.execute("DROP TRIGGER reject_capture")
            }
        }
        field.performTextInput("迟到")
        waitForIdle()
        assertEquals("原文迟到", model.capture.draft)
        field.assert(hasText("原文迟到"))
    }

    @Test
    fun multiSelectDeletesAfterConfirmation() = runDesktopComposeUiTest(1280, 760) {
        val (a, b, c) = seed("灵感甲", "灵感乙", "灵感丙")
        show()
        waitUntil(timeoutMillis = 5_000) { runCatching { card(a).assertExists() }.isSuccess }
        onNodeWithTag(CapturePageTags.SELECT).performClick()
        onNodeWithText("已选 0 条").assertExists()
        onNodeWithTag(CapturePageTags.DELETE).assertIsNotEnabled()
        card(a).performClick()
        card(b).performClick()
        onNodeWithText("已选 2 条").assertExists()
        onNodeWithText("合并整理 2").assertExists()

        onNodeWithTag(CapturePageTags.SELECT_ALL).performClick()
        onNodeWithText("已选 3 条").assertExists()
        onNodeWithText("全不选").performClick()
        onNodeWithText("已选 0 条").assertExists()
        card(c).performClick()

        onNodeWithTag(CapturePageTags.DELETE).performClick()
        onNodeWithText("删除这条灵感？").assertExists()
        onNodeWithText("此操作不可撤销。启用同步后，删除也会同步到其他设备。").assertExists()
        // 没有默认按钮：Enter 不删除。
        onNodeWithText("删除这条灵感？").performKeyInput { pressKey(Key.Enter) }
        waitForIdle()
        assertEquals(3, model.capture.items.value.size)
        onNodeWithText("删除这条灵感？").assertExists()
        // 对话框里的「删除」与批量栏同名，取最上层（最后组合）的那个。
        clickDialogButton("删除")
        waitUntil(timeoutMillis = 5_000) { model.capture.items.value.map { it.id }.toSet() == setOf(a, b) }
        waitForIdle()
        onNodeWithTag(CaptureTags.BATCH_BAR).assertDoesNotExist()
        onNodeWithText("2 条未整理").assertExists()
    }

    @Test
    fun escapeLeavesSelectionAndCtrlClickEntersIt() = runDesktopComposeUiTest(1280, 760) {
        val (a) = seed("灵感甲")
        show()
        waitUntil(timeoutMillis = 5_000) { runCatching { card(a).assertExists() }.isSuccess }
        // Ctrl+点按进入多选并选中。
        card(a).performKeyInput { keyDown(Key.CtrlLeft) }
        card(a).performMouseInput { click(center) }
        card(a).performKeyInput { keyUp(Key.CtrlLeft) }
        waitForIdle()
        onNodeWithText("已选 1 条").assertExists()
        onNodeWithTag(CaptureTags.BATCH_BAR).performKeyInput { pressKey(Key.Escape) }
        waitForIdle()
        onNodeWithTag(CaptureTags.BATCH_BAR).assertDoesNotExist()
        onNodeWithText("1 条未整理").assertExists()
    }

    /**
     * 弹窗关掉后 Esc 仍能退出多选（Mac `.onExitCommand` 在多选期间一直有效，CaptureView.swift:59）：
     * 删除确认取消后、右键打开的详情用 Esc 关掉后，再按 Esc 都退出多选。
     */
    @Test
    fun escapeLeavesSelectionAfterDialogsClose() = runDesktopComposeUiTest(1280, 760) {
        val (a) = seed("灵感甲")
        show()
        waitUntil(timeoutMillis = 5_000) { runCatching { card(a).assertExists() }.isSuccess }
        onNodeWithTag(CapturePageTags.SELECT).performClick()
        card(a).performClick()
        onNodeWithTag(CapturePageTags.DELETE).performClick()
        onNodeWithText("删除这条灵感？").assertExists()
        clickDialogButton("取消")
        waitForIdle()
        onNodeWithText("删除这条灵感？").assertDoesNotExist()
        onNodeWithTag(CaptureTags.BATCH_BAR).assertExists()
        onRoot().performKeyInput { pressKey(Key.Escape) }
        waitForIdle()
        onNodeWithTag(CaptureTags.BATCH_BAR).assertDoesNotExist()

        onNodeWithTag(CapturePageTags.SELECT).performClick()
        card(a).performMouseInput { rightClick(center) }
        waitForIdle()
        onNodeWithText("编辑").performClick()
        waitForIdle()
        onNodeWithText("灵感详情").assertExists()
        onRoot().performKeyInput { pressKey(Key.Escape) }
        waitForIdle()
        onNodeWithText("灵感详情").assertDoesNotExist()
        onNodeWithTag(CaptureTags.BATCH_BAR).assertExists()
        onRoot().performKeyInput { pressKey(Key.Escape) }
        waitForIdle()
        onNodeWithTag(CaptureTags.BATCH_BAR).assertDoesNotExist()
    }

    /**
     * 刚存的灵感显示「现在」，不是「N秒钟后」：页面上一次整分钟刷新在 40 秒前，新灵感的 createdAt 是真实的现在；
     * 相对时间的基准要在列表变化时重新取（Mac 每次重绘都以当时为准，CaptureView.swift:249）。
     */
    @Test
    fun freshIdeaIsNotShownInTheFuture() = runDesktopComposeUiTest(1280, 760) {
        val clock = OffsetClock(Duration.ofSeconds(-40))
        setContent {
            CompositionLocalProvider(LocalClock provides clock) {
                DeadlinerTheme(AppearancePrefs(), systemDark = false) { MainContent(model, AppearancePrefs()) }
            }
        }
        waitForIdle()
        clock.offset = Duration.ZERO
        val id = runBlocking { requireNotNull(model.capture.create("刚记下的")) }
        waitUntil(timeoutMillis = 5_000) { runCatching { card(id).assertExists() }.isSuccess }
        waitForIdle()
        onAllNodes(hasText("秒钟后", substring = true)).assertCountEquals(0)
        card(id).assert(hasText("现在") or hasText("秒钟前", substring = true))
    }

    /** 比真实时间偏 [offset] 的时钟（模拟「页面上一次整分钟刷新在一段时间之前」）。 */
    private class OffsetClock(var offset: Duration, private val zone: ZoneId = ZoneId.systemDefault()) : Clock() {
        override fun getZone(): ZoneId = zone
        override fun withZone(zone: ZoneId): Clock = OffsetClock(offset, zone)
        override fun instant(): Instant = Instant.now().plus(offset)
    }

    @Test
    fun mergeOnlyCombinesSelectedIdeas() = runDesktopComposeUiTest(1280, 760) {
        val (a, b) = seed("灵感甲", "灵感乙")
        show()
        waitUntil(timeoutMillis = 5_000) { runCatching { card(b).assertExists() }.isSuccess }
        onNodeWithTag(CapturePageTags.SELECT).performClick()
        card(a).performClick()
        card(b).performClick()
        withQueuedWrites {
            onNodeWithTag(CapturePageTags.ORGANIZE).performClick()
            onNodeWithText("只合并").performClick()
            waitForIdle()
            onNodeWithTag(CapturePageTags.ORGANIZE).assertIsNotEnabled()
            onNodeWithTag(CapturePageTags.DELETE).assertIsNotEnabled()
            onNodeWithTag(CapturePageTags.SELECT_ALL).assertIsNotEnabled()
        }
        waitUntil(timeoutMillis = 5_000) { model.capture.items.value.size == 1 }
        assertEquals("灵感甲\n\n---\n\n灵感乙", model.capture.items.value.single().text)
        waitForIdle()
        onNodeWithTag(CaptureTags.BATCH_BAR).assertDoesNotExist()
    }

    @Test
    fun queuedMergeCompletesAfterLeavingWithoutOpeningEditorOnAnotherPage() = runDesktopComposeUiTest(1280, 760) {
        val (a, b) = seed("灵感甲", "灵感乙")
        show()
        waitUntil(timeoutMillis = 5_000) { runCatching { card(b).assertExists() }.isSuccess }
        onNodeWithTag(CapturePageTags.SELECT).performClick()
        card(a).performClick()
        card(b).performClick()
        withQueuedWrites {
            onNodeWithTag(CapturePageTags.ORGANIZE).performClick()
            onNodeWithText("整理成任务").performClick()
            onNodeWithText("归档").performClick()
            waitForIdle()
            onNodeWithTag(CaptureTags.COMPOSER).assertDoesNotExist()
        }
        runBlocking { model.capture.reload() }
        waitForIdle()
        assertEquals(listOf("灵感甲\n\n---\n\n灵感乙"), model.capture.items.value.map { it.text })
        assertEquals(Page.ARCHIVE, model.page)
        assertNull(model.taskList.editor)
        onNodeWithText("新建任务").assertDoesNotExist()
    }

    @Test
    fun failedEditShowsErrorAndKeepsTheEditedTextForRetry() = runDesktopComposeUiTest(1280, 760) {
        val (a) = seed("旧内容")
        show()
        card(a).performClick()
        val field = onNodeWithTag(CaptureEditTags.TEXT)
        field.performTextClearance()
        field.performTextInput("已修改待保存")
        DriverManager.getConnection("jdbc:sqlite:" + core.databasePath.toUri().toASCIIString()).use { db ->
            db.createStatement().use { sql ->
                sql.execute("CREATE TRIGGER reject_edit BEFORE UPDATE ON capture_item BEGIN SELECT RAISE(ABORT, 'test failure'); END")
                // 用键盘保存（Ctrl+Enter，焦点一直在输入框里）；用鼠标点「保存」时焦点本来就会移到按钮上。
                field.performKeyInput { withKeyDown(Key.CtrlLeft) { pressKey(Key.Enter) } }
                waitUntil(timeoutMillis = 5_000) { runCatching { onNodeWithText("操作失败").assertExists() }.isSuccess }
                assertEquals("旧内容", model.capture.items.value.single().text)
                sql.execute("DROP TRIGGER reject_edit")
            }
        }
        clickDialogButton("好")
        waitForIdle()
        field.assert(hasText("已修改待保存"))
        // 同 Mac（TextEditor 保存时不禁用）：关掉错误提示后焦点回到输入框，不用再点一下就能接着改（全面检查复审）。
        field.assertIsFocused()
        // 按键发到根节点（不点输入框）：Shift+Enter 换行、Backspace 删掉，证明按键进的是这个输入框。
        onRoot().performKeyInput { withKeyDown(Key.ShiftLeft) { pressKey(Key.Enter) } }
        waitForIdle()
        field.assert(hasText("已修改待保存\n"))
        onRoot().performKeyInput { pressKey(Key.Backspace) }
        waitForIdle()
        field.assert(hasText("已修改待保存"))
        onNodeWithTag(CaptureEditTags.SAVE).assertIsEnabled().performClick()
        waitUntil(timeoutMillis = 5_000) { model.capture.items.value.single().text == "已修改待保存" }
        waitForIdle()
        onNodeWithText("灵感详情").assertDoesNotExist()
    }

    @Test
    fun editSheetSavesAndDeleteAsksAfterClosing() = runDesktopComposeUiTest(1280, 760) {
        val (a) = seed("原来的灵感")
        show()
        waitUntil(timeoutMillis = 5_000) { runCatching { card(a).assertExists() }.isSuccess }
        card(a).performClick()
        onNodeWithText("灵感详情").assertExists()
        val text = onNodeWithTag(CaptureEditTags.TEXT)
        text.performTextClearance()
        text.performTextInput("改过的灵感")
        // 多行输入：Enter 换行不保存，Ctrl+Enter 保存。
        text.performKeyInput { withKeyDown(Key.CtrlLeft) { pressKey(Key.Enter) } }
        waitUntil(timeoutMillis = 5_000) { model.capture.items.value.single().text == "改过的灵感" }
        waitForIdle()
        onNodeWithText("灵感详情").assertDoesNotExist()

        card(a).performClick()
        onNodeWithTag(CaptureEditTags.DELETE).performClick()
        waitForIdle()
        onNodeWithText("灵感详情").assertDoesNotExist()
        onNodeWithText("删除这条灵感？").assertExists()
        clickDialogButton("删除")
        waitUntil(timeoutMillis = 5_000) { model.capture.items.value.isEmpty() }
        waitForIdle()
        onNodeWithTag(CaptureTags.EMPTY).assertExists()
        onNodeWithText("还没有新的灵感。先写下来，之后再整理成任务或习惯。").assertExists()
    }

    @Test
    fun organizeIntoTaskOpensPrefilledEditorAndMarksConsumedAfterSave() = runDesktopComposeUiTest(1280, 760) {
        val (a) = seed("开始每周复盘\n周日晚上 20:00\n准备模板")
        show()
        waitUntil(timeoutMillis = 5_000) { runCatching { card(a).assertExists() }.isSuccess }
        card(a).performMouseInput { moveTo(center) }
        waitForIdle()
        onNodeWithTag(CaptureTags.CARD_ORGANIZE + a).performClick()
        onNodeWithText("整理成任务").performClick()
        val request = assertNotNull(model.taskList.editor)
        assertEquals("开始每周复盘", request.draft.title)
        assertEquals("周日晚上 20:00\n准备模板", request.draft.note)
        assertEquals(Page.CAPTURE, model.page, "就地打开编辑器，不切页")
        assertNotNull(request.onSaved)
        // 编辑器由 TaskSheetsHost 在灵感页上弹出；保存 → 写库 → 灵感标记为已整理 → 关闭（Mac TaskEditorSheet.swift:178-185）。
        waitForIdle()
        onNodeWithText("新建任务").assertExists()
        onNodeWithText("保存").performClick()
        waitUntil(timeoutMillis = 5_000) { core.database.tasks.list().any { it.title == "开始每周复盘" } }
        waitUntil(timeoutMillis = 5_000) { model.capture.items.value.isEmpty() }
        waitUntil(timeoutMillis = 5_000) { model.taskList.editor == null }
        assertEquals(Page.CAPTURE, model.page)
    }

    @Test
    fun organizeEditorClosesWhenLeavingCapturePage() = runDesktopComposeUiTest(1280, 760) {
        val (a) = seed("整理后切页")
        show()
        waitUntil(timeoutMillis = 5_000) { runCatching { card(a).assertExists() }.isSuccess }
        card(a).performMouseInput { moveTo(center) }
        waitForIdle()
        onNodeWithTag(CaptureTags.CARD_ORGANIZE + a).performClick()
        onNodeWithText("整理成任务").performClick()
        waitForIdle()
        onNodeWithText("新建任务").assertExists()
        // 编辑器归属灵感页：切到别的页面就关掉、不保存（Mac 的整理 sheet 挂在 CaptureView 上）。
        model.page = Page.TASKS
        waitForIdle()
        assertNull(model.taskList.editor)
        assertEquals(listOf(a), model.capture.items.value.map { it.id })
    }

    @Test
    fun filteringSelectionCannotDeleteHiddenIdeasEvenWhenTheFilterIsCleared() = runDesktopComposeUiTest(1280, 760) {
        val (visible, hidden) = seed("可见灵感", "隐藏灵感")
        show()
        waitUntil(timeoutMillis = 5_000) { runCatching { card(hidden).assertExists() }.isSuccess }
        onNodeWithTag(CapturePageTags.SELECT).performClick()
        onNodeWithTag(CapturePageTags.SELECT_ALL).performClick()
        onNodeWithText("已选 2 条").assertExists()
        model.capture.searchText = "可见"
        waitForIdle()
        card(hidden).assertDoesNotExist()
        onNodeWithText("已选 1 条").assertExists()
        model.capture.searchText = ""
        waitForIdle()
        card(hidden).assertExists()
        onNodeWithText("已选 1 条").assertExists()
        onNodeWithTag(CapturePageTags.DELETE).performClick()
        onNodeWithText("删除这条灵感？").assertExists()
        clickDialogButton("删除")
        waitUntil(timeoutMillis = 5_000) { model.capture.items.value.none { it.id == visible } }
        runBlocking { model.capture.reload() }
        assertEquals(listOf(hidden), model.capture.items.value.map { it.id })
    }

    @Test
    fun filteringSelectionMergesOnlyVisibleIdeas() = runDesktopComposeUiTest(1280, 760) {
        val (_, _, hidden) = seed("报告甲", "报告乙", "别的内容")
        show()
        waitUntil(timeoutMillis = 5_000) { runCatching { card(hidden).assertExists() }.isSuccess }
        onNodeWithTag(CapturePageTags.SELECT).performClick()
        onNodeWithTag(CapturePageTags.SELECT_ALL).performClick()
        model.capture.searchText = "报告"
        waitForIdle()
        onNodeWithText("合并整理 2").assertExists()
        onNodeWithTag(CapturePageTags.ORGANIZE).performClick()
        onNodeWithText("只合并").performClick()
        waitUntil(timeoutMillis = 5_000) { model.capture.items.value.size < 3 }
        runBlocking { model.capture.reload() }
        val items = model.capture.items.value
        assertEquals("别的内容", items.single { it.id == hidden }.text)
        assertEquals("报告甲\n\n---\n\n报告乙", items.single { it.id != hidden }.text)
    }

    @Test
    fun aChangedFilterAlsoInvalidatesAnOldBatchDeletePrompt() = runDesktopComposeUiTest(1280, 760) {
        val (a, b) = seed("可见", "隐藏")
        show()
        waitUntil(timeoutMillis = 5_000) { runCatching { card(b).assertExists() }.isSuccess }
        onNodeWithTag(CapturePageTags.SELECT).performClick()
        onNodeWithTag(CapturePageTags.SELECT_ALL).performClick()
        onNodeWithTag(CapturePageTags.DELETE).performClick()
        onNodeWithText("删除选中的 2 条灵感？").assertExists()
        model.capture.searchText = "可见"
        waitForIdle()
        onNodeWithText("删除选中的 2 条灵感？").assertDoesNotExist()
        onNodeWithText("已选 1 条").assertExists()
        assertEquals(setOf(a, b), model.capture.items.value.map { it.id }.toSet())
    }

    @Test
    fun searchFiltersAndShowsNoMatchState() = runDesktopComposeUiTest(1280, 760) {
        val (a, b) = seed("买菜", "读书")
        show()
        waitUntil(timeoutMillis = 5_000) { runCatching { card(b).assertExists() }.isSuccess }
        model.capture.searchText = "读"
        waitForIdle()
        card(a).assertDoesNotExist()
        card(b).assertExists()
        onNodeWithText("2 条未整理").assertExists()
        model.capture.searchText = "不存在"
        waitForIdle()
        onNodeWithText("没有找到匹配的灵感").assertExists()
    }

    @Test
    fun shareDialogAcceptOpensEditorWithoutWriting() = runDesktopComposeUiTest(1280, 760) {
        show()
        val draft = TaskDraft(title = "分享来的任务")
        model.pendingShare = AppModel.PendingShare(draft, null)
        waitForIdle()
        onNodeWithText("检测到分享链接").assertExists()
        onNodeWithText("「分享来的任务」\n添加后会打开编辑窗口，保存后才会写入。").assertExists()
        clickDialogButton("添加")
        waitForIdle()
        assertNull(model.pendingShare)
        assertEquals(Page.TASKS, model.page)
        assertEquals(draft, model.taskList.editor?.draft)
        assertTrue(core.database.tasks.list().none { it.title == "分享来的任务" }, "保存前不写库")
    }

    @Test
    fun androidGeneratedTaskRequiresBothConfirmationAndSave() = runDesktopComposeUiTest(1280, 760) {
        show()
        fun receive() {
            model.receiveShareLink(ANDROID_V6_LINK)
            waitUntil(timeoutMillis = 5_000) { model.pendingShare?.draft != null }
            waitForIdle()
            onNodeWithText("检测到分享链接").assertExists()
        }
        receive()
        clickDialogButton("取消")
        waitForIdle()
        assertNull(model.pendingShare)
        assertNull(model.taskList.editor)
        assertTrue(core.database.tasks.list().isEmpty())
        receive()
        clickDialogButton("添加")
        waitForIdle()
        assertEquals(Page.TASKS, model.page)
        val draft = assertNotNull(model.taskList.editor?.draft)
        assertEquals("KMP task", draft.title)
        assertEquals("shared from Lifi", draft.note)
        assertTrue(core.database.tasks.list().isEmpty())
        clickDialogButton("保存")
        waitUntil(timeoutMillis = 5_000) { model.taskList.editor == null }
        val saved = core.database.tasks.list().single()
        assertEquals(draft.title, saved.title)
        assertEquals(draft.note, saved.note)
        assertEquals("2026-08-13T21:30:00", saved.dueAt)
    }

    @Test
    fun shareErrorShowsAlert() = runDesktopComposeUiTest(1280, 760) {
        show()
        model.pendingShare = AppModel.PendingShare(null, TaskShareLink.LinkError.NOT_A_LINK)
        waitForIdle()
        onNodeWithText("无法导入分享链接").assertExists()
        onNodeWithText("不是 Deadliner 的分享链接").assertExists()
        clickDialogButton("好")
        waitForIdle()
        assertNull(model.pendingShare)
        onNodeWithText("无法导入分享链接").assertDoesNotExist()
    }

    @Test
    fun quickAddPreviewsAndAddsTask() = runDesktopComposeUiTest(1280, 760) {
        show()
        model.showingQuickAdd = true
        waitForIdle()
        onNodeWithText("快速添加").assertExists()
        onNodeWithTag(QuickAddTags.AI).assertDoesNotExist()
        onNodeWithText("复杂表达需要 AI（在「设置 → Lifi AI」中启用），也可以展开完整表单添加。").assertExists()
        onNodeWithText("输入后在这里实时预览").assertExists()
        onNodeWithTag(QuickAddTags.ADD).assertIsNotEnabled()
        val input = onNodeWithTag(QuickAddTags.INPUT)
        input.performTextInput("交周报")
        waitForIdle()
        onNodeWithText("规则识别").assertExists()
        onNodeWithText("未指定").assertExists()
        onNodeWithTag(QuickAddTags.ADD).assertIsEnabled()
        input.performKeyInput { pressKey(Key.Enter) }
        waitUntil(timeoutMillis = 5_000) { !model.showingQuickAdd }
        waitUntil(timeoutMillis = 5_000) { core.database.tasks.list().any { it.title == "交周报" } }
    }

    /**
     * 点了「添加」（或在输入框按 Enter）后写入还在数据库队列里：取消、Esc、展开都不能关掉弹窗、丢掉这条任务
     * （finding 02-03-tasks-today/2）。Mac `QuickAddSheet.swift:136-149` 同步写入，写完才关；Windows 写完才关，写入期间不响应关闭。
     */
    @Test
    fun quickAddKeepsAConfirmedTaskWhenClosingDuringAQueuedWrite() = runDesktopComposeUiTest(1280, 760) {
        show()
        for ((index, close) in listOf("取消", "Esc", "展开").withIndex()) {
            val title = "排队中的快速添加$index"
            model.showingQuickAdd = true
            waitForIdle()
            val input = onNodeWithTag(QuickAddTags.INPUT)
            input.performTextInput(title)
            waitForIdle()
            withQueuedWrites {
                // Esc 要在输入框里按（焦点在弹窗里），所以这一次用 Enter 添加。
                if (close == "Esc") input.performKeyInput { pressKey(Key.Enter) } else onNodeWithTag(QuickAddTags.ADD).assertIsEnabled().performClick()
                waitForIdle()
                assertTrue(model.showingQuickAdd, "sheet stays open while the write is queued")
                onNodeWithTag(QuickAddTags.ADD).assertIsNotEnabled()
                when (close) {
                    "取消" -> onNodeWithText("取消").performClick()
                    "Esc" -> input.performKeyInput { pressKey(Key.Escape) }
                    else -> onNodeWithTag(QuickAddTags.EXPAND).performClick()
                }
                waitForIdle()
                assertTrue(model.showingQuickAdd, "$close is ignored until the write returns")
                // 写入期间再按 Enter 也不会重复添加。
                input.performKeyInput { pressKey(Key.Enter) }
            }
            waitUntil(timeoutMillis = 5_000) { !model.showingQuickAdd }
            val settled = System.nanoTime() + 500_000_000L // 长于「展开」打开编辑器前的 350 ms，期间照常推进界面
            waitUntil(timeoutMillis = 5_000) { System.nanoTime() > settled }
            assertEquals(1, runBlocking { withContext(CoreDispatchers.db) { core.database.tasks.list().count { it.title == title } } }, close)
            assertNull(model.taskList.editor, close)
            assertEquals(Page.CAPTURE, model.page, close)
        }
    }

    @Test
    fun quickAddAiPreviewWaitsForExplicitAdd() = runDesktopComposeUiTest(1280, 760) {
        val settings = model.settings
        val url = "https://example.test/v1"
        val credentials = InMemoryCredentialStore()
        settings.putString(AiServiceSettings.URL_KEY, url)
        settings.putString(AiServiceSettings.MODEL_KEY, "test-model")
        credentials.write(AiServiceSettings.CREDENTIAL_SERVICE, AiServiceSettings.account(url), "test-only")
        val session = object : LifiSession {
            override val events = emptyFlow<CoreEvent>()
            override suspend fun processInput(text: String) = error("Unexpected chat request")
            override suspend fun submitToolResult(id: String, tool: String, payload: String) = error("Unexpected tool request")
            override suspend fun cancelRun() {}
            override fun close() {}
            override suspend fun extractQuickAdd(text: String, kind: String): String {
                assertEquals("安排周报", text)
                assertEquals("TASK", kind)
                return """{"kind":"TASK","title":"提交周报","source":"AI","ready":true}"""
            }
        }
        TestAppModels.create(settings, core, credentials = credentials, lifiSessions = LifiSessionFactory { _, _ -> session }).use { current ->
            current.page = Page.CAPTURE
            current.showingQuickAdd = true
            show(current)
            onNodeWithTag(QuickAddTags.AI).assertDoesNotExist()
            runOnIdle { settings.putBoolean(LifiSettings.ENABLED_KEY, true) }
            onNodeWithText("复杂表达可以点「AI 识别」。识别结果只是预览，点「添加」后才保存。").assertExists()
            onNodeWithTag(QuickAddTags.INPUT).performTextInput("安排周报")
            onNodeWithText("规则识别").assertExists()
            onNodeWithTag(QuickAddTags.AI).performClick()
            waitUntil(timeoutMillis = 5_000) { runCatching { onNodeWithText("AI 识别结果").assertExists() }.isSuccess }
            onNodeWithText("提交周报").assertExists()
            assertTrue(core.database.tasks.list().isEmpty())
            onNodeWithTag(QuickAddTags.ADD).performClick()
            waitUntil(timeoutMillis = 5_000) { !current.showingQuickAdd }
            assertEquals(listOf("提交周报"), core.database.tasks.list().map { it.title })
        }
    }

    @Test
    fun quickAddExpandOpensPrefilledHabitEditorWithoutSaving() = runDesktopComposeUiTest(1280, 760) {
        show()
        model.showingQuickAdd = true
        clickDialogButton("习惯")
        onNodeWithTag(QuickAddTags.INPUT).performTextInput("每天读书")
        onNodeWithTag(QuickAddTags.EXPAND).performClick()
        assertTrue(!model.showingQuickAdd)
        waitUntil(timeoutMillis = 5_000) { model.habitList.editor != null }
        assertEquals(Page.HABITS, model.page)
        assertEquals("读书", model.habitList.editor?.draft?.name)
        onNodeWithText("新建习惯").assertExists()
        assertTrue(core.database.habits.list().isEmpty())
    }

    @Test
    fun quickAddExpandOpensTaskEditorAfterClosing() = runDesktopComposeUiTest(1280, 760) {
        show()
        model.showingQuickAdd = true
        waitForIdle()
        onNodeWithTag(QuickAddTags.INPUT).performTextInput("写总结")
        waitForIdle()
        onNodeWithTag(QuickAddTags.EXPAND).performClick()
        assertTrue(!model.showingQuickAdd)
        assertNull(model.taskList.editor, "等 sheet 收起后才打开编辑器")
        waitUntil(timeoutMillis = 5_000) { model.taskList.editor != null }
        assertEquals("写总结", model.taskList.editor?.draft?.title)
        assertEquals(Page.TASKS, model.page)
    }

    @Test
    fun quickAddHabitPreviewShowsGoal() = runDesktopComposeUiTest(1280, 760) {
        show()
        model.showingQuickAdd = true
        waitForIdle()
        clickDialogButton("习惯")
        onNodeWithTag(QuickAddTags.INPUT).performTextInput("每天读书")
        waitForIdle()
        onNodeWithText("目标").assertExists()
        onNodeWithText("每个执行日 1 次").assertExists()
        onNodeWithTag(QuickAddTags.ADD).performClick()
        waitUntil(timeoutMillis = 5_000) { !model.showingQuickAdd }
        waitUntil(timeoutMillis = 5_000) { core.database.habits.list().any { it.name.contains("读书") } }
    }

    /** 点对话框里的按钮（同名文字可能也在页面上，取最后组合的那个——对话框在最上层）。 */
    private fun androidx.compose.ui.test.ComposeUiTest.clickDialogButton(label: String) {
        val nodes = onAllNodes(androidx.compose.ui.test.hasText(label) and androidx.compose.ui.test.hasClickAction())
        nodes.fetchSemanticsNodes().let { require(it.isNotEmpty()) { "no button $label" } }
        nodes[nodes.fetchSemanticsNodes().size - 1].performClick()
    }
}
