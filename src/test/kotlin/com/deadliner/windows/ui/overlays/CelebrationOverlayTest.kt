package com.deadliner.windows.ui.overlays

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import com.deadliner.windows.theme.AppearancePrefs
import com.deadliner.windows.theme.DeadlinerTheme
import com.deadliner.windows.ui.tasks.TaskTags
import kotlin.random.Random
import kotlin.test.Test

/**
 * 完成彩带的播放与清除（Mac `Features/Common/Celebration.swift:39-45`）：每一次播放 1.8 秒后自己消失；
 * 被跳过的触发（设置关掉或「减少动态效果」）不影响正在播的那一次；新的一次替换正在播的、重新计时。
 */
@OptIn(ExperimentalTestApi::class)
class CelebrationOverlayTest {
    private var trigger by mutableIntStateOf(0)
    private var enabled by mutableStateOf(true)
    private var reduceMotion by mutableStateOf(false)

    private fun ComposeUiTest.show() {
        setContent {
            DeadlinerTheme(AppearancePrefs(), systemDark = false, reduceMotion = reduceMotion) {
                CelebrationOverlay(trigger, enabled, random = Random(1))
            }
        }
        mainClock.autoAdvance = false
        waitForIdle()
    }

    private fun ComposeUiTest.assertPlaying() = onNodeWithTag(TaskTags.CELEBRATION).assertExists()
    private fun ComposeUiTest.assertGone() = onNodeWithTag(TaskTags.CELEBRATION).assertDoesNotExist()

    @Test
    fun burstClearsItselfAfterDuration() = runDesktopComposeUiTest(400, 300) {
        show()
        assertGone()
        runOnIdle { trigger = 1 }
        mainClock.advanceTimeBy(500)
        assertPlaying()
        mainClock.advanceTimeBy(1_600)
        assertGone()
    }

    /** 播放中关掉设置后再完成一个任务：这一次不播，正在播的照常结束（以前会停在原地一直画着）。 */
    @Test
    fun suppressedTriggerLetsCurrentBurstFinish() = runDesktopComposeUiTest(400, 300) {
        show()
        runOnIdle { trigger = 1 }
        mainClock.advanceTimeBy(500)
        assertPlaying()
        runOnIdle { enabled = false }
        runOnIdle { trigger = 2 }
        mainClock.advanceTimeBy(500)
        assertPlaying()
        mainClock.advanceTimeBy(1_100)
        assertGone()
        mainClock.advanceTimeBy(3_000)
        assertGone()
    }

    /** 「减少动态效果」打开时同样只跳过新的一次。 */
    @Test
    fun reduceMotionTriggerLetsCurrentBurstFinish() = runDesktopComposeUiTest(400, 300) {
        show()
        runOnIdle { trigger = 1 }
        mainClock.advanceTimeBy(500)
        runOnIdle { reduceMotion = true }
        runOnIdle { trigger = 2 }
        mainClock.advanceTimeBy(1_600)
        assertGone()
    }

    /** 新的一次替换正在播的并重新计时：第二次触发后 1.8 秒内一直在播。 */
    @Test
    fun newBurstRestartsTheClock() = runDesktopComposeUiTest(400, 300) {
        show()
        runOnIdle { trigger = 1 }
        mainClock.advanceTimeBy(1_200)
        assertPlaying()
        runOnIdle { trigger = 2 }
        mainClock.advanceTimeBy(1_200)
        assertPlaying()
        mainClock.advanceTimeBy(900)
        assertGone()
    }
}
