package com.gauthierhien.split.share

import com.gauthierhien.split.logic.Sync
import com.gauthierhien.split.model.Person
import com.gauthierhien.split.model.SplitData
import com.gauthierhien.split.store.Repository
import java.time.Instant
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * This phone's side of a share, kept in the tool's DataStore, never in files/shared: the key
 * must not leave the phone in a Tool Manager backup.
 */
data class ShareState(
    val link: ShareLink,
    /** The relay's revision this phone last saw. */
    val rev: Int = 0,
    /** Local changes the relay hasn't got yet. */
    val pending: Boolean = false,
)

interface ShareStore {
    suspend fun load(): ShareState?
    suspend fun save(state: ShareState)
    suspend fun clear()
}

/** What the Sharing screen and the expenses show. */
sealed interface ShareStatus {
    data object Off : ShareStatus
    data class On(
        val lastSync: Instant? = null,
        val problem: Problem? = null,
        val syncing: Boolean = false,
        /** Local changes the relay hasn't got yet. */
        val pending: Boolean = false,
    ) : ShareStatus

    enum class Problem {
        /** Changes are kept and sent when the connection is back. */
        Offline,
        /** Relay busy or down: "Sharing is unavailable right now". */
        Unavailable,
        /** The relay doesn't know the expenses any more (expired). */
        Gone,
    }
}

/**
 * Sharing the expenses with one other phone (spec 6.3): pairing, and the pull, merge, push cycle.
 * Every call is safe to make offline: the expenses itself never depends on the relay.
 */
/** Which person this phone is (spec 4), kept outside the shared data. */
interface Me {
    fun get(): Person
    suspend fun set(person: Person)
}

