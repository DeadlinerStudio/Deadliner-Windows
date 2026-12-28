package com.deadliner.windows.core

import com.deadliner.db.AppDatabase
import com.deadliner.domain.account.UserProfile
import com.deadliner.domain.account.UserTier
import com.deadliner.domain.capture.CaptureItem
import com.deadliner.domain.capture.CaptureSource
import com.deadliner.domain.category.Category
import com.deadliner.domain.focus.FocusTimerCommand
import com.deadliner.domain.focus.FocusTimerMode
import com.deadliner.domain.memory.MemoryFragment
import com.deadliner.domain.habit.Habit
import com.deadliner.domain.habit.HabitGoal
import com.deadliner.domain.habit.HabitRecord
import com.deadliner.domain.habit.HabitRecordStatus
import com.deadliner.domain.habit.HabitSchedule
import com.deadliner.domain.habit.HabitScheduleKind
import com.deadliner.domain.habit.HabitStatus
import com.deadliner.domain.habit.HabitTracking
import com.deadliner.domain.task.Task
import com.deadliner.domain.task.TaskAction
import com.deadliner.domain.task.TaskState
import com.deadliner.domain.task.TaskSubtask
import com.deadliner.model.ChangeOperation
import com.deadliner.windows.TestCore
import com.deadliner.windows.TestDirs
import java.sql.DriverManager
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/** Use the actual Core snapshot path and isolated SQLite databases on both sides. */
class SyncTombstoneTest {
    private val t0 = "2026-12-19T13:14:00.000Z"
    private val t1 = "2026-12-19T15:00:00.000Z"
    private val t2 = "2026-12-19T16:00:00.000Z"
    private val t3 = "2026-12-19T17:00:00.000Z"
    private fun id(n: Int) = "00000000-0000-4000-8000-" + n.toString().padStart(12, '0')
    private val parent = id(1)
    private val child = id(2)
    private val habit = id(3)
    private val record = id(4)
    private fun task(at: String = t0, children: Boolean = true) = Task(
        parent, "合成 München 👩‍💻", "α\nβ", null, "2027-01-03T15:00:00", TaskState.ACTIVE,
        null, null, true, null, t0, at, false, if (!children) emptyList() else listOf(
            TaskSubtask(child, parent, "Übung 📚", false, 0, t0, at, false),
        ),
    )
    private fun DesktopCoreContainer.seed(at: String = t0, children: Boolean = true) {
        database.tasks.create(task(at, children))
        database.habits.create(Habit(
            habit, "阅读", "合成", null, null, null,
            HabitSchedule(HabitScheduleKind.WEEKLY_DAYS, "2026-12-14", weekdaysMask = 127),
            HabitGoal(), HabitTracking(), HabitStatus.ACTIVE, 0, null, t0, at, false,
        ))
        if (children) database.habits.saveRecord(
            HabitRecord(record, habit, "2026-12-19", 1, HabitRecordStatus.COMPLETED, t0, at, false),
            ChangeOperation.INSERT,
        )
    }

    private fun DesktopCoreContainer.merge(payload: String? = null): String {
        val result = database.sync.mergeRemotePayload(payload)
        assertNull(result.failureMessage)
        return assertNotNull(result.payload)
    }

    private fun DesktopCoreContainer.erase() {
        database.tasks.delete(parent, t2)
        database.habits.delete(habit, t2)
    }

    private fun DesktopCoreContainer.scalar(sql: String): String =
        DriverManager.getConnection("jdbc:sqlite:" + databasePath.toUri().toASCIIString() + "?mode=ro").use { db ->
            db.createStatement().use { st ->
                st.executeQuery(sql).use { rs -> check(rs.next()); rs.getString(1) }
            }
        }

    private fun DesktopCoreContainer.childState(uid: String = child) =
        scalar("SELECT is_deleted || ':' || updated_at FROM task_subtask WHERE uid='$uid'")
    private fun DesktopCoreContainer.recordState(uid: String = record) =
        scalar("SELECT is_deleted || ':' || updated_at FROM habit_record WHERE uid='$uid'")
    private fun DesktopCoreContainer.assertCascade() {
        assertTrue(assertNotNull(database.tasks.find(parent)).isDeleted)
        assertTrue(assertNotNull(database.habits.find(habit)).isDeleted)
        assertEquals("1:$t2", childState())
        assertEquals("1:$t2", recordState())
        assertTrue(assertNotNull(database.tasks.find(parent)).subtasks.isEmpty())
        assertTrue(database.habits.records(habit).isEmpty())
    }

    private inline fun scenario(block: (source: DesktopCoreContainer, replica: DesktopCoreContainer) -> Unit) {
        TestCore.open().use { source ->
            TestCore.open().use { replica ->
                source.seed()
                replica.merge(source.merge())
                assertEquals("0:$t0", replica.childState())
                assertEquals("0:$t0", replica.recordState())
                block(source, replica)
            }
        }
    }

    @Test fun remoteCompletedTaskDeletionCascadesExactlyLikeTheOrigin() = scenario { source, replica ->
        replica.database.tasks.applyAction(parent, TaskAction.MARK_COMPLETE, t1)
        source.merge(replica.merge())
        assertEquals(TaskState.COMPLETED, source.database.tasks.find(parent)?.state)
        source.erase()
        source.assertCascade()
        val remote = source.merge()
        replica.merge(remote)
        replica.assertCascade()
        assertEquals(0, replica.database.sync.mergeRemotePayload(remote).remoteApplied)
        replica.assertCascade()
    }

