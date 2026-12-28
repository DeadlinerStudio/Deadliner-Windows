package com.deadliner.windows.ui.overview

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import com.deadliner.windows.theme.AppIcon
import com.deadliner.windows.theme.AppearancePrefs
import com.deadliner.windows.theme.DeadlinerTheme
import com.deadliner.windows.stores.StatsShareLayout
import com.deadliner.windows.stores.StatsShareOptions
import com.deadliner.windows.stores.StatsSharePalette
import com.deadliner.windows.stores.StatsShareStyle
import com.deadliner.windows.ui.share.stats.StatsShareCard
import com.deadliner.windows.ui.share.stats.StatsShareCardTags
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * 全面检查复检 screenshots（share-*、stats-share-sheet-*）：卡片风格标题右边的应用图标。Mac 把 `NSApp.applicationIconImage`
 * 放进 30×30 的框（StatsShareCard.swift:119-120），macOS 画应用图标时四周留透明边，看得到的图标约 24pt；随应用带的 PNG 是满幅的，
 * 原来直接铺满 30×30，比 Mac 大约 6pt。
 */
@OptIn(ExperimentalTestApi::class)
class StatsShareBrandIconTest {
    @Test
    fun brandIconIsInsetInItsThirtyPointFrameLikeMac() {
        for (layout in StatsShareLayout.entries) runDesktopComposeUiTest(360, 1600) {
            setContent {
                DeadlinerTheme(AppearancePrefs(), systemDark = false, reduceMotion = true) {
                    StatsShareCard(StatsShareFixtures.month(), layout, StatsShareStyle.CARDS, StatsSharePalette.FRESH,
                        StatsShareOptions.defaults(layout, false).copy(brand = true))
                }
            }
            val frame = onNodeWithTag(StatsShareCardTags.BRAND_FRAME).getBoundsInRoot()
            val icon = onNodeWithTag(StatsShareCardTags.BRAND_ICON).getBoundsInRoot()
            assertEquals(30f, (frame.right - frame.left).value, 0.01f, "$layout frame")
            assertEquals(30f, (frame.bottom - frame.top).value, 0.01f, "$layout frame")
            val side = 30f * AppIcon.MAC_ICON_BODY
            assertEquals(24.14f, side, 0.01f)
            assertEquals(side, (icon.right - icon.left).value, 0.5f, "$layout icon width")
            assertEquals(side, (icon.bottom - icon.top).value, 0.5f, "$layout icon height")
            // 居中：左右、上下各留约 3pt。
            assertEquals((frame.left + frame.right).value / 2, (icon.left + icon.right).value / 2, 0.5f, "$layout centred horizontally")
            assertEquals((frame.top + frame.bottom).value / 2, (icon.top + icon.bottom).value / 2, 0.5f, "$layout centred vertically")
        }
    }
}
