package com.deadliner.windows.platform

import com.sun.jna.Memory
import com.sun.jna.Native
import com.sun.jna.Pointer
import com.sun.jna.Structure
import com.sun.jna.WString
import com.sun.jna.ptr.IntByReference
import com.sun.jna.win32.StdCallLibrary
import java.net.Socket
import java.security.KeyStore
import java.security.Provider
import java.security.Security
import java.security.cert.CertPathBuilderException
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import java.util.Base64
import javax.net.ssl.ManagerFactoryParameters
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLEngine
import javax.net.ssl.TrustManager
import javax.net.ssl.TrustManagerFactory
import javax.net.ssl.TrustManagerFactorySpi
import javax.net.ssl.X509ExtendedTrustManager

/**
 * HTTPS 同时信任 Windows 证书库（全面检查 windows-native-packaging/0）。Mac 的 `URLSession.shared`（WebDavProbe.swift:18、
 * RemoteBackup.swift:13、MonthlyInsightStore.swift:121）和 Core 的 Darwin 引擎信任系统钥匙串，包括用户或管理员装的根证书。
 * Windows 上所有客户端默认只信任 JDK 自带的 cacerts：
 * - OkHttp（[com.deadliner.windows.sync.OkHttpWebDav]、Core 经 Ktor OkHttp 引擎的同步与 Lifi）用
 *   `TrustManagerFactory.getInstance(getDefaultAlgorithm()).init(null)`，而且 Ktor 把第一次建的 OkHttpClient 当所有客户端的原型，
 *   Core 的 `WebDavSyncTransport` 在类初始化时就建共享客户端；
 * - JDK `HttpClient`（[com.deadliner.windows.ai.JdkProbeTransport]）用 `SSLContext.getDefault()`。
 *
 * [install] 在任何客户端建立之前（`main()` 开头，紧跟 [SystemProxy.enable]）做两件事：把一个 JCA 提供者插到第一位，
 * 为默认的 TrustManagerFactory 算法（通常是 PKIX）返回「JDK 原有信任 + Windows 根证书库」的组合；再把默认 SSLContext 换成用这个组合的。
 * 只有 `init(null)`（即「用默认信任」）才加上 Windows 根证书；调用方传入自己的 KeyStore 时原样交给 JDK，不放宽它的信任。
 *
 * Windows 证书来自 SunMSCAPI 的 `Windows-ROOT`（当前用户，含计算机的受信任根）和 `Windows-ROOT-LOCALMACHINE`。不含 `Windows-MY`：
 * 那是带私钥的个人证书，不是信任锚，Mac 的登录钥匙串里的证书也要单独设为信任才算。需要 Windows 根证书验证时，上次读取超过
 * [REFRESH_NANOS] 就先重读：启动后才导入的根证书会用上，删掉的根证书也不再信任（复审 platform-security/0）。
 * 只用 Windows 自己也会拿来验证服务器证书的根证书（[WindowsRootRestrictions]，复审 platform-security/1）：在「不受信任的证书」库里的、
 * CryptoAPI 属性限定了其他用途或被 Microsoft 根证书计划停用的、证书本身的扩展密钥用法不含服务器验证的，都不用。
 * 不在 Windows 上、运行时没有 SunMSCAPI（技术预览包）、读不了证书库或这些限制，或启动参数显式指定了
 * `javax.net.ssl.trustStore*` / `keyStore*` 时什么都不做，也不报错。
 */
object SystemTrust {
    const val PROVIDER_NAME = "DeadlinerSystemTrust"
    private const val MSCAPI = "SunMSCAPI"
    private val WINDOWS_STORES = listOf("Windows-ROOT", "Windows-ROOT-LOCALMACHINE")
    private val EXPLICIT_PROPERTIES = listOf(
        "javax.net.ssl.trustStore", "javax.net.ssl.trustStoreType", "javax.net.ssl.trustStoreProvider",
        "javax.net.ssl.keyStore", "javax.net.ssl.keyStoreType", "javax.net.ssl.keyStoreProvider",
    )
    private const val REFRESH_NANOS = 10_000_000_000L

    enum class Status { INSTALLED, ALREADY_INSTALLED, NOT_WINDOWS, NO_MSCAPI, EXPLICIT_CONFIGURATION, UNAVAILABLE }