    @Test fun remoteHabitDeletionHidesAllRecordsIncludingDirectRepositoryQueries() = scenario { source, replica ->
        source.erase()
        replica.merge(source.merge())
        assertEquals("1:$t2", replica.recordState())
        assertTrue(replica.database.habits.allRecords().isEmpty())
        assertEquals(t2, replica.database.habits.recordsIncludingDeleted(habit).single().updatedAt)
    }

    @Test fun noNewChangelogEntriesOrBackupPayloadChangesAndRestoreCannotReviveRows() = scenario { source, replica ->
        source.erase()
        val n = replica.scalar("SELECT count(*) FROM changelog")
        replica.merge(source.merge())
        assertEquals(n, replica.scalar("SELECT count(*) FROM changelog"))
        val backup = replica.database.backups.export()
        fun stable(raw: String) = Json.parseToJsonElement(raw).jsonObject.getValue("snapshot").jsonObject.minus("version")
        assertEquals(stable(source.database.backups.export()), stable(backup))
        assertFalse(backup.contains(child) || backup.contains(record) || backup.contains("Übung"))
        TestCore.open().use { recovered ->
            recovered.database.backups.restore(backup)
            assertTrue(recovered.database.tasks.list().isEmpty())
            assertTrue(recovered.database.habits.allRecords().isEmpty())
            assertEquals(stable(backup), stable(recovered.database.backups.export()))
        }
        replica.assertCascade()
    }

    @Test fun deletedChildrenDoNotReappearWithAnEmptyLocalRecreationOfTheParent() = scenario { source, replica ->
        source.erase()
        replica.merge(source.merge())
        replica.database.tasks.update(task(t3, children = false))
        assertTrue(assertNotNull(replica.database.tasks.find(parent)).subtasks.isEmpty())
    }

    @Test fun laterCompleteRemoteDocumentControlsWhichChildrenReturn() = scenario { source, replica ->
        source.erase()
        replica.merge(source.merge())
        TestCore.open().use { newer ->
            newer.seed(t3)
            replica.merge(newer.merge())
        }
        assertEquals("0:$t3", replica.childState())
        assertEquals("0:$t3", replica.recordState())
        assertFalse(assertNotNull(replica.database.tasks.find(parent)).isDeleted)
        assertEquals(0, replica.database.sync.mergeRemotePayload(source.merge()).remoteApplied)
        assertEquals("0:$t3", replica.childState())
    }

    @Test fun remoteDeletionDoesNotTouchUnrelatedRowsOrOldChildTombstones() = scenario { source, replica ->
        replica.database.tasks.create(task().copy(uid = id(9), subtasks = listOf(
            TaskSubtask(id(10), id(9), "other task", false, 0, t0, t0, false))))
        val earlier = TaskSubtask(id(11), parent, "previously removed", false, 1, t0, t1, true)
        replica.database.tasks.update(task().copy(subtasks = task().subtasks + earlier))
        replica.database.habits.saveRecord(
            HabitRecord(id(12), habit, "2026-12-18", 1, HabitRecordStatus.COMPLETED, t0, t1, true),
            ChangeOperation.INSERT,
        )
        source.erase()
        replica.merge(source.merge())
        assertEquals("0:$t0", replica.childState(id(10)))
        assertEquals("1:$t1", replica.childState(id(11)))
        assertEquals("1:$t1", replica.recordState(id(12)))
        replica.assertCascade()
    }

    @Test fun localNewerChildrenAreNeverBackdatedByAnOlderRemoteTombstone() = scenario { source, replica ->
        replica.database.tasks.update(task(t3))
        replica.database.habits.saveRecord(
            HabitRecord(record, habit, "2026-12-19", 2, HabitRecordStatus.COMPLETED, t0, t3, false),
            ChangeOperation.UPDATE,
        )
        source.erase()
        replica.merge(source.merge())
        assertEquals("0:$t3", replica.childState())
        assertEquals("0:$t3", replica.recordState())
    }

    @Test fun cascadeRollsBackTogetherWithParentAndWorksOnAnotherConnection() = scenario { source, replica ->
        source.erase()
        val payload = source.merge()
        assertFailsWith<IllegalStateException> {
            replica.transaction {
                replica.merge(payload)
                val row = assertNotNull(replica.database.tasks.find(parent))
                assertTrue(row.isDeleted)
                assertTrue(row.subtasks.isEmpty())
                assertTrue(replica.database.habits.allRecords().isEmpty())
                error("intentional rollback")
            }
        }
        assertFalse(assertNotNull(replica.database.tasks.find(parent)).isDeleted)
        assertEquals("0:$t0", replica.childState())
        assertEquals("0:$t0", replica.recordState())
        val pool = Executors.newSingleThreadExecutor()
        try {
            pool.submit { replica.merge(payload) }.get(20, TimeUnit.SECONDS)
        } finally {
            pool.shutdownNow()
        }
        replica.assertCascade()
    }

