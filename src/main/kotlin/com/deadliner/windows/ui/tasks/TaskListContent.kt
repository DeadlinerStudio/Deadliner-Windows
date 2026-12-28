package com.deadliner.windows.ui.tasks

import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.rememberScrollbarAdapter
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.min
import com.deadliner.windows.i18n.tr
import com.deadliner.windows.stores.CardSweep
import com.deadliner.windows.stores.CategoryItem
import com.deadliner.windows.stores.TaskItem
import com.deadliner.windows.theme.CardLayout
import com.deadliner.windows.theme.DeadlinerType
import com.deadliner.windows.theme.LocalPalette
import com.deadliner.windows.theme.Tokens
import com.deadliner.windows.ui.components.AccentButton
import com.deadliner.windows.ui.components.FormColors
import com.deadliner.windows.ui.components.LocalReduceMotion
import com.deadliner.windows.ui.components.opaqueEmoji
import com.deadliner.windows.ui.components.OverlayVerticalScrollbar
import com.deadliner.windows.ui.components.SwiftEaseInOut
import com.deadliner.windows.ui.components.SymbolIcon
import com.deadliner.windows.ui.components.rememberScrollbarActivity
import com.deadliner.windows.ui.components.revealsScrollbar
import io.github.composefluent.icons.Icons
import io.github.composefluent.icons.regular.Archive
import io.github.composefluent.icons.regular.TaskListLtr
import java.time.Instant

/**
 * 任务页主体（Mac `TaskListContent`，`Features/Tasks/TaskListView.swift:249-347`）：不依赖 Core，截图测试直接渲染。没有背景
 * （`tasks-*` 参考图是透明底）。自上而下：鼓励语、读取错误、卡片网格（或空状态）。
 *
 * - [motto] 为 null 时不显示（关闭了鼓励语或在多选中）；换句时 0.4 s 淡变，出现 / 消失本身无动画（勘误 10）。
 * - 网格：列数固定（单 / 双 / 三列），内容最宽 760 / 1320 / 1800、两侧至少 24 并居中，行列间距 10，上 16、下 100；
 *   切换排列不做动画（Mac 311），列数不随窗口宽度变（不出现横向滚动）。
 * - [searchText] 是未去空白的原文：空状态文案、归档提示按它判断（Mac 323、336，勘误 13）。
 * - [isLoading] 时列表为空也不显示空状态（每次刷新都会短暂为 true，勘误 8）。
 */
@Composable
fun TaskListContent(
    tasks: List<TaskItem>,
    categories: Map<String, CategoryItem>,
    isLoading: Boolean,
    errorMessage: String?,
    now: Instant,
    modifier: Modifier = Modifier,
    searchText: String = "",
    actionsFor: ((TaskItem) -> TaskCardActions)? = null,
    onSetupSync: (() -> Unit)? = null,
    layout: CardLayout = CardLayout.SINGLE,
    selection: Set<String>? = null,
    isFiltered: Boolean = false,
    archiveMatches: Int = 0,
    onShowArchive: (() -> Unit)? = null,
    sweep: CardSweep = CardSweep(),
    motto: String? = null,
) {
    val t = LocalPalette.current
    val reduce = LocalReduceMotion.current
    Column(modifier.fillMaxSize()) {
        if (!motto.isNullOrEmpty()) {
            Crossfade(motto, Modifier.testTag(TaskTags.MOTTO), animationSpec = tween(if (reduce) 0 else 400, easing = SwiftEaseInOut), label = "motto") { text ->
                // 行高固定为 Mac callout 的 15（SF 12 pt）：Windows 字体（尤其带 emoji 的句子）的行高更大，否则卡片会下移 1～2。
                Box(Modifier.padding(start = 32.dp, end = 32.dp, top = 8.dp).height(MottoLineHeight), contentAlignment = Alignment.CenterStart) {
                    // 句中的表情与 Mac 一样不透明，不随次要色变淡。
                    Text(
                        opaqueEmoji(text, t.onSurfaceVariant),
                        style = DeadlinerType.callout,
                        color = t.onSurfaceVariant,
                        maxLines = 1,
                        softWrap = false,
                        modifier = Modifier.wrapContentHeight(unbounded = true),
                    )
                }
            }
        }
        if (errorMessage != null) {
            Text(
                tr("读取任务失败：%@", errorMessage),
                style = DeadlinerType.callout,
                color = t.error,
                modifier = Modifier.padding(start = 32.dp, end = 32.dp, bottom = 8.dp),
            )
        }
        val hintVisible = searchText.isNotEmpty() && archiveMatches > 0 && onShowArchive != null
        if (tasks.isEmpty() && !isLoading) {
            Box(Modifier.fillMaxWidth().weight(1f)) {
                TasksEmptyState(searchText.isEmpty() && !isFiltered, onSetupSync)
                if (hintVisible) {
                    ArchiveHint(archiveMatches, onShowArchive, Modifier.align(Alignment.BottomCenter).padding(bottom = 60.dp))
                }
            }
        } else {
            CompositionLocalProvider(LocalCardSweep provides sweep) {
                val footer: (@Composable () -> Unit)? = if (hintVisible) {
                    { ArchiveHint(archiveMatches, onShowArchive) }
                } else {
                    null
                }
                TaskGrid(tasks, categories, now, layout, actionsFor, selection, Modifier.weight(1f), footer)
            }
        }
    }
}

