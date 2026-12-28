package com.deadliner.windows.ui.overview

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import androidx.compose.ui.text.TextLayoutResult
import com.deadliner.windows.PinnedSystemFormats
import com.deadliner.windows.i18n.AppLanguage
import com.deadliner.windows.i18n.Strings
import com.deadliner.windows.i18n.TimeFormats
import com.deadliner.windows.stores.OverviewDates
import com.deadliner.windows.stores.StatsShareLayout
import com.deadliner.windows.stores.StatsShareOptions
import com.deadliner.windows.stores.StatsSharePalette
import com.deadliner.windows.stores.StatsShareStyle
import com.deadliner.windows.theme.AppearancePrefs
import com.deadliner.windows.theme.DeadlinerTheme
import com.deadliner.windows.ui.share.stats.StatsShareCard
import java.util.Locale
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse

class OverviewStringsContractTest {
    private fun inBothLanguages(check: (AppLanguage) -> Unit) = PinnedSystemFormats.pinned {
        val previous = Strings.language
        try {
            for (language in AppLanguage.entries) {
                Strings.language = language
                check(language)
            }
        } finally {
            Strings.language = previous
        }
    }

    @Test
    fun localizedAndLiteralDateFormats() = inBothLanguages { language ->
        // 05 §18，前七种要先翻译格式串，后四种直接使用。
        val date = "2026-12-08"
        val localized = listOf("M月d日 EEE", "M月d日", "M月", "yyyy年M月", "yyyy 年 M 月", "yyyy年", "yyyy年M月d日")
        val literal = listOf("d", "EEE", "E", "M/d")
        val expected = when (language) {
            AppLanguage.ZH_HANS -> listOf("12月8日 周二", "12月8日", "12月", "2026年12月", "2026 年 12 月", "2026年", "2026年12月8日", "8", "周二", "周二", "12/8")
            AppLanguage.EN -> listOf("Tue, Dec 8", "Dec 8", "Dec", "December 2026", "December 2026", "2026", "Dec 8, 2026", "8", "Tue", "Tue", "12/8")
        }
        assertEquals(expected, localized.map { OverviewDates.labelKey(date, it) } + literal.map { OverviewDates.label(date, it) })
    }

    @OptIn(ExperimentalTestApi::class)
    @Test
    fun fourDigitActivityCountLeavesBothLabelsUncut() = inBothLanguages { language ->
        val data = StatsShareFixtures.long()
        val layout = StatsShareLayout.ACTIVITY
        val labels = if (language.isEnglish) listOf("Tasks completed", "Completion rate") else listOf("完成的任务", "完成率")
        for (style in StatsShareStyle.entries) {
            runDesktopComposeUiTest(360, 480) {
                setContent {
                    DeadlinerTheme(AppearancePrefs(), systemDark = false, reduceMotion = true) {
                        StatsShareCard(data, layout, style, StatsSharePalette.NIGHT, StatsShareOptions.defaults(layout, false))
                    }
                }
                for (label in labels) {
                    val lines = mutableListOf<TextLayoutResult>()
                    onNodeWithText(label).assertIsDisplayed().performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(lines) }
                    assertFalse(lines.single().isLineEllipsized(0), "$style $label")
                }
            }
        }
    }

    @OptIn(ExperimentalTestApi::class)
    @Test
    fun reportFocusCaptionUsesUiLanguageAndSystemGrouping() = inBothLanguages { language ->
        for ((region, count) in listOf(Locale.US to "1,234", Locale.GERMANY to "1.234")) {
            TimeFormats.systemFormatLocale = { region }
            val data = StatsShareFixtures.month().copy(focusSessions = 1234)
            val expected = if (language.isEnglish) "Focus 46h40 · $count sessions" else "专注 46h40 · $count 次"
            val layout = StatsShareLayout.REPORT
            runDesktopComposeUiTest(360, 1500) {
                setContent {
                    DeadlinerTheme(AppearancePrefs(), systemDark = false, reduceMotion = true) {
                        StatsShareCard(data, layout, StatsShareStyle.CARDS, StatsSharePalette.FRESH, StatsShareOptions.defaults(layout, false))
                    }
                }
                onNodeWithText(expected).assertIsDisplayed()
            }
        }
    }
}
