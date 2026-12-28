package com.deadliner.windows.ui.focus

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.deadliner.windows.i18n.tr
import com.deadliner.windows.stores.FocusTimerStore
import com.deadliner.windows.stores.FocusTimerTexts
import com.deadliner.windows.theme.DeadlinerType
import com.deadliner.windows.theme.LocalControlAccent
import com.deadliner.windows.theme.LocalPalette
import com.deadliner.windows.theme.opacity
import com.deadliner.windows.theme.weight
import com.deadliner.windows.theme.withLineHeight
import com.deadliner.windows.ui.components.CommandBarButton
import com.deadliner.windows.ui.components.HelpTooltip
import com.deadliner.windows.ui.components.SymbolIcon
import com.deadliner.windows.ui.components.focusVisual
import io.github.composefluent.icons.Icons
import io.github.composefluent.icons.filled.Pause
import io.github.composefluent.icons.filled.Play
import io.github.composefluent.icons.regular.PauseCircle
import io.github.composefluent.icons.regular.Timer

/**
 * 正在进行的专注（Mac `FocusPanelTimerRow`，Features/Focus/FocusTimerViews.swift:310-352；托盘面板与「今天」页计时条共用）。
 *
 * `HStack(spacing: 10)`：
 * - 左边可点的一块（[onOpen]，悬停提示「打开计时窗」；Mac `.buttonStyle(.plain)` 没有悬停底色，这里也不画，只有键盘焦点框）：
 *   `HStack(spacing: 8)` = 图标（走着 `timer` / 暂停 `pause.circle`，16 SemiBold、主题色）、标题（callout SemiBold、一行）与
 *   「剩余」/「已专注」/「已暂停」（caption2、次要文字色）两行（间距 1）、至少 4 的空白、时间 `FocusTimerStore.clock(displaySeconds)`
 *   （圆体 17 SemiBold 等宽数字）。
 * - 「继续」/「暂停」：[running] 的 `canResume` 决定是哪一个；[isBusy] 或两者都不能时禁用。
 * - 「结束」（[FocusEndIconButton]）：[isBusy] 时禁用。
 *
 * 左右 12、上下 9，底色主题色 × 0.12、圆角 12；高约 47（Mac 参考图 `focus-panel-row-*` 实测 47）。
 *
 * Windows 差异（控件手感按 Windows 11）：两个图标按钮是 32×28 的命令栏按钮（透明底，悬停 / 按下有浅底，图标 16、强调色），
 * Mac 的 borderless 图标按钮只有符号大小（约 11 / 20 宽），所以时间比 Mac 靠左约 33。
 * 截图与交互测试用这个不依赖 Store 的版本。
 */
@Composable
fun FocusPanelTimerRow(
    running: FocusTimerStore.Running,
    onOpen: () -> Unit,
    onPause: () -> Unit,
    onResume: () -> Unit,
    onFinish: () -> Unit,
    onFinishAndComplete: () -> Unit,
    modifier: Modifier = Modifier,
    isBusy: Boolean = false,
) {
    val t = LocalPalette.current
    val accent = LocalControlAccent.current
    Row(
        modifier
            .background(t.primary.opacity(ROW_FILL_OPACITY), RoundedCornerShape(12.dp))
            .padding(horizontal = 12.dp, vertical = 9.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        HelpTooltip(tr("打开计时窗"), Modifier.weight(1f)) {
            OpenArea(running, onOpen)
        }
        // FocusTimerViews.swift:337-342：能继续时是「继续」，否则「暂停」。
        CommandBarButton(
            icon = if (running.canResume) Icons.Filled.Play else Icons.Filled.Pause,
            tooltip = if (running.canResume) tr("继续") else tr("暂停"),
            onClick = { if (running.canResume) onResume() else onPause() },
            enabled = !isBusy && (running.canResume || running.canPause),
            height = BUTTON_HEIGHT,
            iconTint = accent,
        )
        FocusEndIconButton(running, onFinish, onFinishAndComplete, height = BUTTON_HEIGHT, enabled = !isBusy)
    }
}

/** 接到 [FocusTimerStore] 上的版本（Mac 的签名 `FocusPanelTimerRow(timer:running:open:)`）：按钮调 Store 的 pause / resume / finish。 */
@Composable
fun FocusPanelTimerRow(
    timer: FocusTimerStore,
    running: FocusTimerStore.Running,
    onOpen: () -> Unit,
    modifier: Modifier = Modifier,
    isBusy: Boolean = false,
) {
    FocusPanelTimerRow(
        running = running,
        onOpen = onOpen,
        onPause = timer::pause,
        onResume = timer::resume,
        onFinish = timer::finish,
        onFinishAndComplete = timer::finishAndCompleteTask,
        modifier = modifier,
        isBusy = isBusy,
    )
}

/** 左边可点的一块：图标、标题与状态、时间（FocusTimerViews.swift:318-335）。 */
@Composable
private fun OpenArea(running: FocusTimerStore.Running, onOpen: () -> Unit) {
    val t = LocalPalette.current
    val source = remember { MutableInteractionSource() }
    val focused by source.collectIsFocusedAsState()
    Row(
        Modifier
            .fillMaxWidth()
            .focusVisual(focused, t.onSurface)
            .clickable(source, indication = null, role = Role.Button, onClick = onOpen),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        SymbolIcon(if (running.isRunning) Icons.Regular.Timer else Icons.Regular.PauseCircle, 16f, t.primary)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
            // 行高固定（中文回退字体让 Compose 的行框高出半点，Mac 一行 15 / 13，两行共 29）。
            Text(
                running.title,
                modifier = Modifier.height(DeadlinerType.calloutLineHeight),
                style = DeadlinerType.callout.weight(FontWeight.SemiBold).withLineHeight(DeadlinerType.calloutLineHeight),
                color = t.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                FocusTimerTexts.state(running),
                modifier = Modifier.height(DeadlinerType.captionLineHeight),
                style = DeadlinerType.caption2.withLineHeight(DeadlinerType.captionLineHeight),
                color = t.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Spacer(Modifier.width(4.dp))
        Text(
            FocusTimerStore.clock(running.displaySeconds),
            style = DeadlinerType.rounded(CLOCK_SIZE, FontWeight.SemiBold, monospacedDigits = true).withLineHeight(CLOCK_LINE_HEIGHT),
            color = t.onSurface,
            maxLines = 1,
            softWrap = false,
        )
    }
}

/** 底色：主题色 × 0.12（FocusTimerViews.swift:350）。 */
private const val ROW_FILL_OPACITY = 0.12f

/** 两个图标按钮的高（命令栏按钮，宽 = 高 + 4）：不超过左边两行文字的 29，行高仍是 9 + 29 + 9。 */
private val BUTTON_HEIGHT = 28.dp

/** 时间字号（`.system(size: 17, weight: .semibold, design: .rounded)`）。 */
private const val CLOCK_SIZE = 17f

/** 时间一行的高度（SF Rounded 17pt 一行约 20.3pt，取 21，不超过两行文字的 29）。 */
private val CLOCK_LINE_HEIGHT = 21.dp
