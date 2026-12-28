package com.deadliner.windows.stores

import com.deadliner.domain.task.TaskAction
import com.deadliner.domain.task.TaskState
import com.deadliner.domain.task.TaskSubtask
import com.deadliner.windows.TestAppModels
import com.deadliner.windows.TestCore
import com.deadliner.windows.core.CoreDispatchers
import com.deadliner.windows.core.CoreTimestamps
import com.deadliner.windows.core.DesktopCoreContainer
import com.deadliner.windows.core.SettingsStore
import com.deadliner.windows.share.TaskShareLink
import com.deadliner.windows.theme.IndicatorStatus
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import java.sql.DriverManager
import java.sql.SQLException
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * 任务写入经过 Core、进入变更日志，编辑时三方合并（Mac `TaskCommandsTests.swift`、`ConcurrentEditTests.swift`、
 * `TaskListFeatureTests.testPostpone`；规格业务规则 §9～§12）。数据库在 build/test-data 下的临时目录。
 */
class TaskCommandsTest {
    private lateinit var core: DesktopCoreContainer
    private lateinit var commands: TaskCommands
    private var changes = 0
    private val copied = mutableListOf<String>()

    @BeforeTest
    fun setUp() {
        core = TestCore.open()
        changes = 0
        commands = TaskCommands(core.database, copyToClipboard = { copied += it }) { changes += 1 }
    }

    @AfterTest
    fun tearDown() {
        core.close()
    }

    private val tasks get() = core.database.tasks

    private fun error(block: suspend () -> Unit): TaskCommandError =
        assertFailsWith<TaskCommandException> { runBlocking { block() } }.error

    private fun save(draft: TaskDraft): String = runBlocking { commands.save(draft) }

    private fun draft(uid: String): TaskDraft = assertNotNull(runBlocking { commands.draft(uid) })

    @Test
    fun editingANotePreservesSyncedOffsetAndTheCorrectDeadlineAcrossClockRollback() = runBlocking {
        val now = Instant.parse("2026-10-25T00:31:00Z")
        val zone = ZoneId.of("Europe/Vienna")
        val local = TaskCommands(core.database, clock = { now }, zone = { zone }) {}
        val id = local.save(TaskDraft(title = "回拨日的同步任务"))
        val raw = "2026-10-25T02:30:00+0200"
        tasks.update(assertNotNull(tasks.find(id)).copy(startAt = "2026-10-25T01:30:00+02", dueAt = raw))
        val draft = assertNotNull(local.draft(id))
        assertEquals(Instant.parse("2026-10-24T23:30:00Z"), draft.startAt)
        assertEquals(Instant.parse("2026-10-25T00:30:00Z"), draft.dueAt)
        assertEquals(IndicatorStatus.PASSED, TaskStatus.indicator(assertNotNull(local.item(id)), now, zone))
        local.save(draft.copy(note = "仅编辑备注"))
        assertEquals(raw, assertNotNull(tasks.find(id)).dueAt)
        assertEquals(IndicatorStatus.PASSED, TaskStatus.indicator(assertNotNull(local.item(id)), now, zone))
    }

