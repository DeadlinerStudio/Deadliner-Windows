package com.deadliner.windows.ui.capture

import com.deadliner.domain.habit.HabitGoalWindow
import com.deadliner.windows.PinnedSystemFormats
import com.deadliner.windows.TestCore
import com.deadliner.windows.app.AppModel
import com.deadliner.windows.core.SettingsStore
import com.deadliner.windows.platform.InMemoryCredentialStore
import com.deadliner.windows.share.TaskShareLinkTest
import com.deadliner.windows.i18n.AppLanguage
import com.deadliner.windows.i18n.Strings
import com.deadliner.windows.share.TaskShareLink
import com.deadliner.windows.stores.HabitCommandException
import com.deadliner.windows.stores.HabitCommands
import com.deadliner.windows.stores.HabitDraft
import com.deadliner.windows.stores.QuickAddCore
import com.deadliner.windows.stores.TaskDraft
import com.deadliner.windows.ui.quickadd.QuickAddLogic
import com.deadliner.windows.ui.share.ShareClipboardWatch
import com.deadliner.windows.ui.share.ShareImportText
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Rule
import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZoneOffset
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** 灵感、快速添加、分享导入里不依赖界面的规则（tests-shots §3.6、§3.8；Mac `CaptureTests.swift`、`ParityFeaturesTests.swift`）。 */
class CaptureLogicTest {
    /** 摘要、截止时间按默认时制和 en_US 断言，不随这台电脑的时间格式设置变。 */
    @get:Rule
    val formats = PinnedSystemFormats()

    private val zone: ZoneId = ZoneOffset.ofHours(1)
    private val now = Instant.parse("2026-12-08T20:30:00Z")
    private var previousLanguage = Strings.language

    @BeforeTest
    fun setUp() {
        previousLanguage = Strings.language
    }

    @AfterTest
    fun tearDown() {
        Strings.language = previousLanguage
    }

    // MARK: - 相对时间（tests-shots §3.6，Foundation 实测）

    @Test
    fun relativeTimeMatchesFoundationTable() {
        val h = 3600L
        val d = 24 * h
        val table = listOf(
            0L to ("现在" to "now"),
            5L to ("5秒钟前" to "5 seconds ago"),
            59L to ("59秒钟前" to "59 seconds ago"),
            60L to ("1分钟前" to "1 minute ago"),
            89L to ("1分钟前" to "1 minute ago"),
            90L to ("2分钟前" to "2 minutes ago"),
            120L to ("2分钟前" to "2 minutes ago"),
            600L to ("10分钟前" to "10 minutes ago"),
            3540L to ("59分钟前" to "59 minutes ago"),
            3599L to ("1小时前" to "1 hour ago"),
            5399L to ("1小时前" to "1 hour ago"),
            5400L to ("2小时前" to "2 hours ago"),
            7200L to ("2小时前" to "2 hours ago"),
            22 * h to ("22小时前" to "22 hours ago"),
            24 * h to ("昨天" to "yesterday"),
            36 * h to ("昨天" to "yesterday"),
            45 * h to ("昨天" to "yesterday"),
            48 * h to ("前天" to "2 days ago"),
            3 * d to ("3天前" to "3 days ago"),
            6 * d to ("6天前" to "6 days ago"),
            7 * d to ("上周" to "last week"),
            14 * d to ("2周前" to "2 weeks ago"),
            30 * d to ("上个月" to "last month"),
            60 * d to ("2个月前" to "2 months ago"),
            365 * d to ("去年" to "last year"),
        )
        for ((delta, expected) in table) {
            val date = now.minusSeconds(delta)
            assertEquals(expected.first, RelativeTime.format(date, now, zone, AppLanguage.ZH_HANS), "zh Δ=$delta")
            assertEquals(expected.second, RelativeTime.format(date, now, zone, AppLanguage.EN), "en Δ=$delta")
        }
    }

    @Test
    fun relativeTimeInTheFutureIsNotClamped() {
        assertEquals("10分钟后", RelativeTime.format(now.plusSeconds(600), now, zone, AppLanguage.ZH_HANS))
        assertEquals("in 10 minutes", RelativeTime.format(now.plusSeconds(600), now, zone, AppLanguage.EN))
        assertEquals("明天", RelativeTime.format(now.plusSeconds(86_400), now, zone, AppLanguage.ZH_HANS))
        assertEquals("tomorrow", RelativeTime.format(now.plusSeconds(86_400), now, zone, AppLanguage.EN))
    }

