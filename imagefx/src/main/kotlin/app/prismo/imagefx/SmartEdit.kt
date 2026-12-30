package app.prismo.imagefx

import kotlin.math.abs
import kotlin.math.ln
import kotlin.math.max

/**
 * Picks edits that suit a photo: first corrects its light and colour, then looks for
 * the creative style that fits what is in it. The same photo always gets the same answer.
 *
 * To say which photos a new effect suits, add one line to [tuned]. Looks without a line
 * still turn up now and then, after the better matches.
 */
object SmartEdit {

    /** A finished edit, with a few words on why it suits the photo. */
    data class Suggestion(val name: String, val reason: String, val score: Float, val settings: EditSettings)

    /**
     * A style that can be suggested. [fit] says how well it suits a photo: 0 never,
     * around 0.5 fine, 1 made for it. [apply] loads the style onto corrected settings.
     */
    class Style(
        val name: String,
        val reason: String,
        val fit: (PhotoStats) -> Float,
        val apply: (EditSettings) -> EditSettings,
    )

    private fun look(look: Look, reason: String = "for a different take", fit: (PhotoStats) -> Float) =
        Style(look.label, reason, fit) { it.withLook(look) }

    private val tuned: List<Style> = listOf(
        Style("Clean", "its own colours are strong", { s ->
            0.32f + 0.33f * smoothstep(0.16f, 0.34f, s.colour) * (1f - s.night)
        }) { it.withLook(Look.NONE).copy(vignette = 0.15f) },
        look(Look.CINEMATIC, "good depth for a film look") { s ->
            if (s.monochrome) 0.1f else 0.44f + 0.08f * smoothstep(0.6f, 0.9f, s.contrast) + 0.1f * smoothstep(0.05f, 0.3f, s.blueSky)
        },
        look(Look.GOLDEN_HOUR, "warm, glowing light") { s ->
            (0.25f + 0.65f * max(smoothstep(0.15f, 0.45f, s.warmGlow), smoothstep(0.08f, 0.16f, s.castWarm))) *
                (1f - 0.5f * s.night) * (1f - smoothstep(0.1f, 0.3f, s.blueSky))
        },
        look(Look.ARCTIC, "bright, cold scene") { s ->
            if (s.monochrome) 0.1f
            else 0.1f + 0.75f * smoothstep(0.2f, 0.5f, s.pale) * (1f - smoothstep(-0.01f, 0.05f, s.castWarm)) * (1f - smoothstep(0.05f, 0.2f, s.warmGlow))
        },
        look(Look.NOIR, "strong shapes, little colour") { s ->
            if (s.monochrome) 0.95f else 0.68f * smoothstep(0.7f, 0.92f, s.contrast) * (1f - smoothstep(0.06f, 0.14f, s.colour))
        },
        look(Look.DREAMY, "soft, bright portrait") { s ->
            if (s.faces == 0 || s.monochrome) 0.1f
            else 0.3f + 0.35f * smoothstep(0.35f, 0.55f, s.middle) * smoothstep(0.05f, 0.12f, s.faceSize)
        },
        look(Look.FADED_FILM, "gentle, muted colours") { s ->
            if (s.monochrome) 0.3f else 0.3f + 0.28f * (1f - smoothstep(0.1f, 0.18f, s.colour)) * smoothstep(0.25f, 0.45f, s.middle)
        },
        look(Look.CYBERPUNK, "bright colours in the dark") { s ->
            0.05f + 0.8f * smoothstep(0.01f, 0.05f, s.neon) * smoothstep(0.3f, 0.55f, s.dark)
        },
        look(Look.RAIN_CITY, "a night scene with lights") { s ->
            if (s.monochrome) 0.1f else 0.1f + 0.65f * s.night * smoothstep(0.3f, 0.7f, s.white)
        },
        look(Look.INFRARED, "lots of green to turn crimson") { s ->
            if (s.faces > 0 || s.people > 0.02f) 0f else 0.62f * smoothstep(0.3f, 0.65f, s.foliage)
        },
        look(Look.DYSTOPIAN, "grey, empty and moody") { s ->
            if (s.faces > 0) 0.15f
            else 0.2f + 0.42f * (1f - smoothstep(0.08f, 0.16f, s.colour)) * (1f - smoothstep(0.42f, 0.58f, s.middle))
        },
        look(Look.DISPOSABLE, "friends and flash light") { s ->
            if (s.monochrome) 0.1f else 0.3f + 0.4f * smoothstep(1f, 3f, s.faces.toFloat()) * smoothstep(0.1f, 0.35f, s.dark)
        },
        look(Look.VAPORWAVE, "blue and pink tones") { s ->
            if (s.faces > 0) 0.15f else 0.15f + 0.45f * smoothstep(0.15f, 0.45f, s.neon) * (1f - s.night)
        },
        look(Look.MATRIX, "dark and green") { s ->
            if (s.faces > 0) 0.1f else 0.65f * smoothstep(0.25f, 0.6f, s.foliage) * smoothstep(0.3f, 0.6f, s.dark)
        },
        look(Look.SURVEILLANCE, "people caught on a grey day") { s ->
            // It draws boxes around faces, so it needs some, and passers-by rather than a portrait.
            if (s.faces == 0) 0.15f
            else 0.25f + 0.33f * (1f - smoothstep(0.07f, 0.13f, s.colour)) * (1f - smoothstep(0.1f, 0.2f, s.faceSize))
        },
        look(Look.NIGHT_VISION, "very dark, with few lights") { s ->
            0.1f + 0.55f * s.night * (1f - smoothstep(0.35f, 0.7f, s.white))
        },
        look(Look.THERMAL, "people in the dark") { s ->
            0.1f + 0.4f * smoothstep(0.08f, 0.3f, s.people) * smoothstep(0.35f, 0.6f, s.dark)
        },
        look(Look.CAMCORDER, "a busy, candid moment") { s ->
            if (s.monochrome) 0.1f else 0.2f + 0.3f * smoothstep(2f, 6f, s.faces.toFloat())
        },
    )

