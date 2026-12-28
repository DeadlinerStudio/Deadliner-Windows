package com.deadliner.windows.ui.settings

import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import com.deadliner.windows.app.AppModel
import com.deadliner.windows.i18n.tr
import com.deadliner.windows.stores.AutoArchive
import com.deadliner.windows.stores.FocusSettings
import com.deadliner.windows.stores.TaskDisplaySettings
import com.deadliner.windows.theme.*
import com.deadliner.windows.ui.components.*
import com.deadliner.windows.ui.share.ShareClipboardWatch
import com.deadliner.windows.ui.tasks.LocalTaskCardDisplay
import com.deadliner.windows.ui.tasks.MotivationalQuotes
import com.deadliner.windows.ui.tasks.TaskCardDisplay

private data class TaskOption(val key: String, val default: Boolean, val label: String, val detail: String)

private val taskOptions = listOf(
    TaskOption(TaskDisplaySettings.FORWARD_PROGRESS_KEY, TaskDisplaySettings.FORWARD_PROGRESS_DEFAULT,
        "正向进度条", "开启后进度条随时间增长（已过去的比例），关闭时随时间缩短（剩余的比例）。"),
    TaskOption(TaskDisplaySettings.DETAILED_REMAINING_KEY, TaskDisplaySettings.DETAILED_REMAINING_DEFAULT,
        "剩余时间详细显示", "开启时显示「2天 3小时」，关闭时只显示「2天」。"),
    TaskOption(TaskDisplaySettings.HIDE_FINISHED_KEY, TaskDisplaySettings.HIDE_FINISHED_DEFAULT,
        "任务页不显示已完成和已放弃的任务", "只影响这台 Mac 的任务页；按「完成时机」筛选时仍会显示。手机和同步数据不变。"),
    TaskOption(TaskDisplaySettings.TAP_OPENS_DETAIL_KEY, TaskDisplaySettings.TAP_OPENS_DETAIL_DEFAULT,
        "点按卡片打开任务详情", "与手机相同：点按卡片先查看详情（时间进度、备注、子任务），在详情中再编辑。关闭后点按卡片直接打开编辑窗口。右键菜单中两者都有。"),
    TaskOption(Tokens.Celebration.storageKey, Tokens.Celebration.default, "完成时显示动画效果",
        "把进行中的任务标记为完成时，窗口上方会撒出彩带。开启系统的「减少动态效果」时不播放。"),
    TaskOption(MotivationalQuotes.ENABLED_KEY, MotivationalQuotes.ENABLED_DEFAULT, "任务页显示鼓励语句",
        "在任务页顶部显示一句鼓励的话，每分钟换一句。"),
)

@Composable
fun TaskCardSettingsSection(model: AppModel) {
    val settings = model.settings
    val revision by settings.revision.collectAsState()
    val shown = remember(settings, revision) { taskOptions.map { settings.boolean(it.key, it.default) } }
    val archive = remember(settings, revision) { AutoArchive.settings(settings) }
    val detectClipboard = remember(settings, revision) { settings.boolean(ShareClipboardWatch.SETTING_KEY, false) }
    val closeEditor = remember(settings, revision) { FocusSettings.closeEditorOnStart(settings) }
    val colors = remember(settings, revision) { settings.string(StatusColorSettings.STORAGE_KEY).orEmpty() }
    val overrides = remember(colors) { StatusColorSettings.decode(colors) }
    val t = LocalPalette.current
    val owner = LocalSettingsOwnerWindow.current
    FormGroup(header = tr("任务卡片")) {
        taskOptions.forEachIndexed { index, option ->
            if (index > 0) FormDivider()
            FormToggleRow(tr(option.label), shown[index], { settings.putBoolean(option.key, it) })
            FormDivider()
            FormCaptionRow(tr(option.detail))
        }
    }
    FormGroup(header = tr("自动归档"), footer = if (archive.enabled)
        tr("任务完成 %lld 天后自动移入归档（打开应用、回到前台和每天零点时检查）。归档会同步到其他设备，可以在归档页恢复。放弃的任务不会自动归档。", archive.days)
        else tr("开启后，完成超过设定天数的任务会自动移入归档，与手机端相同。")) {
        FormToggleRow(tr("自动归档已完成的任务"), archive.enabled, { settings.putBoolean(AutoArchive.ENABLED_KEY, it) })
        if (archive.enabled) {
            FormDivider()
            FormPickerRow(tr("完成后多久归档"), AutoArchive.DAY_OPTIONS.map { Segment(it, label = tr("%lld 天", it)) }, archive.days,
                { settings.putInt(AutoArchive.DAYS_KEY, it) })
        }
    }
    FormGroup(header = tr("分享链接")) {
        FormToggleRow(tr("自动识别剪贴板中的分享链接"), detectClipboard, { settings.putBoolean(ShareClipboardWatch.SETTING_KEY, it) })
        FormDivider()
        FormCaptionRow(tr("与安卓相同：复制了别人分享的任务链接后切回 Deadliner，会询问是否添加。macOS 可能会先询问是否允许 Deadliner 读取剪贴板；只在剪贴板里是网址时才读取。不开启时，可以用菜单「编辑 → 从剪贴板导入分享链接」（⇧⌘V）。在任务的右键菜单中选「复制分享链接」，可以分享给手机或其他人。"))
    }
    FormGroup(header = tr("专注")) {
        FormToggleRow(tr("开始专注后关闭编辑窗口"), closeEditor, { FocusSettings.setCloseEditorOnStart(settings, it) })
        FormDivider()
        FormCaptionRow(tr("在任务或习惯的编辑窗口中点「开始专注」后自动关闭编辑窗口，只留下计时窗。编辑窗口中未保存的修改不会保存。任务详情在开始专注后总是自动关闭。"))
    }
    FormGroup(header = tr("状态颜色"), footer = tr("用于任务卡片的底色和进度条，以及菜单栏面板。「未开始」指开始时间还没到的任务。颜色只保存在这台 Mac 上。")) {
        // Mac 分组 Form 的普通行（SettingsView.swift:506-507），系统另加上下约 10 的行内边距（同外观页「预览」，screenshots/1）。
        FormRow(Modifier.padding(vertical = SettingsRowMetrics.textRowPadding)) {
            CompositionLocalProvider(LocalTaskCardDisplay provides remember(settings, revision) { TaskCardDisplay.read(settings) }) {
                TaskStatusPreview()
            }
        }
        IndicatorStatus.entries.forEach { status ->
            FormDivider()
            val color = overrides[status] ?: status.defaultColor(t)
            fun save(value: androidx.compose.ui.graphics.Color?) {
                val current = settings.string(StatusColorSettings.STORAGE_KEY).orEmpty()
                settings.putString(StatusColorSettings.STORAGE_KEY, StatusColorSettings.updating(current, status, value))
            }
            FormColorRow(status.title, color, onPick = { model.colorDialogs.pick(color, owner)?.let(::save) },
                onReset = if (status in overrides) ({ save(null) }) else null)
        }
        if (colors.isNotEmpty()) {
            FormDivider()
            FormRow(minHeight = FormButtonRowHeight) {
                FormPushButton(tr("全部恢复默认"), { settings.putString(StatusColorSettings.STORAGE_KEY, "") })
            }
        }
    }
}

