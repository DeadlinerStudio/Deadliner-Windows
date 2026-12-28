package com.deadliner.windows.stores

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.deadliner.domain.capture.CaptureItem
import com.deadliner.domain.capture.CaptureSource
import com.deadliner.platform.PlatformIdentity
import com.deadliner.windows.core.CoreDates
import com.deadliner.windows.core.CoreDispatchers
import com.deadliner.windows.core.CoreTimestamps
import com.deadliner.windows.core.DesktopCoreContainer
import com.deadliner.windows.core.SwiftText
import com.deadliner.windows.core.trimSwift
import com.deadliner.windows.core.trimSwiftSpaces
import com.deadliner.windows.i18n.TextQuery
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.Instant

/**
 * 灵感（Mac `Stores/CaptureStore.swift`）：与 iOS 端相同，直接读写 Core 的 `CaptureRepository`（随同步到各端）。
 * 不用 Core 的 `CaptureViewModel`：它的 `mergeSelected()` 拿不到新灵感的 uid，时间戳到纳秒，编辑后按 `updatedAt` 重排，
 * 新建不去空白（core-api §1.11、规格勘误 E1）。合并规则与它相同：按创建时间排序、去首尾空白，用 `\n\n---\n\n` 连接，
 * 新建一条后删除原来的几条。业务规则 §15。
 *
 * 线程：读写都在 [db] 上；写入后在同一次调度里重读列表，[didChange] 在返回调用方后调用。
 * Mac 的 AppModel 建它时**没传** `didChange`（AppModel.swift:91），灵感自身写入不触发 `refreshAll()`。
 */
