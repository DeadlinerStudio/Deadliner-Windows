package com.deadliner.windows.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density

/**
 * 显示大小（08 §9.9）：先把可用空间除以系数来排版，再整体放大系数倍，正好铺满、不出现横向滚动。
 * Compose 里换一个 density × 系数 的 Density 即可（与 Windows 自身的 DPI 缩放相乘）；字号缩放比例不变。
 * 只套在主窗口的侧栏和页面内容上；系数为 1 时不包装。
 */
@Composable
fun DisplayScaled(factor: Float, content: @Composable () -> Unit) {
    if (factor == 1f) {
        content()
        return
    }
    val density = LocalDensity.current
    CompositionLocalProvider(LocalDensity provides Density(density.density * factor, density.fontScale), content = content)
}

/**
 * 页面内容的「显示大小」系数（主窗口 `MainContent` 提供）。`PageScaffold` 只用它缩放页面主体和氛围光，
 * 头部条不缩放（Mac 只缩放 detail 内容，系统工具栏不缩放；DeadlinerApp.swift:332）。
 */
val LocalDisplayScaleFactor = compositionLocalOf { 1f }

/**
 * 窗口本身的 Density（未乘「显示大小」系数），由 `ModalLayer` 在窗口根部记下。菜单、悬停提示等系统级浮层用它，
 * 与 Mac 的系统菜单、tooltip 一样不随显示大小缩放；没有时用当前 Density。
 */
val LocalWindowDensity = staticCompositionLocalOf<Density?> { null }
