package com.bambusnaptap.nfc

import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class NfcControllerTest {

    @Test
    fun bug13_busyDropGuard_dropsConcurrentMicroBouncesAndAcceptsNextTapAfterCompletion() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val controller = NfcController(nfcDispatcher = dispatcher)

        val gate = CompletableDeferred<Unit>()
        val handledCount = AtomicInteger(0)

        // Tap 1 enters in-flight state
        val accepted1 = controller.dispatchTag(
            classify = { NfcTagEvent.UnsupportedTagDetected("11223344", emptyList()) },
            onTagEvent = {
                handledCount.incrementAndGet()
                gate.await()
            },
        )
        assertTrue("First tap must be accepted", accepted1)

        // Concurrent micro-bounces while Tap 1 is in flight must be dropped immediately
        val accepted2 = controller.dispatchTag(
            classify = { NfcTagEvent.UnsupportedTagDetected("11223344", emptyList()) },
            onTagEvent = { handledCount.incrementAndGet() },
        )
        val accepted3 = controller.dispatchTag(
            classify = { NfcTagEvent.UnsupportedTagDetected("55667788", emptyList()) },
            onTagEvent = { handledCount.incrementAndGet() },
        )
        assertFalse("Concurrent bounce #2 must be dropped while busy", accepted2)
        assertFalse("Concurrent bounce #3 must be dropped while busy", accepted3)

        // Complete Tap 1
        gate.complete(Unit)
        advanceUntilIdle()
        assertEquals(1, handledCount.get())

        // After Tap 1 finishes, Tap 4 must be accepted cleanly
        val accepted4 = controller.dispatchTag(
            classify = { NfcTagEvent.UnsupportedTagDetected("AABBCCDD", emptyList()) },
            onTagEvent = { handledCount.incrementAndGet() },
        )
        assertTrue("Next tap after completion must be accepted", accepted4)
        advanceUntilIdle()
        assertEquals(2, handledCount.get())
    }

    @Test
    fun bug13_busyDropGuard_releasesBusyFlagEvenWhenHandlerThrows() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val controller = NfcController(nfcDispatcher = dispatcher)

        val accepted1 = controller.dispatchTag(
            classify = { NfcTagEvent.UnsupportedTagDetected("11223344", emptyList()) },
            onTagEvent = { throw RuntimeException("Simulated HAL failure") },
        )
        assertTrue(accepted1)
        advanceUntilIdle()

        val handledAfterError = AtomicInteger(0)
        val accepted2 = controller.dispatchTag(
            classify = { NfcTagEvent.UnsupportedTagDetected("AABBCCDD", emptyList()) },
            onTagEvent = { handledAfterError.incrementAndGet() },
        )
        assertTrue("Busy flag must be released after handler failure", accepted2)
        advanceUntilIdle()
        assertEquals(1, handledAfterError.get())
    }
}
