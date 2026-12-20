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
        img = CreativeFx.duotone(img, s.duotone, s.duotoneAmount, analysis.personMask, s.duotoneBackgroundOnly)
        img = CreativeFx.echo(img, s.echo)
        // Light
        img = LightFx.halation(img, s.halation)
        img = Effects.glow(img, s.glow)
        img = CreativeFx.bokeh(img, s.bokeh, analysis.personMask)
        img = LightFx.lensFlare(img, s.flare, s.flareAmount, s.flareX, s.flareY)
        img = LightFx.lightLeak(img, s.lightLeak)
        img = LightFx.holographic(img, s.holo)
        img = CreativeFx.sparkle(img, s.sparkle)
        // The window sits between the camera and the light, so rain comes after it.
        img = CreativeFx.rain(img, s.rain)
        // Distortion and texture
        img = MotionFx.prism(img, s.prism)
        img = Effects.chromaticAberration(img, s.chromatic)
        img = MotionFx.glitch(img, s.glitch)
        img = RetroFx.vhs(img, s.vhs)
        img = Effects.dust(img, s.dust)
        img = Effects.grain(img, s.grain)
        img = Effects.vignette(img, s.vignette)
        img = Effects.scanlines(img, s.scanlines)
        if (s.letterbox) img = Effects.letterbox(img)
        // Overlays last, so no effect smears the text or the border.
        if (s.dateStamp != DateStamp.OFF) img = RetroFx.dateStamp(
            img, s.dateStamp, s.stampDate ?: StampDate.now(), inViewfinder = s.frame == FrameStyle.VIEWFINDER,
        )
        img = RetroFx.frame(img, s.frame)
        return if (img === src) src.copy() else img
    }
}
