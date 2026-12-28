package com.deadliner.windows.core

import java.io.InputStream
import java.nio.charset.StandardCharsets
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.FileAlreadyExistsException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption

/**
 * 整个写好再换上去（Mac `Data.write(to:options: .atomic)`）：先写同目录的临时文件再改名，中途失败不会留下半个文件、也不动原来的文件。
 * 文件系统不支持原子改名时（个别网络盘）退回普通改名。失败时抛出原来的异常。
 *
 * 设置（[SettingsStore]）、备份、云端备份、头像、复盘导出都用它。[write] 不建目录（Mac 也不建），需要时先调 `Files.createDirectories`。
 */
object AtomicFiles {
    fun write(target: Path, bytes: ByteArray) {
        stage(target, { Files.write(it, bytes) }) { temporary ->
            try {
                Files.move(temporary, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
            } catch (e: AtomicMoveNotSupportedException) {
                Files.move(temporary, target, StandardCopyOption.REPLACE_EXISTING)
            }
        }
    }

    /** 自动备份重名时保留旧副本。ATOMIC_MOVE 可能直接覆盖目标，因此用同目录的非覆盖移动。 */
    fun writeUnique(target: Path, bytes: ByteArray): Path = stage(target, { Files.write(it, bytes) }) { temporary ->
        moveToFreeName(temporary, target)
    }

    /** 下载失败时只清除临时文件，完整读到 EOF 后才发布备份。 */
    fun writeUnique(target: Path, input: InputStream, validate: (Path) -> Unit = {}): Path = stage(target, { temporary ->
        Files.newOutputStream(temporary).use { output -> input.copyTo(output) }
        validate(temporary)
    }) { temporary -> moveToFreeName(temporary, target) }

    @Synchronized
    internal fun moveToFreeName(temporary: Path, target: Path): Path {
        val name = target.fileName.toString()
        val stem = name.substringBeforeLast('.')
        val extension = name.removePrefix(stem)
        var candidate = target
        var number = 2
        while (true) {
            try {
                return Files.move(temporary, candidate)
            } catch (_: FileAlreadyExistsException) {
                candidate = target.resolveSibling("$stem-${number++}$extension")
            }
        }
    }

    private inline fun <T> stage(target: Path, write: (Path) -> Unit, publish: (Path) -> T): T {
        val directory = target.toAbsolutePath().parent
        val temporary = Files.createTempFile(directory, ".deadliner-", ".tmp")
        try {
            write(temporary)
            return publish(temporary)
        } finally {
            Files.deleteIfExists(temporary)
        }
    }

    /** UTF-8，不带 BOM。 */
    fun writeString(target: Path, text: String) = write(target, text.toByteArray(StandardCharsets.UTF_8))
}
