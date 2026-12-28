package com.deadliner.windows.core

import app.cash.sqldelight.SuspendingTransacterImpl
import app.cash.sqldelight.TransacterImpl
import app.cash.sqldelight.Query
import app.cash.sqldelight.db.QueryResult
import app.cash.sqldelight.db.SqlCursor
import app.cash.sqldelight.db.SqlDriver
import app.cash.sqldelight.db.SqlPreparedStatement
import app.cash.sqldelight.driver.jdbc.ConnectionManager
import app.cash.sqldelight.driver.jdbc.JdbcDriver
import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import com.deadliner.db.AppDatabase
import com.deadliner.db.DatabaseDriverFactory
import com.deadliner.db.LegacyV2VersionQueries
import com.deadliner.db.DeadlinerDatabase
import com.deadliner.platform.DeadlinerCoreVersion
import com.deadliner.platform.PlatformIdentity
import java.nio.file.Files
import java.nio.file.Path
import java.sql.Connection
import java.util.Properties
import java.util.concurrent.Executors
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.withContext

/**
 * JVM 产物里 `DatabaseDriverFactory` 只是接口，没有实现类（CLI 用的是 MainKt 里的匿名类），照 CLI 的写法自己实现。
 * URL 写成 `jdbc:sqlite:` + `file:///…`（中文和空格按百分号编码）。
 */
class JvmDatabaseDriverFactory(private val databasePath: Path) : DatabaseDriverFactory {
    override fun createDriver(): SqlDriver {
        require(databasePath.isAbsolute) { "databasePath must be absolute" }
        Files.createDirectories(databasePath.parent)
        return ImmediateTransactionDriver(
            JdbcSqliteDriver(
                url = "jdbc:sqlite:" + databasePath.toUri().toASCIIString(),
                properties = Properties().apply { setProperty("foreign_keys", "true") },
                schema = AppDatabase.Schema,
            ),
        )
    }
}

/**
 * 事务一开始就取写锁（`BEGIN IMMEDIATE`，07 gaps N6）。[JdbcSqliteDriver] 用的是 `BEGIN TRANSACTION`（DEFERRED）：先读后写的事务到第一次写时
 * 才去拿写锁，期间别的线程写过库就立即报 `SQLITE_BUSY`，`busy_timeout` 对这种升级不起作用。同步合并（IO 线程）与应用的写入
 * （db 线程）会同时进行，所以改成一开始就排队等锁（sqlite-jdbc 默认等 3 秒）。没有事务的单条读写不变。
 *
 * 只包一层驱动，不改 Core。每个线程一个连接、事务放在线程里，都还是 [driver] 的做法。
 */
internal class ImmediateTransactionDriver(private val driver: JdbcSqliteDriver) : JdbcDriver() {
    private val snapshot = ThreadLocal<SnapshotTransaction>()
    private val versions = LegacyV2VersionQueries(this)

    override fun getConnection(): Connection = driver.getConnection()
    override fun closeConnection(connection: Connection) = driver.closeConnection(connection)

    /**
     * `JdbcDriver.newTransaction` 先把事务记到线程上再调这里。DEFERRED 的 BEGIN 不会失败，IMMEDIATE 等锁超时会：
     * 这时必须把记录清掉，否则这个线程之后的事务都被当成嵌套在一个没开始的事务里，再也不会提交。
     */
    override fun Connection.beginTransaction() {
        try {
            prepareStatement("BEGIN IMMEDIATE").use { it.execute() }
            if (AppDatabase.Schema.version == 9L) snapshot.set(SnapshotTransaction(this))
        } catch (e: Throwable) {
            transaction = null // 同时关掉这个线程的连接（ThreadedConnectionManager）
            throw e
        }
    }

    override fun Connection.endTransaction() = with(driver) { this@endTransaction.endTransaction() }
    override fun Connection.rollbackTransaction() = with(driver) { this@rollbackTransaction.rollbackTransaction() }

    override var transaction: ConnectionManager.Transaction?
        get() = driver.transaction
        set(value) {
            if (value == null) snapshot.remove()
            driver.transaction = value
        }

    override fun <R> executeQuery(
        identifier: Int?,
        sql: String,
        mapper: (SqlCursor) -> QueryResult<R>,
        parameters: Int,
        binders: (SqlPreparedStatement.() -> Unit)?,
    ): QueryResult<R> {
        // The first version lookup in the Core transaction precedes applyOrIgnore. Keep the
        // write lock from this read through the merge, including on retries and nested calls.
        if (identifier != null && parameters == 2 && sql.startsWith("SELECT ts, ctr, dev") && sql.contains("FROM legacy_v2_version")) {
            snapshot.get()?.beforeVersionRead(versions)
        }
        return super.executeQuery(identifier, sql, mapper, parameters, binders)
    }

