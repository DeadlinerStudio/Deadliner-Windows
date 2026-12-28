package com.deadliner.windows.ui.quickadd

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import androidx.compose.ui.unit.dp
import com.deadliner.domain.ai.AiTaskProposal
import com.deadliner.domain.quickadd.QuickAddAiResult
import com.deadliner.windows.ReferenceShots
import com.deadliner.windows.i18n.AppLanguage
import com.deadliner.windows.i18n.Strings
import com.deadliner.windows.i18n.tr
import com.deadliner.windows.lifi.LifiException
import com.deadliner.windows.stores.QuickAddCore
import com.deadliner.windows.theme.AppearancePrefs
import com.deadliner.windows.theme.DeadlinerTheme
import com.deadliner.windows.ui.components.ModalLayer
import com.deadliner.windows.ui.components.SheetHostState
import kotlinx.coroutines.*
import java.time.ZoneId
import kotlin.test.*

/** 仅离屏静态快照和状态机，AI、落库均使用合成结果。 */
@OptIn(ExperimentalTestApi::class)
class QuickAddStateTest {
    private val zone = ZoneId.of("GMT+01:00")
    private val previous = Strings.language
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
    private fun response(count: Int) = QuickAddAiResult.tasks(List(count) { AiTaskProposal("识别结果", null, null) }).toJson()

    @Test fun relativePreviewUsesTheReferenceDateAcrossReparses() {
        val fixed = java.time.Instant.parse("2026-12-31T14:00:00Z")
        val state = QuickAddState("明天下午3点交报告", zone, fixed)
        fun due() = QuickAddCore.taskDraft(assertNotNull(state.proposal), zone).dueAt
        assertEquals(java.time.Instant.parse("2027-01-01T14:00:00Z"), due())
        state.invalidateRecognition()
        assertEquals(java.time.Instant.parse("2027-01-01T14:00:00Z"), due())
    }

    @BeforeTest fun prepare() { Strings.language = AppLanguage.ZH_HANS }
    @AfterTest fun finish() { scope.cancel(); Strings.language = previous }

    private fun snapshot(
        state: QuickAddState,
        enabled: Boolean,
        checks: ComposeUiTest.() -> Unit,
    ) = runDesktopComposeUiTest(850, 600) {
        val host = SheetHostState()
        setContent {
            DeadlinerTheme(AppearancePrefs(), systemDark = false, reduceMotion = true) {
                ModalLayer(host) { QuickAddContent(state, zone, enabled, {}, {}, {}, {}) }
            }
        }
        waitForIdle()
        checks()
    }

    @Test fun emptySheetHasFixedSizeAutofocusAndExactPlaceholder() {
        for (language in AppLanguage.entries) {
            Strings.language = language
            snapshot(QuickAddState("", zone), true) {
                onNode(SemanticsMatcher.expectValue(SemanticsProperties.PaneTitle, tr("快速添加")))
                    .assertWidthIsEqualTo(460.dp).assertHeightIsEqualTo(380.dp)
                onNodeWithText(tr("快速添加")).assertIsDisplayed()
                onNodeWithTag(QuickAddTags.INPUT).assertIsFocused()
                onNodeWithText(tr("例如：明天下午3点交报告 / 每天读书"), useUnmergedTree = true).assertExists()
                onNodeWithTag(QuickAddTags.AI).assertIsNotEnabled()
                onNodeWithText(tr("AI 识别"), useUnmergedTree = true).assertExists()
                onNodeWithText(tr("复杂表达可以点「AI 识别」。识别结果只是预览，点「添加」后才保存。")).assertExists()
            }
        }
    }

    private fun invalidDeadline(): QuickAddState {
        val state = QuickAddState("报告", zone, ReferenceShots.exportClock.instant())
        state.recognize(scope, { _, _ ->
            """{"kind":"TASK","title":"报告","dueAt":"bad-clock","ready":false,"needsAI":true,"source":"AI"}"""
        }) { true }
        return state
    }

    @Test fun rendersInvalidDeadlineWarningInBothLanguagesAndThemes() {
        val state = invalidDeadline()
        val files = ReferenceShots.renderAll("frame-quickadd-invalid-deadline", 560, 450) {
            ModalLayer(SheetHostState()) { QuickAddContent(state, zone, true, {}, {}, {}, {}) }
        }
        assertEquals(4, files.size)
    }

