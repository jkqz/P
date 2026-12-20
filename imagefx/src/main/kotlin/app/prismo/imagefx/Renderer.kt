package app.prismo.imagefx

/** Runs the whole effect stack in a fixed order. */
object Renderer {

    fun render(src: Image, s: EditSettings, analysis: Analysis): Image {
        var img = src
        // Hide faces first, so no later effect can bring detail back.
        img = Effects.facePrivacy(img, analysis.faces, s.facePrivacy, s.faceStrength)
        img = Effects.backgroundBlur(img, s.backgroundBlur, analysis.personMask, s.blurMode, s.blurAngle, analysis.faces)
        img = Effects.haze(img, s.haze)
        img = Effects.grade(img, s.look, s.lookStrength)
        // Light
        img = LightFx.halation(img, s.halation)
        img = Effects.glow(img, s.glow)
        img = LightFx.lensFlare(img, s.flare, s.flareAmount, s.flareX, s.flareY)
        img = LightFx.lightLeak(img, s.lightLeak)
        img = LightFx.holographic(img, s.holo)
        // Distortion and texture
        img = MotionFx.prism(img, s.prism)
        img = Effects.chromaticAberration(img, s.chromatic)
        img = MotionFx.glitch(img, s.glitch)
        img = Effects.dust(img, s.dust)
        img = Effects.grain(img, s.grain)
        img = Effects.vignette(img, s.vignette)
        img = Effects.scanlines(img, s.scanlines)
        if (s.letterbox) img = Effects.letterbox(img)
        return if (img === src) src.copy() else img
    }
}
