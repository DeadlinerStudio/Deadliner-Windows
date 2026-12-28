package com.deadliner.windows.ui.overview

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.deadliner.windows.ReferenceShots
import com.deadliner.windows.i18n.AppLanguage
import com.deadliner.windows.i18n.Strings
import com.deadliner.windows.stores.*
import com.deadliner.windows.ui.share.stats.StatsShareCard
import java.io.File
import javax.imageio.ImageIO
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class StatsShareGalleryTest {
    private val gap = Arrangement.spacedBy(20.dp)
    private val styles = StatsShareStyle.entries
    private val stylesAndPalettes = styles.zip(listOf(StatsSharePalette.FRESH, StatsSharePalette.INK, StatsSharePalette.PAPER, StatsSharePalette.SUNSET))

    private fun forEachLanguage(test: (String) -> Unit) {
        val old = Strings.language
        try {
            for (language in AppLanguage.entries) {
                Strings.language = language
                test(ReferenceShots.dirName(language))
            }
        } finally { Strings.language = old }
    }

    @Test
    fun renderGalleriesForEveryStylePaletteAndRange() = forEachLanguage { lang ->
        val month = StatsShareFixtures.month()
        val year = StatsShareFixtures.year()
        val long = StatsShareFixtures.long()
        val all = StatsShareFixtures.allTime()
        val few = StatsShareFixtures.month(StatsShareFixtures.focus(StatsShareFixtures.fewCategories))
        val report = StatsShareOptions(StatsShareItem.defaults(StatsShareLayout.REPORT, false) + StatsShareItem.BEST_DAY)
        fun save(name: String, columns: Int = 4, expectedHeight: Int, content: @Composable () -> Unit) {
            val width = 48 + 360 * columns + 20 * (columns - 1)
            val (_, height) = OverviewShots.renderNatural("$lang/$name", width, 1f) {
                Box(Modifier.background(Color(0xffe0e0e0)).padding(24.dp)) { content() }
            }
            assertEquals(expectedHeight, height, "$lang/$name")
        }
        fun saveReports(name: String, cards: List<Triple<StatsShareData, StatsShareStyle, StatsSharePalette>>, options: StatsShareOptions) {
            val height = cards.maxOf { (data, style, palette) ->
                OverviewShots.contentSize(360, 1f) { StatsShareCard(data, StatsShareLayout.REPORT, style, palette, options) }.height
            }
            // Mac 的两组长图都按最高卡片的自然高度排版，不能靠裁掉内容凑成参考尺寸。
            save(name, expectedHeight = if (cards.first().first.isAllTime) 961 else 1440) {
                Row(horizontalArrangement = gap) {
                    for ((data, style, palette) in cards) {
                        StatsShareCard(data, StatsShareLayout.REPORT, style, palette, options, Modifier.height(height.dp))
                    }
                }
            }
        }
        save("share-styles-palettes", columns = 7, expectedHeight = 1548) {
            val summary = StatsShareOptions(listOf(StatsShareItem.COMPLETION_RATE, StatsShareItem.OVERDUE, StatsShareItem.BEST_DAY))
            Column(verticalArrangement = gap) {
                styles.forEach { style ->
                    Row(horizontalArrangement = gap) {
                        StatsSharePalette.entries.forEach { palette -> StatsShareCard(month, StatsShareLayout.SUMMARY, style, palette, summary) }
                    }
                }
            }
        }
        save("share-styles-layouts", expectedHeight = 908) {
            Row(horizontalArrangement = gap) {
                stylesAndPalettes.forEach { (style, palette) ->
                    Column(verticalArrangement = gap) {
                        listOf(StatsShareLayout.SUMMARY, StatsShareLayout.ACTIVITY).forEach { layout ->
                            StatsShareCard(month, layout, style, palette, StatsShareOptions.defaults(layout, false))
                        }
                    }
                }
            }
        }
        saveReports("share-styles-report", stylesAndPalettes.map { (style, palette) -> Triple(month, style, palette) }, report)
        saveReports("share-report-palettes", listOf(
                Triple(few, StatsShareStyle.CARDS, StatsSharePalette.NIGHT),
                Triple(month, StatsShareStyle.CARDS, StatsSharePalette.FOREST),
                Triple(month, StatsShareStyle.MINIMAL, StatsSharePalette.VIVID),
                Triple(month, StatsShareStyle.EDITORIAL, StatsSharePalette.NIGHT),
        ), report)
        save("share-ranges", expectedHeight = 1528) {
            Column(verticalArrangement = gap) {
                listOf(year to StatsSharePalette.FOREST, long to StatsSharePalette.NIGHT, all to StatsSharePalette.PAPER).forEach { (data, palette) ->
                    Row(horizontalArrangement = gap) {
                        styles.forEach { style ->
                            StatsShareCard(data, StatsShareLayout.ACTIVITY, style, palette, StatsShareOptions.defaults(StatsShareLayout.ACTIVITY, data.isAllTime))
                        }
                    }
                }
            }
        }
        saveReports("share-alltime-report", styles.map { Triple(all, it, StatsSharePalette.FRESH) }, StatsShareOptions.defaults(StatsShareLayout.REPORT, true))
    }

    @Test
    fun heaviestFixedCardsFitForEachLanguage() = forEachLanguage { lang ->
        val ranges = listOf(StatsShareFixtures.month(), StatsShareFixtures.year(), StatsShareFixtures.long(), StatsShareFixtures.allTime())
        val items = listOf(
            listOf(StatsShareItem.COMPLETION_RATE, StatsShareItem.OVERDUE, StatsShareItem.BEST_DAY),
            listOf(StatsShareItem.AVERAGE_TIME, StatsShareItem.BUSIEST_PERIOD, StatsShareItem.BEST_DAY),
            listOf(StatsShareItem.COMPLETION_RATE, StatsShareItem.BEST_MONTH, StatsShareItem.MONTHLY_AVERAGE),
            listOf(StatsShareItem.FOCUS_TIME, StatsShareItem.FOCUS_SESSIONS, StatsShareItem.DAILY_AVERAGE),
        )
        for (style in styles) for (layout in listOf(StatsShareLayout.SUMMARY, StatsShareLayout.ACTIVITY)) {
            var tallest = 0
            var tallestCard: @Composable () -> Unit = {}
            for (data in ranges) for (selection in items) {
                val options = StatsShareOptions(selection)
                val card: @Composable () -> Unit = { StatsShareCard(data, layout, style, StatsSharePalette.FRESH, options, natural = true) }
                val measured = OverviewShots.contentSize(360, 1f, 1600, card)
                assertEquals(360, measured.width)
                if (measured.height > tallest) { tallest = measured.height; tallestCard = card }
            }
            val name = "$lang/share-natural-${style.rawValue}-${layout.rawValue}"
            OverviewShots.renderNatural(name, 360, 1f, content = tallestCard)
            val reference = ImageIO.read(File("reference/$name.png"))
            assertEquals(reference.height, tallest, name)
            assertTrue(tallest <= layout.height!!, "$lang ${style.rawValue} ${layout.rawValue} needs $tallest, available ${layout.height}")
        }
    }
}
