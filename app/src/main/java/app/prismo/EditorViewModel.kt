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
import app.prismo.imagefx.Box
import app.prismo.imagefx.EditSettings
import app.prismo.imagefx.FacePrivacy
import app.prismo.imagefx.Geometry
import app.prismo.imagefx.GeometryOps
import app.prismo.imagefx.History
import app.prismo.imagefx.Image
import app.prismo.imagefx.Look
import app.prismo.imagefx.MaskRefine
import app.prismo.imagefx.MaskStroke
import app.prismo.imagefx.Ops
import app.prismo.imagefx.PhotoRenderer
import app.prismo.imagefx.Preset
import app.prismo.imagefx.SmartEdit
import app.prismo.imagefx.TextLayer
import app.prismo.imagefx.withLookIntensity
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

/** Progress of applying one edit to several photos. */
data class BatchProgress(val done: Int, val total: Int)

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
    /** Which text is being edited, an index into the settings' texts. */
    val selectedText: Int? = null,
    /** While fixing the cutout: the person tinted, transparent elsewhere, same shape as the preview. */
    val cutout: Bitmap? = null,
    val brushing: Boolean = false,
    val batch: BatchProgress? = null,
    /** Looking at the photo to pick edits for it. */
    val surprising: Boolean = false,
    /** The last edit Surprise picked, for telling what it is and why. */
    val surprise: SmartEdit.Suggestion? = null,
    val message: String? = null,
    /** The last saved photo, offered for sharing with [message]. */
    val savedUri: Uri? = null,
)

class EditorViewModel(app: Application) : AndroidViewModel(app) {

    private val resolver = app.contentResolver
    private val analyzer = PhotoAnalyzer(app)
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

    // Each keeps the per-stage results for its own resolution, so a slider only re-runs its stage onward.
    private val previewRenderer = PhotoRenderer(AndroidText)
    private val draftRenderer = PhotoRenderer(AndroidText)

    /** How long the last full-preview render took; slow ones get a quick draft first. */
    private var lastPreviewMs = 0L

    private val history = History(EditSettings())
    private var commitJob: Job? = null

    // The crop-and-rotate-only preview changes rarely, so keep it until the geometry does.
    private var baseKey: Pair<Image, Geometry>? = null
    private var baseBitmap: Bitmap? = null

    init {
        // Re-render the preview whenever the photo, the settings, the analysis or the crop mode change.
        val requests = combine(
            previewSource,
            _state.map { it.settings }.distinctUntilChanged(),
            _state.map { it.analysis }.distinctUntilChanged(),
            _state.map { it.cropping }.distinctUntilChanged(),
        ) { image, settings, analysis, cropping -> RenderRequest(image, settings, analysis, cropping) }
            .stateIn(viewModelScope, SharingStarted.Eagerly, null)
        viewModelScope.launch {
            // A state flow skips to the newest request once a render is done, so the
            // preview keeps moving during a drag instead of waiting for the finger to rest.
            requests.collect { request ->
                val image = request?.image ?: return@collect
                if (request.cropping) {
                    renderCropFrame(image, request.settings.geometry)
                } else {
                    renderPreview(image, request) { requests.value !== request }
                }
            }
        }
        viewModelScope.launch {
            combine(
                previewSource,
                _state.map { it.settings.maskStrokes to it.settings.geometry }.distinctUntilChanged(),
                _state.map { it.analysis }.distinctUntilChanged(),
                _state.map { it.brushing }.distinctUntilChanged(),
            ) { image, _, analysis, brushing -> if (brushing && image != null) image to analysis else null }
                .collectLatest { shown ->
                    val overlay = shown?.let { (image, analysis) ->
                        withContext(Dispatchers.Default) { cutoutOverlay(image, analysis ?: Analysis()) }
                    }
                    _state.update { it.copy(cutout = overlay) }
                }
        }
    }

