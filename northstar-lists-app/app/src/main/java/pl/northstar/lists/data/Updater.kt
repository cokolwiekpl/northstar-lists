package pl.northstar.lists.data

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.os.Build
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import pl.northstar.lists.App
import pl.northstar.lists.BuildConfig
import java.io.IOException
import java.security.MessageDigest

sealed interface UpdateState {
    /** The installed version is the newest one the server has. */
    data object None : UpdateState
    data class Available(val release: AppRelease) : UpdateState
    data class Downloading(val release: AppRelease, val percent: Int) : UpdateState

    /** Downloaded and handed to Android, which may still ask the user to confirm. */
    data class Installing(val release: AppRelease) : UpdateState
    data class Failed(val release: AppRelease) : UpdateState
}

/**
 * Updates the app from the build kept on the server.
 *
 * The build goes straight from the network into an Android install session. Android refuses it
 * unless it is signed with the same key as the installed app, so the server cannot push anything
 * but a genuine newer version.
 */
class Updater(
    private val context: Context,
    private val settings: Settings,
    private val api: Api,
    private val scope: CoroutineScope,
) {
    private val _state = MutableStateFlow<UpdateState>(UpdateState.None)
    val state: StateFlow<UpdateState> = _state

    private val busy get() = _state.value is UpdateState.Downloading || _state.value is UpdateState.Installing

    /** Asks the server whether it has a newer build. Stays quiet when the server cannot be reached. */
    fun check() {
        if (busy) return
        scope.launch {
            val session = settings.session.first() ?: return@launch
            val release = try {
                api.appRelease(session)
            } catch (e: IOException) {
                return@launch
            }
            if (busy) return@launch
            _state.value = if (release != null && release.versionCode > BuildConfig.VERSION_CODE) {
                UpdateState.Available(release)
            } else {
                UpdateState.None
            }
        }
    }

    /** Downloads the offered build and asks Android to install it over this app. */
    fun install() {
        val release = when (val current = _state.value) {
            is UpdateState.Available -> current.release
            is UpdateState.Failed -> current.release
            else -> return
        }
        _state.value = UpdateState.Downloading(release, 0)
        scope.launch {
            val done = try {
                val session = settings.session.first() ?: throw IOException("Signed out.")
                download(session, release)
                true
            } catch (e: IOException) {
                false
            } catch (e: SecurityException) {
                false
            }
            if (!done) _state.value = UpdateState.Failed(release)
        }
    }

    private suspend fun download(session: Session, release: AppRelease) {
        val installer = context.packageManager.packageInstaller
        // Leftovers of an update that was interrupted.
        for (old in installer.mySessions) runCatching { installer.abandonSession(old.sessionId) }

        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
            setAppPackageName(context.packageName)
            setSize(release.size)
            // An app updating itself may skip the confirmation screen; Android decides whether it does.
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
            }
        }
        val id = installer.createSession(params)
        var committed = false
        try {
            installer.openSession(id).use { install ->
                val digest = MessageDigest.getInstance("SHA-256")
                install.openWrite("app.apk", 0, release.size).use { out ->
                    api.downloadApp(session) { input ->
                        val buffer = ByteArray(64 * 1024)
                        var received = 0L
                        while (true) {
                            val read = input.read(buffer)
                            if (read < 0) break
                            out.write(buffer, 0, read)
                            digest.update(buffer, 0, read)
                            received += read
                            val percent = if (release.size > 0) (received * 100 / release.size).toInt().coerceAtMost(100) else 0
                            _state.value = UpdateState.Downloading(release, percent)
                        }
                    }
                    install.fsync(out)
                }
                val sha256 = digest.digest().joinToString("") { "%02x".format(it) }
                if (sha256 != release.sha256) throw IOException("The downloaded build is damaged.")

                _state.value = UpdateState.Installing(release)
                val flags = PendingIntent.FLAG_UPDATE_CURRENT or
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) PendingIntent.FLAG_MUTABLE else 0
                val result = PendingIntent.getBroadcast(context, id, Intent(context, UpdateReceiver::class.java), flags)
                install.commit(result.intentSender)
                committed = true
            }
        } finally {
            if (!committed) runCatching { installer.abandonSession(id) }
        }
    }

    /** Called with the outcome Android reports for the install session. */
    fun onInstallResult(status: Int) {
        val release = (_state.value as? UpdateState.Installing)?.release ?: return
        _state.value = when (status) {
            PackageInstaller.STATUS_SUCCESS -> UpdateState.None
            PackageInstaller.STATUS_FAILURE_ABORTED -> UpdateState.Available(release)
            else -> UpdateState.Failed(release)
        }
    }
}

/** Receives what Android says about the install session started by [Updater]. */
class UpdateReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
        if (status == PackageInstaller.STATUS_PENDING_USER_ACTION) {
            // Android wants the user to confirm the update: show its confirmation screen.
            val confirm = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                intent.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)
            } else {
                @Suppress("DEPRECATION")
                intent.getParcelableExtra(Intent.EXTRA_INTENT)
            }
            if (confirm != null) {
                context.startActivity(confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                return
            }
        }
        (context.applicationContext as App).container.updater.onInstallResult(status)
    }
}
