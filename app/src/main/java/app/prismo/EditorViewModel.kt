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
import app.prismo.imagefx.AspectRatio
import app.prismo.imagefx.EditSettings
import app.prismo.imagefx.Geometry
import app.prismo.imagefx.GeometryOps
import app.prismo.imagefx.History
import app.prismo.imagefx.Image
import app.prismo.imagefx.Look
import app.prismo.imagefx.Ops
import app.prismo.imagefx.Preset
import app.prismo.imagefx.RenderCache
import app.prismo.imagefx.withLookIntensity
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
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

data class EditorUiState(
    val original: Bitmap? = null,
    val rendered: Bitmap? = null,
    /** The photo with only the crop and rotation applied, for comparing with the edit. */
    val base: Bitmap? = null,
    /** While cropping: the turned photo without the crop, under the crop frame. */
    val cropFrame: Bitmap? = null,
    val cropping: Boolean = false,
    val settings: EditSettings = EditSettings(),
    val analysis: Analysis? = null,
    val analyzing: Boolean = false,
    val loading: Boolean = false,
    val saving: Boolean = false,
    val canUndo: Boolean = false,
    val canRedo: Boolean = false,
    val thumbnails: Map<Look, Bitmap> = emptyMap(),
    val presets: List<Preset> = emptyList(),
    val presetThumbnails: Map<String, Bitmap> = emptyMap(),
    val exportOptions: ExportOptions = ExportOptions(),
    val message: String? = null,
    /** The last saved photo, offered for sharing with [message]. */
    val savedUri: Uri? = null,
)

class EditorViewModel(app: Application) : AndroidViewModel(app) {

    private val resolver = app.contentResolver
    private val analyzer = PhotoAnalyzer()
    private val prefs = EditorPrefs(app)

    private val _state = MutableStateFlow(
        EditorUiState(presets = prefs.loadPresets(), exportOptions = prefs.loadExportOptions()),
    )
    val state: StateFlow<EditorUiState> = _state.asStateFlow()

    private var sourceUri: Uri? = null
    private val previewSource = MutableStateFlow<Image?>(null)
    private var draftSource: Image? = null
    private var thumbSource: Image? = null
    private var loadJob: Job? = null

    private val history = History(EditSettings())
    private var commitJob: Job? = null

    // The crop-and-rotate-only preview changes rarely, so keep it until the geometry does.
    private var baseKey: Pair<Image, Geometry>? = null
    private var baseBitmap: Bitmap? = null

    // Each keeps the per-stage results for its own resolution, so a slider only re-runs its stage onward.
    private val previewCache = RenderCache()
    private val draftCache = RenderCache()
    private val previewFrame = FramedSource()
    private val draftFrame = FramedSource()

    /** How long the last full-preview render took; slow ones get a quick draft first. */
    private var lastPreviewMs = 0L

    init {
        // Re-render the preview whenever the photo, the settings, the analysis or the crop mode change.
        viewModelScope.launch {
            combine(
                previewSource,
                _state.map { it.settings }.distinctUntilChanged(),
                _state.map { it.analysis }.distinctUntilChanged(),
                _state.map { it.cropping }.distinctUntilChanged(),
            ) { image, settings, analysis, cropping -> RenderRequest(image, settings, analysis, cropping) }
                .collectLatest { request ->
                    val image = request.image ?: return@collectLatest
                    if (request.cropping) {
                        renderCropFrame(image, request.settings.geometry)
                        return@collectLatest
                    }
                    delay(16) // Let quick slider drags coalesce.
                    val settings = request.settings
                    val a = request.analysis ?: Analysis()
                    val draft = draftSource
                    if (lastPreviewMs > DRAFT_AFTER_MS && draft != null) {
                        // While a slider moves, show a quarter-size render right away;
                        // the sharp one follows once the finger rests.
                        val quick = withContext(Dispatchers.Default) {
                            val (img, an) = draftFrame.get(draft, settings.geometry, a)
                            draftCache.render(img, settings, an) { ensureActive() }.toBitmap()
                        }
                        _state.update { it.copy(rendered = quick) }
                        delay(DRAFT_HOLD_MS)
                    }
                    val start = SystemClock.elapsedRealtime()
                    val (rendered, base) = withContext(Dispatchers.Default) {
                        val (img, an) = previewFrame.get(image, settings.geometry, a)
                        // Throws as soon as a newer edit arrives, instead of finishing a stale frame.
                        val out = previewCache.render(img, settings, an) { ensureActive() }.toBitmap()
                        out to baseFor(image, settings.geometry)
                    }
                    lastPreviewMs = SystemClock.elapsedRealtime() - start
                    _state.update { it.copy(rendered = rendered, base = base) }
                }
        }
    }

    private data class RenderRequest(
        val image: Image?,
        val settings: EditSettings,
        val analysis: Analysis?,
        val cropping: Boolean,
    )

