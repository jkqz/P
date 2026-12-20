# Prismo

An Android photo editor for moody, stylised edits: cinematic grades, dystopian
grain, cyberpunk neon, and privacy blur that hides faces automatically.
Everything runs on the phone; no photo leaves the device.

## What it does

**Looks** (each one also loads matching texture effects, which you can then tweak)

| Look | Feel |
| --- | --- |
| Cinematic | Teal shadows, warm highlights, soft S-curve, cinema bars |
| Faded film | Muted, cool, lifted blacks, haze and grain, like an expired roll |
| Dystopian | Bleached, sickly green-yellow, crushed blacks, heavy grain, dust and scratches |
| Cyberpunk | Neon gradient map (violet, magenta, cyan), bloom, RGB fringing, scanlines |
| Noir | Hard black and white with grain |

**Privacy & blur**

- Hide faces: every detected face is blurred or pixelated (ML Kit face detection).
- Background blur: the person stays sharp and the background melts away
  (ML Kit selfie segmentation). With no person found, it softens the whole photo.
- Dreamy haze: a Pro-Mist style glow.

**Effects**: film grain, dust & scratches, neon glow, chromatic aberration,
vignette, scanlines, cinema bars.

Hold the photo to compare with the original. **Save** renders at up to 3072 px
and writes a JPEG to `Pictures/Prismo`. You can also share a photo to Prismo
or pick it from "Edit with".

## Project layout

- `imagefx/` – the effects engine in pure Kotlin (no Android), so it is fast to
  test: `./gradlew :imagefx:test`. Looks are baked into 3D LUTs; blurs run at
  reduced size, so the preview renders in well under a second.
- `app/` – the Jetpack Compose app: photo picker, ML Kit analysis, live preview,
  export.

## Building

Needs JDK 17 and the Android SDK (API 35).

```
./gradlew :app:assembleDebug
```

Every push also builds an installable APK on GitHub Actions: open the run under
**Actions → Android build** and download the `prismo-apk` artifact. That APK is
signed with a debug key, which is fine for sideloading but not for the Play Store.
