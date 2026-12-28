package com.deadliner.windows.parity

import com.deadliner.domain.habit.HabitGoalWindow
import com.deadliner.domain.habit.HabitScheduleKind
import com.deadliner.domain.task.TaskState
import com.deadliner.viewmodel.habit.HabitPrimaryActionKind
import com.deadliner.windows.core.CoreDates
import com.deadliner.windows.i18n.AppLanguage
import com.deadliner.windows.i18n.Strings
import com.deadliner.windows.i18n.TextQuery
import com.deadliner.windows.i18n.TimeFormats
import com.deadliner.windows.i18n.TitleCollation
import com.deadliner.windows.notifications.NotificationPlanner
import com.deadliner.windows.stores.AutoArchive
import com.deadliner.windows.stores.CompletionTiming
import com.deadliner.windows.stores.FocusTexts
import com.deadliner.windows.stores.HabitItem
import com.deadliner.windows.stores.OverviewPeriod
import com.deadliner.windows.stores.TaskItem
import com.deadliner.windows.stores.TaskStatus
import com.deadliner.windows.ui.habits.HabitTexts
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatterBuilder
import java.util.Locale
import kotlin.math.roundToInt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Synthetic, offline differential cases. See scripts/parity/README.md to audit or refresh the Swift side. */
class MacBehaviorParityTest {
    private val zone = ZoneId.of("Europe/Vienna")
    private val iso = DateTimeFormatterBuilder().appendInstant(3).toFormatter(Locale.ROOT)
    private val habit = HabitItem("fixture", "", doneCount = 0, targetCount = 1)

    @Test
    fun baselineIsCompleteAndInputsAreUnique() {
        val original = mapOf("date" to 13, "find" to 36, "cmp" to 16)
        val localized = original + mapOf(
            "card" to 60, "span" to 19, "focus" to 17, "comparison" to 28, "summary" to 88, "bulk" to 1,
            "schedule" to 131, "goal" to 28, "hint" to 11,
        )
        val expected = mapOf(
            // zh_CN 另有 36 个标题两两比较的 624 行（词末多音字「重」「秘」「沈」「藏」与词组、前缀和拼音相邻的词；与上面重复的 6 对不再列）。
            "zh_CN" to localized + mapOf("period" to 11, "archive" to 24, "argb" to 7, "counts" to 7, "cmp" to 16 + 624),
            "en_US" to localized, "de_DE" to original, "tr_TR" to original,
        )
        assertEquals(expected, cases.groupBy { it.locale }.mapValues { (_, rows) -> rows.groupingBy { it.group }.eachCount() })
        assertEquals(cases.size, cases.distinctBy { Triple(it.locale, it.group, it.inputs) }.size)
    }

    @Test
    fun foundationDatesSearchAndCollation() = compare("date", "find", "cmp", known = KNOWN_COLLATION) { group, locale, x ->
        when (group) {
            "date" -> CoreDates.parseLocal(x[0], zone)?.toInstant()?.let(iso::format) ?: "null"
            "find" -> TextQuery(x[1], locale).matches(x[0]).toString()
            "cmp" -> TitleCollation.comparator(locale).compare(x[0], x[1]).compareTo(0).toString()
            else -> error(group)
        }
    }

    @Test
    fun taskCardAndCompletionTiming() = compare("card", "span") { group, _, x ->
        if (group == "span") return@compare TaskStatus.span(x.single().toDouble())
        val now = Instant.parse(x[0])
        val item = card(x)
        listOf(
            TaskStatus.indicator(item, now, zone).name.lowercase().replace("_", ""),
            ratio(TaskStatus.displayedProgress(item, now, forward = false)),
            ratio(TaskStatus.displayedProgress(item, now, forward = true)),
            TaskStatus.remainingText(item, now, detailed = true, zone),
            TaskStatus.remainingText(item, now, detailed = false, zone),
            CompletionTiming.of(item, zone)?.rawValue ?: "-",
            CompletionTiming.daysBeforeDue(item, zone)?.toString() ?: "-",
        ).joinToString("|")
    }

