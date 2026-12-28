package com.deadliner.windows.app

import java.time.Instant

/** 同步状态（Mac `SyncController.Status`，侧栏底栏七种状态见 01 §2.4），由 [com.deadliner.windows.sync.SyncController] 给出。 */
sealed interface SyncStatus {
    data object Disabled : SyncStatus
    data object BackingUp : SyncStatus
    data object AwaitingConfirmation : SyncStatus
    data object Idle : SyncStatus
    data object Syncing : SyncStatus
    data class Succeeded(val at: Instant) : SyncStatus

    /** [message] 是给用户看的原因（「设置 → 同步」显示「同步失败：%@」；侧栏和设置卡片只显示「同步失败」，C16）。 */
    data class Failed(val message: String) : SyncStatus

    /** 正在同步或备份时，「立即同步」按钮禁用。 */
    val isBusy: Boolean get() = this == Syncing || this == BackingUp
}
