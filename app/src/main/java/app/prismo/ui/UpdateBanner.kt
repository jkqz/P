package app.prismo.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.currentStateAsState
import app.prismo.update.UpdateState
import kotlinx.coroutines.delay

/** No new data for this long and the banner says the connection is slow. */
private const val STALL_MS = 4_000L

/** Installing normally takes a few seconds; after this long the prompt may have been lost. */
private const val PROMPT_LOST_MS = 20_000L

@Composable
internal fun UpdateBanner(
    state: UpdateState,
    onUpdate: () -> Unit,
    onDismiss: () -> Unit,
    onShowPrompt: () -> Unit,
) {
    if (state is UpdateState.None) return

    val lifecycle by LocalLifecycleOwner.current.lifecycle.currentStateAsState()
    val inFront = lifecycle == Lifecycle.State.RESUMED

    // Android only lets Prismo open the confirm screen while it is in front.
    LaunchedEffect(state is UpdateState.Confirm, inFront) {
        if (state is UpdateState.Confirm && inFront) onShowPrompt()
    }

    // Restarts whenever the state changes, which during a download is on every bit of new data.
    var waiting by remember { mutableStateOf(false) }
    LaunchedEffect(state, inFront) {
        waiting = false
        if (!inFront) return@LaunchedEffect
        when (state) {
            is UpdateState.Downloading -> delay(STALL_MS)
            is UpdateState.Installing -> delay(PROMPT_LOST_MS)
            else -> return@LaunchedEffect
        }
        waiting = true
    }

    Column(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 4.dp)
            .background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(12.dp))
            .padding(horizontal = 14.dp, vertical = 10.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                when (state) {
                    is UpdateState.Available -> "Prismo ${state.info.versionName} is available"
                    is UpdateState.Downloading -> "Downloading ${state.info.versionName}"
                    is UpdateState.NeedsPermission -> "Allow Prismo to install apps, then tap Update"
                    is UpdateState.Preparing, is UpdateState.Confirm -> "Preparing the install"
                    is UpdateState.Installing -> "Installing ${state.info.versionName}"
                    is UpdateState.Failed -> "Update failed: ${state.reason}"
                    UpdateState.None -> ""
                },
                Modifier.weight(1f),
                style = MaterialTheme.typography.bodyMedium,
            )
            when (state) {
                is UpdateState.Available, is UpdateState.NeedsPermission, is UpdateState.Failed -> {
                    TextButton(onClick = onDismiss) { Text("Later") }
                    Button(onClick = onUpdate) { Text(if (state is UpdateState.Failed) "Retry" else "Update") }
                }
                is UpdateState.Downloading -> if (state.total > 0) {
                    Text(
                        "${(state.done * 100 / state.total).coerceIn(0, 100)}%",
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
                is UpdateState.Installing -> if (waiting) {
                    TextButton(onClick = onShowPrompt) { Text("Show prompt") }
                }
                else -> Unit
            }
        }
        when (state) {
            is UpdateState.Downloading -> {
                ProgressBar(if (state.total > 0) state.done.toFloat() / state.total else null)
                Caption(
                    when {
                        waiting -> "${downloaded(state)}. Slow connection, still trying…"
                        state.done == 0L -> "Connecting…"
                        else -> "${downloaded(state)}. Keep Prismo open."
                    },
                )
            }
            is UpdateState.Preparing -> ProgressBar(state.progress.takeIf { it < 1f })
            is UpdateState.Confirm -> ProgressBar(null)
            is UpdateState.Installing -> {
                ProgressBar(null)
                Caption(
                    if (waiting) "Still waiting for Android. If you didn't get to confirm the update, open the prompt again."
                    else "Confirm in Android's prompt. Prismo closes when the update is in; then open it again.",
                )
            }
            else -> Unit
        }
    }
}

/** A bar filled to [progress], or one that keeps moving when there is no number to show. */
@Composable
private fun ProgressBar(progress: Float?) {
    Spacer(Modifier.height(8.dp))
    val modifier = Modifier.fillMaxWidth().height(6.dp)
    val track = MaterialTheme.colorScheme.outline
    if (progress != null) {
        LinearProgressIndicator(progress = { progress }, modifier = modifier, trackColor = track)
    } else {
        LinearProgressIndicator(modifier = modifier, trackColor = track)
    }
}

@Composable
private fun Caption(text: String) {
    Spacer(Modifier.height(6.dp))
    Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

private fun downloaded(state: UpdateState.Downloading): String {
    val done = "%.1f".format(state.done / 1e6)
    return if (state.total > 0) "$done of ${"%.1f".format(state.total / 1e6)} MB" else "$done MB"
}
