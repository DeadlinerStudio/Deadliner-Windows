package com.deadliner.windows.ui.lifi

import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.test.runDesktopComposeUiTest
import androidx.compose.ui.test.withKeyDown
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import com.deadliner.windows.i18n.AppLanguage
import com.deadliner.windows.i18n.Strings
import com.deadliner.windows.i18n.tr
import com.deadliner.windows.lifi.HabitProposal
import com.deadliner.windows.lifi.LifiChatMessage
import com.deadliner.windows.lifi.LifiChatMessage.Kind
import com.deadliner.windows.lifi.LifiChatState
import com.deadliner.windows.lifi.TaskProposal
import com.deadliner.windows.stores.HabitDraft
import com.deadliner.windows.stores.TaskDraft
import com.deadliner.windows.theme.AppearancePrefs
import com.deadliner.windows.theme.DeadlinerTheme
import com.deadliner.windows.today.LifiApproval
import com.deadliner.windows.today.LifiMarkdown
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

internal class ChatFixture(initial: LifiChatState = LifiChatState()) {
    var state by mutableStateOf(initial)
    var draft by mutableStateOf("")
    var enabled by mutableStateOf(true)
    var available by mutableStateOf(true)
    val sent = mutableListOf<String>()
    var settingsOpens = 0
    var stops = 0
    var newChats = 0
    val approvals = mutableListOf<Pair<String, LifiApproval>>()
    val tasks = mutableListOf<Pair<String, String>>()
    val habits = mutableListOf<Pair<String, String>>()
    val all = mutableListOf<String>()
    val actions = LifiChatActions(
        send = { sent += it }, stop = { stops++ }, newChat = { newChats++; state = LifiChatState() },
        resolve = { id, answer -> approvals += id to answer }, toggleTask = { m, p -> tasks += m to p },
        toggleHabit = { m, p -> habits += m to p }, addAllTasks = { all += it }, openSettings = { settingsOpens++ },
    )
}

@OptIn(ExperimentalTestApi::class)
class LifiChatTest {
    private val savedLanguage = Strings.language
    @AfterTest fun restore() { Strings.language = savedLanguage }

    private fun ComposeUiTest.show(fixture: ChatFixture) {
        setContent {
            DeadlinerTheme(AppearancePrefs(), systemDark = false, reduceMotion = true) {
                LifiChatContent(fixture.state, fixture.draft, { fixture.draft = it }, fixture.enabled, fixture.available, fixture.actions)
            }
        }
    }

    @Test
    fun welcomeExamplesSettingsAndBuildAvailability() = runDesktopComposeUiTest(480, 640) {
        val chat = ChatFixture().apply { enabled = false; draft = "existing draft" }
        show(chat)
        onNodeWithTag(LifiChatTags.INPUT).assertIsFocused()
        onNodeWithTag(LifiChatTags.SETTINGS).performClick()
        onNodeWithTag(LifiChatTags.example(2)).performClick()
        assertEquals(1, chat.settingsOpens)
        assertEquals(listOf(tr("这周有什么快到期的任务？")), chat.sent)
        assertEquals("existing draft", chat.draft)
        runOnIdle { chat.available = false }
        onNodeWithText(tr("当前构建未包含 Lifi AI。")).assertIsDisplayed()
        onNodeWithTag(LifiChatTags.SETTINGS).assertDoesNotExist()
        onNodeWithTag(LifiChatTags.example(0)).assertIsEnabled()
        runOnIdle { chat.available = true; chat.enabled = true }
        onNodeWithText(tr("还没有启用 Lifi AI。")).assertDoesNotExist()
    }

