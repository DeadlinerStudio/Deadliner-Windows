package com.deadliner.windows.core

import com.deadliner.domain.category.CategoryMutation
import com.deadliner.domain.category.CategoryMutationRequest
import com.deadliner.domain.task.Task
import com.deadliner.domain.task.TaskAction
import com.deadliner.domain.task.TaskState
import com.deadliner.platform.PlatformIdentity
import com.deadliner.viewmodel.task.TaskListViewModel
import com.deadliner.windows.TestCore
import com.deadliner.windows.stores.TaskListStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** 「Core 依赖」的验收条件：建库、读写、StateFlow 收集、Main 是 SwingDispatcher。 */
class CoreBootstrapTest {
    /**
     * 测试类路径上有 Compose ui-test 带来的 kotlinx-coroutines-test，Dispatchers.Main 会被包成 TestMainDispatcher，
     * 它在没有 setMain 时转交给真实的 Main。这里检查真实的 Main 由 coroutines-swing 提供、确实在 EDT 上执行；
     * 应用运行类路径上 Dispatchers.Main 的类名由 `./gradlew coreSmoke` 打印确认。
     */
    @Test
    fun mainDispatcherIsSwing() {
        val factoryType = Class.forName("kotlinx.coroutines.internal.MainDispatcherFactory")
        val factories = java.util.ServiceLoader.load(factoryType).map { it.javaClass.name }
        assertTrue(factories.any { it.startsWith("kotlinx.coroutines.swing.") }, "factories = $factories")
        val onEdt = runBlocking { withContext(Dispatchers.Main) { javax.swing.SwingUtilities.isEventDispatchThread() } }
        assertTrue(onEdt, "Dispatchers.Main = ${Dispatchers.Main.javaClass.name}")
    }

    @Test
    fun createsDatabaseWritesAndCollectsTaskList() {
        TestCore.open().use { container ->
            val db = container.database
            assertTrue(Files.exists(container.databasePath))
            assertEquals(DesktopCoreContainer.DATABASE_FILE_NAME, container.databasePath.fileName.toString())
            assertEquals(TestCore.DEVICE_ID, PlatformIdentity.deviceId())
            assertEquals(8, db.categories.list().size, "Core writes 8 preset categories on first create")

            val now = CoreTimestamps.instant()
            val category = CategoryMutation.create(
                CategoryMutationRequest(null, "示例分类", "folder", "#3B82F6"), PlatformIdentity.newId(), 90, now,
            )
            db.categories.create(category)
            val task = Task(
                PlatformIdentity.newId(), "示例任务 A", "", null, "2027-01-16T18:00:00", TaskState.ACTIVE,
                null, category.uid, false, null, now, now, false, emptyList(),
            )
            db.tasks.create(task)

            TaskListStore(db).use { store ->
                store.start()
                val state = runBlocking { withTimeout(10_000) { store.uiState.first { !it.isLoading && it.tasks.isNotEmpty() } } }
                assertEquals(listOf("示例任务 A"), state.tasks.map { it.title })
                assertEquals("示例分类", db.categories.find(state.tasks.single().categoryUid!!)!!.name)
            }

            val pending = db.changeLog.pending()
            assertEquals(setOf("category", "task"), pending.map { it.tableName }.toSet())
            assertTrue(pending.all { it.deviceId == TestCore.DEVICE_ID })
        }
    }

    @Test
    fun taskActionTogglesCompletion() {
        TestCore.open().use { container ->
            val db = container.database
            val now = CoreTimestamps.instant()
            val task = Task(
                PlatformIdentity.newId(), "示例任务 B", "", null, "2027-01-17T18:00:00", TaskState.ACTIVE,
                null, null, false, null, now, now, false, emptyList(),
            )
            db.tasks.create(task)
            val worker = CoroutineScope(Dispatchers.Default + SupervisorJob())
            try {
                val vm = TaskListViewModel(db.tasks, worker, null)
                vm.applyTaskActionNow(task.uid, TaskAction.MARK_COMPLETE, CoreTimestamps.instant())
                assertEquals(TaskState.COMPLETED, db.tasks.find(task.uid)!!.state)
                vm.applyTaskActionNow(task.uid, TaskAction.MARK_COMPLETE, CoreTimestamps.instant())
                assertEquals(TaskState.ACTIVE, db.tasks.find(task.uid)!!.state)
            } finally {
                worker.cancel()
            }
        }
    }
}
