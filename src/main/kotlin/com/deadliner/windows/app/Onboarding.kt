package com.deadliner.windows.app

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.deadliner.windows.i18n.tr
import com.deadliner.windows.notifications.NotificationSettings
import com.deadliner.windows.theme.DeadlinerType
import com.deadliner.windows.theme.LocalPalette
import com.deadliner.windows.tray.StatusItemStyle
import com.deadliner.windows.tray.TraySettings
import com.deadliner.windows.ui.components.*
import io.github.composefluent.icons.Icons
import io.github.composefluent.icons.regular.*
import kotlinx.coroutines.launch

private enum class Step(val icon: ImageVector, val title: String, val detail: String) {
    WELCOME(Icons.Regular.CalendarClock, "欢迎使用 Deadliner", "管理截止时间、习惯和灵感。Mac 版与手机共用同一套数据和规则，通过 WebDAV 与手机双向同步。"),
    SYNC(Icons.Regular.ArrowSync, "连接手机", "第一次打开时这里没有数据。填写与手机相同的 WebDAV 服务器地址、用户名和应用密码后，会先备份云端文件，再双向同步。"),
    NOTIFICATIONS(SettingsCategory.NOTIFICATIONS.icon, "开启提醒", "任务到期前一天、到期时以及习惯打卡时提醒你，提醒时间与手机一致。"),
    TRAY(Icons.Regular.Window, "菜单栏", "在菜单栏查看今天到期、逾期和习惯进度，点击打开面板。样式和面板内容都可以在设置中调整。"),
    DONE(Icons.Regular.CheckmarkStarburst, "准备好了", "按 ⌘N 新建任务，⌘F 搜索，⌘R 立即同步。这份引导可以在 设置 → 关于 中再次打开。");
}

@Composable
internal fun OnboardingHost(model: AppModel) {
    if (!model.onboardingOpen) return
    val palette = LocalPalette.current
    var step by remember { mutableStateOf(Step.WELCOME) }
    val scope = rememberCoroutineScope()
    var requesting by remember { mutableStateOf(false) }
    var denied by remember { mutableStateOf(false) }
    val settings = model.settings
    val revision by settings.revision.collectAsState()
    val notificationsEnabled = remember(settings, revision) { NotificationSettings.enabled(settings) }
    val tray = remember(settings, revision) { TraySettings.read(settings) }
    fun advance() {
        if (step == Step.DONE) model.finishOnboarding() else step = Step.entries[step.ordinal + 1]
    }

    DeadlinerSheet(null, onDismissRequest = {}, width = 560.dp, height = 440.dp,
        dismissOnEscape = false, onPrimary = ::advance, pageKey = step) {
        Column(Modifier.fillMaxSize().padding(horizontal = 28.dp, vertical = 22.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Step.entries.forEach {
                    Box(Modifier.weight(1f).height(4.dp).background(
                        if (it <= step) palette.primary else palette.onSurface.copy(alpha = 0.12f), CircleShape,
                    ))
                }
            }
            key(step) {
                Column(Modifier.fillMaxWidth().weight(1f).verticalScroll(rememberScrollState()).padding(vertical = 28.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    SymbolIcon(step.icon, 34f, palette.primary)
                    Text(tr(step.title), style = DeadlinerType.title2.copy(fontWeight = FontWeight.Bold), color = palette.onSurface)
                    Text(tr(step.detail), style = DeadlinerType.body, color = palette.onSurfaceVariant)
                    when (step) {
                        Step.WELCOME -> Column(Modifier.padding(top = 6.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            WelcomeRow(Icons.Regular.TaskListLtr, "任务：截止时间、子任务、分类，单列 / 多列显示")
                            WelcomeRow(Icons.Regular.Target, "习惯：打卡、计量、艾宾浩斯复习")
                            WelcomeRow(Icons.Regular.DataBarVertical, "概览：任意时间范围的统计与趋势")
                            WelcomeRow(Icons.Regular.Window, "菜单栏：随时看今天要做的事")
                        }
                        Step.SYNC -> Row(Modifier.padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                            StandardButton(tr("现在设置同步"), { model.finishOnboarding(openSync = true) })
                            Text(tr("也可以稍后在 设置 → WebDAV 同步 中设置。"), style = DeadlinerType.caption, color = palette.onSurfaceVariant)
                        }
                        Step.NOTIFICATIONS -> {
                            OnboardingToggle(tr("开启通知"), notificationsEnabled, !requesting) { enable ->
                                requesting = true
                                scope.launch {
                                    try {
                                        val granted = enable && model.notifications.requestAuthorization()
                                        settings.putBoolean(NotificationSettings.ENABLED_KEY, granted)
                                        denied = enable && !granted
                                        model.notifications.refresh(force = true)
                                    } finally {
                                        requesting = false
                                    }
                                }
                            }
                            if (denied) Text(tr("系统设置中没有允许 Deadliner 发送通知，可以在「系统设置 → 通知」中打开。"),
                                style = DeadlinerType.caption, color = palette.error)
                        }
                        Step.TRAY -> {
                            OnboardingToggle(tr("在菜单栏显示 Deadliner"), tray.enabled) { settings.putBoolean(TraySettings.ENABLED_KEY, it) }
                            if (tray.enabled) LabeledComboBox(
                                tr("样式"), StatusItemStyle.entries.map { Segment(it, it.title) }, tray.style,
                                { settings.putString(TraySettings.STYLE_KEY, it.rawValue) }, width = 280.dp,
                            )
                        }
                        Step.DONE -> Unit
                    }
                }
            }
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (step != Step.WELCOME && step != Step.DONE) {
                    StandardButton(tr("上一步"), { step = Step.entries[step.ordinal - 1] })
                }
                Spacer(Modifier.weight(1f))
                if (step != Step.DONE) BorderlessButton(tr("跳过引导"), { model.finishOnboarding() })
                AccentButton(tr(if (step == Step.DONE) "开始使用" else "下一步"), ::advance)
            }
        }
    }
}

@Composable
private fun WelcomeRow(icon: ImageVector, label: String) {
    val palette = LocalPalette.current
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        SymbolIcon(icon, 14f, palette.onSurface)
        Text(tr(label), style = DeadlinerType.callout, color = palette.onSurface)
    }
}

@Composable
private fun OnboardingToggle(label: String, checked: Boolean, enabled: Boolean = true, onChange: (Boolean) -> Unit) {
    Row(Modifier.padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(label, style = DeadlinerType.body, color = LocalPalette.current.onSurface)
        ToggleSwitch(checked, onChange, enabled = enabled, contentDescription = label)
    }
}
