package app.prismo.imagefx

/** How detected faces are hidden. */
enum class FacePrivacy(
    val label: String,
    val eyesOnly: Boolean = false,
    /** Replaces the face with something drawn, see [FaceCovers]. */
    val drawn: Boolean = false,
) {
    OFF("Off"),
    BLUR("Blur"),
    PIXELATE("Pixelate"),
    BLOCK("Square blur"),
    SOLID("Black box"),
    TAPE("Censor tape", drawn = true),
    STATIC("Static", drawn = true),
    BARCODE("Barcode", drawn = true),
    SILHOUETTE("Silhouette", drawn = true),
    EYE_BAR("Eye bar", eyesOnly = true),
    EYE_BLUR("Eye blur", eyesOnly = true),
    ;

    /** Whether the strength setting changes anything. */
    val hasStrength: Boolean get() = this == BLUR || this == PIXELATE || this == BLOCK || this == EYE_BLUR
}

/** The kind of blur used for the background. */
enum class BlurMode(val label: String) {
    LENS("Lens"),
    MOTION("Motion"),
    ZOOM("Zoom"),
}

enum class FlareStyle(val label: String) {
    OFF("Off"),
    ANAMORPHIC("Anamorphic"),
    PRISM("Prism"),
    STARBURST("Starburst"),
    HALO("Halo"),
}

/**
 * Everything the user has dialled in. Amounts are 0..1; 0 means the effect is off.
 */
