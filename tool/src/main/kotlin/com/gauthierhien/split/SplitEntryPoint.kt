package com.gauthierhien.split

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import com.gauthierhien.split.model.Person
import com.gauthierhien.split.share.DataStoreShareStore
import com.gauthierhien.split.share.HttpRelay
import com.gauthierhien.split.share.Me
import com.gauthierhien.split.share.SHARE_SYNC_JOB
import com.gauthierhien.split.share.ShareStatus
import com.gauthierhien.split.share.Sharing
import com.gauthierhien.split.share.SyncScheduler
import com.gauthierhien.split.store.FileIo
import com.gauthierhien.split.store.Repository
import com.thelightphone.sdk.EntryPoint
import com.thelightphone.sdk.LightEntryPoint
import com.thelightphone.sdk.LightFileShare
import com.thelightphone.sdk.LightWork
import com.thelightphone.sdk.SealedLightContext
import com.thelightphone.toolmanager.ClientLeafNode
import com.thelightphone.toolmanager.ClientToolManifest
import com.thelightphone.toolmanager.FileBrowserSpec
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

@EntryPoint
object SplitEntryPoint : LightEntryPoint {
    /** Folder under files/shared that holds the tool's data (one segment: the Tool Manager rejects slashes). */
    const val DATA_DIR = Repository.DIR

    override fun getToolManagerManifest(): ClientToolManifest =
        ClientToolManifest(
            title = "Split",
            roots = listOf(
                ClientLeafNode(
                    FileBrowserSpec(
                        label = "Split",
                        path = DATA_DIR,
                        headerText = "Your shared expenses. Nothing leaves the phone except through these backups.",
                    ),
                    canBeBackedUp = true,
                ),
            ),
        )

    override suspend fun onToolManagerDataUpdate() {
        SplitApp.current()?.repo?.reload()
    }
}

/** LightFileShare writes through a temporary file and an atomic rename. */
private class FileShareIo(private val share: LightFileShare) : FileIo {
    override fun read(path: String): String? = share.read(path) { it.readText() }
    override fun write(path: String, text: String) = share.writeBytes(path, text.toByteArray(Charsets.UTF_8))
    override fun delete(path: String) {
        share.delete(path)
    }
}

/**
 * Which of the two people this phone is (spec 4). Kept in the tool's DataStore, never in
 * files/shared, so a backup restored on the other phone doesn't swap it. A until scanning
 * a code says otherwise (spec 7.3).
 */
class Identity(private val dataStore: DataStore<Preferences>, scope: CoroutineScope) : Me {
    private val _me = MutableStateFlow(Person.A)
    val me: StateFlow<Person> = _me.asStateFlow()

    init {
        scope.launch { _me.value = parse(dataStore.data.first()[ME]) }
    }

    override fun get(): Person = _me.value

    override suspend fun set(person: Person) {
        dataStore.edit { it[ME] = if (person == Person.A) "a" else "b" }
        _me.value = person
    }

    private fun parse(value: String?) = if (value == "b") Person.B else Person.A

    private companion object {
        val ME = stringPreferencesKey("me")
    }
}

/** The one repository of the tool, shared by every screen, and its sharing (spec 7). */
class SplitApp private constructor(context: SealedLightContext) {
    val repo = Repository(FileShareIo(context.fileShare))

    /** Work that outlives a screen (a sync started just before leaving one). */
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    val identity = Identity(context.dataStore, scope)

    /** Off by default: without a share, nothing ever goes on the network. */
    val sharing = Sharing(repo, HttpRelay(), DataStoreShareStore(context.dataStore), identity)

    /** When the shared expenses talk to the relay (spec 7.4). */
    val sync = SyncScheduler(sharing, scope, retryLater = { LightWork.enqueue(context, SHARE_SYNC_JOB) })

    init {
        scope.launch { sharing.restore() }
        repo.onLocalChange = { sync.onLocalChange() }
        // While sharing, changes kept offline go out as soon as the connection is back. Any
        // change of network counts: the SDK's status can miss the moment the phone went offline.
        // onConnected does nothing unless changes are waiting.
        scope.launch {
            sharing.status.map { it is ShareStatus.On }.distinctUntilChanged().collectLatest { on ->
                if (on) {
                    context.connectivity.observeNetworkStatus()
                        .filter { it.isConnected }
                        .collect { sync.onConnected() }
                }
            }
        }
    }

    companion object {
        @Volatile private var instance: SplitApp? = null

        fun current(): SplitApp? = instance

        fun get(context: SealedLightContext): SplitApp =
            instance ?: synchronized(this) { instance ?: SplitApp(context).also { instance = it } }
    }
}