    /**
     * The photo and its analysis moved into the crop. Kept until the photo, crop or
     * analysis change, so the render cache sees the same image and can reuse its stages.
     */
    private class FramedSource {
        private var key: Triple<Image, Geometry, Analysis>? = null
        private var value: Pair<Image, Analysis>? = null

        @Synchronized
        fun get(image: Image, geometry: Geometry, analysis: Analysis): Pair<Image, Analysis> {
            val k = Triple(image, geometry, analysis)
            value?.let { if (key == k) return it }
            val v = GeometryOps.apply(image, geometry) to GeometryOps.apply(analysis, geometry, image.width, image.height)
            key = k
            value = v
            return v
        }
    }

    private var frameKey: Pair<Image, Geometry>? = null

    private suspend fun renderCropFrame(image: Image, geometry: Geometry) {
        // The frame ignores the crop itself, so dragging the crop needs no re-render.
        val key = image to geometry.copy(crop = Geometry.FULL, aspect = AspectRatio.FREE)
        if (key == frameKey && _state.value.cropFrame != null) return
        val frame = withContext(Dispatchers.Default) { GeometryOps.apply(image, key.second).toBitmap() }
        frameKey = key
        _state.update { it.copy(cropFrame = frame) }
    }

    private fun baseFor(image: Image, geometry: Geometry): Bitmap {
        val key = image to geometry
        baseBitmap?.let { if (baseKey == key) return it }
        val bitmap = GeometryOps.apply(image, geometry).toBitmap()
        baseKey = key
        baseBitmap = bitmap
        return bitmap
    }

