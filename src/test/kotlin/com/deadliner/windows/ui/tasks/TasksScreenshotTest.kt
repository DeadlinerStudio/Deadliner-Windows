package com.deadliner.windows.ui.tasks

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import com.deadliner.domain.task.TaskState
import com.deadliner.windows.ReferenceShots
import com.deadliner.windows.TestCore
import com.deadliner.windows.app.AppModel
import com.deadliner.windows.app.MainContent
import com.deadliner.windows.app.Page
import com.deadliner.windows.app.SyncStatus
import com.deadliner.windows.core.SettingsStore
import com.deadliner.windows.i18n.Strings
import com.deadliner.windows.platform.InMemoryCredentialStore
import com.deadliner.windows.stores.CategoryItem
import com.deadliner.windows.stores.TaskCommands
import com.deadliner.windows.stores.TaskDraft
import com.deadliner.windows.stores.TaskItem
import com.deadliner.windows.stores.TaskListStore
import com.deadliner.windows.theme.AppearancePrefs
import com.deadliner.windows.theme.CardLayout
import com.deadliner.windows.theme.LocalPalette
import com.deadliner.windows.ui.ReadmeFrame
import com.deadliner.windows.ui.components.ModalLayer
import com.deadliner.windows.ui.overlays.UndoCompletionBar
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.jetbrains.skia.Image
import java.nio.file.Files
import java.nio.file.Path
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.ZoneOffset
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * 任务页的离屏截图，与 reference/{zh-Hans,en}/ 的同名图并排比对（tests-shots §1.2-1.4、§2）：
 * - `tasks-*`：1180×560，只有 `TaskListContent`（单列、只读、透明底），固定①时钟；
 * - `readme-tasks-*`：1180×520，README 外框 + 双列；
 * - `window-tasks-*`：1280×760 的主窗口内容，Core 临时库里的五个任务，导出时刻 + 1 s 渲染（逐字复现剩余时间），
 *   鼓励语按 Mac 导出时的随机偏移注入（[WindowSample.quoteOffset]：中文 ≡11，英文 ≡8，浅色深色相同）。
 * 另出 `frame-tasks-*` 自检图（Mac 没有参考图，按文字规格看）：多选与批量栏、空状态、撤销条与提示胶囊、卡片菜单。
 */
class TasksScreenshotTest {
    private val now: Instant = Instant.ofEpochSecond(1_800_000_000)
    private var previousOffset = MotivationalQuotes.offset

    @BeforeTest
    fun setUp() {
        CardSweepPlayed.enabled = false
        previousOffset = MotivationalQuotes.offset
    }

    @AfterTest
    fun tearDown() {
        CardSweepPlayed.enabled = true
        MotivationalQuotes.offset = previousOffset
    }

    @Test
    fun rendersTaskListContent() {
        val files = ReferenceShots.renderAll("tasks", 1180, 560, clock = ReferenceShots.fixedClock1) {
            TaskListContent(
                tasks = TaskListStore.sorted(SampleTasks.tasks(now), TaskListStore.SortOrder.DUE_DATE),
                categories = SampleTasks.categories,
                isLoading = false,
                errorMessage = null,
                now = now,
            )
        }
        files.forEach { assertSize(it, 2360, 1120) }
    }

    /**
     * `readme-tasks-*`。Mac 的浅色图（中英文）是卡片进度扫过动画（`SweepBar`，0.8 s easeInOut）播到一半时截的：
     * `CardSweep.played` 是进程内的静态集合（`TaskCard.swift:226-255`），浅色图截下时 id 1～8 的 token 第一次出现、动画刚开始
     * （`capture` 只等 0.5 s，`TaskListSnapshotTests.swift:570`）；紧接着的深色图用同样的 token，已播过，直接画最终状态。
     * 实测（2x）：浅色图 A / E / B 三条进度停在 0.539 / 0.448 / 0.332，都等于「满格 → 最终进度」走了 69%（≈ 0.49 s 处），
     * 颜色也还在从「进行中」向各自状态色过渡；深色图与 Windows 一样是 0.333 / 0.200 / 0.034（A 右缘 470、E 330）。
     * 所以浅色图的进度条宽度和颜色不做对照（Windows 画最终状态是对的）。
     */
    @Test
    fun rendersReadmeFrame() {
        val tasks = TaskListStore.sorted(SampleTasks.tasks(now), TaskListStore.SortOrder.DUE_DATE)
        val files = ReferenceShots.renderAll("readme-tasks", 1180, 520, clock = ReferenceShots.fixedClock1) {
            ReadmeFrame("任务", "${tasks.size} 个任务") {
                TaskListContent(tasks, SampleTasks.categories, isLoading = false, errorMessage = null, now = now, layout = CardLayout.DOUBLE)
            }
        }
        files.forEach { assertSize(it, 2360, 1040) }
    }

