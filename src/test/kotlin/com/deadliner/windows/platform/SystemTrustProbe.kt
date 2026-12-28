package com.deadliner.windows.platform

import com.deadliner.domain.ai.model.AIConfig
import com.deadliner.domain.ai.model.ChatMessage
import com.deadliner.domain.ai.model.ChatRequest
import com.deadliner.lifi.llm.KtorLlmClient
import com.deadliner.sync.webdav.WebDavCredentials
import com.deadliner.sync.webdav.WebDavSyncTransport
import com.deadliner.sync.webdav.WebDavTransportConfiguration
import com.deadliner.windows.ai.JdkProbeTransport
import com.deadliner.windows.sync.BasicAuth
import com.deadliner.windows.sync.OkHttpWebDav
import com.sun.net.httpserver.HttpsConfigurator
import com.sun.net.httpserver.HttpsServer
import kotlinx.coroutines.runBlocking
import java.io.File
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.URI
import java.nio.file.Files
import java.nio.file.Path
import java.security.Key
import java.security.KeyStore
import java.security.KeyStoreSpi
import java.security.Provider
import java.security.Security
import java.security.cert.Certificate
import java.time.Duration
import java.util.Date
import java.util.Enumeration
import java.util.concurrent.Executors
import javax.net.ssl.KeyManagerFactory
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLException
import javax.net.ssl.TrustManagerFactory

/**
 * Runs in a fresh JVM started by [SystemTrustTest], so the TLS state is exactly that of a newly started app: Ktor's shared
 * OkHttp prototype and Core's static WebDAV client do not exist yet. The order follows Main.kt: SystemProxy, then the trust
 * hook, then clients are built the way the app and Core build them.
 *
 * Arguments: `generate <dir>` creates the test CAs and server key stores with the JDK's keytool. Otherwise
 * `<dir> <fakeMscapi:true|false> <hook:install|install-as-released|install-distrusting-b|install-without-restrictions|none>`;
 * the result is printed as `RESULT ...` lines.
 */
fun main(args: Array<String>) {
    if (args[0] == "generate") return TrustFixtures.generate(Path.of(args[1]))
    val dir = Path.of(args[0])
    val fakeMscapi = args[1].toBoolean()
    val hook = args[2]
    val servers = TrustFixtures.SERVERS.keys.associateWith { startServer(dir.resolve("server-$it.p12")) }
    try {
        // A stand-in for SunMSCAPI whose "Windows-ROOT" store holds only root B (the second trust source).
        if (fakeMscapi) Security.addProvider(FakeMscapi(dir.resolve("windows-root.p12")))
        SystemProxy.enable()
        // There is no crypt32 here: the Windows restrictions come from the test (none, or root B in "Untrusted Certificates").
        val rootB = Files.newInputStream(dir.resolve("ca-B.pem")).use { java.security.cert.CertificateFactory.getInstance("X.509").generateCertificate(it) }
        val distrustB = WindowsRootRestrictions(setOf(WindowsRootRestrictions.sha256(rootB.encoded)), emptyMap())
        val status = when (hook) {
            "install" -> SystemTrust.install(onWindows = true, respectExplicitConfiguration = false, restrictions = { WindowsRootRestrictions.NONE })
            "install-as-released" -> SystemTrust.install(onWindows = true, restrictions = { WindowsRootRestrictions.NONE })
            "install-distrusting-b" -> SystemTrust.install(onWindows = true, respectExplicitConfiguration = false, restrictions = { distrustB })
            "install-without-restrictions" -> SystemTrust.install(onWindows = true, respectExplicitConfiguration = false, restrictions = { error("no crypt32") })
            else -> null
        }
        println("RESULT status ${status ?: "none"}")
        println("RESULT firstProvider ${Security.getProviders()[0].name}")
        println("RESULT defaultAlgorithm ${TrustManagerFactory.getDefaultAlgorithm()}")
        val issuers = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm())
            .apply { init(null as KeyStore?) }.trustManagers.filterIsInstance<javax.net.ssl.X509TrustManager>().single()
            .acceptedIssuers.map { it.subjectX500Principal.name }.toSet()
        val jdkRoots = File(System.getProperty("javax.net.ssl.trustStore") ?: "${System.getProperty("java.home")}/lib/security/cacerts")
            .let { KeyStore.getInstance(it, "changeit".toCharArray()) }
            .let { store -> store.aliases().toList().mapNotNull { (store.getCertificate(it) as? java.security.cert.X509Certificate)?.subjectX500Principal?.name } }
        println("RESULT jdkRootsKept ${jdkRoots.isNotEmpty() && issuers.containsAll(jdkRoots)} ${jdkRoots.size}")
        for ((ca, server) in servers) {
            val base = "https://127.0.0.1:${server.address.port}"
            for ((client, call) in clients(base)) println("RESULT $client $ca ${outcome(call)}")
        }
    } finally {
        servers.values.forEach { it.stop(0) }
    }
    System.exit(0)
}

