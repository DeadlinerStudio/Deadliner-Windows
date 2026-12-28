package com.deadliner.windows.ui.overview

import com.deadliner.windows.app.PageScaffold
import com.deadliner.windows.stores.OverviewTab
import com.deadliner.windows.theme.LocalPalette
import javax.imageio.ImageIO
import kotlin.test.Test
import kotlin.test.assertEquals

/** 对应 Mac OverviewTests 的无边框窗口：当前分区从窗口顶部开始，种子与时间固定。 */
class OverviewScreenshotTest {
    @Test
    fun rendersDesktopLayoutsInBothLanguages() {
        DesktopSeed.open().use { seed ->
            for (tab in OverviewTab.entries) {
                seed.show(tab)
                for (width in listOf(640, 1450)) {
                    render(seed, "desktop-${tab.rawValue}-$width", width)
                }
            }
            seed.show(OverviewTab.DASHBOARD)
            render(seed, "desktop-dashboard-dark", 1450, dark = true)
        }
    }

    private fun render(seed: DesktopSeed, name: String, width: Int, dark: Boolean = false) {
        val height = 950
        val files = OverviewShots.renderLanguages(name, width, height, dark, clock = OverviewShots.desktopClock) {
            PageScaffold(header = null, atmosphereTone = LocalPalette.current.primary) {
                OverviewWorkbenchBody(seed.model, seed.workbench)
            }
        }
        for (file in files) {
            ImageIO.createImageInputStream(file.toFile()).use { input ->
                val reader = ImageIO.getImageReaders(input).next()
                try {
                    reader.input = input
                    assertEquals(width * 2, reader.getWidth(0), file.toString())
                    assertEquals(height * 2, reader.getHeight(0), file.toString())
                } finally {
                    reader.dispose()
                }
            }
        }
    }
}
