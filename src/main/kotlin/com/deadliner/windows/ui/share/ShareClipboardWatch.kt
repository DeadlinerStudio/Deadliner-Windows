package com.deadliner.windows.ui.share

import com.deadliner.windows.core.trimSwift
import com.deadliner.windows.platform.WindowsNative
import com.deadliner.windows.share.ShareClipboard
import com.deadliner.windows.share.TaskShareLink

/**
 * 回到前台时自动识别剪贴板里的分享链接（Mac `AppModel.checkPasteboardForShareLink`，`App/AppModel.swift:180-199`；
 * 设置 `share.detectClipboard`，默认关，A26 a）。
 *
 * 照 Mac 用剪贴板的**变更序号**判断「剪贴板变过没有」（Mac `changeCount`，Windows `GetClipboardSequenceNumber`，
 * quickadd-capture §4.7/§4.8），序号没变就不读内容：
 * - 应用创建时（不管开关开没开）记下当时的序号（[markSeen]，AppModel.swift:65），启动前就在剪贴板里的链接不识别，
 *   之后才打开开关时也一样；
 * - 序号变了先记下新序号再读（AppModel.swift:185），读失败（剪贴板被占用）也不会让同一内容下次再弹；
 *   重新复制同一条链接序号也会变，会再识别一次（与 Mac 相同）；
 * - 「从剪贴板导入分享链接」（Ctrl+Shift+V）也记下序号（AppModel.swift:170），之后回到前台不再重复弹出；
 * - 有待确认的分享时不记序号、不处理，等确认框关掉后下一次回到前台再看（AppModel.swift:183）；
 * - 本机刚复制出去的链接跳过（Mac `TaskShareLink.lastCopied`）。
 * 开关关着时不读剪贴板。Mac 15.4+ 先用不读内容的检测判断是不是网址，Windows 读剪贴板没有权限提示，序号变了直接读文字。
 *
 * 取不到序号时（非 Windows 的开发机）退回按文字判断：只在允许读内容时记基准，读不到文字（被占用、没有文字）当作没变。
 *
 * @param sequenceNumber 剪贴板变更序号，取不到时为 null（测试换成替身）。
 * @param readText 剪贴板里的文字，没有或读失败时为 null（测试换成替身）。
 */
class ShareClipboardWatch(
    private val sequenceNumber: () -> Long? = WindowsNative::clipboardSequenceNumber,
    private val readText: () -> String? = ShareClipboard::readText,
) {
    private var seenSequence: Long? = null

    // 退回方案（没有序号时）的基准文字。
    private var seenText: String? = null
    private var hasSeenText = false

    /**
     * 把剪贴板当前的状态记为「看过」：应用创建时、手动导入时调用。有序号时只记序号、不读内容；
     * 没有序号时读文字作基准，[allowRead] 为 false（开关关着启动）时不读。
     */
    fun markSeen(allowRead: Boolean = true) {
        val sequence = sequenceNumber()
        if (sequence != null) {
            seenSequence = sequence
        } else if (allowRead) {
            readText()?.let {
                seenText = it
                hasSeenText = true
            }
        }
    }

    /**
     * 回到前台时检查一次；返回要解析的链接（已去首尾空白），没有时为 null。
     * @param enabled `share.detectClipboard`；@param hasPendingShare 已有待确认的分享；@param lastCopied 本机刚复制的链接。
     */
    fun poll(enabled: Boolean, hasPendingShare: Boolean, lastCopied: String?): String? {
        if (!enabled) return null
        val sequence = sequenceNumber()
        val text = if (sequence != null) {
            if (sequence == seenSequence || hasPendingShare) return null
            seenSequence = sequence
            readText().also {
                // 读的时候，延迟提供数据的程序（或系统换算文字格式）可能又让序号加 1：读完再记一次，免得下次把同一内容当成新的。
                sequenceNumber()?.let { after -> seenSequence = after }
            }
        } else {
            val current = readText() ?: return null
            if ((hasSeenText && current == seenText) || hasPendingShare) return null
            seenText = current
            hasSeenText = true
            current
        }
        val link = text?.takeIf(TaskShareLink::isLink)?.trimSwift() ?: return null
        return link.takeUnless { it == lastCopied }
    }

    companion object {
        /** 设置 key（与 Mac `ShareLinkSettings.detectClipboardKey` 相同）。 */
        const val SETTING_KEY = "share.detectClipboard"
    }
}
