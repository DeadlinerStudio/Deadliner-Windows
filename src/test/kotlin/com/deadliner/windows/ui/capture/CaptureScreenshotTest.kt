package com.deadliner.windows.ui.capture

import androidx.compose.foundation.layout.padding
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.deadliner.windows.ReferenceShots
import com.deadliner.windows.app.PageHeader
import com.deadliner.windows.app.PageScaffold
import com.deadliner.windows.i18n.tr
import com.deadliner.windows.stores.TaskDraft
import com.deadliner.windows.theme.LocalPalette
import com.deadliner.windows.ui.components.CommandBarButton
import com.deadliner.windows.ui.components.ConfirmDialog
import com.deadliner.windows.ui.components.DialogButton
import com.deadliner.windows.ui.components.DialogButtonRole
import com.deadliner.windows.ui.components.ModalLayer
import com.deadliner.windows.ui.components.SheetHostState
import com.deadliner.windows.ui.quickadd.QuickAddSheet
import com.deadliner.windows.ui.share.ShareImportText
import io.github.composefluent.icons.Icons
import io.github.composefluent.icons.filled.CheckmarkCircle
import com.deadliner.windows.stores.CaptureStore
import com.deadliner.windows.theme.CardLayout
import org.jetbrains.skia.Image
import java.nio.file.Files
import java.time.Instant
import java.time.ZoneOffset
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * `capture-{light,dark}.png`（tests-shots §1.6、§2.5；Mac `Tests/CoreTests/CaptureTests.swift:63-97`）：
 * 只画 `CaptureContent`（没有页面头部条和氛围光），1000×560，双列，输入框与搜索为空，不在多选；
 * 三条灵感在导出时刻之前 10 分钟、2 小时、2 天，相对时间按导出时刻逐字复现。底色透明（与参考图一样）。
 */
class CaptureScreenshotTest {
    @Test
    fun rendersCapturePageAtReferenceSize() {
        val now = ReferenceShots.exportClock.instant()
        val files = ReferenceShots.renderAll("capture", 1000, 560) {
            CaptureContent(
                items = sampleIdeas(now),
                draft = "",
                onDraftChange = {},
                now = now,
                layout = CardLayout.DOUBLE,
                zone = ZoneOffset.ofHours(1),
            )
        }
        assertEquals(4, files.size)
        files.forEach { file ->
            Image.makeFromEncoded(Files.readAllBytes(file)).use { image ->
                assertEquals(2000, image.width)
                assertEquals(1120, image.height)
            }
        }
    }

    /**
     * 没有参考图的界面（frame-*，自查用）：多选中的整页（头部条 + 批量栏）、灵感详情、快速添加（任务预览）、分享确认框。
     */
    @Test
    fun rendersFrameShotsWithoutReferences() {
        val now = ReferenceShots.exportClock.instant()
        val ideas = sampleIdeas(now)
        ReferenceShots.renderAll("frame-capture-selecting", 1000, 560) {
            ModalLayer(SheetHostState()) {
                PageScaffold(
                    header = {
                        PageHeader(tr("灵感"), tr("已选 %lld 条", 2)) {
                            CommandBarButton(Icons.Filled.CheckmarkCircle, tr("多选后可以合并整理或批量删除"), {})
                        }
                    },
                    atmosphereTone = LocalPalette.current.tertiary,
                ) {
                    CaptureContent(ideas, "", {}, now, selection = setOf("1", "3"), layout = CardLayout.DOUBLE, zone = ZoneOffset.ofHours(1))
                    BatchBar(
                        selection = setOf("1", "3"),
                        visibleIds = ideas.map { it.id },
                        onSelect = {},
                        onOrganize = {},
                        onMergeOnly = {},
                        onDelete = {},
                        onCancel = {},
                        modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 24.dp),
                    )
                }
            }
        }
        ReferenceShots.renderAll("frame-capture-edit", 640, 420) {
            ModalLayer(SheetHostState()) {
                CaptureEditSheet(ideas[1], onSave = {}, onDelete = {}, onCancel = {})
            }
        }
        ReferenceShots.renderAll("frame-quickadd", 640, 480) {
            ModalLayer(SheetHostState()) {
                QuickAddSheet(
                    lifiEnabled = true,
                    recognize = { _, _ -> "" },
                    saveTask = { "" },
                    saveHabit = { "" },
                    openTaskEditor = {},
                    openHabitEditor = {},
                    onAdded = {},
                    onClose = {},
                    zone = ZoneOffset.ofHours(1),
                    initialText = "明天下午3点交报告",
                    fixedNow = now,
                )
            }
        }
        ReferenceShots.renderAll("frame-share-confirm", 640, 360) {
            ModalLayer(SheetHostState()) {
                ConfirmDialog(
                    title = tr("检测到分享链接"),
                    message = ShareImportText.summary(
                        TaskDraft(title = "示例：交实验报告", dueAt = Instant.parse("2026-12-10T15:00:00Z")),
                        ZoneOffset.ofHours(1),
                    ),
                    buttons = listOf(DialogButton(tr("添加"), DialogButtonRole.DEFAULT), DialogButton(tr("取消"), DialogButtonRole.CANCEL)),
                    onDismissRequest = {},
                )
            }
        }
    }

    companion object {
        /** tests-shots §2.5 的三条示例（按创建时间从新到旧）。 */
        fun sampleIdeas(now: Instant) = listOf(
            CaptureStore.Idea("1", "示例灵感：也许可以开始每周复盘", now.minusSeconds(600), null),
            CaptureStore.Idea("2", "示例灵感：整理书单\n先列出想读的五本", now.minusSeconds(7_200), null),
            CaptureStore.Idea("3", "示例灵感：周末去看展", now.minusSeconds(172_800), null),
        )
    }
}
