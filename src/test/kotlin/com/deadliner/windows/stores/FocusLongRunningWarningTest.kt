package com.deadliner.windows.stores

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.deadliner.domain.focus.FocusTimerCommand
import com.deadliner.domain.focus.FocusTimerMode
import com.deadliner.domain.focus.FocusTimerWarning
import com.deadliner.windows.PinnedSystemFormats
import com.deadliner.windows.TestCore
import com.deadliner.windows.core.DesktopCoreContainer
import com.deadliner.windows.i18n.AppLanguage
import com.deadliner.windows.i18n.Strings
import com.deadliner.windows.theme.AppearancePrefs
import com.deadliner.windows.theme.DeadlinerTheme
import com.deadliner.windows.theme.Tokens
import com.deadliner.windows.ui.focus.FocusRunningView
import com.deadliner.windows.ui.today.TodaySample
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.jetbrains.skia.Bitmap
import java.time.Instant
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * 矩阵 435（规格 04「计时超过 12 小时提示」）：43 199 秒没有提示、43 200 秒起是 LONG_RUNNING，计时窗里这一行用系统橙色
 * （Mac FocusTimerViews.swift:176 `.foregroundStyle(.orange)`；浅色 #FF8D28、深色 #FF9230）。
 * 原先只有 build/ 下的探针（optimization-20261212 notifications/boundary、warnings），这里改成常驻测试（security-tests-docs/2）。
 */
@Suppress("DEPRECATION") // Core 的 JVM 签名用的是 kotlinx.datetime.Instant
class FocusLongRunningWarningTest {
    private lateinit var core: DesktopCoreContainer
    private var previousLanguage = Strings.language

    @BeforeTest
    fun setUp() {
        previousLanguage = Strings.language
        Strings.language = AppLanguage.ZH_HANS
        core = TestCore.open()
    }

    @AfterTest
    fun tearDown() {
        core.close()
        Strings.language = previousLanguage
    }

    private fun coreAt(instant: Instant) = kotlinx.datetime.Instant.fromEpochMilliseconds(instant.toEpochMilli())

    /** Core 按给定时间核对：43 199 秒无提示，43 200、43 201 秒是 LONG_RUNNING。 */
    @Test
    fun warningStartsAtExactlyTwelveHours() = runBlocking<Unit> {
        val id = TaskCommands(core.database) {}.save(TaskDraft(title = "警告阈值"))
        val origin = Instant.now().minusSeconds(13 * 3_600L)
        val timer = core.database.createFocusTimerService()
        timer.execute(FocusTimerCommand.Start(id, FocusTimerMode.STOPWATCH, null), coreAt(origin))
        suspend fun warningAt(seconds: Long): FocusTimerWarning? {
            val result = timer.execute(FocusTimerCommand.Reconcile, coreAt(origin.plusSeconds(seconds)))
            assertNotNull(result.snapshot, "still running at $seconds s")
            return result.snapshot?.warning ?: result.warning
        }
        assertNull(warningAt(43_199))
        assertEquals(FocusTimerWarning.LONG_RUNNING, warningAt(43_200))
        assertEquals(FocusTimerWarning.LONG_RUNNING, warningAt(43_201))
        // 不足 1 秒的部分按整秒截断：43 199.999 秒仍无提示。
        assertNull(timer.execute(FocusTimerCommand.Reconcile, coreAt(origin.plusMillis(43_199_999))).snapshot?.warning)
    }

    /** 计时窗的 Store 用系统时钟：差 10 秒到 12 小时无提示，刚过 12 小时显示「已经专注很久了，记得结束计时」。 */
    @Test
    fun storeShowsTheWarningTextOnlyFromTwelveHours() = runBlocking<Unit> {
        for ((ago, expected) in listOf(43_190L to null, 43_200L to "已经专注很久了，记得结束计时")) {
            TestCore.open().use { fresh ->
                val id = TaskCommands(fresh.database) {}.save(TaskDraft(title = "长时专注"))
                fresh.database.createFocusTimerService().execute(
                    FocusTimerCommand.Start(id, FocusTimerMode.STOPWATCH, null), coreAt(Instant.now().minusSeconds(ago)),
                )
                FocusTimerStore(fresh.database).use { store ->
                    store.start()
                    val state = withTimeout(5_000) { store.state.first { it.isLoaded && !it.isBusy && it.running != null } }
                    assertEquals(expected, state.warning, "started ${ago}s ago")
                }
            }
        }
    }

    /**
     * 画计时窗（中英文、浅色深色）：长时警告和「通知未开启」警告的字和图标都是系统橙色；不显示警告时没有这种颜色。
     * 长时警告画在正计时上（13 小时），「通知未开启」画在倒计时上。
     */
    @Test
    fun warningRowIsSystemOrangeInBothSchemes() {
        val long = TodaySample.running().copy(isCountdown = false, elapsedSeconds = 13L * 3_600, remainingSeconds = null, plannedSeconds = null)
        val countdown = TodaySample.running()
        val cases = listOf(FocusTimerWarning.LONG_RUNNING to long, FocusTimerWarning.ALARM_UNAVAILABLE to countdown)
        for (language in AppLanguage.entries) for ((kind, running) in cases) for ((dark, mac) in listOf(false to 0xFF8D28, true to 0xFF9230)) {
            Strings.language = language
            assertEquals(mac, Tokens.SystemColors.of(dark).orange.toArgb() and 0xFFFFFF, "token orange (dark=$dark)")
            val with = orangePixels(running, FocusTimerStore.warningText(kind), dark, mac)
            val without = orangePixels(running, null, dark, mac)
            assertEquals(0, without, "no orange without a warning ($language $kind dark=$dark)")
            assertTrue(with > 40, "orange pixels with warning: $with ($language $kind dark=$dark)")
        }
    }

    /** 计时窗（320×380，2x）里正好是 [rgb] 的像素数。 */
    private fun orangePixels(running: FocusTimerStore.Running, warning: String?, dark: Boolean, rgb: Int): Int = PinnedSystemFormats.pinned {
        val scene = ImageComposeScene(640, 760, Density(2f)) {
            DeadlinerTheme(AppearancePrefs(), systemDark = dark, reduceMotion = true) {
                Box(Modifier.fillMaxSize().background(if (dark) Color.Black else Color.White)) {
                    FocusRunningView(running, Modifier.fillMaxSize().padding(20.dp), warning)
                }
            }
        }
        try {
            scene.render().close()
            scene.render().use { image -> Bitmap.makeFromImage(image) }.use { bitmap ->
                var n = 0
                for (y in 0 until bitmap.height) for (x in 0 until bitmap.width) if (bitmap.getColor(x, y) and 0xFFFFFF == rgb) n++
                n
            }
        } finally {
            scene.close()
        }
    }
}
