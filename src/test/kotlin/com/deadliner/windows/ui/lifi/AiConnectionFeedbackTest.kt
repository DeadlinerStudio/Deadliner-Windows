package com.deadliner.windows.ui.lifi

import com.deadliner.windows.ai.MonthlyInsightSettings
import com.deadliner.windows.ai.ProbeResponse
import com.deadliner.windows.ai.ProbeTransport
import kotlinx.coroutines.*
import kotlin.test.*

class AiConnectionFeedbackTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
    private val feedback = AiConnectionFeedback()

    @AfterTest fun close() { scope.cancel() }

    private fun test(status: Int, gate: CompletableDeferred<Unit>) {
        feedback.test(scope, "https://example.test/v1", "fixture", "synthetic", ProbeTransport { _, _, _, _ ->
            withContext(NonCancellable) { gate.await() }
            ProbeResponse(status, byteArrayOf())
        })
    }

    @Test fun lateProbeCannotOverwriteOrEnableNewProbe() {
        val first = CompletableDeferred<Unit>()
        val second = CompletableDeferred<Unit>()
        test(401, first)
        assertTrue(feedback.probing)
        feedback.invalidate()
        assertFalse(feedback.probing)
        test(200, second)
        first.complete(Unit)
        assertTrue(feedback.probing)
        assertNull(feedback.message)
        second.complete(Unit)
        assertFalse(feedback.probing)
        assertTrue(MonthlyInsightSettings.isProbeSuccess(assertNotNull(feedback.message)))
        feedback.invalidate()
        assertNull(feedback.message)
    }

    @Test fun sameFormAcceptsLateProbeButOldSaveCannotLabelNewInput() {
        val gate = CompletableDeferred<Unit>()
        test(200, gate)
        val save = feedback.revision
        assertTrue(feedback.publish(save, "stored"))
        assertEquals("stored", feedback.message)
        gate.complete(Unit)
        assertTrue(MonthlyInsightSettings.isProbeSuccess(assertNotNull(feedback.message)))
        feedback.invalidate()
        assertFalse(feedback.publish(save, "obsolete"))
        assertNull(feedback.message)
    }

    @Test fun fieldValidationStaysUntilTheNextAttempt() {
        feedback.publish(feedback.revision, "required", validationError = true)
        feedback.invalidate()
        assertEquals("required", feedback.message)
        val gate = CompletableDeferred<Unit>()
        test(200, gate)
        assertNull(feedback.message)
        gate.complete(Unit)
        assertTrue(MonthlyInsightSettings.isProbeSuccess(assertNotNull(feedback.message)))
    }
}
