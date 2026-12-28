package com.deadliner.windows.ui.tasks

import com.deadliner.windows.i18n.AppLanguage
import com.deadliner.windows.i18n.Strings
import java.time.Instant
import kotlin.random.Random

/**
 * 任务页标题下方的鼓励语句（Mac `Features/Tasks/MotivationalQuotes.swift`；与安卓「主菜单鼓励语句」相同，默认开启，每分钟换一句）。
 * 中英文各 20 句，逐字照抄 Mac（不经文案表）。
 */
object MotivationalQuotes {
    /** 设置键（Mac `MotivationalQuotes.enabledKey`），默认开启。 */
    const val ENABLED_KEY = "tasks.motivationalQuotes"
    const val ENABLED_DEFAULT = true

    val chinese: List<String> = listOf(
        "Deadline 在追杀你！快跑💨",
        "任务完成度：1% → 99%🤯",
        "再拖？DDL要咬人了！🦖",
        "你离「完成」只差一个「提交」🚀",
        "提醒：别躺了，起来肝！🛏️→💻",
        "「先玩5分钟」→ 5小时😱",
        "你的待办列表：📜🔥（烧起来了）",
        "今日任务：活着 + 搞定它💪",
        "DDL越近，手速越快⚡",
        "「我明天做」→ 经典flag🚩",
        "任务完成 ✔️ 奖励：睡大觉！😴",
        "检测到：你在焦虑🌀",
        "别刷手机了！📱→❌",
        "「最后亿分钟」⌛",
        "任务堆积如山？愚公移山！⛰️",
        "DDL是你的敌人？不，是动力！💥",
        "「我好了」→「我装的」😏",
        "今日成就：没放弃！🏆",
        "建议：先做最难的！🎯",
        "完成它！然后大喊：Next！🎤",
    )

    val english: List<String> = listOf(
        "The deadline’s hunting you down! Run! 💨",
        "Progress: 1% → 99% 🤯",
        "Keep stalling? The deadline will bite! 🦖",
        "Only one click away from “done” 🚀",
        "Reminder: get up, stop doomscrolling, start working 🛏️→💻",
        "“Five more minutes” → five hours later 😱",
        "Your to-do list is on fire 📜🔥",
        "Today’s quest: survive + finish it 💪",
        "Deadline approaching = faster typing ⚡",
        "“I’ll do it tomorrow” → classic procrastination 🚩",
        "Task done ✔️ Reward: a nap 😴",
        "System alert: anxiety detected 🌀",
        "Put down your phone! 📱→❌",
        "The final countdown ⌛",
        "Tasks stacked up? Time to move mountains ⛰️",
        "Deadline isn’t your enemy, it’s your fuel 💥",
        "“I’m ready” → translation: “I’m faking it” 😏",
        "Achievement unlocked: didn’t give up 🏆",
        "Pro tip: start with the hardest one 🎯",
        "Done! Now yell: Next! 🎤",
    )

    /** 按界面语言选语句表（Mac 按 `Bundle.main.preferredLocalizations`：英文界面用英文，否则中文）。 */
    fun current(language: AppLanguage = Strings.language): List<String> = if (language.isEnglish) english else chinese

    /**
     * 每次启动从随机一句开始（Mac `Int.random(in: 0..<1000)`，`MotivationalQuotes.swift:31`）。
     * 可写只为参考图测试：`window-tasks-*` 的参考图要注入 Mac 导出时的偏移（tests-shots §1.4）。
     */
    var offset: Int = Random.nextInt(1000)

    /** 第 `(floor(秒 / 60) + offset) % 数量` 句（`MotivationalQuotes.swift:33-36`）。 */
    fun quote(at: Instant, list: List<String> = current(), offset: Int = this.offset): String {
        if (list.isEmpty()) return ""
        val minute = Math.floorDiv(at.epochSecond, 60L)
        return list[Math.floorMod(minute + offset, list.size.toLong()).toInt()]
    }
}
