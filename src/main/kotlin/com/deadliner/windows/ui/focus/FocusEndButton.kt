package com.deadliner.windows.ui.focus

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.deadliner.windows.i18n.tr
import com.deadliner.windows.stores.FocusTimerStore
import com.deadliner.windows.theme.DeadlinerType
import com.deadliner.windows.theme.LocalControlAccent
import com.deadliner.windows.theme.LocalPalette
import com.deadliner.windows.theme.opacity
import com.deadliner.windows.theme.weight
import com.deadliner.windows.ui.components.CommandBarButton
import com.deadliner.windows.ui.components.DropdownAnchor
import com.deadliner.windows.ui.components.MenuButton
import com.deadliner.windows.ui.components.MenuEntry
import com.deadliner.windows.ui.components.focusVisual
import io.github.composefluent.icons.Icons
import io.github.composefluent.icons.filled.Stop
import io.github.composefluent.icons.regular.CheckmarkCircle
import io.github.composefluent.icons.regular.RecordStop

/**
 * 「结束」（Mac `FocusEndButton`，FocusTimerViews.swift:221-244）：习惯专注直接 [onFinish]（`canFinish` 为假时禁用）；
 * 任务专注弹出菜单 [focusEndMenuEntries]，两项都不能时整个按钮禁用。[enabled] 是外层的状态（忙碌时传 false）。
 * 外观由 [label] 画，收到按钮最终能不能用（计时窗传 [ProminentCapsuleLabel]）；悬停 / 按下时整体 90% / 80% 不透明（同 AccentButton）。
 * 计时条（「今天」页、托盘面板）用图标版 [FocusEndIconButton]，规则相同。
 */
@Composable
fun FocusEndButton(
    running: FocusTimerStore.Running,
    enabled: Boolean,
    onFinish: () -> Unit,
    onFinishAndComplete: () -> Unit,
    modifier: Modifier = Modifier,
    label: @Composable (enabled: Boolean) -> Unit,
) {
    val active = focusEndEnabled(running, enabled)
    if (running.isHabit) {
        EndTrigger(active, pressed = false, onFinish, modifier) { label(active) }
    } else {
        DropdownAnchor({ focusEndMenuEntries(running, onFinish, onFinishAndComplete) }, modifier) { open, onClick ->
            EndTrigger(active, open, onClick) { label(active) }
        }
    }
}

@Composable
private fun EndTrigger(enabled: Boolean, pressed: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    val t = LocalPalette.current
    val source = remember { MutableInteractionSource() }
    val focused by source.collectIsFocusedAsState()
    val hovered by source.collectIsHoveredAsState()
    val down by source.collectIsPressedAsState()
    Box(
        modifier
            .focusVisual(focused, t.onSurface, CAPSULE_HEIGHT / 2)
            .alpha(if (!enabled) 1f else if (down || pressed) 0.8f else if (hovered) 0.9f else 1f)
            .hoverable(source, enabled)
            .clickable(source, indication = null, enabled = enabled, role = Role.Button, onClick = onClick),
    ) { content() }
}

/**
 * 「结束」的图标版（`stop.fill`、强调色、悬停提示「结束」；计时条用，FocusTimerViews.swift:343-347）：
 * 命令栏按钮的外观，高 [height]；行为同 [FocusEndButton]。
 */
@Composable
fun FocusEndIconButton(
    running: FocusTimerStore.Running,
    onFinish: () -> Unit,
    onFinishAndComplete: () -> Unit,
    height: Dp,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    val accent = LocalControlAccent.current
    val active = focusEndEnabled(running, enabled)
    if (running.isHabit) {
        CommandBarButton(
            icon = Icons.Filled.Stop,
            tooltip = tr("结束"),
            onClick = onFinish,
            modifier = modifier,
            enabled = active,
            height = height,
            iconTint = accent,
        )
    } else {
        MenuButton(
            icon = Icons.Filled.Stop,
            tooltip = tr("结束"),
            entries = { focusEndMenuEntries(running, onFinish, onFinishAndComplete) },
            modifier = modifier,
            enabled = active,
            showChevron = false,
            iconTint = accent,
            height = height,
        )
    }
}

/** 「结束」能不能点（FocusTimerViews.swift:230、241）：习惯看 `canFinish`，任务看两项菜单里有没有一项可用。 */
private fun focusEndEnabled(running: FocusTimerStore.Running, enabled: Boolean): Boolean =
    enabled && (running.canFinish || (!running.isHabit && running.canFinishAndComplete))

/**
 * 任务专注「结束」的菜单（FocusTimerViews.swift:232-238）：「结束并完成任务」（`checkmark.circle`，`canFinishAndComplete`）、
 * 「仅结束计时」（`stop.circle` → Fluent RecordStop，`canFinish`）。
 */
fun focusEndMenuEntries(
    running: FocusTimerStore.Running,
    onFinish: () -> Unit,
    onFinishAndComplete: () -> Unit,
): List<MenuEntry> = listOf(
    MenuEntry.Action(tr("结束并完成任务"), icon = Icons.Regular.CheckmarkCircle, enabled = running.canFinishAndComplete, onClick = onFinishAndComplete),
    MenuEntry.Action(tr("仅结束计时"), icon = Icons.Regular.RecordStop, enabled = running.canFinish, onClick = onFinish),
)

/**
 * 主色胶囊（Mac `ProminentCapsuleLabel`，FocusTimerViews.swift:247-261）：13 Medium 白字，左右 14、高 28，底 `t.primary`。
 * [enabled] 为 false 时底 α 0.2、字 α 0.6：Mac 自己的 ×0.4 再叠上禁用控件的约 ×0.5（参考图 `focus-running-window-light` 的原始像素
 * 底 α 51、字 α 153，合成到白上是 (204,231,255)；gaps §1 #1）。
 */
@Composable
fun ProminentCapsuleLabel(title: String, enabled: Boolean, modifier: Modifier = Modifier) {
    val t = LocalPalette.current
    Box(
        modifier
            .height(CAPSULE_HEIGHT)
            .background(if (enabled) t.primary else t.primary.opacity(0.2f), CircleShape)
            .padding(horizontal = 14.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            title,
            style = DeadlinerType.body.weight(FontWeight.Medium),
            color = Color.White.opacity(if (enabled) 1f else 0.6f),
            maxLines = 1,
            softWrap = false,
        )
    }
}

/** 胶囊高（参考图 `focus-running-*` 实测「结束」54×28）。 */
private val CAPSULE_HEIGHT = 28.dp