    @Test
    fun composerKeyboardStopAndNewChat() = runDesktopComposeUiTest(480, 640) {
        val chat = ChatFixture()
        show(chat)
        val input = onNodeWithTag(LifiChatTags.INPUT)
        input.performTextInput("   ")
        onNodeWithTag(LifiChatTags.SEND).assertIsNotEnabled()
        input.performTextClearance()
        input.performTextInput("first")
        input.performKeyInput { withKeyDown(Key.ShiftLeft) { pressKey(Key.Enter) } }
        input.performTextInput("second")
        assertEquals("first\nsecond", chat.draft)
        input.performKeyInput { pressKey(Key.Enter) }
        assertEquals("", chat.draft)
        input.performTextInput("third")
        input.performKeyInput { withKeyDown(Key.CtrlLeft) { pressKey(Key.Enter) } }
        input.performTextInput("pasted\nseveral\nlines")
        assertEquals(listOf("first\nsecond", "third"), chat.sent)
        input.performKeyInput { pressKey(Key.NumPadEnter) }
        assertEquals("pasted\nseveral\nlines", chat.sent.last())

        runOnIdle { chat.state = LifiChatState(listOf(LifiChatMessage(Kind.User("hello"))), isRunning = true, status = "Working…") }
        onNodeWithTag(LifiChatTags.STATUS).assertIsDisplayed()
        onNodeWithTag(LifiChatTags.SEND).assertDoesNotExist()
        input.performTextInput("while replying")
        input.performKeyInput { pressKey(Key.Enter) }
        // A56 b: Enter during a reply does nothing. The typed text stays, without an added line break.
        assertEquals("while replying", chat.draft)
        input.assertTextEquals("while replying")
        assertEquals(3, chat.sent.size)
        input.performKeyInput { pressKey(Key.NumPadEnter) }
        assertEquals("while replying", chat.draft)
        assertEquals(3, chat.sent.size)
        onNodeWithTag(LifiChatTags.STOP).performClick()
        onNodeWithTag(LifiChatTags.NEW_CHAT).performClick()
        assertEquals(1, chat.stops)
        assertEquals(1, chat.newChats)
        input.assertIsFocused()
        onNodeWithTag(LifiChatTags.WELCOME).assertIsDisplayed()
    }

    @Test
    fun enterLetsTheInputMethodFinishComposing() = runDesktopComposeUiTest(480, 640) {
        val composing = TextFieldValue("zhong", composition = TextRange(0, 5))
        var wouldSend: Boolean? = null
        setContent {
            Box(Modifier.testTag("ime").onPreviewKeyEvent { event ->
                if (event.type == KeyEventType.KeyDown) wouldSend = isLifiSubmit(event, composing)
                false
            }.focusable())
        }
        val field = onNodeWithTag("ime")
        field.requestFocus()
        field.performKeyInput { pressKey(Key.Enter) }
        assertEquals(false, wouldSend)
    }

    @Test
    fun readApprovalWrapsInEnglishAtMinimumWidthAndWritesAlwaysAsk() = runDesktopComposeUiTest(420, 480) {
        Strings.language = AppLanguage.EN
        val read = Kind.Approval("read", "允许读取任务列表？", "Open tasks", isRead = true)
        val write = Kind.Approval("write", "Change deadline?", "", isRead = false)
        val chat = ChatFixture(LifiChatState(listOf(LifiChatMessage(read, "message1"), LifiChatMessage(write, "message2"))))
        show(chat)
        val buttons = LifiApproval.entries.map { answer -> onNodeWithTag(LifiChatTags.approval("read", answer)) }
        for (button in buttons) {
            button.assertIsDisplayed().performClick()
            val bounds = button.getBoundsInRoot()
            assertTrue(bounds.left >= 16.dp && bounds.right <= 404.dp, bounds.toString())
        }
        assertTrue(buttons.last().getBoundsInRoot().top > buttons.first().getBoundsInRoot().top)
        assertEquals(LifiApproval.entries.map { "read" to it }, chat.approvals)
        onNodeWithTag(LifiChatTags.approval("write", LifiApproval.ALWAYS)).assertDoesNotExist()
        onNodeWithTag(LifiChatTags.approval("write", LifiApproval.SESSION)).assertDoesNotExist()
        onNodeWithTag(LifiChatTags.approval("write", LifiApproval.DENY)).performClick()
        runOnIdle { chat.state = chat.state.copy(messages = listOf(LifiChatMessage(read.copy(resolved = "Allowed once"), "message1"))) }
        onNodeWithText("Allowed once").assertIsDisplayed()
        onNodeWithTag(LifiChatTags.approval("read", LifiApproval.ONCE)).assertDoesNotExist()
    }

