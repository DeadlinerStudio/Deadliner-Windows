package com.deadliner.windows.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.unit.dp
import com.deadliner.windows.ReferenceShots
import com.deadliner.windows.app.PageHeader
import com.deadliner.windows.app.PageScaffold
import com.deadliner.windows.i18n.Strings
import com.deadliner.windows.i18n.tr
import com.deadliner.windows.stores.CategoryItem
import com.deadliner.windows.theme.DeadlinerType
import com.deadliner.windows.theme.GlowStyle
import com.deadliner.windows.theme.LocalPalette
import com.deadliner.windows.ui.components.AccentButton
import com.deadliner.windows.ui.components.BorderlessButton
import com.deadliner.windows.ui.components.CategoryChip
import com.deadliner.windows.ui.components.CategoryCircle
import com.deadliner.windows.ui.components.CategoryIcons
import com.deadliner.windows.ui.components.CommandBarButton
import com.deadliner.windows.ui.components.CommandBarSeparator
import com.deadliner.windows.ui.components.ConfirmDialog
import com.deadliner.windows.ui.components.CountPill
import com.deadliner.windows.ui.components.DeadlinerMenuPanel
import com.deadliner.windows.ui.components.DeadlinerSheet
import com.deadliner.windows.ui.components.DeadlinerTextField
import com.deadliner.windows.ui.components.DestructiveButton
import com.deadliner.windows.ui.components.DialogButton
import com.deadliner.windows.ui.components.DialogButtonMinWidth
import com.deadliner.windows.ui.components.DialogButtonRole
import com.deadliner.windows.ui.components.FormDivider
import com.deadliner.windows.ui.components.FormGroup
import com.deadliner.windows.ui.components.FormLabeledRow
import com.deadliner.windows.ui.components.FormLink
import com.deadliner.windows.ui.components.FormMetrics
import com.deadliner.windows.ui.components.FormRow
import com.deadliner.windows.ui.components.GroupedForm
import com.deadliner.windows.ui.components.MenuButton
import com.deadliner.windows.ui.components.MenuEntry
import com.deadliner.windows.ui.components.MenuLevelState
import com.deadliner.windows.ui.components.ModalLayer
import com.deadliner.windows.ui.components.SearchField
import com.deadliner.windows.ui.components.Segment
import com.deadliner.windows.ui.components.SegmentedControl
import com.deadliner.windows.ui.components.SheetHeaderButton
import com.deadliner.windows.ui.components.SheetHostState
import com.deadliner.windows.ui.components.TextFieldLook
import com.deadliner.windows.ui.components.ToggleSwitch
import com.deadliner.windows.ui.components.TopAtmosphere
import io.github.composefluent.icons.Icons
import io.github.composefluent.icons.regular.Add
import io.github.composefluent.icons.regular.ArrowSort
import io.github.composefluent.icons.regular.CheckmarkCircle
import io.github.composefluent.icons.regular.Delete
import io.github.composefluent.icons.regular.Edit
import io.github.composefluent.icons.regular.Filter
import io.github.composefluent.icons.regular.Flash
import io.github.composefluent.icons.regular.Grid
import io.github.composefluent.icons.regular.MoreHorizontal
import io.github.composefluent.icons.regular.RowTriple
import io.github.composefluent.icons.regular.ColumnTriple
import io.github.composefluent.icons.regular.Sparkle
import io.github.composefluent.icons.regular.Star
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * 公共组件总览（框架自检图 `frame-components-{light,dark}`，中英各一套）：头部条 + 氛围光、按钮与控件、
 * 菜单（内联画出展开状态）、分类标签与图标、氛围光三种风格、窗口内 sheet（分组表单）与确认框。
 */
class ComponentGalleryTest {
    @Test
    fun rendersComponentGallery() {
        val files = ReferenceShots.renderAll("frame-components", GALLERY_WIDTH, GALLERY_HEIGHT) { Gallery() }
        assertEquals(4, files.size)
    }

    private companion object {
        const val GALLERY_WIDTH = 1280
        const val GALLERY_HEIGHT = 1360
    }
}

/** 示例数据（分类名、任务标题是数据，不走文案表）。 */
private object Samples {
    private val en get() = Strings.language.isEnglish
    val categories: List<CategoryItem>
        get() = listOf(
            CategoryItem("c1", if (en) "Work" else "工作", "briefcase", "#3B82F6", 0),
            CategoryItem("c2", if (en) "Study" else "学习", "education", "#8B5CF6", 1),
            CategoryItem("c3", if (en) "Health" else "健康", "health", "#EF4444", 2),
            CategoryItem("c4", if (en) "A very long category name" else "一个名字特别长的分类名称示例", "travel", "#10B981", 3),
            CategoryItem("c5", if (en) "Broken color" else "颜色无效", "unknown_key", "not-a-color", 4),
        )
    val taskTitle get() = if (en) "Write weekly report" else "写周报"
    val searchText get() = if (en) "report" else "周报"
}

