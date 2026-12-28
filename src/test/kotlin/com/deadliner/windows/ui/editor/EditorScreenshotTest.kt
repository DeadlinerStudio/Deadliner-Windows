package com.deadliner.windows.ui.editor

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.deadliner.windows.ReferenceShots
import com.deadliner.windows.TestCore
import com.deadliner.windows.stores.CategoryItem
import com.deadliner.windows.stores.TaskDraft
import com.deadliner.windows.theme.LocalPalette
import com.deadliner.windows.ui.datepicker.DatePickerBounds
import com.deadliner.windows.ui.datepicker.DatePickerMode
import com.deadliner.windows.ui.datepicker.DeadlinerDateMath
import com.deadliner.windows.ui.datepicker.DeadlinerDatePicker
import com.deadliner.windows.ui.datepicker.DeadlinerDatePickerPanel
import com.deadliner.windows.ui.tasks.editor.TaskEditorForm
import com.deadliner.windows.ui.tasks.editor.TaskEditorState
import com.deadliner.windows.ui.tasks.editor.loadEditorCategories
import kotlinx.coroutines.runBlocking
import org.jetbrains.skia.Image
import java.nio.file.Files
import java.nio.file.Path
import java.time.Instant
import java.time.ZonedDateTime
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * 编辑器与日期面板的离屏截图（tests-shots §1.5、§1.7、§2.3、§2.6），与 reference/{zh-Hans,en}/ 的同名图并排比对。
 *
 * - editor-*：520×640（Mac `TaskEditorSheet.swift:141` 固定 640；测试请求的 660 被截掉，勘误 E12），只画表单（Mac 参考图没有工具栏）。
 *   示例草稿同 Mac `TaskListSnapshotTests.swift:51-71`：已有任务「示例任务 A」、备注「示例备注」、截止 = 固定① + 3 天、
 *   第一个预设分类、标星、子任务「子任务一」（完成）「子任务二」。分类来自临时数据库的预设分类。
 * - datepicker-panel-*：364×471（Mac `DatePickerTests.swift:111-128`）：面板（选中明天 23:59、可清空）+ 三个字段（日期时间、未设置、只选时间），
 *   竖排间距 16、外边距 16，页面底色。「现在」= 参考图导出时刻（2026-12-14 14:53，UTC+1）。
 */
class EditorScreenshotTest {
    @Test
    fun rendersEditorAtReferenceSize() {
        val core = TestCore.open()
        try {
            val categories = runBlocking { loadEditorCategories(core.database) }
            val draft = sampleDraft(categories)
            ReferenceShots.renderAll("editor", 520, 640) {
                val state = remember { TaskEditorState(draft).also { it.categories = categories } }
                TaskEditorForm(state, modifier = Modifier.fillMaxSize())
            }.forEach { assertSize(it, 1040, 1280) }
        } finally {
            core.close()
        }
    }

    @Test
    fun rendersDatePickerPanelAtReferenceSize() {
        ReferenceShots.renderAll("datepicker-panel", 364, 471) { SamplePanel() }.forEach { assertSize(it, 728, 942) }
    }

    @Composable
    private fun SamplePanel() {
        val now = ZonedDateTime.now(ReferenceShots.exportClock)
        val due = DeadlinerDateMath.setTime(23, 59, now.toLocalDate().plusDays(1), now.zone)
        Column(
            Modifier.fillMaxSize().background(LocalPalette.current.pageBg).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            DeadlinerDatePickerPanel(
                selection = due,
                onSelectionChange = {},
                mode = DatePickerMode.DATE_AND_TIME,
                bounds = DatePickerBounds.UNBOUNDED,
                allowsNone = true,
                defaultValue = { now },
                now = now,
                onClose = {},
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                DeadlinerDatePicker(due, {}, zone = now.zone)
                DeadlinerDatePicker(null, {}, zone = now.zone)
                DeadlinerDatePicker(due, {}, mode = DatePickerMode.TIME, zone = now.zone)
            }
        }
    }

    private fun assertSize(file: Path, width: Int, height: Int) {
        Image.makeFromEncoded(Files.readAllBytes(file)).use { image ->
            assertEquals(width to height, image.width to image.height, file.toString())
        }
    }

    companion object {
        /** Mac `TaskListSnapshotTests.swift:58-62` 的示例草稿（截止 = 固定① + 3 天）。 */
        fun sampleDraft(categories: List<CategoryItem>) = TaskDraft(
            id = "preview",
            title = "示例任务 A",
            note = "示例备注",
            startAt = null,
            dueAt = Instant.ofEpochSecond(1_800_000_000 + 86_400L * 3),
            categoryId = categories.firstOrNull()?.id,
            isStarred = true,
            subtasks = listOf(TaskDraft.Subtask("1", "子任务一", true), TaskDraft.Subtask("2", "子任务二", false)),
        )
    }
}
