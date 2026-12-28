package com.deadliner.windows.dev

import com.deadliner.domain.category.CategoryMutation
import com.deadliner.domain.category.CategoryMutationRequest
import com.deadliner.domain.task.Task
import com.deadliner.domain.task.TaskState
import com.deadliner.interfaces.LifiAvailability
import com.deadliner.platform.PlatformIdentity
import com.deadliner.windows.core.AppPaths
import com.deadliner.windows.core.CoreTimestamps
import com.deadliner.windows.core.DesktopCoreContainer
import com.deadliner.windows.core.SettingsStore
import com.deadliner.windows.stores.TaskListStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import java.nio.file.Files
import java.nio.file.Path
import java.time.LocalDateTime

/**
 * `./gradlew coreSmoke`：在 build/core-smoke 的独立子目录（DEADLINER_DATA_DIR）里建库，写入示例分类和任务，
 * 用 TaskListStore 收集一次状态并打印任务列表。不连网络，只用示例数据。
 *
 * 只在指定了 DEADLINER_DATA_DIR 时运行，绝不写进正式数据目录；这个类也不打进应用 jar（build.gradle.kts 的 jar 任务排除
 * `com/deadliner/windows/dev`，打包脚本再检查一次；全面检查 windows-native-packaging/5）。
 */
fun main() {
    val root = smokeRoot(System.getenv()).also { Files.createDirectories(it) }
    println("[0] data dir = $root")
    println("[0] java = ${System.getProperty("java.version")}, kotlin = ${KotlinVersion.CURRENT}, core = ${DesktopCoreContainer.coreVersion}, lifi = ${LifiAvailability.isAvailable}")
    println("[0] Dispatchers.Main = ${Dispatchers.Main.javaClass.name}")

    val settings = SettingsStore(root.resolve(SettingsStore.FILE_NAME))
    DesktopCoreContainer.open(root, settings).use { container ->
        val db = container.database
        println("[1] deviceId = ${container.deviceId}, preset categories = ${db.categories.list().size}")

        val now = CoreTimestamps.instant()
        val nextSort = (db.categories.list().filterNot { it.isDeleted }.maxOfOrNull { it.sortOrder } ?: 0) + 10
        val category = CategoryMutation.create(
            CategoryMutationRequest(null, "示例分类", "folder", "#3B82F6"),
            PlatformIdentity.newId(), nextSort, now,
        )
        db.categories.create(category)
        listOf("示例任务 A" to 1L, "示例任务 B" to 3L).forEach { (title, days) ->
            val due = LocalDateTime.now().plusDays(days).withHour(18).withMinute(0).withSecond(0).withNano(0)
            db.tasks.create(
                Task(
                    PlatformIdentity.newId(), title, "", null, CoreTimestamps.local(due), TaskState.ACTIVE,
                    null, category.uid, false, null, now, now, false, emptyList(),
                ),
            )
        }

        TaskListStore(db).use { store ->
            store.start()
            val state = runBlocking { withTimeout(10_000) { store.uiState.first { !it.isLoading && it.tasks.isNotEmpty() } } }
            state.tasks.forEach { println("[2] task: ${it.title} | due ${it.dueAt} | ${it.state}") }
            println("[2] filter = ${state.filter}, sortBy = ${state.sortBy}")
        }
        println("[3] changelog pending = ${db.changeLog.pending().size}")
    }
    println("[4] closed")
}

/** The data folder for the smoke test: DEADLINER_DATA_DIR, never the default one. */
internal fun smokeRoot(env: Map<String, String>): Path {
    val dir = env[AppPaths.DATA_DIR_ENV]?.takeIf { it.isNotBlank() }
        ?: error("coreSmoke writes sample tasks: set ${AppPaths.DATA_DIR_ENV} to a temporary directory")
    return Path.of(dir).toAbsolutePath()
}
