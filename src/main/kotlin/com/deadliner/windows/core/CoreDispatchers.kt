package com.deadliner.windows.core

import kotlinx.coroutines.ExecutorCoroutineDispatcher
import kotlinx.coroutines.asCoroutineDispatcher
import java.util.concurrent.Executors

/**
 * Core 的仓库方法都是同步阻塞的 JDBC 调用（core-api §3.1）。宿主的所有读写都排到同一条 `deadliner-db` 线程上：
 * - 命令 `withContext(db)` 返回后再刷新，读取一定排在写入之后（多线程的 `Dispatchers.Default` 可能让旧读取晚到、覆盖新结果）；
 * - 固定线程 = 宿主只占一个 SQLite 连接（驱动按线程分连接，事务绑定线程）；
 * - 不占 EDT（JVM 实测 §6.1）。
 * Mac 的命令在主线程同步读写（天然串行）；这里的串行线程起同样的作用。守护线程，不阻止进程退出。
 */
object CoreDispatchers {
    val db: ExecutorCoroutineDispatcher = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "deadliner-db").apply { isDaemon = true }
    }.asCoroutineDispatcher()
}
