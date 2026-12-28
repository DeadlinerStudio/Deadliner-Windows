package com.deadliner.windows.core

import com.deadliner.db.LegacyV2VersionQueries
import com.deadliner.platform.PlatformIdentity
import java.sql.Connection
import java.time.Instant

/** Scoped to one outer JDBC transaction. No hooks outside schema 9 or on ordinary reads. */
internal class SnapshotTransaction(private val connection: Connection) {
    private val supported by lazy(LazyThreadSafetyMode.NONE) {
        connection.createStatement().use { statement ->
            statement.executeQuery("PRAGMA main.user_version").use { row ->
                row.next() && row.getInt(1) == 9
            }
        }
    }
    private var armed = false
    private var refreshed = false
    private var categoryWithoutVersion = false
    private var advanced: MutableSet<Pair<String, String>>? = null

    fun beforeParentDelete() {
        if (armed || !supported) return
        connection.installAggregateDeletionTriggers()
        armed = true
    }

    fun localWrite() { refreshed = false }

    // restorePresets inserts or revives rows without a local log. An incoming category also
    // writes these columns, but immediately saves its own version. Distinguish those two paths
    // so an import does not rescan all local documents for each category in a snapshot.
    fun categoryWritten() { categoryWithoutVersion = true }
    fun versionSaved() { categoryWithoutVersion = false }

    // The pinned repository emits one or more local log entries per aggregate save.
    // last_insert_rowid() is isolated to this JDBC connection. Inspect the new entry before
    // any further write, never an old pending entry or INSERT OR IGNORE from remote replay.
    fun afterLocalChange(versions: LegacyV2VersionQueries) {
        localWrite()
        if (!supported) return
        val change = connection.localVersion() ?: return
        if (change.device != PlatformIdentity.deviceId()) return
        val key = change.kind to change.uid
        if (advanced?.contains(key) == true) return
        val stamp = connection.aggregateTimestamp(change.kind, change.uid) ?: return
        if (stamp.isBlank() || change.ts < stamp) return
        val next = change.nextVersion() ?: return
        versions.upsertVersion(change.kind, change.uid, next.first, next.second, change.device).value
        (advanced ?: mutableSetOf<Pair<String, String>>().also { advanced = it }).add(key)
    }

    fun beforeVersionRead(versions: LegacyV2VersionQueries) {
        if ((refreshed && !categoryWithoutVersion) || !supported) return
        connection.refreshLocalSnapshotVersions(versions)
        categoryWithoutVersion = false
        advanced?.clear()
        refreshed = true
    }
}

/**
 * A real local save at the same clock tick as an exported value must be distinguishable from
 * a replay. Retain the greater logical timestamp, including the legacy whole-second spelling
 * (".123Z" sorts before "Z" in the locked protocol). Never alter the user's business timestamps.
 */
private data class LoggedVersion(val kind: String, val uid: String, val ts: String, val ctr: Long, val device: String) {
    fun nextVersion(): Pair<String, Long>? {
        if (ctr in 0L until Int.MAX_VALUE.toLong()) return ts to (ctr + 1L)
        if (ctr != Int.MAX_VALUE.toLong()) return null
        // Snapshot counters are Int32. Advance to the next UTC second instead of wrapping.
        val stored = CoreDates.parseInstant(ts) ?: return null
        val next = runCatching { Instant.ofEpochSecond(stored.epochSecond + 1L).toString() }.getOrNull()
        return next?.takeIf { it > ts }?.let { it to 0L }
    }
}

private fun Connection.localVersion(): LoggedVersion? = createStatement().use { statement ->
    statement.executeQuery(LAST_LOCAL_CHANGE).use { row ->
        if (!row.next()) null else LoggedVersion(
            row.getString(1), row.getString(2), row.getString(3), row.getLong(4), row.getString(5),
        )
    }
}

