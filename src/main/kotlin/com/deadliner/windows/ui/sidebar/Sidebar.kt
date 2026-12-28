package com.deadliner.windows.ui.sidebar

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.deadliner.windows.app.LocalClock
import com.deadliner.windows.app.Page
import com.deadliner.windows.app.SidebarGroup
import com.deadliner.windows.app.SyncStatus
import com.deadliner.windows.app.rememberMinuteTick
import com.deadliner.windows.core.CoreDates
import com.deadliner.windows.i18n.AppLanguage
import com.deadliner.windows.i18n.HourCycle
import com.deadliner.windows.i18n.Strings
import com.deadliner.windows.i18n.TimeFormats
import com.deadliner.windows.i18n.tr
import com.deadliner.windows.stores.ProfileStore
import com.deadliner.windows.stores.TaskItem
import com.deadliner.windows.theme.DeadlinerPalette
import com.deadliner.windows.theme.DeadlinerType
import com.deadliner.windows.theme.LocalControlAccent
import com.deadliner.windows.theme.LocalPalette
import com.deadliner.windows.theme.opacity
import com.deadliner.windows.theme.weight
import com.deadliner.windows.ui.components.HelpTooltip
import com.deadliner.windows.ui.components.IconTile
import com.deadliner.windows.ui.components.ProfileAvatar
import com.deadliner.windows.ui.components.SymbolIcon
import com.deadliner.windows.ui.components.focusVisual
import com.deadliner.windows.ui.icons.AppIcons
import com.deadliner.domain.task.Task
import com.deadliner.domain.task.TaskState
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import java.time.Instant
import java.time.ZoneId
import java.time.ZonedDateTime

/**
 * 侧栏（01 §2.4，Mac `Sidebar`）：头部个人资料，三组页面（第二组有组标题「记录」），底部同步状态。
 * 尺寸按参考图 `sidebar-*`（240×560）实测：头部占 56，首行顶在 77，行高 32，组间 13，带标题的组间 32。
 * Windows（01 §2.4 末段）：选中行用 Windows 11 导航视图的圆角底色 + 左侧强调色指示条，角标为右侧灰色圆角数字胶囊，
 * 侧栏底色由应用自绘（A18，不用 Mica / Acrylic）。
 *
 * @param nickname 为 null 时不显示头部。
 * @param syncStatus 为 null 时不显示底栏。
 * @param onSyncNow 为 null 时不显示「立即同步」按钮。
 * @param avatar 头像图片（`ProfileStore.avatar`）；为 null 时画昵称首字。
 */
@Composable
fun Sidebar(
    page: Page,
    onSelect: (Page) -> Unit,
    nickname: String?,
    onEditProfile: () -> Unit,
    badge: (Page) -> Int,
    syncStatus: SyncStatus?,
    onSyncNow: (() -> Unit)?,
    modifier: Modifier = Modifier,
    avatar: ImageBitmap? = null,
) {
    val t = LocalPalette.current
    val now = rememberMinuteTick()
    Column(modifier.fillMaxSize().background(SidebarMetrics.background(t.isDark))) {
        if (nickname != null) ProfileHeader(nickname, avatar, now, onEditProfile)
        Column(
            Modifier
                .weight(1f)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(top = if (nickname != null) SidebarMetrics.listTopBelowHeader else SidebarMetrics.listTop),
        ) {
            SidebarGroup.all.forEachIndexed { index, group ->
                if (index > 0) Spacer(Modifier.height(SidebarMetrics.groupSpacing))
                group.title?.let { SectionHeader(it) }
                group.pages.forEach { p ->
                    SidebarRow(p, selected = p == page, badge = badge(p), onClick = { onSelect(p) })
                }
            }
        }
        if (syncStatus != null) SyncFooter(syncStatus, onOpenSettings = { onSelect(Page.SETTINGS) }, onSyncNow = onSyncNow)
    }
}

/** 测试用的节点标记。 */
object SidebarTags {
    const val PROFILE = "sidebar.profile"
    const val SYNC_STATUS = "sidebar.syncStatus"
    const val SIDEBAR = "sidebar"
    const val DIVIDER = "sidebar.divider"
}

