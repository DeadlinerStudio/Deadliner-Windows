package com.deadliner.windows.ui.focus

import androidx.compose.foundation.background
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.deadliner.windows.app.AppModel
import com.deadliner.windows.i18n.tr
import com.deadliner.windows.stores.FocusSettings
import com.deadliner.windows.stores.FocusTexts
import com.deadliner.windows.stores.FocusTimerSnapshotState
import com.deadliner.windows.stores.FocusTimerStore
import com.deadliner.windows.stores.FocusTimerTexts
import com.deadliner.windows.theme.DeadlinerType
import com.deadliner.windows.theme.LocalPalette
import com.deadliner.windows.theme.opacity
import com.deadliner.windows.theme.weight
import com.deadliner.windows.theme.withLineHeight
import com.deadliner.windows.ui.components.AccentButton
import com.deadliner.windows.ui.components.FormDivider
import com.deadliner.windows.ui.components.FormGroup
import com.deadliner.windows.ui.components.FormLabeledRow
import com.deadliner.windows.ui.components.FormRow
import com.deadliner.windows.ui.components.Segment
import com.deadliner.windows.ui.components.SegmentedControl
import com.deadliner.windows.ui.components.SpinButtons
import com.deadliner.windows.ui.components.StandardButton
import com.deadliner.windows.ui.components.SymbolIcon
import com.deadliner.windows.ui.components.WinControlColors
import com.deadliner.windows.ui.components.focusVisual
import com.deadliner.windows.ui.components.rememberControlState
import io.github.composefluent.icons.Icons
import io.github.composefluent.icons.regular.PauseCircle
import io.github.composefluent.icons.regular.Timer

/**
 * 编辑器、任务详情里的「专注」分组（Mac `FocusStartSection`，Features/Focus/FocusTimerViews.swift:6-70）：选择倒计时 / 正计时并开始，
 * 显示今天与累计的专注。`MainContent` 经 `LocalFocusStartSection` 提供，调用处用 `ui.tasks.editor.FocusStartSection(…)`，
 * 参数含义见那边的 `FocusStartSectionContent`。一个 `FormGroup`，自己带组间距。
 *
 * 计时方式与分钟数存在设置里（[FocusSettings]，任务与习惯共用）。出现时读这个任务的专注统计（FocusTimerViews.swift:67；
 * Core 忙时被忽略，数字仍是上一个任务的，照 Mac）。
 */
@Composable
fun FocusStartGroup(model: AppModel, targetId: String, isHabit: Boolean, onStarted: (() -> Unit)?, onDismiss: (() -> Unit)?) {
    val state by model.focusTimer.state.collectAsState()
    val revision by model.settings.revision.collectAsState()
    val settings = model.settings
    LaunchedEffect(targetId, isHabit) { if (!isHabit) model.focusTimer.selectTask(targetId) }
    FocusStartForm(
        state = state,
        targetId = targetId,
        isHabit = isHabit,
        countdown = remember(settings, revision) { FocusSettings.countdown(settings) },
        minutes = remember(settings, revision) { FocusSettings.minutes(settings) },
        onCountdownChange = { FocusSettings.setCountdown(settings, it) },
        onMinutesChange = { FocusSettings.setMinutes(settings, it) },
        onStart = {
            model.startFocus(targetId, isHabit)
            // FocusTimerViews.swift:50：有 onStarted 就调它（任务详情：关闭详情）；否则按设置决定是否关掉所在的编辑器。
            if (onStarted != null) onStarted() else if (FocusSettings.closeEditorOnStart(settings)) onDismiss?.invoke()
        },
        onOpenWindow = model::openFocusTimerWindow,
    )
}

/**
 * [FocusStartGroup] 的界面，不依赖 [AppModel]。第一部分三选一（FocusTimerViews.swift:20-52）：正在计时的就是这个目标、正在计时别的目标、
 * 没有计时（计时方式、时长、「开始专注」）；任务再加「今天专注」「累计专注」两行；没有计时时最后显示上一次命令的错误。
 */
