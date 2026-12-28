package com.deadliner.windows.ui.quickadd

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.deadliner.windows.core.trimSwiftSpaces
import com.deadliner.windows.i18n.tr
import com.deadliner.windows.stores.HabitDraft
import com.deadliner.windows.stores.QuickAddCore
import com.deadliner.windows.stores.TaskDraft
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.ZoneId

/**
 * 弹窗持有草稿。编辑、换服务、关闭时撤销旧识别，保留用户输入和已经发起的本地保存。
 * 点了「添加」后到写完之前（[adding]）弹窗不响应取消、Esc、展开和 AI 识别（Mac `QuickAddSheet.add()` 同步写入，写完才关）。
 */
internal class QuickAddState(initialText: String, private val zone: ZoneId, private val fixedNow: Instant? = null) {
    var text by mutableStateOf(initialText)
        private set
    var kind by mutableStateOf(QuickAddCore.TASK)
        private set
    var proposal by mutableStateOf(QuickAddCore.parse(initialText, kind, zone, fixedNow))
        private set
    var message by mutableStateOf(QuickAddCore.message(proposal))
        private set
    private var recognition by mutableStateOf<Job?>(null)

    /** 已确认添加、正在写入。 */
    var adding by mutableStateOf(false)
        private set
    val recognizing get() = recognition != null
    val canAdd get() = !adding && QuickAddLogic.canAdd(proposal)

    fun changeInput(newText: String, newKind: String) {
        if (text == newText && kind == newKind) return
        text = newText
        kind = newKind
        invalidateRecognition()
    }

    private fun stopRecognition() {
        val old = recognition
        recognition = null
        old?.cancel()
    }

    fun invalidateRecognition() {
        stopRecognition()
        proposal = QuickAddCore.parse(text, kind, zone, fixedNow)
        message = QuickAddCore.message(proposal)
    }

    fun add(
        scope: CoroutineScope,
        saveTask: suspend (TaskDraft) -> String,
        saveHabit: suspend (HabitDraft) -> String,
        onAdded: () -> Unit,
    ) {
        val p = proposal ?: return
        if (!canAdd) return
        // 用户已按当前预览提交，旧识别不能再改写预览或覆盖保存失败提示。
        stopRecognition()
        adding = true
        // 用户已经确认，写入不随弹窗的作用域取消（立即开始，不排进调度；写入本身不可取消）。弹窗还在时才关闭或显示错误。
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            try {
                val failure = withContext(NonCancellable) {
                    try {
                        if (QuickAddCore.isHabit(p)) saveHabit(QuickAddLogic.habitDraft(p)) else saveTask(QuickAddCore.taskDraft(p, zone))
                        null
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        e
                    }
                }
                // 弹窗已经移出组合时到此为止（同调度器时 withContext 返回不检查取消），免得误关之后新打开的弹窗。
                ensureActive()
                if (failure == null) onAdded() else message = tr("保存失败：%@", failure.message.orEmpty())
            } finally {
                adding = false
            }
        }
    }

    fun recognize(
        scope: CoroutineScope,
        extract: suspend (String, String) -> String,
        serviceCurrent: () -> Boolean,
    ) {
        if (adding || recognizing || text.trimSwiftSpaces().isEmpty() || !serviceCurrent()) return
        val input = text
        val inputKind = kind
        message = null
        val request = scope.launch(start = CoroutineStart.LAZY) {
            try {
                if (!serviceCurrent()) return@launch
                val result = QuickAddCore.decode(extract(input, inputKind))
                if (recognition !== coroutineContext[Job] || !serviceCurrent()) return@launch
                if (result != null && result.title.isNotEmpty()) {
                    proposal = result
                    message = result.message.ifEmpty { null }
                } else {
                    message = tr("AI 没有识别出内容，请修改后重试或展开补充")
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (recognition === coroutineContext[Job] && serviceCurrent()) message = tr("AI 识别失败：%@", e.message.orEmpty())
            } finally {
                if (recognition === coroutineContext[Job]) recognition = null
            }
        }
        recognition = request
        request.start()
    }
}