/** 侧栏的实测尺寸与颜色（参考图 sidebar-*；design-tokens.json 里没有这几项）。 */
object SidebarMetrics {
    val listTopBelowHeader = 21.dp
    val listTop = 10.dp
    val rowHeight = 32.dp
    val rowInset = 10.dp
    val rowLeading = 9.dp
    val iconTextSpacing = 7.dp
    val groupSpacing = 13.dp
    val sectionHeaderHeight = 19.dp

    /** 离屏参考图里的侧栏底色：浅色 #F0F0F0、深色 #282828。 */
    fun background(isDark: Boolean): Color = if (isDark) Color(0xFF282828) else Color(0xFFF0F0F0)

    /** Windows 11 导航视图的选中底色与悬停底色（主文字色的低透明度）。 */
    fun selectedFill(t: DeadlinerPalette): Color = t.onSurface.copy(alpha = if (t.isDark) 0.10f else 0.07f)
    fun hoverFill(t: DeadlinerPalette): Color = t.onSurface.copy(alpha = if (t.isDark) 0.06f else 0.04f)
}

@Composable
private fun SectionHeader(title: String) {
    val t = LocalPalette.current
    Box(Modifier.fillMaxWidth().height(SidebarMetrics.sectionHeaderHeight).padding(start = 14.dp, top = 2.dp)) {
        Text(
            title,
            style = DeadlinerType.subheadline.weight(FontWeight.SemiBold),
            color = t.semantic.tertiaryLabelColor,
            maxLines = 1,
        )
    }
}

