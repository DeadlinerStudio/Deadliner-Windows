package com.deadliner.windows.platform

import com.deadliner.windows.TestDirs
import java.io.File
import java.nio.file.Files
import java.security.KeyStore
import java.security.cert.CertificateException
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import javax.net.ssl.X509ExtendedTrustManager
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import java.nio.file.Path
import java.security.Security
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLContext
import javax.net.ssl.TrustManagerFactory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * Full check windows-native-packaging/0: Windows must also trust the Windows certificate store, as the Mac app trusts the
 * system keychain (URLSession.shared). Loopback HTTPS servers only; the Windows store is replaced by a stand-in provider.
 */
class SystemTrustTest {
    private val clients = listOf("app-okhttp", "app-jdk", "core-webdav", "core-llm")

    /** On this Mac nothing is installed: no provider, same default SSLContext, same default algorithm. */
    @Test fun installIsANoOpOffWindows() {
        val context = SSLContext.getDefault()
        val algorithm = TrustManagerFactory.getDefaultAlgorithm()
        assertEquals(SystemTrust.Status.NOT_WINDOWS, SystemTrust.install())
        assertNull(Security.getProvider(SystemTrust.PROVIDER_NAME))
        assertSame(context, SSLContext.getDefault())
        assertEquals(algorithm, TrustManagerFactory.getDefaultAlgorithm())
    }

    /** Unchanged startup: a root that only the Windows store trusts is rejected by every client. Control for the next test. */
    @Test fun withoutTheHookWindowsOnlyRootsAreRejected() {
        val result = probe(fakeMscapi = true, hook = "none")
        for (client in clients) {
            assertEquals("OK", result["$client A"], client)
            assertTrue(result.getValue("$client B").startsWith("TLS "), "$client: ${result["$client B"]}")
            assertTrue(result.getValue("$client C").startsWith("TLS "), "$client: ${result["$client C"]}")
        }
    }

    /** Installed first in main(): every client accepts roots from either source and still rejects an unknown root. */
    @Test fun installedTrustCoversAppAndCoreClients() {
        val result = probe(fakeMscapi = true, hook = "install")
        assertEquals("INSTALLED", result["status"])
        assertEquals(SystemTrust.PROVIDER_NAME, result["firstProvider"])
        for (client in clients) {
            assertEquals("OK", result["$client A"], "$client with a JDK root")
            assertEquals("OK", result["$client B"], "$client with a Windows-only root")
            assertTrue(result.getValue("$client C").startsWith("TLS "), "$client: ${result["$client C"]}")
            assertTrue("PKIX path building failed" in result.getValue("$client C"), "original JDK error: ${result["$client C"]}")
            // Root B is trusted, but the certificate names another host: still rejected.
            assertTrue(result.getValue("$client W").startsWith("TLS "), "$client: ${result["$client W"]}")
            assertFalse("PKIX path building failed" in result.getValue("$client W"), "names the real problem: ${result["$client W"]}")
        }
    }

    /** With the real cacerts (no trust store property) every JDK root is still an accepted issuer. */
    @Test fun jdkRootsStayTrusted() {
        val result = probe(fakeMscapi = true, hook = "install-as-released", jdkRoots = false)
        assertEquals("INSTALLED", result["status"])
        assertTrue(result.getValue("jdkRootsKept").startsWith("true "), result["jdkRootsKept"])
        assertTrue(result.getValue("jdkRootsKept").substringAfter(' ').toInt() > 50)
        for (client in clients) {
            assertEquals("OK", result["$client B"], client)
            assertTrue(result.getValue("$client A").startsWith("TLS "), "A is not in the real cacerts: ${result["$client A"]}")
        }
    }

    /** No SunMSCAPI (the technical preview runtime): nothing changes and nothing fails. */
    @Test fun withoutMscapiNothingIsInstalled() {
        val result = probe(fakeMscapi = false, hook = "install")
        assertEquals("NO_MSCAPI", result["status"])
        assertNotEquals(SystemTrust.PROVIDER_NAME, result["firstProvider"])
        for (client in clients) {
            assertEquals("OK", result["$client A"], client)
            assertTrue(result.getValue("$client B").startsWith("TLS "), "$client: ${result["$client B"]}")
        }
    }