    @Test fun reopenAndReadOnlyStartupNeverChangeExistingTombstonesOrSchema() {
        val dir = TestDirs.newTempDir("old-aggregate")
        TestCore.open(dir).use { replica ->
            replica.seed()
            // Simulate an existing pre-fix database through a separate ordinary SQLite connection.
            DriverManager.getConnection("jdbc:sqlite:" + replica.databasePath.toUri().toASCIIString()).use { db ->
                db.createStatement().use { st ->
                    st.executeUpdate("UPDATE task SET is_deleted=1, updated_at='$t2' WHERE uid='$parent'")
                    st.executeUpdate("UPDATE habit SET is_deleted=1, updated_at='$t2' WHERE uid='$habit'")
                }
            }
        }
        TestCore.open(dir).use { replica ->
            replica.merge()
            assertEquals("0:$t0", replica.childState())
            assertEquals("0:$t0", replica.recordState())
            assertEquals(AppDatabase.Schema.version.toString(), replica.scalar("PRAGMA user_version"))
            assertEquals("0", replica.scalar("SELECT count(*) FROM sqlite_master WHERE type='trigger'"))
            assertEquals("ok", replica.scalar("PRAGMA integrity_check"))
        }
    }

    @Test fun remoteEditCannotReplaceALaterLocalEditBeforeFirstExport() = scenario { source, replica ->
        source.database.tasks.update(task(t2).copy(title = "earlier"))
        val local = task(t3).copy(title = "latest")
        replica.database.tasks.update(local)
        val result = replica.merge(source.merge())
        assertEquals(local, replica.database.tasks.find(parent))
        source.merge(result)
        assertEquals(local, source.database.tasks.find(parent))
    }

    @Test fun remoteDeletionCannotHideALaterLocalTaskOrHabitRecord() = scenario { source, replica ->
        source.erase()
        replica.database.tasks.update(task(t3))
        replica.database.habits.saveRecord(
            HabitRecord(record, habit, "2026-12-19", 3, HabitRecordStatus.COMPLETED, t0, t3, false),
            ChangeOperation.UPDATE,
        )
        replica.merge(source.merge())
        assertFalse(assertNotNull(replica.database.tasks.find(parent)).isDeleted)
        assertFalse(assertNotNull(replica.database.habits.find(habit)).isDeleted)
        assertEquals(3, replica.database.habits.allRecords().single().count)
    }

    @Test fun unsentSubtaskAndRecordChangesContributeToTheParentVersion() = scenario { source, replica ->
        source.erase()
        val sub = task().subtasks.single().copy(content = "newer subtask", updatedAt = t3)
        replica.database.tasks.update(task().copy(subtasks = listOf(sub)))
        replica.database.habits.saveRecord(
            HabitRecord(record, habit, "2026-12-19", 2, HabitRecordStatus.COMPLETED, t0, t3, false),
            ChangeOperation.UPDATE,
        )
        val result = replica.merge(source.merge())
        assertEquals(listOf(sub), replica.database.tasks.list().single().subtasks)
        assertEquals(habit, replica.database.habits.list().single().uid)
        source.merge(result)
        assertEquals(listOf(sub), source.database.tasks.list().single().subtasks)
        assertEquals(2, source.database.habits.records(habit).single().count)
    }

    @Test fun unsentChildTombstonesTakePartInVersionComparison() = scenario { source, replica ->
        source.database.tasks.update(task(t2))
        replica.database.tasks.deleteSubtask(parent, child, t3)
        replica.merge(source.merge())
        assertEquals("1:$t3", replica.childState())
        assertTrue(replica.database.tasks.list().single().subtasks.isEmpty())
    }

    @Test fun olderRemoteEditCannotUndoAnUnsentLocalDeletion() = scenario { source, replica ->
        source.database.tasks.update(task(t1))
        replica.erase()
        val newer = replica.merge(source.merge())
        replica.assertCascade()
        source.merge(newer)
        source.assertCascade()
    }

    @Test fun preUpgradeLocalChangesSurviveReopenBeforeFirstSync() {
        val dir = TestDirs.newTempDir("version-upgrade")
        val remote = TestCore.open().use { source ->
            source.seed()
            val initial = source.merge()
            TestCore.open(dir).use { replica ->
                replica.merge(initial)
                replica.database.tasks.update(task(t3).copy(title = "prior release"))
                assertEquals(t0, replica.scalar("SELECT ts FROM legacy_v2_version WHERE entity_kind='v3/task' AND entity_uid='$parent'"))
            }
            source.erase()
            source.merge()
        }
        TestCore.open(dir).use { reopened ->
            reopened.merge(remote)
            assertEquals("prior release", reopened.database.tasks.list().single().title)
            assertEquals(t3, reopened.scalar("SELECT ts FROM legacy_v2_version WHERE entity_kind='v3/task' AND entity_uid='$parent'"))
        }
    }

    @Test fun newerRemoteWinsAndMatchingTimestampPreservesRemoteCounterAndDevice() = scenario { source, replica ->
        source.database.tasks.update(task(t3).copy(title = "higher counter"))
        replica.database.tasks.update(task(t3).copy(title = "local"))
        val input = source.merge().replace("\"ts\":\"$t3\",\"ctr\":0,\"dev\":\"${TestCore.DEVICE_ID}\"",
            "\"ts\":\"$t3\",\"ctr\":42,\"dev\":\"QA-remote\"")
        assertTrue(input.contains("QA-remote"))
        replica.merge(input)
        assertEquals("higher counter", replica.database.tasks.list().single().title)
        val result = replica.merge(source.merge())
        assertTrue(result.contains("\"ctr\":42,\"dev\":\"QA-remote\""))
        assertEquals("42:QA-remote", replica.scalar("SELECT ctr || ':' || dev FROM legacy_v2_version WHERE entity_kind='v3/task' AND entity_uid='$parent'"))
    }

