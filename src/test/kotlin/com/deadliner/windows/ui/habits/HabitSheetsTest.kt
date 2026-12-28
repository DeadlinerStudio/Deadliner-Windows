package com.deadliner.windows.ui.habits

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.runDesktopComposeUiTest
import com.deadliner.domain.focus.FocusTimerCommand
import com.deadliner.domain.focus.FocusTimerMode
import com.deadliner.domain.focus.FocusTimerOutcome
import com.deadliner.domain.habit.HabitStatus
import com.deadliner.windows.ReferenceShots
import com.deadliner.windows.TestCore
import com.deadliner.windows.app.AppModel
import com.deadliner.windows.app.LocalClock
import com.deadliner.windows.app.MainContent
import com.deadliner.windows.app.Page
import com.deadliner.windows.core.SettingsStore
import com.deadliner.windows.i18n.AppLanguage
import com.deadliner.windows.i18n.Strings
import com.deadliner.windows.platform.InMemoryCredentialStore
import com.deadliner.windows.stores.HabitDraft
import com.deadliner.windows.stores.HabitItem
import com.deadliner.windows.stores.HabitListStore
import com.deadliner.windows.theme.AppearancePrefs
import com.deadliner.windows.theme.DeadlinerTheme
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** 习惯的删除确认、「操作失败」与编辑请求（`HabitSheetsHost`，Mac `HabitSheets`）。真实的 AppModel 与临时库。 */
@OptIn(ExperimentalTestApi::class)
class HabitSheetsTest {
    private val core = TestCore.open()
    private val model = AppModel(SettingsStore(core.databasePath.resolveSibling(SettingsStore.FILE_NAME)), core, InMemoryCredentialStore())
    private val scope = CoroutineScope(Dispatchers.Default + SupervisorJob())
    private var previousLanguage = Strings.language

    @BeforeTest
    fun setUp() {
        previousLanguage = Strings.language
        Strings.language = AppLanguage.ZH_HANS
        model.page = Page.TODAY
    }

    @AfterTest
    fun tearDown() {
        scope.cancel()
        Strings.language = previousLanguage
        model.close()
        core.close()
    }

    private fun ComposeUiTest.show() {
        setContent {
            CompositionLocalProvider(LocalClock provides ReferenceShots.exportClock) {
                DeadlinerTheme(AppearancePrefs(), systemDark = false) { MainContent(model, AppearancePrefs()) }
            }
        }
    }

    private fun save(name: String): HabitItem = runBlocking {
        val uid = model.habitCommands.save(HabitDraft(name = name))
        HabitItem(id = uid, name = name, doneCount = 0, targetCount = 1)
    }

    private fun isDeleted(uid: String) = core.database.habits.find(uid)?.isDeleted == true

    @Test
    fun createsChecksAndFiltersAHabitFromTheMainPage() = runDesktopComposeUiTest(1280, 760) {
        model.page = Page.HABITS
        model.habitList.start()
        show()
        val today = model.today()
        waitUntil(timeoutMillis = 5_000) { model.habitList.state.value.selectedDate == today.toString() }
        onNodeWithTag(HabitsPageTags.TODAY).assertIsNotEnabled()
        onNodeWithTag(HabitsPageTags.NEW_HABIT).performClick()
        onNodeWithContentDescription("名称").performTextReplacement("午间散步")
        onNodeWithText("保存").performClick()
        waitUntil(timeoutMillis = 5_000) { model.habitList.state.value.dailyHabits.any { it.name == "午间散步" } }
        val id = model.habitList.state.value.dailyHabits.single { it.name == "午间散步" }.id
        onNodeWithTag(HabitTags.action(id)).performClick()
        waitUntil(timeoutMillis = 5_000) { model.habitList.state.value.dailyHabits.single { it.id == id }.isCompleted }
        onNodeWithTag(HabitsPageTags.PREVIOUS_WEEK).performClick()
        waitUntil(timeoutMillis = 5_000) { model.habitList.state.value.selectedDate == today.minusWeeks(1).toString() }
        onNodeWithTag(HabitsPageTags.TODAY).assertIsEnabled().performClick()
        waitUntil(timeoutMillis = 5_000) { model.habitList.state.value.selectedDate == today.toString() }
        onNodeWithTag(HabitsPageTags.SEARCH).performTextReplacement("没有匹配")
        onNodeWithText("没有找到匹配的习惯").assertExists()
        onNodeWithTag(HabitTags.card(id)).assertDoesNotExist()
    }

