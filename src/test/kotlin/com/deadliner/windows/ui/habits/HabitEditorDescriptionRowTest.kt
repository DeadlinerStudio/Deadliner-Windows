package com.deadliner.windows.ui.habits

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import com.deadliner.domain.habit.HabitTrackingMode
import com.deadliner.windows.ReferenceShots
import com.deadliner.windows.TestCore
import com.deadliner.windows.i18n.AppLanguage
import com.deadliner.windows.stores.HabitCommands
import com.deadliner.windows.stores.HabitDraft
import com.deadliner.windows.stores.HabitEditorModel
import com.deadliner.windows.ui.tasks.editor.loadEditorCategories
import kotlinx.coroutines.runBlocking
import java.awt.image.BufferedImage
import java.io.File
import java.time.LocalDate
import javax.imageio.ImageIO
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * 审查修复（screenshots/0）：习惯编辑器「描述」行按 Mac `.lineLimit(2...5)`（HabitEditorSheet.swift:40-43）最少两行高 52pt，
 * 不是任务编辑器备注的三行 68pt（TaskEditorSheet.swift:58 `lineLimit(3...6)`）。
 *
 * 与参考图 `habit-editor-{light,dark}`（中英文）在 x = 1000px 这一列（右侧，避开组标题和名称文字）比到 y = 620：
 * 颜色变化的位置（卡片顶边、分隔线、描述行下沿、「颜色与分类」卡片、分类行）。只比位置，不比颜色值，ICC 转换不影响结果。
 * 修复前 Windows 的描述行是 122–257（68pt），之后每条边都低 32px；Mac 是 122–225（52pt）。
 */
class HabitEditorDescriptionRowTest {
    private val sample = HabitDraft(
        id = "preview", name = "示例习惯 A", colorHex = "#10B981", weekdaysMask = 0b001_0101, startOn = LocalDate.now(ReferenceShots.exportClock),
        trackingMode = HabitTrackingMode.QUANTITY, unit = "ml", defaultIncrement = 250, targetCount = 2000, reminderEnabled = true,
    )

    /** x 列上颜色变化的 y（与上一行不同的第一行）。 */
    private fun edges(image: BufferedImage, x: Int = 1000, until: Int = 620): List<Int> =
        (1 until until).filter { y -> image.getRGB(x, y) and 0xFFFFFF != image.getRGB(x, y - 1) and 0xFFFFFF }

    @Test
    fun descriptionRowIsTwoLinesHighLikeTheMac() {
        val core = TestCore.open()
        val files = try {
            val categories = runBlocking { loadEditorCategories(core.database) }
            val commands = HabitCommands(core.database) {}
            ReferenceShots.renderAll("frame-habit-editor-description", 540, 700) {
                val state = remember { HabitEditorModel(sample, commands) }
                HabitEditorForm(state, categories, Modifier.fillMaxSize())
            }
        } finally {
            core.close()
        }
        assertEquals(AppLanguage.entries.size * 2, files.size)
        for (file in files) {
            val language = file.parent.fileName.toString()
            val scheme = file.fileName.toString().substringAfterLast('-').removeSuffix(".png")
            val reference = ImageIO.read(File("reference/$language/habit-editor-$scheme.png"))
            val windows = ImageIO.read(file.toFile())
            val mac = edges(reference)
            val win = edges(windows)
            // Mac：40 卡片顶、120/122 分隔线、226 第一张卡片底、338 第二张卡片顶、442/444 分隔线。
            assertEquals(listOf(40, 120, 122, 226, 338, 442, 444), mac, "$language/$scheme reference")
            // 每条边相差不超过 0.5pt（2x 图 1px）。
            assertEquals(mac.size, win.size, "$language/$scheme edges: Mac $mac, Windows $win")
            mac.zip(win).forEach { (m, w) -> assertTrue(kotlin.math.abs(m - w) <= 1, "$language/$scheme edges: Mac $mac, Windows $win") }
        }
    }
}
