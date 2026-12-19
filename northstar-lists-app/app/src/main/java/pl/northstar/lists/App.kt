package pl.northstar.lists

import android.app.Application
import android.content.Context
import android.os.Build
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ProcessLifecycleOwner
import androidx.room.Room
import androidx.room.withTransaction
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import pl.northstar.lists.data.Api
import pl.northstar.lists.data.ApiException
import pl.northstar.lists.data.AppDatabase
import pl.northstar.lists.data.MIGRATION_1_2
import pl.northstar.lists.data.NotListsServerException
import pl.northstar.lists.data.Repository
import pl.northstar.lists.data.Settings
import pl.northstar.lists.data.SyncManager
import pl.northstar.lists.data.Updater
import pl.northstar.lists.data.normalizeUrl
import java.io.IOException

class App : Application() {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
        // App on screen: sync and listen for changes from other devices. In the background: drop the connection.
        ProcessLifecycleOwner.get().lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onStart(owner: LifecycleOwner) {
                container.sync.requestSync()
                container.sync.startLive()
                container.updater.check()
            }

            override fun onStop(owner: LifecycleOwner) {
                container.sync.stopLive()
            }
        })
    }
}

/** Why signing in failed; the sign-in screen turns it into a translated message. */
sealed interface LoginError {
    data object InvalidUrl : LoginError
    data object Unreachable : LoginError
    data object NotListsServer : LoginError
    data object WrongPassword : LoginError
    data object TooManyAttempts : LoginError
    data class Server(val code: Int) : LoginError
}

/** Objects that live as long as the app process. */
class AppContainer(context: Context) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val db = Room.databaseBuilder(context, AppDatabase::class.java, "lists.db")
        .addMigrations(MIGRATION_1_2)
        .build()
    private val api = Api()

    val settings = Settings(context)
    val sync = SyncManager(context, db, settings, api, scope)
    val repo = Repository(db, sync, scope)
    val updater = Updater(context.applicationContext, settings, api, scope)

    /** Signs this device in to the server. Returns null on success, otherwise the reason it failed. */
    suspend fun login(urlInput: String, password: String): LoginError? {
        return try {
            val url = normalizeUrl(urlInput)
            api.health(url)
            val response = api.login(url, password, "${Build.MANUFACTURER} ${Build.MODEL}")
            if (settings.serverId() != response.serverId) {
                // A different server than last time: it needs everything that is on this device.
                db.withTransaction {
                    db.dao().markAllListsDirty()
                    db.dao().markAllItemsDirty()
                    db.dao().markAllHistoryDirty()
                }
                settings.setSyncPoint(response.serverId, 0)
            }
            settings.saveLogin(url, response.token)
            sync.requestSync()
            updater.check()
            null
        } catch (e: NotListsServerException) {
            LoginError.NotListsServer
        } catch (e: ApiException) {
            when (e.code) {
                401 -> LoginError.WrongPassword
                429 -> LoginError.TooManyAttempts
                else -> LoginError.Server(e.code)
            }
        } catch (e: IOException) {
            LoginError.Unreachable
        } catch (e: IllegalArgumentException) {
            LoginError.InvalidUrl
        }
    }

    /** Signs this device out and removes the lists from it; they stay on the server. */
    suspend fun logout() {
        val session = settings.session.first()
        settings.clearSession()
        db.withTransaction {
            db.dao().clearItems()
            db.dao().clearLists()
            db.dao().clearHistory()
        }
        if (session != null) runCatching { api.logout(session) }
    }
}