private fun clients(base: String): List<Pair<String, () -> Unit>> = listOf(
    // App: cloud backup and 检测服务器 (WebDavHttp.kt, OkHttpClient()).
    "app-okhttp" to { runBlocking { OkHttpWebDav().send("GET", "$base/dav/file.json", BasicAuth("u", "p"), timeoutMillis = 10_000) } },
    // App: AI 测试连接 (JDK HttpClient, AiServiceSettings.kt).
    "app-jdk" to { runBlocking { JdkProbeTransport.post(URI("$base/v1/chat/completions"), emptyMap(), "{}", Duration.ofSeconds(10)) } },
    // Core sync: WebDavSyncTransport's static Ktor client (default engine = OkHttp).
    "core-webdav" to {
        runBlocking { WebDavSyncTransport(WebDavTransportConfiguration("$base/dav", WebDavCredentials("u", "p"), 10_000)).read("file.json") }
    },
    // Core Lifi / monthly insight: KtorLlmClient builds its own Ktor client per instance.
    "core-llm" to {
        val client = KtorLlmClient(AIConfig("test-key", "$base/v1", "test-model", "macos", "UTC", null, false, "zh-CN"))
        try {
            runBlocking { client.chat(ChatRequest("test-model", listOf(ChatMessage("user", "hi", null, null, null)), 0.1, emptyList())) }
        } finally { client.close() }
    },
)

/** `OK` when the TLS handshake succeeded (any later HTTP or parsing outcome counts), `TLS <message>` when it was rejected. */
private fun outcome(call: () -> Unit): String {
    val error = try { call(); return "OK" } catch (e: Throwable) { e }
    val tls = generateSequence(error) { it.cause }.firstOrNull { it is SSLException }
    return if (tls != null) "TLS ${tls.message?.lineSequence()?.first()}" else "OK-after-handshake ${error.javaClass.simpleName}"
}

private fun startServer(keyStore: Path): HttpsServer {
    val keys = KeyStore.getInstance(keyStore.toFile(), TrustFixtures.PASSWORD)
    val kmf = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm()).apply { init(keys, TrustFixtures.PASSWORD) }
    val context = SSLContext.getInstance("TLS", "SunJSSE").apply { init(kmf.keyManagers, emptyArray(), null) }
    val server = HttpsServer.create(InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0)
    server.httpsConfigurator = HttpsConfigurator(context)
    server.executor = Executors.newCachedThreadPool { Thread(it).apply { isDaemon = true } }
    server.createContext("/") { exchange ->
        exchange.requestBody.readAllBytes()
        val body = if (exchange.requestURI.path.endsWith("/chat/completions"))
            """{"id":"x","object":"chat.completion","created":0,"model":"test-model","choices":[{"index":0,"message":{"role":"assistant","content":"OK"},"finish_reason":"stop"}]}"""
        else "{}"
        val bytes = body.toByteArray()
        exchange.responseHeaders.add("Content-Type", "application/json")
        exchange.responseHeaders.add("ETag", "\"1\"")
        exchange.sendResponseHeaders(200, bytes.size.toLong())
        exchange.responseBody.use { it.write(bytes) }
    }
    server.start()
    return server
}