    fun open(uri: Uri) {
        loadJob?.cancel()
        sourceUri = uri
        val settings = _state.value.settings.copy(
            // A flare or a crop placed on the previous photo would land somewhere random on this one.
            flareX = null,
            flareY = null,
            geometry = Geometry(),
        )
        commitJob?.cancel()
        history.reset(settings)
        _state.update {
            it.copy(
                loading = true,
                analyzing = true,
                analysis = null,
                thumbnails = emptyMap(),
                presetThumbnails = emptyMap(),
                rendered = null,
                base = null,
                cropFrame = null,
                cropping = false,
                settings = settings,
                canUndo = false,
                canRedo = false,
            )
        }
        loadJob = viewModelScope.launch {
            try {
                val bitmap = withContext(Dispatchers.IO) { PhotoIO.decode(resolver, uri, PREVIEW_EDGE) }
                val image = withContext(Dispatchers.Default) { bitmap.toImage() }
                draftSource = withContext(Dispatchers.Default) { Ops.fit(image, DRAFT_EDGE) }
                lastPreviewMs = 0L
                _state.update { it.copy(original = bitmap, loading = false) }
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
        val small = withContext(Dispatchers.Default) { Ops.fit(image, THUMB_EDGE) }
        thumbSource = small
        val thumbs = withContext(Dispatchers.Default) {
            Look.entries.associateWith { look ->
                renderThumb(small, EditSettings().withLook(look))
            }
        }
        _state.update { it.copy(thumbnails = thumbs) }
        buildPresetThumbnails()
    }

    private suspend fun buildPresetThumbnails() {
        val small = thumbSource ?: return
        val presets = _state.value.presets
        val thumbs = withContext(Dispatchers.Default) {
            presets.associate { p -> p.name to renderThumb(small, p.applyTo(EditSettings())) }
        }
        _state.update { it.copy(presetThumbnails = thumbs) }
    }

    private fun renderThumb(small: Image, settings: EditSettings): Bitmap =
        GeometryOps.render(small, settings.copy(letterbox = false), Analysis()).toBitmap()

    // ---- Editing and history ---------------------------------------------

    fun updateSettings(transform: (EditSettings) -> EditSettings) {
        _state.update { it.copy(settings = transform(it.settings)) }
        scheduleCommit()
    }

    fun selectLook(look: Look) = updateSettings { it.withLook(look) }

    fun setLookIntensity(value: Float) = updateSettings { it.withLookIntensity(value) }

    fun applyPreset(preset: Preset) = updateSettings { preset.applyTo(it) }

    /** Clears every effect. The crop stays, since it is usually wanted with any look. */
    fun reset() = updateSettings { EditSettings(geometry = it.geometry) }

    fun undo() {
        commitNow()
        val previous = history.undo() ?: return
        _state.update { it.copy(settings = previous) }
        refreshHistoryFlags()
    }

    fun redo() {
        commitNow()
        val next = history.redo() ?: return
        _state.update { it.copy(settings = next) }
        refreshHistoryFlags()
    }

    /** Slider drags arrive many times a second; they become one undo step once they settle. */
    private fun scheduleCommit() {
        refreshHistoryFlags()
        commitJob?.cancel()
        commitJob = viewModelScope.launch {
            delay(COMMIT_DELAY_MS)
            commitNow()
        }
    }

    private fun commitNow() {
        commitJob?.cancel()
        commitJob = null
        history.push(_state.value.settings)
        refreshHistoryFlags()
    }

    private fun refreshHistoryFlags() {
        _state.update {
            val pending = it.settings != history.current
            it.copy(canUndo = history.canUndo || pending, canRedo = history.canRedo && !pending)
        }
    }

    // ---- Crop --------------------------------------------------------------

    fun setCropping(on: Boolean) {
        if (_state.value.cropping == on) return
        if (!on) frameKey = null
        _state.update { it.copy(cropping = on, cropFrame = if (on) it.cropFrame else null) }
    }

    fun updateGeometry(transform: (Geometry) -> Geometry) =
        updateSettings { it.copy(geometry = transform(it.geometry)) }

    fun setAspect(ratio: AspectRatio) {
        val photo = _state.value.original ?: return
        updateGeometry { it.withAspect(ratio, photo.width, photo.height) }
    }

    // ---- Presets -------------------------------------------------------------

    fun savePreset(name: String) {
        val trimmed = name.trim().ifEmpty { return }
        val preset = Preset(trimmed, _state.value.settings.copy(geometry = Geometry()))
        val presets = _state.value.presets.filterNot { it.name == trimmed } + preset
        prefs.savePresets(presets)
        _state.update { it.copy(presets = presets, message = "Saved “$trimmed” to your looks") }
        viewModelScope.launch { buildPresetThumbnails() }
    }

    fun deletePreset(preset: Preset) {
        val presets = _state.value.presets - preset
        prefs.savePresets(presets)
        _state.update { it.copy(presets = presets, presetThumbnails = it.presetThumbnails - preset.name) }
    }

    // ---- Export --------------------------------------------------------------

    fun setExportOptions(options: ExportOptions) {
        prefs.saveExportOptions(options)
        _state.update { it.copy(exportOptions = options) }
    }

    fun consumeMessage() = _state.update { it.copy(message = null, savedUri = null) }

    /** Renders the edit at the chosen size and saves it to the gallery. */
    fun save() {
        val uri = sourceUri ?: return
        if (_state.value.saving) return
        val settings = _state.value.settings
        val analysis = _state.value.analysis ?: Analysis()
        val options = _state.value.exportOptions
        _state.update { it.copy(saving = true) }
        viewModelScope.launch {
            var saved: Uri? = null
            val message = try {
                saved = exportAndSave(uri, settings, analysis, options, options.size.maxEdge)
                "Saved to Pictures/Prismo"
            } catch (e: OutOfMemoryError) {
                // Big photos on small phones: try once more at a size that fits.
                val fallback = minOf(FALLBACK_EXPORT_EDGE, options.size.maxEdge * 2 / 3)
                try {
                    draftCache.clear()
                    saved = exportAndSave(uri, settings, analysis, options, fallback)
                    "Saved to Pictures/Prismo at ${fallback}px (not enough memory for full size)"
                } catch (e: OutOfMemoryError) {
                    "Not enough memory to export this photo. Try a smaller size."
                } catch (e: Exception) {
                    "Saving failed: ${e.message}"
                }
            } catch (e: Exception) {
                "Saving failed: ${e.message}"
            }
            _state.update { it.copy(saving = false, message = message, savedUri = saved) }
        }
    }

    /** Decodes, crops, renders and saves entirely off the main thread; each step drops what it no longer needs. */
    private suspend fun exportAndSave(
        uri: Uri,
        settings: EditSettings,
        analysis: Analysis,
        options: ExportOptions,
        edge: Int,
    ): Uri {
        // Decode larger when cropping, so the cropped result still reaches the chosen size.
        val crop = settings.geometry.crop
        val cropShare = max(0.25f, max(crop.width, crop.height))
        val decodeEdge = min((edge / cropShare).roundToInt(), MAX_DECODE_EDGE)
        val decoded = withContext(Dispatchers.IO) { PhotoIO.decode(resolver, uri, decodeEdge) }
        val out = withContext(Dispatchers.Default) {
            val full = decoded.toImage()
            decoded.recycle()
            Ops.fit(GeometryOps.render(full, settings, analysis), edge).toBitmap()
        }
        try {
            return withContext(Dispatchers.IO) {
                PhotoIO.saveToGallery(resolver, out, options.format, options.quality)
            }
        } finally {
            out.recycle()
        }
    }

    override fun onCleared() {
        analyzer.close()
    }

    companion object {
        const val PREVIEW_EDGE = 1440
        const val THUMB_EDGE = 200
        const val MAX_DECODE_EDGE = 5000
        const val COMMIT_DELAY_MS = 450L
        const val DRAFT_EDGE = 720
        const val FALLBACK_EXPORT_EDGE = 2048

        /** Renders slower than this get a draft first while sliders move. */
        const val DRAFT_AFTER_MS = 120L

        /** How long the draft stays before the sharp render starts, so a moving finger keeps getting drafts. */
        const val DRAFT_HOLD_MS = 120L
    }
}