data class EditSettings(
    val look: Look = Look.NONE,
    val lookStrength: Float = 1f,
    // Privacy & blur
    val facePrivacy: FacePrivacy = FacePrivacy.OFF,
    val faceStrength: Float = 0.7f,
    /** How much around the eyes the eye bar and eye blur cover. */
    val eyeSize: Float = 0.5f,
    val backgroundBlur: Float = 0f,
    val blurMode: BlurMode = BlurMode.LENS,
    /** Direction of motion blur, 0..1 mapped to 0..180 degrees. */
    val blurAngle: Float = 0f,
    val haze: Float = 0f,
    /** Detected faces (by index) the user chose to leave visible. */
    val visibleFaces: Set<Int> = emptySet(),
    /** Extra areas to hide, drawn by hand, normalized to the uncropped photo. */
    val hiddenAreas: List<Box> = emptyList(),
    /** Hand-painted corrections to the person cutout. */
    val maskStrokes: List<MaskStroke> = emptyList(),
    // Adjustments, -1..1 with 0 as neutral (sharpen and fade: 0..1)
    val exposure: Float = 0f,
    val contrast: Float = 0f,
    val highlights: Float = 0f,
    val shadows: Float = 0f,
    val warmth: Float = 0f,
    val tint: Float = 0f,
    val saturation: Float = 0f,
    val clarity: Float = 0f,
    val sharpen: Float = 0f,
    val fade: Float = 0f,
    // Light
    val flare: FlareStyle = FlareStyle.OFF,
    val flareAmount: Float = 0.7f,
    /** Where the flare source sits, normalized. Null means "the brightest spot". */
    val flareX: Float? = null,
    val flareY: Float? = null,
    val glow: Float = 0f,
    val halation: Float = 0f,
    val lightLeak: Float = 0f,
    val holo: Float = 0f,
    // Texture & distortion
    val chromatic: Float = 0f,
    val prism: Float = 0f,
    val glitch: Float = 0f,
    val datamosh: Float = 0f,
    val moshStyle: MoshStyle = MoshStyle.MELT,
    val pixelSort: Float = 0f,
    val sortDirection: SortDirection = SortDirection.DOWN,
    /** Datamosh and pixel sort leave the detected person alone. */
    val streaksBackgroundOnly: Boolean = false,
    val grain: Float = 0f,
    val dust: Float = 0f,
    val vignette: Float = 0f,
    val scanlines: Float = 0f,
    val letterbox: Boolean = false,
    /** Redraws the photo as text characters or print dots. */
    val redraw: RedrawStyle = RedrawStyle.OFF,
    /** From fine (0) to coarse (1) characters or dots. */
    val redrawSize: Float = 0.25f,
    // Colour
    val duotone: Duotone = Duotone.OFF,
    /** Below 1 the photo's own colours show through, so full strength is the default. */
    val duotoneAmount: Float = 1f,
    /** Keep the detected person in natural colour and only tone the background. */
    val duotoneBackgroundOnly: Boolean = false,
    // Dreamy
    val sparkle: Float = 0f,
    val bokeh: Float = 0f,
    val echo: Float = 0f,
    val rain: Float = 0f,
    // Retro
    val vhs: Float = 0f,
    val dateStamp: DateStamp = DateStamp.OFF,
    /** Date printed by [dateStamp]. Null prints the current date. */
    val stampDate: StampDate? = null,
    val frame: FrameStyle = FrameStyle.OFF,
    /** Boxes with made-up ID numbers around detected faces. */
    val faceTracking: FaceTracking = FaceTracking.OFF,
    /** Crop, rotation and flip, applied before every effect. */
    val geometry: Geometry = Geometry(),
    /** Text on top of everything else. */
    val texts: List<TextLayer> = emptyList(),
) {
    /** Clears every effect. What was set up for this one photo stays: crop, face choices and cutout fixes. */
    fun cleared(): EditSettings = EditSettings(
        geometry = geometry,
        stampDate = stampDate,
        visibleFaces = visibleFaces,
        hiddenAreas = hiddenAreas,
        maskStrokes = maskStrokes,
    )

    /**
     * This edit without anything that was placed by hand on the current photo, so it
     * can be used on a different one. Text stays, for captions shared by a set.
     */
    fun forAnotherPhoto(): EditSettings = copy(
        flareX = null,
        flareY = null,
        stampDate = null,
        geometry = Geometry(),
        visibleFaces = emptySet(),
        hiddenAreas = emptyList(),
        maskStrokes = emptyList(),
    )

    /**
     * Detection results with the user's corrections: which faces to hide, areas
     * drawn by hand, and the painted person cutout. [analysis] and the result cover
     * the uncropped photo of [width] x [height].
     */
    fun corrected(analysis: Analysis, width: Int, height: Int): Analysis = analysis.copy(
        personMask = MaskBrush.apply(analysis.personMask, maskStrokes, width, height),
        hiddenFaces = analysis.faces.filterIndexed { i, _ -> i !in visibleFaces },
        hiddenEyes = analysis.eyes.filterIndexed { i, _ -> i !in visibleFaces },
        hiddenAreas = hiddenAreas,
    )

    /**
     * Switches to [look] and loads the effects that suit it, the way preset-based
     * editors do. Privacy, background blur, adjustments, text, the crop and a placed
     * flare position are kept.
     */
    fun withLook(look: Look): EditSettings {
        val base = EditSettings(
            look = look,
            facePrivacy = facePrivacy,
            faceStrength = faceStrength,
            eyeSize = eyeSize,
            backgroundBlur = backgroundBlur,
            blurMode = blurMode,
            blurAngle = blurAngle,
            flareX = flareX,
            flareY = flareY,
            stampDate = stampDate,
            geometry = geometry,
            visibleFaces = visibleFaces,
            hiddenAreas = hiddenAreas,
            maskStrokes = maskStrokes,
            exposure = exposure,
            contrast = contrast,
            highlights = highlights,
            shadows = shadows,
            warmth = warmth,
            tint = tint,
            saturation = saturation,
            clarity = clarity,
            sharpen = sharpen,
            fade = fade,
            texts = texts,
        )
        return when (look) {
            Look.NONE -> base
            Look.CINEMATIC -> base.copy(
                haze = 0.1f, glow = 0.25f, chromatic = 0.05f, grain = 0.25f,
                vignette = 0.45f, letterbox = true, flare = FlareStyle.ANAMORPHIC, flareAmount = 0.4f,
            )
            Look.FADED_FILM -> base.copy(
                haze = 0.35f, glow = 0.15f, chromatic = 0.05f, grain = 0.4f, dust = 0.15f,
                vignette = 0.25f, lightLeak = 0.3f, halation = 0.3f,
            )
            Look.DYSTOPIAN -> base.copy(
                chromatic = 0.15f, grain = 0.75f, dust = 0.5f, vignette = 0.7f, glitch = 0.1f,
            )
            Look.CYBERPUNK -> base.copy(
                haze = 0.1f, glow = 0.7f, chromatic = 0.4f, grain = 0.2f, vignette = 0.4f,
                scanlines = 0.25f, flare = FlareStyle.ANAMORPHIC, flareAmount = 0.55f,
            )
            Look.VAPORWAVE -> base.copy(
                haze = 0.25f, glow = 0.35f, holo = 0.3f, prism = 0.2f, grain = 0.2f, scanlines = 0.3f,
            )
            Look.MATRIX -> base.copy(
                glow = 0.45f, chromatic = 0.2f, glitch = 0.3f, grain = 0.3f, vignette = 0.5f, scanlines = 0.45f,
            )
            Look.GOLDEN_HOUR -> base.copy(
                haze = 0.3f, glow = 0.3f, lightLeak = 0.45f, grain = 0.2f, vignette = 0.3f,
                flare = FlareStyle.HALO, flareAmount = 0.6f,
            )
            Look.ARCTIC -> base.copy(
                haze = 0.2f, glow = 0.2f, grain = 0.2f, vignette = 0.3f, flare = FlareStyle.STARBURST, flareAmount = 0.35f,
            )
            Look.INFRARED -> base.copy(
                halation = 0.55f, glow = 0.2f, grain = 0.35f, vignette = 0.35f,
            )
            Look.NOIR -> base.copy(
                glow = 0.1f, grain = 0.55f, dust = 0.2f, vignette = 0.6f,
            )
            Look.DREAMY -> base.copy(
                haze = 0.3f, glow = 0.35f, halation = 0.2f, bokeh = 0.55f, sparkle = 0.45f, grain = 0.12f,
            )
            Look.CAMCORDER -> base.copy(
                vhs = 0.6f, scanlines = 0.15f, grain = 0.15f, vignette = 0.2f,
                dateStamp = DateStamp.CAMCORDER, frame = FrameStyle.VIEWFINDER,
            )
            Look.RAIN_CITY -> base.copy(
                rain = 0.6f, bokeh = 0.3f, glow = 0.35f, grain = 0.25f, vignette = 0.45f, halation = 0.15f,
            )
            Look.DISPOSABLE -> base.copy(
                halation = 0.25f, grain = 0.35f, dust = 0.1f, vignette = 0.3f, lightLeak = 0.15f,
                dateStamp = DateStamp.FILM,
            )
            Look.SURVEILLANCE -> base.copy(
                scanlines = 0.45f, grain = 0.4f, vignette = 0.35f, chromatic = 0.05f,
                faceTracking = FaceTracking.WHITE, dateStamp = DateStamp.SECURITY,
            )
            Look.NIGHT_VISION -> base.copy(
                glow = 0.5f, grain = 0.6f, scanlines = 0.12f, frame = FrameStyle.GOGGLES,
            )
            Look.THERMAL -> base.copy(scanlines = 0.1f)
        }
    }
}
