package com.deadliner.windows.share

import com.deadliner.platform.PlatformIdentity
import com.deadliner.windows.core.SwiftText
import com.deadliner.windows.core.trimSwift
import com.deadliner.windows.core.trimSwiftSpaces
import com.deadliner.windows.i18n.tr
import com.deadliner.windows.stores.TaskDraft
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.ByteArrayOutputStream
import java.security.SecureRandom
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.ResolverStyle
import java.util.Base64
import java.util.Locale
import java.util.zip.Deflater
import java.util.zip.Inflater
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/**
 * 与安卓相同的任务分享链接（Mac `Features/Tasks/TaskShareLink.swift`；安卓 `DeadlinerURLScheme`，口令派生模式）：
 * `https://www.aritxonly.top/deadliner/share?v=1&k=1&m=pass&s=<salt>&i=<iters>&d=<payload>`。
 * 内容是安卓 `DDLItem` 的 JSON，经 raw DEFLATE 压缩、AES-256-GCM 加密（PBKDF2-HMAC-SHA256 由固定口令派生密钥）。
 * 默认分享完整 v1。用户确认后可生成 Android GeneratedDDL 的 HTTPS v6（仅名称、截止时间、备注）。
 * 只用于在设备之间传递一条任务，不经过同步，不改 Core。算法见规格业务规则 §17。
 *
 * PBKDF2 20 万次约几十毫秒：[encode] / [decode] 不要在 EDT 上调用。
 */
object TaskShareLink {
    const val PREFIX = "https://www.aritxonly.top/deadliner/share"
    const val LEGACY_PREFIX = "deadliner://share"
    private const val PASSPHRASE = "deadliner-2025"
    private const val VERSION = 1
    private const val ANDROID_VERSION = 6
    const val DEFAULT_ITERATIONS = 200_000

    /** 链接来自他人，解析前先限制规模：链接长度、密钥计算次数和解压后的大小（TaskShareLink.swift:18-21）。 */
    const val MAX_LINK_LENGTH = 16 * 1024
    const val MAX_ITERATIONS = 1_000_000
    const val MIN_ITERATIONS = 50_000
    const val MAX_PAYLOAD_BYTES = 256 * 1024

    enum class Format { V1, ANDROID_V6 }

    enum class LinkError(val key: String) {
        NOT_A_LINK("不是 Deadliner 的分享链接"),
        UNSUPPORTED("分享链接的版本不受支持"),
        CORRUPTED("分享链接解析错误"),
        TOO_LARGE("share.taskTooLarge"),
        NO_DEADLINE("这个任务没有有效的截止时间"),
        EMPTY_TITLE("标题不能为空"),

        /** 平台替换表把显示文字换成「…Windows 版暂时只能导入任务」。 */
        HABIT("这是习惯的分享链接，Mac 暂时只能导入任务");

        val message: String get() = tr(key)
    }

    class LinkException(val error: LinkError) : Exception(error.key) {
        override val message: String get() = error.message
    }

    /** 保留不完整前缀的识别与报错。带参数的链接只能指向实际的分享入口。 */
    fun isLink(text: String): Boolean {
        val trimmed = text.trimSwift()
        if ('?' !in trimmed) return trimmed.startsWith(PREFIX) || trimmed.startsWith(LEGACY_PREFIX)
        val endpoint = trimmed.substringBefore('?')
        return endpoint == PREFIX || endpoint == LEGACY_PREFIX
    }

    // MARK: - 安卓 DDLItem（Gson 默认字段名）

    @Serializable
    data class SubTask(
        val id: String,
        val content: String,
        @SerialName("is_completed") val isCompleted: Int,
        @SerialName("sort_order") val sortOrder: Int,
        @SerialName("created_at") val createdAt: String? = null,
    )

    /** 编码用的完整 `DDLItem`；默认值是 Mac 写出的固定值（TaskShareLink.swift:43-83）。 */
    @Serializable
    data class Item(
        val id: Long = -1,
        val name: String,
        val startTime: String,
        val endTime: String,
        val isCompleted: Boolean = false,
        val state: String = "ACTIVE",
        val completeTime: String = "",
        val note: String,
        val isArchived: Boolean = false,
        val isStared: Boolean = false,
        val type: String = "TASK",
        val habitCount: Int = 0,
        val habitTotalCount: Int = 0,
        val timeStamp: String,
        val subTasks: List<SubTask> = emptyList(),
    )