    /** A caller that passes its own KeyStore (for example to pin a root) keeps exactly that trust. */
    @Test fun explicitKeyStoreIsNotWidened() {
        val extra = SystemTrust.ExtraTrust("PKIX", jdk, { listOf(root("B")) })
        val factory = TrustManagerFactory.getInstance("PKIX", SystemTrust.TrustProvider("PKIX", jdk, extra))
        factory.init(store(root("A")))
        val manager = factory.trustManagers.single() as X509ExtendedTrustManager
        assertFalse(manager is SystemTrust.CompositeTrustManager)
        manager.checkServerTrusted(chain("A"), "UNKNOWN")
        assertFailsWith<CertificateException> { manager.checkServerTrusted(chain("B"), "UNKNOWN") }
    }

    /** A root imported into Windows while the app runs is used after the next reload; the JDK error text is kept. */
    @Test fun rootImportedLaterIsPickedUpAndErrorTextIsKept() {
        var now = 0L
        var windows = emptyList<X509Certificate>()
        val extra = SystemTrust.ExtraTrust("PKIX", jdk, { windows }, clock = { now })
        val primary = TrustManagerFactory.getInstance("PKIX", jdk).apply { init(store(root("A"))) }.trustManagers.single() as X509ExtendedTrustManager
        val composite = SystemTrust.CompositeTrustManager(primary, extra)
        val expected = assertFailsWith<CertificateException> { primary.checkServerTrusted(chain("B"), "UNKNOWN") }.message
        assertEquals(expected, assertFailsWith<CertificateException> { composite.checkServerTrusted(chain("B"), "UNKNOWN") }.message)
        windows = listOf(root("B"))
        now += 5_000_000_000L
        assertFailsWith<CertificateException>("reloads at most every 10 s") { composite.checkServerTrusted(chain("B"), "UNKNOWN") }
        now += 6_000_000_000L
        composite.checkServerTrusted(chain("B"), "UNKNOWN")
        composite.checkServerTrusted(chain("A"), "UNKNOWN")
        assertFailsWith<CertificateException> { composite.checkServerTrusted(chain("C"), "UNKNOWN") }
        assertEquals(setOf(root("A"), root("B")), composite.acceptedIssuers.toSet())
        // Client certificates (server-side use) are checked against the JDK trust only.
        assertFailsWith<CertificateException> { composite.checkClientTrusted(chain("B"), "UNKNOWN") }
    }

    /**
     * Review platform-security/0: a root removed from the Windows store while the app runs must stop being trusted within the
     * same 10 s as an imported one is picked up (Mac's SecTrust reads the current trust settings on every evaluation). The old
     * snapshot used to be reloaded only after it had itself rejected a chain, so a removed root stayed trusted until a restart.
     */
    @Test fun rootRemovedLaterStopsBeingTrusted() {
        var now = 0L
        var windows = listOf(root("B"))
        var reads = 0
        val extra = SystemTrust.ExtraTrust("PKIX", jdk, { reads++; windows }, clock = { now })
        val primary = TrustManagerFactory.getInstance("PKIX", jdk).apply { init(store(root("A"))) }.trustManagers.single() as X509ExtendedTrustManager
        val composite = SystemTrust.CompositeTrustManager(primary, extra)
        composite.checkServerTrusted(chain("B"), "UNKNOWN")
        windows = emptyList()
        now += 5_000_000_000L
        composite.checkServerTrusted(chain("B"), "UNKNOWN")
        assertEquals(1, reads, "within 10 s the snapshot is reused")
        now += 6_000_000_000L
        val error = assertFailsWith<CertificateException>("removed root, 11 s later") { composite.checkServerTrusted(chain("B"), "UNKNOWN") }
        assertTrue("PKIX path building failed" in error.message.orEmpty(), "the JDK's own error: ${error.message}")
        assertEquals(2, reads)
        // Chains the JDK trusts never read the Windows store.
        repeat(3) { now += 60_000_000_000L; composite.checkServerTrusted(chain("A"), "UNKNOWN") }
        assertEquals(2, reads)
        // Re-imported: trusted again after the next interval.
        windows = listOf(root("B"))
        now += 11_000_000_000L
        composite.checkServerTrusted(chain("B"), "UNKNOWN")
    }

