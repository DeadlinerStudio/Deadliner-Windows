package com.deadliner.windows

import androidx.compose.ui.graphics.Color
import com.deadliner.windows.notifications.NotificationPort
import com.deadliner.windows.platform.ColorDialogs
import java.awt.Window
import java.util.concurrent.CopyOnWriteArrayList

/** 选色对话框的替身：返回 [result]（null 当作取消），并记下每次的当前色和 owner。 */
class FakeColorDialogs(var result: Color? = null) : ColorDialogs {
    val picks = mutableListOf<Pair<Color, Window?>>()

    override fun pick(initial: Color, owner: Window?): Color? {
        picks += initial to owner
        return result
    }
}

/** 系统通知的替身：按顺序记下调用（`refresh`、`refresh(force)`、`summary`、`authorize`），授权结果可以改。 */
class FakeNotificationPort(var authorized: Boolean = true, var denied: Boolean = false) : NotificationPort {
    val calls = CopyOnWriteArrayList<String>()

    override suspend fun requestAuthorization(): Boolean {
        calls += "authorize"
        return authorized
    }

    override suspend fun isDenied(): Boolean = denied

    override fun refresh(force: Boolean) {
        calls += if (force) "refresh(force)" else "refresh"
    }

    override fun scheduleDailySummary() {
        calls += "summary"
    }
}
