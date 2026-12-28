package com.deadliner.windows.platform

import com.sun.jna.Memory
import com.sun.jna.Native
import com.sun.jna.Pointer
import com.sun.jna.Structure
import com.sun.jna.WString
import com.sun.jna.ptr.IntByReference
import com.sun.jna.ptr.PointerByReference
import com.sun.jna.win32.StdCallLibrary
import java.util.concurrent.ConcurrentHashMap

/**
 * 凭据（密钥）存储的端口（Mac 的钥匙串 `KeychainPasswordStore`，`Sync/SyncSettings.swift:59-96`；gaps §1.9）。
 * 05 的月度洞察和 06 的 Lifi 共用 service `com.deadliner.windows.monthly-ai`、account `api@<服务地址>`；07 的 WebDAV 用
 * `com.deadliner.windows.webdav`（汇总 C5）。
 */
interface CredentialStore {
    /** 读取；没有或读取失败为 null。 */
    fun read(service: String, account: String): String?

    /** 写入（覆盖）；失败返回 false（界面显示「钥匙串保存失败」，Windows 经平台替换表显示凭据管理器的文字）。 */
    fun write(service: String, account: String, secret: String): Boolean

    /** 删除；没有这一项也算成功。 */
    fun delete(service: String, account: String): Boolean

    companion object {
        /** Windows 上用凭据管理器，其他系统（Mac 开发）用内存替身，不碰 macOS 钥匙串。 */
        fun platformDefault(): CredentialStore = if (isWindows) WindowsCredentialStore() else InMemoryCredentialStore()

        /** 凭据管理器里的 TargetName：`"$service/$account"`（C5）。 */
        fun target(service: String, account: String): String = "$service/$account"
    }
}

/** 只在内存里的替身（Mac 开发、测试；重启后不保留）。 */
class InMemoryCredentialStore : CredentialStore {
    private val values = ConcurrentHashMap<Pair<String, String>, String>()

    override fun read(service: String, account: String): String? = values[service to account]

    override fun write(service: String, account: String, secret: String): Boolean {
        values[service to account] = secret
        return true
    }

    override fun delete(service: String, account: String): Boolean {
        values.remove(service to account)
        return true
    }
}

/**
 * Windows 凭据管理器（advapi32 `CredReadW` / `CredWriteW` / `CredDeleteW` / `CredFree`，JNA 手写声明，jna-platform 没有引入）：
 * 通用凭据（`CRED_TYPE_GENERIC`）、`CRED_PERSIST_LOCAL_MACHINE`，TargetName 见 C5。不用 DPAPI 文件（C5）。
 * 只能在 Windows 上验证；任何失败都按「读不到 / 写失败」处理，不抛异常。
 *
 * Mac 钥匙串存 `Data(password.utf8)`，没有长度上限（SyncSettings.swift:74）。凭据管理器一条 blob 最多 2,560 字节、UserName 最多
 * 513 个字符（全面检查 windows-native-packaging/3）。所以：
 * - 密钥存 UTF-8，Comment 为 [FORMAT]；超过一条的部分拆到 `<target>#<批次>.<序号>`（Comment 为 [PART_COMMENT]），首条的 Comment
 *   记下批次和条数。新的分段先写好，最后才改首条，之后删掉旧批次，写到一半失败时旧值仍完整可读。
 * - 旧分段删不掉（CredDeleteW 失败）或改完首条后进程被结束时，旧值的分段会留下且没有首条引用它们（复审 platform-security/2）。
 *   所以每次写入、删除都用 `CredEnumerateW` 列出本账号的 `<target>#*`，删掉首条没引用的分段；删除时有分段删不掉就返回 false，
 *   之后的写入或删除会再删。Mac 钥匙串的更新与删除是原子的，不会留下旧值。同一进程里的写入和删除依次进行。
 * - account 超过 513 个字符时 UserName 留空（TargetName 已含 account），凭据管理器里只是看不到用户名。
 * - 旧版本写的条目（没有 Comment，UTF-16LE）照旧读出。
 */
class WindowsCredentialStore internal constructor(private val api: CredentialApi?, private val profile: WindowsProfile) : CredentialStore {
    constructor() : this(if (isWindows) Advapi32CredentialApi.load() else null, WindowsProfile.current)

    override fun read(service: String, account: String): String? = runCatching {
        // A writer removes the old batch after publishing the new head. Read the
        // head and all of its segments under the same lock as replacement/deletion.
        synchronized(LOCK) {
            val api = api ?: return null
            val target = profile.credentialTarget(service, account)
            val head = api.read(target) ?: return null
            val layout = Layout.parse(head.comment) ?: return String(head.blob, Charsets.UTF_16LE)
            val bytes = java.io.ByteArrayOutputStream().apply { write(head.blob) }
            for (part in 2..layout.parts) bytes.write((api.read(partTarget(target, layout.batch, part)) ?: return null).blob)
            String(bytes.toByteArray(), Charsets.UTF_8)
        }
    }.getOrNull()

