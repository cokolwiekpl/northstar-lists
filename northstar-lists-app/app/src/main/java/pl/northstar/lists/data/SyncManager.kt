package pl.northstar.lists.data

import android.content.Context
import androidx.room.withTransaction
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import pl.northstar.lists.App
import java.io.IOException

enum class SyncStatus { Idle, Syncing, Offline }

/**
 * Exchanges changes with the server.
 *
 * The app always works on the local database. Every change marks its row as `dirty`
 * and asks for a sync; if the server is unreachable, WorkManager retries once the network
 * is back, even with the app closed. While the app is on screen, an open event stream
 * reports changes made on other devices right away.
 */
class SyncManager(
    private val context: Context,
    private val db: AppDatabase,
    private val settings: Settings,
    private val api: Api,
    private val scope: CoroutineScope,
) {
    private val dao = db.dao()
    private val mutex = Mutex()
    private val requests = Channel<Unit>(Channel.CONFLATED)
    private val _status = MutableStateFlow(SyncStatus.Idle)
    private var live: Job? = null

    val status: StateFlow<SyncStatus> = _status

    init {
        scope.launch {
            for (request in requests) {
                // A short delay batches a burst of quick changes (e.g. several checks) into one request.
                delay(300)
                if (!syncNow()) retryWhenOnline()
            }
        }
    }

    /** Asks for a background sync; simultaneous requests collapse into one. */
    fun requestSync() {
        requests.trySend(Unit)
    }

    /** Syncs right away. Returns false when it failed and is worth retrying. */
    suspend fun syncNow(): Boolean {
        val session = settings.session.first() ?: return true
        _status.value = SyncStatus.Syncing
        return try {
            mutex.withLock { exchange(session) }
            _status.value = SyncStatus.Idle
            true
        } catch (e: ApiException) {
            if (e.code == 401) {
                // Token revoked (e.g. the server password changed): go back to the sign-in screen.
                settings.clearToken()
                _status.value = SyncStatus.Idle
                true
            } else {
                _status.value = SyncStatus.Offline
                false
            }
        } catch (e: IOException) {
            _status.value = SyncStatus.Offline
            false
        }
    }

    private suspend fun exchange(session: Session) {
        // Another round is only needed when new changes appeared during the exchange.
        repeat(5) {
            val since = settings.rev()
            val sentLists = dao.dirtyLists()
            val sentItems = dao.dirtyItems()
            val sentHistory = dao.dirtyHistory()
            val response = api.sync(session, SyncRequest(since, sentLists, sentItems, sentHistory))

            val knownServer = settings.serverId()
            if ((knownServer != null && knownServer != response.serverId) || response.rev < since) {
                // The server has a different database than before (a new install or a restored backup):
                // send it everything on this device and pull the whole state from scratch.
                db.withTransaction {
                    dao.markAllListsDirty()
                    dao.markAllItemsDirty()
                    dao.markAllHistoryDirty()
                }
                settings.setSyncPoint(response.serverId, 0)
                return@repeat
            }

            db.withTransaction {
                // Sent rows stop being dirty, unless they changed in the meantime.
                for (sent in sentLists) if (dao.list(sent.id) == sent) dao.upsertList(sent.copy(dirty = false))
                for (sent in sentItems) if (dao.item(sent.id) == sent) dao.upsertItem(sent.copy(dirty = false))
                for (row in response.lists) dao.upsertList(mergeList(dao.list(row.id), row))
                for (sent in sentHistory) if (dao.historyRow(sent.id) == sent) dao.upsertHistory(sent.copy(dirty = false))
                for (row in response.items) dao.upsertItem(mergeItem(dao.item(row.id), row))
                for (row in response.history) dao.upsertHistory(mergeHistory(dao.historyRow(row.id), row))
                dao.dropDeletedHistory()
            }
            settings.setSyncPoint(response.serverId, response.rev)
            if (dao.dirtyCount() == 0) return
        }
    }

    private fun retryWhenOnline() {
        val request = OneTimeWorkRequestBuilder<SyncWorker>()
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .build()
        WorkManager.getInstance(context).enqueueUniqueWork("sync", ExistingWorkPolicy.REPLACE, request)
    }

    /** Starts listening for server changes; called when the app comes on screen. */
    fun startLive() {
        if (live?.isActive == true) return
        live = scope.launch {
            settings.session.collectLatest { session ->
                if (session == null) return@collectLatest
                var pause = 2_000L
                while (true) {
                    var first = true
                    val rejected = api.listen(session) { rev ->
                        pause = 2_000L
                        val justConnected = first
                        first = false
                        scope.launch { if (justConnected || rev != settings.rev()) requestSync() }
                    }
                    if (rejected == 401) {
                        settings.clearToken()
                        return@collectLatest
                    }
                    delay(pause)
                    pause = minOf(pause * 2, 60_000L)
                }
            }
        }
    }

    /** Stops listening; called when the app leaves the screen. */
    fun stopLive() {
        live?.cancel()
        live = null
    }
}

/** Retries the sync once the network is back. */
class SyncWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val sync = (applicationContext as App).container.sync
        return if (sync.syncNow()) Result.success() else Result.retry()
    }
}