    @Test fun untouchedDefaultCategoryDoesNotOverrideAnIncomingVersion() {
        TestCore.open().use { source ->
            source.seed()
            val payload = source.merge()
                .replace("\"name\":\"工作\"", "\"name\":\"Remote preset\"")
                .replace("\"dev\":\"${TestCore.DEVICE_ID}\"", "\"dev\":\"a-remote\"")
            assertTrue(payload.contains("Remote preset"))
            TestCore.open().use { replica ->
                replica.database.tasks.create(task(t3))
                replica.merge(payload)
                assertEquals("Remote preset", replica.database.categories.find("preset.work")?.name)
                assertEquals(t3, replica.database.tasks.find(parent)?.updatedAt)
            }
        }
    }

    @Test fun earlierTimestampAtNanosecondPrecisionCascadesAndNewerIsUntouched() {
        val path = TestDirs.newTempDir("precise").resolve("synthetic.db").toAbsolutePath()
        val driver = JvmDatabaseDriverFactory(path).createDriver()
        try {
            val db = AppDatabase(driver)
            val stamp = "2026-12-19T16:00:00Z"
            val entries = listOf(
                "2026-12-19T15:59:59.999999999Z" to 1L,
                "2026-12-19T16:00:00.000000000Z" to 1L,
                "2026-12-19T16:00:00.000000001Z" to 0L,
                "2026-12-19T16:00:00.123Z" to 0L,
                "2026-12-19T17:00:00+01:00" to 1L,
                "not-a-timestamp" to 0L,
            )
            db.transaction {
                db.taskQueries.insertTask(parent, "Time", "", null, null, "active", null, null, 0, null, t0, t0, 0)
                entries.forEachIndexed { index, (ts, _) ->
                    db.taskSubtaskQueries.insertSubtask(id(50 + index), parent, "sub", 0, index.toLong(), t0, ts, 0)
                }
                db.taskQueries.softDeleteTask(stamp, parent)
            }
            val rows = db.taskSubtaskQueries.selectAllForTask(parent).executeAsList().sortedBy { it.sort_order }
            assertEquals(entries.map { it.second }, rows.map { it.is_deleted })
            assertEquals(entries.map { (ts, flag) -> if (flag == 1L) stamp else ts }, rows.map { it.updated_at })
        } finally { driver.close() }
    }

    @Test fun invalidMatchingTimestampsDoNotAuthorizeAChildRewrite() {
        val path = TestDirs.newTempDir("invalid").resolve("synthetic.db").toAbsolutePath()
        val driver = JvmDatabaseDriverFactory(path).createDriver()
        try {
            val db = AppDatabase(driver)
            db.transaction {
                db.taskQueries.insertTask(parent, "Time", "", null, null, "active", null, null, 0, null, t0, t0, 0)
                db.taskSubtaskQueries.insertSubtask(child, parent, "sub", 0, 0, t0, "invalid", 0)
                db.taskQueries.softDeleteTask("invalid", parent)
            }
            assertEquals(0L, db.taskSubtaskQueries.selectAllForTask(parent).executeAsOne().is_deleted)
        } finally { driver.close() }
    }

    @Test fun nestedEditsAfterAnExportAreVisibleToTheNextMergeAndRollbackIsAtomic() = scenario { source, replica ->
        source.erase()
        val remote = source.merge()
        assertFailsWith<IllegalStateException> {
            replica.transaction {
                replica.merge()
                replica.database.tasks.update(task(t3))
                replica.merge(remote)
                assertFalse(assertNotNull(replica.database.tasks.find(parent)).isDeleted)
                assertEquals(t3, replica.database.tasks.find(parent)?.updatedAt)
                error("rollback snapshot and version updates")
            }
        }
        assertEquals(t0, replica.database.tasks.find(parent)?.updatedAt)
        assertEquals(t0, replica.scalar("SELECT ts FROM legacy_v2_version WHERE entity_kind='v3/task' AND entity_uid='$parent'"))
        replica.merge(remote)
        replica.assertCascade()
    }