    override fun write(service: String, account: String, secret: String): Boolean = runCatching {
        val api = api ?: return false
        synchronized(LOCK) { writeLocked(api, service, account, secret) }
    }.getOrDefault(false)

    private fun writeLocked(api: CredentialApi, service: String, account: String, secret: String): Boolean {
        val target = profile.credentialTarget(service, account)
        val bytes = secret.toByteArray(Charsets.UTF_8)
        val chunks = if (bytes.isEmpty()) listOf(bytes) else (bytes.indices step MAX_BLOB).map { bytes.copyOfRange(it, minOf(it + MAX_BLOB, bytes.size)) }
        if (chunks.size > MAX_PARTS) return false
        val previous = api.read(target)?.let { Layout.parse(it.comment) }
        val layout = Layout(chunks.size, if (chunks.size == 1) "" else newBatch(previous?.batch))
        val written = mutableListOf<String>()
        for (part in 2..layout.parts) {
            val name = partTarget(target, layout.batch, part)
            if (!api.write(name, chunks[part - 1], PART_COMMENT, null)) {
                written.forEach(api::delete)
                return false
            }
            written += name
        }
        if (!api.write(target, chunks[0], layout.comment(), account.takeIf { it.length <= MAX_USER_NAME })) {
            written.forEach(api::delete)
            return false
        }
        val replaced = if (previous != null && previous.batch != layout.batch) previous.partTargets(target) else emptyList()
        // 新值已经完整；旧分段这次删不掉的，下次写入或删除时再删。
        removeParts(api, target, keepBatch = layout.batch, named = replaced)
        return true
    }

    override fun delete(service: String, account: String): Boolean = runCatching {
        val api = api ?: return false
        synchronized(LOCK) {
            val target = profile.credentialTarget(service, account)
            val layout = api.read(target)?.let { Layout.parse(it.comment) }
            val head = api.delete(target)
            val parts = removeParts(api, target, keepBatch = null, named = layout?.partTargets(target).orEmpty())
            head && parts
        }
    }.getOrDefault(false)

    /**
     * 删掉 [named]，以及凭据管理器里本账号所有不属于 [keepBatch] 批次的分段（名称为 `<target>#<8 位十六进制>.<序号>`、Comment 为
     * [PART_COMMENT]；只是名称像分段的条目不删，它可能是另一个账号）。全部删掉（或本来就没有）返回 true。列举失败时只删 [named]。
     */
    private fun removeParts(api: CredentialApi, target: String, keepBatch: String?, named: List<String>): Boolean {
        val pattern = Regex(Regex.escape("$target#") + "([0-9a-f]{8})\\.[0-9]{1,3}")
        val stray = api.enumerate("$target#").orEmpty().filter { (name, comment) ->
            comment == PART_COMMENT && pattern.matchEntire(name)?.groupValues?.get(1)?.let { it != keepBatch } == true
        }.keys
        var removed = true
        for (name in (named + stray).distinct()) if (!api.delete(name)) removed = false
        return removed
    }

    /** 首条 Comment：`deadliner:utf-8`，分段时加 `;parts=<条数>;batch=<批次>`。 */
    private class Layout(val parts: Int, val batch: String) {
        fun comment() = if (parts == 1) FORMAT else "$FORMAT;parts=$parts;batch=$batch"

        companion object {
            private val pattern = Regex("""\Q$FORMAT\E(?:;parts=([0-9]{1,3});batch=([0-9a-f]{8}))?""")
            fun parse(comment: String?): Layout? {
                val match = pattern.matchEntire(comment ?: return null) ?: return null
                val parts = match.groupValues[1].toIntOrNull() ?: return Layout(1, "")
                return if (parts in 2..MAX_PARTS) Layout(parts, match.groupValues[2]) else null
            }
        }
    }

    private fun newBatch(previous: String?): String {
        while (true) {
            val batch = "%08x".format(java.util.Locale.ROOT, java.util.concurrent.ThreadLocalRandom.current().nextInt())
            if (batch != previous) return batch
        }
    }

    private fun partTarget(target: String, batch: String, part: Int) = "$target#$batch.$part"

    private fun Layout.partTargets(target: String) = (2..parts).map { partTarget(target, batch, it) }

    internal companion object {
        /** 同一进程里的写入、删除依次进行：列举删除旧分段时，不能删掉另一次写入刚写好、还没被首条引用的分段。 */
        private val LOCK = Any()
        const val FORMAT = "deadliner:utf-8"
        const val PART_COMMENT = "deadliner:part"
        /** CRED_MAX_CREDENTIAL_BLOB_SIZE（Windows 7 起 5 × 512 字节）。 */
        const val MAX_BLOB = 5 * 512
        /** CRED_MAX_USERNAME_LENGTH。 */
        const val MAX_USER_NAME = 513
        /** 最多 64 条（160 KB），远超任何 API Key 或密码。 */
        const val MAX_PARTS = 64
    }
}

/** 一条通用凭据：blob 原样的字节和 Comment。 */
internal class StoredCredential(val blob: ByteArray, val comment: String?)