    @Volatile private var installed = false

    /** `main()` 第一句之后立即调用（在 [SystemProxy.enable] 后、任何 HTTP 客户端或 Core 容器建立前）。 */
    fun install(): Status = install(isWindows)

    /** [restrictions] 只给测试替换（Mac 上没有 crypt32）。 */
    @Synchronized
    internal fun install(
        onWindows: Boolean,
        respectExplicitConfiguration: Boolean = true,
        restrictions: () -> WindowsRootRestrictions = WindowsRootRestrictions::read,
    ): Status {
        if (installed) return Status.ALREADY_INSTALLED
        if (!onWindows) return Status.NOT_WINDOWS
        if (Security.getProvider(MSCAPI) == null) return Status.NO_MSCAPI
        if (respectExplicitConfiguration && EXPLICIT_PROPERTIES.any { System.getProperty(it) != null }) return Status.EXPLICIT_CONFIGURATION
        return try {
            val algorithm = TrustManagerFactory.getDefaultAlgorithm()
            val jdk = TrustManagerFactory.getInstance(algorithm).provider
            val provider = TrustProvider(algorithm, jdk, ExtraTrust(algorithm, jdk, { windowsRoots(restrictions) }))
            val defaultTrust = TrustManagerFactory.getInstance(algorithm, provider).apply { init(null as KeyStore?) }
            val context = SSLContext.getInstance("TLS").apply { init(null, defaultTrust.trustManagers, null) }
            if (Security.insertProviderAt(provider, 1) == -1) return Status.UNAVAILABLE
            try {
                SSLContext.setDefault(context)
            } catch (e: RuntimeException) {
                Security.removeProvider(PROVIDER_NAME)
                throw e
            }
            installed = true
            Status.INSTALLED
        } catch (e: Exception) {
            System.err.println("[WARN][tls] Windows certificate store not used: ${e.javaClass.simpleName}")
            Status.UNAVAILABLE
        }
    }

    /** 读不到任何一个 Windows 证书库或 Windows 对根证书的限制时抛异常（安装时据此放弃，运行中重读时保留上一份）。 */
    private fun windowsRoots(restrictions: () -> WindowsRootRestrictions): List<X509Certificate> {
        var opened = 0
        val roots = LinkedHashMap<String, X509Certificate>()
        for (type in WINDOWS_STORES) {
            val store = try {
                KeyStore.getInstance(type, MSCAPI).apply { load(null, null) }
            } catch (_: Exception) {
                continue
            }
            opened++
            trustedCertificates(store).forEach { roots.putIfAbsent(Base64.getEncoder().encodeToString(it.encoded), it) }
        }
        if (opened == 0) throw java.security.KeyStoreException("no Windows root store")
        return restrictions().serverAuthRoots(roots.values.toList())
    }

    /** 与 JDK 用 KeyStore 当信任库时取证书的规则相同：证书条目，以及密钥条目链上的第一张证书。 */
    internal fun trustedCertificates(store: KeyStore): List<X509Certificate> = store.aliases().toList().mapNotNull { alias ->
        runCatching {
            when {
                store.isCertificateEntry(alias) -> store.getCertificate(alias) as? X509Certificate
                store.isKeyEntry(alias) -> store.getCertificateChain(alias)?.firstOrNull() as? X509Certificate
                else -> null
            }
        }.getOrNull()
    }

    /** 只提供一项服务：默认算法的 TrustManagerFactory。插在第一位，`getInstance(默认算法)` 先找到它。 */
    internal class TrustProvider(algorithm: String, jdk: Provider, extra: ExtraTrust) :
        Provider(PROVIDER_NAME, "1.0", "JDK trust plus the Windows certificate store") {
        init {
            putService(object : Service(this, "TrustManagerFactory", algorithm, Factory::class.java.name, null, null) {
                override fun newInstance(constructorParameter: Any?): Any = Factory(algorithm, jdk, extra)
            })
        }
    }

    internal class Factory(private val algorithm: String, private val jdk: Provider, private val extra: ExtraTrust) : TrustManagerFactorySpi() {
        private var managers: Array<TrustManager>? = null

