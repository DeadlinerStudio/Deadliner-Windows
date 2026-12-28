package com.deadliner.windows.sync

import com.deadliner.windows.core.SettingsStore
import com.deadliner.windows.core.SwiftText
import com.deadliner.windows.core.unsafeServiceBase
import com.deadliner.windows.i18n.tr
import com.deadliner.windows.platform.CredentialStore
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.util.Locale

/**
 * WebDAV 同步设置（Mac `SyncSettings`，`Sync/SyncSettings.swift:5-56`）：地址、用户名、开关、后台间隔存 `settings.json`；
 * 应用密码只存凭据管理器（[SyncCredentials]），不进设置、数据库和日志。
 */
data class SyncSettings(
    val serverURL: String = "",
    val username: String = "",
    val enabled: Boolean = false,
    /** 应用不在前台时的同步间隔（分钟），0 为只在前台和手动同步。不在 [INTERVAL_OPTIONS] 里的值原样保留。 */
    val backgroundInterval: Int = DEFAULT_INTERVAL,
) {
    /** 去掉首尾空白，补上结尾的 `/`（:40-43）。凭据的账号、Core 的 baseUrl 都用它。 */
    val normalizedURL: String get() = trimmedURL.let { if (it.endsWith("/")) it else "$it/" }

    /** 云端同步文件的完整地址（确认框里显示；备份下载的就是它）。 */
    val remoteFileURL: String get() = normalizedURL + REMOTE_FILE_PATH

    /**
     * 交给 Core 之前的检查（:46-54），依次：没填地址、不是 http(s) 或没有主机、没填用户名；都没问题为 null。
     * 不用 `java.net.URI`（中文、空格会抛异常或拿不到主机）：先用正则确认有主机，再看 OkHttp 认不认（sync §4.1）。
     */
    val validationError: String?
        get() = when {
            trimmedURL.isEmpty() -> tr("请填写服务器地址")
            unsafeBase -> tr("服务器地址格式不正确")
            !validDirectory -> tr("服务器地址需要以 https:// 开头")
            username.trim(SwiftText::isWhitespace).isEmpty() -> tr("请填写用户名")
            else -> null
        }

    internal val unsafeBase: Boolean get() = trimmedURL.unsafeServiceBase()

    internal val validDirectory: Boolean
        get() = !unsafeBase && URL_WITH_HOST.containsMatchIn(trimmedURL) && trimmedURL.toHttpUrlOrNull() != null

    /** 只去空格，不去换行（:56）。 */
    val usesHTTPS: Boolean get() = serverURL.trim(SwiftText::isWhitespace).lowercase(Locale.ROOT).startsWith("https://")

    private val trimmedURL: String get() = serverURL.trim(SwiftText::isWhitespaceOrNewline)

    /** 四个 key 一起写（[SettingsStore.edit]），不会只写一半。 */
    fun save(settings: SettingsStore, requiresPreflight: Boolean? = null) = settings.edit {
        if (unsafeBase) throw SyncSettingsException(tr("服务器地址格式不正确"))
        putString(URL_KEY, serverURL)
        putString(USERNAME_KEY, username)
        putInt(INTERVAL_KEY, backgroundInterval)
        putBoolean(ENABLED_KEY, enabled)
        if (requiresPreflight != null) {
            if (requiresPreflight) putBoolean(PREFLIGHT_KEY, true) else remove(PREFLIGHT_KEY)
        }
    }

    companion object {
        const val URL_KEY = "sync.webdav.url"
        const val USERNAME_KEY = "sync.webdav.username"
        const val ENABLED_KEY = "sync.webdav.enabled"
        const val INTERVAL_KEY = "sync.backgroundInterval"
        const val DEFAULT_INTERVAL = 15
        // Resume an interrupted pre-sync backup/confirmation before giving Core permission to write.
        internal const val PREFLIGHT_KEY = "sync.webdav.requiresPreflight"

        /** 相对 [normalizedURL] 的同步文件位置，与手机相同（Core 里写死的同一个）。 */
        const val REMOTE_FILE_PATH = "Deadliner/kmp-changelog-v1.json"

        private val URL_WITH_HOST = Regex("^https?://[^/?#]+", RegexOption.IGNORE_CASE)

        /** 「后台同步」的选项（分钟 → 标题），与手机的同步间隔相同（:12-15）。 */
        val INTERVAL_OPTIONS: List<Pair<Int, String>>
            get() = listOf(
                0 to tr("仅手动"), 15 to tr("每 15 分钟"), 30 to tr("每 30 分钟"), 60 to tr("每 1 小时"),
                180 to tr("每 3 小时"), 360 to tr("每 6 小时"), 720 to tr("每 12 小时"), 1440 to tr("每 24 小时"),
            )

        fun load(settings: SettingsStore) = SyncSettings(
            serverURL = settings.string(URL_KEY).orEmpty(),
            username = settings.string(USERNAME_KEY).orEmpty(),
            enabled = settings.boolean(ENABLED_KEY, false),
            backgroundInterval = settings.int(INTERVAL_KEY, DEFAULT_INTERVAL),
        )
    }
}

/**
 * 应用密码在凭据存储里的位置（Mac `KeychainPasswordStore`，`Sync/SyncSettings.swift:59-96`；汇总 C5）：service [SERVICE]、
 * 账号 `"<用户名>@<规范化地址>"`，用户名用原值、不去空格。改地址或用户名后旧的一条不删（Mac 也不删）。读写都放在 IO 线程。
 */
object SyncCredentials {
    const val SERVICE = "com.deadliner.windows.webdav"

    fun account(settings: SyncSettings): String = "${settings.username}@${settings.normalizedURL}"

    fun password(store: CredentialStore, settings: SyncSettings): String? = store.read(SERVICE, account(settings))

    fun setPassword(store: CredentialStore, settings: SyncSettings, password: String): Boolean = store.write(SERVICE, account(settings), password)
}