    private suspend fun renderPreview(image: Image, request: RenderRequest, outdated: () -> Boolean) {
        val settings = request.settings
        val analysis = request.analysis ?: Analysis()
        val draft = draftSource
        val slow = lastPreviewMs > DRAFT_AFTER_MS && draft != null
        if (slow && draft != null) {
            // While a slider moves, show a quarter-size render right away;
            // the sharp one follows once the finger rests.
            val quick = withContext(Dispatchers.Default) { draftRenderer.render(draft, settings, analysis).toBitmap() }
            if (sourceIs(image)) _state.update { it.copy(rendered = quick) }
            delay(DRAFT_HOLD_MS)
            if (outdated()) return
        }
        val start = SystemClock.elapsedRealtime()
        try {
            val (rendered, base) = withContext(Dispatchers.Default) {
                // Give up on a slow render as soon as a newer edit arrives; quick ones always finish.
                val out = previewRenderer.render(image, settings, analysis) { if (slow && outdated()) throw Outdated() }
                out.toBitmap() to baseFor(image, settings.geometry)
            }
            lastPreviewMs = SystemClock.elapsedRealtime() - start
            // Another photo may have been opened meanwhile.
            if (sourceIs(image)) _state.update { it.copy(rendered = rendered, base = base) }
        } catch (_: Outdated) {
            // The next request is already waiting.
        }
    }

    private fun sourceIs(image: Image) = previewSource.value === image

    private class Outdated : RuntimeException(null, null, false, false)

    private fun cutoutOverlay(image: Image, analysis: Analysis): Bitmap? {
        val mask = previewRenderer.analysisFor(image, _state.value.settings, analysis).personMask ?: return null
        val pixels = IntArray(mask.values.size) { i -> ((MaskRefine.firm(mask.values[i]) * 120f).roundToInt() shl 24) or CUTOUT_TINT }
        return Bitmap.createBitmap(pixels, mask.width, mask.height, Bitmap.Config.ARGB_8888)
    }

    private data class RenderRequest(
        val image: Image?,
        val settings: EditSettings,
        val analysis: Analysis?,
        val cropping: Boolean,
    )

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
        surpriseJob?.cancel()
        sourceUri = uri
        // The look carries over; whatever was placed by hand would land somewhere random on this photo.
        val settings = _state.value.settings.forAnotherPhoto().copy(texts = emptyList())
        previewSource.value = null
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
                selectedText = null,
                cutout = null,
                surprising = false,
                surprise = null,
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
                // Date stamps print the day the photo was taken, when the photo says.
                val taken = withContext(Dispatchers.IO) { PhotoIO.captureDate(resolver, uri) }
                _state.update { it.copy(original = bitmap, loading = false, settings = it.settings.copy(stampDate = taken)) }
                // The date belongs to the photo, so it is where history starts rather than an undo step.
                history.reset(_state.value.settings)
                refreshHistoryFlags()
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
    fun reset() = updateSettings { it.cleared() }

    private var surpriseJob: Job? = null

    /**
     * Corrects the photo and applies the style that suits it best, as one undo step.
     * Pressed again while that style is still on, it moves to the next best one.
     */
    fun surprise() {
        val image = previewSource.value ?: return
        if (_state.value.surprising) return
        _state.update { it.copy(surprising = true) }
        surpriseJob = viewModelScope.launch {
            try {
                // Who is in the photo matters for the choice.
                _state.first { !it.analyzing }
                var before: EditorUiState
                var ideas: List<SmartEdit.Suggestion>
                do {
                    before = _state.value
                    ideas = withContext(Dispatchers.Default) {
                        SmartEdit.suggest(image, before.analysis ?: Analysis(), before.settings)
                    }
                    // Something changed meanwhile, such as a face to hide: start from that instead.
                } while (_state.value.settings != before.settings)
                val last = before.surprise?.takeIf { it.settings.look == before.settings.look }
                val pick = ideas[(ideas.indexOfFirst { it.name == last?.name } + 1) % ideas.size]
                commitNow()
                _state.update { it.copy(settings = pick.settings, surprise = pick) }
                commitNow()
            } finally {
                // A cancelled run must not switch off the one that replaced it.
                if (sourceIs(image)) _state.update { it.copy(surprising = false) }
            }
        }
    }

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

    // ---- Faces and hidden areas ----------------------------------------------

