package com.movtery.zalithlauncher.coroutine

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.util.concurrent.CancellationException

class OverlappedStepTest {
    private class Boom(val payload: String) : RuntimeException("boom $payload")

    @Test
    fun startReturnsImmediatelyAndTheStepRunsConcurrently() = runBlocking {
        val step = OverlappedStep(Dispatchers.Default)
        val stepReady = CompletableDeferred<Unit>()
        val mainReady = CompletableDeferred<Unit>()
        // Each side can only finish after the other has started: this only completes if they truly overlap.
        step.start {
            mainReady.await()
            stepReady.complete(Unit)
        }
        mainReady.complete(Unit)
        withTimeout(5_000) { stepReady.await() }
        withTimeout(5_000) { step.await() }
        step.cancel()
    }

    @Test
    fun overlappingSavesTheShorterOfTheTwoWaitingTimes() = runBlocking {
        val step = OverlappedStep(Dispatchers.Default)
        val t0 = System.nanoTime()
        step.start { delay(400) }          // e.g. the account check
        delay(400)                          // e.g. mod scan + verification
        step.await()
        val elapsedMs = (System.nanoTime() - t0) / 1_000_000
        // sequential would be ~800 ms; allow generous scheduling noise but stay clearly below it
        assertTrue("took $elapsedMs ms, expected well under 800", elapsedMs < 700)
        step.cancel()
    }

    @Test
    fun awaitRethrowsTheOriginalExceptionInstance() = runBlocking {
        val step = OverlappedStep(Dispatchers.Default)
        val original = Boom("account-42")
        step.start { throw original }
        try {
            step.await()
            fail("should throw")
        } catch (e: Boom) {
            assertTrue("must be the same object, not a copy", e === original)
            assertEquals("account-42", e.payload)
        }
        step.cancel()
    }

    @Test
    fun throwIfFailedNeverBlocksAndOnlyThrowsAfterFailure() = runBlocking {
        val step = OverlappedStep(Dispatchers.Default)
        val release = CompletableDeferred<Unit>()
        step.throwIfFailed()                // not started: no-op
        step.start {
            release.await()
            throw Boom("late")
        }
        step.throwIfFailed()                // still running: must return immediately, not wait
        release.complete(Unit)
        withTimeout(5_000) {
            while (true) {
                try { step.throwIfFailed(); delay(5) } catch (e: Boom) { break }
            }
        }
        step.cancel()
    }

    @Test
    fun successDoesNotThrow() = runBlocking {
        val step = OverlappedStep(Dispatchers.Default)
        step.start { delay(10) }
        step.await()
        step.throwIfFailed()
        step.await()                        // awaiting twice is fine
        step.cancel()
    }

    @Test
    fun cancelStopsARunningStepAndAwaitReportsCancellation() = runBlocking {
        val step = OverlappedStep(Dispatchers.Default)
        val started = CompletableDeferred<Unit>()
        val stopped = CompletableDeferred<Unit>()
        step.start {
            try {
                started.complete(Unit)
                delay(60_000)
            } finally {
                stopped.complete(Unit)
            }
        }
        withTimeout(5_000) { started.await() }
        step.cancel()
        withTimeout(5_000) { stopped.await() }
        try {
            step.await()
            fail("cancelled")
        } catch (e: CancellationException) {
            // expected
        }
    }

    @Test
    fun aFailingStepDoesNotCancelTheCaller() = runBlocking {
        val step = OverlappedStep(Dispatchers.Default)
        step.start { throw Boom("x") }
        try { step.await() } catch (_: Boom) { }
        // the caller is still alive and can keep working
        delay(10)
        assertTrue(true)
        step.cancel()
    }

    @Test
    fun misuseIsReported() = runBlocking {
        val step = OverlappedStep(Dispatchers.Default)
        assertFalse(step.isStarted)
        try { step.await(); fail("not started") } catch (_: IllegalStateException) { }
        step.start { }
        assertTrue(step.isStarted)
        try { step.start { }; fail("twice") } catch (_: IllegalStateException) { }
        step.cancel()
    }
}
