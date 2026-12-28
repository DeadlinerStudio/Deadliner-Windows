package com.deadliner.windows.ui.focus

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.runDesktopComposeUiTest
import androidx.compose.ui.unit.dp
import com.deadliner.windows.ReferenceShots
import com.deadliner.windows.i18n.AppLanguage
import com.deadliner.windows.i18n.Strings
import com.deadliner.windows.i18n.tr
import com.deadliner.windows.theme.AppearancePrefs
import com.deadliner.windows.theme.DeadlinerTheme
import com.deadliner.windows.ui.components.ModalLayer
import com.deadliner.windows.ui.components.SheetHostState
import com.deadliner.windows.ui.today.TodaySample
import kotlin.math.abs
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** 自己画外观的「结束」（[FocusEndButton]，计时窗用）与主色胶囊（FocusTimerViews.swift:221-261）。图标版的行为在 [FocusBarTest]。 */
@OptIn(ExperimentalTestApi::class)
class FocusEndButtonTest {
    private var previousLanguage = Strings.language

    @BeforeTest
    fun setUp() {
        previousLanguage = Strings.language
        Strings.language = AppLanguage.ZH_HANS
    }

    @AfterTest
    fun tearDown() {
        Strings.language = previousLanguage
    }

    /** 任务弹菜单、习惯直接结束；外层禁用、没有一项能用时禁用，[ProminentCapsuleLabel] 收到的 `enabled` 与之一致。 */
    @Test
    fun endsHabitsDirectlyAndTasksThroughTheMenu() = runDesktopComposeUiTest(400, 300) {
        val log = mutableListOf<String>()
        var running by mutableStateOf(TodaySample.running())
        var enabled by mutableStateOf(true)
        var drawn: Boolean? = null
        setContent {
            DeadlinerTheme(AppearancePrefs(), systemDark = false, reduceMotion = true) {
                ModalLayer(SheetHostState()) {
                    FocusEndButton(running, enabled, { log += "finish" }, { log += "complete" }) { active ->
                        drawn = active
                        ProminentCapsuleLabel("结束", active)
                    }
                }
            }
        }
        onNodeWithText("结束").assertIsEnabled().performClick()
        waitForIdle()
        onNodeWithText("仅结束计时").performClick()
        waitForIdle()
        onNodeWithText("结束").performClick()
        waitForIdle()
        onNodeWithText("结束并完成任务").performClick()
        waitForIdle()
        assertEquals(listOf("finish", "complete"), log)
        assertEquals(true, drawn)

        // 有一项能用就不禁用；两项都不能（刚开始、0 秒）时禁用。
        running = running.copy(canFinish = false)
        waitForIdle()
        onNodeWithText("结束").assertIsEnabled()
        running = running.copy(canFinishAndComplete = false)
        waitForIdle()
        onNodeWithText("结束").assertIsNotEnabled()
        assertEquals(false, drawn)

        running = TodaySample.running(habit = true)
        waitForIdle()
        onNodeWithText("结束").performClick()
        waitForIdle()
        onNodeWithText("仅结束计时").assertDoesNotExist()
        assertEquals(listOf("finish", "complete", "finish"), log)
        // 习惯只看 canFinish；外层忙碌时禁用。
        running = running.copy(canFinish = false, canFinishAndComplete = true)
        waitForIdle()
        onNodeWithText("结束").assertIsNotEnabled()
        running = running.copy(canFinish = true)
        enabled = false
        waitForIdle()
        onNodeWithText("结束").assertIsNotEnabled()
    }

    /** 高 28；可用是主色实底，禁用在白底上合成 (204,231,255)（参考图 `focus-running-window-light`）。 */
    @Test
    fun capsuleColorsMatchTheReference() = runDesktopComposeUiTest(300, 200) {
        setContent {
            DeadlinerTheme(AppearancePrefs(), systemDark = false, reduceMotion = true) {
                Row(Modifier.fillMaxSize().background(Color.White), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    ProminentCapsuleLabel("结束", true, Modifier.testTag("on"))
                    ProminentCapsuleLabel("结束", false, Modifier.testTag("off"))
                }
            }
        }
        for ((tag, expected) in listOf("on" to 0x0088FF, "off" to 0xCCE7FF)) {
            val node = onNodeWithTag(tag)
            assertEquals(28f, node.getBoundsInRoot().let { it.bottom - it.top }.value, 0.01f)
            val actual = node.captureToImage().toPixelMap()[10, 14].toArgb()
            for (shift in listOf(16, 8, 0)) {
                assertTrue(abs((expected shr shift and 0xFF) - (actual shr shift and 0xFF)) <= 1, "$tag %06X".format(actual and 0xFFFFFF))
            }
        }
    }

    @Test
    fun rendersCapsules() {
        ReferenceShots.renderAll("frame-focus-end-button", 160, 48, background = ReferenceShots.plainBackground) {
            Row(Modifier.padding(10.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                for (running in listOf(TodaySample.running(), TodaySample.running().copy(canFinish = false, canFinishAndComplete = false))) {
                    Box { FocusEndButton(running, true, {}, {}) { ProminentCapsuleLabel(tr("结束"), it) } }
                }
            }
        }
    }
}
