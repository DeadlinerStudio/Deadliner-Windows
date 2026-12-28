package com.deadliner.windows.ui.archive

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import com.deadliner.domain.task.TaskState
import com.deadliner.windows.ReferenceShots
import com.deadliner.windows.app.LocalClock
import com.deadliner.windows.i18n.AppLanguage
import com.deadliner.windows.i18n.Strings
import com.deadliner.windows.stores.TaskItem
import com.deadliner.windows.theme.AppearancePrefs
import com.deadliner.windows.theme.DeadlinerTheme
import com.deadliner.windows.theme.LocalPalette
import com.deadliner.windows.ui.tasks.TaskTags
import kotlin.math.abs
import kotlin.test.*

/**
 * 全面检查 08-categories-archive/1：归档页的任务卡片用 `.contentShape(RoundedRectangle).onTapGesture`（Mac ArchiveView.swift:90-93），
 * 悬停、按下都不画 Material 涟漪；圆角外的方角也不能变色。只保留卡片自己的悬停上浮（浅色阴影，深色只上移 1）。
 */
@OptIn(ExperimentalTestApi::class)
class ArchiveCardIndicationTest {
    private val language = Strings.language
    private val clock = ReferenceShots.fixedClock1
    private val now = clock.instant()

    @BeforeTest fun setup() { Strings.language = AppLanguage.ZH_HANS }
    @AfterTest fun restore() { Strings.language = language }

    private fun Color.near(other: Color, tolerance: Int = 1): Boolean =
        maxOf(abs(red - other.red), abs(green - other.green), abs(blue - other.blue)) * 255 < tolerance + 0.1f

    @Test fun darkCardCornersAndBodyStayUntintedOnHoverAndPress() = check(dark = true)
    @Test fun lightCardBodyStaysUntintedOnHoverAndPress() = check(dark = false)

    private fun check(dark: Boolean) {
        val task = TaskItem("a1", "归档任务", "", null, now.plusSeconds(3600 * 48), TaskState.ARCHIVED, false,
            null, 0, 0, null, now, completedAt = now)
        var taps = 0
        runDesktopComposeUiTest(900, 650) {
            setContent {
                CompositionLocalProvider(LocalClock provides clock) {
                    DeadlinerTheme(AppearancePrefs(), systemDark = dark, reduceMotion = true) {
                        Box(Modifier.fillMaxSize().background(LocalPalette.current.pageBg)) {
                            ArchiveContent(listOf(task), emptyList(), emptyMap(), now, onTapTask = { taps++ })
                        }
                    }
                }
            }
            val card = onNodeWithTag(TaskTags.card(task.id))
            // 深色没有阴影，可以看圆角外的方角（[3,3]）；浅色悬停时阴影会变，只看卡片上部的底色（同 ArchiveDisplayParityTest）。
            fun samples(): List<Color> = card.captureToImage().toPixelMap().let { pixels ->
                listOfNotNull(pixels[pixels.width / 2, 8], if (dark) pixels[3, 3] else null)
            }
            val rest = samples()
            card.performMouseInput { moveTo(center) }
            waitForIdle()
            val hovered = samples()
            assertTrue(rest.zip(hovered).all { (a, b) -> a.near(b) }, "hover tint: $rest -> $hovered")
            card.performMouseInput { press() }
            waitForIdle()
            val pressed = samples()
            assertTrue(rest.zip(pressed).all { (a, b) -> a.near(b) }, "press tint: $rest -> $pressed")
            card.performMouseInput { release() }
            waitForIdle()
            assertEquals(1, taps)
        }
    }
}
