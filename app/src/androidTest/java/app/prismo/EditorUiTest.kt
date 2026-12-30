package app.prismo

import android.content.ContentValues
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.provider.MediaStore
import android.util.Log
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.prismo.imagefx.FacePrivacy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Walks through the editor the way a person would, on a real photo with a face,
 * and leaves a screenshot of each step in Pictures/PrzmTest for CI to collect.
 */
@RunWith(AndroidJUnit4::class)
class EditorUiTest {

    @get:Rule
    val compose = createEmptyComposeRule()

    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val resolver = instrumentation.targetContext.contentResolver
    private lateinit var viewModel: EditorViewModel
    private var shots = 0

    private fun saveImage(bitmap: Bitmap, name: String, folder: String): Uri {
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, name)
            put(MediaStore.Images.Media.MIME_TYPE, "image/png")
            put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/$folder")
        }
        val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)!!
        resolver.openOutputStream(uri)!!.use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        return uri
    }

    private fun screenshot(name: String) {
        compose.waitForIdle()
        // Give the render time to finish, then let Compose draw it: under test it only draws when asked.
        Thread.sleep(1200)
        compose.waitForIdle()
        Thread.sleep(300)
        saveImage(instrumentation.uiAutomation.takeScreenshot(), "%02d-%s.png".format(++shots, name), "PrzmTest")
    }

    private fun testPhoto(): Uri {
        val assets = instrumentation.context.assets
        val exists = runCatching { assets.open("messi5.jpg").close() }.isSuccess
        assumeTrue("test photo not downloaded", exists)
        val bitmap = assets.open("messi5.jpg").use { BitmapFactory.decodeStream(it)!! }
        return saveImage(bitmap, "input.png", "PrzmInput")
    }

    private fun settings() = viewModel.state.value.settings

    @Test
    fun walkThroughTheTools() {
        val photo = testPhoto()
        val intent = Intent(instrumentation.targetContext, MainActivity::class.java)
            .setAction(Intent.ACTION_SEND)
            .putExtra(Intent.EXTRA_STREAM, photo)
        ActivityScenario.launch<MainActivity>(intent).use { scenario ->
            scenario.onActivity { viewModel = ViewModelProvider(it)[EditorViewModel::class.java] }
            compose.waitUntil(90_000) { viewModel.state.value.let { it.analysis != null && it.rendered != null } }
            assertTrue("no face found", viewModel.state.value.analysis!!.faces.isNotEmpty())

            // Surprise edits the photo as one undo step; a second tap brings a different style.
            val untouched = settings()
            compose.onNodeWithText("Surprise me").performClick()
            compose.waitUntil(20_000) { viewModel.state.value.let { it.surprise != null && !it.surprising } }
            val first = viewModel.state.value.surprise!!
            assertEquals(first.settings, settings())
            screenshot("surprise")
            compose.onNodeWithText("Surprise me").performClick()
            compose.waitUntil(20_000) { viewModel.state.value.let { it.surprise!!.name != first.name && !it.surprising } }
            screenshot("surprise-again")
            compose.onNodeWithContentDescription("Undo").performClick()
            assertEquals(first.settings, settings())
            compose.onNodeWithContentDescription("Undo").performClick()
            assertEquals(untouched, settings())

            // Adjust
            compose.onNodeWithText("Adjust").performClick()
            compose.onNodeWithText("Exposure").assertExists()
            viewModel.updateSettings { it.copy(shadows = 0.5f, warmth = -0.4f, clarity = 0.4f) }
            screenshot("adjust")

            // Faces: entering the tool hides them, a tap on the first one shows it again.
            compose.onNodeWithText("Blur").performClick()
            compose.onNodeWithText("Eye bar").performScrollTo().performClick()
            screenshot("eye-bar")
            compose.onNodeWithText("Eye blur").performScrollTo().performClick()
            assertEquals(FacePrivacy.EYE_BLUR, settings().facePrivacy)
            screenshot("eye-blur")
            for (cover in listOf("Censor tape", "Static", "Barcode", "Silhouette")) {
                compose.onNodeWithText(cover).performScrollTo().performClick()
                assertEquals(cover, settings().facePrivacy.label)
                screenshot(cover.lowercase().replace(' ', '-'))
            }
            compose.onNodeWithText("Square blur").performScrollTo().performClick()
            compose.onNodeWithText("Choose faces or draw areas").performScrollTo().performClick()
            screenshot("faces-hidden")
            val face = viewModel.state.value.analysis!!.faces[0]
            val bitmap = viewModel.state.value.original!!
            fun androidx.compose.ui.test.TouchInjectionScope.at(x: Float, y: Float): androidx.compose.ui.geometry.Offset {
                val scale = minOf(width.toFloat() / bitmap.width, height.toFloat() / bitmap.height)
                return androidx.compose.ui.geometry.Offset(
                    (width - bitmap.width * scale) / 2f + x * bitmap.width * scale,
                    (height - bitmap.height * scale) / 2f + y * bitmap.height * scale,
                )
            }
            val stage = compose.onNodeWithContentDescription("Choose what to hide")
            stage.performTouchInput { click(at(face.centerX, face.centerY)) }
            compose.waitUntil(5_000) { settings().visibleFaces == setOf(0) }
            stage.performTouchInput { swipe(at(0.62f, 0.55f), at(0.9f, 0.9f), 400) }
            compose.waitUntil(5_000) { settings().hiddenAreas.size == 1 }
            val area = settings().hiddenAreas[0]
            assertEquals(0.62f, area.left, 0.05f)
            assertEquals(0.9f, area.bottom, 0.05f)
            screenshot("face-shown-area-hidden")
            // Tapping the drawn box removes it.
            stage.performTouchInput { click(at(0.75f, 0.7f)) }
            compose.waitUntil(5_000) { settings().hiddenAreas.isEmpty() }
            assertEquals(FacePrivacy.BLOCK, settings().facePrivacy)

            // Cutout brush
            viewModel.updateSettings { it.copy(backgroundBlur = 0.7f) }
            compose.onNodeWithText("Done").performScrollTo().performClick()
            compose.onNodeWithText("Fix the cutout by hand").performScrollTo().performClick()
            compose.waitUntil(20_000) { viewModel.state.value.cutout != null }
            screenshot("cutout-before")
            val before = viewModel.state.value.cutout
            compose.onNodeWithContentDescription("Fix the cutout").performTouchInput {
                swipe(at(0.1f, 0.8f), at(0.4f, 0.8f), 400)
            }
            compose.waitUntil(5_000) { settings().maskStrokes.size == 1 }
            assertTrue(settings().maskStrokes[0].add)
            // The pink overlay has to follow the stroke: left of the player was background before.
            compose.waitUntil(20_000) { viewModel.state.value.cutout !== before }
            fun tint(b: Bitmap) = android.graphics.Color.alpha(b.getPixel((b.width * 0.25f).toInt(), (b.height * 0.8f).toInt()))
            assertTrue("already tinted", tint(before!!) < 20)
            assertTrue("stroke not shown", tint(viewModel.state.value.cutout!!) > 100)
            screenshot("cutout-painted")
            compose.onNodeWithText("Done").performScrollTo().performClick()
            screenshot("cutout-result")

            // Text
            compose.onNodeWithText("Text").performScrollTo().performClick()
            compose.onNodeWithText("Add text").performClick()
            compose.onNode(hasSetTextAction()).performTextInput("NIGHT CITY")
            compose.onNodeWithText("Done").performClick()
            compose.waitUntil(5_000) { settings().texts.size == 1 }
            screenshot("text-neon")
            compose.onNodeWithContentDescription("Edit text").performTouchInput {
                swipe(at(0.5f, 0.5f), at(0.5f, 0.75f), 500)
            }
            compose.waitUntil(5_000) { settings().texts[0].y > 0.6f }
            compose.onNodeWithText("Label").performScrollTo().performClick()
            screenshot("text-label")

            // Undo takes the style change back.
            Thread.sleep(700)
            compose.onNodeWithContentDescription("Undo").performClick()
            assertEquals(app.prismo.imagefx.TextStyle.NEON, settings().texts[0].style)

            // One edit on several photos
            compose.onNodeWithText("Export").performClick()
            compose.waitUntil(5_000) {
                compose.onAllNodesWithText("Apply this edit to more photos").fetchSemanticsNodes().isNotEmpty()
            }
            screenshot("export-sheet")
            instrumentation.uiAutomation.performGlobalAction(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_BACK)
            viewModel.consumeMessage()
            instrumentation.runOnMainSync { viewModel.saveBatch(listOf(photo, photo)) }
            var message: String? = null
            compose.waitUntil(120_000) {
                viewModel.state.value.message?.let { message = it }
                message != null
            }
            assertNotNull(message)
            Log.i(DetectionDeviceTest.TAG, "batch: $message")
            assertTrue(message!!, message!!.startsWith("Saved 2 photos"))
            screenshot("after-batch")
        }
    }
}