        override fun engineInit(ks: KeyStore?) {
            val base = TrustManagerFactory.getInstance(algorithm, jdk).apply { init(ks) }.trustManagers
            managers = if (ks != null) base else base.map { if (it is X509ExtendedTrustManager) CompositeTrustManager(it, extra) else it }.toTypedArray()
        }

        override fun engineInit(spec: ManagerFactoryParameters?) {
            managers = TrustManagerFactory.getInstance(algorithm, jdk).apply { init(spec) }.trustManagers
        }

        override fun engineGetTrustManagers(): Array<TrustManager> =
            checkNotNull(managers) { "TrustManagerFactory is not initialized" }.clone()
    }

    /** Windows 根证书的信任管理器；读取失败时保留上一份。 */
    internal class ExtraTrust(
        private val algorithm: String,
        private val jdk: Provider,
        private val source: () -> List<X509Certificate>,
        private val clock: () -> Long = System::nanoTime,
    ) {
        private class Snapshot(val manager: X509ExtendedTrustManager?, val loadedAt: Long)

        @Volatile private var snapshot = Snapshot(build(source()), clock())

        fun current(): X509ExtendedTrustManager? = snapshot.manager

        /** 距上次读取超过 [REFRESH_NANOS] 时重读一次（用户刚导入或删掉的根证书），返回最新的。 */
        fun refreshed(): X509ExtendedTrustManager? = synchronized(this) {
            val now = clock()
            if (now - snapshot.loadedAt >= REFRESH_NANOS) {
                snapshot = Snapshot(runCatching { build(source()) }.getOrElse { snapshot.manager }, now)
            }
            snapshot.manager
        }

        private fun build(roots: List<X509Certificate>): X509ExtendedTrustManager? {
            // JDK 不看 CA 证书的扩展密钥用法，Windows 看：只限其他用途（例如只用于电子邮件）的根证书不能当 TLS 的信任锚。
            val anchors = roots.filter(::allowsServerAuth)
            if (anchors.isEmpty()) return null
            val store = KeyStore.getInstance("PKCS12").apply { load(null, null) }
            anchors.forEachIndexed { index, root -> store.setCertificateEntry("windows-$index", root) }
            return TrustManagerFactory.getInstance(algorithm, jdk).apply { init(store) }
                .trustManagers.filterIsInstance<X509ExtendedTrustManager>().firstOrNull()
        }
    }

    /**
     * 先按 JDK 原有信任验证（错误文字和以前一样），不通过再用 Windows 根证书验证。主机名校验由各自的 JDK 信任管理器照常完成。
     * 客户端证书（服务端用法）只按 JDK 原有信任。
     */
    internal class CompositeTrustManager(private val primary: X509ExtendedTrustManager, private val extra: ExtraTrust) : X509ExtendedTrustManager() {
        override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) =
            check { it.checkServerTrusted(chain, authType) }

        override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?, socket: Socket?) =
            check { it.checkServerTrusted(chain, authType, socket) }

        override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?, engine: SSLEngine?) =
            check { it.checkServerTrusted(chain, authType, engine) }

        override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) = primary.checkClientTrusted(chain, authType)
        override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?, socket: Socket?) =
            primary.checkClientTrusted(chain, authType, socket)
        override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?, engine: SSLEngine?) =
            primary.checkClientTrusted(chain, authType, engine)

        override fun getAcceptedIssuers(): Array<X509Certificate> =
            (primary.acceptedIssuers.asList() + extra.current()?.acceptedIssuers.orEmpty()).distinct().toTypedArray()

        private fun check(block: (X509ExtendedTrustManager) -> Unit) {
            try {
                block(primary)
            } catch (first: CertificateException) {
                // 先按需重读（不超过 REFRESH_NANOS 前的那一份）再验证：新导入的根证书能用上，删掉的根证书不会因为旧快照还能验过而一直有效。
                val windowsError = extra.refreshed()?.let { attempt(it, block) ?: return }
                // A Windows root issued the chain but another check failed (for example the host name): report that, not
                // the JDK's "PKIX path building failed".
                if (windowsError != null && unknownIssuer(first) && !unknownIssuer(windowsError)) {
                    windowsError.addSuppressed(first)
                    throw windowsError
                }
                windowsError?.let(first::addSuppressed)
                throw first
            }
        }

        private fun attempt(manager: X509ExtendedTrustManager, block: (X509ExtendedTrustManager) -> Unit): CertificateException? =
            try {
                block(manager)
                null
            } catch (e: CertificateException) {
                e
            }

        private fun unknownIssuer(error: Throwable) = generateSequence(error) { it.cause }.any { it is CertPathBuilderException }
    }
}

