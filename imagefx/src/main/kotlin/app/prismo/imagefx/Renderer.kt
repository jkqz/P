package app.prismo.imagefx

/**
 * One step of the effect stack. [key] holds everything the step reads besides
 * its input image, so two steps with equal keys give the same output for the same input.
 */
class Stage(val name: String, val key: Any, val apply: (Image) -> Image)

/** Runs the whole effect stack in a fixed order. */
object Renderer {

    fun stages(s: EditSettings, analysis: Analysis, text: TextRasterizer? = null): List<Stage> = listOf(
        // Hide faces first, so no later effect can bring detail back.
        Stage(
            "facePrivacy",
            listOf(
                s.facePrivacy, s.faceStrength, s.eyeSize, analysis.hiddenFaces, analysis.hiddenEyes, analysis.hiddenAreas,
                // Only the silhouette follows the outline; the rest need no new render when it changes.
                if (s.facePrivacy == FacePrivacy.SILHOUETTE) analysis else Unit,
            ),
        ) {
            Effects.facePrivacy(
                it, analysis.hiddenFaces, s.facePrivacy, s.faceStrength, analysis.hiddenAreas, analysis.hiddenEyes, s.eyeSize,
                analysis.faces, analysis.personMask,
            )
        },
        Stage("backgroundBlur", listOf(s.backgroundBlur, s.blurMode, s.blurAngle, analysis)) {
            Effects.backgroundBlur(it, s.backgroundBlur, analysis.personMask, s.blurMode, s.blurAngle, analysis.faces)
        },
        // Corrections come before the look, so the look grades the corrected photo.
        Stage(
            "adjust",
            listOf(
                s.exposure, s.contrast, s.highlights, s.shadows, s.warmth,
                s.tint, s.saturation, s.clarity, s.sharpen, s.fade,
            ),
        ) { Adjust.apply(it, s) },
        Stage("haze", s.haze) { Effects.haze(it, s.haze) },
        // Thermal reads people as warm; the other looks don't depend on what was detected.
        Stage("grade", listOf(s.look, s.lookStrength, analysis.takeIf { s.look == Look.THERMAL }?.personMask)) {
            SensorFx.grade(it, s.look, s.lookStrength, analysis.personMask)
        },
        Stage("duotone", listOf(s.duotone, s.duotoneAmount, s.duotoneBackgroundOnly, analysis)) {
            CreativeFx.duotone(it, s.duotone, s.duotoneAmount, analysis.personMask, s.duotoneBackgroundOnly)
        },
        Stage("echo", s.echo) { CreativeFx.echo(it, s.echo) },
        // Light
        Stage("halation", s.halation) { LightFx.halation(it, s.halation) },
        Stage("glow", s.glow) { Effects.glow(it, s.glow) },
        Stage("bokeh", listOf(s.bokeh, analysis)) { CreativeFx.bokeh(it, s.bokeh, analysis.personMask) },
        Stage("flare", listOf(s.flare, s.flareAmount, s.flareX, s.flareY)) {
            LightFx.lensFlare(it, s.flare, s.flareAmount, s.flareX, s.flareY)
        },
        Stage("lightLeak", s.lightLeak) { LightFx.lightLeak(it, s.lightLeak) },
        Stage("holo", s.holo) { LightFx.holographic(it, s.holo) },
        Stage("sparkle", s.sparkle) { CreativeFx.sparkle(it, s.sparkle) },
        // The window sits between the camera and the light, so rain comes after it.
        Stage("rain", s.rain) { CreativeFx.rain(it, s.rain) },
        // Distortion and texture
        Stage("datamosh", listOf(s.datamosh, s.moshStyle, s.streaksBackgroundOnly, analysis)) {
            StreakFx.datamosh(it, s.datamosh, s.moshStyle, analysis.personMask, s.streaksBackgroundOnly)
        },
        Stage("pixelSort", listOf(s.pixelSort, s.sortDirection, s.streaksBackgroundOnly, analysis)) {
            StreakFx.pixelSort(it, s.pixelSort, s.sortDirection, analysis.personMask, s.streaksBackgroundOnly)
        },
        Stage("prism", s.prism) { MotionFx.prism(it, s.prism) },
        Stage("chromatic", s.chromatic) { Effects.chromaticAberration(it, s.chromatic) },
        Stage("glitch", s.glitch) { MotionFx.glitch(it, s.glitch) },
        Stage("vhs", s.vhs) { RetroFx.vhs(it, s.vhs) },
        Stage("dust", s.dust) { Effects.dust(it, s.dust) },
        Stage("grain", s.grain) { Effects.grain(it, s.grain) },
        Stage("vignette", s.vignette) { Effects.vignette(it, s.vignette) },
        // Redraws the finished picture, so the marks themselves stay clean.
        Stage("redraw", listOf(s.redraw, s.redrawSize)) { RedrawFx.redraw(it, s.redraw, s.redrawSize) },
        Stage("scanlines", s.scanlines) { Effects.scanlines(it, s.scanlines) },
        Stage("letterbox", s.letterbox) { if (s.letterbox) Effects.letterbox(it) else it },
        // Overlays last, so no effect smears the text or the border.
        Stage("faceTracking", listOf(s.faceTracking, analysis.faces, s.dateStamp, s.stampDate, s.frame)) {
            if (s.faceTracking == FaceTracking.OFF) it else SurveillanceFx.trackFaces(
                it, analysis.faces, s.faceTracking, SurveillanceFx.seedFor(s.stampDate),
                avoid = if (s.dateStamp != DateStamp.SECURITY) emptyList() else listOf(
                    SurveillanceFx.clockArea(
                        it.width, it.height, s.stampDate ?: StampDate.now(), analysis.faces, s.frame == FrameStyle.VIEWFINDER,
                    ),
                ),
            )
        },
        Stage("dateStamp", listOf(s.dateStamp, s.stampDate, s.frame, if (s.dateStamp == DateStamp.SECURITY) analysis.faces else null)) {
            if (s.dateStamp == DateStamp.OFF) it else RetroFx.dateStamp(
                it, s.dateStamp, s.stampDate ?: StampDate.now(), inViewfinder = s.frame == FrameStyle.VIEWFINDER, faces = analysis.faces,
            )
        },
        Stage("frame", s.frame) { RetroFx.frame(it, s.frame) },
        Stage("text", s.texts) { TextFx.render(it, s.texts, text) },
    )

