package app.prismo

import android.app.Application
import android.graphics.Bitmap
import android.net.Uri
import android.os.SystemClock
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import app.prismo.PhotoIO.toBitmap
import app.prismo.PhotoIO.toImage
import app.prismo.imagefx.Analysis
import app.prismo.imagefx.EditSettings
import app.prismo.imagefx.Image
import app.prismo.imagefx.Look
import app.prismo.imagefx.Ops
import app.prismo.imagefx.RenderCache
import app.prismo.imagefx.Renderer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class EditorUiState(
    val original: Bitmap? = null,
    val rendered: Bitmap? = null,
    val settings: EditSettings = EditSettings(),
    val analysis: Analysis? = null,
    val analyzing: Boolean = false,
    val loading: Boolean = false,
    val saving: Boolean = false,
    val thumbnails: Map<Look, Bitmap> = emptyMap(),
    val message: String? = null,
)

class EditorViewModel(app: Application) : AndroidViewModel(app) {

    private val resolver = app.contentResolver
    private val analyzer = PhotoAnalyzer()

    private val _state = MutableStateFlow(EditorUiState())
    val state: StateFlow<EditorUiState> = _state.asStateFlow()

    private var sourceUri: Uri? = null
    private val previewSource = MutableStateFlow<Image?>(null)
    private var draftSource: Image? = null
    private var loadJob: Job? = null

    // Each keeps the per-stage results for its own resolution, so a slider only re-runs its stage onward.
    private val previewCache = RenderCache()
    private val draftCache = RenderCache()

    /** How long the last full-preview render took; slow ones get a quick draft first. */
    private var lastPreviewMs = 0L

    init {
        // Re-render the preview whenever the photo, the settings or the analysis change.
        viewModelScope.launch {
            combine(
                previewSource,
                _state.map { it.settings }.distinctUntilChanged(),
                _state.map { it.analysis }.distinctUntilChanged(),
            ) { image, settings, analysis -> Triple(image, settings, analysis) }
                .collectLatest { (image, settings, analysis) ->
                    if (image == null) return@collectLatest
                    delay(16) // Let quick slider drags coalesce.
                    val a = analysis ?: Analysis()
                    val draft = draftSource
                    if (lastPreviewMs > DRAFT_AFTER_MS && draft != null) {
                        // While a slider moves, show a quarter-size render right away;
                        // the sharp one follows once the finger rests.
                        val quick = withContext(Dispatchers.Default) {
                            draftCache.render(draft, settings, a) { ensureActive() }.toBitmap()
                        }
                        _state.update { it.copy(rendered = quick) }
                        delay(DRAFT_HOLD_MS)
                    }
                    val start = SystemClock.elapsedRealtime()
                    val bitmap = withContext(Dispatchers.Default) {
                        // Throws as soon as a newer edit arrives, instead of finishing a stale frame.
                        previewCache.render(image, settings, a) { ensureActive() }.toBitmap()
                    }
                    lastPreviewMs = SystemClock.elapsedRealtime() - start
                    _state.update { it.copy(rendered = bitmap) }
                }
        }
    }

    fun open(uri: Uri) {
        loadJob?.cancel()
        sourceUri = uri
        _state.update {
            it.copy(
                loading = true,
                analyzing = true,
                analysis = null,
                thumbnails = emptyMap(),
                rendered = null,
                // A flare placed on the previous photo would land somewhere random on this one.
                settings = it.settings.copy(flareX = null, flareY = null, stampDate = null),
            )
        }
        loadJob = viewModelScope.launch {
            try {
                val bitmap = withContext(Dispatchers.IO) { PhotoIO.decode(resolver, uri, PREVIEW_EDGE) }
                val image = withContext(Dispatchers.Default) { bitmap.toImage() }
                draftSource = withContext(Dispatchers.Default) { Ops.fit(image, DRAFT_EDGE) }
                lastPreviewMs = 0L
                // Date stamps print the day the photo was taken, when the photo says.
                val taken = withContext(Dispatchers.IO) { PhotoIO.captureDate(resolver, uri) }
                _state.update { it.copy(original = bitmap, loading = false, settings = it.settings.copy(stampDate = taken)) }
                previewSource.value = image

                launch { buildThumbnails(image) }

                val analysis = analyzer.analyze(bitmap)
                _state.update { it.copy(analysis = analysis, analyzing = false) }
            } catch (e: Exception) {
                _state.update { it.copy(loading = false, analyzing = false, message = "Couldn't open that photo") }
            }
        }
    }

    private suspend fun buildThumbnails(image: Image) {
        val thumbs = withContext(Dispatchers.Default) {
            val small = Ops.fit(image, THUMB_EDGE)
            Look.entries.associateWith { look ->
                Renderer.render(small, EditSettings().withLook(look).copy(letterbox = false), Analysis()).toBitmap()
            }
        }
        _state.update { it.copy(thumbnails = thumbs) }
    }

    fun updateSettings(transform: (EditSettings) -> EditSettings) {
        _state.update { it.copy(settings = transform(it.settings)) }
    }

    fun selectLook(look: Look) = updateSettings { it.withLook(look) }

    fun reset() = updateSettings { EditSettings(stampDate = it.stampDate) }

    fun consumeMessage() = _state.update { it.copy(message = null) }

    /** Renders the edit at full resolution and saves it to the gallery. */
    fun save() {
        val uri = sourceUri ?: return
        if (_state.value.saving) return
        val settings = _state.value.settings
        val analysis = _state.value.analysis ?: Analysis()
        _state.update { it.copy(saving = true) }
        viewModelScope.launch {
            val message = try {
                exportAndSave(uri, settings, analysis, EXPORT_EDGE)
                "Saved to Pictures/Prismo"
            } catch (e: OutOfMemoryError) {
                // Big photos on small phones: try once more at a size that fits.
                try {
                    draftCache.clear()
                    exportAndSave(uri, settings, analysis, FALLBACK_EXPORT_EDGE)
                    "Saved to Pictures/Prismo at ${FALLBACK_EXPORT_EDGE}px (not enough memory for full size)"
                } catch (e: OutOfMemoryError) {
                    "Not enough memory to export this photo"
                } catch (e: Exception) {
                    "Saving failed: ${e.message}"
                }
            } catch (e: Exception) {
                "Saving failed: ${e.message}"
            }
            _state.update { it.copy(saving = false, message = message) }
        }
    }

    /** Decodes, renders and saves entirely off the main thread; each step drops what it no longer needs. */
    private suspend fun exportAndSave(uri: Uri, settings: EditSettings, analysis: Analysis, edge: Int) {
        val decoded = withContext(Dispatchers.IO) { PhotoIO.decode(resolver, uri, edge) }
        val out = withContext(Dispatchers.Default) {
            val full = decoded.toImage()
            decoded.recycle()
            Renderer.render(full, settings, analysis).toBitmap()
        }
        try {
            withContext(Dispatchers.IO) { PhotoIO.saveToGallery(resolver, out) }
        } finally {
            out.recycle()
        }
    }

    override fun onCleared() {
        analyzer.close()
    }

    companion object {
        const val PREVIEW_EDGE = 1440
        const val EXPORT_EDGE = 3072
        const val THUMB_EDGE = 200
        const val DRAFT_EDGE = 720
        const val FALLBACK_EXPORT_EDGE = 2048

        /** Renders slower than this get a draft first while sliders move. */
        const val DRAFT_AFTER_MS = 120L

        /** How long the draft stays before the sharp render starts, so a moving finger keeps getting drafts. */
        const val DRAFT_HOLD_MS = 120L
    }
}
