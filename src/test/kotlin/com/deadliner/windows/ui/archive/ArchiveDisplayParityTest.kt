package com.deadliner.windows.ui.archive

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.dp
import com.deadliner.domain.task.TaskState
import com.deadliner.windows.ReferenceShots
import com.deadliner.windows.TestAppModels
import com.deadliner.windows.TestCore
import com.deadliner.windows.app.LocalClock
import com.deadliner.windows.app.Page
import com.deadliner.windows.core.SettingsStore
import com.deadliner.windows.i18n.AppLanguage
import com.deadliner.windows.i18n.Strings
import com.deadliner.windows.stores.CategoryCommands
import com.deadliner.windows.stores.HabitCommands
import com.deadliner.windows.stores.HabitDraft
import com.deadliner.windows.stores.TaskItem
import com.deadliner.windows.theme.*
import com.deadliner.windows.ui.categories.CategoryContentsView
import com.deadliner.windows.ui.components.GroupedForm
import com.deadliner.windows.ui.components.ModalLayer
import com.deadliner.windows.ui.tasks.TaskTags
import kotlinx.coroutines.runBlocking
import java.sql.DriverManager
import kotlin.math.abs
import kotlin.test.*

/** 08 §2、§7。类别行用实色，归档卡片叠上状态底色后再以整组 72% 不透明度合成。 */
@OptIn(ExperimentalTestApi::class)
class ArchiveDisplayParityTest {
    private val language = Strings.language
    private val clock = ReferenceShots.fixedClock1
    private val now = clock.instant()
    private val palette = DeadlinerPalette.light
    @BeforeTest fun setup() { Strings.language = AppLanguage.ZH_HANS }
    @AfterTest fun restore() { Strings.language = language }

    private fun task(name: String, state: TaskState, dueHours: Long? = null, starred: Boolean = false) =
        TaskItem(name, name, "", null, dueHours?.let { now.plusSeconds(3600 * it) }, state, starred,
            null, 0, 0, null, now,
            completedAt = if (state == TaskState.ARCHIVED || state == TaskState.COMPLETED) now else null)

    private fun Color.near(other: Color, tolerance: Int = 2): Boolean =
        maxOf(abs(red - other.red), abs(green - other.green), abs(blue - other.blue)) * 255 < tolerance + 0.1f

