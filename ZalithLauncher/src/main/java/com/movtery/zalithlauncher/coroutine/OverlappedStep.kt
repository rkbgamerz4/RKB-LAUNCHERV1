/*
 * RKB / ORBIT - runs a launch step in the background while the sequential task list keeps going.
 *
 * Why: TaskFlowExecutor runs the tasks of a phase strictly one after another. The pre-launch account check is a
 * network round-trip (token validation / refresh) and the mod scan + game-file verification are disk work that do not
 * need its result, so running them one after another simply adds the waiting times together.
 *
 * Guarantees (unit-tested):
 *  - [start] returns immediately; the step runs concurrently.
 *  - [await] rethrows the ORIGINAL exception object (not a stack-trace-recovery copy), so type checks and fields such
 *    as LaunchReloginRequired.account keep working.
 *  - [throwIfFailed] never blocks: it lets a later step stop early when the background step has already failed,
 *    so no downloads are wasted on a launch that cannot continue.
 *  - A failure in the step never cancels anything else (SupervisorJob); [cancel] stops it.
 */
package com.movtery.zalithlauncher.coroutine

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel

class OverlappedStep(dispatcher: CoroutineDispatcher = Dispatchers.IO) {
    private val scope = CoroutineScope(SupervisorJob() + dispatcher)
    private var deferred: Deferred<Unit>? = null

    /** Starts [block] right away on the background dispatcher. May be called once. */
    fun start(block: suspend () -> Unit) {
        check(deferred == null) { "OverlappedStep already started" }
        deferred = scope.async { block() }
    }

    val isStarted: Boolean get() = deferred != null

    /** Waits for the step. Rethrows its original exception; throws CancellationException if the step was cancelled. */
    suspend fun await() {
        val d = checkNotNull(deferred) { "OverlappedStep was not started" }
        d.join()
        rethrowIfFailed(d)
    }

    /** Non-blocking: throws the step's original exception only if it has already failed. */
    fun throwIfFailed() {
        val d = deferred ?: return
        if (d.isCompleted) rethrowIfFailed(d)
    }

    /** Stops the step if it is still running and releases its scope. Safe to call repeatedly. */
    fun cancel() {
        scope.cancel()
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    private fun rethrowIfFailed(d: Deferred<Unit>) {
        d.getCompletionExceptionOrNull()?.let { throw it }
    }
}
