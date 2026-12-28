package com.deadliner.windows.theme

import androidx.compose.ui.graphics.Color
import com.deadliner.windows.TestDirs
import com.deadliner.windows.core.SettingsStore
import com.deadliner.windows.i18n.AppLanguage
import com.deadliner.windows.i18n.Strings
import kotlin.test.Test
import kotlin.test.assertEquals

/** 08 验收「所有枚举设置读到未知值时回到默认值，不崩溃」、状态色存储格式。 */
class ThemeOptionsTest {
    @Test
    fun unknownStoredValuesFallBackToDefaults() {
        for (raw in listOf(null, "", "bogus", "Dark", " system")) {
            assertEquals(Appearance.SYSTEM, Appearance.fromStorage(raw))
            assertEquals(ThemeAccent.CLASSIC, ThemeAccent.fromStorage(raw))
            assertEquals(GlowStyle.IMMERSIVE, GlowStyle.fromStorage(raw))
            assertEquals(DisplayScale.STANDARD, DisplayScale.fromStorage(raw))
            assertEquals(CardLayout.SINGLE, CardLayout.fromStorage(raw))
        }
        assertEquals(Appearance.DARK, Appearance.fromStorage("dark"))
        assertEquals(DisplayScale.LARGE, DisplayScale.fromStorage("large"))
    }

    @Test
    fun appearancePrefsReadFromSettingsWithBadValues() {
        val settings = SettingsStore(TestDirs.newTempDir("prefs").resolve(SettingsStore.FILE_NAME))
        settings.putString(Appearance.STORAGE_KEY, "purple")
        settings.putString(Tokens.DisplayScale.storageKey, "huge")
        settings.putString(Tokens.ThemeAccent.storageKey, "neon")
        settings.putString(StatusColorSettings.STORAGE_KEY, "garbage;;=#12;unknown=#FFFFFF")
        assertEquals(AppearancePrefs(), AppearancePrefs.read(settings))
    }

    /** Mac `AppearanceMode.label`（SettingsView.swift:9-15）。 */
    @Test
    fun appearanceTitlesMatchMac() {
        val previous = Strings.language
        try {
            Strings.language = AppLanguage.ZH_HANS
            assertEquals(listOf("跟随系统", "浅色", "深色"), Appearance.entries.map { it.title })
            Strings.language = AppLanguage.EN
            assertEquals(listOf("System", "Light", "Dark"), Appearance.entries.map { it.title })
        } finally {
            Strings.language = previous
        }
    }

    @Test
    fun displayScaleFactorsMatchMac() {
        assertEquals(listOf(0.85f, 0.92f, 1f, 1.1f, 1.2f), DisplayScale.entries.map { it.factor })
    }

    @Test
    fun statusColorStringUsesFixedOrder() {
        val first = IndicatorStatus.entries.first()
        val last = IndicatorStatus.entries.last()
        var raw = StatusColorSettings.updating("", last, Color(0xFF112233))
        raw = StatusColorSettings.updating(raw, first, Color(0xFFAABBCC))
        assertEquals("${first.storageValue}=#AABBCC;${last.storageValue}=#112233", raw)
        assertEquals("${first.storageValue}=#AABBCC", StatusColorSettings.updating(raw, last, null))
        assertEquals(mapOf(first to Color(0xFFAABBCC), last to Color(0xFF112233)), StatusColorSettings.decode(raw))
    }
}
