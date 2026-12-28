package com.deadliner.windows.core

import app.cash.sqldelight.db.QueryResult
import app.cash.sqldelight.db.SqlDriver
import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import com.deadliner.db.AppDatabase
import com.deadliner.domain.category.CategoryMutation
import com.deadliner.domain.category.CategoryMutationRequest
import com.deadliner.domain.task.Task
import com.deadliner.domain.task.TaskState
import com.deadliner.platform.PlatformIdentity
import com.deadliner.windows.TestCore
import com.deadliner.windows.TestDirs
import java.nio.file.Path
import java.util.concurrent.CountDownLatch
import java.util.concurrent.CyclicBarrier
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import kotlin.concurrent.thread
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** N6：两个线程同时写库（应用的 db 线程与同步的 IO 线程）。事务用 `BEGIN IMMEDIATE`，先读后写不再报 `SQLITE_BUSY`。 */
class ImmediateTransactionTest {
    private fun path(): Path = TestDirs.newTempDir("immediate").resolve(DesktopCoreContainer.DATABASE_FILE_NAME).toAbsolutePath()

    private fun SqlDriver.run(sql: String) {
        execute(null, sql, 0, null).value
    }

    private fun SqlDriver.number(sql: String): Long = executeQuery(null, sql, { cursor ->
        cursor.next()
        QueryResult.Value(cursor.getLong(0) ?: 0L)
    }, 0, null).value

    /**
     * 两个线程都开着事务、都读过，再各自写一次。[rendezvous] 让两边读完后互相等一下（IMMEDIATE 时第二个线程进不来，等不到就继续）。
     * 返回两个线程各自的异常。
     */
    private fun readThenWriteTwice(driver: SqlDriver): List<Throwable?> {
        driver.run("CREATE TABLE probe(value INTEGER NOT NULL)")
        driver.run("INSERT INTO probe VALUES (0)")
        val database = AppDatabase(driver)
        val rendezvous = CyclicBarrier(2)
        val errors = List(2) { AtomicReference<Throwable?>() }
        errors.map { error ->
            thread {
                try {
                    database.transaction {
                        val value = driver.number("SELECT value FROM probe")
                        runCatching { rendezvous.await(500, TimeUnit.MILLISECONDS) }
                        driver.run("UPDATE probe SET value = ${value + 1}")
                    }
                } catch (e: Throwable) {
                    error.set(e)
                }
            }
        }.forEach { it.join(20_000) }
        return errors.map { it.get() }
    }

    @Test
    fun readThenWriteTransactionsQueueInsteadOfFailing() {
        val driver = JvmDatabaseDriverFactory(path()).createDriver()
        try {
            assertIs<ImmediateTransactionDriver>(driver)
            assertEquals(listOf(null, null), readThenWriteTwice(driver))
            assertEquals(2, driver.number("SELECT value FROM probe"), "no update may be lost")
        } finally {
            driver.close()
        }
    }

    /** 对照：SQLDelight 自带的驱动（DEFERRED）在同样的顺序下一定有一个事务失败。哪天它改了，这个包装就可以去掉。 */
    @Test
    fun plainDriverFailsInTheSameSequence() {
        val driver = JdbcSqliteDriver("jdbc:sqlite:" + path().toUri().toASCIIString())
        try {
            val errors = readThenWriteTwice(driver).filterNotNull()
            assertEquals(1, errors.size, "errors = $errors")
            assertTrue(errors.single().message.orEmpty().contains("SQLITE_BUSY"), "message = ${errors.single().message}")
        } finally {
            driver.close()
        }
    }

    /** 等锁超时（sqlite-jdbc 默认 3 秒）后这个线程还能正常开事务：失败的事务不能留在线程上。 */
    @Test
    fun timedOutBeginLeavesTheThreadUsable() {
        val driver = JvmDatabaseDriverFactory(path()).createDriver()
        driver.run("CREATE TABLE probe(value INTEGER NOT NULL)")
        val database = AppDatabase(driver)
        val locked = CountDownLatch(1)
        val release = CountDownLatch(1)
        val holder = thread {
            database.transaction {
                locked.countDown()
                release.await(20, TimeUnit.SECONDS)
            }
        }
        try {
            assertTrue(locked.await(10, TimeUnit.SECONDS))
            val failure = assertFailsWith<Exception> { database.transaction { driver.run("INSERT INTO probe VALUES (1)") } }
            assertTrue(failure.message.orEmpty().contains("SQLITE_BUSY"), "message = ${failure.message}")
            assertNull(driver.currentTransaction())
            release.countDown()
            holder.join(10_000)
            database.transaction { driver.run("INSERT INTO probe VALUES (2)") }
            assertNull(driver.currentTransaction())
            // 换一个线程（另一个连接）读：确认真的提交了。
            var seen = -1L
            thread { seen = driver.number("SELECT SUM(value) FROM probe") }.join(10_000)
            assertEquals(2, seen)
        } finally {
            release.countDown()
            holder.join(10_000)
            driver.close()
        }
    }

    @Test
    fun rollbackAndNestedTransactionsStillWork() {
        val driver = JvmDatabaseDriverFactory(path()).createDriver()
        try {
            driver.run("CREATE TABLE probe(value INTEGER NOT NULL)")
            val database = AppDatabase(driver)
            assertFailsWith<IllegalStateException> {
                database.transaction {
                    driver.run("INSERT INTO probe VALUES (1)")
                    error("示例错误")
                }
            }
            assertEquals(0, driver.number("SELECT COUNT(*) FROM probe"))
            database.transaction {
                driver.run("INSERT INTO probe VALUES (1)")
                assertNotNull(driver.currentTransaction())
                database.transaction { driver.run("INSERT INTO probe VALUES (2)") }
            }
            assertNull(driver.currentTransaction())
            assertEquals(2, driver.number("SELECT COUNT(*) FROM probe"))
        } finally {
            driver.close()
        }
    }

    /** 经 Core 的仓库从两个线程连续写任务和分类（业务表 + 变更日志），一条都不能丢。 */
    @Test
    fun coreRepositoriesWriteFromTwoThreads() {
        TestCore.open().use { container ->
            val db = container.database
            val rounds = 60
            val errors = List(2) { AtomicReference<Throwable?>() }
            val start = CyclicBarrier(2)
            fun writer(index: Int, body: (Int) -> Unit) = thread {
                try {
                    start.await(10, TimeUnit.SECONDS)
                    repeat(rounds, body)
                } catch (e: Throwable) {
                    errors[index].set(e)
                }
            }
            val tasks = writer(0) { i ->
                val now = CoreTimestamps.instant()
                db.tasks.create(
                    Task(
                        PlatformIdentity.newId(), "示例任务 $i", "", null, "2027-01-16T18:00:00", TaskState.ACTIVE,
                        null, null, false, null, now, now, false, emptyList(),
                    ),
                )
            }
            val categories = writer(1) { i ->
                db.categories.create(
                    CategoryMutation.create(
                        CategoryMutationRequest(null, "示例分类 $i", "folder", "#3B82F6"), PlatformIdentity.newId(), 100 + i, CoreTimestamps.instant(),
                    ),
                )
            }
            tasks.join(60_000)
            categories.join(60_000)
            assertEquals(listOf(null, null), errors.map { it.get() })
            assertEquals(rounds, db.tasks.list().count { it.title.startsWith("示例任务") })
            assertEquals(rounds, db.categories.list().count { it.name.startsWith("示例分类") })
        }
    }
}