    @Test fun localEditsToCategoriesCapturesMemoriesAndProfileSurviveAnOlderMerge() {
        TestCore.open().use { source ->
            TestCore.open().use { replica ->
                val cat = Category(id(15), "category", "folder", "#808080", false, 1, t0, t0, false)
                val capture = CaptureItem(id(16), "idea", CaptureSource.MANUAL, t0, t0, false, false)
                val memory = MemoryFragment(id(17), "memory", "qa", t0, 5, t0, false)
                val profile = UserProfile(id(18), "QA", null, UserTier.FREE, t0, t0, false)
                source.database.categories.create(cat)
                source.database.captures.create(capture)
                source.database.memory.create(memory)
                source.database.profiles.create(profile)
                replica.merge(source.merge())
                source.database.categories.softDelete(cat.uid, t2)
                source.database.captures.delete(capture.uid, t2)
                source.database.memory.delete(memory.uid, t2)
                source.database.profiles.delete(profile.uid, t2)
                replica.database.categories.update(cat.copy(name = "latest", updatedAt = t3))
                replica.database.captures.update(capture.copy(text = "latest", updatedAt = t3))
                replica.database.memory.replaceSnapshot(listOf(memory.copy(content = "latest", updatedAt = t3)), null)
                replica.database.profiles.update(profile.copy(nickname = "latest", updatedAt = t3))
                source.merge(replica.merge(source.merge()))
                for (db in listOf(replica.database, source.database)) {
                    assertEquals("latest", db.categories.list().single { it.uid == cat.uid }.name)
                    assertEquals("latest", db.captures.list().single().text)
                    assertEquals("latest", db.memory.list().single().content)
                    assertFalse(assertNotNull(db.profiles.find(profile.uid)).isDeleted)
                    assertEquals("latest", db.profiles.find(profile.uid)?.nickname)
                }
            }
        }
    }

    @Test fun sourceBackupsReplaceRatherThanMergeAndClearThePreviousVersion() = scenario { source, replica ->
        val backup = source.database.backups.export()
        replica.database.tasks.update(task(t3))
        replica.merge()
        assertEquals(t3, replica.database.tasks.find(parent)?.updatedAt)
        replica.database.backups.restore(backup)
        assertEquals(t0, replica.database.tasks.find(parent)?.updatedAt)
        assertEquals(t0, replica.scalar("SELECT ts FROM legacy_v2_version WHERE entity_kind='v3/task' AND entity_uid='$parent'"))
        source.erase()
        replica.merge(source.merge())
        replica.assertCascade()
    }

    @Test fun memoryProfileWithNoChangelogUsesTheSingletonVersion() {
        TestCore.open().use { source ->
            TestCore.open().use { replica ->
                source.database.memory.updateUserProfile("earlier")
                val original = source.merge()
                val metadata = Json.parseToJsonElement(original).jsonObject.getValue("snapshot").jsonObject
                    .getValue("memory_user_profile").jsonObject
                val stamp = metadata.getValue("ver").jsonObject.getValue("ts").jsonPrimitive.content
                val earlier = original.replace(stamp, t0)
                val remote = original.replace(stamp, t1)
                replica.merge(earlier)
                replica.database.memory.updateUserProfile("later")
                replica.merge(remote)
                assertEquals("later", replica.database.memory.getUserProfile())
                assertEquals(TestCore.DEVICE_ID,
                    replica.scalar("SELECT dev FROM legacy_v2_version WHERE entity_kind='v3/memory_user_profile' AND entity_uid='singleton'"))
            }
        }
    }

    @Suppress("DEPRECATION")
    @Test fun localFocusAdjustmentWinsAgainstAnOlderDelete() {
        kotlinx.coroutines.runBlocking {
            TestCore.open().use { source ->
                TestCore.open().use { replica ->
                    source.seed()
                    val timer = source.database.createFocusTimerService()
                    val start = kotlinx.datetime.Instant.parse(t0)
                    timer.execute(FocusTimerCommand.Start(parent, FocusTimerMode.STOPWATCH, null), start)
                    val session = assertNotNull(timer.execute(FocusTimerCommand.Finish,
                        kotlinx.datetime.Instant.fromEpochMilliseconds(start.toEpochMilliseconds() + 240_000L)).session)
                    replica.merge(source.merge())
                    source.database.focusSessions.delete(session.uid, t1)
                    assertEquals(240L, session.durationSeconds)
                    assertEquals(com.deadliner.domain.focus.FocusTimerOutcome.INVALID_DURATION,
                        replica.database.focusSessions.adjustDuration(session.uid, 241L, t3).outcome)
                    assertEquals(com.deadliner.domain.focus.FocusTimerOutcome.APPLIED,
                        replica.database.focusSessions.adjustDuration(session.uid, 180L, t3).outcome)
                    assertEquals(180L, replica.database.focusSessions.find(session.uid)?.durationSeconds)
                    val updated = replica.merge(source.merge())
                    source.merge(updated)
                    assertEquals(180L, source.database.focusSessions.list().single().durationSeconds)
                    assertEquals(180L, replica.database.focusSessions.list().single().durationSeconds)
                }
            }
        }
    }

    private fun DesktopCoreContainer.stamp(kind: String = "task", uid: String = parent) =
        scalar("SELECT ts || ':' || ctr || ':' || dev FROM legacy_v2_version WHERE entity_kind='v3/$kind' AND entity_uid='$uid'")

    @Test fun sameMillisecondEditSurvivesReopenAndTwoBidirectionalMerges() {
        val dir = TestDirs.newTempDir("same-millisecond")
        TestCore.open().use { replica ->
            TestCore.open(dir).use { source ->
                source.seed()
                replica.merge(source.merge())
                source.database.tasks.update(task().copy(title = "second"))
            }
            TestCore.open(dir).use { source ->
                repeat(2) { source.merge(replica.merge(source.merge())) }
                assertEquals("second", replica.database.tasks.list().single().title)
                assertEquals("$t0:1:${TestCore.DEVICE_ID}", source.stamp())
                assertEquals(source.stamp(), replica.stamp())
            }
        }
    }

