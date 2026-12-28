package com.deadliner.windows.platform

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Full check windows-native-packaging/3: the Credential Manager store must not refuse long secrets or long service addresses
 * (the Mac keychain has no such cap). The fake enforces the documented Win32 limits of CredWriteW:
 * CRED_MAX_CREDENTIAL_BLOB_SIZE = 5 * 512 bytes, CRED_MAX_USERNAME_LENGTH = 513, CRED_MAX_GENERIC_TARGET_NAME_LENGTH = 32767,
 * CRED_MAX_STRING_LENGTH = 256 (Comment).
 */
class WindowsCredentialStoreTest {
    private val service = "com.deadliner.windows.monthly-ai"
    private val api = LimitedCredentialApi()
    private val store = WindowsCredentialStore(api, WindowsProfile(null))

    @Test fun shortSecretsRoundTripAsBefore() {
        assertTrue(store.write(service, "api@https://ai.example.test/v1", "sk-test-123 密钥"))
        assertEquals("sk-test-123 密钥", store.read(service, "api@https://ai.example.test/v1"))
        assertEquals(1, api.entries.size)
        assertEquals("api@https://ai.example.test/v1", api.entries.values.single().userName, "Credential Manager still shows the account")
        assertTrue(store.write(service, "empty", ""))
        assertEquals("", store.read(service, "empty"))
    }

    /** A long JWT-style gateway token (over 1,280 characters) is stored and read back unchanged. */
    @Test fun longSecretsAreStored() {
        for (length in listOf(1_281, 2_560, 2_561, 20_000)) {
            val secret = token(length)
            assertTrue(store.write(service, "api@https://gw.example.test/v1", secret), "length $length")
            assertEquals(secret, store.read(service, "api@https://gw.example.test/v1"), "length $length")
        }
        val cjk = "密".repeat(3_000)
        assertTrue(store.write(service, "cjk", cjk))
        assertEquals(cjk, store.read(service, "cjk"))
    }

    /** A service address longer than the user name limit (account = "api@<address>") is accepted. */
    @Test fun longAccountsAreStored() {
        val account = "api@https://ai.example.test/" + "p".repeat(600)
        assertTrue(store.write(service, account, "secret"))
        assertEquals("secret", store.read(service, account))
    }

    /** A failed write (system limit, quota, policy) leaves the previous value readable and no stray parts behind. */
    @Test fun failedWriteKeepsThePreviousValue() {
        val old = token(6_000)
        assertTrue(store.write(service, "acct", old))
        val before = api.entries.keys.toSet()
        api.failWritesAfter = 1
        assertFalse(store.write(service, "acct", token(9_000).reversed()))
        assertEquals(before, api.entries.keys)
        assertEquals(old, store.read(service, "acct"))
        api.failWritesAfter = Int.MAX_VALUE
        // Beyond 64 parts (160 KiB of UTF-8) the write is refused and reported, never truncated.
        assertFalse(store.write(service, "acct", token(64 * 2560 + 1)))
        assertEquals(before, api.entries.keys)
        assertEquals(old, store.read(service, "acct"))
        assertTrue(store.write(service, "acct", token(64 * 2560)), "exactly 64 full parts still fit")
        assertEquals(token(64 * 2560), store.read(service, "acct"))
        // Replacing a split value with a short one removes the old parts.
        assertTrue(store.write(service, "acct", "short"))
        assertEquals(listOf(CredentialStore.target(service, "acct")), api.entries.keys.toList())
        assertEquals("short", store.read(service, "acct"))
        assertTrue(store.write(service, "acct", token(6_000)))
        assertTrue(store.delete(service, "acct"))
        assertTrue(api.entries.isEmpty(), "delete removes every part")
        assertNull(store.read(service, "acct"))
        assertTrue(store.delete(service, "acct"), "nothing to delete still counts as success")
    }

    /** Entries written by earlier builds (UTF-16LE, no Comment) are still read. */
    @Test fun earlierUtf16EntriesAreRead() {
        api.entries[CredentialStore.target(service, "old")] = LimitedCredentialApi.Entry("旧密钥 key".toByteArray(Charsets.UTF_16LE), null, "old")
        assertEquals("旧密钥 key", store.read(service, "old"))
        assertTrue(store.write(service, "old", "new"))
        assertEquals("new", store.read(service, "old"))
        assertEquals(WindowsCredentialStore.FORMAT, api.entries.getValue(CredentialStore.target(service, "old")).comment)
    }

    /** A missing part makes the value unreadable instead of returning a truncated key. */
    @Test fun missingPartReadsAsAbsent() {
        assertTrue(store.write(service, "acct", token(6_000)))
        api.entries.remove(api.entries.keys.last())
        assertNull(store.read(service, "acct"))
    }

