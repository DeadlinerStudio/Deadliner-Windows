package com.deadliner.windows.stores

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.deadliner.domain.habit.HabitTrackingMode
import com.deadliner.windows.core.SwiftText
import com.deadliner.windows.core.trimSwift
import com.deadliner.windows.i18n.tr
import com.deadliner.windows.theme.Tokens
import kotlinx.coroutines.CancellationException
import java.time.LocalDate

/**
 * 习惯编辑器的状态与操作（Mac `HabitEditorSheet` 的 `@State` 与 `perform`，`Features/Habits/HabitEditorSheet.swift:10-31, 137-182`）。
 * 不含界面：编辑器界面（04 界面步骤）持有一个实例（`remember(request.id)`），读写 [draft]，按钮调 [save] / [archive] / [delete]。
 *
 * 状态是 Compose `mutableStateOf`，只在 EDT 上改（同 [HabitListStore] 的编辑器、搜索词）；写库经 [HabitCommands]（db 线程）。
 * [save] / [archive] / [delete] 返回 true 表示成功、编辑器该关闭；失败时把描述放进 [errorMessage]（Mac 设了就不再清除，直到关闭）。
 * 界面照 `TaskEditorSheet.perform` 的写法用 `UNDISPATCHED` + `NonCancellable` 调用它们，编辑器同一帧离开组合也会执行完。
 */
@Stable
class HabitEditorModel(initial: HabitDraft, private val commands: HabitCommands) {
    /** 打开时的内容；没有改动时开始专注会直接关闭编辑器（HabitEditorSheet.swift:12-13, 137-142）。 */
    val original: HabitDraft = initial

    var draft by mutableStateOf(initial)
        private set

    /** 保存 / 归档 / 删除失败的说明（红字）；设上之后盖住校验文案，直到编辑器关闭（照 Mac）。 */
    var errorMessage by mutableStateOf<String?>(null)

    /** 删除确认框开着。 */
    var confirmDelete by mutableStateOf(false)

    /** 正在写库：按钮禁用。 */
    var busy by mutableStateOf(false)
        private set

    val isEditing: Boolean get() = draft.id != null

    /** 「编辑习惯」/「新建习惯」（HabitEditorSheet.swift:157）。 */
    val title: String get() = if (isEditing) tr("编辑习惯") else tr("新建习惯")

    /** 「保存」可用：草稿通过校验且不在写库（HabitEditorSheet.swift:162-163）。 */
    val canSave: Boolean get() = draft.validationError == null && !busy

    /**
     * 显示的红字（HabitEditorSheet.swift:151-153）：失败说明优先；否则名称**不是空字符串**时显示校验文案。
     * 所以新建一打开没有红字（但「保存」禁用）；名称只有空格时显示「名称不能为空」。
     */
    val shownError: String? get() = errorMessage ?: if (draft.name.isEmpty()) null else draft.validationError

    /** 「目标数量」（计量）/「目标次数」（打卡）（HabitEditorSheet.swift:122）。 */
    val targetLabel: String get() = if (draft.trackingMode == HabitTrackingMode.QUANTITY) tr("目标数量") else tr("目标次数")

    /** 「每次记录」与「单位」两行只在计量时显示；切回打卡时值保留、仍参与校验（照 Mac）。 */
    val showsQuantityRows: Boolean get() = draft.trackingMode == HabitTrackingMode.QUANTITY

    fun update(transform: (HabitDraft) -> HabitDraft) {
        draft = transform(draft)
    }

    /** 星期圆钮（第 0 位是周一；HabitEditorSheet.swift:96-99）。 */
    fun isWeekdayOn(index: Int): Boolean = draft.weekdaysMask and (1 shl index) != 0

    fun toggleWeekday(index: Int) = update { it.copy(weekdaysMask = it.weekdaysMask xor (1 shl index)) }

    /** 色点的选中判断不区分大小写（HabitEditorSheet.swift:47）；选了就清不掉（没有「无颜色」）。 */
    fun isColorSelected(hex: String): Boolean = draft.colorHex?.uppercase() == hex.uppercase()

    fun selectColor(hex: String) = update { it.copy(colorHex = hex) }

    /** 「结束日期」打开面板时的默认值：开始日期加一个月（月底截到月末，同 Mac `Calendar.date(byAdding: .month)`）。 */
    fun defaultEndOn(): LocalDate = draft.startOn.plusMonths(1)