    /** Shows or hides one detected face. */
    fun toggleFace(index: Int) = updateSettings {
        it.copy(visibleFaces = if (index in it.visibleFaces) it.visibleFaces - index else it.visibleFaces + index)
    }

    /** Hides an extra [area], given on the picture as shown. */
    fun hideArea(area: Box) {
        val photo = _state.value.original ?: return
        updateSettings {
            val onPhoto = GeometryOps.toSource(area, it.geometry, photo.width, photo.height) ?: return@updateSettings it
            it.copy(
                hiddenAreas = it.hiddenAreas + onPhoto,
                facePrivacy = if (it.facePrivacy == FacePrivacy.OFF) FacePrivacy.BLUR else it.facePrivacy,
            )
        }
    }

    fun removeArea(index: Int) = updateSettings {
        it.copy(hiddenAreas = it.hiddenAreas.filterIndexed { i, _ -> i != index })
    }

    // ---- Cutout brush --------------------------------------------------------

    fun setBrushing(on: Boolean) = _state.update { it.copy(brushing = on) }

    /**
     * Adds a brush stroke. [points] are x, y pairs and [radius] a fraction of the long
     * edge, both on the picture as shown.
     */
    fun paintCutout(points: List<Float>, radius: Float, add: Boolean) {
        val photo = _state.value.original ?: return
        updateSettings {
            val g = it.geometry
            val (ow, oh) = g.outputSize(photo.width, photo.height)
            val m = g.outputToSource(photo.width, photo.height)
            // Straightening enlarges the picture, so the brush covers a little less of the photo.
            val scale = sqrt(kotlin.math.abs(m.a * m.d - m.b * m.c))
            val stroke = MaskStroke(
                points = GeometryOps.toSource(points, g, photo.width, photo.height),
                radius = radius * max(ow, oh) * scale / max(photo.width, photo.height),
                add = add,
            )
            it.copy(maskStrokes = it.maskStrokes + stroke)
        }
    }

    fun clearCutoutFixes() = updateSettings { it.copy(maskStrokes = emptyList()) }

    // ---- Text ----------------------------------------------------------------

    fun addText(text: String) {
        updateSettings { s ->
            // Start from the last text's style, a little lower, so a second line is quick to add.
            val last = s.texts.lastOrNull()
            val layer = last?.copy(text = text, x = 0.5f, y = (last.y + 0.15f).let { if (it > 0.95f) 0.2f else it })
                ?: TextLayer(text)
            s.copy(texts = s.texts + layer)
        }
        _state.update { it.copy(selectedText = it.settings.texts.lastIndex) }
    }

    fun selectText(index: Int?) = _state.update { it.copy(selectedText = index) }

    fun updateText(index: Int, transform: (TextLayer) -> TextLayer) = updateSettings { s ->
        s.copy(texts = s.texts.mapIndexed { i, layer -> if (i == index) transform(layer) else layer })
    }

    fun removeText(index: Int) {
        updateSettings { s -> s.copy(texts = s.texts.filterIndexed { i, _ -> i != index }) }
        _state.update { it.copy(selectedText = null) }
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
        _state.update { it.copy(saving = true) }
        viewModelScope.launch {
            // Never save before the faces are known: they would go out unblurred.
            val ready = _state.first { !it.analyzing }
            if (sourceUri != uri) {
                _state.update { it.copy(saving = false) }
                return@launch
            }
            val options = ready.exportOptions
            var saved: Uri? = null
            val message = try {
                val (result, edge) = exportWithRetry(uri, ready.settings, ready.analysis ?: Analysis(), options)
                saved = result
                if (edge == options.size.maxEdge) "Saved to Pictures/przm"
                else "Saved to Pictures/przm at ${edge}px (not enough memory for full size)"
            } catch (e: OutOfMemoryError) {
                "Not enough memory to export this photo. Try a smaller size."
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                "Saving failed: ${e.message}"
            }
            _state.update { it.copy(saving = false, message = message, savedUri = saved) }
        }
    }

    private var batchJob: Job? = null

