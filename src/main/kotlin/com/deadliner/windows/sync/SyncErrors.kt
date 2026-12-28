package com.deadliner.windows.sync

import com.deadliner.sync.transport.SyncBlob
import com.deadliner.sync.transport.SyncBlobTransport
import com.deadliner.sync.transport.SyncWriteCondition
import com.deadliner.windows.i18n.tr
import kotlinx.coroutines.CancellationException
import java.io.EOFException
import java.io.IOException
import java.net.SocketException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.nio.channels.ClosedChannelException
import java.util.Locale
import javax.net.ssl.SSLException

class SyncSettingsException(override val message: String) : Exception(message)

class TransientNetworkException(detail: String, cause: Throwable? = null) : IOException(PREFIX + detail, cause) {
    companion object {
        const val PREFIX = "network: "
    }
}

object SyncErrors {
    private val networkCodes = listOf("-1001", "-1003", "-1004", "-1005", "-1009", "-1020")
    private val networkPhrases = listOf(
        "timed out", "timeout", "could not be found", "unresolvedaddress", "nodename nor servname",
        "network connection was lost", "appears to be offline", "network is unavailable", "no such record",
        "failed to connect", "connection refused", "connection reset", "unexpected end of stream",
        "no such host is known", "不知道这样的主机", "no route to host", "network is unreachable",
    )

    fun isTransient(message: String?): Boolean {
        if (message.isNullOrEmpty()) return false
        val lower = message.lowercase(Locale.ROOT)
        return lower.startsWith(TransientNetworkException.PREFIX) || networkPhrases.any(lower::contains) ||
            networkCodes.any { lower.contains("code=$it") || lower.contains("code: $it") || lower.contains("($it)") }
    }

    fun friendly(message: String?): String {
        val raw = message?.removePrefix(TransientNetworkException.PREFIX) ?: return tr("同步失败")
        return when {
            "HTTP 401" in raw || "HTTP 403" in raw -> tr("用户名或应用密码不正确（%@）", raw)
            "HTTP 404" in raw -> tr("服务器上找不到同步目录（%@）", raw)
            "conditional write" in raw -> tr("云端数据刚被其他设备更新，稍后会自动重试")
            raw.contains("timeout", true) || raw.contains("timed out", true) -> tr("连接超时，请检查网络")
            isTransient(message) -> tr("连不上服务器，请检查网络或 VPN（%@）", raw)
            else -> raw
        }
    }
}

/** 保留 Core 的协议错误与 TLS 错误，只给可重试的网络异常加上和系统语言无关的标记。 */
class ClassifyingSyncTransport(private val inner: SyncBlobTransport) : SyncBlobTransport {
    override suspend fun read(path: String): SyncBlob? = classified { inner.read(path) }
    override suspend fun write(path: String, bytes: ByteArray, condition: SyncWriteCondition): Unit =
        classified { inner.write(path, bytes, condition) }
    override suspend fun ensureCollection(path: String): Boolean = classified { inner.ensureCollection(path) }
    override fun close() = inner.close()

    private inline fun <T> classified(block: () -> T): T = try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (e: IOException) {
        val causes = generateSequence<Throwable>(e) { it.cause }.take(8).toList()
        if (causes.any { it is SSLException }) throw e
        if (causes.none { it is SocketException || it is SocketTimeoutException || it is UnknownHostException ||
                it is EOFException || it is ClosedChannelException || it.message?.startsWith("unexpected end of stream", true) == true }) throw e
        throw TransientNetworkException(e.localizedMessage ?: e.javaClass.simpleName, e)
    }
}
