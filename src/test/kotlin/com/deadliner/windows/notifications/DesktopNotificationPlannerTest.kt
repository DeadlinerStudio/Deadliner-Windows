package com.deadliner.windows.notifications

import com.deadliner.platform.*
import com.deadliner.windows.i18n.AppLanguage
import com.deadliner.windows.i18n.Strings
import com.deadliner.windows.platform.WindowsToastCenter
import java.io.StringReader
import java.time.Instant
import java.time.ZoneId
import javax.xml.parsers.DocumentBuilderFactory
import org.xml.sax.InputSource
import kotlin.test.*

class DesktopNotificationPlannerTest {
    private val now = Instant.parse("2026-03-26T08:00:00Z")
    private val zone = ZoneId.of("Europe/Berlin")
    private val options = NotificationSettings.Values(true, true, true, true, true, 540, 24, true, 540)
    private val previous = Strings.language
    @BeforeTest fun language() { Strings.language = AppLanguage.ZH_HANS }
    @AfterTest fun restore() { Strings.language = previous }

    private fun entry(uid: String, kind: NotificationKind, at: String, title: String = uid) =
        NotificationMetadataEntry("${kind.name}:$uid", uid, "v1", title, kind, at)
    private fun metadata(items: List<NotificationMetadataEntry>) = NotificationMetadata(items, emptyList(), null)

    @Test fun equivalentExplicitOffsetsKeepBothRemindersAtTheSameInstant() {
        val expected = listOf(Instant.parse("2026-03-27T06:30:00Z"), Instant.parse("2026-03-28T06:30:00Z"))
        for (offset in listOf("+08:00", "+0800", "+08")) {
            val task = entry("offset", NotificationKind.TASK_DUE, "2026-03-28T14:30:00$offset")
            assertEquals(expected, NotificationPlanner.plan(metadata(listOf(task)), options, now, zone).map { it.at }, offset)
        }
    }

    @Test fun daylightEndOfDayKeepsTheWallClockTimeAndGroupsTitles() {
        val tasks = ('F' downTo 'A').map { entry(it.toString(), NotificationKind.TASK_DUE, "2026-03-29T21:59:00Z") }
        val plan = NotificationPlanner.plan(metadata(tasks), options, now, zone)
        assertEquals(2, plan.size)
        assertEquals("明天有 6 项任务截止", plan.first().title)
        assertEquals(Instant.parse("2026-03-28T08:00:00Z"), plan.first().at)
        // DST starts this day. Both notifications are set for 09:00 on the local clock.
        assertEquals(Instant.parse("2026-03-29T07:00:00Z"), plan.last().at)
        assertEquals(listOf(9, 9), plan.map { it.at.atZone(zone).hour })
        assertEquals("今天有 6 项任务截止", plan.last().title)
        assertEquals("A、B、C、D、E 等", plan.last().body)
        assertEquals("", plan.last().uid)
    }

    @Test fun nearbyWithinSameDayKeepsOriginalTimeAndPastDaytimeIsDiscarded() {
        val due = entry("a", NotificationKind.TASK_DUE, "2026-03-26T22:59:00Z")
        val plan = NotificationPlanner.plan(metadata(listOf(due)), options.copy(nearbyHours = 2), now, zone)
        assertEquals(1, plan.size)
        assertEquals("TASK_NEARBY", plan.single().kind)
        assertEquals(Instant.parse("2026-03-26T20:59:00Z"), plan.single().at)
        assertTrue(plan.single().body.contains("2 小时"))
    }

