package com.deadliner.windows.ui.today

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollbarAdapter
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.runDesktopComposeUiTest
import androidx.compose.ui.unit.dp
import com.deadliner.windows.ReferenceShots
import com.deadliner.windows.TestCore
import com.deadliner.windows.i18n.AppLanguage
import com.deadliner.windows.i18n.Strings
import com.deadliner.windows.platform.WindowsNative
import com.deadliner.windows.platform.isWindows
import com.deadliner.windows.theme.AppearancePrefs
import com.deadliner.windows.theme.DeadlinerTheme
import com.deadliner.windows.theme.LocalPalette
import com.deadliner.windows.today.LifiApproval
import com.deadliner.windows.today.NotConfiguredLifiSource
import com.deadliner.windows.today.TodayLifiBrief
import com.deadliner.windows.today.TodayStyle
import com.deadliner.windows.ui.components.DeadlinerScrollbar
import com.deadliner.windows.ui.components.OverlayVerticalScrollbar
import com.deadliner.windows.ui.components.PlatformScrollbars
import com.deadliner.windows.ui.components.ScrollbarTags
import com.deadliner.windows.ui.components.cardHoverLift
import com.deadliner.windows.ui.components.miuixCardBackground
import com.deadliner.windows.ui.components.scrollbarGutter
import org.jetbrains.skia.Image
import java.nio.file.Files
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * 03 号模块界面基础（gaps §5.1）：平台文案覆盖（A8=b）、「始终显示滚动条」、共用小部件的自检图、截图辅助的无后缀模式、
 * Lifi 操作的组装与示例数据。各切片的测试在自己的文件里。
 */
@OptIn(ExperimentalTestApi::class)
class TodayFoundationTest {
    /** A8=b：样式说明、Lifi 介绍、「设置 → 今天」脚注不再提日历、日程、时间轴（gaps §1.2、§1.3）。 */
    @Test
    fun todayOverridesDropCalendarWording() {
        val previous = Strings.language
        try {
            Strings.language = AppLanguage.ZH_HANS
            assertEquals(
                listOf(
                    "在简洁的基础上，加上今天已完成的任务和今天的专注。",
                    "在标准的基础上，加上接下来 7 天的到期分布、「明天到期」分组、灵感和 Lifi 今日建议。",
                    "在标准的基础上，加上接下来 7 天的到期分布、「明天到期」分组和灵感。",
                ),
                listOf(TodayStyle.STANDARD.detail(true), TodayStyle.FULL.detail(true), TodayStyle.FULL.detail(false)),
            )
        } finally {
            Strings.language = previous
        }
        val keys = listOf(
            "在简洁的基础上，加上今天已完成的任务、日历中今天的日程和今天的专注。",
            "在标准的基础上，加上接下来 7 天的到期分布、「明天到期」分组、把日程和任务排在一起的时间轴、灵感和 Lifi 今日建议。",
            "在标准的基础上，加上接下来 7 天的到期分布、「明天到期」分组、把日程和任务排在一起的时间轴和灵感。",
            "让 Lifi 根据进行中的任务、今天的习惯和日程，排一个今天的做事顺序。日历中今天的安排会随请求一起发给 Lifi。",
            "日程读取系统日历中今天的事件，第一次使用时需要允许读取日历；在「从日历导入」中取消勾选的日历不会显示。只影响这台 Mac。",
        )
        for (key in keys) {
            assertNotNull(Strings.table[key], "key 不在 strings.json：$key")
            val entry = assertNotNull(Strings.overrides[key], "缺少平台覆盖：$key")
            for (word in listOf("日历", "日程", "时间轴")) assertFalse(word in entry.zh, "中文覆盖仍提到「$word」：${entry.zh}")
            val en = assertNotNull(entry.en)
            for (word in listOf("calendar", "schedule", "timeline", "event")) assertFalse(word in en.lowercase(), "英文覆盖仍提到 $word：$en")
        }
        assertEquals("只影响这台电脑。", Strings.template(keys.last(), AppLanguage.ZH_HANS))
        assertEquals("Applies to this PC only.", Strings.template(keys.last(), AppLanguage.EN))
        assertEquals("让 Lifi 根据进行中的任务和今天的习惯，排一个今天的做事顺序。", Strings.template(keys[3], AppLanguage.ZH_HANS))
    }