    /**
     * 解码只读 Mac 读的字段（TaskShareLink.swift:85-95 的自定义 `init(from:)`）：`name` 必须有；其余缺失或为 null 用默认值；
     * 类型不对（例如 `startTime` 是数字）整体失败。其他字段（安卓的 `"id":42` 等）忽略。
     */
    @Serializable
    private data class IncomingItem(
        val name: String,
        val startTime: String? = null,
        val endTime: String? = null,
        val note: String? = null,
        val isStared: Boolean? = null,
        val type: String? = null,
        val timeStamp: String? = null,
        val subTasks: List<SubTask>? = null,
    ) {
        fun toItem() = Item(
            name = name, startTime = startTime ?: "", endTime = endTime ?: "", note = note ?: "",
            isStared = isStared ?: false, type = type ?: "TASK", timeStamp = timeStamp ?: "", subTasks = subTasks ?: emptyList(),
        )
    }

    @Serializable
    private data class GeneratedDDL(val name: String, val dueTime: String, val note: String? = null)

    private val androidDate = DateTimeFormatter.ofPattern("uuuu-MM-dd HH:mm", Locale.ROOT)
        .withResolverStyle(ResolverStyle.STRICT)

    /** v6 使用严格的分钟精度本地时间，不能沿用 v1 的日期进位规则。 */
    internal fun androidItem(json: String): Item {
        val source = decoder.decodeFromString(GeneratedDDL.serializer(), json)
        val name = source.name.trimSwift()
        require(name.isNotEmpty() && source.dueTime.length == 16)
        val due = LocalDateTime.parse(source.dueTime, androidDate)
        require(due.year in 1..9999)
        return Item(name = name, startTime = "", endTime = due.toString(), note = source.note.orEmpty(), timeStamp = "")
    }

    private val encoder = Json { encodeDefaults = true; explicitNulls = false }
    private val decoder = Json { ignoreUnknownKeys = true }
    private val random = SecureRandom()

    // MARK: - 任务 ⇄ 链接

    /**
     * 生成分享链接（只包含名称、时间、备注、星标和子任务；完成状态不带过去，对方导入后是新任务）。
     * 名称去首尾空白；备注原样；没有开始时间时用 [now]；`timeStamp` = [now]（TaskShareLink.swift:101-130）。
     */
    fun encode(
        draft: TaskDraft, now: Instant = Instant.now(), zone: ZoneId = ZoneId.systemDefault(), format: Format = Format.V1,
    ): String {
        if (format == Format.ANDROID_V6) {
            val name = draft.title.trimSwift()
            if (name.isBlank()) throw LinkException(LinkError.EMPTY_TITLE)
            val deadline = draft.dueAt?.atZone(zone)?.takeIf { it.year in 1..9999 }
                ?: throw LinkException(LinkError.NO_DEADLINE)
            val item = GeneratedDDL(name, androidDate.format(deadline), draft.note)
            return seal(encoder.encodeToString(GeneratedDDL.serializer(), item).encodeToByteArray(), ANDROID_VERSION)
        }
        val item = Item(
            name = draft.title.trimSwift(),
            startTime = localString(draft.startAt ?: now, zone),
            endTime = draft.dueAt?.let { localString(it, zone) } ?: "",
            note = draft.note,
            isStared = draft.isStarred,
            timeStamp = localString(now, zone),
            subTasks = draft.subtasks.mapIndexed { index, sub -> SubTask(sub.id, sub.content, if (sub.isCompleted) 1 else 0, index) },
        )
        return seal(item)
    }

    /** 把一条 `DDLItem` 加密成链接：随机 salt 与 nonce，参数顺序固定（TaskShareLink.swift:113-129）。 */
    internal fun seal(item: Item): String = seal(encoder.encodeToString(Item.serializer(), item).encodeToByteArray(), VERSION)

