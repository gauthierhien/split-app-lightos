package com.gauthierhien.split.share

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import java.util.Base64
import kotlinx.coroutines.flow.first

/** The share kept in the tool's DataStore (not backed up by the Tool Manager). */
class DataStoreShareStore(private val dataStore: DataStore<Preferences>) : ShareStore {
    override suspend fun load(): ShareState? {
        val prefs = dataStore.data.first()
        val id = prefs[LIST_ID] ?: return null
        val key = prefs[KEY] ?: return null
        val link = runCatching { ShareLink(id, Base64.getUrlDecoder().decode(key)) }.getOrNull() ?: return null
        return ShareState(link, rev = prefs[REV] ?: 0, pending = prefs[PENDING] ?: false)
    }

    override suspend fun save(state: ShareState) {
        dataStore.edit {
            it[LIST_ID] = state.link.listId
            it[KEY] = ShareLink.b64url(state.link.key)
            it[REV] = state.rev
            it[PENDING] = state.pending
        }
    }

    override suspend fun clear() {
        dataStore.edit {
            it.remove(LIST_ID)
            it.remove(KEY)
            it.remove(REV)
            it.remove(PENDING)
        }
    }

    private companion object {
        val LIST_ID = stringPreferencesKey("share.listId")
        val KEY = stringPreferencesKey("share.key")
        val REV = intPreferencesKey("share.rev")
        val PENDING = booleanPreferencesKey("share.pending")
    }
}
