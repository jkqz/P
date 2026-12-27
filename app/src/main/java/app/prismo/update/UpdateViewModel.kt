package app.prismo.update

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

sealed interface UpdateState {
    data object None : UpdateState
    data class Available(val info: UpdateInfo) : UpdateState
    data class Downloading(val info: UpdateInfo, val progress: Float) : UpdateState
    data class NeedsPermission(val info: UpdateInfo) : UpdateState
    data class Installing(val info: UpdateInfo) : UpdateState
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
        viewModelScope.launch {
            try {
                _state.value = UpdateState.Downloading(info, 0f)
                val apk = updater.download(info) { p -> _state.value = UpdateState.Downloading(info, p) }
                _state.value = UpdateState.Installing(info)
                updater.install(apk)
            } catch (e: Exception) {
                _state.value = UpdateState.Failed(info, e.message ?: "Download failed")
            }
        }
    }

    fun dismiss() {
        _state.value = UpdateState.None
    }
}
