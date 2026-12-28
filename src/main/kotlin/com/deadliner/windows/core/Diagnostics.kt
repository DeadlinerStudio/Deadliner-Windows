package com.deadliner.windows.core

import com.deadliner.platform.PlatformLogSink
import java.io.BufferedOutputStream
import java.io.IOException
import java.io.OutputStream
import java.io.PrintStream
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.nio.file.StandardOpenOption

/**
 * 诊断日志。JVM 版 Core 的 `PlatformLogSink` 只往 `System.err` 打印（`configure` 是空实现），
 * 所以启动时（打开数据库之前）把 stderr 接到 `Diagnostics/deadliner-diagnostics.log`：
 * UTF-8，单文件 2 MiB，满了改名为 `.1`（只留一份），与 Mac 相同。
 * 只记数量、状态和错误信息，不写任务标题、备注和凭据。
 */
object Diagnostics {
    const val MAX_FILE_BYTES = 2L * 1024 * 1024
    const val LOG_FILE_NAME = "deadliner-diagnostics.log"
    const val CONSOLE_ENV = "DEADLINER_LOG_CONSOLE"

    fun directory(root: Path): Path = root.resolve("Diagnostics")

    /** 启动时第一件事，在打开数据库之前。返回诊断目录。 */
    fun configureCoreLog(root: Path, teeToConsole: Boolean = System.getenv(CONSOLE_ENV) != null): Path {
        val dir = directory(root)
        Files.createDirectories(dir)
        rotate(dir)
        val file = RollingFileOutputStream(dir.resolve(LOG_FILE_NAME), MAX_FILE_BYTES)
        val sink: OutputStream = if (teeToConsole) TeeOutputStream(file, System.err) else file
        System.setErr(PrintStream(sink, true, StandardCharsets.UTF_8))
        PlatformLogSink.configure(root.toString(), ProcessHandle.current().pid())   // JVM 上是空操作，保留以便将来替换实现
        return dir
    }

    fun rotate(dir: Path) {
        val file = dir.resolve(LOG_FILE_NAME)
        if (Files.exists(file) && Files.size(file) > MAX_FILE_BYTES) {
            Files.move(file, dir.resolve("$LOG_FILE_NAME.1"), StandardCopyOption.REPLACE_EXISTING)
        }
    }
}

/** 追加写入；写入前发现会超过上限，就把当前文件改名为 `.1` 再写新文件。 */
class RollingFileOutputStream(private val file: Path, private val maxBytes: Long) : OutputStream() {
    init { require(maxBytes > 0) }

    private var closed = false
    private var out: OutputStream = open()
    private var size: Long = if (Files.exists(file)) Files.size(file) else 0L

    @Synchronized override fun write(b: Int) = write(byteArrayOf(b.toByte()), 0, 1)

    @Synchronized override fun write(b: ByteArray, off: Int, len: Int) {
        if (closed) throw IOException("Stream closed")
        java.util.Objects.checkFromIndexSize(off, len, b.size)
        if (len == 0) return
        // Keep ordinary log records together. A single oversized write may span several files.
        if (size > 0 && len > maxBytes - size) roll()
        var cursor = off
        while (cursor < off + len) {
            if (size >= maxBytes) roll()
            val count = minOf((off + len - cursor).toLong(), maxBytes - size).toInt()
            out.write(b, cursor, count)
            cursor += count
            size += count
        }
    }

    @Synchronized override fun flush() = out.flush()

    @Synchronized override fun close() {
        if (closed) return
        closed = true
        out.close()
    }

    private fun roll() {
        out.close()
        Files.move(file, file.resolveSibling(file.fileName.toString() + ".1"), StandardCopyOption.REPLACE_EXISTING)
        out = open()
        size = 0
    }

    private fun open(): OutputStream = BufferedOutputStream(
        Files.newOutputStream(file, StandardOpenOption.CREATE, StandardOpenOption.APPEND, StandardOpenOption.WRITE),
    )
}

private class TeeOutputStream(private val first: OutputStream, private val second: OutputStream) : OutputStream() {
    override fun write(b: Int) { first.write(b); second.write(b) }
    override fun write(b: ByteArray, off: Int, len: Int) { first.write(b, off, len); second.write(b, off, len) }
    override fun flush() { first.flush(); second.flush() }
    override fun close() { first.close() }
}
