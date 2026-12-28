package com.deadliner.windows.sync

import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.Callback
import okhttp3.Credentials
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.io.InputStream
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * 云端备份（[RemoteBackup]）与「检测服务器」（[WebDavProbe]）用的 HTTP（Mac 用 `URLSession`）。同步本身走 Core 的 `WebDavSyncTransport`。
 * 测试用进程内的替身或绑在 127.0.0.1 的假服务器；`SyncPorts.refusing()` 的实现一调用就抛异常。
 */
interface WebDavHttp {
    /**
     * 发一次检测请求，只需要状态码和 ETag，响应体可丢弃。拿不到响应（网络、TLS、超时）抛 `IOException`；任何状态码都正常返回。
     * [headers] 不含 Authorization（由 [auth] 生成）。协程取消时中断请求。
     */
    suspend fun send(
        method: String,
        url: String,
        auth: BasicAuth,
        headers: Map<String, String> = emptyMap(),
        body: ByteArray? = null,
        timeoutMillis: Long,
    ): Response

    /** 云端备份单独流式读取。只在 HTTP 200 调用 [receive]，返回时流已关闭。 */
    suspend fun download(url: String, auth: BasicAuth, timeoutMillis: Long, receive: (InputStream) -> Unit): Int {
        val response = send("GET", url, auth, timeoutMillis = timeoutMillis)
        if (response.status == 200) response.body.inputStream().use(receive)
        return response.status
    }

    /** [etag] 是原样的响应头（含引号、`W/`）；没有为 null。 */
    class Response(val status: Int, val etag: String? = null, val body: ByteArray = ByteArray(0)) {
        val isSuccess: Boolean get() = status in 200..299
    }
}

/** Basic 认证。不是 data class：[toString] 不能带出密码。 */
class BasicAuth(val username: String, val password: String) {
    override fun toString(): String = "BasicAuth"
}

/**
 * 生产实现：OkHttp（Core 已带的 `okhttp-jvm`，与同步同一套网络栈，gaps C3）。要点见 sync §6.1：`Credentials.basic` 必须指定 UTF-8；
 * 单次请求（含读写）限制在 `timeoutMillis` 内，目标地址不能经重定向改变；PUT 不带 Content-Type；协程取消时 `call.cancel()`；整个进程共用一个 client。
 */
class OkHttpWebDav : WebDavHttp {
    override suspend fun send(
        method: String, url: String, auth: BasicAuth, headers: Map<String, String>, body: ByteArray?, timeoutMillis: Long,
    ): WebDavHttp.Response = execute(method, url, auth, headers, body, timeoutMillis) {
        WebDavHttp.Response(it.code, it.header("ETag"))
    }

    override suspend fun download(url: String, auth: BasicAuth, timeoutMillis: Long, receive: (InputStream) -> Unit): Int =
        execute("GET", url, auth, emptyMap(), null, timeoutMillis) {
            if (it.code == 200) it.body.byteStream().use(receive)
            it.code
        }

    private suspend fun <T> execute(
        method: String, url: String, auth: BasicAuth, headers: Map<String, String>, body: ByteArray?, timeoutMillis: Long,
        receive: (okhttp3.Response) -> T,
    ): T = suspendCancellableCoroutine { continuation ->
        val request = Request.Builder().url(url)
            .header("Authorization", Credentials.basic(auth.username, auth.password, Charsets.UTF_8))
            .apply { headers.forEach { (name, value) -> header(name, value) } }
            .method(method, body?.toRequestBody(null))
            .build()
        val client = shared.newBuilder()
            .callTimeout(timeoutMillis, TimeUnit.MILLISECONDS)
            .connectTimeout(timeoutMillis, TimeUnit.MILLISECONDS)
            .readTimeout(timeoutMillis, TimeUnit.MILLISECONDS)
            .writeTimeout(timeoutMillis, TimeUnit.MILLISECONDS)
            .build()
        val call = client.newCall(request)
        continuation.invokeOnCancellation { call.cancel() }
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                continuation.resumeWithException(e)
            }

            override fun onResponse(call: Call, response: okhttp3.Response) {
                try {
                    continuation.resume(response.use(receive))
                } catch (e: Exception) {
                    continuation.resumeWithException(e)
                }
            }
        })
    }

    private companion object {
        /** Built on first use; its trust manager comes from [com.deadliner.windows.platform.SystemTrust], installed at startup. */
        val shared = OkHttpClient.Builder().followRedirects(false).build()
    }
}