    @Test fun threeHourOrDefaultNearbyDeadlineUsesOnlyFutureEnabledReminders() {
        val due = now.plusSeconds(3 * 86400)
        val data = metadata(listOf(entry("title", NotificationKind.TASK_DUE, due.toString())))
        val plan = NotificationPlanner.plan(data, options, now, zone)
        assertEquals(listOf(due.minusSeconds(86400), due), plan.map { it.at })
        assertTrue(plan.first().body.startsWith("还有 1 天到期"))
        assertEquals("已到截止时间", plan.last().body)
        val shorter = options.copy(nearbyHours = 3, taskDue = false)
        val early = NotificationPlanner.plan(data, shorter, now, zone).single()
        assertEquals(due.minusSeconds(3 * 3600), early.at)
        assertTrue(early.body.startsWith("还有 3 小时到期"))
        assertTrue(NotificationPlanner.plan(data, shorter, early.at, zone).isEmpty())
        assertEquals("TASK_DUE", NotificationPlanner.plan(data, options.copy(taskNearby = false), now, zone).single().kind)
    }

    @Test fun filtersUnsupportedKindsAndHonorsIndependentSwitches() {
        val kinds = NotificationKind.entries.map { entry(it.name, it, "2026-04-04T20:00:00Z") }
        val data = metadata(kinds + entry("invalid", NotificationKind.TASK_DUE, "bad time"))
        assertTrue(NotificationPlanner.plan(data, options.copy(enabled = false), now, zone).isEmpty())
        val justHabits = options.copy(taskNearby = false, taskDue = false)
        assertFalse(NotificationPlanner.policy(justHabits).taskDue)
        assertEquals(listOf("HABIT_DUE", "HABIT_START"), NotificationPlanner.plan(data, justHabits, now, zone).map { it.kind })
        val onlyNearby = options.copy(habits = false, taskDue = false)
        assertTrue(NotificationPlanner.policy(onlyNearby).taskDue)
        assertEquals("TASK_NEARBY", NotificationPlanner.plan(data, onlyNearby, now, zone).single().kind)
        val many = (1..80).map { entry(it.toString(), NotificationKind.HABIT_DUE, now.plusSeconds(it.toLong()).toString()) }
        assertEquals((1..60).map { it.toString() }, NotificationPlanner.plan(metadata(many.reversed()), options, now, zone).map { it.uid })
    }

    @Test fun summaryUsesNextWallClockTimeAndComputesCountsAtDelivery() {
        val before = Instant.parse("2026-03-28T09:00:00Z")
        val next = Instant.parse("2026-03-29T07:00:00Z")
        val item = NotificationPlanner.summary(listOf(null, next.minusSeconds(1), next, next.plusSeconds(86400)), 540, before, zone)
        assertEquals(next, item.at)
        assertTrue(item.title.contains("1 个任务今日到期"))
        assertTrue(item.body.contains("逾期 1"))
        assertTrue(item.body.contains("进行中 2"))
        assertEquals(next.plusSeconds(86400), NotificationPlanner.summary(emptyList(), 540, next, zone).at)
    }

    @Test fun summaryMatchesFoundationAcrossMissingAndRepeatedLocalTimes() {
        val vienna = ZoneId.of("Europe/Vienna")
        fun summaryAt(instant: String) = NotificationPlanner.summary(emptyList(), 150, Instant.parse(instant), vienna).at
        // March 28 has no 02:30. Resolve the wall time on each day independently.
        assertEquals(Instant.parse("2027-03-28T01:00:00Z"), summaryAt("2027-03-27T05:30:00Z"))
        assertEquals(Instant.parse("2027-03-28T01:00:00Z"), summaryAt("2027-03-27T23:15:00Z"))
        assertEquals(Instant.parse("2027-03-29T00:30:00Z"), summaryAt("2027-03-28T01:00:00Z"))
        assertEquals(Instant.parse("2027-03-29T00:30:00Z"), summaryAt("2027-03-28T04:15:00Z"))
        // On October 31 the second 02:30 must not generate a second notification.
        assertEquals(Instant.parse("2027-10-31T00:30:00Z"), summaryAt("2027-10-30T12:15:00Z"))
        assertEquals(Instant.parse("2027-10-31T00:30:00Z"), summaryAt("2027-10-30T23:15:00Z"))
        assertEquals(Instant.parse("2027-11-01T01:30:00Z"), summaryAt("2027-10-31T00:31:00Z"))
        assertEquals(Instant.parse("2027-11-01T01:30:00Z"), summaryAt("2027-10-31T01:15:00Z"))
    }