    /** Renders [src] from scratch. Use a [RenderCache] for a live preview. */
    fun render(src: Image, s: EditSettings, analysis: Analysis, text: TextRasterizer? = null): Image {
        var img = src
        for (stage in stages(s, analysis, text)) img = stage.apply(img)
        return if (img === src) src.copy() else img
    }
}

/**
 * Re-renders the same photo cheaply as settings change: each stage's output is
 * kept, and a render starts from the last stage whose input and settings are
 * unchanged. Dragging the grain slider then only re-runs grain and what follows,
 * not the background blur before it.
 *
 * Stages that are switched off return their input, so they cost no memory here.
 */
class RenderCache(private val text: TextRasterizer? = null) {
    private var source: Image? = null
    private val keys = ArrayList<Any>()
    private val outputs = ArrayList<Image>()

    /** How many stages the last [render] actually ran (the rest came from the cache). */
    var lastRunStages: Int = 0
        private set

    /**
     * [checkpoint] runs between stages; throw from it (for example a coroutine's
     * `ensureActive()`) to abandon a render that is no longer wanted.
     */
    @Synchronized
    fun render(src: Image, s: EditSettings, analysis: Analysis, checkpoint: () -> Unit = {}): Image {
        if (src !== source) clear()
        source = src
        var img = src
        var reusing = true
        var ran = 0
        for ((i, stage) in Renderer.stages(s, analysis, text).withIndex()) {
            if (reusing && i < keys.size && keys[i] == stage.key) {
                img = outputs[i]
                continue
            }
            if (reusing) {
                reusing = false
                trimTo(i)
            }
            checkpoint()
            img = stage.apply(img)
            ran++
            keys.add(stage.key)
            outputs.add(img)
        }
        lastRunStages = ran
        // The caller may hand the pixels to a Bitmap; never give out a cached array.
        return img.copy()
    }

    @Synchronized
    fun clear() {
        source = null
        keys.clear()
        outputs.clear()
    }

    private fun trimTo(n: Int) {
        while (keys.size > n) {
            keys.removeAt(keys.size - 1)
            outputs.removeAt(outputs.size - 1)
        }
    }
}

/**
 * Live rendering of a photo with its crop. The cropped picture and the detection
 * results (corrected by the user, moved into the crop) are kept until they change, so the
 * [RenderCache] sees the same input image and can reuse its stages.
 */
class PhotoRenderer(text: TextRasterizer? = null) {
    private val cache = RenderCache(text)
    private var frameKey: Pair<Image, Geometry>? = null
    private var frame: Image? = null
    private var analysisKey: List<Any>? = null
    private var frameAnalysis: Analysis? = null

    val lastRunStages: Int get() = cache.lastRunStages

    @Synchronized
    fun render(src: Image, s: EditSettings, analysis: Analysis, checkpoint: () -> Unit = {}): Image {
        val g = s.geometry
        val image = frame?.takeIf { frameKey == src to g } ?: GeometryOps.apply(src, g).also {
            frame = it
            frameKey = src to g
        }
        checkpoint()
        return cache.render(image, s, analysisFor(src, s, analysis), checkpoint)
    }

    /** Detection results with the user's corrections, moved into the cropped picture. */
    @Synchronized
    fun analysisFor(src: Image, s: EditSettings, analysis: Analysis): Analysis {
        val key = listOf(analysis, s.geometry, s.visibleFaces, s.hiddenAreas, s.maskStrokes, src.width, src.height)
        frameAnalysis?.let { if (analysisKey == key) return it }
        return GeometryOps.apply(s.corrected(analysis, src.width, src.height), s.geometry, src.width, src.height).also {
            frameAnalysis = it
            analysisKey = key
        }
    }

    @Synchronized
    fun clear() {
        cache.clear()
        frame = null
        frameKey = null
        frameAnalysis = null
        analysisKey = null
    }
}