/** Provider named like the Windows one, exposing a PKCS12 file as the read-only "Windows-ROOT" key store. */
private class FakeMscapi(file: Path) : Provider("SunMSCAPI", "21", "Test stand-in for the Windows certificate store") {
    init {
        val backing = KeyStore.getInstance(file.toFile(), TrustFixtures.PASSWORD)
        putService(object : Service(this, "KeyStore", "Windows-ROOT", FileStore::class.java.name, null, null) {
            override fun newInstance(constructorParameter: Any?): Any = FileStore(backing)
        })
    }
}

private class FileStore(private val store: KeyStore) : KeyStoreSpi() {
    override fun engineGetKey(alias: String?, password: CharArray?): Key? = null
    override fun engineGetCertificateChain(alias: String?): Array<Certificate>? = store.getCertificateChain(alias)
    override fun engineGetCertificate(alias: String?): Certificate? = store.getCertificate(alias)
    override fun engineGetCreationDate(alias: String?): Date? = store.getCreationDate(alias)
    override fun engineSetKeyEntry(alias: String?, key: Key?, password: CharArray?, chain: Array<out Certificate>?) = throw UnsupportedOperationException()
    override fun engineSetKeyEntry(alias: String?, key: ByteArray?, chain: Array<out Certificate>?) = throw UnsupportedOperationException()
    override fun engineSetCertificateEntry(alias: String?, cert: Certificate?) = throw UnsupportedOperationException()
    override fun engineDeleteEntry(alias: String?) = throw UnsupportedOperationException()
    override fun engineAliases(): Enumeration<String> = store.aliases()
    override fun engineContainsAlias(alias: String?): Boolean = store.containsAlias(alias)
    override fun engineSize(): Int = store.size()
    override fun engineIsKeyEntry(alias: String?): Boolean = store.isKeyEntry(alias)
    override fun engineIsCertificateEntry(alias: String?): Boolean = store.isCertificateEntry(alias)
    override fun engineGetCertificateAlias(cert: Certificate?): String? = store.getCertificateAlias(cert)
    override fun engineStore(stream: java.io.OutputStream?, password: CharArray?) = throw UnsupportedOperationException()
    override fun engineLoad(stream: java.io.InputStream?, password: CharArray?) {}
}

/**
 * Three private roots: A stands for the JDK's own roots, B exists only in the (fake) Windows store, C is trusted by nobody.
 * Server W has a certificate from root B for another host name. Root E (only certificate files, no server) is a CA limited to
 * e-mail protection by its own extended key usage, with a serverAuth certificate "server-E" under it.
 */
internal object TrustFixtures {
    val CAS = listOf("A", "B", "C")
    /** Server name to (issuing root, subject alternative names). */
    val SERVERS = mapOf("A" to ("A" to "ip:127.0.0.1,dns:localhost"), "B" to ("B" to "ip:127.0.0.1,dns:localhost"),
        "C" to ("C" to "ip:127.0.0.1,dns:localhost"), "W" to ("B" to "dns:wrong.example"))
    val PASSWORD = "changeit".toCharArray()