    private fun seal(json: ByteArray, version: Int): String {
        if (json.size > MAX_PAYLOAD_BYTES) throw LinkException(LinkError.TOO_LARGE)
        val compressed = deflate(json)
        // The envelope contributes 1 version byte, 12 nonce bytes and 16 GCM tag bytes.
        // Header and URL-safe base64 are ASCII, so length equals UTF-8 bytes.
        val salt = randomBytes(16)
        val saltB64 = base64url(salt)
        val aad = "v=$version&k=1&m=pass&s=$saltB64&i=$DEFAULT_ITERATIONS".toByteArray(Charsets.UTF_8)
        val prefix = "$PREFIX?v=$version&k=1&m=pass&s=$saltB64&i=$DEFAULT_ITERATIONS&d="
        val tokenLength = ((compressed.size + 1 + 12 + 16) * 4 + 2) / 3
        if (prefix.length + tokenLength > MAX_LINK_LENGTH) throw LinkException(LinkError.TOO_LARGE)
        val nonce = randomBytes(12)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply {
            init(Cipher.ENCRYPT_MODE, SecretKeySpec(deriveKey(salt, DEFAULT_ITERATIONS), "AES"), GCMParameterSpec(128, nonce))
            updateAAD(aad)
        }
        // JDK 的 GCM 输出就是「密文 ‖ tag」，直接接在版本字节和 nonce 后面。
        val sealed = cipher.doFinal(compressed)
        val envelope = byteArrayOf(version.toByte()) + nonce + sealed
        return prefix + base64url(envelope)
    }

    /**
     * 解析分享链接，得到可以在编辑器中打开的新任务草稿（还没有保存）：没有 id，子任务换新 id、按 `sort_order` 稳定排序。
     * 失败抛 [LinkException]（TaskShareLink.swift:133-147）。
     */
    fun decode(link: String, zone: ZoneId = ZoneId.systemDefault(), newId: () -> String = PlatformIdentity::newId): TaskDraft {
        val item = decodeItem(link)
        if (item.type.uppercase(Locale.ROOT) == "HABIT") throw LinkException(LinkError.HABIT)
        return TaskDraft(
            title = item.name,
            note = item.note,
            startAt = parseLocal(item.startTime, zone),
            dueAt = parseLocal(item.endTime, zone),
            isStarred = item.isStared,
            // 新任务的子任务用新的 ID，避免与原设备上的子任务冲突。
            subtasks = item.subTasks.sortedBy { it.sortOrder }.map { TaskDraft.Subtask(newId(), it.content, it.isCompleted != 0) },
        )
    }

    /** 校验并解密，得到 `DDLItem`（TaskShareLink.swift:149-173）。 */
    fun decodeItem(link: String): Item {
        val text = link.trimSwift()
        if (!isLink(text)) throw LinkException(LinkError.NOT_A_LINK)
        if (text.toByteArray(Charsets.UTF_8).size > MAX_LINK_LENGTH) throw LinkException(LinkError.CORRUPTED)
        val query = queryItems(text) ?: throw LinkException(LinkError.CORRUPTED)
        fun value(name: String): String? = query.firstOrNull { it.first == name }?.second
        val v = value("v")?.let(SwiftText::parseInt)
        if (v == null || (v != VERSION && v != ANDROID_VERSION) || value("m") != "pass" ||
            (v == ANDROID_VERSION && !text.startsWith("$PREFIX?"))) throw LinkException(LinkError.UNSUPPORTED)
        if (v == ANDROID_VERSION) {
            // v1 保持原有的首次取值、缺省回退行为。v6 与 Android 一样拒绝歧义的头部。
            val names = HashSet<String>()
            if ('#' in text || query.any { (key, raw) ->
                    !names.add(key) || ((key == "k" || key == "i") && raw?.let(SwiftText::parseInt) == null)
                }) throw LinkException(LinkError.CORRUPTED)
        }
        val kid = value("k")?.let(SwiftText::parseInt) ?: 1
        val iterations = value("i")?.let(SwiftText::parseInt) ?: DEFAULT_ITERATIONS
        if (iterations < MIN_ITERATIONS || iterations > MAX_ITERATIONS) throw LinkException(LinkError.CORRUPTED)
        val saltB64 = value("s") ?: throw LinkException(LinkError.CORRUPTED)
        val salt = fromBase64url(saltB64) ?: throw LinkException(LinkError.CORRUPTED)
        val envelope = value("d")?.let(::fromBase64url) ?: throw LinkException(LinkError.CORRUPTED)
        if (envelope.size <= 1 + 12 + 16 || envelope[0] != v.toByte()) throw LinkException(LinkError.CORRUPTED)
        val aad = "v=$v&k=$kid&m=pass&s=$saltB64&i=$iterations".toByteArray(Charsets.UTF_8)
        return try {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply {
                init(Cipher.DECRYPT_MODE, SecretKeySpec(deriveKey(salt, iterations), "AES"), GCMParameterSpec(128, envelope, 1, 12))
                updateAAD(aad)
            }
            val compressed = cipher.doFinal(envelope, 13, envelope.size - 13)
            val json = inflate(compressed, MAX_PAYLOAD_BYTES).decodeToString(throwOnInvalidSequence = true)
            if (v == ANDROID_VERSION) androidItem(json) else decoder.decodeFromString(IncomingItem.serializer(), json).toItem()
        } catch (e: Exception) {
            throw LinkException(LinkError.CORRUPTED)
        }
    }

