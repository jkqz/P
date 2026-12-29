package app.prismo.update

import android.app.Application
import android.content.Intent
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

sealed interface UpdateState {
    data object None : UpdateState
    data class Available(val info: UpdateInfo) : UpdateState
    /** [total] is 0 when the server didn't say how big the download is. */
    data class Downloading(val info: UpdateInfo, val done: Long, val total: Long) : UpdateState
    data class NeedsPermission(val info: UpdateInfo) : UpdateState
    /** Copying the APK to Android's installer, [progress] from 0 to 1. */
    data class Preparing(val info: UpdateInfo, val progress: Float) : UpdateState
    /** Android's confirm screen should open as soon as Prismo is in front. */
    data class Confirm(val info: UpdateInfo, val prompt: Intent) : UpdateState
    /** The confirm screen was opened. Android reports nothing more until it finishes or fails. */
    data class Installing(val info: UpdateInfo, val prompt: Intent) : UpdateState
    data class Failed(val info: UpdateInfo, val reason: String) : UpdateState
}

/** Checks for an update every time the app starts and drives the download and install. */
class UpdateViewModel(app: Application) : AndroidViewModel(app) {

    private val updater = Updater(app)
    private val _state = MutableStateFlow<UpdateState>(UpdateState.None)
    val state: StateFlow<UpdateState> = _state.asStateFlow()

    init {
        viewModelScope.launch {
            // No network or a private repo just means no update banner.
            val info = runCatching { updater.check() }.getOrNull()
            if (info != null) _state.value = UpdateState.Available(info)
        }
        viewModelScope.launch {
            InstallResultReceiver.events.collect(::onInstallEvent)
        }
    }

    fun update() {
        val info = when (val s = _state.value) {
            is UpdateState.Available -> s.info
            is UpdateState.NeedsPermission -> s.info
            is UpdateState.Failed -> s.info
            else -> return
        }
        if (!updater.canInstall()) {
            _state.value = UpdateState.NeedsPermission(info)
            getApplication<Application>().startActivity(updater.installPermissionIntent())
            return
        }
        _state.value = UpdateState.Downloading(info, 0, 0)
        viewModelScope.launch {
            try {
                val apk = updater.download(info) { done, total ->
                    _state.value = UpdateState.Downloading(info, done, total)
                }
                _state.value = UpdateState.Preparing(info, 0f)
                // From here on the installer's events move the state along.
                updater.install(apk) { _state.value = UpdateState.Preparing(info, it) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.value = UpdateState.Failed(info, e.message ?: "Download failed")
            }
        }
    }

    /** Opens Android's confirm screen, for the first time or again if it got lost. */
    fun showPrompt() {
        val (info, prompt) = when (val s = _state.value) {
            is UpdateState.Confirm -> s.info to s.prompt
            is UpdateState.Installing -> s.info to s.prompt
            else -> return
        }
        _state.value = try {
            getApplication<Application>().startActivity(Intent(prompt).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            UpdateState.Installing(info, prompt)
        } catch (e: Exception) {
            UpdateState.Failed(info, e.message ?: "Couldn't open Android's install prompt")
        }
    }

    fun dismiss() {
        _state.value = UpdateState.None
    }

    private fun onInstallEvent(event: InstallEvent) {
        val info = when (val s = _state.value) {
            is UpdateState.Preparing -> s.info
            is UpdateState.Confirm -> s.info
            is UpdateState.Installing -> s.info
            else -> return
        }
        _state.value = when (event) {
            is InstallEvent.ConfirmNeeded -> UpdateState.Confirm(info, event.prompt)
            InstallEvent.Cancelled -> UpdateState.Available(info)
            is InstallEvent.Failed -> UpdateState.Failed(info, event.reason)
        }
    }
}