    @Test fun wholeDayDaytimeRemindersSubtractLocalCalendarDaysWhenClocksGoBack() {
        val due = Instant.parse("2026-10-25T22:59:00Z")
        fun nearby(dueAt: Instant, hours: Int, daytime: Boolean = true, after: Instant = now) =
            NotificationPlanner.plan(metadata(listOf(entry("a", NotificationKind.TASK_DUE, dueAt.toString()))),
                options.copy(taskDue = false, nearbyHours = hours, daytime = daytime), after, zone)
        for (days in 1..3) {
            val hours = days * 24
            val expected = Instant.parse("2026-10-2${5 - days}T07:00:00Z")
            val reminder = nearby(due, hours).single()
            assertEquals(expected, reminder.at)
            assertEquals(if (days == 1) "明天 23:59 截止" else "$days 天后 23:59 截止", reminder.body)
            assertTrue(nearby(due, hours, after = expected).isEmpty())
            assertEquals(due.minusSeconds(hours * 3600L), nearby(due, hours, daytime = false).single().at)
            val ordinary = due.minusSeconds(60)
            assertEquals(ordinary.minusSeconds(hours * 3600L), nearby(ordinary, hours).single().at)
        }
        assertEquals(due.minusSeconds(12 * 3600), nearby(due, 12).single().at)
    }

    @Test fun winterTransitionAndInvalidMinutesUseNineOnTheLocalClock() {
        val due = entry("a", NotificationKind.TASK_DUE, "2026-10-25T22:59:00Z")
        val expected = Instant.parse("2026-10-25T08:00:00Z")
        for (minutes in listOf(540, -1, 1440, Int.MAX_VALUE)) {
            val plan = NotificationPlanner.plan(metadata(listOf(due)), options.copy(daytimeMinutes = minutes), now, zone)
            assertEquals(expected, plan.last().at)
            assertEquals(expected, NotificationPlanner.summary(emptyList(), minutes, expected.minusSeconds(1), zone).at)
        }
    }

    @Test fun aSingleTaskInEnglishUsesTheSingularForm() {
        Strings.language = AppLanguage.EN
        val due = Instant.parse("2026-03-27T09:30:00Z")
        assertEquals("Today's tasks - 1 task due today", NotificationPlanner.summary(listOf(due), 540, now, zone).title)
        assertEquals("Today's tasks - 2 tasks due today", NotificationPlanner.summary(listOf(due, due), 540, now, zone).title)
    }

    @Test fun snoozeKeepsOriginalKindAndUsesCurrentTitleOnlyForLegacyActivations() {
        val legacy = assertNotNull(ToastArguments.parse("kind=TASK_NEARBY&ownerUid=u&action=later&body=B"))
        val fallback = NotificationPlanner.snooze(legacy, "new", null, now)
        assertEquals("new", fallback.title)
        assertEquals("TASK_NEARBY", fallback.kind)
        assertEquals(now.plusSeconds(3600), fallback.at)
        val item = NotificationPlanner.snooze(legacy.copy(title = "old"), "new", now.plusSeconds(5 * 3600 + 300), now)
        assertEquals(PlannedToast("snooze.u", "TASK_NEARBY", "u", "old", "B", now.plusSeconds(7200), ToastGroup.SNOOZE), item)
    }