    @Test
    fun createAndEditTaskWithSubtasks() = runBlocking {
        val due = Instant.ofEpochSecond(1_800_000_000)
        var draft = TaskDraft(
            title = "  写报告  ", note = "备注", dueAt = due, isStarred = true,
            subtasks = listOf(TaskDraft.Subtask("s1", "提纲", true), TaskDraft.Subtask("s2", "初稿", false), TaskDraft.Subtask("s3", "   ", false)),
        )
        val uid = commands.save(draft)
        assertEquals(1, changes)

        val created = assertNotNull(tasks.find(uid))
        assertEquals("写报告", created.title)
        assertEquals(TaskState.ACTIVE, created.state)
        assertEquals(CoreTimestamps.local(due), created.dueAt)
        assertEquals(listOf("提纲", "初稿"), created.subtasks.filter { !it.isDeleted }.map { it.content })

        draft = draft(uid)
        assertEquals(uid, draft.id)
        assertNotNull(draft.baseline)
        val category = core.database.categories.list().first { !it.isDeleted }.uid
        draft = draft.copy(
            subtasks = listOf(draft.subtasks[1], draft.subtasks[0]).dropLast(1) + TaskDraft.Subtask("s4", "定稿", false),
            categoryId = category,
        )
        commands.save(draft)

        val edited = assertNotNull(tasks.find(uid))
        val live = edited.subtasks.filter { !it.isDeleted }.sortedBy { it.sortOrder }
        assertEquals(listOf("初稿", "定稿"), live.map { it.content })
        assertFalse(edited.subtasks.any { it.uid == "s1" && !it.isDeleted }, "移除的子任务不应再出现")
        val s1Changes = core.database.changeLog.pending().filter { it.tableName == "task_subtask" && it.recordId == "s1" }
        assertEquals(2, s1Changes.size, "移除子任务应作为删除标记写入变更日志，便于同步到手机")
        assertEquals(category, edited.categoryUid)
        assertEquals(created.createdAt, edited.createdAt)
        assertEquals(2, changes)
    }

    @Test
    fun stateActionsFollowCoreStateMachine() = runBlocking {
        val uid = commands.save(TaskDraft(title = "状态"))
        assertEquals(TaskCommandError.INVALID_TRANSITION, error { commands.archive(uid) })

        commands.toggleComplete(uid)
        assertEquals(TaskState.COMPLETED, tasks.find(uid)?.state)
        assertNotNull(tasks.find(uid)?.completedAt)
        commands.toggleComplete(uid)
        assertEquals(TaskState.ACTIVE, tasks.find(uid)?.state)

        commands.toggleGiveUp(uid)
        assertEquals(TaskState.ABANDONED, tasks.find(uid)?.state)
        commands.archive(uid)
        assertEquals(TaskState.ABANDONED_ARCHIVED, tasks.find(uid)?.state)
        commands.unarchive(uid)
        assertEquals(TaskState.ABANDONED, tasks.find(uid)?.state)
        assertEquals(TaskState.ABANDONED, commands.currentState(uid))

        assertTrue(TaskCommands.canApply(TaskAction.MARK_ARCHIVE, TaskState.COMPLETED))
        assertFalse(TaskCommands.canApply(TaskAction.MARK_ARCHIVE, TaskState.ACTIVE))
        assertFalse(TaskCommands.canApply(TaskAction.MARK_GIVE_UP, TaskState.COMPLETED))
        assertTrue(TaskCommands.canApply(TaskAction.MARK_COMPLETE, TaskState.COMPLETED), "完成的任务可以取消完成")
        assertEquals(TaskCommandError.NOT_FOUND, error { commands.toggleComplete("missing") })
    }

    @Test
    fun completedCallbackOnlyForActiveToCompleted() = runBlocking {
        val events = mutableListOf<Pair<String, String>>()
        commands.onCompleted = { id, title -> events += id to title }
        val uid = commands.save(TaskDraft(title = "示例：完成我"))
        commands.toggleComplete(uid)
        assertEquals(listOf(uid to "示例：完成我"), events)
        commands.toggleComplete(uid) // 取消完成：不触发
        assertEquals(1, events.size)
        commands.toggleGiveUp(uid)
        assertEquals(TaskCommandError.INVALID_TRANSITION, error { commands.toggleComplete(uid) }, "已放弃的任务不能完成")
        assertEquals(1, events.size)
    }

    @Test
    fun starAndDelete() = runBlocking {
        val uid = commands.save(TaskDraft(title = "删除我"))
        commands.setStarred(uid, true)
        assertEquals(true, tasks.find(uid)?.isStarred)

        val pending = core.database.changeLog.pending().size
        commands.delete(uid)
        assertNull(tasks.list().firstOrNull { it.uid == uid && !it.isDeleted })
        assertTrue(core.database.changeLog.pending().size > pending, "删除应写入变更日志以便同步")
        assertEquals(TaskCommandError.NOT_FOUND, error { commands.setStarred(uid, false) })
        assertNull(commands.draft(uid))
    }