    @Test fun sameMillisecondDeletionPropagatesToTasksHabitsAndChildren() = scenario { source, replica ->
        source.database.tasks.delete(parent, t0)
        source.database.habits.delete(habit, t0)
        repeat(2) { source.merge(replica.merge(source.merge())) }
        assertTrue(replica.database.tasks.list().isEmpty())
        assertTrue(replica.database.habits.list().isEmpty())
        assertEquals("1:$t0", replica.childState())
        assertEquals("1:$t0", replica.recordState())
        assertEquals(source.stamp(), replica.stamp())
        assertEquals(source.stamp("habit", habit), replica.stamp("habit", habit))
    }

    @Test fun sameMillisecondChildChangesPropagateWithoutChangingTheParentTime() = scenario { source, replica ->
        val sub = task().subtasks.single().copy(content = "new text", isCompleted = true)
        source.database.tasks.update(task().copy(subtasks = listOf(sub)))
        source.database.habits.saveRecord(
            HabitRecord(record, habit, "2026-12-19", 4, HabitRecordStatus.COMPLETED, t0, t0, false))
        repeat(2) { source.merge(replica.merge(source.merge())) }
        assertEquals(listOf(sub), replica.database.tasks.list().single().subtasks)
        assertEquals(4, replica.database.habits.records(habit).single().count)
        assertEquals("$t0:1:${TestCore.DEVICE_ID}", replica.stamp())
        assertEquals("$t0:1:${TestCore.DEVICE_ID}", replica.stamp("habit", habit))
    }

    @Test fun oldWholeSecondsAndClockRollbackRemainMonotonicWithoutRewritingBusinessTime() {
        val whole = "2026-12-19T13:14:00Z"
        val fractional = "2026-12-19T13:14:00.123Z"
        TestCore.open().use { source ->
            TestCore.open().use { replica ->
                source.seed(whole)
                val old = source.merge()
                replica.merge(old)
                source.database.tasks.update(task(fractional).copy(title = "later"))
                replica.merge(source.merge(old))
                assertEquals("later", replica.database.tasks.list().single().title)
                assertEquals(fractional, replica.database.tasks.list().single().updatedAt)
                assertEquals("$whole:1:${TestCore.DEVICE_ID}", replica.stamp())
                source.database.tasks.update(task("2026-11-15T00:00:00.000Z").copy(title = "clock adjusted"))
                source.merge(replica.merge(source.merge()))
                assertEquals("clock adjusted", replica.database.tasks.list().single().title)
                assertEquals("$whole:2:${TestCore.DEVICE_ID}", replica.stamp())
            }
        }
    }

    @Test fun previousHigherCounterAndDevicePreservedOnReadAndAdvancedOnlyOnAnActualLocalWrite() {
        TestCore.open().use { source ->
            TestCore.open().use { replica ->
                source.seed()
                val original = source.merge()
                    .replace("\"ts\":\"$t0\",\"ctr\":0,\"dev\":\"${TestCore.DEVICE_ID}\"",
                        "\"ts\":\"$t0\",\"ctr\":41,\"dev\":\"QA-remote\"")
                replica.merge(original)
                val initial = "$t0:41:QA-remote"
                assertEquals(initial, replica.stamp())
                val preset = replica.stamp("category", "preset.work")
                repeat(3) { replica.merge(original); replica.database.backups.export() }
                assertEquals(initial, replica.stamp())
                assertFailsWith<IllegalStateException> {
                    replica.transaction {
                        replica.database.tasks.deleteSubtask(parent, child, t0)
                        replica.merge()
                        error("rollback local logical timestamp")
                    }
                }
                assertEquals(initial, replica.stamp())
                replica.database.tasks.deleteSubtask(parent, child, t0)
                val result = replica.merge(original)
                assertEquals("$t0:42:${TestCore.DEVICE_ID}", replica.stamp())
                assertEquals(initial, replica.stamp("habit", habit))
                assertEquals(preset, replica.stamp("category", "preset.work"))
                source.merge(result)
                assertTrue(source.database.tasks.list().single().subtasks.isEmpty())
            }
        }
    }

    @Test fun aLaterRealParentTimestampResetsACounterDespiteUnchangedOldChildren() = scenario { source, replica ->
        source.database.tasks.update(task().copy(title = "second"))
        source.merge()
        assertEquals("$t0:1:${TestCore.DEVICE_ID}", source.stamp())
        source.database.tasks.update(task().copy(title = "third", updatedAt = t3))
        replica.merge(source.merge())
        assertEquals("third", replica.database.tasks.list().single().title)
        assertEquals("$t3:0:${TestCore.DEVICE_ID}", replica.stamp())
    }

    @Test fun sameMillisecondCategoryAndCaptureEditsAdvanceTheirRespectiveVersions() {
        TestCore.open().use { source ->
            TestCore.open().use { replica ->
                val cat = Category(id(15), "category", "folder", "#808080", false, 1, t0, t0, false)
                val capture = CaptureItem(id(16), "idea", CaptureSource.MANUAL, t0, t0, false, false)
                source.database.categories.create(cat)
                source.database.captures.create(capture)
                replica.merge(source.merge())
                source.database.categories.update(cat.copy(name = "latest"))
                source.database.captures.update(capture.copy(text = "latest"))
                repeat(2) { source.merge(replica.merge(source.merge())) }
                assertEquals("latest", replica.database.categories.find(cat.uid)?.name)
                assertEquals("latest", replica.database.captures.list().single().text)
            }
        }
    }

