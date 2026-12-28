package com.deadliner.windows.stores

import com.deadliner.windows.TestCore
import com.deadliner.windows.core.CoreDispatchers
import com.deadliner.windows.core.DesktopCoreContainer
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import java.sql.DriverManager
import java.time.Instant
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** 灵感：经 Core 的 CaptureRepository 读写，合并规则与 Core 相同（Mac `CaptureTests.swift`；规格业务规则 §15）。 */
class CaptureStoreTest {
    private lateinit var core: DesktopCoreContainer
    private lateinit var store: CaptureStore
    private var tick = Instant.parse("2026-12-09T08:00:00Z")
    private var changes = 0

    @BeforeTest
    fun setUp() {
        core = TestCore.open()
        // 每次写入时间前进 1 秒，创建时间有先后。
        store = CaptureStore(core, clock = { tick.also { tick = tick.plusSeconds(1) } }, didChange = { changes += 1 })
    }

    @AfterTest
    fun tearDown() {
        store.close()
        core.close()
    }

    @Test
    fun createEditMergeConsumeAndDelete() = runBlocking {
        assertNull(store.create("   \n"))
        assertEquals(0, changes)
        val first = assertNotNull(store.create("  示例灵感一  "))
        val second = assertNotNull(store.create("示例灵感二"))
        assertEquals(listOf(second, first), store.items.value.map { it.id }, "新的在前")
        assertEquals("示例灵感一", store.items.value.last().text)

        store.update(first, "示例灵感一（改）")
        assertEquals("示例灵感一（改）", store.items.value.first { it.id == first }.text)
        store.update(first, "  ")
        assertEquals("示例灵感一（改）", store.items.value.first { it.id == first }.text, "空白不写")

        assertEquals(CaptureStore.Merged(first, "示例灵感一（改）"), store.merge(setOf(first)), "只选一条时不合并")
        assertNull(store.merge(emptySet()))
        val merged = assertNotNull(store.merge(setOf(second, first)))
        assertEquals("示例灵感一（改）\n\n---\n\n示例灵感二", merged.text, "按创建时间，与 Core 相同的分隔符")
        assertEquals(listOf(merged.id), store.items.value.map { it.id })
        assertNull(core.database.captures.listUnconsumed().firstOrNull { it.uid == first && !it.isDeleted })

        store.markConsumed(merged.id)
        assertTrue(store.items.value.isEmpty())
        assertEquals(true, core.database.captures.find(merged.id)?.isConsumed)

        val third = assertNotNull(store.create("示例灵感三"))
        store.searchText = " 三 "
        assertEquals(listOf(third), store.visibleItems().map { it.id })
        store.searchText = "不存在"
        assertTrue(store.visibleItems().isEmpty())
        store.delete(listOf(third))
        assertTrue(store.items.value.isEmpty())
        assertTrue(changes >= 6)
    }

    @Test
    fun duplicateQueuedMergesCommitOnce() = runBlocking {
        val first = assertNotNull(store.create("灵感甲"))
        val second = assertNotNull(store.create("灵感乙"))
        val ids = setOf(first, second)
        val release = CountDownLatch(1)
        CoreDispatchers.db.executor.execute { release.await(10, TimeUnit.SECONDS) }
        val attempts = try {
            List(2) { async(start = CoroutineStart.UNDISPATCHED) { store.merge(ids) } }
        } finally {
            release.countDown()
        }
        val merged = attempts.mapNotNull { it.await() }.single()
        assertEquals("灵感甲\n\n---\n\n灵感乙", merged.text)
        store.reload()
        assertEquals(listOf(merged.id), store.items.value.map { it.id })
        assertNull(store.merge(setOf(first, merged.id)), "原件不完整时不能回退为单条整理")
        assertEquals(3, changes)
    }

    @Test
    fun rejectedSecondDeletionRollsBackEntireMergeAndAllowsRetry() = runBlocking {
        val first = assertNotNull(store.create("灵感甲"))
        val second = assertNotNull(store.create("灵感乙"))
        val ids = setOf(first, second)
        val before = store.items.value
        DriverManager.getConnection("jdbc:sqlite:" + core.databasePath.toUri().toASCIIString()).use { db ->
            db.createStatement().use { sql ->
                sql.execute(
                    "CREATE TRIGGER reject_delete BEFORE UPDATE ON capture_item " +
                        "WHEN NEW.uid = '$second' AND NEW.is_deleted = 1 BEGIN SELECT RAISE(ABORT, 'test failure'); END",
                )
                assertFailsWith<Exception> { store.merge(ids) }
                assertEquals(before, store.items.value)
                store.reload()
                assertEquals(before, store.items.value)
                assertEquals(2, changes)
                sql.execute("DROP TRIGGER reject_delete")
            }
        }
        val merged = assertNotNull(store.merge(ids))
        assertEquals(listOf(merged.id), store.items.value.map { it.id })
        assertEquals(3, changes)
    }

    @Test
    fun reloadSeesExternalWrites() = runBlocking {
        val other = CaptureStore(core)
        val id = assertNotNull(other.create("示例：别处写的"))
        assertTrue(store.items.value.isEmpty())
        store.reload()
        assertEquals(listOf(id), store.items.value.map { it.id })
        other.close()
    }

    @Test
    fun titleAndNote() {
        assertEquals("开始每周复盘" to "周日晚上 20:00\n准备模板", CaptureStore.titleAndNote("开始每周复盘\n周日晚上 20:00\n准备模板"))
        assertEquals("只有一行" to "", CaptureStore.titleAndNote("\n\n只有一行"))
        assertEquals("合并后" to "---\n---\n\n第二条", CaptureStore.titleAndNote("---\n合并后\n---\n\n第二条"), "跳过只有 --- 的行")
        assertEquals("" to "", CaptureStore.titleAndNote(""))
        assertEquals("缩进的标题" to "", CaptureStore.titleAndNote("\t 缩进的标题 \t"))

        val long = "长".repeat(70)
        val (title, note) = CaptureStore.titleAndNote(long)
        assertEquals(60, title.length)
        assertEquals(10, note.length)
        val (_, noteWithRest) = CaptureStore.titleAndNote(long + "\n备注")
        assertEquals("长".repeat(10) + "\n备注", noteWithRest)
        // 按字形簇计数：表情（含肤色修饰）算一个字。
        val emoji = "👍🏽".repeat(61)
        assertEquals("👍🏽".repeat(60), CaptureStore.titleAndNote(emoji).first)
        assertEquals("👍🏽", CaptureStore.titleAndNote(emoji).second)
        // `\r\n` 在 Swift 里是一个字符，不拆行。
        assertEquals("甲\r\n乙" to "", CaptureStore.titleAndNote("甲\r\n乙"))
    }

    @Test
    fun visibleFilter() {
        val items = listOf(CaptureStore.Idea("1", "Read Book", null, null), CaptureStore.Idea("2", "写周报", null, null))
        assertEquals(listOf("1"), CaptureStore.visible(items, " book ").map { it.id })
        assertEquals(items, CaptureStore.visible(items, "  "))
    }
}