    // MARK: - 分享导入确认文字（DeadlinerApp.swift:435-441）

    @Test
    fun shareSummaryListsTitleDueSubtasksAndHint() {
        val draft = TaskDraft(
            title = "交报告",
            dueAt = Instant.parse("2026-12-09T17:00:00Z"),
            subtasks = listOf(TaskDraft.Subtask("a", "初稿", false), TaskDraft.Subtask("b", "定稿", false)),
        )
        Strings.language = AppLanguage.ZH_HANS
        assertEquals(
            "「交报告」\n截止：2026年12月9日 18:00\n2 个子任务\n添加后会打开编辑窗口，保存后才会写入。",
            ShareImportText.summary(draft, zone, AppLanguage.ZH_HANS),
        )
        Strings.language = AppLanguage.EN
        assertEquals(
            "「交报告」\nDue: Dec 9, 2026 at 6:00 PM\n2 subtasks\nAdding opens the editor; nothing is written until you save.",
            ShareImportText.summary(draft, zone, AppLanguage.EN),
        )
        Strings.language = AppLanguage.ZH_HANS
        assertEquals("「无截止」\n添加后会打开编辑窗口，保存后才会写入。", ShareImportText.summary(TaskDraft(title = "无截止"), zone))
    }

    // MARK: - 剪贴板自动识别（AppModel.swift:180-199）

    /** 剪贴板替身：每次写入变更序号加 1（Windows `GetClipboardSequenceNumber` / Mac `changeCount`），记下读了几次。 */
    private class FakeClipboard(initial: String?) {
        var sequence = 1L
        var reads = 0
        var failReads = false
        var text: String? = initial
            set(value) {
                field = value
                sequence += 1
            }

        fun watch() = ShareClipboardWatch(sequenceNumber = { sequence }, readText = { reads += 1; if (failReads) null else text })
    }

    @Test
    fun clipboardWatchOnlyReactsToChangedLinks() {
        val clipboard = FakeClipboard("${TaskShareLink.PREFIX}startup")
        val watch = clipboard.watch()
        watch.markSeen(allowRead = false)
        assertEquals(0, clipboard.reads, "有序号时记基准不读内容（开关关着也记）")
        assertNull(watch.poll(enabled = true, hasPendingShare = false, lastCopied = null), "启动前就在剪贴板里的链接不识别")
        assertEquals(0, clipboard.reads, "序号没变不读内容")

        clipboard.text = "  ${TaskShareLink.PREFIX}abc \n"
        assertNull(watch.poll(enabled = false, hasPendingShare = false, lastCopied = null), "开关关着不读")
        assertNull(watch.poll(enabled = true, hasPendingShare = true, lastCopied = null), "有待确认的分享时不处理")
        assertEquals(0, clipboard.reads)
        assertEquals("${TaskShareLink.PREFIX}abc", watch.poll(enabled = true, hasPendingShare = false, lastCopied = null), "待确认关掉后再识别，去首尾空白")
        assertNull(watch.poll(enabled = true, hasPendingShare = false, lastCopied = null), "同一内容只识别一次")
        assertEquals(1, clipboard.reads)

        clipboard.text = "${TaskShareLink.PREFIX}abc"
        assertEquals("${TaskShareLink.PREFIX}abc", watch.poll(enabled = true, hasPendingShare = false, lastCopied = null), "重新复制同一条链接也识别（序号变了）")

        clipboard.text = "普通文字"
        assertNull(watch.poll(enabled = true, hasPendingShare = false, lastCopied = null))
        clipboard.text = "${TaskShareLink.PREFIX}mine"
        assertNull(watch.poll(enabled = true, hasPendingShare = false, lastCopied = "${TaskShareLink.PREFIX}mine"), "本机刚复制的跳过")

        clipboard.text = "${TaskShareLink.PREFIX}manual"
        watch.markSeen()
        assertNull(watch.poll(enabled = true, hasPendingShare = false, lastCopied = null), "手动导入后不再自动弹出")
    }