internal const val SERVER_AUTH_OID = "1.3.6.1.5.5.7.3.1"
private const val ANY_EXTENDED_KEY_USAGE_OID = "2.5.29.37.0"

/** 证书本身的扩展密钥用法允许服务器验证（没有这个扩展、含 serverAuth 或 anyExtendedKeyUsage）。解析不了时按不允许。 */
internal fun allowsServerAuth(certificate: X509Certificate): Boolean = runCatching {
    val usages = certificate.extendedKeyUsage ?: return@runCatching true
    SERVER_AUTH_OID in usages || ANY_EXTENDED_KEY_USAGE_OID in usages
}.getOrDefault(false)

/**
 * Windows 自己对根证书的限制（复审 platform-security/1）。SunMSCAPI 的 `Windows-ROOT*` 只给出证书，不带 CryptoAPI 属性，也没有
 * 「不受信任的证书」（Disallowed）库，而 Windows 验证服务器证书时会看这些；放进 Java KeyStore 的证书条目一律当作不限用途的信任锚。
 * 所以先按这里去掉 Windows 自己不会用于服务器验证的根证书，比 Windows 宽的地方一个也不留：
 * - 在「不受信任的证书」库（当前用户、本机）里；
 * - CryptoAPI 的用途属性（`CERT_ENHKEY_USAGE_PROP_ID`，证书管理器里「证书用途」）存在且不含服务器验证；
 * - 被 Microsoft 根证书计划停用（`CERT_DISALLOWED_FILETIME_PROP_ID`）或设了「此日期后签发的不再信任」（`CERT_NOT_BEFORE_FILETIME_PROP_ID`），
 *   且适用的用途（`CERT_DISALLOWED_ENHKEY_USAGE_PROP_ID` / `CERT_NOT_BEFORE_ENHKEY_USAGE_PROP_ID`）没写或含服务器验证。这两种 Windows
 *   只拒绝停用日期之后、或此日期之后签发的证书，这里整张根证书都不用（比 Windows 严，退回只信任 Java 自带的根证书）。
 * 同一张证书在几个库里出现时，任何一份的属性不允许就不用。证书本身的扩展密钥用法由 [allowsServerAuth] 判断。
 * 没有处理（Windows 实机待验）：Windows 按需从 Windows Update 下载、本机还没有缓存的根证书；吊销检查；名称约束等根证书计划的其他属性。
 */
