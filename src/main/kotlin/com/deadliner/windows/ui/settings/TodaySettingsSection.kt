package com.deadliner.windows.ui.settings

import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.deadliner.windows.core.SettingsStore
import com.deadliner.windows.i18n.tr
import com.deadliner.windows.theme.DeadlinerType
import com.deadliner.windows.theme.LocalPalette
import com.deadliner.windows.theme.withLineHeight
import com.deadliner.windows.today.TodaySettings
import com.deadliner.windows.today.TodayStyle
import com.deadliner.windows.ui.components.FormDivider
import com.deadliner.windows.ui.components.FormGroup
import com.deadliner.windows.ui.components.FormLabeledRow
import com.deadliner.windows.ui.components.FormRow
import com.deadliner.windows.ui.components.Segment
import com.deadliner.windows.ui.components.SegmentedControl

/**
 * 「设置 → 今天」的分组（Mac `SettingsView.todaySection`，SettingsView.swift:530-546），挂在 [SettingsDetail] 里。
 *
 * - 分组标题「「今天」页」。
 * - 行 1「页面样式」：分段选择 简洁 | 标准 | 完整（Mac `.pickerStyle(.segmented)`，Windows 用 Win11 的 [SegmentedControl]），
 *   选择后立即 [TodaySettings.setStyle]。几何照参考图 `settings-today-*`（习惯编辑器的「周期」行同样）：行高 40，24 高的
 *   分段控件上 6、下 10，标签与控件的中线在行顶下方 18（底部多留 4，其余 36 里居中）。
 * - 行 2：当前样式的说明 [TodayStyle.detail]（caption、次要文字色、可换行；Mac `.fixedSize(horizontal: false, vertical: true)`）。
 *   参考图实测一行时行高 36、文字竖直居中。完整样式是否提到 Lifi 看 [lifiAvailable]（Mac `LifiAvailability.isAvailable`）。
 * - 脚注：Mac 原文「日程读取系统日历中今天的事件，…只影响这台 Mac。」的 key；Windows 平台覆盖为「只影响这台电脑。」（A8=b，gaps §1.2）。
 *
 * 选中段照 Mac 的绑定读原始值（`@AppStorage` 默认 `classic`，SettingsView.swift:108）：存了不认识的值时 Mac 的分段一段都不选，
 * 说明按简洁（`TodayStyle(rawValue:) ?? .classic`，:536），这里一样。`settings.revision` 驱动重组，别处改了样式时跟着变。
 */
@Composable
fun TodaySettingsSection(settings: SettingsStore, lifiAvailable: Boolean, modifier: Modifier = Modifier) {
    val t = LocalPalette.current
    val revision by settings.revision.collectAsState()
    val raw = remember(revision) { settings.string(TodaySettings.STYLE_KEY) ?: TodayStyle.DEFAULT.rawValue }
    val selected = TodayStyle.entries.firstOrNull { it.rawValue == raw }
    val style = TodayStyle.fromStorage(raw)
    FormGroup(
        modifier,
        header = tr("「今天」页"),
        footer = tr("日程读取系统日历中今天的事件，第一次使用时需要允许读取日历；在「从日历导入」中取消勾选的日历不会显示。只影响这台 Mac。"),
    ) {
        val label = tr("页面样式")
        FormLabeledRow(
            label,
            Modifier.padding(bottom = SettingsRowMetrics.segmentedRowBottomExtra),
            minHeight = SettingsRowMetrics.segmentedRowHeight - SettingsRowMetrics.segmentedRowBottomExtra,
        ) {
            SegmentedControl(
                segments = TodayStyle.entries.map { Segment<TodayStyle?>(it, label = it.title) },
                selected = selected,
                onSelect = { picked -> picked?.let { TodaySettings.setStyle(settings, it) } },
                height = 24.dp,
                modifier = Modifier.testTag(SettingsGroupTags.TODAY_STYLE).semantics { contentDescription = label },
            )
        }
        FormDivider()
        FormRow {
            Text(
                style.detail(lifiAvailable),
                style = DeadlinerType.caption.withLineHeight(DeadlinerType.captionLineHeight),
                color = t.onSurfaceVariant,
                modifier = Modifier.padding(vertical = SettingsRowMetrics.textRowPadding).testTag(SettingsGroupTags.TODAY_DETAIL),
            )
        }
    }
}

/** 设置分组的测试标签。 */
object SettingsGroupTags {
    const val TODAY_STYLE = "settings.today.style"
    const val TODAY_DETAIL = "settings.today.detail"
    const val BRIEF_TIME = "settings.brief.time"
}

/** 设置分组里的行高（参考图 `settings-today-*` / `settings-notifications-*` 实测，1pt = 1dp）。 */
internal object SettingsRowMetrics {
    /** 含分段控件的行（Mac 分段控件 24 高、上 6 下 10，这一行 40）。 */
    val segmentedRowHeight = 40.dp

    /** 分段控件行的内容中线在行顶下方 18（不是 20）：底部多留的高度。 */
    val segmentedRowBottomExtra = 4.dp

    /**
     * 多行说明文字的上下留白：一行 caption（13）时行高仍是最小行高 36（参考图实测），换行后每多一行加 13；
     * Mac 分组表单的文字行上下约 10（36 = 16 行高的正文 + 2 × 10）。
     */
    val textRowPadding = 10.dp
}