    val styles: List<Style> = tuned + Look.entries
        .filter { look -> look != Look.NONE && tuned.none { it.name == look.label } }
        .map { look(it) { 0.33f } }

    /**
     * The edits that suit [photo] best, best first. [current] is what the user has now: its
     * crop, hidden faces, cutout fixes and text are kept, and the rest is replaced.
     * [photo] and [analysis] are uncropped, as everywhere else.
     */
    fun suggest(photo: Image, analysis: Analysis, current: EditSettings, count: Int = 4): List<Suggestion> {
        val small = Ops.fit(photo, CHECK_EDGE)
        val shown = GeometryOps.apply(small, current.geometry)
        val seen = GeometryOps.apply(
            current.corrected(analysis, small.width, small.height), current.geometry, small.width, small.height,
        )
        val stats = PhotoStats.measure(shown, seen)
        val corrected = correct(current, stats)
        val plain = Renderer.render(shown, bare(corrected), Analysis())
        return styles.map { style ->
            val settings = tune(style.apply(corrected), stats, shown, seen)
            var score = clamp01(style.fit(stats))
            // Rendering is the slow part, so styles that don't suit the photo skip the check.
            if (score > 0.3f) score *= quality(plain, Renderer.render(shown, bare(settings), seen), seen)
            Suggestion(style.name, style.reason, score, settings)
        }.sortedByDescending { it.score }.take(count)
    }

    /** Only colour and light: hidden faces, text and frames would mislead the check. */
    private fun bare(s: EditSettings) = s.copy(
        geometry = Geometry(), facePrivacy = FacePrivacy.OFF, texts = emptyList(), backgroundBlur = 0f,
        letterbox = false, dateStamp = DateStamp.OFF, frame = FrameStyle.OFF, grain = 0f, dust = 0f, rain = 0f,
    )