@Composable
private fun Gallery() {
    val t = LocalPalette.current
    Column(
        Modifier.fillMaxSize().background(t.pageBg).padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(20.dp),
    ) {
        HeaderDemo()
        ControlsDemo()
        MenusDemo()
        ChipsDemo()
        AtmosphereDemo()
        ModalsDemo()
    }
}

@Composable
private fun Framed(width: Int? = null, height: Int, content: @Composable () -> Unit) {
    val t = LocalPalette.current
    val size = if (width != null) Modifier.size(width.dp, height.dp) else Modifier.fillMaxWidth().height(height.dp)
    Box(size.clipToBounds().background(t.pageBg)) { content() }
}

@Composable
private fun HeaderDemo() {
    val t = LocalPalette.current
    Framed(height = 150) {
        PageScaffold(
            header = {
                PageHeader(tr("任务"), tr("%lld 个任务", 8)) {
                    SegmentedControl(
                        listOf(
                            Segment("single", icon = Icons.Regular.RowTriple, tooltip = tr("单列")),
                            Segment("double", icon = Icons.Regular.Grid, tooltip = tr("双列")),
                            Segment("triple", icon = Icons.Regular.ColumnTriple, tooltip = tr("三列")),
                        ),
                        selected = "single",
                        onSelect = {},
                    )
                    MenuButton(Icons.Regular.Filter, tr("筛选"), entries = { emptyList() })
                    CommandBarButton(Icons.Regular.CheckmarkCircle, tr("选择"), onClick = {})
                    MenuButton(Icons.Regular.ArrowSort, tr("排序"), entries = { emptyList() })
                    Row {
                        CommandBarButton(Icons.Regular.Sparkle, tr("和 Lifi AI 对话（⌘L）"), onClick = {})
                        CommandBarButton(Icons.Regular.Flash, tr("快速添加"), onClick = {})
                        CommandBarButton(Icons.Regular.Add, tr("新建任务"), onClick = {})
                    }
                    SearchField("", {}, tr("搜索任务"), Modifier.width(240.dp))
                }
            },
            atmosphereTone = t.primary,
        ) {
            Text(tr("任务"), style = DeadlinerType.title3, color = t.onSurfaceVariant, modifier = Modifier.padding(20.dp))
        }
    }
}

@Composable
private fun ControlsDemo() {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            AccentButton(tr("保存"), {}, minWidth = DialogButtonMinWidth)
            StandardButtonDemo()
            DestructiveButton(tr("删除"), {}, icon = Icons.Regular.Delete)
            DestructiveButton(tr("删除"), {}, filled = true)
            BorderlessButton(tr("撤销"), {})
            AccentButton(tr("保存"), {}, enabled = false)
            CommandBarSeparator()
            CommandBarButton(Icons.Regular.Star, tr("标星"), onClick = {}, toggled = true)
            CommandBarButton(Icons.Regular.Edit, tr("编辑"), onClick = {}, label = tr("编辑"))
            CommandBarButton(Icons.Regular.MoreHorizontal, tr("更多操作"), onClick = {}, showChevron = true)
            CommandBarButton(Icons.Regular.Edit, tr("编辑"), onClick = {}, enabled = false)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            ToggleSwitch(true, {})
            ToggleSwitch(false, {})
            ToggleSwitch(true, {}, enabled = false)
            SegmentedControl(
                listOf(Segment(1, tr("单列")), Segment(2, tr("双列")), Segment(3, tr("三列"))),
                selected = 2,
                onSelect = {},
            )
            DeadlinerTextField("", {}, Modifier.width(180.dp), placeholder = tr("标题"))
            DeadlinerTextField(Samples.taskTitle, {}, Modifier.width(180.dp))
            SearchField(Samples.searchText, {}, tr("搜索任务"), Modifier.width(200.dp))
        }
    }
}

@Composable
private fun StandardButtonDemo() = com.deadliner.windows.ui.components.StandardButton(tr("取消"), {}, minWidth = DialogButtonMinWidth)

