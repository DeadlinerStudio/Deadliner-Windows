package com.deadliner.windows.ui.habits

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import androidx.compose.ui.unit.Density
import com.deadliner.windows.TestCore
import com.deadliner.windows.i18n.AppLanguage
import com.deadliner.windows.i18n.Strings
import com.deadliner.windows.i18n.tr
import com.deadliner.windows.stores.HabitCommands
import com.deadliner.windows.stores.HabitDraft
import com.deadliner.windows.stores.HabitEditorModel
import com.deadliner.windows.stores.TaskDraft
import com.deadliner.windows.theme.AppearancePrefs
import com.deadliner.windows.theme.DeadlinerTheme
import com.deadliner.windows.ui.tasks.editor.TaskEditorForm
import com.deadliner.windows.ui.tasks.editor.TaskEditorState
import com.deadliner.windows.ui.tasks.editor.loadEditorCategories
import kotlinx.coroutines.runBlocking
import java.time.LocalDate
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * 全面检查复检 g4：多行输入的行度量与 Mac 相同。Mac 正文一行 16、上下各 10（参考图 habit-editor-*：空着两行 52；
 * editor-*：三行的备注 68），所以习惯描述 `lineLimit(2...5)` 是 52 / 52 / 68 / 84 / 100 后滚动，任务备注 `lineLimit(3...6)`
 * 是 68 / 84 / 100 / 116 后滚动，中英文一样。修复前英文每行 15.5、中文 18，最小高度只遮住了 2（3）行以内：英文 3 行 65.5，
 * 中文 4 行 91，五行时按英文行高算的上限 96.5 截住，中文只能看到约 4.3 行。2x 下量（与截图相同）。
 */
@OptIn(ExperimentalTestApi::class)
class NotesFieldLineMetricsTest {
    private val language = Strings.language
    @AfterTest fun restore() { Strings.language = language }

    private fun note(lines: Int, latin: Boolean) = (1..lines).joinToString("\n") { if (latin) "Line $it" else "第${it}行描述，含“引号”" }

    /** 输入框（不含行的上下内边距 10）的高度。 */
    private fun fieldHeight(label: String, content: @androidx.compose.runtime.Composable () -> Unit): Float {
        var height = 0f
        runDesktopComposeUiTest(540, 900) {
            setContent {
                CompositionLocalProvider(LocalDensity provides Density(2f)) {
                    DeadlinerTheme(AppearancePrefs(), systemDark = false, reduceMotion = true) { content() }
                }
            }
            val bounds = onNode(hasContentDescription(label)).getBoundsInRoot()
            height = (bounds.bottom - bounds.top).value
        }
        return height
    }

    @Test
    fun habitDescriptionGrowsSixteenPerLineFromTwoToFive() {
        val core = TestCore.open()
        try {
            val categories = runBlocking { loadEditorCategories(core.database) }
            val commands = HabitCommands(core.database) {}
            for (lang in AppLanguage.entries) for (latin in listOf(true, false)) for (lines in 0..7) {
                Strings.language = lang
                val draft = HabitDraft(id = "preview", name = "示例习惯 A", startOn = LocalDate.of(2026, 12, 8), note = note(lines, latin))
                val field = fieldHeight(tr("描述")) {
                    val state = remember { HabitEditorModel(draft, commands) }
                    HabitEditorForm(state, categories, Modifier.fillMaxSize())
                }
                val expected = 20f + 16f * lines.coerceIn(2, 5)
                assertEquals(expected, field + 20f, 0.01f, "$lang latin=$latin lines=$lines: description row")
            }
        } finally {
            core.close()
        }
    }

    @Test
    fun taskNoteGrowsSixteenPerLineFromThreeToSix() {
        val core = TestCore.open()
        try {
            val categories = runBlocking { loadEditorCategories(core.database) }
            for (lang in AppLanguage.entries) for (latin in listOf(true, false)) for (lines in listOf(0, 3, 4, 5, 6, 8)) {
                Strings.language = lang
                val draft = TaskDraft(id = "preview", title = "示例任务 A", note = note(lines, latin))
                val field = fieldHeight(tr("备注（可选）")) {
                    val state = remember { TaskEditorState(draft).also { it.categories = categories } }
                    TaskEditorForm(state, modifier = Modifier.fillMaxSize())
                }
                val expected = 20f + 16f * lines.coerceIn(3, 6)
                assertEquals(expected, field + 20f, 0.01f, "$lang latin=$latin lines=$lines: note row")
            }
        } finally {
            core.close()
        }
    }
}