    @Test
    fun rendersMainWindowWithSampleTasks() {
        val core = TestCore.open()
        val settings = SettingsStore(core.databasePath.resolveSibling(SettingsStore.FILE_NAME))
        val model = AppModel(settings, core, InMemoryCredentialStore())
        try {
            WindowSample.seed(core.database)
            model.taskList.start()
            runBlocking {
                withTimeout(10_000) {
                    while (model.taskList.tasks.value.size < 5 || model.taskList.categories.value.isEmpty() || model.taskList.isLoading.value) delay(20)
                }
            }
            model.syncStatus = SyncStatus.Disabled
            model.page = Page.TASKS
            val clock = Clock.offset(ReferenceShots.exportClock, Duration.ofSeconds(1))
            ReferenceShots.renderAll("window-tasks", 1280, 760, clock = clock) {
                val dark = LocalPalette.current.isDark
                MotivationalQuotes.offset = WindowSample.quoteOffset(Strings.language.isEnglish, dark)
                MainContent(model, AppearancePrefs())
            }.forEach { assertSize(it, 2560, 1520) }
        } finally {
            model.close()
            core.close()
        }
    }

    @Test
    fun rendersAndroidShareConfirmationInBothLanguagesAndThemes() {
        val core = TestCore.open()
        val settings = SettingsStore(core.databasePath.resolveSibling(SettingsStore.FILE_NAME))
        val model = AppModel(settings, core, InMemoryCredentialStore(), copyShareToClipboard = { error("unexpected write") })
        try {
            model.page = Page.TASKS
            ReferenceShots.renderAll("frame-share-android-v6", 520, 360) {
                // 每张截图单独进入一次页面。离开页面时宿主会主动清空待确认的请求。
                remember { model.taskList.pendingAndroidShare = "sample" }
                ModalLayer(model.sheets) { TaskSheetsHost(model) }
            }.forEach { assertSize(it, 1040, 720) }
        } finally {
            model.close()
            core.close()
        }
    }

    /** 自检图：多选（描边、勾选、批量栏）与提示胶囊、空状态、撤销条。 */
    @Test
    fun rendersSelfCheckFrames() {
        val tasks = TaskListStore.sorted(SampleTasks.tasks(now), TaskListStore.SortOrder.DUE_DATE)
        ReferenceShots.renderAll("frame-tasks-selection", 1180, 560, clock = ReferenceShots.fixedClock1) {
            Box(Modifier.fillMaxSize().background(LocalPalette.current.pageBg)) {
                TaskListContent(tasks, SampleTasks.categories, isLoading = false, errorMessage = null, now = now, selection = setOf("1", "3", "7"))
                TaskBatchBar(
                    allSelected = false, completable = 2, archivable = 1, selectedCount = 3,
                    onToggleAll = {}, onComplete = {}, onArchive = {}, onDelete = {}, onCancel = {},
                )
            }
        }
        ReferenceShots.renderAll("frame-tasks-empty", 820, 520, clock = ReferenceShots.fixedClock1) {
            Box(Modifier.fillMaxSize().background(LocalPalette.current.pageBg)) {
                TaskListContent(emptyList(), emptyMap(), isLoading = false, errorMessage = null, now = now, onSetupSync = {}, motto = MotivationalQuotes.chinese[0])
                NoticeCapsule("已复制「示例任务 A」的分享链接")
            }
        }
        ReferenceShots.renderAll("frame-tasks-search-empty", 820, 520, clock = ReferenceShots.fixedClock1) {
            Box(Modifier.fillMaxSize().background(LocalPalette.current.pageBg)) {
                TaskListContent(
                    emptyList(), emptyMap(), isLoading = false, errorMessage = "SQLITE_BUSY", now = now,
                    searchText = "示例", archiveMatches = 2, onShowArchive = {}, onSetupSync = {},
                )
            }
        }
        ReferenceShots.renderAll("frame-tasks-undo", 820, 300, clock = ReferenceShots.fixedClock1) {
            Box(Modifier.fillMaxSize().background(LocalPalette.current.pageBg)) {
                UndoCompletionBar(AppModel.UndoCompletion(listOf("1"), "「示例任务 A」", now)) {}
            }
        }
    }