    /**
     * Applies the current look, effects, privacy style and text to each of [uris] and
     * saves the results. Faces and people are detected in every photo separately.
     */
    fun saveBatch(uris: List<Uri>) {
        if (uris.isEmpty() || _state.value.saving) return
        val settings = _state.value.settings.forAnotherPhoto()
        val options = _state.value.exportOptions
        _state.update { it.copy(saving = true, batch = BatchProgress(0, uris.size)) }
        batchJob = viewModelScope.launch {
            var saved = 0
            var failed = 0
            var withoutFaces = 0
            try {
                for ((i, uri) in uris.withIndex()) {
                    try {
                        val small = withContext(Dispatchers.IO) { PhotoIO.decode(resolver, uri, PREVIEW_EDGE) }
                        val analysis = analyzer.analyze(small)
                        small.recycle()
                        val taken = withContext(Dispatchers.IO) { PhotoIO.captureDate(resolver, uri) }
                        exportWithRetry(uri, settings.copy(stampDate = taken), analysis, options)
                        saved++
                        if (settings.facePrivacy != FacePrivacy.OFF && analysis.faces.isEmpty()) withoutFaces++
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: OutOfMemoryError) {
                        failed++
                    } catch (e: Exception) {
                        failed++
                    }
                    _state.update { it.copy(batch = BatchProgress(i + 1, uris.size)) }
                }
            } finally {
                val message = buildString {
                    append(if (saved == 1) "Saved 1 photo" else "Saved $saved photos").append(" to Pictures/przm.")
                    if (failed > 0) append(" $failed couldn't be saved.")
                    if (withoutFaces > 0) append(" No faces were found in $withoutFaces, so nothing was hidden there. Check before sharing.")
                }
                _state.update { it.copy(saving = false, batch = null, message = message, savedUri = null) }
            }
        }
    }

    /** Stops after the photo that is being saved now. */
    fun cancelBatch() {
        batchJob?.cancel()
    }

    /** Exports at the chosen size, or once more at a smaller one if memory runs out. Returns the size used. */
    private suspend fun exportWithRetry(
        uri: Uri,
        settings: EditSettings,
        analysis: Analysis,
        options: ExportOptions,
    ): Pair<Uri, Int> {
        val edge = options.size.maxEdge
        return try {
            exportAndSave(uri, settings, analysis, options, edge) to edge
        } catch (e: OutOfMemoryError) {
            // Big photos on small phones: try once more at a size that fits.
            draftRenderer.clear()
            val fallback = min(FALLBACK_EXPORT_EDGE, edge * 2 / 3)
            exportAndSave(uri, settings, analysis, options, fallback) to fallback
        }
    }

    /**
     * Decodes, renders and saves entirely off the main thread, at most [maxEdge] pixels on the
     * long edge; each step drops what it no longer needs.
     */
    private suspend fun exportAndSave(
        uri: Uri,
        settings: EditSettings,
        analysis: Analysis,
        options: ExportOptions,
        maxEdge: Int,
    ): Uri {
        // Decode larger when cropping, so the cropped result still reaches the chosen size.
        val crop = settings.geometry.crop
        val cropShare = max(0.25f, max(crop.width, crop.height))
        val decodeEdge = min((maxEdge / cropShare).roundToInt(), MAX_DECODE_EDGE)
        val decoded = withContext(Dispatchers.IO) { PhotoIO.decode(resolver, uri, decodeEdge) }
        val out = withContext(Dispatchers.Default) {
            val full = decoded.toImage()
            decoded.recycle()
            Ops.fit(GeometryOps.render(full, settings, analysis, AndroidText), maxEdge).toBitmap()
        }
        return try {
            withContext(Dispatchers.IO) { PhotoIO.saveToGallery(resolver, out, options.format, options.quality) }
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
        const val DRAFT_EDGE = 720
        const val FALLBACK_EXPORT_EDGE = 2048

        /** Renders slower than this get a draft first while sliders move. */
        const val DRAFT_AFTER_MS = 120L

        /** How long the draft stays before the sharp render starts, so a moving finger keeps getting drafts. */
        const val DRAFT_HOLD_MS = 120L
        const val MAX_DECODE_EDGE = 5000
        const val COMMIT_DELAY_MS = 450L

        /** Pink, without alpha. */
        private const val CUTOUT_TINT = 0xFF3DCB
    }
}
