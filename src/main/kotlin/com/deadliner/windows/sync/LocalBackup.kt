package com.deadliner.windows.sync

import com.deadliner.db.DeadlinerDatabase
import com.deadliner.windows.core.AtomicFiles
import com.deadliner.windows.i18n.tr
import com.deadliner.windows.platform.safeFileName
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.file.AccessDeniedException
import java.nio.file.FileSystemException
import java.nio.file.Files
import java.nio.file.NoSuchFileException
import java.nio.file.Path
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * 本机备份文件（Mac `LocalBackup`，`Sync/LocalBackup.swift`）：内容由 Core 的 `BackupService.export()` 生成（完整快照，与其他客户端同一格式），
 * 导入由 `BackupService.restore()` 完成（整库替换，在一个事务里）。
 *
 * [export]、[restore] 读写数据库，调用方放在 `CoreDispatchers.db` 上；读文件与 [check] 放在 IO 线程。都不能在 EDT 上（backup §5.2）。
 * 界面经 `AppModel.importBackup` 导入（成功后刷新并核对计时）。诊断日志只记异常类名，不记 message（里面可能有任务标题）。
 */
class LocalBackup(
    private val database: DeadlinerDatabase,
    /** 导入前自动保存当前数据的位置（`<数据目录>/local-backups`），用时再建。 */
    val safetyDirectory: Path,
) {
    /** 导入失败；[message] 直接显示。 */
    sealed class ImportError(override val message: String) : Exception(message) {
        class NotBackup : ImportError(tr("这不是 Deadliner 的备份文件。"))

        /** Core 的说明是英文，原样附在后面。Core 抛的任何异常都包成它（N10）。 */
        class Rejected(val detail: String) : ImportError(tr("备份文件无法导入：%@", detail))
    }

    /** 原子写出全部数据（UTF-8，不带 BOM）。IO 异常原样抛出，说明文字见 [describe]。 */
    fun export(to: Path) = AtomicFiles.writeString(to, database.backups.export())

    /** 先把当前数据导出到 [safetyDirectory]，再用 [raw] 替换本机数据；返回自动备份的位置。Core 拒绝时本机数据不变。 */
    fun restore(raw: String, safetyDirectory: Path = this.safetyDirectory): Path {
        Files.createDirectories(safetyDirectory)
        val target = safetyDirectory.resolve(suggestedFileName(tr("导入前自动备份")))
        val safety = AtomicFiles.writeUnique(target, database.backups.export().encodeToByteArray())
        try {
            // check() preserves the original bytes, but Kotlin serialization does not accept a UTF-8 BOM.
            database.backups.restore(raw.removePrefix("\uFEFF"))
        } catch (e: Exception) {
            throw ImportError.Rejected(e.localizedMessage ?: e.javaClass.simpleName)
        }
        return safety
    }

    companion object {
        private val timestamp = DateTimeFormatter.ofPattern("yyyyMMdd-HHmm", Locale.ROOT)

        /** 默认文件名，例如 `Deadliner-备份-20261101-1530.json`（数字用 `Locale.ROOT`，经 `safeFileName`）。 */
        fun suggestedFileName(prefix: String = tr("Deadliner-备份"), now: ZonedDateTime = ZonedDateTime.now()): String =
            safeFileName("$prefix-${timestamp.format(now)}") + ".json"

        /**
         * 粗略确认是 Deadliner 备份（合法 UTF-8、顶层含 `snapshot` 对象），在确认框之前挡住选错的文件；返回原文。
         * @throws ImportError.NotBackup
         */
        fun check(bytes: ByteArray): String {
            val raw = try {
                Charsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString()
            } catch (_: CharacterCodingException) {
                throw ImportError.NotBackup()
            }
            val root = try {
                Json.parseToJsonElement(raw.removePrefix("\uFEFF")) as? JsonObject
            } catch (_: SerializationException) {
                null
            }
            if (root?.get("snapshot") !is JsonObject) throw ImportError.NotBackup()
            return raw
        }

        /** 导出失败、读文件失败的原因：系统说明，或「没有权限访问 …」（`file.accessDenied`）、「找不到 …」（`file.notFound`），见 backup §6.3。 */
        fun describe(error: Throwable): String {
            if (error is FileSystemException) {
                error.reason?.let { return it }
                val name = error.file?.let { Path.of(it).fileName?.toString() } ?: ""
                if (error is AccessDeniedException) return tr("file.accessDenied", name)
                if (error is NoSuchFileException) return tr("file.notFound", name)
            }
            return error.localizedMessage ?: error.javaClass.simpleName
        }
    }
}
