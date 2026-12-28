package com.deadliner.windows.i18n

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.nio.file.Files
import java.nio.file.Path
import java.security.MessageDigest
import kotlin.io.path.extension
import kotlin.io.path.readText
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class StringsTest {
    @Test
    fun convertsSwiftSpecifiers() {
        assertEquals("已同步 %s", Strings.kotlinFormat("已同步 %@"))
        assertEquals("%d 天后开始", Strings.kotlinFormat("%lld 天后开始"))
        assertEquals("%1\$s / %2\$s", Strings.kotlinFormat("%1\$@ / %2\$@"))
        assertEquals("%.1f%%", Strings.kotlinFormat("%.1f%%"))
        assertEquals("\${applicationName} 打开", Strings.kotlinFormat("\${applicationName} 打开"))
    }

    @Test
    fun formatsInBothLanguages() {
        assertEquals("已同步 9:00", Strings.localized("已同步 %@", arrayOf("9:00"), AppLanguage.ZH_HANS))
        assertEquals("Synced 9:00 AM", Strings.localized("已同步 %@", arrayOf("9:00 AM"), AppLanguage.EN))
        assertEquals("晚上好 · 12月8日 周二", Strings.localized("%@ · %@", arrayOf("晚上好", "12月8日 周二"), AppLanguage.ZH_HANS))
    }

    @Test
    fun missingKeyFallsBackToKeyAndEmptyEnglishFallsBackToChinese() {
        assertEquals("不存在的 key", Strings.template("不存在的 key", AppLanguage.EN))
        val zhOnly = Strings.table.entries.first { it.value.en == null }
        assertEquals(zhOnly.value.zh, Strings.template(zhOnly.key, AppLanguage.EN))
    }

    @Test
    fun overridesReplaceMacWording() {
        assertEquals("A focus session is already running. End it first.", Strings.template("已经有一个正在进行的专注，请先结束它", AppLanguage.EN))
        assertEquals("Today's tasks - 1 task due today", Strings.template("notifications.summarySingle", AppLanguage.EN))
        assertEquals("任务内容过长，无法生成分享链接。请缩短备注或减少子任务后重试。", Strings.template("share.taskTooLarge", AppLanguage.ZH_HANS))
        assertEquals("立即同步（Ctrl+R）", Strings.template("立即同步（⌘R）", AppLanguage.ZH_HANS))
        assertEquals("Sync Now (Ctrl+R)", Strings.template("立即同步（⌘R）", AppLanguage.EN))
        assertEquals("Saved in Credential Manager (leave empty to keep)", Strings.template("已保存在钥匙串（留空则不修改）", AppLanguage.EN))
        assertEquals("Couldn't save the password to Credential Manager", Strings.template("无法把密码保存到钥匙串", AppLanguage.EN))
        assertEquals("Add a subtask, press Enter to confirm", Strings.template("添加子任务，回车确认", AppLanguage.EN))
        assertEquals("文件", Strings.template("menu.file", AppLanguage.ZH_HANS))
        assertEquals("View", Strings.template("menu.view", AppLanguage.EN))
    }

    /** Windows 键盘上没有 Return 键：英文里提到按键的都要覆盖成 Enter。 */
    @Test
    fun englishNeverSaysPressReturn() {
        for (key in Strings.table.keys) assertFalse("press Return" in Strings.template(key, AppLanguage.EN), key)
    }

    /** 替换项的 key 必须在 strings.json 里，占位符（个数与种类）与原文一致；Windows 专用 key 不能与 strings.json 重名。 */
    @Test
    fun overrideFileIsConsistentWithTable() {
        val specifier = Regex("""%(\d+\$)?(@|lld|ld|llu|lu|d|(?:\.\d+)?f)""")
        fun specs(s: String) = specifier.findAll(s).map { it.value }.sorted().toList()
        for ((key, entry) in Strings.overrides) {
            val original = Strings.table[key]
            assertTrue(original != null, "override key not in strings.json: $key")
            assertEquals(specs(original.zh), specs(entry.zh), "zh placeholders differ: $key")
            entry.en?.let { en -> assertEquals(specs(original.en ?: original.zh), specs(en), "en placeholders differ: $key") }
        }
        for (key in Strings.windowsOnly.keys) assertTrue(key !in Strings.table, "windowsOnly key exists in strings.json: $key")
    }

    /** 平台替换里中文之间不留半角空格（「这台电脑 上」这类替换残留）。 */
    @Test
    fun overridesHaveNoSpaceBetweenHanCharacters() {
        val stray = Regex("""\p{IsHan} \p{IsHan}""")
        for ((key, entry) in Strings.overrides + Strings.windowsOnly) {
            // Mac 原文自己带的空格（如「在 设置 → 关于 中」）照抄，只查替换后新出现的。
            val original = stray.findAll(Strings.table[key]?.zh ?: "").map { it.value }.toSet()
            val added = stray.findAll(entry.zh).map { it.value }.filter { it !in original }.toList()
            assertTrue(added.isEmpty(), "stray space in zh override: $key → $added")
        }
    }

    /** `%.1f` 照 Mac `String(format:)` 按二进制精确值四舍六入五成双。 */
    @Test
    fun decimalRoundingMatchesSwift() {
        assertEquals("1.2", Strings.localized("%.1f", arrayOf(1.25), AppLanguage.ZH_HANS))
        assertEquals("1.1", Strings.localized("%.1f", arrayOf(69 / 60.0), AppLanguage.ZH_HANS))
        assertEquals("6.2%", Strings.localized("%.1f%%", arrayOf(6.25), AppLanguage.ZH_HANS))
        assertEquals("a 6.2% b", Strings.localized("%1${'$'}@ %2${'$'}.1f%% %3${'$'}@", arrayOf<Any>("a", 6.25, "b"), AppLanguage.EN))
        assertEquals("2 · 0.3", Strings.localized("%lld · %.1f", arrayOf<Any>(2L, 0.35f), AppLanguage.ZH_HANS))
    }

    /** 应用里的 strings.json 与 reference 里的导出逐字相同（由 scripts/sync_strings.py 复制，A28）。 */
    @Test
    fun bundledTableMatchesReferenceExport() {
        val bundled = Files.readAllBytes(Path.of("src/main/resources/strings/strings.json"))
        val exported = Files.readAllBytes(Path.of("reference/strings/strings.json"))
        fun sha(b: ByteArray) = MessageDigest.getInstance("SHA-256").digest(b).joinToString("") { "%02x".format(it) }
        assertEquals(sha(exported), sha(bundled), "运行 python3 scripts/sync_strings.py 重新复制")
        val source = Json.parseToJsonElement(Path.of("src/main/resources/strings/strings-source.json").readText()).jsonObject
        assertEquals(sha(bundled), source.getValue("sha256").jsonPrimitive.content)
    }

    /** tr / trGrouped 传入原始 key，误传编过号的本地化模板会令英文回退到中文。 */
    @Test
    fun everyLiteralKeyInSourcesExists() {
        val call = Regex("""\btr(?:Grouped)?\(\s*"((?:[^"\\]|\\.)*)"""")
        val missing = mutableListOf<String>()
        Files.walk(Path.of("src/main/kotlin")).use { paths ->
            paths.filter { it.extension == "kt" }.forEach { file ->
                call.findAll(file.readText()).forEach { m ->
                    val literal = m.groupValues[1].replace("\\$", "$")
                    val key = Json.parseToJsonElement("\"$literal\"").jsonPrimitive.content
                    if (key !in Strings.table && key !in Strings.windowsOnly) missing += "${file.fileName}: $key"
                }
            }
        }
        assertTrue(missing.isEmpty(), "missing keys:\n" + missing.joinToString("\n"))
    }

    @Test
    fun enumTitleKeysExist() {
        val keys = com.deadliner.windows.app.Page.entries.map { it.title } +
            com.deadliner.windows.app.SettingsCategory.entries.flatMap { listOf(it.title, it.subtitle) }
        // title 查不到时返回 key 本身（中文）；英文下仍是中文说明缺 key。
        val previous = Strings.language
        try {
            Strings.language = AppLanguage.EN
            val english = com.deadliner.windows.app.Page.entries.map { it.title }
            assertEquals(listOf("Today", "Tasks", "Habits", "Ideas", "Overview", "Focus", "Archive", "Settings"), english)
            com.deadliner.windows.app.SettingsCategory.entries.forEach { c ->
                assertTrue(c.title.none { it.code in 0x4E00..0x9FFF }, "untranslated: ${c.title}")
                assertTrue(c.subtitle.none { it.code in 0x4E00..0x9FFF }, "untranslated: ${c.subtitle}")
            }
        } finally {
            Strings.language = previous
        }
        assertTrue(keys.isNotEmpty())
    }

    @Suppress("unused")
    private fun JsonObject.str(key: String) = getValue(key).jsonPrimitive.content
}
