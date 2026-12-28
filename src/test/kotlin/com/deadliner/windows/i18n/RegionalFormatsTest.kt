package com.deadliner.windows.i18n

import java.text.Collator
import java.text.RuleBasedCollator
import java.time.LocalDate
import java.util.Locale
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class RegionalFormatsTest {
    @Test
    fun bundledEnglishDatesMatchRegionalSkeletonsIncludingSeptemberAndPadding() {
        val date = LocalDate.of(2026, 9, 8)
        fun text(country: String, skeleton: String) =
            RegionalFormats.bundledDate(skeleton, Locale.forLanguageTag("en-$country")).format(date)
        assertEquals("Tue, Sep 8, 2026", text("US", "yMMMEd"))
        assertEquals("Tue, 8 Sept 2026", text("GB", "yMMMEd"))
        assertEquals("Tue 8 Sept 2026", text("IE", "yMMMEd"))
        assertEquals("08 Sept", text("ZA", "MMMd"))
        assertEquals("Tue, 8 Sept", text("DE", "MMMEd"))
    }

    @Test
    fun fallbackPreservesAllRegionalDatesProvidedByTheHost() {
        val dates = listOf(LocalDate.of(2026, 6, 3), LocalDate.of(2026, 9, 8))
        for (region in Locale.getISOCountries()) {
            val locale = Locale.forLanguageTag("en-$region")
            for (skeleton in listOf("yMMMd", "yMMMEd", "MMMd", "MMMEd")) {
                val expected = RegionalFormats.englishDate(skeleton, locale)
                val bundled = RegionalFormats.bundledDate(skeleton, locale)
                for (day in dates) assertEquals(expected.format(day), bundled.format(day), "$region $skeleton")
            }
        }
    }

    @Test
    fun groupingAndWeekdaysAreAvailableInThePreview() {
        assertEquals("1.234.567", groupedString(1234567L, Locale.forLanguageTag("en-DE")))
        assertEquals("1’234’567", groupedString(1234567L, Locale.forLanguageTag("en-CH")))
        assertEquals("1,234,567", groupedString(1234567L, Locale.US))
        val monday = LocalDate.of(2026, 12, 7)
        "一二三四五六日".forEachIndexed { index, day ->
            val date = monday.plusDays(index.toLong())
            assertEquals("周$day", TimeFormats.formatter("EEE", AppLanguage.ZH_HANS).format(date))
            assertEquals("星期$day", TimeFormats.formatter("EEEE", AppLanguage.ZH_HANS).format(date))
        }
    }

    @Test
    fun bundledCollationKeepsLanguageSpecificWeights() {
        assertTrue(RegionalFormats.bundledCollator(Locale.forLanguageTag("da-DK")).compare("zebra", "øl") < 0)
        val ruleSets = Collator.getAvailableLocales().associateBy { (Collator.getInstance(it) as RuleBasedCollator).rules }
        for ((rules, locale) in ruleSets) assertEquals(rules, RegionalFormats.bundledCollator(locale).rules, locale.toLanguageTag())
    }
}
