package com.deadliner.windows.ui.quickadd

import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import com.deadliner.domain.ai.AiTaskProposal
import com.deadliner.domain.quickadd.QuickAddAiResult
import com.deadliner.windows.i18n.tr
import com.deadliner.windows.theme.AppearancePrefs
import com.deadliner.windows.theme.DeadlinerTheme
import com.deadliner.windows.ui.components.ModalLayer
import com.deadliner.windows.ui.components.SheetHostState
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlin.test.Test
import kotlin.test.assertEquals

@OptIn(ExperimentalTestApi::class)
class QuickAddInteractionTest {
    @Test fun changingTextKeepsTheCurrentTaskWhenRecognitionFinishesLate() = verifyEdit(changeType = false)

    @Test fun changingTypeKeepsTheCurrentHabitWhenRecognitionFinishesLate() = verifyEdit(changeType = true)

    @Test fun closingTheSheetDiscardsAnOldAiReplyAcrossReopening() = runDesktopComposeUiTest(850, 600) {
        val host = SheetHostState()
        val reply = CompletableDeferred<String>()
        val active = mutableStateOf("阅读")
        setContent {
            DeadlinerTheme(AppearancePrefs(), systemDark = false, reduceMotion = true) {
                ModalLayer(host) {
                    if (active.value.isNotEmpty()) QuickAddSheet(
                        lifiEnabled = true,
                        recognize = { _, _ -> withContext(NonCancellable) { reply.await() } },
                        saveTask = { "task" }, saveHabit = { "habit" },
                        openTaskEditor = {}, openHabitEditor = {}, onAdded = {}, onClose = { active.value = "" },
                        initialText = active.value,
                    )
                }
            }
        }
        onNodeWithTag(QuickAddTags.AI).performClick()
        onNodeWithTag(QuickAddTags.AI).assertIsNotEnabled()
        onNodeWithText(tr("取消")).performClick()
        waitForIdle()
        onNodeWithTag(QuickAddTags.INPUT).assertDoesNotExist()
        runOnIdle { active.value = "新输入" }
        waitForIdle()
        reply.complete(QuickAddAiResult.tasks(listOf(AiTaskProposal("obsolete", null, null))).toJson())
        waitForIdle()
        onNodeWithTag(QuickAddTags.INPUT).assertTextContains("新输入")
        onNodeWithText("obsolete").assertDoesNotExist()
    }

    private fun verifyEdit(changeType: Boolean) = runDesktopComposeUiTest(850, 600) {
        val host = SheetHostState()
        val reply = CompletableDeferred<String>()
        var saved: Pair<String, String>? = null
        setContent {
            DeadlinerTheme(AppearancePrefs(), systemDark = false, reduceMotion = true) {
                ModalLayer(host) {
                    QuickAddSheet(
                        lifiEnabled = true,
                        recognize = { input, kind ->
                            assertEquals("阅读", input)
                            assertEquals("TASK", kind)
                            // Simulate a provider returning even after cancellation.
                            withContext(NonCancellable) { reply.await() }
                        },
                        saveTask = { saved = "TASK" to it.title; "task" },
                        saveHabit = { saved = "HABIT" to it.name; "habit" },
                        openTaskEditor = {}, openHabitEditor = {}, onAdded = {}, onClose = {},
                        initialText = "阅读",
                    )
                }
            }
        }
        val ai = onNodeWithTag(QuickAddTags.AI)
        ai.performClick()
        ai.assertIsNotEnabled()
        val input = onNodeWithTag(QuickAddTags.INPUT)
        if (changeType) onNodeWithText(tr("习惯")).performClick() else input.performTextReplacement("交报告")
        ai.assertIsEnabled()
        reply.complete(QuickAddAiResult.tasks(listOf(AiTaskProposal("obsolete", null, null))).toJson())
        waitForIdle()
        input.assertTextContains(if (changeType) "阅读" else "交报告")
        onNodeWithText("obsolete").assertDoesNotExist()
        onNodeWithText(tr("规则识别")).assertExists()
        onNodeWithTag(QuickAddTags.ADD).performClick()
        waitForIdle()
        assertEquals(if (changeType) "HABIT" to "阅读" else "TASK" to "交报告", saved)
    }
}