    @Test
    fun clipboardWatchDoesNotRepeatAfterFailedRead() {
        val clipboard = FakeClipboard(null)
        val watch = clipboard.watch()
        watch.markSeen()
        clipboard.text = "${TaskShareLink.PREFIX}x"
        assertEquals("${TaskShareLink.PREFIX}x", watch.poll(enabled = true, hasPendingShare = false, lastCopied = null))
        // 之后一次读失败（剪贴板被占用）不改基准：下次回到前台不会把已经处理过的链接当成新的。
        clipboard.failReads = true
        assertNull(watch.poll(enabled = true, hasPendingShare = false, lastCopied = null))
        clipboard.failReads = false
        assertNull(watch.poll(enabled = true, hasPendingShare = false, lastCopied = null), "同一内容不再弹出")
    }

    @Test
    fun clipboardWatchFallsBackToTextWithoutSequenceNumber() {
        var clipboard: String? = "${TaskShareLink.PREFIX}startup"
        var reads = 0
        val watch = ShareClipboardWatch(sequenceNumber = { null }, readText = { reads += 1; clipboard })
        watch.markSeen(allowRead = false)
        assertEquals(0, reads, "开关关着启动时不读")
        assertEquals("${TaskShareLink.PREFIX}startup", watch.poll(enabled = true, hasPendingShare = false, lastCopied = null), "没有基准时当前文字算新内容")
        assertNull(watch.poll(enabled = true, hasPendingShare = false, lastCopied = null))
        clipboard = null
        assertNull(watch.poll(enabled = true, hasPendingShare = false, lastCopied = null), "读不到当作没变")
        clipboard = "${TaskShareLink.PREFIX}startup"
        assertNull(watch.poll(enabled = true, hasPendingShare = false, lastCopied = null))
        clipboard = "${TaskShareLink.PREFIX}next"
        watch.markSeen()
        assertNull(watch.poll(enabled = true, hasPendingShare = false, lastCopied = null), "手动导入后不再自动弹出")
    }

    /** 回到前台时经 AppModel 识别：开关开着、剪贴板变成分享链接 → 后台解析后放进 pendingShare（AppModel.swift:180-199）。 */
    @Test
    fun activationDetectsClipboardShareLinkThroughAppModel() = runBlocking {
        val core = TestCore.open()
        val settings = SettingsStore(core.databasePath.resolveSibling(SettingsStore.FILE_NAME))
        // 开关关着启动、之后才打开：启动前就在剪贴板里的链接仍不识别（Mac 启动时不管开关都记下 changeCount，AppModel.swift:65）。
        val clipboard = FakeClipboard(TaskShareLinkTest.ANDROID_LINK)
        val model = AppModel(settings, core, InMemoryCredentialStore(), clipboard.watch())
        try {
            settings.putBoolean(ShareClipboardWatch.SETTING_KEY, true)
            model.onActivated()
            delay(200)
            assertNull(model.pendingShare, "启动时已在剪贴板里的链接不识别")
            assertEquals(0, clipboard.reads, "剪贴板没变时不读内容")
            clipboard.text = " ${TaskShareLinkTest.ANDROID_LINK}\n"
            model.onActivated()
            withTimeout(10_000) { while (model.pendingShare?.draft == null) delay(20) }
            assertEquals("示例：交实验报告", model.pendingShare?.draft?.title)
            model.pendingShare = null
            model.onActivated()
            delay(200)
            assertNull(model.pendingShare, "同一内容不再弹出")
            settings.putBoolean(ShareClipboardWatch.SETTING_KEY, false)
            clipboard.text = "${TaskShareLink.PREFIX}?v=2"
            model.onActivated()
            delay(200)
            assertNull(model.pendingShare, "开关关掉后不识别")
        } finally {
            model.close()
            core.close()
        }
    }

    // MARK: - 快速添加（tests-shots §3.8；QuickAddSheet.swift、LifiSettings.swift:142-166）

