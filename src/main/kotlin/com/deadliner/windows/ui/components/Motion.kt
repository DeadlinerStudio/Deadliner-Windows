package com.deadliner.windows.ui.components

import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import com.deadliner.windows.platform.WindowsNative

/**
 * 减少动态效果：为 true 时界面直接显示动画的最终状态（弹窗不淡入淡出、彩带不播放等）。
 * 由 [com.deadliner.windows.theme.DeadlinerTheme] 按系统设置提供（Windows「动画效果」关闭 = 减少动态效果，
 * Mac 对应 `accessibilityReduceMotion`）；离屏截图固定为 true，画最终状态。
 */
val LocalReduceMotion = staticCompositionLocalOf { false }

/**
 * 系统的「减少动态效果」：Windows「动画效果」关闭时为 true。是快照状态：第一次用到时读一次，之后每次应用回到前台
 * （[com.deadliner.windows.app.AppModel.onActivated]）调 [refresh] 重读，变了 [LocalReduceMotion] 随之更新（Mac 的
 * `accessibilityReduceMotion` 是实时的）。做法同 [PlatformScrollbars]，不监听 `WM_SETTINGCHANGE`。只在 EDT 上读写。
 */
object SystemMotion {
    /** 读系统设置；测试里换成替身。 */
    internal var read: () -> Boolean = { !WindowsNative.clientAreaAnimationEnabled() }

    var reduceMotion: Boolean by mutableStateOf(read())
        private set

    /** 重读系统设置（回到前台时）。 */
    fun refresh() {
        val current = read()
        if (current != reduceMotion) reduceMotion = current
    }
}

/** SwiftUI `.easeInOut`（三次贝塞尔 0.42, 0, 0.58, 1）。 */
val SwiftEaseInOut = CubicBezierEasing(0.42f, 0f, 0.58f, 1f)

/** SwiftUI `.easeOut`（0, 0, 0.58, 1）。 */
val SwiftEaseOut = CubicBezierEasing(0f, 0f, 0.58f, 1f)