    fun generate(dir: Path) {
        Files.createDirectories(dir)
        val keytool = Class.forName("sun.security.tools.keytool.Main").getMethod("main", Array<String>::class.java)
        fun run(vararg args: String) = keytool.invoke(null, arrayOf(*args, "-storepass", "changeit", "-noprompt"))
        val ec = arrayOf("-keyalg", "EC", "-groupname", "secp256r1", "-storetype", "PKCS12", "-startdate", "-1d", "-validity", "3")
        for (ca in CAS) {
            val caStore = dir.resolve("ca-$ca.p12").toString()
            run("-genkeypair", "-alias", "ca", *ec, "-dname", "CN=Deadliner Test Root $ca", "-ext", "bc:c", "-keystore", caStore)
            run("-exportcert", "-alias", "ca", "-rfc", "-keystore", caStore, "-file", dir.resolve("ca-$ca.pem").toString())
        }
        for ((name, issuer) in SERVERS) {
            val (ca, names) = issuer
            val server = dir.resolve("server-$name.p12").toString()
            run("-genkeypair", "-alias", "server", *ec, "-dname", "CN=Deadliner Test Server $name", "-keystore", server)
            run("-certreq", "-alias", "server", "-keystore", server, "-file", dir.resolve("server-$name.csr").toString())
            run("-gencert", "-alias", "ca", "-keystore", dir.resolve("ca-$ca.p12").toString(), "-rfc", "-startdate", "-1d", "-validity", "3",
                "-ext", "san=$names", "-ext", "eku=serverAuth", "-ext", "ku=digitalSignature",
                "-infile", dir.resolve("server-$name.csr").toString(), "-outfile", dir.resolve("server-$name.pem").toString())
            run("-importcert", "-alias", "ca", "-keystore", server, "-file", dir.resolve("ca-$ca.pem").toString())
            run("-importcert", "-alias", "server", "-keystore", server, "-file", dir.resolve("server-$name.pem").toString())
        }
        // Root E is a CA whose own certificate allows only e-mail protection (as Windows root stores can contain); server E is a
        // TLS server certificate under it. No server is started for it: the trust managers are checked directly.
        run("-genkeypair", "-alias", "ca", *ec, "-dname", "CN=Deadliner Test Root E", "-ext", "bc:c", "-ext", "eku=emailProtection",
            "-keystore", dir.resolve("ca-E.p12").toString())
        run("-exportcert", "-alias", "ca", "-rfc", "-keystore", dir.resolve("ca-E.p12").toString(), "-file", dir.resolve("ca-E.pem").toString())
        run("-genkeypair", "-alias", "server", *ec, "-dname", "CN=Deadliner Test Server E", "-keystore", dir.resolve("server-E.p12").toString())
        run("-certreq", "-alias", "server", "-keystore", dir.resolve("server-E.p12").toString(), "-file", dir.resolve("server-E.csr").toString())
        run("-gencert", "-alias", "ca", "-keystore", dir.resolve("ca-E.p12").toString(), "-rfc", "-startdate", "-1d", "-validity", "3",
            "-ext", "san=ip:127.0.0.1,dns:localhost", "-ext", "eku=serverAuth", "-ext", "ku=digitalSignature",
            "-infile", dir.resolve("server-E.csr").toString(), "-outfile", dir.resolve("server-E.pem").toString())
        val factory = java.security.cert.CertificateFactory.getInstance("X.509")
        fun cert(ca: String) = Files.newInputStream(dir.resolve("ca-$ca.pem")).use(factory::generateCertificate)
        // "JDK roots": a copy of this JDK's cacerts plus root A, used through -Djavax.net.ssl.trustStore.
        val jdk = KeyStore.getInstance(File(System.getProperty("java.home"), "lib/security/cacerts"), PASSWORD)
        val copy = KeyStore.getInstance("PKCS12").apply { load(null, null) }
        jdk.aliases().toList().forEach { copy.setCertificateEntry(it, jdk.getCertificate(it)) }
        copy.setCertificateEntry("deadliner-test-root-a", cert("A"))
        Files.newOutputStream(dir.resolve("jdk-roots.p12")).use { copy.store(it, PASSWORD) }
        val windows = KeyStore.getInstance("PKCS12").apply { load(null, null); setCertificateEntry("deadliner-test-root-b", cert("B")) }
        Files.newOutputStream(dir.resolve("windows-root.p12")).use { windows.store(it, PASSWORD) }
        System.exit(0)
    }
}
