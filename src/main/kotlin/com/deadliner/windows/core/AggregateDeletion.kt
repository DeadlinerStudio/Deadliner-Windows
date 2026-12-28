package com.deadliner.windows.core

import java.sql.Connection
import org.sqlite.Function

/**
 * In the pinned schema, snapshot merge tombstones the parent only. Local repository deletes
 * already mark the children. Keep those existing stamps and any newer local changes intact.
 *
 * TEMP triggers live on the writing connection only. They are never persisted in the database
 * or run retroactively, and the child updates roll back together with the original statement.
 */
internal fun Connection.installAggregateDeletionTriggers() {
    createStatement().use { statement ->
        Function.create(this, "deadliner_not_later", NotLater(), 2, Function.FLAG_DETERMINISTIC)
        statement.execute(TASK_TOMBSTONE)
        statement.execute(HABIT_TOMBSTONE)
    }
}

// UTC timestamps may omit fractions or carry nanoseconds. SQLite Julian days round them.
private class NotLater : Function() {
    override fun xFunc() {
        val child = CoreDates.parseInstant(value_text(0))
        val parent = CoreDates.parseInstant(value_text(1))
        result(if (child != null && parent != null && child <= parent) 1 else 0)
    }
}

private val TASK_TOMBSTONE = """
    CREATE TEMP TRIGGER IF NOT EXISTS deadliner_deleted_task_children
    AFTER UPDATE OF is_deleted ON main.task
    WHEN OLD.is_deleted = 0 AND NEW.is_deleted = 1
    BEGIN
        UPDATE task_subtask SET is_deleted = 1, updated_at = NEW.updated_at
        WHERE task_uid = NEW.uid AND is_deleted = 0
          AND deadliner_not_later(updated_at, NEW.updated_at);
    END
""".trimIndent()

private val HABIT_TOMBSTONE = """
    CREATE TEMP TRIGGER IF NOT EXISTS deadliner_deleted_habit_records
    AFTER UPDATE OF is_deleted ON main.habit
    WHEN OLD.is_deleted = 0 AND NEW.is_deleted = 1
    BEGIN
        UPDATE habit_record SET is_deleted = 1, updated_at = NEW.updated_at
        WHERE habit_uid = NEW.uid AND is_deleted = 0
          AND deadliner_not_later(updated_at, NEW.updated_at);
    END
""".trimIndent()
