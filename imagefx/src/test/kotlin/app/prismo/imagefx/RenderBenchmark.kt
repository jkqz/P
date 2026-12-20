package app.prismo.imagefx

import kotlin.test.Test

/**
 * Rough timings for the preview path. Prints only; run with
 * `./gradlew :imagefx:test --tests '*RenderBenchmark*' -Dprismo.bench=true`.
 */
class RenderBenchmark {

    private fun photo(w: Int, h: Int) = Image(w, h, IntArray(w * h) { i ->
        val x = i % w
        val y = i / w
        rgb((x * 255 / w + (y and 31)) and 0xFF, y * 255 / h, ((x xor y) and 0x7F) + 64)
    })

    @Test
    fun timings() {
        if (System.getProperty("prismo.bench") != "true") return
        val img = photo(1440, 1080)
        val mask = Mask(256, 192, FloatArray(256 * 192) { i -> if ((i % 256) in 80..170) 1f else 0f })
        val analysis = Analysis(listOf(Box(0.4f, 0.2f, 0.55f, 0.45f)), mask)
        val cases = listOf(
            "none" to EditSettings(),
            "bg blur lens" to EditSettings(backgroundBlur = 0.6f),
            "bg blur motion" to EditSettings(backgroundBlur = 0.6f, blurMode = BlurMode.MOTION),
            "bg blur zoom" to EditSettings(backgroundBlur = 0.6f, blurMode = BlurMode.ZOOM),
            "face blur" to EditSettings(facePrivacy = FacePrivacy.BLUR),
        ) + Look.entries.filter { it != Look.NONE }.map { it.name to EditSettings(backgroundBlur = 0.5f).withLook(it) }
        repeat(2) { Renderer.render(img, cases.last().second, analysis) } // warm up
        var total = 0L
        for ((name, s) in cases) {
            val t0 = System.nanoTime()
            repeat(3) { Renderer.render(img, s, analysis) }
            val ms = (System.nanoTime() - t0) / 3_000_000
            total += ms
            println("BENCH %-16s %5d ms".format(name, ms))
        }
        println("BENCH total %d ms".format(total))
        for (look in listOf(Look.CINEMATIC, Look.VAPORWAVE)) {
            var img2 = img
            for (stage in Renderer.stages(EditSettings(backgroundBlur = 0.5f).withLook(look), analysis)) {
                val t0 = System.nanoTime()
                img2 = stage.apply(img2)
                println("BENCH stage $look %-14s %4d ms".format(stage.name, (System.nanoTime() - t0) / 1_000_000))
            }
        }
        // Per-effect cost at full strength.
        val fx = listOf<Pair<String, (Image) -> Image>>(
            "facePrivacy" to { Effects.facePrivacy(it, analysis.faces, FacePrivacy.BLUR, 1f) },
            "haze" to { Effects.haze(it, 0.5f) },
            "grade" to { Effects.grade(it, Look.CINEMATIC, 1f) },
            "halation" to { LightFx.halation(it, 0.5f) },
            "glow" to { Effects.glow(it, 0.5f) },
            "flare" to { LightFx.lensFlare(it, FlareStyle.ANAMORPHIC, 0.5f, null, null) },
            "lightLeak" to { LightFx.lightLeak(it, 0.5f) },
            "holo" to { LightFx.holographic(it, 0.5f) },
            "prism" to { MotionFx.prism(it, 0.5f) },
            "chromatic" to { Effects.chromaticAberration(it, 0.5f) },
            "glitch" to { MotionFx.glitch(it, 0.5f) },
            "dust" to { Effects.dust(it, 0.5f) },
            "grain" to { Effects.grain(it, 0.5f) },
            "vignette" to { Effects.vignette(it, 0.5f) },
            "scanlines" to { Effects.scanlines(it, 0.5f) },
            "maskRefine" to { MaskRefine.refine(it, mask); it },
        )
        for ((name, f) in fx) {
            f(img)
            val t0 = System.nanoTime()
            repeat(5) { f(img) }
            println("BENCH fx %-12s %5d ms".format(name, (System.nanoTime() - t0) / 5_000_000))
        }
    }
}