    /** 注册表 `DynamicScrollbars` 的解释：0 = 始终显示；1 或没有这个值 = 自动隐藏；其他错误不知道。Mac 上读不到，按叠放处理。 */
    @Test
    fun dynamicScrollbarsRegistryValue() {
        assertEquals(true, WindowsNative.interpretDynamicScrollbars(status = 0, value = 0))
        assertEquals(false, WindowsNative.interpretDynamicScrollbars(status = 0, value = 1))
        assertEquals(false, WindowsNative.interpretDynamicScrollbars(status = 2, value = 0))
        assertNull(WindowsNative.interpretDynamicScrollbars(status = 5, value = 0))
        if (!isWindows) {
            assertNull(WindowsNative.dynamicScrollbarsDisabled())
            PlatformScrollbars.refresh()
            assertFalse(PlatformScrollbars.alwaysVisible)
        }
    }

    /** 「始终显示滚动条」：预留 12 宽、滚动条静止时也显示且是展开宽度；关掉后恢复叠放（0 宽、静止不画）。 */
    @Test
    fun alwaysVisibleScrollbarReservesGutterAndStaysShown() {
        val previous = PlatformScrollbars.alwaysVisible
        try {
            for (always in listOf(true, false)) {
                PlatformScrollbars.alwaysVisible = always
                runDesktopComposeUiTest(300, 200) {
                    var gutter = (-1).dp
                    setContent {
                        DeadlinerTheme(AppearancePrefs(), systemDark = false, reduceMotion = true) {
                            gutter = scrollbarGutter()
                            val scroll = remember { ScrollState(0) }
                            Box(Modifier.fillMaxSize().background(LocalPalette.current.pageBg)) {
                                Column(Modifier.fillMaxHeight().padding(end = gutter).verticalScroll(scroll)) {
                                    Box(Modifier.fillMaxWidth().height(1200.dp))
                                }
                                OverlayVerticalScrollbar(
                                    rememberScrollbarAdapter(scroll),
                                    Modifier.align(Alignment.CenterEnd).fillMaxHeight(),
                                    alwaysVisible = PlatformScrollbars.alwaysVisible,
                                )
                            }
                        }
                    }
                    waitForIdle()
                    assertEquals(if (always) DeadlinerScrollbar.gutterWidth else 0.dp, gutter)
                    val pixels = onNodeWithTag(ScrollbarTags.VERTICAL).captureToImage().toPixelMap()
                    val background = pixels[0, pixels.height - 1]
                    val columns = (0 until pixels.width).count { x ->
                        (0 until pixels.height).any { y -> abs(pixels[x, y].red - background.red) > 0.05f }
                    }
                    if (always) assertTrue(columns >= 5, "始终显示时静止也是展开的滑块：$columns 列") else assertEquals(0, columns, "叠放时静止不画")
                }
            }
        } finally {
            PlatformScrollbars.alwaysVisible = previous
        }
    }