    @Test
    fun completionCountsUseHalfOpenTimeWindow() = compare("counts") { _, _, x ->
        val tasks = cases.filter { it.group == "card" && it.locale == "zh_CN" }.map { card(it.inputs) }
        val counts = CompletionTiming.counts(tasks, Instant.parse(x[0]), Instant.parse(x[1]), zone)
        listOf(CompletionTiming.AHEAD, CompletionTiming.EARLY, CompletionTiming.ON_TIME, CompletionTiming.LATE)
            .joinToString("|") { (counts[it] ?: 0).toString() }
    }

    @Test
    fun automaticArchiveThresholds() = compare("archive") { _, _, x ->
        val done = Instant.parse(x[1])
        val items = listOf(
            task(TaskState.COMPLETED, done = done, id = "done"), task(TaskState.ARCHIVED, done = done, id = "archived"),
            task(TaskState.COMPLETED, id = "missing"), task(TaskState.ABANDONED, done = done, id = "abandoned"),
            task(TaskState.ACTIVE, done = done, id = "active"),
        )
        AutoArchive.due(items, x[2].toInt(), Instant.parse(x[0])).joinToString(",").ifEmpty { "-" }
    }

    @Test
    fun dailySummaryScheduleAndCounts() = compare("summary", "bulk") { group, _, x ->
        val copies = if (group == "bulk") x[3].toInt() else 1
        val deadlines = x[2].split(',').map(::instant).flatMap { due -> List(copies) { due } }
        val toast = NotificationPlanner.summary(deadlines, x[1].toInt(), Instant.parse(x[0]), zone)
        listOf(toast.at, toast.title, toast.body).joinToString("|")
    }

    @Test
    fun focusDurationsAndOverview() = compare("focus", "period", "comparison") { group, _, x ->
        when (group) {
            "focus" -> x.single().toLong().let { FocusTexts.compact(it) + "|" + FocusTexts.duration(it) }
            "period" -> {
                val date = LocalDate.ofInstant(Instant.parse(x.single()), zone)
                val shifted = listOf(-12L, -1L, 0L, 1L, 12L).map { OverviewPeriod.key(OverviewPeriod.shift(date, it)) }
                val days = listOf(FocusTexts.Span.WEEK, FocusTexts.Span.MONTH).map { FocusTexts.elapsedDays(it, date) }
                (listOf(OverviewPeriod.key(date)) + shifted + days).joinToString("|")
            }
            "comparison" -> OverviewPeriod.comparison(
                x[0].split(',').map(String::toInt), x[1].split(',').map(String::toInt), x[2].toInt(),
            )
            else -> error(group)
        }
    }

    @Test
    fun habitScheduleGoalAndHints() = compare("schedule", "goal", "hint", "argb") { group, _, x ->
        when (group) {
            "schedule" -> HabitTexts.side(habit.copy(
                scheduleKind = HabitScheduleKind.valueOf(x[0]), weekdaysMask = optional(x[1])?.toInt(),
            ))
            "goal" -> {
                val done = x[1].toInt()
                val target = x[2].toInt()
                val amount = x[3].toInt()
                val item = habit.copy(
                    goalWindow = HabitGoalWindow.valueOf(x[0]), doneCount = done, targetCount = target,
                    isCompleted = done >= target, actionAmount = amount, unit = optional(x[4]),
                    actionKind = if (amount == 1) HabitPrimaryActionKind.CHECK_OFF else HabitPrimaryActionKind.ADD_QUANTITY,
                )
                listOf(ratio(item.progress), HabitTexts.progress(item), HabitTexts.actionHelp(item)).joinToString("|")
            }
            "hint" -> {
                val item = habit.copy(
                    isDue = false, canApplyPrimaryAction = false, dueReason = x[0],
                    hintKind = optional(x[1]), daysUntil = optional(x[2])?.toInt(),
                )
                HabitTexts.side(item) + "|" + HabitTexts.actionHelp(item)
            }
            "argb" -> HabitItem.hex(x.single().toInt())
            else -> error(group)
        }
    }