    @Test
    fun emptyTitleIsRejected() {
        assertEquals(TaskCommandError.EMPTY_TITLE, error { commands.save(TaskDraft(title = "  \n ")) })
        assertEquals(0, changes)
        assertEquals("标题不能为空", TaskCommandException(TaskCommandError.EMPTY_TITLE).error.key)
    }

    @Test
    fun postponeOutcomes() = runBlocking {
        val due = Instant.now().plus(2, ChronoUnit.DAYS).truncatedTo(ChronoUnit.MINUTES)
        val uid = commands.save(TaskDraft(title = "示例延期", dueAt = due))
        commands.postpone(uid, 1, inHours = false)
        assertEquals(86400.0, Duration.between(due, draft(uid).dueAt).seconds.toDouble(), 3700.0)
        commands.postpone(uid, 3, inHours = true)
        assertEquals(86400.0 + 3 * 3600, Duration.between(due, draft(uid).dueAt).seconds.toDouble(), 3700.0)

        val noDue = commands.save(TaskDraft(title = "示例无截止"))
        assertEquals(TaskCommandError.NO_DEADLINE, error { commands.postpone(noDue, 1, inHours = false) })
        // Core 只允许 1～7 天、1～168 小时。
        assertEquals(TaskCommandError.INVALID_TRANSITION, error { commands.postpone(uid, 8, inHours = false) })
        assertEquals(TaskCommandError.INVALID_TRANSITION, error { commands.postpone(uid, 0, inHours = true) })
        assertEquals(TaskCommandError.NOT_FOUND, error { commands.postpone("missing", 1, inHours = true) })
    }

    @Test
    fun archiveExpiredUsesInjectedClock() = runBlocking {
        val now = Instant.parse("2026-12-09T12:00:00Z")
        val clocked = TaskCommands(core.database, clock = { now }) { changes += 1 }
        val old = clocked.save(TaskDraft(title = "示例：完成很久了"))
        val recent = clocked.save(TaskDraft(title = "示例：刚完成"))
        val active = clocked.save(TaskDraft(title = "示例：进行中"))
        // 完成时间写成 9 天前 / 2 天前。
        for ((uid, days) in listOf(old to 9L, recent to 2L)) {
            clocked.toggleComplete(uid)
            val task = assertNotNull(tasks.find(uid))
            tasks.update(task.copy(completedAt = CoreTimestamps.instant(now.minus(days, ChronoUnit.DAYS))))
        }
        changes = 0
        assertEquals(1, clocked.archiveExpired(7))
        assertEquals(1, changes, "归档多条也只通知一次")
        assertEquals(TaskState.ARCHIVED, tasks.find(old)?.state)
        assertEquals(TaskState.COMPLETED, tasks.find(recent)?.state)
        assertEquals(TaskState.ACTIVE, tasks.find(active)?.state)
        assertEquals(0, clocked.archiveExpired(7))
        assertEquals(1, changes, "没有可归档的任务时不刷新")
        assertEquals(1, clocked.archiveExpired(1, now.plus(1, ChronoUnit.DAYS)))
    }

    @Test
    fun copyShareLinkWritesClipboard() = runBlocking {
        val uid = commands.save(TaskDraft(title = "示例：分享", subtasks = listOf(TaskDraft.Subtask("x", "步骤", true))))
        val link = commands.copyShareLink(uid)
        assertEquals(listOf(link), copied)
        assertEquals(link, commands.lastCopiedShareLink)
        val back = TaskShareLink.decode(link)
        assertEquals("示例：分享", back.title)
        assertEquals(listOf("步骤" to true), back.subtasks.map { it.content to it.isCompleted })
        assertEquals(TaskCommandError.NOT_FOUND, error { commands.copyShareLink("missing") })
    }

    // MARK: - 编辑期间别处的修改（ConcurrentEditTests）