    @Test
    fun deleteAsksFirstAndDeletesAfterConfirmation() = runDesktopComposeUiTest(1280, 760) {
        val habit = save("冥想")
        show()
        HabitRowActions.of(model, scope).delete(habit)
        waitForIdle()
        onNodeWithText("确定要删除习惯「冥想」吗？").assertExists()
        onNodeWithText("打卡记录会一并删除。启用同步后，删除也会同步到手机。").assertExists()
        // 只记下待删除，还没有删。
        assertTrue(!isDeleted(habit.id))
        onNodeWithText("删除").performClick()
        waitUntil(timeoutMillis = 5_000) { isDeleted(habit.id) }
        waitForIdle()
        onNodeWithText("确定要删除习惯「冥想」吗？").assertDoesNotExist()
        assertNull(model.habitList.pendingDelete)
        assertNull(model.habitList.actionError)
    }

    @Test
    fun cancelAndEscapeKeepTheHabit() = runDesktopComposeUiTest(1280, 760) {
        val habit = save("跑步")
        show()
        model.habitList.pendingDelete = habit
        waitForIdle()
        onNodeWithText("取消").performClick()
        waitForIdle()
        assertNull(model.habitList.pendingDelete)
        onNodeWithText("确定要删除习惯「跑步」吗？").assertDoesNotExist()

        model.habitList.pendingDelete = habit
        waitForIdle()
        onNodeWithText("确定要删除习惯「跑步」吗？").assertExists()
        onRoot().performKeyInput { pressKey(Key.Escape) }
        waitForIdle()
        assertNull(model.habitList.pendingDelete)
        assertTrue(!isDeleted(habit.id))
    }

    /** 归档一个本机还不知道的计时中的习惯（CLI 刚开始）：Core 拒绝，「操作失败」提示「请先结束正在进行的专注」（gaps G8）。 */
    @Test
    fun archivingAHabitInAnUnseenFocusShowsActionFailed() = runDesktopComposeUiTest(1280, 760) {
        val habit = save("冥想")
        val cli = core.database.createFocusTimerService()
        @Suppress("DEPRECATION") // Core 的 JVM 签名用的是 kotlinx.datetime.Instant
        val now = kotlinx.datetime.Instant.fromEpochMilliseconds(System.currentTimeMillis())
        assertEquals(FocusTimerOutcome.APPLIED, cli.execute(FocusTimerCommand.StartHabit(habit.id, FocusTimerMode.STOPWATCH, null), now).outcome)
        show()
        HabitRowActions.of(model, scope).archive(habit)
        waitUntil(timeoutMillis = 5_000) { model.habitList.actionError != null }
        waitForIdle()
        onNodeWithText("操作失败").assertExists()
        onNodeWithText("请先结束正在进行的专注").assertExists()
        onNodeWithText("好").performClick()
        waitForIdle()
        assertNull(model.habitList.actionError)
        onNodeWithText("操作失败").assertDoesNotExist()
        assertEquals(HabitStatus.ACTIVE, core.database.habits.find(habit.id)?.status)

        // 删除也一样：确认后 Core 拒绝，提示同一句。
        model.habitList.pendingDelete = habit
        waitForIdle()
        onNodeWithText("删除").performClick()
        waitUntil(timeoutMillis = 5_000) { model.habitList.actionError != null }
        waitForIdle()
        onNodeWithText("请先结束正在进行的专注").assertExists()
        assertTrue(!isDeleted(habit.id))
    }

