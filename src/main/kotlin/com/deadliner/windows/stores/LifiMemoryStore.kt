package com.deadliner.windows.stores

import com.deadliner.domain.memory.MemoryFragment
import com.deadliner.windows.core.CoreDispatchers
import com.deadliner.windows.core.DesktopCoreContainer
import com.deadliner.windows.core.CoreTimestamps
import com.deadliner.windows.core.trimSwift
import kotlinx.coroutines.withContext

/** 设置弹窗使用 Core 的记忆仓库。画像和碎片均通过正常同步写入路径修改。 */
internal class LifiMemoryStore(private val core: DesktopCoreContainer) {
    private val memory = core.database.memory

    data class Snapshot(val profile: String, val fragments: List<MemoryFragment>)

    suspend fun load(): Snapshot = withContext(CoreDispatchers.db) { read() }

    suspend fun saveProfile(profile: String): Snapshot = withContext(CoreDispatchers.db) {
        memory.updateUserProfile(profile.trimSwift())
        read()
    }

    suspend fun edit(uid: String, newText: String): Snapshot = mutate {
        val content = newText.trimSwift()
        val current = memory.find(uid)?.takeUnless { it.isDeleted }
        if (content.isNotEmpty() && current != null) {
            memory.update(current.copy(content = content, updatedAt = CoreTimestamps.instant()))
        }
        read()
    }

    suspend fun delete(uid: String): Snapshot = mutate {
        if (memory.find(uid)?.isDeleted == false) memory.delete(uid, CoreTimestamps.instant())
        read()
    }

    suspend fun clear(visibleIds: List<String>): Snapshot = mutate {
        val now = CoreTimestamps.instant()
        // 只删除确认时列出的碎片；逐条由 Core 留同步墓碑。并发同步刚带来的新碎片不在此次确认范围内。
        for (uid in visibleIds) if (memory.find(uid)?.isDeleted == false) memory.delete(uid, now)
        memory.updateUserProfile("")
        read()
    }

    private suspend fun mutate(action: () -> Snapshot): Snapshot =
        withContext(CoreDispatchers.db) { core.transaction(action) }

    private fun read() = Snapshot(memory.getUserProfile(), memory.list().filterNot { it.isDeleted })
}

