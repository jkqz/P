package app.prismo

import android.content.ContentValues
import android.content.Intent
import android.graphics.Bitmap
import android.provider.MediaStore
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.test.hasProgressBarRangeInfo
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.prismo.ui.PrismoTheme
import app.prismo.ui.UpdateBanner
import app.prismo.update.InstallEvent
import app.prismo.update.InstallResultReceiver
import app.prismo.update.UpdateInfo
import app.prismo.update.UpdateState
import app.prismo.update.Updater
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/** The update banner has to show that something is happening at every step. */
@RunWith(AndroidJUnit4::class)
class UpdateBannerTest {

    @get:Rule
    val compose = createComposeRule()

    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val info = UpdateInfo(99, "0.2.99", "https://example.com/prismo.apk", "")
    private var state by mutableStateOf<UpdateState>(UpdateState.None)
    private var prompts = 0

    private fun show(first: UpdateState) {
        state = first
        compose.setContent {
            PrismoTheme {
                Column(Modifier.padding(top = 48.dp)) {
                    UpdateBanner(state, onUpdate = {}, onDismiss = {}, onShowPrompt = { prompts++ })
                }
            }
        }
        compose.waitForIdle()
    }

    private fun screenshot(name: String) {
        compose.waitForIdle()
        Thread.sleep(500)
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, "update-$name.png")
            put(MediaStore.Images.Media.MIME_TYPE, "image/png")
            put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/PrismoTest")
        }
        val resolver = instrumentation.targetContext.contentResolver
        val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)!!
        val bitmap = instrumentation.uiAutomation.takeScreenshot()
        resolver.openOutputStream(uri)!!.use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test
    fun downloadShowsHowFarItIsAndWhenItStalls() {
        show(UpdateState.Downloading(info, 0, 0))
        compose.onNodeWithText("Connecting…").assertExists()
        compose.onNode(hasProgressBarRangeInfo(ProgressBarRangeInfo.Indeterminate)).assertExists()

        state = UpdateState.Downloading(info, 12_000_000, 48_000_000)
        compose.onNodeWithText("25%").assertExists()
        compose.onNodeWithText("Keep Prismo open", substring = true).assertExists()
        compose.onNode(hasProgressBarRangeInfo(ProgressBarRangeInfo(0.25f, 0f..1f))).assertExists()
        screenshot("downloading")

        compose.mainClock.advanceTimeBy(5_000)
        compose.onNodeWithText("still trying", substring = true).assertExists()
        screenshot("stalled")

        // New data clears the warning.
        state = UpdateState.Downloading(info, 24_000_000, 48_000_000)
        compose.onNodeWithText("50%").assertExists()
        compose.onNodeWithText("Keep Prismo open", substring = true).assertExists()
    }

    @Test
    fun installKeepsMovingAndOffersThePromptAgain() {
        show(UpdateState.Confirm(info, Intent()))
        assertEquals("prompt opens by itself, once", 1, prompts)

        state = UpdateState.Installing(info, Intent())
        compose.onNode(hasProgressBarRangeInfo(ProgressBarRangeInfo.Indeterminate)).assertExists()
        compose.onNodeWithText("Show prompt").assertDoesNotExist()
        screenshot("installing")

        compose.mainClock.advanceTimeBy(21_000)
        compose.onNodeWithText("Show prompt").performClick()
        assertEquals(2, prompts)
        screenshot("waiting-for-android")
    }

    /** Hands Prismo's own APK to the real installer, up to where Android asks to confirm. */
    @Test
    fun installerReportsProgressAndAsksToConfirm() = runBlocking {
        val context = instrumentation.targetContext
        val progress = mutableListOf<Float>()
        try {
            val event = async(start = CoroutineStart.UNDISPATCHED) { InstallResultReceiver.events.first() }
            Updater(context).install(File(context.packageCodePath)) { progress += it }
            val result = withTimeout(60_000) { event.await() }
            assertTrue("got $result", result is InstallEvent.ConfirmNeeded)
            assertTrue(progress.size > 1)
            assertEquals(1f, progress.last(), 0f)
        } finally {
            val installer = context.packageManager.packageInstaller
            installer.mySessions.forEach { runCatching { installer.abandonSession(it.sessionId) } }
        }
    }
}
