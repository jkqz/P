package app.prismo.imagefx

/** How detected faces are hidden. */
enum class FacePrivacy(val label: String) {
    OFF("Off"),
    BLUR("Blur"),
    PIXELATE("Pixelate"),
}

/**
 * Everything the user has dialled in. Amounts are 0..1; 0 means the effect is off.
 */
data class EditSettings(
    val look: Look = Look.NONE,
    val lookStrength: Float = 1f,
    val facePrivacy: FacePrivacy = FacePrivacy.OFF,
    val faceStrength: Float = 0.7f,
    val backgroundBlur: Float = 0f,
    val haze: Float = 0f,
    val glow: Float = 0f,
    val chromatic: Float = 0f,
    val grain: Float = 0f,
    val dust: Float = 0f,
    val vignette: Float = 0f,
    val scanlines: Float = 0f,
    val letterbox: Boolean = false,
) {
    /**
     * Switches to [look] and loads the texture effects that suit it, the way
     * preset-based editors do. Face privacy and background blur are kept.
     */
    fun withLook(look: Look): EditSettings {
        val base = copy(look = look, lookStrength = 1f)
        return when (look) {
            Look.NONE -> base.copy(
                haze = 0f, glow = 0f, chromatic = 0f, grain = 0f, dust = 0f,
                vignette = 0f, scanlines = 0f, letterbox = false,
            )
            Look.CINEMATIC -> base.copy(
                haze = 0.1f, glow = 0.25f, chromatic = 0.05f, grain = 0.25f, dust = 0f,
                vignette = 0.45f, scanlines = 0f, letterbox = true,
            )
            Look.FADED_FILM -> base.copy(
                haze = 0.35f, glow = 0.15f, chromatic = 0.05f, grain = 0.4f, dust = 0.15f,
                vignette = 0.25f, scanlines = 0f, letterbox = false,
            )
            Look.DYSTOPIAN -> base.copy(
                haze = 0f, glow = 0f, chromatic = 0.15f, grain = 0.75f, dust = 0.5f,
                vignette = 0.7f, scanlines = 0f, letterbox = false,
            )
            Look.CYBERPUNK -> base.copy(
                haze = 0.1f, glow = 0.7f, chromatic = 0.4f, grain = 0.2f, dust = 0f,
                vignette = 0.4f, scanlines = 0.25f, letterbox = false,
            )
            Look.NOIR -> base.copy(
                haze = 0f, glow = 0.1f, chromatic = 0f, grain = 0.55f, dust = 0.2f,
                vignette = 0.6f, scanlines = 0f, letterbox = false,
            )
        }
    }
}
