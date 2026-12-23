package com.openpitchai.app.sync

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.roundToLong

/**
 * Short polling for relays in poll mode (docs/SYNC_PROTOCOL.md 9.6): one request every few seconds, never held open.
 * A port of web/src/sync/poller.ts. The schedule is plain functions so it is unit tested without a device.
 */
object PollSchedule {
    const val FAST_MS = 1750L              // while a join or approve screen is open and waiting
    const val IDLE_AFTER_MS = 60_000L      // no interaction for this long: slow down
    const val IDLE_POLL_MS = 15_000L
    const val HIDDEN_POLL_MS = 60_000L     // app in the background (the hub normally pauses instead)
    const val FAST_WINDOW_MS = 5 * 60_000L // the approval window; a fast hold never outlives it by default
    const val MIN_GAP_MS = 400L            // two polls are never closer than this, whoever asks
    const val MIN_GAP_AFTER_ERROR_MS = 1500L
    val ERROR_BACKOFF_MS = longArrayOf(2000, 4000, 8000, 16000, 32000, 60000)

    data class Context(
        /** The relay's advertised interval. */ val pollMs: Long,
        /** App not visible. */ val hidden: Boolean = false,
        /** Time since the last touch. */ val idleForMs: Long = 0,
        /** A join or approve screen is waiting. */ val fast: Boolean = false,
        /** Consecutive failures. */ val errors: Int = 0
    )

    /** +/-10 % (+/-20 % for error backoff) so clients do not poll in step. */
    fun jitter(ms: Long, spread: Double = 0.1, rand: () -> Double = Math::random): Long = (ms * (1 - spread + rand() * 2 * spread)).roundToLong()

    fun errorDelay(errors: Int, rand: () -> Double = Math::random): Long =
        jitter(ERROR_BACKOFF_MS[(maxOf(errors, 1) - 1).coerceAtMost(ERROR_BACKOFF_MS.size - 1)], 0.2, rand)

    /** The wait before the next poll. */
    fun nextDelay(c: Context, rand: () -> Double = Math::random): Long = when {
        c.errors > 0 -> errorDelay(c.errors, rand)
        c.hidden -> jitter(maxOf(HIDDEN_POLL_MS, c.pollMs), 0.1, rand)
        c.fast -> jitter(FAST_MS, 0.1, rand)
        c.idleForMs >= IDLE_AFTER_MS -> jitter(maxOf(IDLE_POLL_MS, c.pollMs), 0.1, rand)
        else -> jitter(c.pollMs, 0.1, rand)
    }
}

/**
 * Runs [pollOnce] on [PollSchedule]. [nudge] polls as soon as allowed (a local edit, a join, an approve, a share, the
 * app coming back, the network returning), but never closer than 0.4 s to the previous poll (1.5 s after a failure),
 * so nothing here can become a tight loop. Nudges that arrive while a poll runs queue exactly one more poll.
 */
class PollLoop(
    private val scope: CoroutineScope,
    private val pollOnce: suspend () -> Unit,
    private val pollMs: () -> Long,
    private val hidden: () -> Boolean = { false },
    private val fast: () -> Boolean = { false },
    /** After each request: success or not, and the failures in a row (to show "connecting" while the relay is unreachable). */
    private val onResult: (ok: Boolean, errors: Int) -> Unit = { _, _ -> },
    private val now: () -> Long = System::currentTimeMillis,
    private val rand: () -> Double = Math::random
) {
    private val wake = Channel<Unit>(Channel.CONFLATED)
    private var job: Job? = null
    @Volatile private var errors = 0
    @Volatile private var lastStart = 0L
    @Volatile private var lastActivity = now()

    val failures get() = errors
    val isRunning get() = job?.isActive == true

    fun start() {
        if (isRunning) return
        job = scope.launch { run() }
    }

    fun stop() { job?.cancel(); job = null }

    fun nudge() { wake.trySend(Unit) }

    /** The coach touched the screen. After an idle spell this brings the next poll forward. */
    fun activity() {
        val wasIdle = now() - lastActivity >= PollSchedule.IDLE_AFTER_MS
        lastActivity = now()
        if (wasIdle) nudge()
    }

    /** The delay the next poll will use if scheduled now (for tests). */
    fun currentDelay(): Long = PollSchedule.nextDelay(
        PollSchedule.Context(pollMs(), hidden(), now() - lastActivity, fast(), errors), rand
    )

    private suspend fun run() {
        var wait = 0L
        while (scope.isActive) {
            if (wait > 0) withTimeoutOrNull(wait) { wake.receive() }
            val gap = if (errors > 0) PollSchedule.MIN_GAP_AFTER_ERROR_MS else PollSchedule.MIN_GAP_MS
            val sinceLast = now() - lastStart
            if (sinceLast < gap) delay(gap - sinceLast)
            wake.tryReceive()  // a nudge that came before this poll is answered by this poll
            lastStart = now()
            val ok = try { pollOnce(); errors = 0; true } catch (e: CancellationException) { throw e } catch (e: Exception) { errors++; false }
            onResult(ok, errors)
            wait = currentDelay()
        }
    }
}