    @Test fun xmlAndLaunchArgumentsPreserveTextAndDoNotInterpretMarkup() {
        val uid = "a=✨&b+%/"
        val request = PlannedToast("deadliner.$uid", "TASK_DUE", uid, "A <script>&😀\u0000", "B = + & <", now)
        val xml = ToastContent.xml(request)
        val doc = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(InputSource(StringReader(xml)))
        assertEquals("A <script>&😀", doc.getElementsByTagName("text").item(0).textContent)
        assertEquals(3, doc.getElementsByTagName("action").length)
        assertEquals(uid, ToastArguments.parse(doc.documentElement.getAttribute("launch"))?.uid)
        val action = doc.getElementsByTagName("action").item(1).attributes.getNamedItem("arguments").nodeValue
        assertEquals(ToastArguments("TASK_DUE", uid, "later", request.body, "A <script>&😀"), ToastArguments.parse(action))
        assertNull(ToastArguments.parse("$action&title=other"))
        for (i in listOf(0, 2)) {
            val raw = doc.getElementsByTagName("action").item(i).attributes.getNamedItem("arguments").nodeValue
            assertNull(ToastArguments.parse(raw)?.title)
        }
        assertNull(ToastArguments.parse("kind=TASK_DUE&ownerUid=%xx"))
        assertNull(ToastArguments.parse("kind=TASK_DUE&kind=another"))
        val huge = request.copy(title = "🥀".repeat(9000), body = "甲'&".repeat(9000))
        val longXml = ToastContent.xml(huge)
        assertTrue(longXml.toByteArray().size <= 5000)
        val longDoc = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(InputSource(StringReader(longXml)))
        val later = ToastArguments.parse(longDoc.getElementsByTagName("action").item(1).attributes.getNamedItem("arguments").nodeValue)
        assertEquals(longDoc.getElementsByTagName("text").item(0).textContent, later?.title)
        assertEquals(longDoc.getElementsByTagName("text").item(1).textContent, later?.body)
        assertFalse(ToastContent.xml(request.copy(kind = "HABIT_DUE")).contains("<actions>"))
    }

    @Test fun receiptHandlesLongIdentifiersAndIgnoresSubsecondJitter() {
        val item = PlannedToast("习惯".repeat(41), "HABIT_DUE", "x", "A", "B", now)
        val receipt = ToastContent.receipt(item)
        assertEquals(32, receipt.tag.length)
        assertEquals(16, receipt.signature.length)
        assertEquals(receipt.signature, ToastContent.receipt(item.copy(at = now.plusMillis(100))).signature)
        assertNotEquals(receipt.signature, ToastContent.receipt(item.copy(title = "C")).signature)
        assertEquals("ab", ToastContent.tag("ab"))
        val instant = Instant.parse("2026-12-13T08:00:00.123Z")
        assertEquals(134416224001230000L, WindowsToastCenter.ticks(instant))
        assertEquals(instant, WindowsToastCenter.instant(WindowsToastCenter.ticks(instant)))
    }

    @Test fun reconciliationRemovesChangedAndDuplicateFutureEntriesWhilePreservingOtherGroupsAndDueItems() {
        val center = MemoryToastCenter()
        val a = PlannedToast("a", "TASK_DUE", "a", "old", "B", now.plusSeconds(4))
        val earlier = a.copy(id = "expired", at = now.minusSeconds(10))
        val other = a.copy(id = "snooze.a", group = ToastGroup.SNOOZE)
        val fixed = a.copy(id = "b", title = "same")
        listOf(a, earlier, other, fixed, fixed).forEach(center::schedule)
        center.added.clear()
        val next = a.copy(title = "new")
        center.reconcile(ToastGroup.CORE, listOf(next, fixed), now)
        assertEquals(listOf(next), center.added)
        assertEquals(4, center.pending().size)
        center.added.clear()
        center.reconcile(ToastGroup.CORE, listOf(next, fixed), now)
        assertTrue(center.added.isEmpty())
        center.reconcile(ToastGroup.CORE, emptyList(), now)
        assertEquals(setOf("expired", "snooze.a"), center.pending().map { it.tag }.toSet())
    }
}

internal class MemoryToastCenter : ToastCenter {
    private val stored = mutableListOf<ToastReceipt>()
    val added = mutableListOf<PlannedToast>()
    var permission = ToastSetting.ENABLED
    override fun setting() = permission
    override fun pending(): List<ToastReceipt> = stored.toList()
    override fun schedule(item: PlannedToast) { stored += ToastContent.receipt(item); added += item }
    override fun remove(receipts: Collection<ToastReceipt>) { receipts.forEach { stored.remove(it) } }
    override fun show(item: PlannedToast) { added += item }
}
