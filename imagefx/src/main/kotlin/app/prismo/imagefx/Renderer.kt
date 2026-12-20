package app.prismo.imagefx

/** Runs the whole effect stack in a fixed order. */
object Renderer {

    fun render(src: Image, settings: EditSettings, analysis: Analysis): Image {
        var img = src
        // Hide faces first, so no later effect can bring detail back.
        img = Effects.facePrivacy(img, analysis.faces, settings.facePrivacy, settings.faceStrength)
        img = Effects.backgroundBlur(img, settings.backgroundBlur, analysis.personMask)
        img = Effects.haze(img, settings.haze)
        img = Effects.grade(img, settings.look, settings.lookStrength)
        img = Effects.glow(img, settings.glow)
        img = Effects.chromaticAberration(img, settings.chromatic)
        img = Effects.dust(img, settings.dust)
        img = Effects.grain(img, settings.grain)
        img = Effects.vignette(img, settings.vignette)
        img = Effects.scanlines(img, settings.scanlines)
        if (settings.letterbox) img = Effects.letterbox(img)
        return if (img === src) src.copy() else img
    }
}
