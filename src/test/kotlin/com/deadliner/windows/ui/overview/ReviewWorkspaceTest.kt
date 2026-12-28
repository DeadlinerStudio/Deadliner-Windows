package com.deadliner.windows.ui.overview

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.runDesktopComposeUiTest
import com.deadliner.windows.FakeFileDialogs
import com.deadliner.windows.ReferenceShots
import com.deadliner.windows.TestDirs
import com.deadliner.windows.i18n.AppLanguage
import com.deadliner.windows.i18n.Strings
import com.deadliner.windows.stores.StatsShareExport
import com.deadliner.windows.theme.AppearancePrefs
import com.deadliner.windows.theme.DeadlinerTheme
import com.deadliner.windows.ui.overview.review.ReviewExportSheet
import com.deadliner.windows.ui.overview.review.ReviewPoster
import com.deadliner.windows.ui.overview.review.reviewPosterPng
import java.io.ByteArrayInputStream
import javax.imageio.ImageIO
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class ReviewWorkspaceTest {
    @Test
    fun posterFollowsNaturalHeightInBothLanguages() {
        val old = Strings.language
        try {
            for (language in AppLanguage.entries) {
                Strings.language = language
                val review = StatsShareFixtures.posterReview()
                val insight = StatsShareFixtures.posterInsight()
                val (file, height) = OverviewShots.renderNatural("${ReferenceShots.dirName(language)}/review-export", 620, 2f) {
                    ReviewPoster(review, insight)
                }
                val captured = ImageIO.read(file.toFile())
                assertEquals(1240, captured.width)
                assertEquals(height * 2, captured.height)
                val png = assertNotNull(reviewPosterPng(review, insight, true, null))
                val export = ImageIO.read(ByteArrayInputStream(png))
                assertEquals(captured.width, export.width)
                assertEquals(captured.height, export.height)
            }
        } finally { Strings.language = old }
    }

    @Test
    fun exportWindowSupportsCancellationAndSavesThePoster() {
        val target = TestDirs.newTempDir("review-export").resolve("月度复盘.png")
        val review = StatsShareFixtures.posterReview()
        val dialogs = FakeFileDialogs()
        val old = Strings.language
        Strings.language = AppLanguage.ZH_HANS
        try {
            runDesktopComposeUiTest(900, 800) {
                setContent {
                    DeadlinerTheme(AppearancePrefs(), systemDark = false, reduceMotion = true) {
                        ReviewExportSheet(review, null, dialogs, {})
                    }
                }
                onNodeWithText("保存 PNG").performClick()
                onNodeWithText("已保存复盘图片").assertDoesNotExist()
                dialogs.savePath = target
                onNodeWithText("保存 PNG").performClick()
                onNodeWithText("已保存复盘图片").assertExists()
            }
            assertEquals(2, dialogs.saves.size)
            assertEquals(StatsShareExport.reviewFileName(review.monthStart), dialogs.saves.last().defaultName)
            val poster = ImageIO.read(target.toFile())
            assertEquals(1240, poster.width)
            assertTrue(poster.height > 1000)
        } finally { Strings.language = old }
    }
}