    @Test
    fun forcedReadOnlyOffersOnceOrDeny() = runDesktopComposeUiTest(420, 480) {
        val read = Kind.Approval("forced", "Read tasks?", "", isRead = true, canRemember = false)
        val chat = ChatFixture(LifiChatState(listOf(LifiChatMessage(read))))
        show(chat)
        onNodeWithTag(LifiChatTags.approval("forced", LifiApproval.ALWAYS)).assertDoesNotExist()
        onNodeWithTag(LifiChatTags.approval("forced", LifiApproval.SESSION)).assertDoesNotExist()
        onNodeWithTag(LifiChatTags.approval("forced", LifiApproval.ONCE)).assertIsDisplayed().performClick()
        onNodeWithTag(LifiChatTags.approval("forced", LifiApproval.DENY)).assertIsDisplayed().performClick()
        assertEquals(listOf("forced" to LifiApproval.ONCE, "forced" to LifiApproval.DENY), chat.approvals)
    }

    @Test
    fun proposalsDispatchByIdAndRespectInFlightSaves() = runDesktopComposeUiTest(480, 640) {
        val items = listOf(TaskProposal(TaskDraft(title = "Task A"), id = "a"), TaskProposal(TaskDraft(title = "Task B"), "old", "b"))
        val habit = HabitProposal(HabitDraft(name = "Habit"), id = "h")
        val chat = ChatFixture(LifiChatState(listOf(LifiChatMessage(Kind.Tasks(items), "mt"), LifiChatMessage(Kind.Habits(listOf(habit)), "mh"))))
        show(chat)
        onNodeWithTag(LifiChatTags.addAll("mt")).performClick()
        onNodeWithTag(LifiChatTags.proposal("a")).performClick()
        onNodeWithTag(LifiChatTags.proposal("b")).performClick()
        onNodeWithTag(LifiChatTags.proposal("h")).performClick()
        assertEquals(listOf("mt"), chat.all)
        assertEquals(listOf("mt" to "a", "mt" to "b"), chat.tasks)
        assertEquals(listOf("mh" to "h"), chat.habits)
        runOnIdle { chat.state = chat.state.copy(busyProposals = setOf("a", "h")) }
        onNodeWithTag(LifiChatTags.proposal("a")).assertIsNotEnabled()
        onNodeWithTag(LifiChatTags.proposal("h")).assertIsNotEnabled()
        onNodeWithTag(LifiChatTags.addAll("mt")).assertIsNotEnabled()
        onNodeWithTag(LifiChatTags.proposal("b")).assertIsEnabled()
        runOnIdle { chat.state = LifiChatState(listOf(LifiChatMessage(Kind.Tasks(items.map { it.copy(addedUid = "done") }), "mt"))) }
        onNodeWithTag(LifiChatTags.addAll("mt")).assertDoesNotExist()
    }

    @Test
    fun openingKeepsPositionAndOnlyNewMessagesScroll() = runDesktopComposeUiTest(420, 480) {
        val history = (0..35).map { LifiChatMessage(Kind.User("message-$it")) }
        val chat = ChatFixture(LifiChatState(history))
        show(chat)
        onNodeWithText("message-0").assertIsDisplayed()
        onNodeWithText("message-35").assertDoesNotExist()
        val latest = LifiChatMessage(Kind.Assistant("first line"))
        runOnIdle { chat.state = LifiChatState(history + latest, true, "thinking") }
        onNodeWithText("first line").assertIsDisplayed()
        val previous = onNodeWithText("message-34").getBoundsInRoot().top
        runOnIdle {
            val streamed = latest.copy(kind = Kind.Assistant((1..25).joinToString("\n") { "line-$it" }))
            chat.state = LifiChatState(history + streamed, true, "thinking")
        }
        assertEquals(previous, onNodeWithText("message-34").getBoundsInRoot().top)
    }

    @Test
    fun assistantMarkdownPreservesHeadingsListsAndWhitespaceAndFiltersLinks() {
        val raw = "# Title\n- **item**\n\n50%% [safe](https://example.com) [script](javascript:alert)"
        val reply = lifiReplyText(LifiMarkdown.inlineRuns(raw), Color.Blue)
        assertEquals("# Title\n- item\n\n50%% safe script", reply.text)
        assertEquals(1, reply.getLinkAnnotations(0, reply.length).size)
    }
}