    override fun execute(
        identifier: Int?,
        sql: String,
        parameters: Int,
        binders: (SqlPreparedStatement.() -> Unit)?,
    ): QueryResult<Long> {
        val current = if (identifier != null) snapshot.get() else null
        if (current != null) {
            when {
                parameters == 2 && (sql.startsWith("UPDATE task SET is_deleted") || sql.startsWith("UPDATE habit SET is_deleted")) ->
                    current.beforeParentDelete()
                parameters == 9 && sql.startsWith("INSERT INTO changelog") -> {
                    val inserted = super.execute(identifier, sql, parameters, binders)
                    if (inserted.value > 0) current.afterLocalChange(versions)
                    return inserted
                }
                sql.startsWith("INSERT OR IGNORE INTO category ") || sql.startsWith("UPDATE category SET name") ->
                    current.categoryWritten()
                sql.startsWith("INSERT OR REPLACE INTO legacy_v2_version") -> current.versionSaved()
                sql.startsWith("INSERT OR REPLACE INTO memory_user_profile") || sql.startsWith("DELETE FROM memory_user_profile") ->
                    current.localWrite()
            }
        }
        return super.execute(identifier, sql, parameters, binders)
    }

    override fun addListener(vararg queryKeys: String, listener: Query.Listener) = driver.addListener(*queryKeys, listener = listener)
    override fun removeListener(vararg queryKeys: String, listener: Query.Listener) = driver.removeListener(*queryKeys, listener = listener)
    override fun notifyListeners(vararg queryKeys: String) = driver.notifyListeners(*queryKeys)
    override fun close() = driver.close()
}

/** 对应 Mac 的 `MacCoreContainer`：每个进程只建一个 `DeadlinerDatabase`。 */
class DesktopCoreContainer private constructor(val databasePath: Path, val deviceId: String) : AutoCloseable {
    val database: DeadlinerDatabase
    private val transactions: TransacterImpl
    private val timerTransactions: SuspendingTransacterImpl

    init {
        // 必须在第一次写库之前：否则第一次业务写入抛 UninitializedPropertyAccessException 并回滚。
        PlatformIdentity.configure(deviceId)
        val driver = JvmDatabaseDriverFactory(databasePath).createDriver()
        transactions = object : TransacterImpl(driver) {}
        timerTransactions = object : SuspendingTransacterImpl(driver) {}
        database = try {
            DeadlinerDatabase.create(object : DatabaseDriverFactory {
                override fun createDriver(): SqlDriver = driver
            })
        } catch (failure: Throwable) {
            driver.close()
            throw failure
        }
    }

    /** 用同一 Core driver 包起多次仓库写入。事务按线程绑定，block 中不允许挂起。 */
    internal fun <T> transaction(block: () -> T): T = transactions.transactionWithResult { block() }

    /**
     * 仅用于在 Lifi 撤回冲突时核对快照，并执行 Core 的挂起式计时确认。JDBC 事务与线程绑定，
     * 单独使用一条短期线程，避免挂起时让其他页面的 db 命令进入同一事务。完成、取消或失败后关闭。
     */
    internal suspend fun <T> timerTransaction(block: suspend () -> T): T {
        val executor = Executors.newSingleThreadExecutor { Thread(it, "deadliner-timer-confirmation").apply { isDaemon = true } }
        return executor.asCoroutineDispatcher().use { isolated ->
            withContext(isolated) { timerTransactions.transactionWithResult { block() } }
        }
    }

    override fun close() = database.close()

    companion object {
        const val DATABASE_FILE_NAME = "deadliner_new_era.db"

        fun open(root: Path, settings: SettingsStore): DesktopCoreContainer {
            configureSqliteNativeDirectory(root)
            return DesktopCoreContainer(root.resolve(DATABASE_FILE_NAME).toAbsolutePath(), DeviceIdentity.current(settings))
        }

        /** sqlite-jdbc 第一次连接时把原生库解压到 org.sqlite.tmpdir；放到数据目录下，避开受限的 %TEMP%。 */
        fun configureSqliteNativeDirectory(root: Path) {
            if (System.getProperty("org.sqlite.tmpdir") != null) return
            val dir = root.resolve("native")
            Files.createDirectories(dir)
            System.setProperty("org.sqlite.tmpdir", dir.toString())
        }

        val coreVersion: String get() = DeadlinerCoreVersion.value
    }
}
