package com.deadliner.windows.lifi

import com.deadliner.domain.ai.error.AIError
import com.deadliner.windows.i18n.tr
import io.ktor.client.plugins.ResponseException
import io.ktor.serialization.JsonConvertException
import java.io.IOException
import java.net.SocketTimeoutException

/** HTTP exception messages may include headers, credentials, response bodies and the full request URL. */
internal object LifiErrors {
    fun describe(error: Exception): String = when (error) {
        is LifiException -> error.text
        is ResponseException -> "HTTP ${error.response.status.value}"
        is SocketTimeoutException -> "AI_REQUEST_TIMEOUT"
        is IOException -> "AI_REQUEST_FAILED"
        is JsonConvertException, is AIError.ParsingFailed -> "INVALID_DECISION"
        is AIError.EmptyResponse -> "EMPTY_RESPONSE"
        is AIError.MissingAPIKey -> tr("请填写 HTTPS 服务地址、模型和 API Key")
        else -> error.javaClass.simpleName.ifEmpty { "Exception" }
    }
}
