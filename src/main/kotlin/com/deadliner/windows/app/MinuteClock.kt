package com.deadliner.windows.app

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import kotlinx.coroutines.delay
import java.time.Clock
import java.time.Duration
import java.time.ZonedDateTime
import java.time.temporal.ChronoUnit

/** 界面用的时钟。离屏截图换成固定时钟（README「参考图的渲染参数」）。 */
val LocalClock = staticCompositionLocalOf<Clock> { Clock.systemDefaultZone() }

/**
 * 每分钟更新一次的「现在」：侧栏问候语、日期、角标和页面副标题都绑定到它，
 * 跨天或跨问候时段后自动刷新，不照搬 Mac「只在重绘时更新」的缺陷。
 */
@Composable
fun rememberMinuteTick(): ZonedDateTime {
    val clock = LocalClock.current
    var now by remember(clock) { mutableStateOf(ZonedDateTime.now(clock)) }
    LaunchedEffect(clock) {
        while (true) {
            val current = ZonedDateTime.now(clock)
            now = current
            val next = current.truncatedTo(ChronoUnit.MINUTES).plusMinutes(1)
            delay(Duration.between(current, next).toMillis().coerceAtLeast(1) + 20)
        }
    }
    return now
}
