package com.deadliner.windows.cli

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.deadliner.windows.i18n.TextQuery
import com.deadliner.windows.i18n.tr
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.runInterruptible
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Duration

/** 连接码只在窗口存活期间用于连接本机 CLI。 */
internal class CliConnection private constructor(val port: Int, private val token: String) {
    fun request(etag: String?): HttpRequest = HttpRequest.newBuilder(URI("http://127.0.0.1:$port/v1/tasks"))
        .timeout(Duration.ofSeconds(5))
        .header("Authorization", "Bearer $token")
        .apply { if (etag != null) header("If-None-Match", etag) }
        .GET().build()

    companion object {
        private val pattern = Regex("""([0-9]+)\.([0-9a-f]{64})""")

        fun parse(raw: String): CliConnection? {
            val match = pattern.matchEntire(raw.trim()) ?: return null
            val port = match.groupValues[1].toIntOrNull() ?: return null
            return if (port in 1..65535) CliConnection(port, match.groupValues[2]) else null
        }
    }
}

@Serializable
internal data class CliTask(val uid: String, val title: String, val note: String, val state: String, val startAt: String? = null, val dueAt: String? = null) {
    val statusText: String get() = when (state) {
        "active" -> tr("进行中")
        "completed" -> tr("已完成")
        "archived" -> tr("已归档")
        "abandoned" -> tr("已放弃")
        "abandonedArchived" -> tr("放弃后归档")
        else -> state
    }
}

@Serializable
private data class Snapshot(val version: Int, val items: List<CliTask>)
internal class CliReply(val status: Int, val body: String, val etag: String? = null)
internal fun interface CliTransport { suspend fun fetch(connection: CliConnection, revision: String?): CliReply }

internal object LocalCliTransport : CliTransport {
    private val http by lazy {
        HttpClient.newBuilder().proxy(HttpClient.Builder.NO_PROXY).followRedirects(HttpClient.Redirect.NEVER)
            .connectTimeout(Duration.ofSeconds(5)).build()
    }
    override suspend fun fetch(connection: CliConnection, revision: String?): CliReply = runInterruptible(Dispatchers.IO) {
        val response = http.send(connection.request(revision), HttpResponse.BodyHandlers.ofString(Charsets.UTF_8))
        CliReply(response.statusCode(), response.body(), response.headers().firstValue("ETag").orElse(null))
    }
}

internal class CliTasksState {
    var code by mutableStateOf("")
    var search by mutableStateOf("")
    var connection by mutableStateOf<CliConnection?>(null)
        private set
    var rows by mutableStateOf(emptyList<CliTask>())
        private set
    var status by mutableStateOf(tr("未配置自动启动，可手动输入连接码。"))
        private set

    val filtered: List<CliTask>
        get() {
            val query = TextQuery(search)
            return rows.filter { query.matches(it.title) || query.matches(it.note) }
        }

    fun connect() {
        val parsed = CliConnection.parse(code)
        if (parsed == null) {
            status = tr("连接码格式有误，请完整复制终端显示的连接码。")
            return
        }
        code = ""
        status = tr("正在连接…")
        connection = parsed
    }
    fun autoConnect() { status = tr("未配置自动启动，可手动输入连接码。") }
    fun disconnect() {
        connection = null
        rows = emptyList()
        status = ""
        search = ""
        code = ""
    }

    suspend fun observe(selected: CliConnection, transport: CliTransport, intervalMillis: Long = 2_000) {
        var etag: String? = null
        while (connection === selected) {
            try {
                val received = transport.fetch(selected, etag)
                currentCoroutineContext().ensureActive()
                if (connection !== selected) return
                when (received.status) {
                    200 -> {
                        val snapshot = json.decodeFromString<Snapshot>(received.body)
                        if (snapshot.version != 1) {
                            status = tr("服务协议不兼容，请断开后更新客户端。")
                            return
                        }
                        rows = snapshot.items
                        etag = received.etag
                    }
                    304 -> Unit
                    401 -> {
                        status = tr("连接码已失效，请断开并使用终端的新连接码。")
                        return
                    }
                    else -> throw java.io.IOException()
                }
                status = tr("已连接 · %lld 项任务 · 只读", rows.size)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                if (connection !== selected) return
                status = tr("服务暂不可用，正在重试。列表保留上次读取的内容。")
            }
            delay(intervalMillis)
        }
    }

    private companion object { val json = Json { ignoreUnknownKeys = true } }
}
