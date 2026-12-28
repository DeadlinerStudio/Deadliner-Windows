package com.deadliner.windows.ui.icons

import androidx.compose.ui.graphics.vector.ImageVector
import io.github.composefluent.icons.Icons
import io.github.composefluent.icons.filled.ArrowClockwise
import io.github.composefluent.icons.filled.DataBarVertical
import io.github.composefluent.icons.filled.WeatherSunny
import io.github.composefluent.icons.regular.Archive
import io.github.composefluent.icons.regular.ArrowSync
import io.github.composefluent.icons.regular.Cloud
import io.github.composefluent.icons.regular.CloudArrowDown
import io.github.composefluent.icons.regular.CloudCheckmark
import io.github.composefluent.icons.regular.CloudError
import io.github.composefluent.icons.regular.CloudOff
import io.github.composefluent.icons.regular.Edit
import io.github.composefluent.icons.regular.LeafOne
import io.github.composefluent.icons.regular.Lightbulb
import io.github.composefluent.icons.regular.QuestionCircle
import io.github.composefluent.icons.regular.Settings
import io.github.composefluent.icons.regular.TaskListLtr
import io.github.composefluent.icons.regular.Timer

/**
 * SF Symbols → Fluent UI System Icons（01 §2.18、08 §8.1 的对照表；库为 compose-fluent 的 fluent-icons-extended）。
 * 对照表里库中没有的名字：`DocumentArrowDown` 用 CloudArrowDown，`CloudWarning` 用 CloudError，
 * `PersonRunning` 用 Run，`PanelBottom` 待做到引导时再选。
 * Mac 上 SF Symbol 多为 semibold，细线条的 Regular 在小尺寸下偏细；实心符号（sun.max.fill 等）用 Filled。
 */
object AppIcons {
    // 侧栏页面
    val today: ImageVector get() = Icons.Filled.WeatherSunny           // sun.max.fill
    val tasks: ImageVector get() = Icons.Regular.TaskListLtr           // checklist
    val habits: ImageVector get() = Icons.Regular.LeafOne              // leaf
    val capture: ImageVector get() = Icons.Regular.Lightbulb           // lightbulb
    val overview: ImageVector get() = Icons.Filled.DataBarVertical     // chart.bar.xaxis
    val focus: ImageVector get() = Icons.Regular.Timer                 // timer
    val archive: ImageVector get() = Icons.Regular.Archive             // archivebox
    val settings: ImageVector get() = Icons.Regular.Settings           // gearshape

    // 同步状态
    val syncDisabled: ImageVector get() = Icons.Regular.CloudOff       // icloud.slash
    val syncBackingUp: ImageVector get() = Icons.Regular.CloudArrowDown // arrow.down.doc
    val syncAwaiting: ImageVector get() = Icons.Regular.QuestionCircle // questionmark.circle
    val syncIdle: ImageVector get() = Icons.Regular.Cloud              // icloud
    val syncing: ImageVector get() = Icons.Regular.ArrowSync           // arrow.triangle.2.circlepath
    val syncSucceeded: ImageVector get() = Icons.Regular.CloudCheckmark // checkmark.icloud
    val syncFailed: ImageVector get() = Icons.Regular.CloudError       // exclamationmark.icloud
    val syncNow: ImageVector get() = Icons.Filled.ArrowClockwise       // arrow.clockwise

    val edit: ImageVector get() = Icons.Regular.Edit                   // pencil
}