    // MARK: - 压缩

    /** raw DEFLATE（RFC 1951，无 zlib 头；Apple `COMPRESSION_ZLIB` 也是这种）。 */
    fun deflate(data: ByteArray): ByteArray {
        val deflater = Deflater(Deflater.DEFAULT_COMPRESSION, true)
        try {
            deflater.setInput(data)
            deflater.finish()
            val out = ByteArrayOutputStream()
            val buffer = ByteArray(4096)
            while (!deflater.finished()) {
                val n = deflater.deflate(buffer)
                out.write(buffer, 0, n)
            }
            return out.toByteArray()
        } finally {
            deflater.end()
        }
    }

    /**
     * 解压原始 DEFLATE 数据。超过 [limit] 字节、数据不完整或解出 0 字节时视为损坏（避免小链接解压出巨大内容；
     * TaskShareLink.swift:176-188）。
     */
    fun inflate(data: ByteArray, limit: Int): ByteArray {
        if (data.isEmpty()) throw LinkException(LinkError.CORRUPTED)
        val inflater = Inflater(true)
        try {
            // nowrap 模式要求输入末尾多一个填充字节（java.util.zip.Inflater 文档）。
            inflater.setInput(data + 0.toByte())
            val out = ByteArrayOutputStream()
            val buffer = ByteArray(8192)
            while (!inflater.finished()) {
                val n = inflater.inflate(buffer)
                if (n == 0 && (inflater.needsInput() || inflater.needsDictionary())) throw LinkException(LinkError.CORRUPTED)
                out.write(buffer, 0, n)
                if (out.size() > limit) throw LinkException(LinkError.CORRUPTED)
            }
            if (out.size() == 0) throw LinkException(LinkError.CORRUPTED)
            return out.toByteArray()
        } catch (e: java.util.zip.DataFormatException) {
            throw LinkException(LinkError.CORRUPTED)
        } finally {
            inflater.end()
        }
    }

    // MARK: - 时间（安卓 LocalDateTime.toString()，无时区）

    /** `yyyy-MM-ddTHH:mm`，秒不为 0 时再加 `:ss`（不带小数；TaskShareLink.swift:208-213）。 */
    fun localString(at: Instant, zone: ZoneId = ZoneId.systemDefault()): String {
        val t = LocalDateTime.ofInstant(at, zone)
        val text = String.format(Locale.ROOT, "%04d-%02d-%02dT%02d:%02d", t.year, t.monthValue, t.dayOfMonth, t.hour, t.minute)
        return if (t.second != 0) text + String.format(Locale.ROOT, ":%02d", t.second) else text
    }

    /**
     * 解析 `y-m-dTH:m[:s(.小数)]`（TaskShareLink.swift:215-223，快速添加的截止时间也用它）：
     * 去空格/制表符后按 `T` 拆（省略空段），恰好两段；日期段按 `-` 拆出恰好 3 个整数；时间段按 `:` 拆至少两段，
     * 前两段是整数；第 3 段按小数读、向零取整，读不出按 0（不判失败）。
     * 分量越界按 Foundation `Calendar.date(from:)` 的宽松换算进位（`02-30` → 3 月 2 日、`25:00` → 次日 1 点），
     * 这一点没有在 Mac 上实测（core-api §5 第 7 条）。
     */
    fun parseLocal(text: String, zone: ZoneId = ZoneId.systemDefault()): Instant? {
        val parts = SwiftText.split(text.trimSwiftSpaces(), 'T')
        if (parts.size != 2) return null
        val day = SwiftText.split(parts[0], '-').mapNotNull(SwiftText::parseInt)
        val time = SwiftText.split(parts[1], ':')
        if (day.size != 3 || time.size < 2) return null
        val hour = SwiftText.parseInt(time[0]) ?: return null
        val minute = SwiftText.parseInt(time[1]) ?: return null
        val second = if (time.size > 2) time[2].toDoubleOrNull()?.takeIf { it.isFinite() }?.toLong() ?: 0L else 0L
        return lenientLocal(day[0], day[1], day[2], hour.toLong(), minute.toLong(), second, zone)
    }