    @Test fun categoryTaskRowsShowDotStarMutedTitleAndCorrectStatus() = runDesktopComposeUiTest(520, 600) {
        val tasks = listOf(
            task("剩余", TaskState.ACTIVE, 51, starred = true),
            task("超时", TaskState.ACTIVE, -24),
            task("已提前完成", TaskState.COMPLETED, 48),
            task("中止", TaskState.ABANDONED),
            task("完成后归档", TaskState.ARCHIVED, 48),
            task("中止后归档", TaskState.ABANDONED_ARCHIVED),
        )
        setContent {
            DeadlinerTheme(AppearancePrefs(), systemDark = false, reduceMotion = true) {
                GroupedForm { CategoryContentsView(CategoryCommands.Contents(tasks), now, clock.zone, {}) }
            }
        }
        fun check(index: Int, status: IndicatorStatus, label: String) {
            val item = tasks[index]
            val row = onNodeWithText(item.title)
            row.assertTextContains(label)
            val pixels = row.captureToImage().toPixelMap()
            val color = status.solid(palette)
            val y = pixels.height / 2
            assertEquals(10, (0 until 25).count { pixels[it, y].near(color, 24) })
            assertEquals(item.isStarred, (30..39).any { x -> (y-5..y+4).any { pixels[x, it].near(color) } })
            val layout = mutableListOf<TextLayoutResult>()
            onNodeWithText(item.title, useUnmergedTree = true)
                .performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layout) }
            val expected = if (item.state == TaskState.ACTIVE) palette.onSurface else palette.onSurfaceVariant
            assertEquals(expected, layout.single().layoutInput.style.color)
        }
        check(0, IndicatorStatus.UNDERGO, "2天 3小时")
        check(1, IndicatorStatus.PASSED, "已逾期 1天")
        check(2, IndicatorStatus.COMPLETED_EARLY, "提前 2 天完成")
        check(3, IndicatorStatus.ABANDONED, "已放弃")
        check(4, IndicatorStatus.COMPLETED_EARLY, "已归档")
        check(5, IndicatorStatus.ABANDONED, "已归档")
    }

    @Test fun archivedTaskCardsUseTimingColorsAndGroupOpacity() = runDesktopComposeUiTest(900, 650) {
        val tasks = listOf(
            task("无截止", TaskState.ARCHIVED),
            task("开始前", TaskState.ARCHIVED, 72).copy(startAt = now.plusSeconds(60)),
            task("早两天", TaskState.ARCHIVED, 48),
            task("截止当天", TaskState.ARCHIVED, 1),
            task("超时完成", TaskState.ARCHIVED, -1),
            task("取消执行", TaskState.ABANDONED_ARCHIVED),
        )
        setContent {
            CompositionLocalProvider(LocalClock provides clock) {
                DeadlinerTheme(AppearancePrefs(), systemDark = false, reduceMotion = true) {
                    // 用有色背景区分整组 72% 不透明度和只降低状态色的透明度。
                    Box(Modifier.fillMaxSize().background(Color.Black)) {
                        ArchiveContent(tasks, emptyList(), emptyMap(), now, onTapTask = {})
                    }
                }
            }
        }
        fun check(index: Int, status: IndicatorStatus, text: String) {
            val id = tasks[index].id
            val card = onNodeWithTag(TaskTags.card(id))
            card.assertHasClickAction().assertHeightIsEqualTo(76.dp).assertTextContains(text)
            onNodeWithTag(TaskTags.moreButton(id)).assertDoesNotExist()
            val pixels = card.captureToImage().toPixelMap()
            val colors = status.colors(palette)
            val expected = colors.overlay.compositeOver(colors.base).copy(alpha = 0.72f).compositeOver(Color.Black)
            val actual = pixels[pixels.width / 2, 8]
            assertTrue(expected.near(actual), "card=$id expected=$expected actual=$actual")
        }
        check(0, IndicatorStatus.COMPLETED, "已完成")
        check(1, IndicatorStatus.COMPLETED_AHEAD, "超前完成")
        check(2, IndicatorStatus.COMPLETED_EARLY, "提前 2 天完成")
        check(3, IndicatorStatus.COMPLETED, "已完成")
        check(4, IndicatorStatus.COMPLETED, "逾期完成")
        check(5, IndicatorStatus.ABANDONED, "已放弃")
    }

    @Test fun staleRestoreExplainsFailureAndRefreshesTheList() = restoreFailure(stale = true)
    @Test fun storageFailureAllowsRetry() = restoreFailure(stale = false)

    private fun restoreFailure(stale: Boolean) {
        TestCore.open().use { core ->
            val habits = HabitCommands(core.database) {}
            val id = runBlocking {
                val key = habits.save(HabitDraft(name = "临时归档项"))
                habits.archive(key)
                key
            }
            val settings = SettingsStore(core.databasePath.resolveSibling(SettingsStore.FILE_NAME))
            TestAppModels.create(settings, core).use { model ->
                model.select(Page.ARCHIVE)
                runDesktopComposeUiTest(900, 650) {
                    setContent {
                        DeadlinerTheme(AppearancePrefs(), systemDark = false, reduceMotion = true) {
                            ModalLayer(model.sheets) { ArchivePage(model) }
                        }
                    }
                    waitUntil(timeoutMillis = 5_000) { onAllNodesWithText("临时归档项").fetchSemanticsNodes().isNotEmpty() }
                    fun sql(command: String) {
                        DriverManager.getConnection("jdbc:sqlite:" + core.databasePath.toUri().toASCIIString()).use { db ->
                            db.createStatement().use { it.execute(command) }
                        }
                    }
                    if (stale) {
                        runBlocking { habits.delete(id) }
                    } else {
                        // 只在本测试创建的临时库中阻止恢复操作，模拟一次持久化失败。
                        sql("CREATE TRIGGER reject_restore BEFORE UPDATE ON habit BEGIN SELECT RAISE(ABORT, 'TEST_RESTORE_FAILURE'); END")
                    }
                    onNodeWithTag(ArchiveTags.restoreHabit(id)).performClick()
                    waitUntil(timeoutMillis = 5_000) { onAllNodesWithText("操作失败").fetchSemanticsNodes().isNotEmpty() }
                    val message = if (stale) "当前状态下不能执行这个操作" else "TEST_RESTORE_FAILURE"
                    onNodeWithText(message, substring = true).assertIsDisplayed()
                    onNodeWithText("好").performClick()
                    onNodeWithText("操作失败").assertDoesNotExist()
                    assertEquals("ARCHIVED", core.database.habits.find(id)?.status?.name)
                    if (!stale) {
                        sql("DROP TRIGGER reject_restore")
                        onNodeWithTag(ArchiveTags.restoreHabit(id)).performClick()
                    }
                    waitUntil(timeoutMillis = 5_000) { onAllNodesWithText("临时归档项").fetchSemanticsNodes().isEmpty() }
                    val result = requireNotNull(core.database.habits.find(id))
                    assertEquals(stale, result.isDeleted)
                    assertEquals(if (stale) "ARCHIVED" else "ACTIVE", result.status.name)
                }
            }
        }
    }
}