/** 卡片网格（Mac 296-315）。[footer] 是紧跟网格的归档提示（Mac `safeAreaInset(.bottom)` + 上 14）。 */
@Composable
private fun TaskGrid(
    tasks: List<TaskItem>,
    categories: Map<String, CategoryItem>,
    now: Instant,
    layout: CardLayout,
    actionsFor: ((TaskItem) -> TaskCardActions)?,
    selection: Set<String>?,
    modifier: Modifier,
    footer: (@Composable () -> Unit)?,
) {
    val state = rememberLazyGridState()
    val spacing = Tokens.CardLayout.rowSpacing.dp
    val scrollbarActivity = rememberScrollbarActivity()
    BoxWithConstraints(modifier.fillMaxWidth().revealsScrollbar(scrollbarActivity)) {
        val content = min(maxWidth - 48.dp, layout.maxContentWidth.dp)
        val side = ((maxWidth - content) / 2).coerceAtLeast(0.dp)
        LazyVerticalGrid(
            columns = GridCells.Fixed(layout.columnCount),
            modifier = Modifier.testTag(TaskTags.GRID).fillMaxSize(),
            state = state,
            contentPadding = PaddingValues(start = side, end = side, top = 16.dp, bottom = 100.dp),
            horizontalArrangement = Arrangement.spacedBy(Tokens.CardLayout.columnSpacing.dp),
            verticalArrangement = Arrangement.spacedBy(spacing),
        ) {
            items(tasks, key = { it.id }) { task ->
                TaskCard(
                    task = task,
                    category = task.categoryId?.let(categories::get),
                    now = now,
                    actions = actionsFor?.invoke(task),
                    selected = selection?.let { task.id in it },
                )
            }
            if (footer != null) {
                item(key = "archiveHint", span = { GridItemSpan(maxLineSpan) }) {
                    // 行间距 10 已经算上，再补 4 得到 Mac 的 14。
                    Box(Modifier.fillMaxWidth().padding(top = 14.dp - spacing), contentAlignment = Alignment.TopCenter) { footer() }
                }
            }
        }
        // 叠在内容上、静止时不显示（Mac 叠加式滚动条；汇总 C13）。
        OverlayVerticalScrollbar(
            rememberScrollbarAdapter(state),
            Modifier.align(Alignment.CenterEnd).fillMaxHeight().padding(vertical = 2.dp, horizontal = 1.dp),
            scrollbarActivity,
        )
    }
}

/** 空状态（Mac 332-346）：清单图标 36 + 文字（callout），同步未启用且不是搜索 / 筛选的结果时再加「配置同步」。 */
@Composable
private fun TasksEmptyState(fresh: Boolean, onSetupSync: (() -> Unit)?) {
    val t = LocalPalette.current
    Column(
        Modifier.testTag(TaskTags.EMPTY).fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        SymbolIcon(Icons.Regular.TaskListLtr, 36f, t.onSurfaceVariant)
        Text(if (fresh) tr("暂无任务") else tr("没有找到匹配的任务"), style = DeadlinerType.callout, color = t.onSurfaceVariant, textAlign = TextAlign.Center)
        if (fresh && onSetupSync != null) {
            AccentButton(tr("配置同步"), onSetupSync, Modifier.padding(top = 6.dp))
        }
    }
}

/** 搜索时「归档中还有 N 个匹配的任务」（Mac 321-330，`.link` 按钮样式）：点按跳到归档页并带上同样的搜索词。 */
@Composable
private fun ArchiveHint(count: Int, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val t = LocalPalette.current
    val color = FormColors.of(t.isDark).link
    Row(
        modifier.clickable(remember { MutableInteractionSource() }, indication = null, role = Role.Button, onClick = onClick),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        SymbolIcon(Icons.Regular.Archive, 12f, color)
        Text(tr("归档中还有 %lld 个匹配的任务", count), style = DeadlinerType.callout, color = color, maxLines = 1)
    }
}

/** 鼓励语一行的高度（Mac callout 的行高）。 */
private val MottoLineHeight = 15.dp