internal class WindowsRootRestrictions(
    /** 「不受信任的证书」库里证书 DER 的 SHA-256（十六进制）。 */
    val distrusted: Set<String>,
    /** 受信任根证书库条目的属性，按 DER 的 SHA-256（十六进制）；同一张证书的每一份各一项。 */
    val properties: Map<String, List<RootProperties>>,
) {
    /**
     * 一份根证书条目的 CryptoAPI 属性。用途列表为 null 表示没有这个属性；解析不了的用途列表记成空列表（不允许任何用途）。
     */
    class RootProperties(
        val usages: List<String>? = null,
        val disabled: Boolean = false,
        val disabledUsages: List<String>? = null,
        val notBefore: Boolean = false,
        val notBeforeUsages: List<String>? = null,
    ) {
        fun allowsServerAuth(): Boolean {
            if (usages != null && SERVER_AUTH_OID !in usages) return false
            if (disabled && (disabledUsages == null || SERVER_AUTH_OID in disabledUsages)) return false
            if (notBefore && (notBeforeUsages == null || SERVER_AUTH_OID in notBeforeUsages)) return false
            return true
        }
    }

    /** [roots] 里 Windows 自己也会用于服务器验证的。 */
    fun serverAuthRoots(roots: List<X509Certificate>): List<X509Certificate> = roots.filter { root ->
        val key = sha256(root.encoded)
        key !in distrusted && properties[key].orEmpty().all { it.allowsServerAuth() }
    }

    companion object {
        val NONE = WindowsRootRestrictions(emptySet(), emptyMap())

        fun sha256(der: ByteArray): String = java.security.MessageDigest.getInstance("SHA-256").digest(der).joinToString("") { "%02x".format(it) }

        /** crypt32 读出的限制；只能在 Windows 上运行，读不到时抛异常（不信任任何 Windows 根证书，见 [SystemTrust]）。 */
        fun read(): WindowsRootRestrictions = Crypt32Roots.read()

        /**
         * DER 编码的 `CERT_ENHKEY_USAGE`（与扩展密钥用法扩展的值相同：SEQUENCE OF OBJECT IDENTIFIER）里的 OID。
         * 格式不对时为空列表（按不允许任何用途处理）。
         */
        fun decodeUsages(der: ByteArray): List<String> {
            fun length(at: Int): Pair<Int, Int>? {
                val first = der.getOrNull(at)?.toInt()?.and(0xFF) ?: return null
                if (first < 0x80) return first to at + 1
                val count = first and 0x7F
                if (count == 0 || count > 3) return null
                var value = 0
                for (i in 1..count) value = (value shl 8) or (der.getOrNull(at + i)?.toInt()?.and(0xFF) ?: return null)
                return value to at + 1 + count
            }
            if (der.firstOrNull() != 0x30.toByte()) return emptyList()
            val (total, start) = length(1) ?: return emptyList()
            if (start + total != der.size) return emptyList()
            val oids = mutableListOf<String>()
            var at = start
            while (at < der.size) {
                if (der[at] != 0x06.toByte()) return emptyList()
                val (size, body) = length(at + 1) ?: return emptyList()
                if (size == 0 || body + size > der.size) return emptyList()
                val arcs = mutableListOf<Long>()
                var value = 0L
                for (i in body until body + size) {
                    val b = der[i].toInt() and 0xFF
                    if (value > (Long.MAX_VALUE shr 7)) return emptyList()
                    value = (value shl 7) or (b and 0x7F).toLong()
                    if (b and 0x80 == 0) {
                        arcs += value
                        value = 0
                    } else if (i == body + size - 1) return emptyList()
                }
                val first = arcs.first()
                val head = if (first < 40) listOf(0L, first) else if (first < 80) listOf(1L, first - 40) else listOf(2L, first - 80)
                oids += (head + arcs.drop(1)).joinToString(".")
                at = body + size
            }
            return oids
        }
    }
}

/**
 * crypt32 读证书库（JNA 手写声明，同 [Advapi32CredentialApi]）：当前用户和本机的 `Disallowed` 与 `Root` 系统库，只读打开。
 * 每种库至少要打开一处，属性读取出错（不是「没有这个属性」）时抛异常。只能在 Windows 上验证。
 */
private object Crypt32Roots {
    @Suppress("FunctionName")
    private interface Crypt32 : StdCallLibrary {
        fun CertOpenStore(provider: Pointer, encoding: Int, cryptProvider: Pointer?, flags: Int, name: WString): Pointer?
        fun CertEnumCertificatesInStore(store: Pointer, previous: Pointer?): Pointer?
        fun CertGetCertificateContextProperty(context: Pointer, propertyId: Int, data: Pointer?, size: IntByReference): Boolean
        fun CertFreeCertificateContext(context: Pointer): Boolean
        fun CertCloseStore(store: Pointer, flags: Int): Boolean
    }

    /** Win32 `CERT_CONTEXT`。 */
    @Structure.FieldOrder("dwCertEncodingType", "pbCertEncoded", "cbCertEncoded", "pCertInfo", "hCertStore")
    internal class CertContext(pointer: Pointer) : Structure(pointer) {
        @JvmField var dwCertEncodingType: Int = 0
        @JvmField var pbCertEncoded: Pointer? = null
        @JvmField var cbCertEncoded: Int = 0
        @JvmField var pCertInfo: Pointer? = null
        @JvmField var hCertStore: Pointer? = null

        init {
            read()
        }
    }

