package com.deadliner.windows.ui.components

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.LocalScrollbarStyle
import androidx.compose.foundation.ScrollbarStyle
import androidx.compose.foundation.VerticalScrollbar
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.v2.ScrollbarAdapter
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.deadliner.windows.platform.WindowsNative
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge

// 滚动条（汇总 C13：叠在内容上、不占宽，对应 Windows 11 默认的细滚动条）。
//
// Mac 的叠加式滚动条静止时不显示（参考图 `tasks-*`、`readme-tasks-*`、`capture-*` 里都没有），只在滚动时出现、停下后淡出。
// Windows 11 的自动隐藏滚动条：滚动或指针在滚动区域里移动时出现一条细线，停下约 1 秒后淡出；指针移到滚动条上时展开变粗。
// 这里两者结合：静止时不画（离屏截图与 Mac 一致），出现、展开的手感照 Windows 11。
//
// Windows「设置 → 辅助功能 → 视觉效果 → 始终显示滚动条」打开时（[PlatformScrollbars.alwaysVisible]），对应 Mac「传统」样式的滚动条：
// 滚动条放在内容旁边、一直显示、展开宽度，页面预留 [scrollbarGutter] 的宽度（Mac `ScrollerGutter.width`，CardLayout.swift:58-62）。
// 03 号模块先只在「今天」页用（gaps G4）；其他页面仍是叠放，统一接入记给 02。

/** 滚动条的尺寸与颜色（Windows 专用，Mac 没有对应令牌）。 */
object DeadlinerScrollbar {
    /** 展开（指针在滚动条上、正在拖动）时的粗细，也是滚动条的命中宽度。 */
    val expandedThickness: Dp = 6.dp

    /** 平时（滚动中、指针在区域里移动）只画一条细线。 */
    val collapsedThickness: Dp = 2.dp

    /**
     * 「始终显示滚动条」时为滚动条预留的宽度（Mac 传统滚动条 `NSScroller.scrollerWidth(.regular, .legacy)` 是 17；
     * Windows 取 WinUI 展开滚动条的宽度 12）。Windows 专用值，Mac 没有对应令牌。
     */
    val gutterWidth: Dp = 12.dp

    /** 最后一次活动（滚动、指针移动）之后多久开始淡出。 */
    const val IDLE_MILLIS = 1000L

    /** 淡入、淡出、展开的时长（毫秒）。 */
    internal const val FADE_IN_MILLIS = 100
    internal const val FADE_OUT_MILLIS = 300
    internal const val EXPAND_MILLIS = 100

    /**
     * 主题里的 `LocalScrollbarStyle`（[com.deadliner.windows.theme.DeadlinerTheme] 提供）：浅色用黑、深色用白，
     * 悬停 / 拖动时加深到 WinUI `ControlStrongFillColorDefault`（浅 #72000000、深 #8BFFFFFF）。
     * Compose 自带的默认样式是 8 宽、黑 0.12 / 0.5，深色下几乎看不见。
     */
    fun style(isDark: Boolean): ScrollbarStyle = ScrollbarStyle(
        minimalHeight = 16.dp,
        thickness = expandedThickness,
        shape = ThumbShape(expandedThickness),
        hoverDurationMillis = 150,
        unhoverColor = if (isDark) Color.White.copy(alpha = 0.35f) else Color.Black.copy(alpha = 0.30f),
        hoverColor = if (isDark) Color(0x8BFFFFFF) else Color(0x72000000),
    )
}

/**
 * 系统的滚动条设置（汇总 C13、gaps G4）：Windows「始终显示滚动条」即注册表 `HKCU\Control Panel\Accessibility`
 * 的 `DynamicScrollbars` = 0（[WindowsNative.dynamicScrollbarsDisabled]）。Mac 开发机与读取失败时为 false（叠放）。
 *
 * [alwaysVisible] 是快照状态：第一次用到时读一次，之后每次应用回到前台（[com.deadliner.windows.app.AppModel.onActivated]）
 * 调 [refresh] 重读，变了界面随之重排。不监听 `WM_SETTINGCHANGE`（要挂窗口过程）。只在 EDT 上读写。
 */
object PlatformScrollbars {
    /** 「始终显示滚动条」：滚动条放在内容旁边、常显，页面预留 [DeadlinerScrollbar.gutterWidth]。测试里可以直接设。 */
    var alwaysVisible: Boolean by mutableStateOf(read())
        internal set

    /** 重读系统设置（回到前台时）。 */
    fun refresh() {
        val current = read()
        if (current != alwaysVisible) alwaysVisible = current
    }

    private fun read(): Boolean = WindowsNative.dynamicScrollbarsDisabled() == true
}

/**
 * 页面要为滚动条预留的宽度（Mac `ScrollerGutter.width`）：「始终显示滚动条」时为 [DeadlinerScrollbar.gutterWidth]，否则 0。
 * 用它的页面先从可用宽度里扣掉这一段，再把 [OverlayVerticalScrollbar]（`alwaysVisible = PlatformScrollbars.alwaysVisible`）
 * 放进这段空白里——内容超过一屏、滚动条出现时，页面不变窄也不左移。
 */