    @Test
    fun archiveSucceedsAndMissingHabitsReportTheCoreMessage() = runDesktopComposeUiTest(1280, 760) {
        val habit = save("读书")
        show()
        val actions = HabitRowActions.of(model, scope)
        actions.archive(habit)
        waitUntil(timeoutMillis = 5_000) { core.database.habits.find(habit.id)?.status == HabitStatus.ARCHIVED }
        assertNull(model.habitList.actionError)
        actions.archive(HabitItem(id = "missing", name = "?", doneCount = 0, targetCount = 1))
        waitUntil(timeoutMillis = 5_000) { model.habitList.actionError != null }
        waitForIdle()
        onNodeWithText("习惯不存在，可能已在其他设备上删除").assertExists()
    }

    /**
     * Mac 的弹窗分别挂在今天页 / 习惯页上：离开页面就消失，SwiftUI 同时把 `pendingDelete` / `actionError` 写回 nil，
     * 回来也不再出现（macOS 27 上用小程序实测）。
     */
    @Test
    fun leavingTheHabitPagesDismissesTheSheets() = runDesktopComposeUiTest(1280, 760) {
        val habit = save("冥想")
        show()
        model.habitList.pendingDelete = habit
        model.habitList.actionError = "示例错误"
        waitForIdle()
        onNodeWithText("确定要删除习惯「冥想」吗？").assertExists()
        model.page = Page.TASKS
        waitForIdle()
        assertNull(model.habitList.pendingDelete)
        assertNull(model.habitList.actionError)
        onNodeWithText("确定要删除习惯「冥想」吗？").assertDoesNotExist()

        // 习惯页同样挂着这些弹窗。
        model.page = Page.HABITS
        model.habitList.actionError = "示例错误"
        waitForIdle()
        onNodeWithText("示例错误").assertExists()
        assertTrue(!isDeleted(habit.id))

        // 今天页与习惯页之间互切也算离开（Mac 是两个页面各自的弹窗）。
        model.habitList.actionError = null
        model.habitList.pendingDelete = habit
        waitForIdle()
        onNodeWithText("确定要删除习惯「冥想」吗？").assertExists()
        model.page = Page.TODAY
        waitForIdle()
        assertNull(model.habitList.pendingDelete)
        onNodeWithText("确定要删除习惯「冥想」吗？").assertDoesNotExist()
    }

    /** 离开之后才到的出错提示（切页面后归档才失败）留着，回到「今天」页时显示（SwiftUI 实测相同）。 */
    @Test
    fun anErrorArrivingAfterLeavingShowsOnReturn() = runDesktopComposeUiTest(1280, 760) {
        show()
        waitForIdle()
        model.page = Page.TASKS
        waitForIdle()
        model.habitList.actionError = "示例错误"
        waitForIdle()
        onNodeWithText("示例错误").assertDoesNotExist()
        model.page = Page.TODAY
        waitForIdle()
        onNodeWithText("示例错误").assertExists()
    }

    /** 同一个整窗宿主支持从今天页编辑已有习惯，也支持从灵感页预填新习惯。 */
    @Test
    fun savesAnExistingHabitAndCanCancelAPrefilledDraftFromAnotherPage() = runDesktopComposeUiTest(1280, 760) {
        val habit = save("喝水")
        show()
        val store: HabitListStore = model.habitList
        runBlocking { store.open(habit, model.habitCommands) }
        assertNotNull(store.editor)
        assertEquals("喝水", store.editor?.draft?.name)
        waitForIdle()
        onNodeWithText("编辑习惯").assertExists()
        onNodeWithContentDescription("名称").performTextReplacement("散步")
        onNodeWithText("保存").performClick()
        waitUntil(timeoutMillis = 5_000) { store.editor == null }
        assertEquals("散步", runBlocking { model.habitCommands.draft(habit.id) }?.name)
        assertNull(store.actionError)
        model.page = Page.CAPTURE
        model.openHabitEditor(HabitDraft(name = "喝水"))
        waitForIdle()
        onNodeWithText("新建习惯").assertExists()
        onNodeWithText("取消").performClick()
        waitForIdle()
        assertNull(store.editor)
    }
}