    /** Foundation `Calendar.date(from: DateComponents)` 式的宽松组装；年份超出 `java.time` 范围时为 null。 */
    internal fun lenientLocal(year: Int, month: Int, day: Int, hour: Long, minute: Long, second: Long, zone: ZoneId): Instant? = try {
        LocalDateTime.of(year, 1, 1, 0, 0)
            .plusMonths(month - 1L).plusDays(day - 1L)
            .plusHours(hour).plusMinutes(minute).plusSeconds(second)
            .atZone(zone).toInstant()
    } catch (e: java.time.DateTimeException) {
        null
    } catch (e: ArithmeticException) {
        null
    }

    // MARK: - 链接参数

    /**
     * Swift `URLComponents.queryItems`：去掉 `#` 之后的部分，取第一个 `?` 之后，按 `&` 拆，每项按第一个 `=` 拆成名字和值
     * （没有 `=` 时值为 null），百分号解码但 `+` 不变成空格。百分号编码不合法时返回 null（`URLComponents(string:)` 失败）。
     */
    internal fun queryItems(url: String): List<Pair<String, String?>>? {
        val noFragment = url.substringBefore('#')
        val start = noFragment.indexOf('?')
        if (start < 0) return emptyList()
        val query = noFragment.substring(start + 1)
        if (query.isEmpty()) return emptyList()
        return query.split('&').map { pair ->
            val eq = pair.indexOf('=')
            val name = percentDecode(if (eq < 0) pair else pair.substring(0, eq)) ?: return null
            val value = if (eq < 0) null else percentDecode(pair.substring(eq + 1)) ?: return null
            name to value
        }
    }

    private fun percentDecode(text: String): String? {
        if ('%' !in text) return text
        val bytes = ByteArrayOutputStream()
        var i = 0
        while (i < text.length) {
            if (text[i] == '%') {
                if (i + 2 >= text.length) return null
                val hi = Character.digit(text[i + 1], 16)
                val lo = Character.digit(text[i + 2], 16)
                if (hi < 0 || lo < 0) return null
                bytes.write(hi * 16 + lo)
                i += 3
            } else {
                val next = text.indexOf('%', i).let { if (it < 0) text.length else it }
                bytes.write(text.substring(i, next).toByteArray(Charsets.UTF_8))
                i = next
            }
        }
        return String(bytes.toByteArray(), Charsets.UTF_8)
    }

    // MARK: - 加密细节

    private fun deriveKey(salt: ByteArray, iterations: Int): ByteArray =
        SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
            .generateSecret(PBEKeySpec(PASSPHRASE.toCharArray(), salt, iterations, 256))
            .encoded

    private fun randomBytes(count: Int): ByteArray = ByteArray(count).also(random::nextBytes)

    /** 标准 Base64 后 `+`→`-`、`/`→`_`、去掉 `=`。 */
    fun base64url(data: ByteArray): String = Base64.getUrlEncoder().withoutPadding().encodeToString(data)

    /**
     * 照 Mac（TaskShareLink.swift:253-257）：先 `-`→`+`、`_`→`/`，补 `=` 到 4 的倍数，再用**标准**解码器
     * （所以带 `+`、`/` 的值也能解）。解不出返回 null。
     */
    fun fromBase64url(text: String): ByteArray? {
        var base = text.replace('-', '+').replace('_', '/')
        base += "=".repeat((4 - base.length % 4) % 4)
        return try {
            Base64.getDecoder().decode(base)
        } catch (e: IllegalArgumentException) {
            null
        }
    }
}