    @Test fun counterOverflowAdvancesToTheNextWholeSecondWithoutWrapping() {
        TestCore.open().use { source ->
            TestCore.open().use { replica ->
                source.seed()
                val original = source.merge()
                    .replace("\"ts\":\"$t0\",\"ctr\":0,\"dev\":\"${TestCore.DEVICE_ID}\"",
                        "\"ts\":\"$t0\",\"ctr\":2147483647,\"dev\":\"QA-limit\"")
                replica.merge(original)
                assertEquals("$t0:2147483647:QA-limit", replica.stamp())
                replica.database.tasks.update(task().copy(title = "still writable"))
                source.merge(replica.merge(original))
                assertEquals("still writable", source.database.tasks.list().single().title)
                assertEquals("2026-12-19T13:14:01Z:0:${TestCore.DEVICE_ID}", source.stamp())
                assertEquals(t0, source.database.tasks.list().single().updatedAt)
            }
        }
    }

    @Test fun nestedExportsPublishRepeatedLocalTicksAndDeduplicateSiblingRecords() = scenario { source, replica ->
        val first = source.transaction {
            source.database.habits.saveRecord(
                HabitRecord(record, habit, "2026-12-19", 2, HabitRecordStatus.COMPLETED, t0, t0, false))
            source.database.habits.saveRecord(
                HabitRecord(id(9), habit, "2026-12-18", 3, HabitRecordStatus.COMPLETED, t0, t0, false),
                ChangeOperation.INSERT)
            val snapshot = source.merge()
            source.database.habits.saveRecord(
                HabitRecord(record, habit, "2026-12-19", 4, HabitRecordStatus.COMPLETED, t0, t0, false))
            snapshot
        }
        replica.merge(first)
        assertEquals("$t0:1:${TestCore.DEVICE_ID}", replica.stamp("habit", habit))
        assertEquals(5, replica.database.habits.records(habit).sumOf { it.count })
        replica.merge(source.merge(first))
        assertEquals("$t0:2:${TestCore.DEVICE_ID}", replica.stamp("habit", habit))
        assertEquals(7, replica.database.habits.records(habit).sumOf { it.count })
    }

    @Test fun aggregateRemovalAcceptsLegacyUtcOffsetsAndRejectsInvalidLeapSeconds() {
        val path = TestDirs.newTempDir("legacy-stamp").resolve("synthetic.db").toAbsolutePath()
        val driver = JvmDatabaseDriverFactory(path).createDriver()
        val cases = listOf(
            "2026-12-19T17:00:00+01" to 1L,
            "2026-12-19T17:00:00+0100" to 1L,
            "2026-12-19T17:00:00.000000001+0100" to 0L,
            "2026-12-18T23:59:60Z" to 0L,
            "2026-12-18T00:00:00+2500" to 0L,
        )
        try {
            val db = AppDatabase(driver)
            db.transaction {
                db.taskQueries.insertTask(parent, "Time", "", null, null, "active", null, null, 0, null, t0, t0, 0)
                cases.forEachIndexed { index, (ts, _) ->
                    db.taskSubtaskQueries.insertSubtask(id(80 + index), parent, "sub", 0, index.toLong(), t0, ts, 0)
                }
                db.taskQueries.softDeleteTask(t2, parent)
            }
            val rows = db.taskSubtaskQueries.selectAllForTask(parent).executeAsList().sortedBy { it.sort_order }
            assertEquals(cases.map { it.second }, rows.map { it.is_deleted })
            assertEquals(cases.map { (ts, flag) -> if (flag == 1L) t2 else ts }, rows.map { it.updated_at })
        } finally { driver.close() }
    }

    @Test fun anInvalidLeapSecondOnTheParentCannotAuthorizeAnyChildUpdate() {
        val path = TestDirs.newTempDir("invalid-parent").resolve("synthetic.db").toAbsolutePath()
        val driver = JvmDatabaseDriverFactory(path).createDriver()
        try {
            val db = AppDatabase(driver)
            db.transaction {
                db.taskQueries.insertTask(parent, "Time", "", null, null, "active", null, null, 0, null, t0, t0, 0)
                db.taskSubtaskQueries.insertSubtask(child, parent, "sub", 0, 0, t0, t0, 0)
                db.taskQueries.softDeleteTask("2026-12-19T23:59:60Z", parent)
            }
            assertEquals(0L, db.taskSubtaskQueries.selectAllForTask(parent).executeAsOne().is_deleted)
        } finally { driver.close() }
    }

    @Test fun ignoredAndForeignChangelogRowsCannotAdvanceAnExistingSnapshotVersion() {
        val dir = TestDirs.newTempDir("foreign-log")
        val path = TestCore.open(dir).use { local -> local.seed(); local.merge(); local.databasePath }
        val driver = JvmDatabaseDriverFactory(path).createDriver()
        try {
            val db = AppDatabase(driver)
            db.transaction {
                db.changeLogQueries.insertRemoteChangeIfAbsent(id(81), "task", parent, "UPDATE", null, 0, null, "foreign")
                db.changeLogQueries.insertChange(id(82), "task", parent, "UPDATE", null, 0, null, TestCore.DEVICE_ID, 1)
                db.changeLogQueries.insertChange(id(83), "task", parent, "UPDATE", null, 0, null, "foreign", 0)
            }
        } finally { driver.close() }
        TestCore.open(dir).use { reopened ->
            reopened.merge()
            assertEquals("$t0:0:${TestCore.DEVICE_ID}", reopened.stamp())
        }
    }

