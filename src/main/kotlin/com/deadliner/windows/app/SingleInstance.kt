package com.deadliner.windows.app

import com.deadliner.windows.core.AtomicFiles
import com.deadliner.windows.platform.WindowsNative
import java.io.Closeable
import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.nio.channels.FileChannel
import java.nio.channels.FileLock
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.nio.file.StandardOpenOption
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread

/**
 * 单实例（01 验收「同时只能运行一个实例；再次启动会激活已有主窗口」）。
 * 数据目录下 `instance.lock` 加文件锁；拿到锁的进程在 127.0.0.1 的随机端口监听，端口写进 `instance.port`。
 * 后启动的进程拿不到锁时连上这个端口发一句 `activate`，然后退出。若系统禁止监听，
 * 同一目录下用文件传递相同的单一信号，文件锁照常生效。
 */
class SingleInstance private constructor(
    private val channel: FileChannel,
    private val lock: FileLock,
    private val server: ServerSocket?,
    private val portFile: Path,
) : Closeable {
    private val closed = AtomicBoolean()
    // 监听器先于数据库和 UI 就绪。就绪前的多次前台请求只需要唤起一次。
    private var activationPending = false
    private var readingSocket: Socket? = null
    @Volatile
    var onActivate: (() -> Unit)? = null
        set(value) {
            val replay = synchronized(this) {
                field = value
                if (value != null && activationPending && !closed.get()) {
                    activationPending = false
                    true
                } else false
            }
            if (replay) value?.invoke()
        }

    private fun activate() {
        val handler = synchronized(this) {
            if (closed.get()) return
            onActivate.also { if (it == null) activationPending = true }
        }
        handler?.invoke()
    }

    private val signalFile = portFile.resolveSibling(SIGNAL_FILE)
    private val listener = thread(name = "single-instance", isDaemon = true) {
        // 第一个进程持锁、尚未发布端点时，后启动的进程可能已经留下文件请求。
        var checkStartupSignal = true
        while (!closed.get()) {
            try {
                val activated = if (checkStartupSignal) {
                    checkStartupSignal = false
                    consumeSignal()
                } else if (server != null) {
                    server.accept().use { socket ->
                        synchronized(this) {
                            if (closed.get()) return@use false
                            readingSocket = socket
                        }
                        try {
                            socket.soTimeout = 2000
                            // There is exactly one short ASCII command. Never accumulate an unbounded line.
                            val input = socket.getInputStream()
                            ACTIVATE.all { input.read() == it.code } && when (input.read()) {
                                -1, 10, 13 -> true
                                else -> false
                            }
                        } finally {
                            synchronized(this) { readingSocket = null }
                        }
                    }
                } else {
                    Thread.sleep(200)
                    consumeSignal()
                }
                if (activated) activate()
            } catch (_: InterruptedException) {
                break
            } catch (_: Exception) {
                // 关闭时 accept 抛出；单次连接出错不影响继续监听。
            }
        }
    }

    @Synchronized
    private fun consumeSignal(): Boolean {
        if (closed.get() || !Files.isRegularFile(signalFile, LinkOption.NOFOLLOW_LINKS)) return false
        val valid = Files.size(signalFile) == ACTIVATE.length.toLong() && Files.readString(signalFile) == ACTIVATE
        return Files.deleteIfExists(signalFile) && valid
    }

    @Synchronized
    override fun close() {
        if (!closed.compareAndSet(false, true)) return
        listener.interrupt()
        runCatching { readingSocket?.close() }
        runCatching { server?.close() }
        runCatching { Files.deleteIfExists(portFile) }
        if (server == null) runCatching { Files.deleteIfExists(signalFile) }
        runCatching { lock.release() }
        runCatching { channel.close() }
    }

    companion object {
        private const val ACTIVATE = "activate"
        private const val FILE_MODE = "file"
        internal const val SIGNAL_FILE = "instance.activate"
        const val LOCK_FILE = "instance.lock"
        const val PORT_FILE = "instance.port"

        /** 拿到锁返回实例；已有实例在运行时通知它激活并返回 null。 */
        fun acquire(root: Path): SingleInstance? = acquire(root) { ServerSocket(0, 4, InetAddress.getLoopbackAddress()) }

        internal fun acquire(root: Path, listen: () -> ServerSocket): SingleInstance? {
            Files.createDirectories(root)
            val portFile = root.resolve(PORT_FILE)
            val channel = FileChannel.open(root.resolve(LOCK_FILE), StandardOpenOption.CREATE, StandardOpenOption.WRITE)
            val lock = try {
                channel.tryLock()
            } catch (_: Exception) {
                null
            }
            if (lock == null) {
                channel.close()
                signalExisting(portFile)
                return null
            }
            var server: ServerSocket? = null
            try {
                // 只在开始监听之前清理上次异常退出留下的信号，保留初始化过程中到达的新请求。
                Files.deleteIfExists(root.resolve(SIGNAL_FILE))
                if (Files.isRegularFile(portFile, LinkOption.NOFOLLOW_LINKS)) Files.deleteIfExists(portFile)
                server = try { listen() } catch (_: IOException) { null } catch (_: SecurityException) { null }
                AtomicFiles.writeString(portFile, server?.localPort?.toString() ?: FILE_MODE)
                return SingleInstance(channel, lock, server, portFile)
            } catch (failure: Throwable) {
                runCatching { server?.close() }
                runCatching { channel.close() }
                throw failure
            }
        }

        private fun signalExisting(portFile: Path) {
            // Windows 前台锁：这个进程是用户刚启动的，持有前台权限，先交出去，已有实例的 toFront() 才能真正激活窗口。
            WindowsNative.allowAnyProcessToTakeForeground()
            // 文件锁生效早于端点发布。短暂等待清理旧文件后，若仍在初始化则留下文件请求。
            val started = System.nanoTime()
            do {
                val endpoint = runCatching { Files.readString(portFile).trim() }.getOrNull()
                if (endpoint == FILE_MODE || (endpoint == null && System.nanoTime() - started >= TimeUnit.MILLISECONDS.toNanos(200))) {
                    if (sendFileActivation(portFile)) return
                } else if (endpoint != null && sendSocketActivation(endpoint)) return
                try { Thread.sleep(25) } catch (_: InterruptedException) {
                    Thread.currentThread().interrupt()
                    return
                }
            } while (System.nanoTime() - started < TimeUnit.SECONDS.toNanos(3))
        }

        private fun sendFileActivation(portFile: Path): Boolean = runCatching {
            val signal = portFile.resolveSibling(SIGNAL_FILE)
            AtomicFiles.writeString(signal, ACTIVATE)
            // 写信号期间可能刚好发布了回环端点。双方仅删除文件成功的一方负责激活，避免重复。
            val published = runCatching { Files.readString(portFile).trim() }.getOrNull()
            published == null || published == FILE_MODE || !Files.deleteIfExists(signal) || sendSocketActivation(published)
        }.getOrDefault(false)

        private fun sendSocketActivation(endpoint: String): Boolean {
            val port = endpoint.toIntOrNull()?.takeIf { it in 1..65535 } ?: return false
            return runCatching {
                Socket().use { socket ->
                    socket.connect(InetSocketAddress(InetAddress.getLoopbackAddress(), port), 200)
                    socket.getOutputStream().write("$ACTIVATE\n".toByteArray(StandardCharsets.UTF_8))
                    socket.getOutputStream().flush()
                }
            }.isSuccess
        }
    }
}