    @Test
    fun habitProposalConvertsToDraftAndSummary() {
        val weekly = assertNotNull(
            QuickAddCore.decode("""{"kind":"HABIT","title":" 跑步 ","period":"WEEKLY","targetCount":3,"reminderTime":"07:30","weekdaysMask":0}"""),
        )
        val draft = QuickAddLogic.habitDraft(weekly)
        assertEquals("跑步", draft.name)
        assertEquals(HabitGoalWindow.WEEK, draft.goalWindow)
        assertEquals(3, draft.targetCount)
        assertEquals(HabitDraft.ALL_WEEKDAYS, draft.weekdaysMask, "超出 1…127 的掩码不采用")
        assertTrue(draft.reminderEnabled)
        assertEquals(LocalTime.of(7, 30), draft.reminderTime)
        Strings.language = AppLanguage.ZH_HANS
        assertEquals("每周 3 次 · 提醒 07:30", QuickAddLogic.habitSummary(draft, AppLanguage.ZH_HANS))
        Strings.language = AppLanguage.EN
        assertEquals("Weekly 3 times · Reminder 7:30 AM", QuickAddLogic.habitSummary(draft, AppLanguage.EN))

        Strings.language = AppLanguage.ZH_HANS
        val plain = QuickAddLogic.habitDraft(assertNotNull(QuickAddCore.decode("""{"kind":"HABIT","title":"读书","targetCount":0,"period":"x"}""")))
        assertEquals("每个执行日 1 次", QuickAddLogic.habitSummary(plain))
        assertFalse(plain.reminderEnabled)
    }

    @Test
    fun reminderTimeParsingFollowsSwift() {
        assertEquals(LocalTime.of(7, 5), QuickAddLogic.reminderTime("07:05"))
        assertEquals(LocalTime.of(21, 0), QuickAddLogic.reminderTime("21:00:30"))
        assertEquals(LocalTime.of(8, 15), QuickAddLogic.reminderTime("x:8:15"), "读不出整数的段被跳过")
        assertNull(QuickAddLogic.reminderTime("7"))
        assertNull(QuickAddLogic.reminderTime("25:00"))
        assertNull(QuickAddLogic.reminderTime(" 7:30"), "Swift Int(\" 7\") 为 nil")
    }

    @Test
    fun canAddNeedsTitleAndValidHabit() {
        assertFalse(QuickAddLogic.canAdd(null))
        assertFalse(QuickAddLogic.canAdd(QuickAddCore.decode("""{"kind":"TASK","title":" \t"}""")))
        assertTrue(QuickAddLogic.canAdd(QuickAddCore.decode("""{"kind":"TASK","title":"交报告"}""")))
        assertTrue(QuickAddLogic.canAdd(QuickAddCore.decode("""{"kind":"HABIT","title":"读书"}""")))
        // 标题只有换行：去空格后非空，但习惯名称去空白后为空 → 校验不过（任务则可以添加，同 Mac）。
        assertFalse(QuickAddLogic.canAdd(QuickAddCore.decode("""{"kind":"HABIT","title":"\n"}""")))
        assertTrue(QuickAddLogic.canAdd(QuickAddCore.decode("""{"kind":"TASK","title":"\n"}""")))
        val parsed = QuickAddCore.parse("每天读书", QuickAddCore.TASK, zone)
        assertTrue(parsed != null && QuickAddCore.isHabit(parsed) && QuickAddLogic.canAdd(parsed), "规则识别出习惯，校验通过")
    }

    @Test
    fun dueTextUsesFoundationPatterns() {
        val due = Instant.parse("2026-12-09T17:00:00Z")
        assertEquals("2026年12月9日 周三 18:00", QuickAddLogic.due(due, zone, AppLanguage.ZH_HANS))
        assertEquals("Wed, Dec 9, 2026 at 6:00 PM", QuickAddLogic.due(due, zone, AppLanguage.EN))
    }

    // MARK: - 习惯新建（HabitCommands.swift:79-122）

    @Test
    fun habitCommandsCreateValidatesAndWrites() = runBlocking {
        val core = TestCore.open()
        try {
            var changes = 0
            val commands = HabitCommands(core.database) { changes += 1 }
            Strings.language = AppLanguage.ZH_HANS
            val error = assertFailsWith<HabitCommandException> { commands.save(HabitDraft(name = "  ")) }
            assertEquals("名称不能为空", error.message)
            assertEquals(0, changes)

            val uid = commands.save(HabitDraft(name = " 读书 ", note = " 每晚 ", reminderEnabled = true, reminderTime = LocalTime.of(21, 5)))
            assertEquals(1, changes)
            val habit = assertNotNull(core.database.habits.find(uid))
            assertEquals("读书", habit.name)
            assertEquals("每晚", habit.description)
            assertEquals("21:05", habit.reminder?.localTime)
            assertEquals(HabitDraft.ALL_WEEKDAYS, habit.schedule.weekdaysMask)
            assertEquals(0xFF336699.toInt(), HabitCommands.argb("#336699"))
            assertNull(HabitCommands.argb("#12345"))
        } finally {
            core.close()
        }
    }
}
