package com.deadliner.windows.ui.archive

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import com.deadliner.domain.task.TaskState
import com.deadliner.windows.ReferenceShots
import com.deadliner.windows.TestCore
import com.deadliner.windows.stores.ArchiveStore
import com.deadliner.windows.stores.CategoryCommands
import com.deadliner.windows.ui.categories.CategoryManagerList
import com.deadliner.windows.ui.components.GroupedForm
import com.deadliner.windows.ui.tasks.SampleTasks
import kotlinx.coroutines.runBlocking
import org.jetbrains.skia.Image
import java.nio.file.Files
import java.nio.file.Path
import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals

class ArchiveCategoryScreenshotTest {
    @Test fun categoryManagerMatchesReferenceFrame() {
        val categories = TestCore.open().use { core -> runBlocking { CategoryCommands(core.database) {}.list() } }
        verify(ReferenceShots.renderAll("categories", 480, 560) {
            GroupedForm(Modifier.fillMaxSize()) {
                CategoryManagerList(categories, null, {}, {}, {})
            }
        }, 960, 1120)
    }

    @Test fun archiveMatchesReferenceFrame() {
        val now = Instant.ofEpochSecond(1_800_000_000)
        val tasks = SampleTasks.tasks(now).take(2).map { it.copy(state = TaskState.ARCHIVED) }
        val habits = listOf(ArchiveStore.ArchivedHabit("h1", "示例习惯 F", "#10B981", null))
        verify(ReferenceShots.renderAll("archive", 1000, 480) {
            ArchiveContent(tasks, habits, SampleTasks.categories, now, onTapTask = {}, onRestoreHabit = {}, onDeleteHabit = {})
        }, 2000, 960)
    }

    private fun verify(shots: List<Path>, width: Int, height: Int) {
        assertEquals(4, shots.size)
        shots.forEach { path ->
            Image.makeFromEncoded(Files.readAllBytes(path)).use {
                assertEquals(width, it.width)
                assertEquals(height, it.height)
            }
        }
    }
}