    private fun makeTask(): String = save(
        TaskDraft(title = "示例：原标题", note = "原备注", subtasks = listOf(TaskDraft.Subtask("a", "子任务一", false), TaskDraft.Subtask("b", "子任务二", false))),
    )

    private fun subtask(uid: String, task: String, content: String, order: Int, done: Boolean = false, deleted: Boolean = false): TaskSubtask {
        val now = CoreTimestamps.instant(Instant.now())
        return TaskSubtask(uid, task, content, done, order, now, now, deleted)
    }

    @Test
    fun remoteChangesSurviveAnEditOfOtherFields() {
        val uid = makeTask()
        val draft = draft(uid)
        val task = assertNotNull(tasks.find(uid))
        val subs = task.subtasks.map { if (it.uid == "a") subtask("a", uid, "子任务一", 0, done = true) else it } + subtask("c", uid, "手机上加的子任务", 2)
        tasks.update(task.copy(title = "示例：手机改的标题", updatedAt = CoreTimestamps.instant(Instant.now()), subtasks = subs))

        save(draft.copy(note = "Mac 上改的备注"))

        val saved = draft(uid)
        assertEquals("示例：手机改的标题", saved.title, "用户没改标题，应保留手机上的修改")
        assertEquals("Mac 上改的备注", saved.note)
        assertEquals(listOf("a", "b", "c"), saved.subtasks.map { it.id }, "手机上新增的子任务不能被删掉")
        assertEquals(true, saved.subtasks.first { it.id == "a" }.isCompleted, "手机上的勾选应保留")
    }

    @Test
    fun productionSaveDoesNotAdmitAnotherWriterDuringTheMerge() = runBlocking<Unit> {
        val uid = makeTask()
        val local = draft(uid)
        val settings = SettingsStore(core.databasePath.parent.resolve(SettingsStore.FILE_NAME))
        TestAppModels.create(settings, core).use { model ->
            DriverManager.getConnection("jdbc:sqlite:" + core.databasePath.toUri().toASCIIString()).use { second ->
                second.createStatement().use { it.execute("PRAGMA busy_timeout = 0") }
                second.prepareStatement("UPDATE task SET note = ? WHERE uid = ?").use { update ->
                    update.setString(1, "独立写入")
                    update.setString(2, uid)
                    // Core 读取当前任务之后，首次遍历草稿时让独立 SQLite 连接尝试写入。
                    var attempted = false
                    var blocked = false
                    val observed = object : AbstractList<TaskDraft.Subtask>() {
                        override val size = local.subtasks.size
                        override fun get(index: Int): TaskDraft.Subtask {
                            if (!attempted) {
                                attempted = true
                                try {
                                    update.executeUpdate()
                                } catch (failure: SQLException) {
                                    if (failure.errorCode != 5) throw failure
                                    blocked = true
                                }
                            }
                            return local.subtasks[index]
                        }
                    }
                    model.taskCommands.save(local.copy(title = "改标题", subtasks = observed))
                    assertTrue(attempted)
                    assertTrue(blocked, "合并时存在无锁的读写间隙")
                    // refreshAll 在 db 线程上排队读取页面。把后续写入也放在该队列上，
                    // 避免与另一个只读事务争抢排他锁。下面另测提交回调中的零等待写入。
                    withContext(CoreDispatchers.db) {
                        assertEquals(1, update.executeUpdate(), "提交后必须已释放写锁")
                    }
                    assertEquals("独立写入", draft(uid).note)
                }
            }
        }
    }

