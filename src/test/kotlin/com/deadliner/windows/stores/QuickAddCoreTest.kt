package com.deadliner.windows.stores

import com.deadliner.windows.i18n.AppLanguage
import com.deadliner.windows.i18n.Strings
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * 快速添加的本地识别与提案 → 草稿（Mac `ParityFeaturesTests.swift:290-311`；向量见 quickadd 笔记 §1.7，
 * 时刻固定为 2026-12-09T02:00Z（周三），时区 Asia/Shanghai）。
 */
class QuickAddCoreTest {
    private val shanghai = ZoneId.of("Asia/Shanghai")
    private val now = Instant.parse("2026-12-09T02:00:00Z")
    private var previousLanguage = Strings.language

    @BeforeTest
    fun setUp() {
        previousLanguage = Strings.language
        Strings.language = AppLanguage.ZH_HANS
    }

    @AfterTest
    fun tearDown() {
        Strings.language = previousLanguage
    }

    private fun parse(text: String, kind: String = QuickAddCore.TASK) = assertNotNull(QuickAddCore.parse(text, kind, shanghai, now))

    private fun local(text: String, zone: ZoneId = ZoneId.systemDefault()): Instant = LocalDateTime.parse(text).atZone(zone).toInstant()

    @Test
    fun parsesTaskSentences() {
        val report = parse("明天下午3点交报告")
        assertEquals("TASK", report.kind)
        assertEquals("交报告", report.title)
        assertEquals("2026-12-10T15:00", report.dueAt)
        assertTrue(report.ready)
        assertFalse(report.needsAI)
        assertNull(QuickAddCore.message(report))
        assertEquals(local("2026-12-10T15:00", shanghai), QuickAddCore.taskDraft(report, shanghai).dueAt)
        assertNull(QuickAddCore.taskDraft(report, shanghai).startAt, "快速添加的任务没有开始时间")

        assertNull(parse("交报告").dueAt, "只有标题时不造截止时间")
        assertEquals("2026-12-20T23:59", parse("12月20日 交实验报告").dueAt)
        assertEquals("组会" to "2026-12-14T09:30", parse("下周一 9:30 组会").let { it.title to it.dueAt })
        assertEquals("call mom" to "2026-12-10T03:00", parse("tomorrow 3:00 call mom").let { it.title to it.dueAt })
    }

    @Test
    fun parsesHabitsAndIncompleteSentences() {
        val habit = parse("每天读书")
        assertTrue(QuickAddCore.isHabit(habit))
        assertEquals("读书", habit.title)
        assertEquals("DAILY", habit.period)
        assertEquals(1, habit.targetCount)
        assertEquals(127, habit.weekdaysMask)

        val weekly = parse("每周3次 力量训练", QuickAddCore.HABIT)
        assertEquals("WEEKLY" to 3, weekly.period to weekly.targetCount)

        val vague = parse("睡前读书")
        assertFalse(vague.ready)
        assertTrue(vague.needsAI)
        assertEquals("需要 AI 识别，或展开后补充", QuickAddCore.message(vague), "Core 的中文提示原样显示")

        val onlyDate = parse("明天")
        assertEquals("", onlyDate.title)
        assertEquals("2026-12-10T23:59", onlyDate.dueAt)
    }

    @Test
    fun blankInputHasNoProposal() {
        assertNull(QuickAddCore.parse("  \n ", QuickAddCore.TASK, shanghai, now))
        assertNull(QuickAddCore.parse("", QuickAddCore.TASK))
        assertNull(QuickAddCore.message(null))
    }

    @Test
    fun realClockPathUsesParseJson() {
        // 不注入时刻时走 Core 的 parseJson（只检查与日期无关的部分）。
        val p = assertNotNull(QuickAddCore.parse("明天下午3点交报告", QuickAddCore.TASK, shanghai))
        assertEquals("交报告", p.title)
        assertTrue(p.dueAt!!.endsWith("T15:00"))
    }

    @Test
    fun decodesProposalJsonLikeMac() {
        val task = assertNotNull(QuickAddCore.decode("""{"kind":"TASK","title":"交报告","dueAt":"2026-11-20T15:00","note":"","ready":true,"source":"AI"}"""))
        val draft = QuickAddCore.taskDraft(task)
        assertEquals("交报告", draft.title)
        assertEquals(local("2026-11-20T15:00"), draft.dueAt)
        assertNull(draft.id)
        // 缺失、null 都取默认值；未知字段忽略。
        val sparse = assertNotNull(QuickAddCore.decode("""{"title":null,"targetCount":null,"extra":1}"""))
        assertEquals("TASK" to "", sparse.kind to sparse.title)
        assertEquals(1, sparse.targetCount)
        assertNull(QuickAddCore.decode("not json"))
        assertEquals("这句话比较复杂，可以用 AI 识别或展开补充", QuickAddCore.message(QuickAddCore.decode("""{"needsAI":true}""")))
        assertEquals("HABIT" to "", QuickAddCore.empty("HABIT").let { it.kind to it.title })
        assertEquals("  标题  ".trim(), QuickAddCore.taskDraft(QuickAddCore.decode("""{"title":"  标题  "}""")!!).title)
    }

    @Test
    fun parseDueFormats() {
        assertEquals(local("2026-11-20T15:00"), QuickAddCore.parseDue("2026-11-20 15:00"))
        assertEquals(local("2026-11-20T15:00"), QuickAddCore.parseDue("2026-11-20T15:00:00"))
        assertEquals(local("2026-11-20T15:00"), QuickAddCore.parseDue("2026-11-20T15:00:00+08:00"), "时区后缀被截掉，按本地时间")
        assertEquals(local("2026-11-20T23:59"), QuickAddCore.parseDue("2026-11-20"))
        assertEquals(local("2026-11-20T23:59"), QuickAddCore.parseDue(" 2026-11-20\n"))
        assertNull(QuickAddCore.parseDue("明天"))
        assertNull(QuickAddCore.parseDue(""))
        assertNull(QuickAddCore.parseDue(null))
    }
}
