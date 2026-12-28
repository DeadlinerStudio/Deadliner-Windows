package com.deadliner.windows.lifi

import com.deadliner.db.DeadlinerDatabase
import com.deadliner.domain.ai.model.AIConfig
import com.deadliner.domain.ai.model.CoreEvent
import com.deadliner.domain.ai.port.ToolResult
import com.deadliner.domain.quickadd.QuickAddAiResult
import com.deadliner.interfaces.DeadlinerCore
import com.deadliner.lifi.LifiAIComponent
import com.deadliner.lifi.memory.KmpMemoryStoreAdapter
import com.deadliner.lifi.utility.AiUtilityService
import com.deadliner.windows.i18n.tr
import com.deadliner.windows.stores.QuickAddCore
import kotlinx.coroutines.flow.Flow

interface LifiSession : AutoCloseable {
    val events: Flow<CoreEvent>
    suspend fun processInput(text: String)
    suspend fun submitToolResult(id: String, tool: String, payload: String)
    suspend fun cancelRun()
    suspend fun extractQuickAdd(text: String, kind: String): String
}

fun interface LifiSessionFactory {
    fun create(config: AIConfig, database: DeadlinerDatabase): LifiSession

    companion object {
        val Core = LifiSessionFactory(::CoreLifiSession)
        val Refusing = LifiSessionFactory { _, _ -> throw LifiException(tr("当前构建未包含 Lifi AI")) }
    }
}

class LifiException(val text: String) : Exception(text)

private class CoreLifiSession(config: AIConfig, database: DeadlinerDatabase) : LifiSession {
    private val component = LifiAIComponent(config, KmpMemoryStoreAdapter(database.memory))
    private val core = DeadlinerCore(
        config, component.orchestrator(), component.toolExecutor(),
        database::executeLifiTool, database::prepareLifiTool, database::readLifiReceipt,
    )
    private val utility = AiUtilityService(config, component.llmGateway())

    override val events: Flow<CoreEvent> get() = core.events
    override suspend fun processInput(text: String) = core.processInput(text)
    override suspend fun submitToolResult(id: String, tool: String, payload: String) =
        core.submitToolResult(id, ToolResult(tool, payload))
    override suspend fun cancelRun() = core.cancelRun()
    override suspend fun extractQuickAdd(text: String, kind: String): String =
        if (kind == QuickAddCore.HABIT) QuickAddAiResult.habits(utility.extractHabits(text)).toJson()
        else QuickAddAiResult.tasks(utility.extractTasks(text)).toJson()

    override fun close() = core.close()
}