@Composable
private fun MenusDemo() {
    val categories = Samples.categories.take(3)
    val filter = buildList {
        add(MenuEntry.Toggle(tr("只看星标"), checked = true, icon = Icons.Regular.Star) {})
        add(MenuEntry.Divider)
        add(MenuEntry.Header(tr("分类")))
        add(MenuEntry.Radio(tr("全部分类"), selected = false) {})
        categories.forEach { add(MenuEntry.Radio(it.name, selected = it.id == "c1") {}) }
        add(MenuEntry.Radio(tr("未分类"), selected = false) {})
        add(MenuEntry.Divider)
        add(MenuEntry.Action(tr("新建分类…")) {})
        add(MenuEntry.Action(tr("分类详情…"), enabled = false) {})
    }
    val sortEntries = listOf(
        MenuEntry.Radio(tr("截止时间"), selected = true) {},
        MenuEntry.Radio(tr("创建时间"), selected = false) {},
        MenuEntry.Radio(tr("标题"), selected = false) {},
    )
    val postpone = listOf(MenuEntry.Action(tr("1 小时")) {})
    val more = listOf(
        MenuEntry.Action(tr("编辑"), icon = Icons.Regular.Edit, shortcut = "Ctrl+E") {},
        MenuEntry.Action(tr("标星"), icon = Icons.Regular.Star) {},
        MenuEntry.Submenu(tr("延期"), postpone),
        MenuEntry.Action(tr("复制分享链接"), shortcut = "Ctrl+Shift+C") {},
        MenuEntry.Divider,
        MenuEntry.Action(tr("删除"), icon = Icons.Regular.Delete, destructive = true) {},
    )
    Row(horizontalArrangement = Arrangement.spacedBy(24.dp), verticalAlignment = Alignment.Top) {
        DeadlinerMenuPanel(filter, {}, state = MenuLevelState(filter, highlighted = 4))
        DeadlinerMenuPanel(sortEntries, {}, state = MenuLevelState(sortEntries, highlighted = -1))
        Row(verticalAlignment = Alignment.Top) {
            DeadlinerMenuPanel(more, {}, state = MenuLevelState(more, highlighted = 2))
            Box(Modifier.padding(top = 60.dp)) {
                DeadlinerMenuPanel(postpone, {}, state = MenuLevelState(postpone, highlighted = 0))
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ChipsDemo() {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Samples.categories.forEach { CategoryChip(it) }
            CountPill("2/5")
            CountPill("12")
            CategoryCircle(null)
            Samples.categories.forEach { CategoryCircle(it) }
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            val colors = listOf("#3B82F6", "#8B5CF6", "#EF4444", "#10B981", "#F59E0B", "#EC4899")
            CategoryIcons.keys.forEachIndexed { index, key ->
                CategoryCircle(CategoryIcons.icon(key), com.deadliner.windows.ui.components.categoryColor(colors[index % colors.size], LocalPalette.current.primary))
            }
        }
    }
}

@Composable
private fun AtmosphereDemo() {
    val t = LocalPalette.current
    Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        for (style in GlowStyle.entries) {
            Framed(width = 400, height = 120) {
                TopAtmosphere(t.system.orange, height = 120.dp, style = style)
                Text(style.displayName, style = DeadlinerType.callout, color = t.onSurfaceVariant, modifier = Modifier.padding(12.dp))
            }
        }
    }
}

@Composable
private fun ModalsDemo() {
    Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        Framed(width = 700, height = 480) {
            ModalLayer(SheetHostState()) {
                ModalBackdrop()
                SheetDemo()
            }
        }
        Framed(width = 516, height = 480) {
            ModalLayer(SheetHostState()) {
                ModalBackdrop()
                ConfirmDialog(
                    title = tr("确定要删除「%@」吗？", Samples.taskTitle),
                    message = tr("启用同步后，删除也会同步到手机。"),
                    buttons = listOf(
                        DialogButton(tr("删除"), DialogButtonRole.DESTRUCTIVE),
                        DialogButton(tr("取消"), DialogButtonRole.CANCEL),
                    ),
                    onDismissRequest = {},
                )
            }
        }
    }
}

@Composable
private fun ModalBackdrop() {
    val t = LocalPalette.current
    Column(Modifier.fillMaxSize().padding(20.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(tr("任务"), style = DeadlinerType.headline, color = t.onSurface)
        repeat(6) { Text(Samples.taskTitle, style = DeadlinerType.body, color = t.onSurface) }
    }
}

@Composable
private fun SheetDemo() {
    val category = Samples.categories.first()
    DeadlinerSheet(
        title = tr("编辑任务"),
        onDismissRequest = {},
        width = 520.dp,
        height = 440.dp,
        onPrimary = {},
        headerActions = {
            SheetHeaderButton(Icons.Regular.Star, tr("标星"), {}, toggled = false)
            SheetHeaderButton(Icons.Regular.Delete, tr("删除"), {})
        },
        footer = {
            com.deadliner.windows.ui.components.StandardButton(tr("取消"), {}, minWidth = DialogButtonMinWidth)
            AccentButton(tr("保存"), {}, minWidth = DialogButtonMinWidth)
        },
    ) {
        GroupedForm(Modifier.weight(1f)) {
            FormGroup {
                FormRow(minHeight = FormMetrics.titleRowHeight) {
                    DeadlinerTextField(Samples.taskTitle, {}, Modifier.weight(1f), look = TextFieldLook.PLAIN, placeholder = tr("标题"))
                }
                FormDivider()
                FormLabeledRow(tr("开始时间")) {
                    Text("2026/12/08 21:30", style = DeadlinerType.body, color = LocalPalette.current.onSurfaceVariant)
                }
                FormDivider()
                FormLabeledRow(tr("标星")) { ToggleSwitch(true, {}) }
            }
            FormGroup(header = tr("分类"), headerAccessory = { FormLink(tr("管理分类…"), {}) }) {
                FormRow(minHeight = FormMetrics.chipRowHeight) { CategoryChip(category) }
            }
            FormGroup(header = tr("备注"), footer = tr("启用同步后，删除也会同步到手机。")) {
                FormRow(minHeight = FormMetrics.notesRowHeight) {
                    DeadlinerTextField("", {}, Modifier.weight(1f), look = TextFieldLook.PLAIN, placeholder = tr("备注"), singleLine = false, minLines = 3)
                }
            }
        }
    }
}
