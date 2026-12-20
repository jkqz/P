package app.prismo

import android.app.Application
import android.graphics.Bitmap
import android.net.Uri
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
import app.prismo.imagefx.withLookIntensity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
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
    private var thumbSource: Image? = null
    private var loadJob: Job? = null

    private val history = History(EditSettings())
    private var commitJob: Job? = null

    // The crop-and-rotate-only preview changes rarely, so keep it until the geometry does.
    private var baseKey: Pair<Image, Geometry>? = null
    private var baseBitmap: Bitmap? = null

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
                    val (rendered, base) = withContext(Dispatchers.Default) {
                        val out = GeometryOps.render(image, request.settings, request.analysis ?: Analysis()).toBitmap()
                        out to baseFor(image, request.settings.geometry)
                    }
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
                saved = withContext(Dispatchers.Default) {
                    // Decode larger when cropping, so the cropped result still reaches the chosen size.
                    val crop = settings.geometry.crop
                    val cropShare = max(0.25f, max(crop.width, crop.height))
                    val decodeEdge = min((options.size.maxEdge / cropShare).roundToInt(), MAX_DECODE_EDGE)
                    val full = PhotoIO.decode(resolver, uri, decodeEdge).toImage()
                    val out = Ops.fit(GeometryOps.render(full, settings, analysis), options.size.maxEdge).toBitmap()
                    withContext(Dispatchers.IO) {
                        PhotoIO.saveToGallery(resolver, out, options.format, options.quality)
                    }
                }
                "Saved to Pictures/Prismo"
            } catch (e: OutOfMemoryError) {
                "Not enough memory to export this photo. Try a smaller size."
            } catch (e: Exception) {
                "Saving failed: ${e.message}"
            }
            _state.update { it.copy(saving = false, message = message, savedUri = saved) }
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
    }
}