class CaptureStore(
    private val core: DesktopCoreContainer,
    private val db: CoroutineDispatcher = CoreDispatchers.db,
    private val clock: () -> Instant = Instant::now,
    private val didChange: () -> Unit = {},
) : AutoCloseable {
    data class Idea(val id: String, val text: String, val createdAt: Instant?, val updatedAt: Instant?)

    /** 合并的结果：新灵感（只选一条时是它本身）的 id 与文字。 */
    data class Merged(val id: String, val text: String)

    private val database = core.database
    private val worker = CoroutineScope(db + SupervisorJob())
    private val _items = MutableStateFlow<List<Idea>>(emptyList())

    /** 未整理、未删除的灵感，新的在前（不受搜索影响）。 */
    val items: StateFlow<List<Idea>> = _items.asStateFlow()

    /** 今天页与灵感页共用；切页不丢（同 Mac）。 */
    var searchText by mutableStateOf("")

    /** 已提交的内容归灵感页和它的下一次打开共同持有，只有提交成功才能清空。 */
    enum class DraftState { IDLE, SAVING, FAILED }

    var draftState by mutableStateOf(DraftState.IDLE)
        private set
    var draft by mutableStateOf("")
        private set

    fun editDraft(value: String) {
        // 排队期间输入框仍可用（保持焦点，见 CaptureContent 的 Composer），在这里丢弃编辑：按键、输入法和已经排队的输入事件都不能改写本次提交。
        if (draftState == DraftState.SAVING) return
        draft = value
        if (value.isEmpty() && draftState == DraftState.FAILED) draftState = DraftState.IDLE
    }

    fun leavePage() {
        if (draftState == DraftState.IDLE) draft = ""
    }

    /** 在点击时锁定本次提交。协程随 Store 关闭，切页不会取消排队中的写入。 */
    fun submitDraft() {
        val text = draft
        if (draftState == DraftState.SAVING || text.trimSwift().isEmpty()) return
        draftState = DraftState.SAVING
        worker.launch(Dispatchers.Main, start = CoroutineStart.UNDISPATCHED) {
            try {
                checkNotNull(create(text))
                draft = ""
                draftState = DraftState.IDLE
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                draft = text
                draftState = DraftState.FAILED
                System.err.println("[WARN][capture] create failed: ${e.javaClass.simpleName}")
            }
        }
    }

    /** 按 [searchText] 过滤后的灵感。 */
    fun visibleItems(all: List<Idea> = items.value): List<Idea> = visible(all, searchText)

    /** 在内部 scope 上重读（`refreshAll` 用，不等待）。 */
    fun refresh() {
        worker.launch {
            try {
                _items.value = read()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                System.err.println("[WARN][capture] read failed: ${e.javaClass.simpleName}: ${e.message}")
            }
        }
    }

    /** 重读并等待完成。 */
    suspend fun reload() {
        withContext(db) { _items.value = read() }
    }

    /** 新建一条灵感；去首尾空白（含换行）后为空时不写、返回 null。 */
    suspend fun create(text: String): String? {
        val uid = write { createNow(text) } ?: return null
        didChange()
        return uid
    }

    /** 修改正文；去空白后为空或找不到时不写。保留来源、创建时间、整理与删除标记。 */
    suspend fun update(id: String, text: String): Boolean {
        val trimmed = text.trimSwift()
        if (trimmed.isEmpty()) return false
        val written = write {
            val item = database.captures.find(id) ?: return@write false
            if (item.isDeleted || item.isConsumed) return@write false
            database.captures.update(item.copy(item.uid, trimmed, item.source, item.createdAt, now(), item.isConsumed, item.isDeleted))
            true
        }
        if (written) didChange()
        return written
    }

    /** 删除（软删除，同一时间戳）。[ids] 为空也会重读并通知（同 Mac）。 */
    suspend fun delete(ids: Collection<String>) {
        write { deleteNow(ids) }
        didChange()
    }

    /** 整理成任务或习惯（编辑器保存成功）后标记为已整理，从列表中移除。 */
    suspend fun markConsumed(id: String) {
        val written = write {
            val item = database.captures.find(id) ?: return@write false
            database.captures.update(item.copy(item.uid, item.text, item.source, item.createdAt, now(), true, item.isDeleted))
            true
        }
        if (written) didChange()
    }

    /**
     * 合并选中的灵感（从**全部**未整理的灵感里取，不只是可见的），按创建时间升序。
     * 没有选中 → null；只选一条 → 不合并，直接返回它；多条 → 各条去首尾空白后用 [MERGE_SEPARATOR] 连接，新建一条，
     * 再删除原来的几条（CaptureStore.swift:80-88）。
     */
    suspend fun merge(ids: Set<String>): Merged? {
        if (ids.isEmpty()) return null
        val requested = ids.toSet()
        val merged = write {
            // 取得写锁后再核对全部原件。重复提交、同步或另一窗口已经整理过时，不能再合并旧副本。
            val selected = read().filter { it.id in requested }.sortedBy { it.createdAt ?: Instant.MIN }
            if (selected.size != requested.size) return@write null
            if (selected.size == 1) return@write Merged(selected.first().id, selected.first().text)
            val text = selected.joinToString(MERGE_SEPARATOR) { it.text.trimSwift() }
            val uid = createNow(text) ?: return@write null
            deleteNow(requested)
            Merged(uid, text)
        }
        if (merged != null && requested.size > 1) didChange()
        return merged
    }

    /** 新建、软删除和读回列表共用事务。只有提交完成后才向界面发布快照。 */
    private suspend fun <T> write(block: () -> T): T = withContext(db) {
        val (result, snapshot) = core.transaction { block() to read() }
        _items.value = snapshot
        result
    }

    override fun close() = worker.cancel()

    private fun now(): String = CoreTimestamps.instant(clock())

    private fun read(): List<Idea> = database.captures.listUnconsumed()
        .filter { !it.isDeleted }
        .map { Idea(it.uid, it.text, CoreDates.parseInstant(it.createdAt), CoreDates.parseInstant(it.updatedAt)) }
        .sortedByDescending { it.createdAt ?: Instant.MIN }

    private fun createNow(text: String): String? {
        val trimmed = text.trimSwift()
        if (trimmed.isEmpty()) return null
        val now = now()
        val uid = PlatformIdentity.newId()
        database.captures.create(CaptureItem(uid, trimmed, CaptureSource.MANUAL, now, now, false, false))
        return uid
    }

    private fun deleteNow(ids: Collection<String>) {
        val now = now()
        ids.forEach { database.captures.delete(it, now) }
    }

    companion object {
        /** 与 Core `CaptureViewModel` 相同的合并分隔符。 */
        const val MERGE_SEPARATOR = "\n\n---\n\n"

        /** 标题最多这么多个字（按字形簇）。 */
        const val TITLE_LIMIT = 60

        /** 查询词去首尾空白；非空时保留正文包含它的（不区分大小写）。 */
        fun visible(items: List<Idea>, query: String): List<Idea> {
            val q = query.trimSwift()
            if (q.isEmpty()) return items
            val search = TextQuery(q)
            return items.filter { search.matches(it.text) }
        }

        /**
         * 把灵感拆成标题和备注，用于预填编辑器（业务规则 §15，CaptureStore.swift:91-101）：
         * 1. 按单独的 `\n` 分行（保留空行；`\r\n` 在 Swift 里是一个字符，不拆）；
         * 2. 第一个「去空格/制表符后非空、且原行不等于 `---`」的行是标题行（找不到用第 0 行），去两端空格/制表符；
         * 3. 标题 = 标题行前 60 个字形簇；
         * 4. 备注 = 其余各行用 `\n` 连接后去首尾空白（含换行）；标题行超过 60 个字时，
         *    备注 = 第 61 个字起的剩余部分 +（备注非空时）`\n` + 原备注。
         */
        fun titleAndNote(text: String): Pair<String, String> {
            val lines = SwiftText.splitLines(text)
            val firstIndex = lines.indexOfFirst { it.trimSwiftSpaces().isNotEmpty() && it != "---" }.coerceAtLeast(0)
            val first = lines[firstIndex].trimSwiftSpaces()
            val tooLong = SwiftText.graphemeCount(first) > TITLE_LIMIT
            val title = if (tooLong) SwiftText.graphemePrefix(first, TITLE_LIMIT) else first
            var note = lines.filterIndexed { index, _ -> index != firstIndex }.joinToString("\n").trimSwift()
            if (tooLong) note = SwiftText.graphemeDrop(first, TITLE_LIMIT) + (if (note.isEmpty()) "" else "\n" + note)
            return title to note
        }
    }
}