    /** Fixes exposure, contrast, white balance and colour, gently, and drops the previous style. */
    internal fun correct(current: EditSettings, s: PhotoStats): EditSettings {
        // A night photo should stay one, and a face matters more than its surroundings.
        val target = lerp(0.45f, 0.18f, s.night)
        val face = s.faceBrightness?.takeIf { s.faceSize > 0.04f }
        val level = (if (face != null) lerp(s.middle, face, 0.6f) else s.middle).coerceIn(0.03f, 0.97f)
        val aim = lerp(level, target, 0.5f)
        // Solves the exposure curve of Adjust for the value that takes level to aim.
        val stops = if (aim >= level) ln(1f - aim) / ln(1f - level) else aim / level
        var exposure = ln(stops) / ln(2f) / 1.2f
        // Snow and white rooms are meant to be bright.
        if (exposure < 0f) exposure *= 1f - smoothstep(0.2f, 0.5f, s.pale)
        // A sunset or candlelight should stay warm.
        val fixCast = if (s.monochrome) 0f else 0.6f * (1f - smoothstep(0.15f, 0.4f, s.warmGlow)) * (1f - smoothstep(0.1f, 0.18f, s.castWarm))
        val hasFace = s.faces > 0
        return current.withLook(Look.NONE).copy(
            backgroundBlur = if (wantsBlur(s)) 0.25f else 0f,
            blurMode = BlurMode.LENS,
            flareX = null,
            flareY = null,
            exposure = neat(exposure.coerceIn(-0.4f, 0.5f)),
            contrast = neat(((0.8f - s.contrast) * 0.8f).coerceIn(0f, 0.35f)),
            highlights = neat(-0.4f * smoothstep(0.02f, 0.15f, s.blown)),
            shadows = neat(0.35f * smoothstep(0.08f, 0.35f, s.dark) * (1f - s.night)),
            warmth = neat((-s.castWarm / 0.25f * fixCast).coerceIn(-0.35f, 0.35f)),
            tint = neat((s.castGreen / 0.12f * fixCast).coerceIn(-0.25f, 0.25f)),
            saturation = if (s.monochrome) 0f else neat(0.2f * (1f - smoothstep(0.08f, 0.2f, s.colour))),
            // Local contrast is unkind to skin.
            clarity = if (hasFace) 0.05f else 0.2f,
            sharpen = if (hasFace) 0.1f else 0.2f,
            fade = 0f,
        )
    }

    /** One or two people in front of a busy background stand out better with it softened. */
    private fun wantsBlur(s: PhotoStats) =
        s.faces in 1..2 && s.faceSize > 0.08f && s.people in 0.08f..0.65f && s.busyBackground > 0.03f

    /** Fits a style to this photo: less of it on people, and nothing that lands on a face. */
    private fun tune(styled: EditSettings, s: PhotoStats, img: Image, analysis: Analysis): EditSettings {
        // Glow and haze spread from bright areas, so photos full of them need less.
        val bright = if (s.monochrome) 0f else 0.2f * smoothstep(0.03f, 0.2f, s.pale)
        var out = styled.withLookIntensity((if (s.faces > 0) 0.75f else 0.9f) - bright)
        // The full effect fogs up the window; a few drops leave the view sharp.
        if (out.rain > 0f) out = out.copy(rain = out.rain * 0.4f)
        if (out.letterbox) {
            // The bars eat into anything that isn't a wide shot, and must never cut off a head.
            val bar = letterboxShare(img)
            if (bar > 0.13f || analysis.faces.any { it.top < bar || it.bottom > 1f - bar }) out = out.copy(letterbox = false)
        }
        if (out.flare != FlareStyle.OFF) {
            val (x, y) = LightFx.brightestSpot(img)
            val onFace = analysis.faces.any { x in it.left..it.right && y in it.top..it.bottom }
            // A flare needs a light: something bright that doesn't fill the photo.
            if (onFace || s.white < 0.85f || s.pale > 0.35f) out = out.copy(flare = FlareStyle.OFF)
        }
        return out
    }

    private fun letterboxShare(img: Image): Float =
        if (img.width >= img.height) max(0f, (1f - img.width / 2.39f / img.height) / 2f) else 0.07f

    /** 0..1: how well a styled version holds up. Loses points for burnt or black areas, flatness and odd skin. */
    private fun quality(before: Image, after: Image, analysis: Analysis): Float {
        val a = PhotoStats.measure(before, analysis)
        val b = PhotoStats.measure(after, analysis)
        var q = 1f
        q -= 1.2f * max(0f, b.blown - a.blown - 0.02f)
        q -= 0.8f * max(0f, b.dark - a.dark - 0.1f)
        q -= 0.6f * max(0f, a.contrast - b.contrast - 0.15f)
        if (a.faceBrightness != null && b.faceBrightness != null) {
            q -= 0.8f * max(0f, abs(b.faceBrightness - a.faceBrightness) - 0.08f)
        }
        return q.coerceIn(0.3f, 1f)
    }

    /** Rounded to whole percents, and tiny corrections dropped, so the sliders read cleanly. */
    private fun neat(v: Float): Float = if (abs(v) < 0.03f) 0f else Math.round(v * 100f) / 100f

    private const val CHECK_EDGE = 256
}
