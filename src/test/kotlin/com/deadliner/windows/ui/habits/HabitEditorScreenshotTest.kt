package com.deadliner.windows.ui.habits

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import com.deadliner.domain.habit.HabitScheduleKind
import com.deadliner.domain.habit.HabitTrackingMode
import com.deadliner.windows.ReferenceShots
import com.deadliner.windows.app.MainContent
import com.deadliner.windows.app.Page
import com.deadliner.windows.stores.HabitCommands
import com.deadliner.windows.stores.HabitDraft
import com.deadliner.windows.stores.HabitEditorModel
import com.deadliner.windows.theme.AppearancePrefs
import com.deadliner.windows.TestCore
import com.deadliner.windows.ui.tasks.editor.loadEditorCategories
import com.deadliner.windows.ui.today.TodaySample
import com.deadliner.windows.ui.today.WindowTodayFixture
import kotlinx.coroutines.runBlocking
import org.jetbrains.skia.Image
import java.nio.file.Files
import java.nio.file.Path
import java.time.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * 习惯编辑器的离屏截图（与 reference/{zh-Hans,en}/ 的 `habit-editor-*` 并排比对）。Mac 参考图没有导航栏，只画表单；
 * 没有「专注」分组（Mac 测试没有注入计时器）。分类是临时库里 Core 的 8 个预设。
 */
class HabitEditorScreenshotTest {
    /**
     * Mac `TaskListSnapshotTests.swift:125-154` 的示例草稿；开始日期是 `HabitDraft()` 的默认值（导出那天的真实日期），胶囊显示「今天」。
     * 这里取参考图导出时刻 [ReferenceShots.exportClock] 的日期，与 [ReferenceShots.renderAll] 的默认时钟同一天。
     */
    private val exportDay: LocalDate = LocalDate.now(ReferenceShots.exportClock)
    private val sample = HabitDraft(
        id = "preview", name = "示例习惯 A", colorHex = "#10B981", weekdaysMask = 0b001_0101, startOn = exportDay,
        trackingMode = HabitTrackingMode.QUANTITY, unit = "ml", defaultIncrement = 250, targetCount = 2000, reminderEnabled = true,
    )

    private fun render(name: String, height: Int, draft: HabitDraft, configure: (HabitEditorModel) -> Unit = {}): List<Path> {
        val core = TestCore.open()
        try {
            val categories = runBlocking { loadEditorCategories(core.database) }
            val commands = HabitCommands(core.database) {}
            return ReferenceShots.renderAll(name, 540, height) {
                val state = remember { HabitEditorModel(draft, commands).also(configure) }
                HabitEditorForm(state, categories, Modifier.fillMaxSize())
            }
        } finally {
            core.close()
        }
    }

    @Test
    fun rendersEditorAtReferenceSize() {
        render("habit-editor", 700, sample).forEach { assertSize(it, 1080, 1400) }
    }

    /** 自检图：整张表单（参考图只到「目标数量」）、新建、「一次」、「复习计划」与红字。 */
    @Test
    fun rendersSelfCheckFrames() {
        render("frame-habit-editor-full", 1240, sample)
        render("frame-habit-editor-new", 1010, HabitDraft(startOn = exportDay))
        render("frame-habit-editor-once", 1010, sample.copy(scheduleKind = HabitScheduleKind.ONCE, trackingMode = HabitTrackingMode.CHECK_OFF, reminderEnabled = false))
        render("frame-habit-editor-review", 1200, sample.copy(scheduleKind = HabitScheduleKind.ALGORITHM, endOn = LocalDate.of(2026, 12, 1), note = "第一行\n第二行\n第三行"))
    }

    /** 自检图：整窗里打开的新建弹窗（标题行、底栏、「保存」禁用）。 */
    @Test
    fun rendersTheSheetInTheWindow(): Unit = WindowTodayFixture.use { fixture ->
        fixture.model.page = Page.HABITS
        fixture.model.openHabitEditor(HabitEditorModel.newDraft(TodaySample.Window.today))
        ReferenceShots.renderAll("frame-habit-editor-sheet", 1280, 760, clock = TodaySample.Window.clock) {
            MainContent(fixture.model, AppearancePrefs())
        }
    }

    private fun assertSize(file: Path, width: Int, height: Int) {
        Image.makeFromEncoded(Files.readAllBytes(file)).use { image ->
            assertEquals(width to height, image.width to image.height, file.toString())
        }
    }
}