/** 凭据管理器的最小接口（测试用带 Win32 上限的替身）。 */
internal interface CredentialApi {
    fun read(target: String): StoredCredential?
    /** `CredWriteW`；超过系统上限等失败返回 false。 */
    fun write(target: String, blob: ByteArray, comment: String?, userName: String?): Boolean
    /** 删除；没有这一项也返回 true。 */
    fun delete(target: String): Boolean
    /** 名称以 [prefix] 开头的通用凭据（`CredEnumerateW`）：名称到 Comment；一条也没有为空，列举失败为 null。 */
    fun enumerate(prefix: String): Map<String, String?>?
}

internal class Advapi32CredentialApi private constructor(private val api: Advapi32) : CredentialApi {
    @Suppress("FunctionName")
    private interface Advapi32 : StdCallLibrary {
        fun CredReadW(targetName: WString, type: Int, flags: Int, credential: PointerByReference): Boolean
        fun CredWriteW(credential: Credential, flags: Int): Boolean
        fun CredDeleteW(targetName: WString, type: Int, flags: Int): Boolean
        fun CredEnumerateW(filter: WString, flags: Int, count: IntByReference, credentials: PointerByReference): Boolean
        fun CredFree(buffer: Pointer)
    }

    /** Win32 `CREDENTIALW`（`FILETIME LastWritten` 拆成两个 DWORD）。 */
    @Structure.FieldOrder(
        "Flags", "Type", "TargetName", "Comment", "LastWrittenLow", "LastWrittenHigh", "CredentialBlobSize",
        "CredentialBlob", "Persist", "AttributeCount", "Attributes", "TargetAlias", "UserName",
    )
    internal class Credential(pointer: Pointer? = null) : Structure(pointer) {
        @JvmField var Flags: Int = 0
        @JvmField var Type: Int = 0
        @JvmField var TargetName: WString? = null
        @JvmField var Comment: WString? = null
        @JvmField var LastWrittenLow: Int = 0
        @JvmField var LastWrittenHigh: Int = 0
        @JvmField var CredentialBlobSize: Int = 0
        @JvmField var CredentialBlob: Pointer? = null
        @JvmField var Persist: Int = 0
        @JvmField var AttributeCount: Int = 0
        @JvmField var Attributes: Pointer? = null
        @JvmField var TargetAlias: WString? = null
        @JvmField var UserName: WString? = null

        init {
            if (pointer != null) read()
        }
    }

    override fun read(target: String): StoredCredential? {
        val out = PointerByReference()
        if (!api.CredReadW(WString(target), CRED_TYPE_GENERIC, 0, out)) return null
        val pointer = out.value ?: return null
        try {
            val credential = Credential(pointer)
            val size = credential.CredentialBlobSize
            val blob = credential.CredentialBlob
            return StoredCredential(if (size <= 0 || blob == null) ByteArray(0) else blob.getByteArray(0, size), credential.Comment?.toString())
        } finally {
            api.CredFree(pointer)
        }
    }

    override fun write(target: String, blob: ByteArray, comment: String?, userName: String?): Boolean {
        val memory = if (blob.isEmpty()) null else Memory(blob.size.toLong()).apply { write(0, blob, 0, blob.size) }
        val credential = Credential().apply {
            Type = CRED_TYPE_GENERIC
            TargetName = WString(target)
            Comment = comment?.let(::WString)
            CredentialBlobSize = blob.size
            CredentialBlob = memory
            Persist = CRED_PERSIST_LOCAL_MACHINE
            UserName = userName?.let(::WString)
        }
        return api.CredWriteW(credential, 0)
    }

    override fun delete(target: String): Boolean =
        api.CredDeleteW(WString(target), CRED_TYPE_GENERIC, 0) || Native.getLastError() == ERROR_NOT_FOUND

    /** 过滤串是「前缀 + *」；名称里另有星号时系统怎么匹配没有写明，所以结果再按前缀筛一遍，只取通用凭据。 */
    override fun enumerate(prefix: String): Map<String, String?>? {
        val count = IntByReference()
        val out = PointerByReference()
        if (!api.CredEnumerateW(WString("$prefix*"), 0, count, out)) return if (Native.getLastError() == ERROR_NOT_FOUND) emptyMap() else null
        val array = out.value ?: return emptyMap()
        try {
            return array.getPointerArray(0, count.value).map(::Credential)
                .filter { it.Type == CRED_TYPE_GENERIC && it.TargetName?.toString()?.startsWith(prefix) == true }
                .associate { it.TargetName.toString() to it.Comment?.toString() }
        } finally {
            api.CredFree(array)
        }
    }

    companion object {
        fun load(): Advapi32CredentialApi? = runCatching { Advapi32CredentialApi(Native.load("advapi32", Advapi32::class.java)) }.getOrNull()
        private const val CRED_TYPE_GENERIC = 1
        private const val CRED_PERSIST_LOCAL_MACHINE = 2
        private const val ERROR_NOT_FOUND = 1168
    }
}
