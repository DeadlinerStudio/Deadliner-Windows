package com.deadliner.windows.platform

import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.test.*

class ReleaseCredentialSafetyTest {
    @Test fun aConcurrentReplacementCannotMakeACompleteCredentialAppearMissing() {
        val backend = LimitedCredentialApi()
        val profile = WindowsProfile(null)
        val service = "test-service"
        val account = "account"
        val writer = WindowsCredentialStore(backend, profile)
        val old = "a".repeat(7_000)
        val new = "b".repeat(8_000)
        assertTrue(writer.write(service, account, old))
        val headRead = CountDownLatch(1)
        val replaced = CountDownLatch(1)
        val reader = WindowsCredentialStore(object : CredentialApi by backend {
            override fun read(target: String): StoredCredential? {
                val value = backend.read(target)
                if (target == profile.credentialTarget(service, account)) {
                    headRead.countDown()
                    // If the writer respects the reader's lock it waits until this read is over.
                    replaced.await(600, TimeUnit.MILLISECONDS)
                }
                return value
            }
        }, profile)
        val executor = Executors.newFixedThreadPool(2)
        try {
            val pending = executor.submit<String?> { reader.read(service, account) }
            assertTrue(headRead.await(5, TimeUnit.SECONDS))
            val replacement = executor.submit<Boolean> {
                try { writer.write(service, account, new) } finally { replaced.countDown() }
            }
            val saved = pending.get(5, TimeUnit.SECONDS)
            assertTrue(saved == old || saved == new, "a concurrent read lost a valid credential")
            assertTrue(replacement.get(5, TimeUnit.SECONDS))
            assertTrue(writer.read(service, account) == new)
        } finally {
            replaced.countDown()
            executor.shutdownNow()
        }
    }
}
