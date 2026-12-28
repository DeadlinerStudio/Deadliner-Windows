package com.deadliner.windows.i18n

import java.util.Locale
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class TextQueryTest {
    @Test
    fun decimalLeadingQueriesUseMacCompatibilityAndRespectExpandedCharacterBoundaries() {
        for (locale in listOf(Locale.US, Locale.GERMANY, Locale.SIMPLIFIED_CHINESE, Locale.forLanguageTag("tr-TR"))) {
            assertTrue(TextQuery("12", locale).matches("任务１２"))
            assertTrue(TextQuery("２月２日", locale).matches("2月2日"))
            assertTrue(TextQuery("2月2日", locale).matches("２月２日"))
            assertTrue(TextQuery("12月", locale).matches("①②月"))
            assertTrue(TextQuery("1", locale).matches("病历①"))
            assertTrue(TextQuery("1", locale).matches("1️⃣"))
            assertTrue(TextQuery("1", locale).matches("❶"))
            assertTrue(TextQuery("2", locale).matches("m²"))
            assertTrue(TextQuery("١٢", locale).matches("12"))
            assertTrue(TextQuery("10", locale).matches("⑩"))
            assertFalse(TextQuery("1", locale).matches("⑩"))
            assertFalse(TextQuery("0", locale).matches("⑩"))
            assertTrue(TextQuery("1", locale).matches("⑩1"))
            assertTrue(TextQuery("1章", locale).matches("第１章"))
            assertFalse(TextQuery("第1章", locale).matches("第１章"))
            assertFalse(TextQuery("①", locale).matches("1"))
            assertFalse(TextQuery("1", locale).matches("一"))
            assertTrue(TextQuery("1e", locale).matches("1É"))
        }
    }

    @Test
    fun aQueryCanEndBeforeAJoinerButNotBeforeAnEmojiModifierOrZwnj() {
        assertFalse(TextQuery("👍").matches("👍🏽 工作"))
        assertFalse(TextQuery("🧑").matches("🧑🏻‍💻"))
        assertTrue(TextQuery("🧑🏻").matches("🧑🏻‍💻"))
        assertTrue(TextQuery("💻").matches("👩‍💻"))
        assertTrue(TextQuery("👍").matches("👍🏻 👍"))
        assertFalse(TextQuery("字").matches("汉字\u200C"))
        assertTrue(TextQuery("字").matches("汉字\u200D"))
        assertFalse(TextQuery("A").matches("A\u20E3"))
        assertFalse(TextQuery("✈").matches("✈️ 航班"))
        assertTrue(TextQuery("ậ").matches("a\u0323\u0302"))
    }

    @Test
    fun caseFoldingPreservesAccentsAndWholeCharacterMatches() {
        for (locale in listOf(Locale.GERMAN, Locale.US, Locale.SIMPLIFIED_CHINESE)) {
            assertTrue(TextQuery("STRASSE", locale).matches("Straße 18"))
            assertTrue(TextQuery("Straße", locale).matches("STRASSE"))
            assertTrue(TextQuery("ß", locale).matches("SS"))
            assertFalse(TextQuery("s", locale).matches("ß"))
            assertTrue(TextQuery("s", locale).matches("ßs"))
            assertFalse(TextQuery("STRAS", locale).matches("Straße"))
            assertTrue(TextQuery("München", locale).matches("Mu\u0308nchen"))
            assertTrue(TextQuery("Mu\u0308nchen", locale).matches("MÜNCHEN"))
            assertTrue(TextQuery("ﬁll", locale).matches("Refill"))
            assertTrue(TextQuery("σος", locale).matches("ΣΟΣ"))
            assertFalse(TextQuery("Cafe", locale).matches("Cafe\u0301"))
            assertFalse(TextQuery("ABC", locale).matches("ＡＢＣ"))
            assertFalse(TextQuery("istanbul", locale).matches("İstanbul"))
        }
        val tr = Locale.forLanguageTag("tr-TR")
        assertTrue(TextQuery("istanbul", tr).matches("İstanbul"))
        assertFalse(TextQuery("i", tr).matches("I"))
        assertTrue(TextQuery("ı", tr).matches("I"))
    }
}