    /**
     * Review platform-security/1: Windows does not use a root for TLS when its own certificate limits the extended key usage
     * to something else (e-mail protection here); the JDK ignores a CA's EKU. Such a Windows root is not an anchor here either.
     */
    @Test fun windowsRootLimitedToOtherUsagesIsNotATlsAnchor() {
        val extra = SystemTrust.ExtraTrust("PKIX", jdk, { listOf(root("B"), root("E")) })
        val primary = TrustManagerFactory.getInstance("PKIX", jdk).apply { init(store(root("A"))) }.trustManagers.single() as X509ExtendedTrustManager
        val composite = SystemTrust.CompositeTrustManager(primary, extra)
        assertEquals(listOf("1.3.6.1.5.5.7.3.4"), root("E").extendedKeyUsage, "fixture: root E allows only e-mail protection")
        assertFailsWith<CertificateException> { composite.checkServerTrusted(arrayOf(pem("server-E"), root("E")), "UNKNOWN") }
        composite.checkServerTrusted(chain("B"), "UNKNOWN")
        assertEquals(setOf(root("A"), root("B")), composite.acceptedIssuers.toSet())
    }

    /**
     * Review platform-security/1, Windows' own verdict: a root in "Untrusted Certificates" (Disallowed), or whose CryptoAPI
     * properties limit it to other usages or disable it for TLS, is not used. Only the decision is tested here; crypt32 itself
     * (Crypt32Roots) runs on Windows only.
     */
    @Test fun windowsRestrictionsDropRootsWindowsWouldNotUseForTls() {
        val b = root("B")
        val key = WindowsRootRestrictions.sha256(b.encoded)
        fun kept(vararg properties: WindowsRootRestrictions.RootProperties, distrusted: Boolean = false) =
            WindowsRootRestrictions(if (distrusted) setOf(key) else emptySet(), mapOf(key to properties.toList())).serverAuthRoots(listOf(b)).isNotEmpty()
        val server = "1.3.6.1.5.5.7.3.1"
        val email = "1.3.6.1.5.5.7.3.4"
        assertTrue(kept())
        assertFalse(kept(distrusted = true), "in Untrusted Certificates")
        assertTrue(kept(WindowsRootRestrictions.RootProperties(usages = listOf(email, server))))
        assertFalse(kept(WindowsRootRestrictions.RootProperties(usages = listOf(email))), "purposes limited to e-mail")
        assertFalse(kept(WindowsRootRestrictions.RootProperties(usages = emptyList())), "no purposes at all")
        assertFalse(kept(WindowsRootRestrictions.RootProperties(disabled = true)), "disabled by the root program for every usage")
        assertFalse(kept(WindowsRootRestrictions.RootProperties(disabled = true, disabledUsages = listOf(server))))
        assertTrue(kept(WindowsRootRestrictions.RootProperties(disabled = true, disabledUsages = listOf(email))))
        assertFalse(kept(WindowsRootRestrictions.RootProperties(notBefore = true)), "NotBefore: stricter than Windows, the whole root is dropped")
        assertTrue(kept(WindowsRootRestrictions.RootProperties(notBefore = true, notBeforeUsages = listOf(email))))
        assertFalse(kept(WindowsRootRestrictions.RootProperties(), WindowsRootRestrictions.RootProperties(usages = listOf(email))), "any copy that forbids it wins")

        // CERT_ENHKEY_USAGE is DER-encoded like the extension value: the same bytes as root E's own extension.
        val extension = root("E").getExtensionValue("2.5.29.37")
        val der = extension.copyOfRange(2, extension.size)
        assertEquals(listOf(email), WindowsRootRestrictions.decodeUsages(der))
        assertEquals(listOf("1.3.6.1.5.5.7.3.1", "2.5.29.37.0", "1.3.6.1.4.1.311.10.3.4"), WindowsRootRestrictions.decodeUsages(
            byteArrayOf(0x30, 0x1C, 0x06, 0x08, 0x2B, 0x06, 0x01, 0x05, 0x05, 0x07, 0x03, 0x01, 0x06, 0x04, 0x55, 0x1D, 0x25, 0x00,
                0x06, 0x0A, 0x2B, 0x06, 0x01, 0x04, 0x01, 0x82.toByte(), 0x37, 0x0A, 0x03, 0x04)))
        assertEquals(emptyList(), WindowsRootRestrictions.decodeUsages(byteArrayOf(0x30, 0x00)))
        assertEquals(emptyList(), WindowsRootRestrictions.decodeUsages(byteArrayOf(0x30, 0x05, 0x06, 0x03, 0x2B)), "truncated: allows nothing")

        // Wired into the trust manager: a distrusted root B no longer validates chain B.
        val primary = TrustManagerFactory.getInstance("PKIX", jdk).apply { init(store(root("A"))) }.trustManagers.single() as X509ExtendedTrustManager
        val distrusting = WindowsRootRestrictions(setOf(key), emptyMap())
        val composite = SystemTrust.CompositeTrustManager(primary, SystemTrust.ExtraTrust("PKIX", jdk, { distrusting.serverAuthRoots(listOf(b)) }))
        assertFailsWith<CertificateException> { composite.checkServerTrusted(chain("B"), "UNKNOWN") }
    }