    @Test fun longPreviewsCannotScrollTheInvalidDeadlineWarningAwayFromTheAddButton() {
        for (language in AppLanguage.entries) {
            Strings.language = language
            val state = QuickAddState("报告", zone, ReferenceShots.exportClock.instant())
            val title = "例子 Example ".repeat(120)
            state.recognize(scope, { _, _ ->
                """{"kind":"TASK","title":"$title","dueAt":"bad-clock","ready":false,"needsAI":true,"source":"AI"}"""
            }) { true }
            snapshot(state, true) {
                val warning = onNodeWithText(tr("quickAdd.invalidDeadline"))
                warning.assertIsDisplayed()
                warning.assert(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, androidx.compose.ui.semantics.LiveRegionMode.Polite))
                onNodeWithTag(QuickAddTags.ADD).assertIsEnabled().assertIsDisplayed()
            }
        }
    }

    @Test fun anInvalidDeadlineWarnsBeforeAllowingManualAddition() {
        for (language in AppLanguage.entries) {
            Strings.language = language
            val state = invalidDeadline()
            val warning = if (language == AppLanguage.EN) {
                "The deadline could not be read. Adding this task now will leave it without a deadline."
            } else "无法解析截止时间。直接添加将不设截止时间。"
            snapshot(state, true) {
                onNodeWithText(warning).assertIsDisplayed()
                onNodeWithTag(QuickAddTags.ADD).assertIsEnabled()
            }
            assertNull(QuickAddCore.taskDraft(assertNotNull(state.proposal), zone).dueAt)
            state.changeInput("报告 2", QuickAddCore.TASK)
            snapshot(state, true) {
                onNodeWithText(warning).assertDoesNotExist()
            }
        }
    }

    @Test fun disabledAndPendingRecognitionHaveDistinctControlsAndFooters() {
        val state = QuickAddState("报告", zone)
        snapshot(state, false) {
            onNodeWithTag(QuickAddTags.AI).assertDoesNotExist()
            onNodeWithText("复杂表达需要 AI（在「设置 → Lifi AI」中启用），也可以展开完整表单添加。").assertExists()
        }
        snapshot(state, true) { onNodeWithTag(QuickAddTags.AI).assertIsEnabled() }
        val gate = CompletableDeferred<String>()
        state.recognize(scope, { _, _ -> gate.await() }) { true }
        snapshot(state, true) {
            onNodeWithTag(QuickAddTags.AI).assertIsNotEnabled()
            onNodeWithText("识别中…", useUnmergedTree = true).assertExists()
        }
    }

    @Test fun emptyOrAmbiguousResponsesAndUnconfiguredServiceKeepLocalPreview() {
        val state = QuickAddState("报告", zone)
        for (count in listOf(0, 2)) {
            state.recognize(scope, { _, _ -> response(count) }) { true }
            assertEquals("报告", state.proposal?.title)
            assertFalse(state.recognizing)
            assertEquals("AI 没有识别出内容，请修改后重试或展开补充", state.message)
        }
        snapshot(state, true) {
            onNodeWithTag(QuickAddTags.MESSAGE).assertTextEquals("AI 没有识别出内容，请修改后重试或展开补充")
        }
        state.recognize(scope, { _, _ -> throw LifiException("请先在「设置 → Lifi AI」中启用并填写服务地址、模型和 API Key") }) { true }
        snapshot(state, true) {
            onNodeWithTag(QuickAddTags.MESSAGE).assertTextEquals("AI 识别失败：请先在「设置 → Lifi AI」中启用并填写服务地址、模型和 API Key")
        }
    }

    @Test fun failedSavesLeaveTheSheetOpenForRetry() {
        for (kind in listOf(QuickAddCore.TASK, QuickAddCore.HABIT)) {
            var closed = false
            val state = QuickAddState("报告", zone)
            state.changeInput("报告", kind)
            val late = CompletableDeferred<String>()
            state.recognize(scope, { _, _ -> withContext(NonCancellable) { late.await() } }) { true }
            state.add(scope, { error("任务失败") }, { error("习惯失败") }, { closed = true })
            late.complete(response(1))
            assertFalse(closed)
            assertEquals("报告", state.proposal?.title)
            assertTrue(state.canAdd)
            snapshot(state, false) {
                onNodeWithTag(QuickAddTags.MESSAGE).assertTextEquals(if (kind == QuickAddCore.TASK) "保存失败：任务失败" else "保存失败：习惯失败")
                onNodeWithTag(QuickAddTags.ADD).assertIsEnabled()
                onNodeWithTag(QuickAddTags.INPUT).assertTextContains("报告")
            }
            state.add(scope, { "id" }, { "id" }, { closed = true })
            assertTrue(closed)
        }
    }

    /** 弹窗的作用域在写入期间被取消（弹窗被移出组合）：已确认的任务仍写完，只是不再回调关闭（finding 02-03-tasks-today/2）。 */
    @Test fun cancellingTheSheetScopeDuringAddStillWritesTheConfirmedItem() {
        for (kind in listOf(QuickAddCore.TASK, QuickAddCore.HABIT)) {
            val sheet = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
            val queue = CompletableDeferred<Unit>()
            var saved = 0
            var closed = false
            val state = QuickAddState("报告", zone)
            state.changeInput("报告", kind)
            val save: suspend () -> String = { queue.await(); saved++; "id" }
            state.add(sheet, { save() }, { save() }, { closed = true })
            assertFalse(state.canAdd)
            sheet.cancel()
            queue.complete(Unit)
            assertEquals(1, saved, kind)
            assertFalse(closed)
            assertTrue(state.canAdd)
        }
    }

    @Test fun connectionChangeDiscardsPendingAndCompletedAiPreviewButKeepsInput() {
        val state = QuickAddState("报告", zone)
        var current = true
        state.recognize(scope, { _, _ -> response(1) }) { current }
        assertEquals("识别结果", state.proposal?.title)
        state.invalidateRecognition()
        assertEquals("报告", state.proposal?.title)
        val old = CompletableDeferred<String>()
        state.recognize(scope, { _, _ -> old.await() }) { current }
        current = false
        old.complete(response(1))
        assertEquals("报告", state.proposal?.title)
        assertFalse(state.recognizing)
        current = true
        val late = CompletableDeferred<String>()
        state.recognize(scope, { _, _ -> withContext(NonCancellable) { late.await() } }) { current }
        state.invalidateRecognition()
        val latest = CompletableDeferred<String>()
        state.recognize(scope, { _, _ -> latest.await() }) { current }
        late.complete(response(1))
        assertTrue(state.recognizing)
        assertEquals("报告", state.proposal?.title)
        latest.complete(response(1))
        assertEquals("识别结果", state.proposal?.title)
    }
}