    /** Isolated data directories keep their own targets for every part. */
    @Test fun partsStayInsideTheProfile() {
        val isolated = WindowsCredentialStore(api, WindowsProfile(com.deadliner.windows.TestDirs.newTempDir("credential-profile")))
        assertTrue(isolated.write(service, "acct", token(6_000)))
        assertNull(store.read(service, "acct"))
        assertTrue(api.entries.keys.all { it.startsWith("com.deadliner.windows.preview.") })
        assertEquals(token(6_000), isolated.read(service, "acct"))
    }

    /**
     * Review platform-security/2: parts of a replaced or deleted secret must not stay in Credential Manager for good. They used
     * to be left behind when CredDeleteW failed or the process stopped after the new head was written, and nothing referenced
     * them afterwards. Now every write and delete also removes this account's parts that the head does not name.
     */
    @Test fun strayPartsOfAnOldSecretAreRemovedLater() {
        val target = CredentialStore.target(service, "acct")
        fun parts() = api.entries.keys.filter { it.startsWith("$target#") }
        assertTrue(store.write(service, "acct", token(6_600)))
        assertEquals(2, parts().size)
        api.failDeletes = true
        assertTrue(store.write(service, "acct", "short"), "the new value is committed even if the old parts can't be removed yet")
        assertEquals("short", store.read(service, "acct"))
        assertEquals(2, parts().size)
        api.failDeletes = false
        assertTrue(store.write(service, "acct", "short again"))
        assertEquals(emptyList(), parts(), "the next write removes them")

        // The process stopped between writing the new head and removing the old parts.
        assertTrue(store.write(service, "acct", token(6_600)))
        val kept = parts().toSet()
        api.entries["$target#0badc0de.2"] = LimitedCredentialApi.Entry("ET-OLD-SECRET".toByteArray(), WindowsCredentialStore.PART_COMMENT, null)
        api.entries["$target#0badc0de.3"] = LimitedCredentialApi.Entry("ET-OLD-SECRET".toByteArray(), WindowsCredentialStore.PART_COMMENT, null)
        // Another account whose name happens to look like a part (no part comment) is never touched.
        api.entries["$target#12345678.2"] = LimitedCredentialApi.Entry("other".toByteArray(), WindowsCredentialStore.FORMAT, "acct#12345678.2")
        assertTrue(store.write(service, "acct", token(6_601)))
        assertEquals(token(6_601), store.read(service, "acct"))
        assertTrue(parts().none { it in kept || "0badc0de" in it }, parts().toString())
        assertTrue("$target#12345678.2" in api.entries)
        api.entries.remove("$target#12345678.2")

        // Delete whose part removal fails reports failure; a retry finds the parts although the head is gone.
        api.failDeletes = true
        api.failDeletesOnlyForParts = true
        assertFalse(store.delete(service, "acct"))
        assertNull(store.read(service, "acct"))
        assertEquals(2, parts().size)
        api.failDeletes = false
        assertTrue(store.delete(service, "acct"))
        assertTrue(api.entries.isEmpty(), api.entries.keys.toString())
    }

    private fun token(length: Int) = buildString { while (this.length < length) append("eyJhbGciOiJIUzI1NiJ9.") }.take(length)
}

/** In-memory Credential Manager with the Win32 limits; CredWriteW returns FALSE beyond them. */
internal class LimitedCredentialApi : CredentialApi {
    class Entry(val blob: ByteArray, val comment: String?, val userName: String?)
    val entries = linkedMapOf<String, Entry>()
    var failWritesAfter = Int.MAX_VALUE

    override fun read(target: String): StoredCredential? = entries[target]?.let { StoredCredential(it.blob.copyOf(), it.comment) }

    override fun write(target: String, blob: ByteArray, comment: String?, userName: String?): Boolean {
        if (failWritesAfter-- <= 0) return false
        if (blob.size > 5 * 512 || (userName?.length ?: 0) > 513 || target.length > 32_767 || (comment?.length ?: 0) > 256) return false
        entries[target] = Entry(blob.copyOf(), comment, userName)
        return true
    }

    var failDeletes = false
    var failDeletesOnlyForParts = false

    override fun enumerate(prefix: String): Map<String, String?> = entries.filterKeys { it.startsWith(prefix) }.mapValues { it.value.comment }

    override fun delete(target: String): Boolean {
        if (failDeletes && (!failDeletesOnlyForParts || '#' in target)) return false
        entries.remove(target)
        return true
    }
}
