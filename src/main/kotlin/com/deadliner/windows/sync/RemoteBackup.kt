package com.deadliner.windows.sync

import com.deadliner.windows.core.AtomicFiles
import com.deadliner.windows.i18n.tr
import java.nio.file.Files
import java.nio.file.Path
import java.time.Instant
import java.time.temporal.ChronoUnit

/**
 * 启用同步前，把云端同步文件原样下载一份存在本机（Mac `RemoteBackup`，`Sync/RemoteBackup.swift`）。只读，不改云端。
 * 存成 `<directory>/kmp-changelog-v1-<UTC 时间，冒号换成 ->.json`。超时 30 秒。
 */
class RemoteBackup(
    private val settings: SyncSettings,
    private val password: String,
    private val http: WebDavHttp,
    private val directory: Path,
    private val clock: () -> Instant = Instant::now,
) {
    sealed interface Result {
        data class Saved(val file: Path) : Result

        /** 云端还没有同步文件（只认 404），等用户确认后才开始同步。 */
        data object NothingToBackUp : Result
    }

    /** 其他状态码抛 [SyncSettingsException]（「备份云端数据失败：…」）；网络异常原样抛出，由控制器转成说明。 */
    suspend fun run(): Result {
        if (settings.validationError != null || password.isEmpty()) throw SyncSettingsException(tr("服务器地址格式不正确"))
        var saved: Path? = null
        val status = http.download(settings.remoteFileURL, BasicAuth(settings.username, password), 30_000) { stream ->
            val stamp = clock().truncatedTo(ChronoUnit.SECONDS).toString().replace(':', '-')
            Files.createDirectories(directory)
            val file = directory.resolve("kmp-changelog-v1-$stamp.json")
            saved = AtomicFiles.writeUnique(file, stream, SyncEnvelope::validate)
        }
        return when (status) {
            200 -> Result.Saved(checkNotNull(saved))
            404 -> Result.NothingToBackUp
            401, 403 -> throw SyncSettingsException(tr("备份云端数据失败：用户名或应用密码不正确"))
            else -> throw SyncSettingsException(tr("备份云端数据失败：HTTP %lld", status))
        }
    }
}
