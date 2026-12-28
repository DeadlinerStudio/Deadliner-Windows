package com.deadliner.windows.core

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.longOrNull
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.NoSuchFileException
import java.nio.file.Path

/**
 * 设置存为数据目录下的 `settings.json`，key 和默认值与 Mac 的 UserDefaults 相同。
 * 不用 `java.util.prefs`：它在 Mac 上写进 `~/Library/Preferences`、在 Windows 上写进注册表，都在数据目录以外。
 * 每次修改都整份原子写入（[AtomicFiles]）；几个 key 要一起改时用 [edit]。写文件失败时抛异常，值和 [revision] 都不变，可以原样再存一次。
 * 内容损坏的文件移到 `settings.json.corrupt`，从空设置开始；读不了（权限、被占用）时文件原样留着，构造函数抛 [IOException]
 * （从空设置开始会换掉设备 ID、丢掉同步设置）。
 * [revision] 每次有值变化时加 1，界面收集它来重新读取设置（对应 Mac 的 `@AppStorage` 自动刷新）。
 */
class SettingsStore(private val file: Path) {
    private val lock = Any()
    private var values: Map<String, JsonElement> = load()
    private val _revision = MutableStateFlow(0L)
    val revision: StateFlow<Long> = _revision.asStateFlow()

    fun string(key: String): String? = primitive(key)?.takeIf { it.isString }?.content
    fun boolean(key: String, default: Boolean): Boolean = primitive(key)?.booleanOrNull ?: default
    fun long(key: String, default: Long): Long = primitive(key)?.longOrNull ?: default
    fun int(key: String, default: Int): Int = primitive(key)?.longOrNull?.takeIf { it in Int.MIN_VALUE..Int.MAX_VALUE }?.toInt() ?: default
    fun double(key: String, default: Double): Double = primitive(key)?.doubleOrNull?.takeIf(Double::isFinite) ?: default
    fun contains(key: String): Boolean = synchronized(lock) { key in values }

    fun putString(key: String, value: String?) = put(key, value?.let(::JsonPrimitive))
    fun putBoolean(key: String, value: Boolean) = put(key, JsonPrimitive(value))
    fun putLong(key: String, value: Long) = put(key, JsonPrimitive(value))
    fun putInt(key: String, value: Int) = put(key, JsonPrimitive(value))
    fun putDouble(key: String, value: Double) = put(key, finiteNumber(value))
    fun remove(key: String) = put(key, null)

    /**
     * 一次改多个 key：一起落盘，[revision] 只加 1（都没有变化时不写、不加）。[block] 抛异常时一个都不改。
     * 例如同步设置的四个 key（中途退出不会只写一半）、`SettingsCategory.requestOpen` 的两个 key。
     */
    fun edit(block: Editor.() -> Unit) = apply(Editor().apply(block).changes)

    /** [edit] 里的写入；只记下来，[edit] 结束时才生效（在里面读到的还是旧值）。 */
    class Editor internal constructor() {
        internal val changes = LinkedHashMap<String, JsonElement?>()

        fun putString(key: String, value: String?) = put(key, value?.let(::JsonPrimitive))
        fun putBoolean(key: String, value: Boolean) = put(key, JsonPrimitive(value))
        fun putLong(key: String, value: Long) = put(key, JsonPrimitive(value))
        fun putInt(key: String, value: Int) = put(key, JsonPrimitive(value))
        fun putDouble(key: String, value: Double) = put(key, finiteNumber(value))
        fun remove(key: String) = put(key, null)

        private fun put(key: String, value: JsonElement?) {
            changes[key] = value
        }
    }

    private fun primitive(key: String): JsonPrimitive? = synchronized(lock) {
        (values[key] as? JsonPrimitive)?.takeUnless { it is JsonNull }
    }

    private fun put(key: String, value: JsonElement?) = apply(mapOf(key to value))

    private fun apply(changes: Map<String, JsonElement?>) = synchronized(lock) {
        val effective = changes.filter { (key, value) -> values[key] != value }
        if (effective.isEmpty()) return@synchronized
        // 先落盘再生效：写失败时内存里还是旧值，再存一次同样的值不会被当成「没有变化」。
        val next = values.toMutableMap()
        effective.forEach { (key, value) -> if (value == null) next.remove(key) else next[key] = value }
        persist(next)
        values = next
        _revision.value += 1
    }

    private fun persist(values: Map<String, JsonElement>) {
        Files.createDirectories(file.parent)
        AtomicFiles.writeString(file, json.encodeToString(JsonObject.serializer(), JsonObject(values.toSortedMap())))
    }

    private fun load(): Map<String, JsonElement> {
        val bytes = readBytes() ?: return emptyMap()
        return parse(bytes) ?: run {
            // 文件损坏时留一份副本再从空设置开始，不让应用起不来。
            AtomicFiles.moveToFreeName(file, file.resolveSibling(file.fileName.toString() + ".corrupt"))
            System.err.println("[WARN][settings] settings.json corrupt, moved aside")
            emptyMap()
        }
    }

    /** 文件内容；没有这个文件时为 null。被别的程序（杀毒、备份软件）短时间占着时再试几次，仍读不了就抛出原来的异常。 */
    private fun readBytes(): ByteArray? {
        var attempt = 1
        while (true) {
            try {
                return Files.readAllBytes(file)
            } catch (e: NoSuchFileException) {
                return null
            } catch (e: IOException) {
                if (attempt == READ_ATTEMPTS) throw e
                attempt += 1
                Thread.sleep(READ_RETRY_MILLIS)
            }
        }
    }

    /** 不是 UTF-8、不是 JSON、根不是对象时为 null（[SerializationException] 和 `CharacterCodingException`）。 */
    private fun parse(bytes: ByteArray): Map<String, JsonElement>? = try {
        val raw = StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString()
        json.parseToJsonElement(raw.removePrefix("\uFEFF")) as? JsonObject
    } catch (e: SerializationException) {
        null
    } catch (e: CharacterCodingException) {
        null
    }

    companion object {
        const val FILE_NAME = "settings.json"
        private fun finiteNumber(value: Double): JsonPrimitive {
            require(value.isFinite()) { "Settings require finite JSON numbers" }
            return JsonPrimitive(value)
        }
        private const val READ_ATTEMPTS = 5
        private const val READ_RETRY_MILLIS = 50L
        private val json = Json { prettyPrint = true }
    }
}
