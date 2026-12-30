# przm

An Android photo editor for moody, stylised edits: cinematic grades, dystopian
grain, cyberpunk neon, and privacy blur that hides faces automatically.
Everything runs on the phone; no photo leaves the device.

## What it does

**Looks** (each one also loads matching effects, which you can then tweak)

| Look | Feel |
| --- | --- |
| Cinematic | Teal shadows, warm highlights, soft S-curve, cinema bars, anamorphic flare |
| Faded film | Muted, cool, lifted blacks, haze, halation and a light leak |
| Dystopian | Bleached, sickly green-yellow, crushed blacks, heavy grain, dust and scratches |
| Cyberpunk | Neon gradient map (violet, magenta, cyan), bloom, RGB fringing, scanlines, blue streak flare |
| Vaporwave | Pastel pink and teal, holographic sheen, prism split |
| Matrix | Phosphor green, glitches, scanlines |
| Golden hour | Warm sunset tones, halo flare, light leak |
| Arctic | Cold, desaturated, icy shadows, starburst |
| Infrared | False-colour infrared film with halation |
| Noir | Hard black and white with grain |
| Dreamy | Soft pastel, lilac shadows, bokeh orbs, sparkles, glow |
| Camcorder | Hot home-video colour, VHS tape smear, viewfinder overlay, date stamp |
| Rain city | Teal night streets with sodium highlights, shot through a rainy window |
| Disposable | Warm flash-lit film, halation, orange date imprint |
| Surveillance | Washed-out security camera, scanlines, boxes and fake ID numbers on faces, camera clock |
| Night vision | Amplified green phosphor with grain and a goggle window; lifts dark photos |
| Thermal | Heat-camera colours, with detected people as the hottest thing in the picture |

**Surprise me** looks at the photo (light, colours, faces, night or day, snow,
greenery), corrects its exposure, contrast and white balance, and applies the look
that suits it best. Tap again for the next best one. It keeps your crop, hidden
faces and text, every slider stays adjustable, and it is one undo step. New looks
join in by themselves; one line in `SmartEdit.kt` says which photos they suit.

**Duotone**: print the photo in two colours, one for the shadows and one for the
highlights: Neon (blue and pink), Acid (purple and lime), Inferno (magenta and
yellow), Ice (blue and mint), Blood (red and cream) or Mono (black and white). The
split follows the photo, so dark and bright photos both show both colours. Turn on
*Background only* to keep the person in natural colour, for a colour-pop edit.

**Blur**

- Hide faces: every detected face gets a round blur, a mosaic, a square blur, a
  black box, strips of censor tape, TV static or a barcode label. Silhouette turns
  the whole person black along their outline (just the head if no outline is found). Or only the eyes are covered with a
  black bar or a soft blur that
  follows the tilt of the head (ML Kit face detection and eye positions, plus the outline model for faces that are turned or partly covered). Tap a face to leave it visible, or drag
  a box over anything else to hide it too, such as a number plate.
- Background blur in three styles: lens (round, like portrait mode, with lights
  that open into bright discs), motion
  (directional streaks at any angle) and zoom (a burst toward the subject).
  The person stays sharp (EfficientDet-Lite2 finds each person, MediaPipe's selfie model outlines them one by one); with no person found,
  the whole photo is blurred.
- Fix the cutout: paint over the photo to correct which parts stay sharp.
- Dreamy haze: a Pro-Mist style glow.

**Adjust**: exposure, contrast, highlights, shadows, warmth, tint, saturation,
clarity, sharpen and fade. These run before the look, so any look works on top.

**Text**: neon, plain, outline, glitch and label styles in five fonts. Drag to
move, pinch to resize and turn.

**Light**: lens flares (anamorphic streak, prism ghosts, starburst, halo ring)
that sit on the brightest spot or wherever you tap; neon glow; halation; light
leaks; holographic rainbow sheen; sparkles (star glints on highlights plus
glitter); bokeh orbs that keep clear of the person; mirrored double exposure.

**Effects**: film grain, dust & scratches, chromatic aberration, prism split,
glitch, datamosh (the photo melts, drifts or bursts apart), pixel sort (bright
areas smear into streaks), vignette, scanlines, cinema bars, rain on glass (fogged window with
refracting droplets), VHS tape. Date stamps print the day the photo was taken
(camcorder text, glowing orange film digits or a security camera clock). Face
tracking draws a thin box with a made-up ID number around every detected face.
Frames: 35mm film strip, instant photo border, camcorder viewfinder,
night-vision goggles.

**Redraw the photo** (Effects tab): as coloured ASCII characters on black, typewriter
text on paper, newsprint dots, or four-colour comic dots. One slider sets the size
of the characters or dots. It works on top of any look.

**Editing**

- Undo and redo every change; a slider drag counts as one step.
- Compare: hold the photo for a quick look at the original, or turn on the
  split view and drag the divider between before and after.
- Crop with aspect ratios (free, original, 1:1, 4:5, 9:16, 16:9, 3:2, 2:3),
  rotate in 90° steps, mirror, and straighten up to ±45° without empty corners.
  Effects are applied after the crop, so vignettes and bars sit in the final frame.
- Look intensity turns a whole look up or down: its colour grade and every
  effect it loaded. Your own tweaks on top are kept.
- Save your current edit as one of "Your looks", previewed on the photo, and
  apply it to other photos. Long-press to delete.
- Double-tap a slider's name to reset it.

**Export**: Max (4096 px), High (3072 px), Medium (2048 px) or Social (1080 px),
as JPEG, PNG or WebP with a quality setting, into `Pictures/przm`. Share
straight from the confirmation. *Apply this edit to more photos* runs the same
look, effects, text and face hiding on up to 30 photos, detecting faces in each. You can also share a photo to przm or pick
it from "Edit with".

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
**Actions → Android build** and download the `przm-apk` artifact. That APK is
signed with a debug key, which is fine for sideloading but not for the Play Store.

## In-app updates

Every push to `main` publishes a GitHub release (`v0.2.<build>`) with a signed
APK. When the app starts it checks the latest release; if it is newer, a banner
offers **Update**, which downloads the APK and hands it to Android's installer.
The banner shows a progress bar with the percentage and megabytes downloaded, and
says so when the connection stalls or Android is still waiting for you to confirm.
The first time, Android asks you to allow przm to install apps.

Setup, once:

1. Add two repository secrets under **Settings → Secrets and variables → Actions**:
   `PRISMO_KEYSTORE_BASE64` (the release keystore, base64-encoded) and
   `PRISMO_KEYSTORE_PASSWORD`. Every release must be signed with this same key,
   or Android refuses to install it over the old version. Keep a backup of it.
2. The phone must be able to read the releases without signing in, so the
   releases have to live in a public repo. Either make this repo public, or
   create a public repo for releases only and set:
   - repository variable `PRISMO_UPDATE_REPO` to `owner/name` of that repo, and
   - repository secret `PRISMO_RELEASE_TOKEN` to a fine-grained token with
     "Contents: read and write" on that repo.

The app used to be called Prismo. The application ID (`app.prismo`), the signing
key and the `PRISMO_*` secrets keep the old name on purpose: Android treats a new
ID or key as a different app, so installed copies could no longer update.

Builds signed with another key (such as earlier test builds) can't be updated
in place: uninstall them once and install a release.