    @Test fun failedChildWriteRollsBackTheRemoteMergeAndAllowsImmediateRetry() = scenario { source, replica ->
        source.erase()
        val payload = source.merge()
        fun fixture(sql: String) {
            DriverManager.getConnection("jdbc:sqlite:" + replica.databasePath.toUri().toASCIIString()).use { db ->
                db.createStatement().use { st -> st.execute(sql) }
            }
        }
        fixture("""CREATE TRIGGER qa_block_child BEFORE UPDATE OF is_deleted ON task_subtask
            WHEN NEW.is_deleted=1 BEGIN SELECT RAISE(ABORT, 'qa blocked child'); END""")
        try {
            val failure = runCatching { replica.database.sync.mergeRemotePayload(payload).failureMessage }
            val message = failure.exceptionOrNull()?.message ?: failure.getOrNull()
            assertTrue(message?.contains("qa blocked child") == true, message)
            assertFalse(assertNotNull(replica.database.tasks.find(parent)).isDeleted)
            assertFalse(assertNotNull(replica.database.habits.find(habit)).isDeleted)
            assertEquals("0:$t0", replica.childState())
            assertEquals("0:$t0", replica.recordState())
            assertEquals("$t0:0:${TestCore.DEVICE_ID}", replica.stamp())
        } finally {
            fixture("DROP TRIGGER qa_block_child")
        }
        replica.merge(payload)
        replica.assertCascade()
    }

    private fun presetRace(deletedHere: Boolean = false, reload: Boolean = false, nested: Boolean = false) {
        val uid = "preset.work"
        val firstTime = "2026-01-03T00:00:01.000Z"
        val peerTime = "2026-01-03T00:00:02.000Z"
        TestCore.open().use { local ->
            TestCore.open().use { peer ->
                peer.merge(local.merge())
                val first = if (deletedHere) local else peer
                first.database.categories.softDelete(uid, firstTime)
                val old = first.merge()
                (if (deletedHere) peer else local).merge(old)
                if (reload) local.database.backups.restore(peer.database.backups.export())
                assertTrue(local.database.categories.find(uid)?.isDeleted != false)
                assertTrue(peer.database.categories.find(uid)?.isDeleted != false)
                peer.database.categories.restorePresets()
                peer.database.categories.softDelete(uid, peerTime)
                val stale = peer.merge()
                val journal = local.scalar("SELECT count(*) FROM changelog")
                var restored: Category? = null
                fun restoreAndMerge(): String {
                    if (nested) local.merge()
                    var notifications = 0
                    val commands = com.deadliner.windows.stores.CategoryCommands(
                        local.database, db = kotlinx.coroutines.Dispatchers.Unconfined, didChange = { notifications++ })
                    kotlinx.coroutines.runBlocking { commands.restorePresets() }
                    assertEquals(1, notifications)
                    val found = assertNotNull(local.database.categories.find(uid))
                    assertTrue(found.isPreset && !found.isDeleted && found.updatedAt > peerTime)
                    restored = found
                    return local.merge(stale)
                }
                val result = if (nested) local.transaction { restoreAndMerge() } else restoreAndMerge()
                assertEquals(journal, local.scalar("SELECT count(*) FROM changelog"))
                assertEquals(restored, local.database.categories.find(uid))
                peer.merge(result)
                assertEquals(restored?.updatedAt, peer.database.categories.find(uid)?.updatedAt)
                assertFalse(assertNotNull(peer.database.categories.find(uid)).isDeleted)
                listOf(old, stale, peer.merge()).forEach {
                    local.merge(it)
                    assertEquals(restored, local.database.categories.find(uid))
                }
            }
        }
    }

    @Test fun restoringALocallyDeletedPresetWinsOverAnOlderPeerDeletion() = presetRace(deletedHere = true)
    @Test fun restoringARemotelyDeletedPresetWinsWithoutALocalChangeLog() = presetRace()
    @Test fun restoringAPresetFromATombstoneOnlyBackupSurvivesOlderReplays() = presetRace(reload = true)
    @Test fun restoringAPresetAfterANestedExportPreventsAnOlderPeerDeletion() = presetRace(nested = true)

    @Test fun untouchedPresetsDoNotAcquireVersionsOnUnrelatedVersionReads() {
        val dir = TestDirs.newTempDir("unmodified-presets")
        val path = TestCore.open(dir).use { local ->
            local.database.categories.restorePresets()
            assertEquals("0", local.scalar("SELECT count(*) FROM legacy_v2_version"))
            local.databasePath
        }
        val driver = JvmDatabaseDriverFactory(path).createDriver()
        try {
            val db = AppDatabase(driver)
            db.transaction {
                assertNull(db.legacyV2VersionQueries.selectVersion("v3/task", parent).executeAsOneOrNull())
                assertTrue(db.legacyV2VersionQueries.selectVersionsForKind("v3/category").executeAsList().isEmpty())
            }
        } finally { driver.close() }
    }
}