    /** 共用小部件的自检图（参考图里没有单独的图；数值与概要格、小标题、底板、Miuix 卡片的 Mac 源码对照）。 */
    @Test
    fun rendersSharedWidgets() {
        val files = ReferenceShots.renderAll("frame-today-widgets", 640, 300, clock = TodaySample.clock) {
            val t = LocalPalette.current
            Column(
                Modifier.fillMaxSize().background(t.pageBg).padding(24.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    TodayStat("已逾期", "1", t.error, Modifier.weight(1f))
                    TodayStat("今天到期", "12", t.primary, Modifier.weight(1f))
                    TodayStat("今天专注", "1小时20分", t.onSurfaceVariant, Modifier.weight(1f))
                    TodayStat("今日习惯", "1234567890/1234567890", t.primary, Modifier.width(120.dp))
                }
                TodaySectionTitle("接下来 7 天", count = 12, detail = "示例说明")
                Box(Modifier.todayPanel()) { Text("示例底板", color = t.onSurface) }
                Box(Modifier.fillMaxWidth().height(60.dp).cardHoverLift().miuixCardBackground(t.primary)) {
                    Text("示例卡片", Modifier.padding(16.dp), color = t.onSurface)
                }
            }
        }
        assertEquals(4, files.size)
        files.forEach { assertTrue(Files.size(it) > 0) }
    }

    /** `renderAll(suffix = false)`：文件名不带配色后缀（参考图里只有浅色的 6 张），只能渲染一种配色。 */
    @Test
    fun renderAllWithoutSchemeSuffix() {
        val files = ReferenceShots.renderAll("frame-render-suffix-check", 20, 10, schemes = listOf(false), suffix = false) {
            Box(Modifier.fillMaxSize().background(LocalPalette.current.pageBg))
        }
        try {
            assertEquals(listOf("frame-render-suffix-check.png"), files.map { it.fileName.toString() }.distinct())
            assertEquals(AppLanguage.entries.size, files.size)
            files.forEach { file -> Image.makeFromEncoded(Files.readAllBytes(file)).use { assertEquals(40, it.width) } }
        } finally {
            files.forEach(Files::deleteIfExists)
        }
        kotlin.test.assertFailsWith<IllegalArgumentException> {
            ReferenceShots.renderAll("frame-render-suffix-check", 20, 10, suffix = false) {}
        }
    }

    /** Lifi 操作的组装（gaps §1.4）：不可用时不显示卡片；「安排今天」走替身，结果是「未配置」失败。 */
    @Test
    fun lifiActionsFromSource() {
        assertNull(TodayLifiActions.from(NotConfiguredLifiSource(isAvailable = false), canStart = true, openLifi = null))
        val source = NotConfiguredLifiSource(clock = { TodaySample.now })
        val actions = assertNotNull(TodayLifiActions.from(source, canStart = true, openLifi = null, now = { TodaySample.now }, zone = { TodaySample.zone }))
        actions.plan()
        val brief = assertNotNull(source.brief.value)
        assertIs<TodayLifiBrief.Phase.Failed>(brief.phase)
        actions.resolve("missing", LifiApproval.DENY)
        actions.stop()
    }

    /** 示例数据与 Mac 一致的几处：习惯完成度、任务数、`window-today` 能对齐到导出日 2026-12-14 的两个习惯。 */
    @Test
    fun sampleData() {
        assertEquals(3, TodaySample.pageHabits.total)
        assertEquals(1, TodaySample.pageHabits.done)
        assertEquals(10, TodaySample.styleTasks.size)
        assertEquals(20, TodaySample.manyTasks.size)
        assertEquals(24, TodaySample.scrollTasks.size)
        assertIs<TodayLifiBrief.Phase.AwaitingApproval>(assertNotNull(TodaySample.brief("full-1300-dark")).phase)
        assertEquals("12:34", com.deadliner.windows.stores.FocusTimerStore.clock(TodaySample.running().displaySeconds))

        val core = TestCore.open()
        val model = TodaySample.Window.model(core)
        try {
            TodaySample.Window.seed(core.database)
            TodaySample.Window.load(model)
            val state = model.habitList.state.value
            assertEquals(TodaySample.Window.DAY, state.selectedDate)
            assertEquals(listOf("示例习惯 A", "示例习惯 B"), (state.dailyHabits + state.periodGoals).map { it.name })
            assertEquals(2, model.pendingHabitCount(state))
        } finally {
            model.close()
            core.close()
        }
    }
}