// task_subtask is always followed by an aggregate task log in the pinned repository,
// including deleteSubtask. habit_record can also be saved without touching habit.
private val LAST_LOCAL_CHANGE = """
    SELECT v.entity_kind, v.entity_uid, v.ts, v.ctr, c.device_id
    FROM changelog c
    JOIN legacy_v2_version v ON v.entity_kind = CASE c.table_name
        WHEN 'habit_record' THEN 'v3/habit' ELSE 'v3/' || c.table_name END
        AND v.entity_uid = CASE c.table_name
        WHEN 'habit_record' THEN (SELECT habit_uid FROM habit_record WHERE uid = c.record_id)
        ELSE c.record_id END
    WHERE c.rowid = last_insert_rowid() AND c.synced = 0 AND c.table_name <> 'task_subtask'
""".trimIndent()

private const val TASK_STAMP =
    "max(t.updated_at, coalesce((SELECT max(s.updated_at) FROM task_subtask s WHERE s.task_uid = t.uid), ''))"
private const val HABIT_STAMP =
    "max(h.updated_at, coalesce((SELECT max(r.updated_at) FROM habit_record r WHERE r.habit_uid = h.uid), ''))"

private fun Connection.aggregateTimestamp(kind: String, uid: String): String? {
    val select = when (kind) {
        "v3/task" -> "SELECT $TASK_STAMP FROM task t"
        "v3/habit" -> "SELECT $HABIT_STAMP FROM habit h"
        "v3/category", "v3/capture_item", "v3/focus_session", "v3/memory_fragment", "v3/user_profile" ->
            "SELECT updated_at FROM ${kind.removePrefix("v3/")}"
        else -> return null
    }
    return prepareStatement("$select WHERE uid = ?").use { statement ->
        statement.setString(1, uid)
        statement.executeQuery().use { row -> if (row.next()) row.getString(1) else null }
    }
}

/**
 * Schema 9 stores entity versions on export. Between an offline edit and the next export, merge
 * otherwise compares the incoming version against the version from the previous sync. Mirror
 * SnapshotV3Store.versionFor on that first read, inside the existing BEGIN IMMEDIATE transaction.
 * Core still compares (ts, ctr, dev) and applies the remote document or tombstone.
 *
 * Only IDs and stamps are read. Use the same text ordering and aggregate timestamps as the
 * locked snapshot writer, including deleted children. Do not initialize untouched preset versions
 * before the first merge. AI profile and memory replacement do not always append to changelog.
 */
private fun Connection.refreshLocalSnapshotVersions(versions: LegacyV2VersionQueries) {
    val pending = createStatement().use { statement ->
        statement.executeQuery(PENDING_VERSIONS).use { rows ->
            buildList {
                while (rows.next()) add(LocalVersion(rows.getString(1), rows.getString(2), rows.getString(3)))
            }
        }
    }
    if (pending.isEmpty()) return
    val device = PlatformIdentity.deviceId()
    pending.forEach { row ->
        versions.upsertVersion(row.kind, row.uid, row.ts, 0L, device).value
    }
}

private data class LocalVersion(val kind: String, val uid: String, val ts: String)

private val PENDING_VERSIONS = """
    WITH local_version(kind, uid, stamp) AS (
        SELECT 'v3/task', uid, $TASK_STAMP FROM task t
        UNION ALL SELECT 'v3/habit', uid, $HABIT_STAMP FROM habit h
        UNION ALL
        SELECT 'v3/category', uid, updated_at FROM category
        WHERE is_preset = 0 OR updated_at <> '1970-01-01T00:00:00Z'
        UNION ALL SELECT 'v3/focus_session', uid, updated_at FROM focus_session
        UNION ALL SELECT 'v3/capture_item', uid, updated_at FROM capture_item
        UNION ALL SELECT 'v3/memory_fragment', uid, updated_at FROM memory_fragment
        UNION ALL SELECT 'v3/memory_user_profile', 'singleton', updated_at FROM memory_user_profile WHERE singleton_id = 1
        UNION ALL SELECT 'v3/user_profile', uid, updated_at FROM user_profile
    )
    SELECT l.kind, l.uid, l.stamp FROM local_version l
    LEFT JOIN legacy_v2_version v ON v.entity_kind = l.kind AND v.entity_uid = l.uid
    WHERE trim(l.stamp) <> '' AND (v.ts IS NULL OR v.ts < l.stamp)
""".trimIndent()
