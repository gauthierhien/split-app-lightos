package com.gauthierhien.split.share

import java.time.Instant
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * When the shared group talks to the relay (spec 6.4): on opening the tool or coming back to it,
 * about 2 s after the last edit, and when the connection comes back with changes waiting. No
 * polling. Changes still waiting after a failed send are left to one background job
 * ([retryLater]), which runs until they are sent.
 *
 * Without a share, [Sharing.sync] returns at once: nothing here ever reaches the network.
 */
class SyncScheduler(
    private val sharing: Sharing,
    private val scope: CoroutineScope,
    private val retryLater: () -> Unit,
    private val clock: () -> Instant = Instant::now,
    private val debounceMillis: Long = DEBOUNCE_MILLIS,
    private val openIntervalMillis: Long = OPEN_INTERVAL_MILLIS,
) {
    private var pushJob: Job? = null
    @Volatile private var lastPull: Instant? = null

    /**
     * The group is on screen: fetch the other phone's changes. Going back and forth between the
     * group and its sub-screens doesn't fetch again within [openIntervalMillis].
     */
    fun onOpen(): Job? {
        val now = clock()
        val last = lastPull
        if (last != null && now.toEpochMilli() - last.toEpochMilli() < openIntervalMillis) return null
        lastPull = now
        return scope.launch { run(pull = true) }
    }

    /** An edit while sharing: edits within [debounceMillis] of each other go in one request. */
    fun onLocalChange(): Job {
        pushJob?.cancel()
        return scope.launch {
            sharing.markPending()
            delay(debounceMillis)
            run(pull = false)
        }.also { pushJob = it }
    }

    /** The connection is back: send what's waiting, if anything. */
    fun onConnected(): Job = scope.launch {
        if (sharing.isPending()) run(pull = false)
    }

    /**
     * One sync. Returns true when changes are still waiting for a reason that may pass (no
     * connection, relay busy); they go to the background job unless this is that job ([retry]
     * false: it asks to run again itself).
     */
    suspend fun run(pull: Boolean, retry: Boolean = true): Boolean {
        sharing.sync(pull)
        val problem = (sharing.status.value as? ShareStatus.On)?.problem
        val waiting = sharing.isPending() &&
            (problem == ShareStatus.Problem.Offline || problem == ShareStatus.Problem.Unavailable)
        if (waiting && retry) retryLater()
        return waiting
    }

    companion object {
        const val DEBOUNCE_MILLIS = 2_000L
        const val OPEN_INTERVAL_MILLIS = 30_000L
    }
}
