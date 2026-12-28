package com.deadliner.windows.ui.lifi

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.deadliner.windows.ai.MonthlyInsightSettings
import com.deadliner.windows.ai.ProbeTransport
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/** 两个设置入口共用。表单只在界面线程编辑，不在反馈状态里保存密钥或其摘要。 */
internal class AiConnectionFeedback {
    var message by mutableStateOf<String?>(null)
        private set
    private var probe by mutableStateOf<Job?>(null)
    val probing get() = probe != null
    var revision = 0L
        private set
    private var validation = false

    /** 编辑后立即清空连接状态。原有的必填提示保留到下次测试或保存。 */
    fun invalidate(keepValidation: Boolean = true) {
        revision++
        if (!keepValidation || !validation) message = null
        val old = probe
        probe = null
        old?.cancel()
    }

    fun publish(version: Long, result: String, validationError: Boolean = false): Boolean {
        if (revision != version) return false
        message = result
        validation = validationError
        return true
    }

    fun test(scope: CoroutineScope, address: String, model: String, key: String, transport: ProbeTransport) {
        if (probing) return
        invalidate(keepValidation = false)
        val version = revision
        val request = scope.launch(start = CoroutineStart.LAZY) {
            try {
                publish(version, MonthlyInsightSettings.probe(address, model, key, transport))
            } finally {
                if (probe === coroutineContext[Job]) probe = null
            }
        }
        probe = request
        request.start()
    }
}
