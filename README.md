# Smart Photo Editor

A native Android editor for photographs you take yourself. It runs entirely on the device.

## Product vision

Turn your own photographs into professionally edited ones. Later versions will analyse a photo,
suggest corrections, generate adaptive colour grades and learn your preferences. V1 is the
editing foundation those features will stand on, so rendering quality and architecture come first.

## Current implementation (V1)

- **Library:** import JPEG/PNG (photo picker or file browser), resume, rename, delete.
- **Light:** exposure, brightness, contrast, highlights, shadows, whites, blacks.
- **Color:** temperature, tint, saturation, vibrance, 8-band HSL mixer.
- **Curves:** luminance, RGB, red, green, blue.
- **Detail:** sharpness, clarity, noise reduction.
- **Effects:** vignette, film grain, fade.
- **Geometry:** crop with aspect presets, straighten (±30°), 90° rotation, flips.
- **Editing:** non-destructive, undo/redo, reset per control / group / all, press-and-hold
  original, draggable split comparison, pinch zoom and pan, double-tap zoom.
- **Export:** original or reduced size, JPEG (quality 60–100) or PNG, file name, metadata
  policy, save to `Pictures/SmartPhotoEditor`, share sheet.
- **Settings:** light / dark / system theme, export defaults, licences.

No AI, recommendations or automatic grading. No internet permission, accounts, ads or tracking.

## Prerequisites

- JDK 17
- Android SDK: Platform 35, Build Tools 35.0.0, Platform Tools
- `local.properties` with `sdk.dir=...` (or `ANDROID_HOME` set)
- A device or emulator with Android 8.0+ (API 26) and OpenGL ES 3.0

Gradle 8.14.6 comes through the wrapper (checksum pinned). The first build downloads Gradle and
libraries; the app itself never uses the network.

## Build, test, install