@Composable
fun scrollbarGutter(): Dp = if (PlatformScrollbars.alwaysVisible) DeadlinerScrollbar.gutterWidth else 0.dp

/**
 * 滚动区域里的指针活动：挂在同时包住内容和滚动条的容器上（[revealsScrollbar]），指针在里面移动时滚动条出现。
 * 用 [rememberScrollbarActivity] 创建，交给 [OverlayVerticalScrollbar]。
 */
@Stable
class ScrollbarActivity {
    internal val pings = MutableSharedFlow<Unit>(extraBufferCapacity = 1, onBufferOverflow = BufferOverflow.DROP_OLDEST)

    /** 记一次活动（只发信号，不改界面状态：指针移动很频繁，不触发重组）。 */
    fun ping() {
        pings.tryEmit(Unit)
    }
}

@Composable
fun rememberScrollbarActivity(): ScrollbarActivity = remember { ScrollbarActivity() }

/** 指针在这个容器里移动（含进入、滚轮）时让滚动条出现。只观察，不消费事件，不影响里面的点按和悬停。 */
fun Modifier.revealsScrollbar(activity: ScrollbarActivity): Modifier = pointerInput(activity) {
    awaitPointerEventScope {
        while (true) {
            val event = awaitPointerEvent(PointerEventPass.Initial)
            if (event.type == PointerEventType.Move || event.type == PointerEventType.Enter || event.type == PointerEventType.Scroll) {
                activity.ping()
            }
        }
    }
}

/**
 * 叠在内容右侧的竖向滚动条（取代 Compose 默认的常显灰条）：
 * - 静止时不显示；滚动（[adapter] 的偏移变化）或 [activity] 有指针活动时淡入，[DeadlinerScrollbar.IDLE_MILLIS] 内没有新活动就淡出；
 *   指针停在滚动条上或正在拖动时一直显示。
 * - 平时是贴右的 2 宽细线，指针移到滚动条上 / 拖动时展开为 6 宽、颜色加深（Windows 11 的折叠 / 展开）。
 * - 内容不超出时不画滑块（Compose 自带）。颜色、圆角取 `LocalScrollbarStyle`（主题提供）。
 * 减少动态效果时出现、消失、展开都不做动画。
 *
 * [alwaysVisible] 为 true（「始终显示滚动条」，见 [PlatformScrollbars]）时一直显示、一直是展开的宽度；调用方要把它放在
 * 预留的 [scrollbarGutter] 里，不要叠在内容上。默认 false，现有页面的行为与截图不变。
 */
@Composable
fun OverlayVerticalScrollbar(
    adapter: ScrollbarAdapter,
    modifier: Modifier = Modifier,
    activity: ScrollbarActivity? = null,
    alwaysVisible: Boolean = false,
) {
    val reduce = LocalReduceMotion.current
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val dragged by interaction.collectIsDraggedAsState()
    val holding = hovered || dragged || alwaysVisible
    var revealed by remember { mutableStateOf(false) }
    LaunchedEffect(adapter, activity) {
        // 第一次的偏移是初始值，不算滚动（否则刚出现就闪一下）。
        val scrolls = snapshotFlow { adapter.scrollOffset }.drop(1).map { }
        merge(scrolls, activity?.pings ?: emptyFlow()).collectLatest {
            revealed = true
            delay(DeadlinerScrollbar.IDLE_MILLIS)
            revealed = false
        }
    }
    val visible = revealed || holding
    val alpha by animateFloatAsState(
        if (visible) 1f else 0f,
        tween(if (reduce) 0 else if (visible) DeadlinerScrollbar.FADE_IN_MILLIS else DeadlinerScrollbar.FADE_OUT_MILLIS),
        label = "scrollbarAlpha",
    )
    val thickness by animateDpAsState(
        if (holding) DeadlinerScrollbar.expandedThickness else DeadlinerScrollbar.collapsedThickness,
        tween(if (reduce) 0 else DeadlinerScrollbar.EXPAND_MILLIS),
        label = "scrollbarThickness",
    )
    val base = LocalScrollbarStyle.current
    val style = remember(base, thickness) { base.copy(shape = ThumbShape(thickness)) }
    VerticalScrollbar(
        adapter = adapter,
        modifier = modifier.testTag(ScrollbarTags.VERTICAL).graphicsLayer { this.alpha = alpha },
        style = style,
        interactionSource = interaction,
    )
}

object ScrollbarTags {
    const val VERTICAL = "scrollbar.vertical"
}

/**
 * 滑块形状：在滚动条的命中宽度里只画贴右的 [width] 宽圆头竖条（折叠时是细线，展开时占满）。
 * `ScrollbarStyle.shape` 只用来画滑块背景，所以改形状就能改看到的粗细，命中区域不变。
 */
private class ThumbShape(private val width: Dp) : Shape {
    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline {
        val w = with(density) { width.toPx() }.coerceIn(0f, size.width)
        val radius = CornerRadius(w / 2, w / 2)
        val left = if (layoutDirection == LayoutDirection.Ltr) size.width - w else 0f
        return Outline.Rounded(RoundRect(left, 0f, left + w, size.height, radius))
    }

    override fun equals(other: Any?) = other is ThumbShape && other.width == width

    override fun hashCode() = width.hashCode()
}