    /** Every client (app and Core) refuses root B once Windows lists it under Untrusted Certificates; without crypt32 nothing is installed. */
    @Test fun distrustedWindowsRootIsRefusedByEveryClient() {
        val result = probe(fakeMscapi = true, hook = "install-distrusting-b")
        assertEquals("INSTALLED", result["status"])
        for (client in clients) {
            assertEquals("OK", result["$client A"], client)
            assertTrue(result.getValue("$client B").startsWith("TLS "), "$client: ${result["$client B"]}")
        }
        assertEquals("UNAVAILABLE", probe(fakeMscapi = true, hook = "install-without-restrictions")["status"])
    }

    private val jdk = TrustManagerFactory.getInstance("PKIX").provider
    private fun pem(name: String) = Files.newInputStream(fixtures.resolve("$name.pem")).use {
        CertificateFactory.getInstance("X.509").generateCertificate(it) as X509Certificate
    }
    private fun root(ca: String) = pem("ca-$ca")
    private fun chain(server: String) = arrayOf(pem("server-$server"), root(TrustFixtures.SERVERS.getValue(server).first))
    private fun store(vararg roots: X509Certificate) = KeyStore.getInstance("PKCS12").apply {
        load(null, null)
        roots.forEachIndexed { i, root -> setCertificateEntry("root-$i", root) }
    }

    /** An explicit -Djavax.net.ssl.trustStore (an administrator's choice) is left alone. */
    @Test fun explicitTrustStorePropertyWins() {
        val result = probe(fakeMscapi = true, hook = "install-as-released")
        assertEquals("EXPLICIT_CONFIGURATION", result["status"])
        assertTrue(result.getValue("app-okhttp B").startsWith("TLS "))
        assertEquals("OK", result["app-okhttp A"])
    }

    private fun probe(fakeMscapi: Boolean, hook: String, jdkRoots: Boolean = true): Map<String, String> {
        val dir = fixtures
        val options = if (jdkRoots) listOf("-Djavax.net.ssl.trustStore=${dir.resolve("jdk-roots.p12")}", "-Djavax.net.ssl.trustStorePassword=changeit") else emptyList()
        val output = java(options + listOf(PROBE, dir.toString(), fakeMscapi.toString(), hook))
        println("probe fakeMscapi=$fakeMscapi hook=$hook jdkRoots=$jdkRoots\n" + output.lines().filter { it.startsWith("RESULT ") }.joinToString("\n"))
        return output.lines().filter { it.startsWith("RESULT ") }.associate { line ->
            val parts = line.removePrefix("RESULT ").split(' ', limit = 4)
            if (parts.size == 4) "${parts[0]} ${parts[1]}" to "${parts[2]} ${parts[3]}".trim()
            else if (parts.size == 3 && parts[0] in clients) "${parts[0]} ${parts[1]}" to parts[2]
            else parts[0] to parts.drop(1).joinToString(" ")
        }
    }

    companion object {
        private const val PROBE = "com.deadliner.windows.platform.SystemTrustProbeKt"

        private val fixtures: Path by lazy {
            val dir = TestDirs.newTempDir("tls-fixtures")
            java(listOf("--add-exports", "java.base/sun.security.tools.keytool=ALL-UNNAMED", PROBE, "generate", dir.toString()))
            dir
        }

        private fun java(args: List<String>): String {
            val java = File(System.getProperty("java.home"), "bin/java").path
            val command = listOf(java, "-cp", System.getProperty("java.class.path"), "-Djava.awt.headless=true",
                "-Duser.home=${System.getProperty("user.home")}", "-Djava.net.useSystemProxies=false") + args
            val process = ProcessBuilder(command).redirectErrorStream(true).start()
            val output = process.inputStream.bufferedReader().readText()
            check(process.waitFor(120, TimeUnit.SECONDS)) { "probe timed out" }
            check(process.exitValue() == 0) { "probe failed (${process.exitValue()}):\n$output" }
            return output
        }
    }
}