    @Test
    fun saveReleasesItsWriteLockBeforeNotifyingTheUi() = runBlocking<Unit> {
        val uid = makeTask()
        val local = draft(uid)
        var notifications = 0
        DriverManager.getConnection("jdbc:sqlite:" + core.databasePath.toUri().toASCIIString()).use { second ->
            second.createStatement().use { it.execute("PRAGMA busy_timeout = 0") }
            second.prepareStatement("UPDATE task SET note = ? WHERE uid = ?").use { update ->
                update.setString(1, "回调直接写入")
                update.setString(2, uid)
                val editing = TaskCommands(core.database, writeScope = core) {
                    notifications++
                    assertEquals(1, update.executeUpdate(), "回调执行前必须已释放写锁")
                }
                editing.save(local.copy(title = "改标题"))
                assertEquals(1, notifications)
                val saved = draft(uid)
                assertEquals("改标题", saved.title)
                assertEquals("回调直接写入", saved.note)
            }
        }
    }

    @Test
    fun editingSubtaskTextKeepsARemoteCheck() {
        val uid = makeTask()
        val local = draft(uid)
        val remote = draft(uid)
        save(remote.copy(subtasks = listOf(sub("a", "子任务一", true), remote.subtasks[1])))
        save(local.copy(subtasks = listOf(sub("a", "  改文字  "), local.subtasks[1])))
        assertEquals(sub("a", "改文字", true), draft(uid).subtasks.first())
    }

    @Test
    fun checkingASubtaskKeepsARemoteTextChange() {
        val uid = makeTask()
        val local = draft(uid)
        val remote = draft(uid)
        save(remote.copy(subtasks = listOf(sub("a", "外部更新"), remote.subtasks[1])))
        save(local.copy(subtasks = listOf(sub("a", "子任务一", true), local.subtasks[1])))
        assertEquals(sub("a", "外部更新", true), draft(uid).subtasks.first())
    }

    @Test
    fun editingInPlaceKeepsRemoteOrderAndInsertions() {
        val uid = makeTask()
        val local = draft(uid)
        val remote = draft(uid)
        val inserted = sub("x", "异端插入")
        save(remote.copy(subtasks = listOf(remote.subtasks[1], inserted, remote.subtasks[0])))
        val renamed = sub("a", "本机改名")
        save(local.copy(subtasks = listOf(renamed, local.subtasks[1])))
        assertEquals(listOf(remote.subtasks[1], inserted, renamed), draft(uid).subtasks)
    }

    @Test
    fun conflictingSubtaskTextAndLocalReorderUseTheDraft() {
        val uid = makeTask()
        val local = draft(uid)
        val remote = draft(uid)
        val inserted = sub("x", "异端新增")
        save(remote.copy(subtasks = listOf(inserted, sub("a", "外部文字", true), remote.subtasks[1])))
        save(local.copy(subtasks = listOf(local.subtasks[1], sub("a", "本地文字"))))
        assertEquals(listOf(local.subtasks[1], sub("a", "本地文字", true), inserted), draft(uid).subtasks)
    }

    @Test
    fun duplicateSubtaskIdsKeepOnlyTheFirstOccurrence() {
        val a = sub("a", "首项")
        val b = sub("b", "下项")
        val uid = save(TaskDraft(title = "重复标识", subtasks = listOf(a, sub("a", "重复项"), b)))
        assertEquals(listOf(a, b), draft(uid).subtasks)
        assertEquals(listOf(0, 1), assertNotNull(tasks.find(uid)).subtasks.map { it.sortOrder }.sorted())
    }

    @Test
    fun userDeletionsAndEditsStillApply() {
        val uid = makeTask()
        val draft = draft(uid)
        val task = assertNotNull(tasks.find(uid))
        tasks.update(task.copy(title = "示例：手机改的标题", updatedAt = CoreTimestamps.instant(Instant.now())))

        save(draft.copy(title = "示例：Mac 改的标题", subtasks = draft.subtasks.filter { it.id != "b" } + TaskDraft.Subtask("d", "Mac 上加的子任务", false)))

        val saved = draft(uid)
        assertEquals("示例：Mac 改的标题", saved.title)
        assertEquals(listOf("a", "d"), saved.subtasks.map { it.id })
    }

