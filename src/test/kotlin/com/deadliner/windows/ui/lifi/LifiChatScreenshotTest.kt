package com.deadliner.windows.ui.lifi

import androidx.compose.runtime.Composable
import com.deadliner.domain.habit.HabitGoalWindow
import com.deadliner.windows.ReferenceShots
import com.deadliner.windows.i18n.tr
import com.deadliner.windows.lifi.HabitProposal
import com.deadliner.windows.lifi.LifiChatMessage
import com.deadliner.windows.lifi.LifiChatMessage.Kind
import com.deadliner.windows.lifi.LifiChatState
import com.deadliner.windows.lifi.TaskProposal
import com.deadliner.windows.stores.HabitDraft
import com.deadliner.windows.stores.TaskDraft
import java.time.Instant
import java.time.LocalTime
import javax.imageio.ImageIO
import kotlin.test.Test
import kotlin.test.assertEquals

/** 采用 Mac LifiAssistantView 探针的内容，额外包含 Windows 窗口顶部的 40dp 命令栏。 */
class LifiChatScreenshotTest {
    @Test
    fun renderDialogsInBothAppearancesAndLanguages() {
        render("welcome-off") { chat(enabled = false) }
        render("welcome-on") { chat() }
        render("running") {
            chat(
                listOf(
                    Kind.User(tr("这周有什么快到期的任务？")),
                    Kind.Notice(tr("已读取任务 %lld 条（逾期 %lld，24 小时内 %lld）", 3, 1, 1)),
                    Kind.Assistant(
                        "这周有 **3 条**任务快到期：\n1. 示例任务 A，*明天* 15:00\n- 示例任务 B\n# 标题\n" +
                            "`code` 和 [链接](https://example.com)，裸链 https://example.com\n\n空行后 ~~删除~~ <b>x</b>",
                    ),
                    Kind.User("这是一段比较长的用户消息，用来看看靠右的气泡在换行时的宽度以及左侧至少留出的空白是多少，所以再多写几个字。"),
                ),
                status = tr("Lifi 正在思考…"), draft = "第一行\n第二行\n第三行",
            )
        }
        render("cards") {
            chat(
                listOf(
                    readApproval(), readApproval().copy(callId = "second", title = tr("允许读取习惯列表？"), resolved = tr("已允许一次")),
                    Kind.Tasks(tasks), Kind.Tasks(tasks.take(1)), Kind.Habits(habits.take(1)), Kind.Habits(habits),
                    Kind.Tasks(emptyList()), Kind.Habits(emptyList()),
                ),
                status = tr("等待你的确认"),
            )
        }
        render("cards2") {
            chat(
                listOf(
                    Kind.Approval("write", tr("允许修改截止时间？"), "理由一行\n" + tr("新的截止时间：%@", "2026-12-24 18:00"), isRead = false),
                    Kind.Error(tr("请先在「设置 → Lifi AI」中启用并填写服务地址、模型和 API Key")), Kind.Error("短错误"),
                    Kind.Notice(tr("已停止")), Kind.Notice("这是一条很长的过程提示，用来看换行时图标与文字第二行怎样对齐，所以再多写几个字，再多写几个字。"),
                    Kind.Assistant("短"), Kind.User("短"),
                ),
                draft = "有字",
            )
        }
        render("cards-420", 420, 480) { chat(listOf(readApproval(), Kind.Tasks(tasks.take(2)))) }
    }

    private val tasks = listOf(
        TaskProposal(TaskDraft(title = "示例任务 A", dueAt = Instant.parse("2026-12-08T14:00:00Z"))),
        TaskProposal(TaskDraft(title = "示例任务 B，标题很长很长很长很长很长很长很长很长很长很长很长很长，用来看换行", dueAt = Instant.parse("2026-12-11T08:05:00Z")), "x"),
        TaskProposal(TaskDraft(title = "示例任务 C")),
    )

    private val habits = listOf(
        HabitProposal(HabitDraft(name = "示例习惯 A", goalWindow = HabitGoalWindow.WEEK, targetCount = 3, reminderEnabled = true, reminderTime = LocalTime.of(7, 30))),
        HabitProposal(HabitDraft(name = "示例习惯 B"), "y"),
    )

    private fun readApproval() = Kind.Approval(
        "read", tr("允许读取任务列表？"), tr("为了回答你的问题，Lifi 需要查看相关内容。你可以只允许本次，也可以记住本会话，或直接永久开启自动确认。"), isRead = true,
    )

    @Composable
    private fun chat(kinds: List<Kind> = emptyList(), status: String? = null, draft: String = "", enabled: Boolean = true) {
        val messages = kinds.mapIndexed { index, kind -> LifiChatMessage(kind, "m$index") }
        val state = LifiChatState(messages, isRunning = status != null, status)
        LifiChatContent(state, draft, {}, enabled, true, ChatFixture().actions)
    }

    private fun render(name: String, width: Int = 480, height: Int = 640, content: @Composable () -> Unit) {
        val files = ReferenceShots.renderAll("frame-lifi-$name", width, height, content = content)
        for (file in files) {
            ImageIO.createImageInputStream(file.toFile()).use { input ->
                val reader = ImageIO.getImageReaders(input).next()
                try {
                    reader.input = input
                    assertEquals(2 * width, reader.getWidth(0))
                    assertEquals(2 * height, reader.getHeight(0))
                } finally {
                    reader.dispose()
                }
            }
        }
    }
}
