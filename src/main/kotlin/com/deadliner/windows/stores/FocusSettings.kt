package com.deadliner.windows.stores

import com.deadliner.windows.core.SettingsStore
import com.deadliner.windows.notifications.NotificationSettings

/**
 * 专注相关的设置键（Mac `FocusTimerWindow` 的 `@AppStorage` 键，`Features/Focus/FocusTimerViews.swift:96-103`，
 * 以及 `NotificationSettings.enabledKey`，`Notifications/MacNotificationGateway.swift:8`）。键名与 Mac 相同，都是全局的：
 * 任务和习惯共用，记住上次的选择。
 *
 * 读写都经 [SettingsStore]（带锁，任何线程都能读；倒计时提醒在 db 线程上读 [notificationsEnabled]）。
 * 界面要随设置变化重组时先 `collectAsState()` 读 `settings.revision`，再调这里的读取函数。
 */
object FocusSettings {
    /** 计时方式：true 倒计时（默认），false 正计时（FocusTimerViews.swift:13）。 */
    const val COUNTDOWN_KEY = "focus.countdown"

    /** 倒计时分钟数（默认 25；FocusTimerViews.swift:14）。 */
    const val MINUTES_KEY = "focus.minutes"

    /** 计时窗置顶（默认 true；FocusTimerViews.swift:107）。 */
    const val PINNED_KEY = "focus.pinned"

    /**
     * 开始专注后关闭任务 / 习惯编辑窗口（默认 false；FocusTimerViews.swift:102，设置页「专注」组写，Mac `SettingsView.swift:79`）。
     * 与 `ui/tasks/editor/FocusStartSection.kt` 的 `CLOSE_EDITOR_ON_START_KEY` 是同一个键（02 先定义在界面包里；两处由测试保证相同）。
     */
    const val CLOSE_EDITOR_ON_START_KEY = "focus.closeEditorOnStart"

    /** 通知总开关（默认 false），定义在 [NotificationSettings]。倒计时结束提醒据此决定能否安排（FocusTimerStore.swift:332）。 */
    const val NOTIFICATIONS_ENABLED_KEY = NotificationSettings.ENABLED_KEY

    const val COUNTDOWN_DEFAULT = true
    const val MINUTES_DEFAULT = 25
    const val PINNED_DEFAULT = true
    const val CLOSE_EDITOR_ON_START_DEFAULT = false
    const val NOTIFICATIONS_ENABLED_DEFAULT = NotificationSettings.ENABLED_DEFAULT

    /** 时长选择的四个常用值（FocusTimerViews.swift:79）。 */
    val PRESET_MINUTES: List<Int> = listOf(15, 25, 45, 60)

    /** 步进器范围，与 Core 的倒计时上下限 60…10 800 秒一致（FocusTimerViews.swift:89）。 */
    val MINUTES_RANGE: IntRange = 1..180

    fun countdown(settings: SettingsStore): Boolean = settings.boolean(COUNTDOWN_KEY, COUNTDOWN_DEFAULT)

    fun setCountdown(settings: SettingsStore, value: Boolean) = settings.putBoolean(COUNTDOWN_KEY, value)

    /**
     * 倒计时分钟数，读取时限制在 [MINUTES_RANGE] 内。Mac 不限制（只有 Stepper 限制步进），越界值交给 Core 时得到「专注时长无效」；
     * 设置文件被手改成越界值时这里夹回范围，正常使用时结果与 Mac 相同。
     */
    fun minutes(settings: SettingsStore): Int = settings.int(MINUTES_KEY, MINUTES_DEFAULT).coerceIn(MINUTES_RANGE)

    fun setMinutes(settings: SettingsStore, value: Int) = settings.putInt(MINUTES_KEY, value.coerceIn(MINUTES_RANGE))

    /**
     * 「开始专注」交给 Store 的分钟数：倒计时为 [minutes]，正计时为 null（FocusTimerViews.swift:46-47 的 `countdown ? minutes : nil`）。
     */
    fun plannedMinutes(settings: SettingsStore): Int? = if (countdown(settings)) minutes(settings) else null

    /** 手动调到非预设值（如 30）时四个胶囊都不选中；这里返回被选中的预设，没有为 null。 */
    fun selectedPreset(minutes: Int): Int? = minutes.takeIf { it in PRESET_MINUTES }

    /** 步进：结果限制在 [MINUTES_RANGE] 内（到上下限时界面禁用对应按钮，见 [canStep]）。 */
    fun step(minutes: Int, delta: Int): Int = (minutes + delta).coerceIn(MINUTES_RANGE)

    fun canStep(minutes: Int, delta: Int): Boolean = (minutes + delta) in MINUTES_RANGE

    fun pinned(settings: SettingsStore): Boolean = settings.boolean(PINNED_KEY, PINNED_DEFAULT)

    fun setPinned(settings: SettingsStore, value: Boolean) = settings.putBoolean(PINNED_KEY, value)

    fun closeEditorOnStart(settings: SettingsStore): Boolean = settings.boolean(CLOSE_EDITOR_ON_START_KEY, CLOSE_EDITOR_ON_START_DEFAULT)

    fun setCloseEditorOnStart(settings: SettingsStore, value: Boolean) = settings.putBoolean(CLOSE_EDITOR_ON_START_KEY, value)

    fun notificationsEnabled(settings: SettingsStore): Boolean = settings.boolean(NOTIFICATIONS_ENABLED_KEY, NOTIFICATIONS_ENABLED_DEFAULT)
}