    private fun card(x: List<String>) = task(
        TaskState.valueOf(x[1]), instant(x[2]), instant(x[3]), instant(x[4]), instant(x[5]),
    )

    private fun task(
        state: TaskState, start: Instant? = null, due: Instant? = null, created: Instant? = null, done: Instant? = null,
        id: String = "fixture",
    ) = TaskItem(
        id = id, title = "", note = "", startAt = start, dueAt = due, state = state, isStarred = false,
        categoryId = null, subtaskDone = 0, subtaskTotal = 0, createdAt = created, updatedAt = null, completedAt = done,
    )

    private fun optional(raw: String) = raw.takeUnless { it == "-" }
    private fun instant(raw: String) = optional(raw)?.let(Instant::parse)
    private fun ratio(value: Double) = (value * 1_000_000).roundToInt().toString()

    /**
     * [known]：已知与 Mac 不同、写进文档的行（区域 to 输入）。它们必须仍然不同，列表才是准确的；对上了要从列表里删掉。
     */
    private fun compare(
        vararg groups: String,
        known: Set<Pair<String, List<String>>> = emptySet(),
        run: (String, Locale, List<String>) -> String,
    ) {
        val failures = mutableListOf<String>()
        val knownSeen = mutableSetOf<Pair<String, List<String>>>()
        val previous = Strings.language
        val previousFormat = TimeFormats.systemFormatLocale
        try {
            for ((tag, rows) in cases.filter { it.group in groups }.groupBy { it.locale }) {
                val locale = Locale.forLanguageTag(tag.replace('_', '-'))
                Strings.language = AppLanguage.detect(locale)
                TimeFormats.systemFormatLocale = { locale }
                for ((line, group, _, inputs, expected) in rows) {
                    val actual = run(group, locale, inputs)
                    if (tag to inputs in known) {
                        knownSeen += tag to inputs
                        if (actual == expected) failures += "mac.tsv:$line $tag $group $inputs now matches Mac=<$expected>; remove it from the known list"
                    } else if (actual != expected) {
                        failures += "mac.tsv:$line $tag $group $inputs Mac=<$expected> Windows=<$actual>"
                    }
                }
            }
        } finally {
            TimeFormats.systemFormatLocale = previousFormat
            Strings.language = previous
        }
        (known - knownSeen).forEach { failures += "known difference ${it} is not in mac.tsv" }
        assertTrue(failures.isEmpty(), "${failures.size} mismatches\n" + failures.joinToString("\n", limit = 20))
    }

    private data class Case(val line: Int, val group: String, val locale: String, val inputs: List<String>, val expected: String)

    private companion object {
        /**
         * 简体中文标题比较里唯一一类已知差异（KNOWN_ISSUES「标题排序」，规格 02 待确认问题 17）：Mac 把「P重」排在「P重庆…」前、
         * 「P秘」排在「P秘鲁…」前（P 在不分大小写时相同，可为空），却又按 zhòng、mì 把「重」「秘」排在「上海」「米饭」后，
         * 三者成环。Windows 保持可传递，按本字读音把「P重」「P秘」排在词组后。
         */
        val KNOWN_COLLATION = setOf(
            "zh_CN" to listOf("重", "重庆"), "zh_CN" to listOf("秘", "秘鲁"), "zh_CN" to listOf("旅途重", "旅途重庆"),
            "zh_CN" to listOf("重", "重庆火锅"), "zh_CN" to listOf("A重", "a重庆"), "zh_CN" to listOf("秘", "秘鲁文"),
        )

        val cases by lazy {
            val stream = requireNotNull(MacBehaviorParityTest::class.java.getResourceAsStream("/parity/mac.tsv"))
            stream.bufferedReader(Charsets.UTF_8).useLines { rows ->
                rows.mapIndexed { index, row ->
                    val fields = row.split('\t')
                    require(fields.size >= 4) { "Invalid mac.tsv row " + (index + 1) }
                    Case(index + 1, fields[0], fields[1], fields.subList(2, fields.lastIndex), fields.last())
                }.toList()
            }
        }
    }
}
