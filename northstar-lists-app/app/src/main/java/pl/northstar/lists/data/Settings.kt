package pl.northstar.lists.data

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

private val Context.dataStore by preferencesDataStore("settings")

/** A signed-in device: the server address and the token issued at sign-in. */
data class Session(val url: String, val token: String)

class Settings(private val context: Context) {
    private val url = stringPreferencesKey("url")
    private val token = stringPreferencesKey("token")
    private val serverId = stringPreferencesKey("serverId")
    private val rev = longPreferencesKey("rev")

    /** Null when the device is not signed in. */
    val session: Flow<Session?> = context.dataStore.data
        .map { p ->
            val u = p[url]
            val t = p[token]
            if (u != null && t != null) Session(u, t) else null
        }
        .distinctUntilChanged()

    /** The last server address used; kept after signing out so it does not have to be typed again. */
    suspend fun lastUrl(): String = context.dataStore.data.first()[url].orEmpty()

    suspend fun serverId(): String? = context.dataStore.data.first()[serverId]

    /** Number of the last change pulled from the server. */
    suspend fun rev(): Long = context.dataStore.data.first()[rev] ?: 0

    suspend fun saveLogin(newUrl: String, newToken: String) {
        context.dataStore.edit {
            it[url] = newUrl
            it[token] = newToken
        }
    }

    suspend fun setSyncPoint(newServerId: String, newRev: Long) {
        context.dataStore.edit {
            it[serverId] = newServerId
            it[rev] = newRev
        }
    }

    /** Signs out but keeps the sync point: after signing in to the same server again, syncing carries on. */
    suspend fun clearToken() {
        context.dataStore.edit { it.remove(token) }
    }

    /** Signs out and forgets the sync point; used together with clearing the local database. */
    suspend fun clearSession() {
        context.dataStore.edit {
            it.remove(token)
            it.remove(serverId)
            it.remove(rev)
        }
    }
}
