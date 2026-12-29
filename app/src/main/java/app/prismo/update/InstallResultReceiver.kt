package app.prismo.update

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.util.Log
import androidx.core.content.IntentCompat
import kotlinx.coroutines.flow.MutableSharedFlow

/** What Android's installer reports back after it has been handed the APK. */
sealed interface InstallEvent {
    /** Android wants the user to confirm; [prompt] opens its confirm screen. */
    data class ConfirmNeeded(val prompt: Intent) : InstallEvent
    data object Cancelled : InstallEvent
    data class Failed(val reason: String) : InstallEvent
}

/**
 * Passes the installer's reports on to the update banner. It doesn't open the confirm screen
 * itself: Android blocks that while Prismo is in the background, and the update would hang.
 */
class InstallResultReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                val prompt = IntentCompat.getParcelableExtra(intent, Intent.EXTRA_INTENT, Intent::class.java)
                events.tryEmit(
                    if (prompt != null) InstallEvent.ConfirmNeeded(prompt)
                    else InstallEvent.Failed("Android's install prompt is missing"),
                )
            }
            PackageInstaller.STATUS_SUCCESS -> Unit // Android closes the app to swap in the new version.
            PackageInstaller.STATUS_FAILURE_ABORTED -> events.tryEmit(InstallEvent.Cancelled)
            else -> {
                val message = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE)
                Log.w("Prismo", "Update install failed: $status $message")
                events.tryEmit(InstallEvent.Failed(message ?: "installer error $status"))
            }
        }
    }

    companion object {
        val events = MutableSharedFlow<InstallEvent>(extraBufferCapacity = 8)
    }
}