    private fun assertSize(file: Path, width: Int, height: Int) {
        Image.makeFromEncoded(Files.readAllBytes(file)).use { image ->
            assertEquals(width, image.width, file.toString())
            assertEquals(height, image.height, file.toString())
        }
    }
}

/** Mac `TaskListSnapshotTests.sampleCategories` / `sampleTasks`（597-616）：全部 createdAt = now − 6 天。 */
object SampleTasks {
    val categories: Map<String, CategoryItem> = listOf(
        CategoryItem("c1", "工作", "briefcase", "#4A90E2", 0),
        CategoryItem("c2", "学习", "book", "#7ED321", 1),
        CategoryItem("c3", "生活", "home", "#F5A623", 2),
    ).associateBy { it.id }

    fun tasks(now: Instant): List<TaskItem> {
        fun make(
            id: String, title: String, note: String = "", due: Long?, start: Long? = null, state: TaskState = TaskState.ACTIVE,
            starred: Boolean = false, category: String? = null, sub: Pair<Int, Int> = 0 to 0,
        ) = TaskItem(
            id = id, title = title, note = note, startAt = start?.let(now::plusSeconds), dueAt = due?.let(now::plusSeconds),
            state = state, isStarred = starred, categoryId = category, subtaskDone = sub.first, subtaskTotal = sub.second,
            createdAt = now.minusSeconds(86_400L * 6), updatedAt = null,
        )
        return listOf(
            make("1", "示例任务 A", note = "示例备注", due = 86_400L * 3, starred = true, category = "c1", sub = 1 to 3),
            make("2", "示例任务 B", due = 3_600L * 5, category = "c2"),
            make("3", "示例任务 C", note = "这是一段比较长的示例备注，用来检查单行截断是否正常", due = -3_600L * 26, category = "c3"),
            make("4", "示例任务 D", due = 86_400L * 12, start = 86_400L * 2),
            make("5", "示例任务 E：标题很长很长很长很长很长很长很长很长很长", due = 129_600L, category = "c1", sub = 2 to 2),
            make("6", "示例任务 F", due = null),
            make("7", "示例任务 G", due = -86_400L, state = TaskState.COMPLETED, category = "c2"),
            make("8", "示例任务 H", due = 86_400L, state = TaskState.ABANDONED),
        )
    }
}

/** `window-tasks` 的数据（Mac `testRenderFullWindowPages`，`TaskListSnapshotTests.swift:214-225`；tests-shots §2.4）。 */
object WindowSample {
    private val zone = ZoneOffset.ofHours(1)


    /** 用导出时刻写入（`inDays(d)` = 导出时刻 + d 天）；分类取 Core 预置分类的前三个（工作、学习、生活）。 */
    fun seed(database: com.deadliner.db.DeadlinerDatabase) {
        val exportInstant = ReferenceShots.exportClock.instant()
        val commands = TaskCommands(database, clock = { exportInstant }, zone = { zone }) {}
        val inDays = { days: Double -> exportInstant.plusSeconds((days * 86_400).toLong()) }
        val presets = CategoryItem.dictionary(database.categories.list()).values.sortedBy { it.sortOrder }
        runBlocking {
            commands.save(
                TaskDraft(
                    title = "示例任务 A", note = "示例备注", dueAt = inDays(3.0), categoryId = presets[0].id, isStarred = true,
                    subtasks = listOf(TaskDraft.Subtask("s1", "一", true), TaskDraft.Subtask("s2", "二", false)),
                ),
            )
            commands.save(TaskDraft(title = "示例任务 B", dueAt = inDays(0.2), categoryId = presets[1].id))
            commands.save(TaskDraft(title = "示例任务 C", dueAt = inDays(-1.0), categoryId = presets[2].id))
            commands.save(TaskDraft(title = "示例任务 D", startAt = inDays(2.0), dueAt = inDays(9.0)))
            commands.save(TaskDraft(title = "示例任务 E", dueAt = inDays(14.0)))
        }
    }

    /**
     * Mac 导出时鼓励语的随机偏移（tests-shots §1.4）。截图时钟 = 导出时刻 + 1 s，`floor(ts/60)%20` = 13；
     * 2026-12-14 的参考图中文浅色、深色都是第 5 句「提醒：别躺了，起来肝！」（下标 4，≡11），英文都是第 2 句「Progress: 1% → 99%」（下标 1，≡8）。
     */
    @Suppress("UNUSED_PARAMETER")
    fun quoteOffset(english: Boolean, dark: Boolean): Int = if (english) 8 else 11
}