class Sharing(
    private val repo: Repository,
    private val relay: Relay,
    private val store: ShareStore,
    private val me: Me,
    private val clock: () -> Instant = Instant::now,
) {
    private val mutex = Mutex()
    private val _status = MutableStateFlow<ShareStatus>(ShareStatus.Off)
    val status: StateFlow<ShareStatus> = _status.asStateFlow()
    private val _stoppedElsewhere = MutableStateFlow(false)

    /**
     * The other phone stopped sharing and this one turned sharing off by itself (spec 6.3). Kept
     * in memory only: the expenses says so during this visit, until the person leaves the tool.
     */
    val stoppedElsewhere: StateFlow<Boolean> = _stoppedElsewhere.asStateFlow()

    /** Called when the person leaves the tool: the note was seen. */
    fun dismissStoppedNote() {
        _stoppedElsewhere.value = false
    }

    /** Reads the stored state; call once at start. */
    suspend fun restore() {
        val state = store.load() ?: return
        if (_status.value == ShareStatus.Off) _status.value = ShareStatus.On(pending = state.pending)
    }

    /** The current code, as this phone shows it (its own identity as the owner). */
    suspend fun link(): ShareLink? = store.load()?.link?.copy(owner = me.get())

    /**
     * "Show code" on the first phone: a new group id and key, and this phone's group sent to the
     * relay. Needs the connection (the code would be useless otherwise).
     */
    suspend fun start(): ShareLink = mutex.withLock {
        store.load()?.let { return it.link.copy(owner = me.get()) }
        val link = ShareLink.create(me.get())
        val saved = relay.put(link, seal(link, repo.data.value), ifMatch = null)
        val rev = (saved as? PutResult.Saved)?.rev ?: throw RelayException.Unavailable(409)
        store.save(ShareState(link, rev))
        _status.value = ShareStatus.On(lastSync = clock())
        _stoppedElsewhere.value = false
        link
    }

    /**
     * "Scan code" on the second phone: its own group is merged with the shared one, nothing is
     * lost on either side. Throws [RelayException.Gone] when the code points at no group.
     */
    suspend fun join(link: ShareLink) = mutex.withLock {
        val remote = relay.get(link) ?: throw RelayException.Gone(404)
        decode(link, remote.blob) // A code whose blob can't be opened changes nothing here.
        // This phone becomes the other person of the one that showed the code (spec 7.3).
        val mine = link.owner.other
        repo.prepareJoin(swap = me.get() != mine)
        me.set(mine)
        store.save(ShareState(link, rev = 0, pending = true))
        _status.value = ShareStatus.On(syncing = true)
        _stoppedElsewhere.value = false
        cycle(ShareState(link, rev = 0, pending = true), remote)
    }

    /**
     * Pull, merge, push. With nothing pending and [pull] false, nothing is sent. With local
     * changes and a known revision, the push goes first: one request when nobody else wrote.
     */
    suspend fun sync(pull: Boolean = true) = mutex.withLock {
        val state = store.load() ?: return@withLock
        if (!pull && !state.pending) return@withLock
        _status.value = on { it.copy(syncing = true) }
        try {
            if (!pull && state.rev > 0) {
                when (val result = relay.put(state.link, seal(state.link, repo.data.value), state.rev)) {
                    is PutResult.Saved -> done(state.copy(rev = result.rev, pending = false))
                    is PutResult.Conflict -> cycle(state, result.current)
                }
            } else {
                val remote = relay.get(state.link)
                if (remote == null) recreate(state) else cycle(state, remote)
            }
        } catch (e: RelayException.Stopped) {
            // The other phone pressed STOP: the code is dead, so this phone lets go of it too.
            store.clear()
            _status.value = ShareStatus.Off
            _stoppedElsewhere.value = true
        } catch (e: RelayException) {
            _status.value = on {
                it.copy(
                    syncing = false,
                    pending = state.pending,
                    problem = when (e) {
                        is RelayException.Offline -> ShareStatus.Problem.Offline
                        is RelayException.Unavailable -> ShareStatus.Problem.Unavailable
                        is RelayException.Gone -> ShareStatus.Problem.Gone
                        is RelayException.Stopped -> error("handled above")
                    },
                )
            }
        }
    }

    /** Marks local changes as waiting for the relay (called after every edit while sharing). */
    suspend fun markPending() {
        val state = store.load() ?: return
        if (!state.pending) store.save(state.copy(pending = true))
        if (_status.value is ShareStatus.On) _status.value = on { it.copy(pending = true) }
    }

    suspend fun isPending(): Boolean = store.load()?.pending == true

        /**
     * STOP (spec 6.3): deletes the expenses from the relay, so sharing ends on both phones and the
     * code stops working, then forgets the code here. Each phone keeps its copy. Needs the
     * connection: throws [RelayException.Offline] or [RelayException.Unavailable] and keeps
     * sharing otherwise.
     */
    suspend fun stop() = mutex.withLock {
        val state = store.load()
        if (state != null) {
            try {
                relay.delete(state.link)
            } catch (e: RelayException.Gone) {
                // Expired, or a code that never worked: nothing left to delete.
            }
        }
        store.clear()
        _status.value = ShareStatus.Off
    }

    /** Merges [remote] into the expenses and sends the result back when it differs; one retry on 409. */
    private suspend fun cycle(state: ShareState, first: Remote) {
        var remote = first
        repeat(MAX_ATTEMPTS) {
            val theirs = decode(state.link, remote.blob)
            val merged = repo.mergeRemote(theirs)
            if (Sync.shared(merged) == Sync.shared(theirs)) {
                done(state.copy(rev = remote.rev, pending = false))
                return
            }
            when (val result = relay.put(state.link, seal(state.link, merged), remote.rev)) {
                is PutResult.Saved -> {
                    done(state.copy(rev = result.rev, pending = false))
                    return
                }
                is PutResult.Conflict -> remote = result.current
            }
        }
        // Still racing the other phone: keep the changes pending for the next sync.
        store.save(state.copy(rev = remote.rev, pending = true))
        _status.value = on { it.copy(syncing = false, pending = true) }
    }

    /** The relay forgot the expenses (180 days without a write): this phone puts it back. */
    private suspend fun recreate(state: ShareState) {
        when (val result = relay.put(state.link, seal(state.link, repo.data.value), ifMatch = null)) {
            is PutResult.Saved -> done(state.copy(rev = result.rev, pending = false))
            is PutResult.Conflict -> cycle(state, result.current)
        }
    }

    private suspend fun done(state: ShareState) {
        store.save(state)
        _status.value = ShareStatus.On(lastSync = clock())
    }

    private fun on(change: (ShareStatus.On) -> ShareStatus.On): ShareStatus =
        change(_status.value as? ShareStatus.On ?: ShareStatus.On())

    companion object {
        private const val MAX_ATTEMPTS = 2

        /** The group as the relay stores it (all of it is shared). */
        fun seal(link: ShareLink, data: SplitData): ByteArray =
            ShareCrypto.seal(
                link,
                Repository.compactJson.encodeToString(SplitData.serializer(), Sync.shared(data)).toByteArray(Charsets.UTF_8),
            )

        /** Throws [RelayException.Gone] when the blob can't be opened with this link. */
        fun decode(link: ShareLink, blob: ByteArray): SplitData {
            return runCatching {
                val text = ShareCrypto.open(link, blob).toString(Charsets.UTF_8)
                Repository.json.decodeFromString(SplitData.serializer(), text)
            }.getOrElse { throw RelayException.Gone(403) }
        }
    }
}
