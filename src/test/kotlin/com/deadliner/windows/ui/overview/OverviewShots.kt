package com.deadliner.windows.ui.overview

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntSize
import com.deadliner.windows.OffscreenRenderer
import com.deadliner.windows.PinnedSystemFormats
import com.deadliner.windows.ReferenceShots
import com.deadliner.windows.app.LocalClock
import com.deadliner.windows.i18n.AppLanguage
import com.deadliner.windows.i18n.Strings
import com.deadliner.windows.theme.AppearancePrefs
import com.deadliner.windows.theme.DeadlinerTheme
import java.nio.file.Path
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.ZoneOffset
import kotlin.math.ceil
import kotlin.math.roundToInt

/** 05 的参考图用的渲染辅助（shots05 §3.2）：文件名不带配色后缀、倍率可以是 1、可以按内容的自然高度出图。 */
object OverviewShots {
    /** 固定②：2026-12-07 12:00（UTC+1），`share-*`、`stats-share-sheet-*` 用。 */
    val fixedClock2: Clock = Clock.fixed(Instant.parse("2026-12-07T11:00:00Z"), ZoneOffset.ofHours(1))

    /** `desktop-*` 的「现在」：比写种子数据的时刻晚 1 秒，第 4 个任务（正好此时截止）才算逾期。 */
    val desktopClock: Clock = Clock.offset(ReferenceShots.exportClock, Duration.ofSeconds(1))

    /** 两种语言各一张 `<lang>/<name>.png`；[content] 收到当前语言。渲染时切换界面语言，结束后恢复。 */
    fun renderLanguages(
        name: String,
        widthDp: Int,
        heightDp: Int,
        dark: Boolean = false,
        density: Float = 2f,
        clock: Clock = ReferenceShots.exportClock,
        prefs: AppearancePrefs = AppearancePrefs(),
        content: @Composable (AppLanguage) -> Unit,
    ): List<Path> {
        val previous = Strings.language
        try {
            return AppLanguage.entries.map { language ->
                Strings.language = language
                OffscreenRenderer.render("${ReferenceShots.dirName(language)}/$name", widthDp, heightDp, density) {
                    Themed(dark, clock, prefs) { content(language) }
                }
            }
        } finally {
            Strings.language = previous
        }
    }

    /**
     * 按内容在 [widthDp] 宽时的自然高度出图（`share-natural-*`、`review-export`），返回文件和高度（dp，向上取整）。
     * [name] 含语言目录（`zh-Hans/review-export`），界面语言由调用处先设好。
     */
    fun renderNatural(
        name: String,
        widthDp: Int,
        density: Float,
        maxHeightDp: Int = 4000,
        clock: Clock = fixedClock2,
        content: @Composable () -> Unit,
    ): Pair<Path, Int> {
        val themed: @Composable () -> Unit = { Themed(dark = false, clock, AppearancePrefs(), content) }
        val height = ceil(contentSize(widthDp, density, maxHeightDp, themed).height / density).toInt()
        check(height in 1 until maxHeightDp) { "$name: natural height $height is out of range" }
        return OffscreenRenderer.render(name, widthDp, height, density, themed) to height
    }

    /** [content] 的大小（px）：宽不超过 [widthDp]，高不超过 [maxHeightDp]。也用来断言画廊内容正好等于画布。 */
    @OptIn(ExperimentalComposeUiApi::class)
    fun contentSize(widthDp: Int, density: Float, maxHeightDp: Int = 4000, content: @Composable () -> Unit): IntSize = PinnedSystemFormats.pinned {
        val scene = ImageComposeScene((widthDp * density).roundToInt(), 1, Density(density), content = content)
        try {
            scene.constraints = Constraints(maxWidth = (widthDp * density).roundToInt(), maxHeight = (maxHeightDp * density).roundToInt())
            scene.render().close()
            val size = scene.calculateContentSize()
            IntSize(size.width, size.height)
        } finally {
            scene.close()
        }
    }

    @Composable
    private fun Themed(dark: Boolean, clock: Clock, prefs: AppearancePrefs, content: @Composable () -> Unit) {
        CompositionLocalProvider(LocalClock provides clock) {
            DeadlinerTheme(prefs, systemDark = dark, reduceMotion = true, content = content)
        }
    }
}