    private val CERT_STORE_PROV_SYSTEM_W: Pointer = Pointer.createConstant(10)
    private const val CERT_STORE_READONLY_FLAG = 0x8000
    private const val CERT_STORE_OPEN_EXISTING_FLAG = 0x4000
    private const val CERT_SYSTEM_STORE_CURRENT_USER = 1 shl 16
    private const val CERT_SYSTEM_STORE_LOCAL_MACHINE = 2 shl 16
    private const val CERT_ENHKEY_USAGE_PROP_ID = 9
    private const val CERT_DISALLOWED_FILETIME_PROP_ID = 104
    private const val CERT_DISALLOWED_ENHKEY_USAGE_PROP_ID = 122
    private const val CERT_NOT_BEFORE_FILETIME_PROP_ID = 126
    private const val CERT_NOT_BEFORE_ENHKEY_USAGE_PROP_ID = 127
    private const val CRYPT_E_NOT_FOUND = 0x80092004.toInt()

    fun read(): WindowsRootRestrictions {
        val api = Native.load("crypt32", Crypt32::class.java)
        val distrusted = HashSet<String>()
        forEachCertificate(api, "Disallowed") { der, _ -> distrusted += WindowsRootRestrictions.sha256(der) }
        val properties = HashMap<String, MutableList<WindowsRootRestrictions.RootProperties>>()
        forEachCertificate(api, "Root") { der, context ->
            fun bytes(id: Int) = property(api, context, id)
            fun usages(id: Int) = bytes(id)?.let(WindowsRootRestrictions::decodeUsages)
            val entry = WindowsRootRestrictions.RootProperties(
                usages = usages(CERT_ENHKEY_USAGE_PROP_ID),
                disabled = bytes(CERT_DISALLOWED_FILETIME_PROP_ID) != null,
                disabledUsages = usages(CERT_DISALLOWED_ENHKEY_USAGE_PROP_ID),
                notBefore = bytes(CERT_NOT_BEFORE_FILETIME_PROP_ID) != null,
                notBeforeUsages = usages(CERT_NOT_BEFORE_ENHKEY_USAGE_PROP_ID),
            )
            properties.getOrPut(WindowsRootRestrictions.sha256(der)) { mutableListOf() } += entry
        }
        return WindowsRootRestrictions(distrusted, properties)
    }

    private fun forEachCertificate(api: Crypt32, name: String, action: (ByteArray, Pointer) -> Unit) {
        var opened = 0
        for (location in listOf(CERT_SYSTEM_STORE_CURRENT_USER, CERT_SYSTEM_STORE_LOCAL_MACHINE)) {
            val flags = location or CERT_STORE_READONLY_FLAG or CERT_STORE_OPEN_EXISTING_FLAG
            val store = api.CertOpenStore(CERT_STORE_PROV_SYSTEM_W, 0, null, flags, WString(name)) ?: continue
            opened++
            var context: Pointer? = null
            try {
                while (true) {
                    context = api.CertEnumCertificatesInStore(store, context) ?: break
                    val cert = CertContext(context)
                    val encoded = cert.pbCertEncoded ?: continue
                    action(encoded.getByteArray(0, cert.cbCertEncoded), context)
                }
            } finally {
                // 正常走完时 context 已是 null；中途出错时释放最后一个（CertEnumCertificatesInStore 会释放传入的上一个）。
                context?.let(api::CertFreeCertificateContext)
                api.CertCloseStore(store, 0)
            }
        }
        if (opened == 0) throw java.security.KeyStoreException("Windows $name store unavailable")
    }

    /** 属性的原始字节；没有这个属性时为 null，其他错误抛异常。 */
    private fun property(api: Crypt32, context: Pointer, id: Int): ByteArray? {
        val size = IntByReference()
        if (!api.CertGetCertificateContextProperty(context, id, null, size)) {
            val error = Native.getLastError()
            if (error == CRYPT_E_NOT_FOUND) return null
            throw java.security.KeyStoreException("certificate property $id: error ${Integer.toHexString(error)}")
        }
        if (size.value <= 0) return ByteArray(0)
        val data = Memory(size.value.toLong())
        if (!api.CertGetCertificateContextProperty(context, id, data, size)) {
            throw java.security.KeyStoreException("certificate property $id: error ${Integer.toHexString(Native.getLastError())}")
        }
        return data.getByteArray(0, size.value)
    }
}