    /**
     * 习惯编辑器里开始专注后是否关闭编辑器（HabitEditorSheet.swift:137-142）：草稿没改过，或设置了「开始专注后关闭编辑窗口」。
     * 有未保存的修改时留在编辑器里。
     */
    fun closesOnFocusStart(closeEditorOnStart: Boolean): Boolean = draft == original || closeEditorOnStart

    /**
     * 保存（HabitEditorSheet.swift:162）：校验不过不处理；先 `commands.save`，再 [onSaved]（灵感「整理成习惯」标记已整理），返回 true 关闭。
     * Mac 的 `onSaved` 不带参数；这里带上保存后的 uid。
     *
     * [onSaved] 放在 `perform` 之外单独 try/catch（同 `ui/tasks/TaskSheets.kt` 的任务编辑器）：Mac 的 `onSaved` 是不会抛的
     * `() -> Void`（HabitEditorSheet.swift:9, 175-182），保存成功后总会关闭；Windows 的回调（灵感 `markConsumed`）要写库、可能抛，
     * 若让它的失败算作保存失败，编辑器会留着、草稿仍是「新建」，再点「保存」就多建一个习惯。所以它失败只记日志，照样返回 true。
     */
    suspend fun save(onSaved: (suspend (uid: String) -> Unit)? = null): Boolean {
        if (!canSave) return false
        val snapshot = draft
        var uid: String? = null
        if (!perform { uid = commands.save(snapshot, baseline = original.takeIf { it.id != null }) }) return false
        val saved = uid ?: return true
        if (onSaved != null) {
            try {
                onSaved(saved)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                System.err.println("[WARN][editor] onSaved failed: ${e.javaClass.simpleName}: ${e.message}")
            }
        }
        return true
    }

    /**
     * 归档（HabitEditorSheet.swift:146）。习惯正在专注计时时 `commands.archive` 不写入、转去计时冲突确认并正常返回，
     * 于是编辑器关闭、主窗口弹冲突框（照 Mac）。
     */
    suspend fun archive(): Boolean {
        val id = draft.id ?: return false
        return perform { commands.archive(id) }
    }

    /** 删除确认框的「删除」（HabitEditorSheet.swift:167-171）。计时中同 [archive]。 */
    suspend fun delete(): Boolean {
        confirmDelete = false
        val id = draft.id ?: return false
        return perform { commands.delete(id) }
    }

    private suspend fun perform(body: suspend () -> Unit): Boolean {
        busy = true
        try {
            body()
            return true
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            errorMessage = e.message ?: e.toString()
            return false
        } finally {
            busy = false
        }
    }

    companion object {
        /** 色板（Mac `CategoryCommands.colors`；与分类编辑器共用 [Tokens.CategoryColors]）。 */
        val COLORS: List<String> get() = Tokens.CategoryColors.values

        /** 目标与「每次记录」步进器的范围（HabitEditorSheet.swift:120, 127）。直接输入的值不受它限制（0 和负数交给校验，大于上限的不拦，同 Mac）。 */
        val NUMBER_RANGE: IntRange = 1..100_000

        /** 新建草稿：开始日期是注入的「今天」（[HabitDraft] 的默认值用系统时钟）。 */
        fun newDraft(today: LocalDate): HabitDraft = HabitDraft(startOn = today)

        /** 步进：结果限制在 [NUMBER_RANGE] 内。 */
        fun step(value: Int, delta: Int): Int = (value.toLong() + delta).coerceIn(NUMBER_RANGE.first.toLong(), NUMBER_RANGE.last.toLong()).toInt()

        /** 到上 / 下限时对应的步进钮禁用。 */
        fun canStep(value: Int, delta: Int): Boolean = if (delta > 0) value < NUMBER_RANGE.last else value > NUMBER_RANGE.first

        /**
         * 数字框的输入：去首尾空白后按 Swift `Int()` 解析（只认 ASCII 数字，可带正负号）；解析不了为 null（界面恢复原值）。
         * 0、负数、大于 [NUMBER_RANGE] 上限的照样返回，交给校验（同 Mac 的 `TextField(value:format:)`）。
         */
        fun parseNumber(text: String): Int? = SwiftText.parseInt(text.trimSwift())
    }
}
