package com.deadliner.windows.sync

import com.deadliner.windows.i18n.tr
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import java.io.IOException
import java.util.Locale
import java.util.UUID

/** 一项服务器能力检测的结果。 */
data class ProbeCheck(val id: String, val title: String, val state: State, val detail: String) {
    enum class State { OK, WARNING, FAILED }
}

/** 与 Mac 的 WebDavProbe 使用相同的操作顺序。只对正式同步文件发 HEAD，所有写入都落到单独的临时文件。 */
class WebDavProbe(private val settings: SyncSettings, private val password: String, private val http: WebDavHttp) {
    private val auth = BasicAuth(settings.username, password)

    private suspend fun send(
        method: String,
        url: String,
        headers: Map<String, String> = emptyMap(),
        content: String? = null,
    ): WebDavHttp.Response? = try {
        http.send(method, url, auth, headers, content?.toByteArray(Charsets.UTF_8), 15_000)
    } catch (e: CancellationException) {
        throw e
    } catch (_: IOException) {
        null
    } catch (_: IllegalArgumentException) {
        null
    }

    suspend fun run(): List<ProbeCheck> {
        val checks = mutableListOf<ProbeCheck>()
        fun check(id: String, title: String, state: ProbeCheck.State, detail: String) {
            checks += ProbeCheck(id, tr(title), state, detail)
        }
        val ok = ProbeCheck.State.OK
        val warn = ProbeCheck.State.WARNING
        val fail = ProbeCheck.State.FAILED
        val base = settings.normalizedURL
        if (!settings.validDirectory) {
            check("url", "服务器地址", fail, tr("地址格式不正确"))
            return checks
        }
        if (settings.usesHTTPS) check("https", "加密连接", ok, tr("使用 HTTPS"))
        else check("https", "加密连接", warn, tr("没有使用 HTTPS，密码和数据会以明文传输"))

        val depth = mapOf("Depth" to "0")
        val root = send("PROPFIND", base, depth)
        when {
            root == null -> check("auth", "连接与登录", fail, tr("无法连接服务器"))
            root.status == 401 || root.status == 403 -> check("auth", "连接与登录", fail, tr("用户名或应用密码不正确（HTTP %lld）", root.status))
            !root.isSuccess -> check("auth", "连接与登录", fail, tr("服务器返回 HTTP %lld", root.status))
            else -> check("auth", "连接与登录", ok, tr("已登录"))
        }
        if (checks.last().state == fail) return checks

        val directory = base + "Deadliner/"
        var status = send("PROPFIND", directory, depth)?.status ?: 0
        if (status == 404) {
            status = send("MKCOL", directory)?.status ?: 0
            if (status in 200..299) check("dir", "同步目录", ok, tr("已创建 Deadliner 目录"))
            else check("dir", "同步目录", fail, tr("无法创建 Deadliner 目录（HTTP %lld）", status))
        } else if (status in 200..299) {
            check("dir", "同步目录", ok, tr("Deadliner 目录已存在"))
        } else {
            check("dir", "同步目录", fail, tr("无法访问 Deadliner 目录（HTTP %lld）", status))
        }
        if (checks.last().state == fail) return checks
        val syncStatus = send("HEAD", settings.remoteFileURL)?.status ?: 0
        when (syncStatus) {
            in 200..299 -> check("syncFile", "同步文件", ok, tr("已找到 kmp-changelog-v1.json"))
            404 -> check("syncFile", "同步文件", warn, tr("这里还没有同步文件。如果手机已经在同步，请检查地址是否与手机一致"))
            else -> check("syncFile", "同步文件", warn, tr("无法确认（HTTP %lld）", syncStatus))
        }

        val token = UUID.randomUUID().toString().take(8).uppercase(Locale.ROOT)
        val probe = directory + ".win-probe-$token.txt"
        val createOnly = mapOf("If-None-Match" to "*")
        var mayHaveCreated = true
        try {
            val created = send("PUT", probe, createOnly, "probe-1")?.status ?: 0
            if (created !in 200..299) {
                // A refused or failed creation is not evidence that the object belongs to us.
                // Preserve cancellation cleanup for an in-flight write that might already have succeeded.
                mayHaveCreated = false
                check("write", "写入文件", fail, tr("无法写入（HTTP %lld）", created))
                return checks
            }
            check("write", "写入文件", ok, tr("可以写入"))
            val duplicate = send("PUT", probe, createOnly, "probe-2")?.status ?: 0
            if (duplicate == 412) check("createOnly", "仅新建（If-None-Match）", ok, tr("已存在的文件不会被覆盖"))
            else check("createOnly", "仅新建（If-None-Match）", warn, tr("服务器忽略了 If-None-Match（HTTP %lld）。坚果云就是这样；只影响两台设备同时首次上传的极端情况", duplicate))
            val head = send("HEAD", probe)
            val get = send("GET", probe)
            // An error page may have an ETag of its own. It says nothing about the probe object.
            val headTag = head?.takeIf { it.isSuccess }?.etag?.takeUnless { it.isBlank() }
            val etag = headTag ?: get?.takeIf { it.isSuccess }?.etag?.takeUnless { it.isBlank() }
            if (etag == null) {
                check("etag", "版本号（ETag）", fail, tr("服务器没有返回 ETag，无法安全地合并修改"))
                return checks
            }
            check("etag", "版本号（ETag）", ok, if (headTag == null) tr("仅 GET 返回 ETag") else tr("支持"))
            val stale = send("PUT", probe, mapOf("If-Match" to "\"deadliner-stale-version\""), "probe-3")?.status ?: 0
            if (stale == 412) check("ifMatch", "冲突检测（If-Match）", ok, tr("过期版本的写入会被拒绝"))
            else check("ifMatch", "冲突检测（If-Match）", fail, tr("过期版本的写入没有被拒绝（HTTP %lld），多台设备同时修改时可能丢数据", stale))
            val matched = send("PUT", probe, mapOf("If-Match" to etag), "probe-4")?.status ?: 0
            if (matched in 200..299) check("matchWrite", "按版本号写入", ok, tr("当前版本可以写入"))
            else check("matchWrite", "按版本号写入", fail, tr("当前版本的写入被拒绝（HTTP %lld）", matched))
        } finally {
            if (mayHaveCreated) withContext(NonCancellable) { send("DELETE", probe) }
        }
        return checks
    }
}