@Composable
internal fun FocusStartForm(
    state: FocusTimerSnapshotState,
    targetId: String,
    isHabit: Boolean,
    countdown: Boolean,
    minutes: Int,
    onCountdownChange: (Boolean) -> Unit,
    onMinutesChange: (Int) -> Unit,
    onStart: () -> Unit,
    onOpenWindow: () -> Unit,
) {
    val t = LocalPalette.current
    val running = state.running
    FormGroup(header = tr("专注"), footer = tr("专注记录会同步到手机；正在进行的计时只在这台 Mac 上。")) {
        when {
            running == null -> {
                FormLabeledRow(tr("计时方式"), minHeight = CONTROL_ROW_HEIGHT) {
                    SegmentedControl(
                        listOf(Segment(true, tr("倒计时")), Segment(false, tr("正计时"))),
                        selected = countdown,
                        onSelect = onCountdownChange,
                        height = 24.dp,
                        equalWidths = true,
                    )
                }
                FormDivider()
                if (countdown) {
                    FormRow(minHeight = CONTROL_ROW_HEIGHT) { FocusDurationChooser(minutes, onMinutesChange, Modifier.weight(1f)) }
                    FormDivider()
                }
                FormRow(minHeight = BUTTON_ROW_HEIGHT) {
                    AccentButton(tr("开始专注"), onStart, enabled = !state.isBusy, height = 24.dp)
                }
            }

            running.targetId == targetId -> FormRow(minHeight = BUTTON_ROW_HEIGHT) {
                SymbolIcon(if (running.isRunning) Icons.Regular.Timer else Icons.Regular.PauseCircle, 13f, t.onSurface)
                Text(FocusTimerTexts.sectionState(running), style = DeadlinerType.body, color = t.onSurface, maxLines = 1)
                Spacer(Modifier.weight(1f))
                Text(FocusTimerStore.clock(running.displaySeconds), style = tabularBody(), color = t.onSurface, maxLines = 1)
                StandardButton(tr("打开计时窗"), onOpenWindow, height = 24.dp)
            }

            else -> FormRow(minHeight = BUTTON_ROW_HEIGHT) {
                Text(
                    FocusTimerTexts.busyElsewhere(running),
                    style = DeadlinerType.body,
                    color = t.onSurfaceVariant,
                    modifier = Modifier.weight(1f).padding(vertical = 10.dp),
                )
                StandardButton(tr("查看"), onOpenWindow, height = 24.dp)
            }
        }
        if (!isHabit) {
            FormDivider()
            StatisticRow(tr("今天专注"), state.selectedTaskTodaySeconds)
            FormDivider()
            StatisticRow(tr("累计专注"), state.selectedTaskTotalSeconds)
        }
        val error = state.errorMessage
        if (error != null && running == null) {
            FormDivider()
            FormRow { Text(error, style = DeadlinerType.body, color = t.error, modifier = Modifier.weight(1f).padding(vertical = 10.dp)) }
        }
    }
}

@Composable
private fun StatisticRow(label: String, seconds: Long) {
    val t = LocalPalette.current
    FormLabeledRow(label) {
        Text(FocusTexts.duration(seconds), style = DeadlinerType.body, color = t.onSurfaceVariant, maxLines = 1)
    }
}

/**
 * 倒计时时长（Mac `FocusDurationChooser`，FocusTimerViews.swift:73-93）：15 / 25 / 45 / 60 分钟四个胶囊 + 「N 分钟」与步进钮（1…180）。
 * 手动调到别的值时四个胶囊都不选中；数字不能直接输入（同 Mac `Stepper`）。
 */
@Composable
fun FocusDurationChooser(minutes: Int, onMinutesChange: (Int) -> Unit, modifier: Modifier = Modifier) {
    val t = LocalPalette.current
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
        Row(Modifier.selectableGroup(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            for (preset in FocusSettings.PRESET_MINUTES) {
                PresetCapsule(tr("%lld 分钟", preset), selected = FocusSettings.selectedPreset(minutes) == preset) { onMinutesChange(preset) }
            }
        }
        Spacer(Modifier.weight(1f))
        Text(
            tr("%lld 分钟", minutes),
            style = tabularBody(),
            color = t.onSurface,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Visible,
        )
        SpinButtons(
            onUp = { onMinutesChange(FocusSettings.step(minutes, 1)) },
            onDown = { onMinutesChange(FocusSettings.step(minutes, -1)) },
            upEnabled = FocusSettings.canStep(minutes, 1),
            downEnabled = FocusSettings.canStep(minutes, -1),
        )
    }
}

/** 常用时长的胶囊（FocusTimerViews.swift:80-86）：callout，左右 10、上下 4；选中时主题色 × 0.18 底、主题色半粗字。悬停 / 按下有浅底（Windows 加）。 */
@Composable
private fun PresetCapsule(text: String, selected: Boolean, onClick: () -> Unit) {
    val t = LocalPalette.current
    val source = remember { MutableInteractionSource() }
    val state = rememberControlState(source)
    val overlay = when {
        state.pressed -> WinControlColors.subtlePressed(t.isDark)
        state.hovered -> WinControlColors.subtleHover(t.isDark)
        else -> Color.Transparent
    }
    Box(
        Modifier
            .focusVisual(state.focused, t.onSurface, 12.dp)
            .clip(CircleShape)
            .background(if (selected) t.primary.opacity(0.18f) else t.fieldBg)
            .background(overlay)
            .hoverable(source)
            .selectable(selected, source, indication = null, role = Role.RadioButton, onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 4.dp),
    ) {
        Text(
            text,
            style = DeadlinerType.callout.weight(if (selected) FontWeight.SemiBold else FontWeight.Normal).withLineHeight(DeadlinerType.calloutLineHeight),
            color = if (selected) t.primary else t.onSurface,
            maxLines = 1,
            softWrap = false,
        )
    }
}

/** body 13、等宽数字（`.monospacedDigit()`，系统字体，不是圆体）。 */
@Composable
internal fun tabularBody(): TextStyle = DeadlinerType.body.copy(fontFeatureSettings = "tnum")

/** 有 24 高控件（分段、步进）的行（同习惯编辑器的「记录方式」，参考图实测 40）。 */
private val CONTROL_ROW_HEIGHT = 40.dp

/** 有 24 高按钮的行（同任务编辑器的「删除任务」行）。 */
private val BUTTON_ROW_HEIGHT = 44.dp