```bash
./gradlew assembleDebug                # APK: app/build/outputs/apk/debug/app-debug.apk
./gradlew :core:model:test             # JVM tests
./gradlew connectedDebugAndroidTest    # shader, export and persistence tests (device needed)
./gradlew lintDebug
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

Without adb: copy the APK to the phone, open it, and allow installs from that source. The debug
APK is signed with the local debug key; a release build needs your own signing key.

On Windows use `.\gradlew.bat`. `connectedDebugAndroidTest` uninstalls test packages but runs the
export tests against real MediaStore (they delete what they create).

## Installed skills

In `.claude/skills/` (used by Claude Code during development, not part of the app):

| Skill | Source | Licence |
|---|---|---|
| android-dev, android-ux, android-testing, android-debugging, android-data-layer, compose, datastore, kotlin-coroutines, kotlin-flows | rcosteira79/android-skills `fa39ae2` | MIT |
| impeccable (guidance Markdown only) | pbakaus/impeccable `98b3a9d` | Apache 2.0 |
| frontend-design | anthropics/skills `719bc4d` | see its `LICENSE.txt` |

Impeccable's launcher scripts and hooks were left out on purpose: the launcher downloads a native
binary at run time. `ui-ux-pro-max` was not installed (web-oriented and script-driven).

## Architecture

```
app            Compose UI, ViewModels, manual dependency wiring (AppContainer)
core/model     Pure Kotlin: EditState, history, geometry, curves, tone base, engine interfaces
core/imaging   Import, decoding, colour space, EXIF orientation and metadata
core/render    OpenGL ES 3.0 pipeline, preview engine, tiled offline renderer
core/export    Encoding, metadata policy, saving to the gallery
core/data      Room (projects) and DataStore (preferences)
```

Dependencies point inward to `core/model`. `core/model` has no Android dependency.

### Decisions to keep

1. **One pipeline.** Preview, export and thumbnails all call `EditRenderer`. Never add an effect
   to one path only, and do not duplicate it in Kotlin.
2. **One edit description.** `EditState` is the only thing that changes an image. It is
   serialised to JSON in Room. Adjustments are stored by enum name, so renaming one needs a
   migration. Absent entries mean neutral.
3. **OpenGL ES 3.0, no OpenCV, no AGSL.** AGSL needs API 33. OpenCV would add a large native
   dependency for filters that fit in a few shaders.
4. **Offscreen EGL plus `TextureView`,** not `GLSurfaceView`: preview and export share context
   code, and the surface composes normally with Compose. Zoom and pan only redraw processed
   textures.
5. **Manual dependency injection.** The graph is five objects; add Hilt if it grows.
6. **Originals are copied into app storage,** so projects survive revoked URI grants and deleted
   gallery items. This costs storage equal to the original per project.
7. **No computed indices in shaders.** `vec4[i]` and uniform-array lookups with varying indices
   gave wrong results on the emulator GPU. Use named components and branch-free blends.
8. **No hardware filtering where exactness matters.** Same-size passes use `texelFetch`, and the
   geometry pass interpolates itself, so results do not depend on tile layout.

## Rendering pipeline

Working space is sRGB. Inputs with another embedded profile (for example Display P3) are
converted by the Android decoder (`inPreferredColorSpace`). White balance and exposure are
computed in linear light; everything else in gamma-encoded sRGB. Intermediates are 10-bit
(`RGB10_A2`), output is 8-bit sRGB.

Fixed order:

1. **Geometry:** EXIF orientation, quarter turns, flips, straighten, crop (one affine resample)
2. **Noise reduction:** 5×5 bilateral in YCbCr, chroma smoothed more than luma
3. **Tone and colour:** white balance → exposure → clarity → highlights/shadows →
   whites/blacks → brightness → contrast → luminance curve → RGB curves → HSL → vibrance →
   saturation
4. **Finish:** sharpen → fade → vignette → grain

**Preview** renders a proxy (long edge ≤ 2048) at 1280 px while a control is being dragged and
2048 px on release. Only the newest requested frame is rendered.

**Export** decodes the original in regions and renders 1024 px tiles with overlap, so photos
larger than the GPU texture limit work. It can be cancelled between tiles.

**Consistency:** filter radii are expressed relative to the source (reference long edge 2048).
Clarity and the highlight/shadow masks come from one 512 px blurred luminance map. Vignette and
grain are positioned relative to the output frame. Tests check that tiled, whole-image and
preview-path renders agree within 2 levels out of 255 at the same size.

## Editing parameters

All are 0 when neutral. Range is −100…100 unless stated.

| Parameter | Effect |
|---|---|
| Exposure (−2.5…2.5 EV) | Linear gain; positive values roll off into white instead of clipping |
| Brightness | Midtone gamma; black and white stay fixed |
| Contrast | S-curve (positive) or compression toward mid grey (negative) |
| Highlights / Shadows | Gamma on bright / dark regions, selected with the blurred luminance map |
| Whites / Blacks | Moves the top / bottom of the tone range |
| Temperature | Positive is warmer (red up, blue down), luminance preserved |
| Tint | Positive is magenta, negative is green |
| Saturation | −100 is monochrome |
| Vibrance | Saturation weighted toward muted colours, halved on skin hues |
| Sharpness (0…100) | Luminance unsharp mask with noise coring |
| Clarity | Local contrast against the blurred map, strongest in midtones |
| Noise reduction (0…100) | Strength of the bilateral filter |
| Vignette | Negative darkens corners, positive lightens |
| Film grain (0…100) | Deterministic monochrome noise, strongest in midtones |
| Fade (0…100) | Lifts blacks and softens whites |
| HSL (per band) | Hue ±30°, saturation ×0…2, luminance gamma |
| Curves | Monotone cubic through control points |
| Straighten (±30°) | Zooms just enough to leave no empty corners |
| Crop | Fractions of the rotated, straightened frame |

## Extending

`core/model/Engines.kt` defines `ImageAnalyzer` and `RecommendationEngine`. An engine reads an
`AnalysisImage` (from `PhotoSource.decodeUpright`) and returns `EditProposal`s. Apply one with
`EditorViewModel.apply(proposal.apply)`, which makes it an ordinary undoable edit that the manual
controls show and can change. Nothing implements these interfaces yet.

A new adjustment needs: an `Adjustment` entry, a uniform in `EditRenderer`, its maths in
`Shaders`, and a test in `RenderTest`. The UI control appears from the enum.

## Dependencies and licences

| Component | Licence | Shipped |
|---|---|---|
| AndroidX (Core, Activity, Lifecycle, Navigation, Compose, Room, DataStore, ExifInterface) | Apache 2.0 | yes |
| Kotlin stdlib, kotlinx coroutines and serialization | Apache 2.0 | yes |
| Okio, Guava ListenableFuture, JetBrains annotations, JSpecify | Apache 2.0 | yes |
| Protocol Buffers (inside DataStore) | BSD 3-Clause | yes |
| JUnit 4 | EPL 1.0 | tests only |
| AndroidX Test | Apache 2.0 | tests only |

All allow commercial use and redistribution; the required texts ship in
`app/src/main/assets/licenses.txt`. Icons are original vectors in this repository. There are no
bundled fonts, images or LUTs.

## Known limitations

- Tested on an API 35 emulator only. Not yet run on a physical phone, on API 26–28 (including
  the legacy save-to-gallery path), with TalkBack, or with real camera and wide-gamut photos.
  Performance on real GPUs is unmeasured.
- Zooming shows the 2048 px preview, not full-resolution pixels. Judge sharpening, noise
  reduction and grain in an export.
- For photos larger than 2048 px the preview filters a downscaled copy, so fine detail can
  differ slightly from the export.
- A full-resolution export holds the whole result in memory (about 4 bytes per pixel). Very large
  photos may fail with a message suggesting a smaller size.
- Undo history is not saved; edits are.
- Output is 8-bit sRGB without dithering. Extreme pushes can band. RAW and HDR are unsupported.
- Transparent PNG areas become white.
- The Android photo picker strips location data. Import with "From files" to keep it.
- Exports copy a fixed list of camera, date, author and GPS tags; maker notes and XMP are dropped.
- Imports are limited to 120 megapixels.
- English only.

## Roadmap

| Version | Scope |
|---|---|
| **V1** | Core photo editor (this) |
| V2 | Image analysis engine |
| V3 | Intelligent recommendations and automatic enhancement |
| V4 | Professional adaptive colour grading |
| V5 | On-device semantic image understanding and selective editing |
| V6 | Personalised photographic intelligence |