    @Test
    fun subtaskDeletedElsewhereStaysDeletedUnlessEdited() {
        val uid = makeTask()
        val draft = draft(uid)
        val task = assertNotNull(tasks.find(uid))
        val subs = task.subtasks.map { if (it.uid == "b") subtask("b", uid, "子任务二", 1, deleted = true) else it }
        tasks.update(task.copy(updatedAt = CoreTimestamps.instant(Instant.now()), subtasks = subs))

        save(draft)
        assertEquals(listOf("a"), draft(uid).subtasks.map { it.id }, "别处删掉的子任务不应被复活")
    }

    @Test
    fun setStarredKeepsRemoteEdits() = runBlocking {
        val uid = makeTask()
        commands.setStarred(uid, true)
        val saved = draft(uid)
        assertTrue(saved.isStarred)
        assertEquals("示例：原标题", saved.title)
        assertEquals(listOf("a", "b"), saved.subtasks.map { it.id })
    }

    // MARK: - mergedSubtasks（纯函数，规格业务规则 §10）

    private val t0 = "2026-12-01T00:00:00Z"
    private val now = "2026-12-09T00:00:00Z"
    private fun db(uid: String, content: String, order: Int, done: Boolean = false, deleted: Boolean = false) =
        TaskSubtask(uid, "task", content, done, order, t0, t0, deleted)

    private fun sub(id: String, content: String, done: Boolean = false) = TaskDraft.Subtask(id, content, done)

    @Test
    fun mergeWithoutBaselineFollowsDraft() {
        val existing = listOf(db("a", "一", 0), db("b", "二", 1))
        val result = TaskCommands.mergedSubtasks(existing, listOf(sub("a", "一"), sub("n", "  新的  ")), null, "task", now)
        assertEquals(listOf("a" to false, "n" to false, "b" to true), result.map { it.uid to it.isDeleted })
        assertEquals("新的", result[1].content)
        assertEquals(listOf(0, 1), result.take(2).map { it.sortOrder })
        assertEquals(t0, result[0].updatedAt, "没变化的子任务保留 updatedAt")
        assertEquals(now, result[1].createdAt, "新子任务 createdAt = 现在")
        assertEquals(now to 1, result[2].updatedAt to result[2].sortOrder, "删除标记保留原 sortOrder、updatedAt = 现在")
    }

    @Test
    fun mergeWithBaselineKeepsRemoteState() {
        val baseline = listOf(sub("a", "一"), sub("b", "二"), sub("c", "三"))
        // 别处：a 勾选、c 删除、新增 r。
        val existing = listOf(db("a", "一", 0, done = true), db("b", "二", 1), db("c", "三", 2, deleted = true), db("r", "别处加的", 3))
        // 用户：交换 a/b 的顺序、改 b 的内容、删掉 c（别处已删）、加空白项。
        val draft = listOf(sub("b", "二（改）"), sub("a", "一"), sub("c", "三"), sub("blank", " \n"))
        val result = TaskCommands.mergedSubtasks(existing, draft, baseline, "task", now)
        assertEquals(listOf("b", "a", "r"), result.map { it.uid })
        assertEquals(listOf("二（改）", "一", "别处加的"), result.map { it.content })
        assertEquals(listOf(false, true, false), result.map { it.isCompleted }, "用户没动的 a 沿用别处的勾选")
        assertEquals(listOf(0, 1, 2), result.map { it.sortOrder })
        assertTrue(result.all { it.updatedAt == now }, "顺序或内容变了的都更新时间")
    }

    @Test
    fun mergeTombstonesWhitespaceSubtasks() {
        // 库里内容是纯空白的子任务：草稿里同样是空白而被丢弃，于是写删除标记（同 Mac）。
        val existing = listOf(db("a", "一", 0), db("w", "   ", 1))
        val result = TaskCommands.mergedSubtasks(existing, listOf(sub("a", "一"), sub("w", "   ")), listOf(sub("a", "一"), sub("w", "   ")), "task", now)
        assertEquals(listOf("a" to false, "w" to true), result.map { it.uid to it.isDeleted })
        assertEquals(t0, result[0].updatedAt)
    }
}
