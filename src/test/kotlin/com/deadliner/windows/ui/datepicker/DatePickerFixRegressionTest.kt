package com.deadliner.windows.ui.datepicker

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.width
import com.deadliner.windows.PinnedSystemFormats
import com.deadliner.windows.app.LocalClock
import com.deadliner.windows.core.DateRange
import com.deadliner.windows.i18n.AppLanguage
import com.deadliner.windows.i18n.Strings
import com.deadliner.windows.i18n.tr
import com.deadliner.windows.theme.AppearancePrefs
import com.deadliner.windows.theme.DeadlinerTheme
import com.deadliner.windows.theme.Tokens
import org.junit.Rule
import java.time.Clock
import java.time.LocalDate
import java.time.ZoneOffset
import java.time.ZonedDateTime
import kotlin.test.*

/**
 * 全面检查 08-categories-archive/2 与 screenshots/3 的回归测试（2026-12-13「全部修复」）。
 *
 * - /2：范围面板底行「%@ · 共 %lld 天」是 Mac 的本地化插值（DateRangePicker.swift:135），天数带千分位。
 * - screenshots/3：快捷日期照 Mac（DeadlinerDatePicker.swift:250-261）是一行、不压缩的胶囊。中文一行放得下，与 Mac 相同；
 *   英文一行要的宽度超过面板内容宽 304，照搬会把两端裁掉（Mac 英文参考图就是这样），所以只在放不下时换行（用户决定前的最小修正）。
 */
@OptIn(ExperimentalTestApi::class)
class DatePickerFixRegressionTest {
    @get:Rule val formats = PinnedSystemFormats()
    private val language = Strings.language
    @AfterTest fun restore() { Strings.language = language }

    private val today = LocalDate.of(2026, 12, 8)
    private val now = ZonedDateTime.of(2026, 12, 8, 21, 30, 0, 0, ZoneOffset.ofHours(1))

    /** 与 [today]、[now] 同一时刻的时钟（这里的天数断言按 2026-12-08 写，不跟随参考图导出时刻）。 */
    private val clock: Clock = Clock.fixed(now.toInstant(), now.zone)

    private fun rangeSummary(language: AppLanguage, expected: String) = runDesktopComposeUiTest(700, 600) {
        Strings.language = language
        val state = DateRangeSheetState(DateRange(LocalDate.of(2024, 1, 1), today))
        assertEquals(1073, state.range.dayCount)
        setContent {
            CompositionLocalProvider(LocalClock provides clock) {
                DeadlinerTheme(AppearancePrefs(), systemDark = false, reduceMotion = true) {
                    DateRangeSheetContent(state, today, {}, {})
                }
            }
        }
        onNodeWithText(expected, substring = true).assertIsDisplayed()
    }

    /**
     * 复检 screenshots（datepicker-range-*）：范围表的高度与 Mac 相同，中英文都是参考图的 421pt（标题 16、底行 15 + 2 + 13）。
     * 修复前中文的标题、日期、提示各高约 2pt（PingFang 回退），整张表高约 4.5pt，参考尺寸的渲染里提示被裁掉一截。
     */
    @Test fun rangeSheetIsAsTallAsMacInBothLanguages() {
        for (lang in AppLanguage.entries) for (pickingEnd in listOf(false, true)) runDesktopComposeUiTest(700, 600) {
            Strings.language = lang
            val state = DateRangeSheetState(DateRange(today.minusDays(12), today.plusDays(3)))
            if (pickingEnd) state.pick(today)
            setContent {
                CompositionLocalProvider(LocalClock provides clock) {
                    DeadlinerTheme(AppearancePrefs(), systemDark = false, reduceMotion = true) {
                        DateRangeSheetContent(state, today, {}, {}, Modifier.testTag("range"))
                    }
                }
            }
            val sheet = onNodeWithTag("range").getBoundsInRoot()
            assertEquals(421f, (sheet.bottom - sheet.top).value, 0.01f, "$lang pickingEnd=$pickingEnd sheet height")
            val hint = onNodeWithText(tr(if (pickingEnd) "再点一天作为结束日期" else "点一天重新选择开始日期")).getBoundsInRoot()
            assertTrue(hint.bottom <= sheet.bottom - 20.dp, "$lang: hint ends inside the 20pt padding: $hint in $sheet")
        }
    }

    @Test fun rangeDayCountIsGroupedInChinese() = rangeSummary(AppLanguage.ZH_HANS, " · 共 1,073 天")
    @Test fun rangeDayCountIsGroupedInEnglish() = rangeSummary(AppLanguage.EN, " · 1,073 days in total")

    private fun quickRow(language: AppLanguage, check: ComposeUiTest.() -> Unit) = runDesktopComposeUiTest(460, 560) {
        Strings.language = language
        setContent {
            DeadlinerTheme(AppearancePrefs(), systemDark = false, reduceMotion = true) {
                DeadlinerDatePickerPanel(
                    selection = now.plusDays(1), onSelectionChange = {}, mode = DatePickerMode.DATE_AND_TIME,
                    bounds = DatePickerBounds.UNBOUNDED, allowsNone = true, defaultValue = { now }, now = now,
                    onClose = {}, modifier = Modifier.testTag("panel"),
                )
            }
        }
        check()
    }

    private val spec = Tokens.Spacing.DeadlinerDatePickerPanel
    private val contentWidth = spec.width - spec.padding * 2

    private fun ComposeUiTest.chips() =
        (DeadlinerDateMath.QuickDay.entries.map { it.title } + tr("不设时间"))
            .map { onNodeWithText(it).getBoundsInRoot() }

    @Test fun chineseQuickDatesStayOnOneMacRow() = quickRow(AppLanguage.ZH_HANS) {
        val panel = onNodeWithTag("panel").getBoundsInRoot()
        val chips = chips()
        // 与 Mac 中文参考图相同：五个胶囊在同一行，从内边距 14 处起，间距 6。
        assertTrue(chips.all { it.top == chips[0].top }, "not one row: $chips")
        assertEquals(panel.left.value + spec.padding, chips[0].left.value, 0.01f)
        chips.zipWithNext().forEach { (a, b) -> assertEquals(spec.chipRowSpacing, (b.left - a.right).value, 0.01f) }
        assertTrue(chips.last().right <= panel.right - spec.padding.dp)
    }

    @Test fun englishQuickDatesWrapOnlyBecauseOneMacRowWouldBeClipped() = quickRow(AppLanguage.EN) {
        val panel = onNodeWithTag("panel").getBoundsInRoot()
        val chips = chips()
        val oneRow = chips.sumOf { it.width.value.toDouble() } + spec.chipRowSpacing * (chips.size - 1)
        // 证据：照 Mac 排成一行要的宽度超过内容宽，两端会被裁掉。
        assertTrue(oneRow > contentWidth, "English quick row fits in one row ($oneRow ≤ $contentWidth); follow Mac and do not wrap")
        // 最小修正：胶囊不压缩、全部完整显示，第一行尽量放满，放不下的才挪到下一行。
        assertTrue(chips.all { it.left >= panel.left + spec.padding.dp && it.right <= panel.right - spec.padding.dp }, "clipped: $chips")
        val rows = chips.groupBy { it.top }.values.toList()
        assertEquals(2, rows.size, "rows: $rows")
        val firstRowWidth = rows[0].sumOf { it.width.value.toDouble() } + spec.chipRowSpacing * (rows[0].size - 1)
        assertTrue(firstRowWidth + spec.chipRowSpacing + rows[1][0].width.value > contentWidth, "wrapped too early: $rows")
    }
}