@Composable
private fun SidebarRow(page: Page, selected: Boolean, badge: Int, onClick: () -> Unit) {
    val t = LocalPalette.current
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val shape = RoundedCornerShape(5.dp)
    Box(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = SidebarMetrics.rowInset)
            .height(SidebarMetrics.rowHeight)
            .clip(shape)
            .background(
                when {
                    selected -> SidebarMetrics.selectedFill(t)
                    hovered -> SidebarMetrics.hoverFill(t)
                    else -> Color.Transparent
                },
            )
            .hoverable(interaction)
            .selectable(selected = selected, interactionSource = interaction, indication = null, role = Role.Tab, onClick = onClick),
    ) {
        if (selected) {
            Box(
                Modifier
                    .align(Alignment.CenterStart)
                    .size(width = 3.dp, height = 16.dp)
                    .background(LocalControlAccent.current, RoundedCornerShape(1.5.dp)),
            )
        }
        Row(
            Modifier.fillMaxSize().padding(start = SidebarMetrics.rowLeading, end = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconTile(page.icon, page.tint(t))
            Spacer(Modifier.width(SidebarMetrics.iconTextSpacing))
            Text(
                page.title,
                style = DeadlinerType.body,
                color = t.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            if (badge > 0) BadgePill(badge)
        }
    }
}

/** 角标：右侧灰色圆角数字胶囊（01 §2.4 Windows 对应做法）。 */
@Composable
private fun BadgePill(count: Int) {
    val t = LocalPalette.current
    Box(
        Modifier
            .defaultMinSize(minWidth = 18.dp)
            .height(16.dp)
            .background(t.onSurface.copy(alpha = 0.08f), CircleShape)
            .padding(horizontal = 5.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            count.toString(),
            style = DeadlinerType.subheadline.weight(FontWeight.SemiBold).copy(fontFeatureSettings = "tnum"),
            color = t.onSurfaceVariant,
            maxLines = 1,
        )
    }
}

@Composable
private fun ProfileHeader(nickname: String, avatar: ImageBitmap?, now: ZonedDateTime, onEdit: () -> Unit) {
    val t = LocalPalette.current
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    // Mac：外层 padding（水平 10、上 4、下 2）也在按钮里，整块可点、可悬停（contentShape(Rectangle)）。
    HelpTooltip(tr("编辑个人资料"), Modifier.fillMaxWidth()) {
        Box(
            Modifier
                .testTag(SidebarTags.PROFILE)
                .fillMaxWidth()
                .hoverable(interaction)
                .clickable(interactionSource = interaction, indication = null, onClick = onEdit)
                .padding(start = 10.dp, end = 10.dp, top = 4.dp, bottom = 2.dp),
        ) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    // Mac `t.onSurface.opacity(hovering ? 0.08 : 0.04)`（App/Sidebar.swift:104）：乘在 onSurface 的 0.85 上。
                    .background(t.onSurface.opacity(if (hovered) 0.08f else 0.04f))
                    .padding(horizontal = 10.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                // Mac：Circle().strokeBorder(primary × 0.35, lineWidth 1.5).padding(-2.5)：向外扩 2.5 的描边圈，不占布局。
                ProfileAvatar(nickname, 34.dp, Modifier.outsetRing(t.primary.copy(alpha = 0.35f), outset = 2.5.dp, width = 1.5.dp), image = avatar)
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                    Text(
                        ProfileStore.displayName(nickname),
                        style = DeadlinerType.callout.weight(FontWeight.SemiBold),
                        color = t.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        tr("%@ · %@", SidebarLogic.greeting(now.hour), SidebarLogic.monthDayWeekday(now)),
                        style = DeadlinerType.caption,
                        color = t.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                // Mac 的 Spacer(minLength: 0) 两侧各有 10 的间距。
                Spacer(Modifier.width(0.dp))
                SymbolIcon(AppIcons.edit, 10f, t.onSurfaceVariant, Modifier.alpha(if (hovered) 1f else 0f))
            }
        }
    }
}

@Composable
private fun SyncFooter(status: SyncStatus, onOpenSettings: () -> Unit, onSyncNow: (() -> Unit)?) {
    val t = LocalPalette.current
    val look = SidebarLogic.footer(status, t, LocalClock.current.zone)
    Row(Modifier.fillMaxWidth().padding(8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        HelpTooltip(tr("打开同步设置"), Modifier.weight(1f)) {
            Row(
                Modifier
                    .testTag(SidebarTags.SYNC_STATUS)
                    .fillMaxWidth()
                    .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onOpenSettings)
                    .padding(start = 12.dp, top = 8.dp, bottom = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(Modifier.width(20.dp)) { SymbolIcon(look.icon, 12f, look.tint) }
                Spacer(Modifier.width(6.dp))
                Text(look.text, style = DeadlinerType.callout, color = look.tint, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        if (onSyncNow != null && status != SyncStatus.Disabled && status != SyncStatus.AwaitingConfirmation) {
            val enabled = !status.isBusy
            // Mac `.buttonStyle(.borderless)` 的图标按钮（App/Sidebar.swift:152-162）：没有悬停、按下底色，按下时图标变淡
            // （同 TaskEditorSheet 的 SubtaskIconButton）；键盘焦点照 Windows 画焦点框。
            val source = remember { MutableInteractionSource() }
            val focused by source.collectIsFocusedAsState()
            val pressed by source.collectIsPressedAsState()
            // Mac：右内边距 6 属于按钮本身（HStack spacing 4 之外不再多一个间距）。
            HelpTooltip(tr("立即同步（⌘R）"), Modifier.padding(end = 6.dp)) {
                Box(
                    Modifier
                        .size(28.dp)
                        .focusVisual(focused, t.onSurface)
                        .clickable(source, indication = null, enabled = enabled, role = Role.Button, onClick = onSyncNow)
                        .semantics { contentDescription = tr("立即同步") },
                    contentAlignment = Alignment.Center,
                ) {
                    val tint = t.onSurfaceVariant
                    val shown = if (!enabled) tint.copy(alpha = tint.alpha * 0.4f) else if (pressed) tint.copy(alpha = tint.alpha * 0.7f) else tint
                    SymbolIcon(AppIcons.syncNow, 12f, shown)
                }
            }
        }
    }
}

/** 侧栏里与界面无关的计算，单独放出来便于测试。 */
object SidebarLogic {
    /** 按小时的问候（与 Android 首页问候的时间段一致）。 */
    fun greeting(hour: Int): String = when (hour) {
        in 5..8 -> tr("早上好")
        in 9..11 -> tr("上午好")
        in 12..13 -> tr("中午好")
        in 14..17 -> tr("下午好")
        in 18..22 -> tr("晚上好")
        else -> tr("夜深了，早点休息")
    }

    /** 「12月8日 周二」/「Tue, Dec 8」（design-tokens dateFormats.monthDayWeekday）。 */
    fun monthDayWeekday(date: ZonedDateTime, language: AppLanguage = Strings.language): String {
        val pattern = if (language.isEnglish) "EEE, MMM d" else "M月d日 EEE"
        return TimeFormats.formatter(pattern, language).format(date)
    }

    /**
     * 「已同步」后面的时间：Mac `date.formatted(date: .omitted, time: .shortened)`（`App/Sidebar.swift:135`），随系统 12/24 小时制：
     * 中文 9:00 / 上午9:00，英文 9:00 AM / 09:00（[TimeFormats.shortTimePattern]）。
     */
    fun shortTime(
        instant: Instant,
        zone: ZoneId,
        language: AppLanguage = Strings.language,
        cycle: HourCycle = TimeFormats.hourCycle(language),
    ): String = TimeFormats.shortTime(instant.atZone(zone), language, cycle)

    /** 进行中、截止时间不晚于今天结束的任务数（含已逾期）。 */
    fun dueTaskCount(tasks: List<Task>, now: ZonedDateTime): Int {
        val endOfToday = now.toLocalDate().plusDays(1).atStartOfDay(now.zone)
        return tasks.count { task ->
            task.state == TaskState.ACTIVE && CoreDates.parseLocal(task.dueAt, now.zone)?.isBefore(endOfToday) == true
        }
    }

    /**
     * 侧栏「任务」角标（Mac `App/Sidebar.swift:56,63-69`）：与 Mac 同样用主列表的任务（`TaskListStore.tasks`），
     * 数进行中、截止时间早于今天结束的（含已逾期）。只看进行中，所以与按 Core 原始列表数的结果相同。
     */
    @JvmName("dueTaskItemCount")
    fun dueTaskCount(tasks: List<TaskItem>, now: ZonedDateTime): Int {
        val endOfToday = now.toLocalDate().plusDays(1).atStartOfDay(now.zone).toInstant()
        return tasks.count { task -> task.state == TaskState.ACTIVE && task.dueAt?.isBefore(endOfToday) == true }
    }

    class FooterLook(val icon: ImageVector, val text: String, val tint: Color)

    fun footer(status: SyncStatus, t: DeadlinerPalette, zone: ZoneId = ZoneId.systemDefault()): FooterLook = when (status) {
        SyncStatus.Disabled -> FooterLook(AppIcons.syncDisabled, tr("未启用同步"), t.onSurfaceVariant)
        SyncStatus.BackingUp -> FooterLook(AppIcons.syncBackingUp, tr("正在备份云端…"), t.primary)
        SyncStatus.AwaitingConfirmation -> FooterLook(AppIcons.syncAwaiting, tr("等待确认"), Color(0xFFF59E0B))
        SyncStatus.Idle -> FooterLook(AppIcons.syncIdle, tr("等待同步"), t.onSurfaceVariant)
        SyncStatus.Syncing -> FooterLook(AppIcons.syncing, tr("正在同步…"), t.primary)
        is SyncStatus.Succeeded -> FooterLook(AppIcons.syncSucceeded, tr("已同步 %@", shortTime(status.at, zone)), Color(0xFF10B981))
        is SyncStatus.Failed -> FooterLook(AppIcons.syncFailed, tr("同步失败"), t.error)
    }
}

/** 在组件外面画一圈描边（向外扩 [outset]，描边整体落在扩出的圈内），不改变组件尺寸。 */
private fun Modifier.outsetRing(color: Color, outset: Dp, width: Dp): Modifier = drawWithContent {
    drawContent()
    val stroke = width.toPx()
    drawCircle(color, radius = size.minDimension / 2 + outset.toPx() - stroke / 2, style = Stroke(stroke))
}
