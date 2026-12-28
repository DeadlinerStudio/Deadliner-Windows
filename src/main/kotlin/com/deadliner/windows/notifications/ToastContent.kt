package com.deadliner.windows.notifications

import com.deadliner.windows.i18n.tr
import kotlinx.coroutines.CancellationException
import java.net.URLDecoder
import java.net.URLEncoder
import java.nio.charset.StandardCharsets.UTF_8
import java.security.MessageDigest
import java.time.Instant
import java.util.HexFormat

internal data class ToastReceipt(val group: String, val tag: String, val signature: String, val at: Instant)
internal enum class ToastSetting {
    ENABLED, DISABLED, UNKNOWN, UNAVAILABLE;

    // B1 仅在通知中心可用、系统未提供开关状态时允许默认通过。
    val allowsNotifications get() = this == ENABLED || this == UNKNOWN
}

internal interface ToastCenter : AutoCloseable {
    fun setting(): ToastSetting
    fun pending(): List<ToastReceipt>
    fun remove(receipts: Collection<ToastReceipt>)
    fun schedule(item: PlannedToast)
    fun show(item: PlannedToast)
    override fun close() {}
}

internal data class ToastArguments(
    val kind: String,
    val uid: String,
    val action: String? = null,
    val body: String = "",
    val title: String? = null,
) {
    fun encode(): String = buildString {
        append("kind=").append(escaped(kind)).append("&ownerUid=").append(escaped(uid))
        action?.let { append("&action=").append(escaped(it)) }
        if (body.isNotEmpty()) append("&body=").append(escaped(body))
        title?.let { append("&title=").append(escaped(it)) }
    }

    companion object {
        private fun escaped(value: String) = URLEncoder.encode(value, UTF_8)
        fun parse(arguments: String): ToastArguments? {
            if (arguments.length > 16_384) return null
            val values = mutableMapOf<String, String>()
            for (field in arguments.split('&')) {
                val key = field.substringBefore('=')
                if (key !in setOf("kind", "ownerUid", "action", "body", "title")) continue
                if ('=' !in field || key in values) return null
                val value = try { URLDecoder.decode(field.substringAfter('='), UTF_8) } catch (_: IllegalArgumentException) { return null }
                values[key] = value
            }
            val kind = values["kind"]?.takeIf(String::isNotEmpty) ?: return null
            return ToastArguments(kind, values["ownerUid"].orEmpty(), values["action"], values["body"].orEmpty(), values["title"])
        }
    }
}

internal object ToastContent {
    private fun hash(value: String, length: Int): String =
        HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value.toByteArray(UTF_8))).take(length)

    fun tag(id: String): String = if (id.length <= 64 && id.none { it.isISOControl() }) id else hash(id, 32)

    fun receipt(item: PlannedToast): ToastReceipt {
        // 刷新旧版未送达的任务提醒，使「稍后提醒」参数包含原标题。
        val version = if (item.taskActions && item.uid.isNotEmpty()) "2" else "1"
        val fields = listOf(version, item.id, item.at.epochSecond.toString(), item.title, item.body, item.kind, item.uid)
        return ToastReceipt(item.group.key, tag(item.id), hash(fields.joinToString("\u001F"), 16), item.at)
    }

    fun xml(item: PlannedToast): String {
        val arguments = ToastArguments(item.kind, item.uid)
        fun compose(titleLimit: Int, bodyLimit: Int): String = buildString {
            val title = clean(item.title, titleLimit)
            val body = clean(item.body, bodyLimit)
            append("<toast launch=\"").append(xmlText(arguments.encode())).append("\"")
            if (item.taskActions) append(" useButtonStyle=\"true\"")
            append("><visual><binding template=\"ToastGeneric\"><text hint-maxLines=\"1\">")
            append(xmlText(title.ifEmpty { " " })).append("</text><text>")
            append(xmlText(body)).append("</text></binding></visual>")
            if (item.taskActions) {
                append("<actions>")
                for ((action, label) in listOf("complete" to "完成", "later" to "稍后提醒", "delete" to "删除")) {
                    val actionArguments = if (action == "later" && item.uid.isNotEmpty()) {
                        arguments.copy(action = action, body = body, title = title)
                    } else arguments.copy(action = action)
                    append("<action content=\"").append(xmlText(tr(label))).append("\" activationType=\"foreground\" arguments=\"")
                    append(xmlText(actionArguments.encode())).append("\"")
                    if (action == "delete") append(" hint-buttonStyle=\"Critical\"")
                    append("/>")
                }
                append("</actions>")
            }
            append("<audio src=\"ms-winsoundevent:Notification.Default\"/></toast>")
        }
        // WinRT limits payload bytes. Long external titles remain valid XML, including supplementary characters.
        var limit = 600
        var xml = compose(200, limit)
        while (xml.toByteArray(UTF_8).size > 5000 && limit > 8) {
            limit /= 2
            xml = compose(minOf(200, limit), limit)
        }
        return xml
    }

    private fun clean(value: String, limit: Int): String = buildString {
        value.codePoints().filter { it == 9 || it == 10 || it == 13 || it in 0x20..0xD7FF || it in 0xE000..0xFFFD || it in 0x10000..0x10FFFF }
            .limit(limit.toLong()).forEach { appendCodePoint(it) }
    }

    private fun xmlText(value: String): String = value.replace("&", "&amp;").replace("<", "&lt;")
        .replace(">", "&gt;").replace("\"", "&quot;").replace("'", "&apos;")
}

/** Replace future entries in one group. Report partial failure without skipping independent reminders. */
internal fun ToastCenter.reconcile(
    group: ToastGroup, desired: List<PlannedToast>, now: Instant, upsertOnly: Boolean = false,
    isCurrent: () -> Boolean = { true },
): Boolean {
    val wanted = desired.filter { it.at > now }.associateBy { ToastContent.tag(it.id) }
    val existing = pending().filter { it.group == group.key && it.at > now }.groupBy { it.tag }
    val toRemove = mutableListOf<ToastReceipt>()
    val toAdd = wanted.toMutableMap()
    for ((tag, entries) in existing) {
        val item = wanted[tag]
        if (item == null && upsertOnly) continue
        val signature = item?.let(ToastContent::receipt)?.signature
        var found = false
        for (old in entries) {
            if (!found && old.signature == signature) {
                found = true
                toAdd.remove(tag)
            } else toRemove += old
        }
    }
    // A native pending() query can return long after a newer refresh cancelled this job.
    if (!isCurrent()) return false
    if (toRemove.isNotEmpty()) remove(toRemove)
    var applied = true
    toAdd.values.forEach { item ->
        if (!isCurrent()) return false
        try { schedule(item) }
        catch (e: CancellationException) { throw e }
        catch (e: Exception) {
            applied = false
            System.err.println("[WARN][notifications] schedule failed: ${e.javaClass.simpleName}")
        }
    }
    return applied
}
