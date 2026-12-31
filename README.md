# Curvewise

A native Android editor for photographs you take yourself. It runs entirely on the device.

## Product vision

Turn your own photographs into professionally edited ones. V1 built the editor, V2 added analysis
that describes a photo, V3 suggests corrections from that analysis, V4 adds adaptive colour
grading. Later versions will understand what is in a photo and learn your preferences.

## Current implementation (V4)

**The editor screen** shows the whole photo above a list of what is applied to it: suggestions,
the color look and manual changes, each with a button to take it off. Suggestions not yet taken
are listed below. Four buttons open **Enhance**, **Color**, **Edit** and **Creative**. Drag the panel down to give the photo the screen,
or up for a longer list; photo information sits behind its own button.

- **Creative:** captions, posters, prints and film effects. Tap an option to see its styles:
  Subtitles (classic, yellow, boxed, two speakers, sound cue, big centre), Posters (epic, indie,
  70s, magazine), Prints (photo booth, film strip, three-shot), Collectibles (stamp, album cover),
  Light (leak), Film (disposable camera, cyanotype, 3D glasses) and Screens (VHS). One effect at a
  time; its words and strength can be changed, and it is undoable like any other edit.
- **Color:** suggested grades computed from each photo's own tones and colours, plus 20
  hand-written looks to browse, each fitted to the photo. Any of them can be set from 0 to 150% and customised with colour wheels, curves, selective
  HSL and finishing controls. Customised
  looks can be saved as presets. Corrections and grade switch on and off independently.
- **Enhance:** corrections found by trying adjustments on the photo itself, each with the
  problem it addresses, a plain explanation, strength, on/off switch and 0–150% intensity.
  Several complete looks are shown as real renders. Nothing applies until asked;
  applied suggestions are ordinary, undoable edits that the manual controls show.
- **Photo information (Analyse):** a plain-language description of the photo, things worth checking with how sure
  the app is, histograms, dominant colours, and exposure, contrast, colour, detail and noise
  measurements. It reads the original and changes nothing.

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
  policy, save to `Pictures/Curvewise`, share sheet.
- **Settings:** light / dark / system theme, export defaults, licences.

No AI models, and nothing is changed automatically. No internet permission, accounts,
ads or tracking.

## Prerequisites

- JDK 17
- Android SDK: Platform 35, Build Tools 35.0.0, Platform Tools
- `local.properties` with `sdk.dir=...` (or `ANDROID_HOME` set)
- A device or emulator with Android 8.0+ (API 26) and OpenGL ES 3.0

Gradle 8.14.6 comes through the wrapper (checksum pinned). The first build downloads Gradle and
libraries; the app itself never uses the network.

## Build, test, install

```bash
./gradlew assembleDebug                # one APK per processor type, see below
./gradlew :core:model:test             # JVM tests
./gradlew connectedDebugAndroidTest    # shader, analysis, suggestion, export and persistence tests (device)
./gradlew lintDebug
adb install -r app/build/outputs/apk/debug/app-arm64-v8a-debug.apk
```

APKs are written to `app/build/outputs/apk/debug/`:

| APK | For |
|---|---|
| `app-arm64-v8a-debug.apk` | almost every current phone |
| `app-armeabi-v7a-debug.apk` | old 32-bit phones |
| `app-x86_64-debug.apk` | emulators on a PC |

They are split because OpenCV's native library would otherwise make one very large file.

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
core/analysis  OpenCV measurements and the per-project analysis cache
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
3. **OpenGL ES 3.0 for rendering, no AGSL** (it needs API 33). OpenCV is used only to measure in
   `core/analysis`; it must not become a second rendering path.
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

Fixed order. Steps 2 to 4 are **corrections** (manual controls and applied suggestions); step 5 is
the **creative grade**. Switching corrections off renders from geometry straight into the grade;
switching the grade off leaves the corrected photo. Neither discards any setting.

1. **Geometry:** EXIF orientation, quarter turns, flips, straighten, crop (one affine resample)
2. **Noise reduction:** 5×5 bilateral in YCbCr, chroma smoothed more than luma
3. **Tone and colour:** white balance → exposure → clarity → highlights/shadows →
   whites/blacks → brightness → contrast → luminance curve → RGB curves → HSL → vibrance →
   saturation
4. **Sharpening**
5. **Grade:** the style's 3D lookup table, mixed in by intensity
6. **Finish:** fade → vignette → grain (the grade's own vignette and grain are added to the manual
   ones here)
7. **Creative effect:** `CreativeCompositor` draws it on the finished bitmap, keeping its size.
   It runs on the CPU, after the GL passes, and is shared by preview, export and thumbnails

**Preview** renders a proxy (long edge ≤ 2048) at 1280 px while a control is being dragged and
2048 px on release. Only the newest requested frame is rendered.

**Export** decodes the original in regions and renders 1024 px tiles with overlap, so photos
larger than the GPU texture limit work. It can be cancelled between tiles.

**Consistency:** filter radii are expressed relative to the source (reference long edge 2048).
Clarity and the highlight/shadow masks come from one 512 px blurred luminance map. Vignette and
grain are positioned relative to the output frame. Tests check that tiled, whole-image and
preview-path renders agree within 2 levels out of 255 at the same size.

## Image analysis

```
original ─► upright decode (≤4096) ─► area downscale to 2048 ─► detail: sharpness, noise, texture
                                             └─► 1024 ─► tone and colour statistics
                                      Measurements ─► ProfileInterpreter ─► ImageProfile
                                                                              │
                                        ProfileNarrator (words) ─► Analyse panel
```

| Piece | Where | Role |
|---|---|---|
| `ImageProfile` | `core/model/analysis` | Reusable, serialisable result: measurements, characteristics, possible issues, each inference with a confidence and its evidence |
| `ProfileInterpreter` | `core/model/analysis` | All thresholds and judgements; pure Kotlin |
| `ProfileNarrator` | `core/model/analysis` | All user-facing wording |
| `OpenCvImageAnalyzer` | `core/analysis` | `ImageAnalyzer<ImageProfile>`; runs on a background dispatcher |
| `AnalysisRepository` | `core/analysis` | One analysis at a time; caches `analysis.json` in the project folder |

Analysis starts the first time the Analyse panel is opened. The cache is reused until the original
file or `ImageProfile.VERSION` changes. **Raise `VERSION` whenever an algorithm or threshold
changes.** Deleting a project deletes its cache.

Later engines should read `ImageProfile` rather than the narrator's text, and treat findings as
hints with a confidence, not facts.

### Measurements

Levels are on the encoded sRGB scale; the app shows them as 0–100.

| Group | Measurement | Method |
|---|---|---|
| Lighting | Luminance and RGB histograms, mean, median, percentiles | 256 bins, Rec. 709 luminance |
| | Tonal zones | Shares in blacks, shadows, midtones, highlights, whites |
| | Clipping | Luminance ≤ 2 or ≥ 253 out of 255 |
| | Black and white point | 0.5th and 99.5th percentiles |
| | Dynamic range | Stops between those points in linear light: the range used by the file, not the scene's |
| | Global contrast | Standard deviation, and 95th minus 5th percentile |
| | Local contrast | Median standard deviation of 32 px blocks |
| | Centre and surround | Median of the middle half of the frame and of the rest |
| Colour | Saturation distribution | HSV saturation of pixels that are not near black |
| | Chroma, colour balance | CIE Lab means; linear red and blue relative to green |
| | Light colour | Gray-world, gray-edge (van de Weijer) and brightest-pixels estimates |
| | Colour temperature | McCamy's formula on the gray-edge estimate; omitted far from daylight hues |
| | Channel clipping | Share of pixels at 0–1 or 254–255 per channel |
| | Selective colour | Area, saturation and brightness in the eight mixer bands |
| | Dominant colours | k-means in Lab (6 clusters, fixed seed, similar clusters merged) |
| Detail | Blur and sharpness | Edge width from the gradient ratio after re-blurring (Zhuo and Sim) at Canny edges |
| | Laplacian variance | Recorded for reference; depends heavily on content |
| | Noise | Immerkær's operator on the smoothest fifth of 16 px blocks, brightness and colour |
| | Texture, local detail | Shares of smooth and textured blocks; gradient mean on a 6×4 grid |
| | Haze cue | Mean dark channel (He et al.) |

Sharpness and noise depend on resolution, so they are always measured with the long edge at 2048
(smaller photos are not enlarged). Values from photos of very different sizes are therefore
comparable only above that size.

### Characteristics and issues

*Characteristics* describe a look and are not faults: low light, flat light, high contrast,
possibly backlit, warm, cool, monochrome, muted, vivid. *Issues* are things that may be unintended:
clipped highlights, shadows or colour channels, possibly too dark or bright, narrow tonal range,
colour cast, soft detail, noise, haze. Confidence is shown as Likely (≥ 70%), Possible (≥ 45%) or
Uncertain.

Deliberate restraint:

- A dark photo is called possibly underexposed only if nothing in it is bright either.
- A warm photo is not assumed to be wrongly balanced. A cast needs the light estimates to agree and
  never rates above 70%.
- Backlighting is inferred from position alone and never rates above 60%; haze never above 50%.
- No scene or subject recognition. Nothing claims to know what is in the picture.

## Recommendations

```
ImageProfile (intent) ─┐
current EditState ─────┼─► AdaptiveRecommender ─► Plans (one per look) ─► Selection ─► EditState
ProxyRenderer ◄────────┘        try · measure · score · refine
```

| Piece | Where | Role |
|---|---|---|
| `AdaptiveRecommender` | `core/model/recommend` | Candidate generation and the search for corrections |
| `Looks` | `core/model/recommend/Looks.kt` | The looks beyond the corrections |
| `Scorer`, `Criterion`, `Style` | `core/model/recommend/Scoring.kt` | Modular penalties and their targets |
| `Statistics`, `DetailRegions` | `core/model/recommend/RenderStats.kt` | Measures rendered candidates; pure Kotlin |
| `Composer`, `SmartSession` | `core/model/recommend/Recommendation.kt` | Applying, intensity, reset, respecting manual edits |
| `ProxyRenderer` | `core/render` | Reduced-size candidate renders through `EditRenderer` |
| `SuggestionStore` | `core/data` | `suggestions.json` beside the original |
| `SmartController`, `SmartPanel` | `app/editor` | State and UI |

### Algorithm

1. **Intent** is fixed from the profile: deliberate low key (dark but with bright points, or not
   flagged as underexposed), high key, monochrome, cast confidence, noise.
2. **Render the starting edit:** the whole frame at 384 px, plus the smoothest and busiest squares
   at preview resolution (up to 256 px), where noise and edges are still visible. Vignette and
   grain are left out of trials so they are not read as faults.
3. **For each kind, in order** (noise also gets an early turn when the analysis flags it; exposure, white balance, tint, highlights, shadows, black and white
   points, midtones, contrast, vibrance, saturation, per-colour mix, clarity, noise, sharpening):
   skip it if its own problem is absent; search the control on top of what has been accepted so
   far, sampling its range and then closing in on the best value in ever smaller steps. Each
   colour band in the mix gets its own amount.
4. **Accept** only if the kind's own problem shrinks enough (15% of it, never asking more than a
   fixed amount) and the total score improves. Otherwise nothing is suggested.
5. **Back off:** if all accepted items together cause harm, all are reduced to 80%, up to twice.
6. **Build the looks** on top of the corrected photo (below). A look that barely differs from an
   earlier one is dropped. Renders are cached by edit.

Order handles interactions: each step is measured with the earlier corrections already applied, and
no two kinds write the same control.

### Scoring

Cost = goals + guards + restraint; lower is better.

- **Goals** (distance from a comfortable range): middle brightness, white and black points,
  near-white and near-black area, tonal spread, colour cast, colourfulness, oversaturation,
  per-hue bands, local contrast, noise, edge crispness. Weights and formulas are in `Scorer`.
- **Guards** (harm compared with the start): new highlight, shadow and channel clipping, new
  saturation, amplified noise, lost edge detail, harsh contrast, colour shift without a cast.
- **Restraint:** a price on how far controls and brightness move.
- **Intent bends targets:** brightness is nudged at most part of the way; night, moody and very
  dark, richly coloured scenes are not lifted; monochrome gets no colour changes; white balance and
  tint need at least 40% cast confidence, are skipped when foliage or magenta subjects fill much of
  the frame, and remove a share that follows the confidence. Only photos whose edges measure soft
  are sharpened, so sharpening is rarely suggested.
  Each control has a maximum.

These are technical proxies, not a measure of beauty. All targets and weights are engineering
judgements, not fitted to opinions.

### Looks

**Suggested** is the corrections above and nothing else. The other looks start from it, each with
its own intent, and appear only where the photo has room. Controls with a target are turned on
trial renders until the picture reaches it, or until clipping or oversaturation would rise.

| Look | Offered when | Main moves |
|---|---|---|
| Bright | Not already bright, not deliberately dark | Midtones and shadows up toward targets, lifted blacks, softer contrast |
| Dramatic | Not already very dark | Darker midtones, wider tonal spread, clarity, shaded edges |
| Vivid | Not grey or already strong in color | Chroma up by a share of its own; the main and accent colors of the palette |
| Warm | Not already warm | Temperature until the picture is clearly warmer |
| Cool | Not already cold | Temperature the other way, quieter color, deeper blues |
| Matte | Enough tonal range to spare | Fade, softer contrast and texture, quieter color |
| Crisp | Little noise | Local contrast toward a target, sharpening, open shadows |

The targets come from the photo's own measurements; how far each look leans is a design judgement.

### Applying

Suggestions store changes relative to the edit they were evaluated on (the base), so switching,
re-applying or changing intensity never stacks. A control the user has since moved by hand is never
overwritten (three-way merge). Undo and redo restore the matching switches. **Re-evaluate** starts
again from the current edit. **Raise `AdaptiveRecommender.VERSION` when candidates, scores or
wording change.**

### Validation

`RecommendationTest` runs analysis, search and the real shaders on synthetic photos with known
faults: under-exposed, flat, tinted, noisy, already good, monochrome, and already corrected. Put
photos in that test app's `files/eval` folder and its `report` test writes what was suggested and a
picture of every look. `RecommendTest` covers applying, intensity, reset, manual edits and saving.

## Colour grading

```
ImageProfile ─┐
corrected, ungraded render ─► PhotoTraits ─► GradeAdapter ─► Adaptation ─┐
GradeCatalog / presets ──────────────────────────────────► GradeStyle ───┴─► Grade in EditState
                                                  resolve ─► GradeLut (33³) ─► EditRenderer
```

| Piece | Where | Role |
|---|---|---|
| `GradeStyle`, `Grade` | `core/model/grade` | A look as editable, serialisable data; the grade stored with an edit |
| `GradeCatalog` | `core/model/grade` | The 20 built-in styles |
| `GradeAdapter`, `PhotoTraits` | `core/model/grade/Adaptation.kt` | What matters about a photo, and how it bends a style |
| `GradeLut` | `core/model/grade` | All per-pixel grade maths, generated into a lookup table |
| `GradeDesigner` | `core/model/grade` | Computes the suggested grades from the photo |
| `GradeAdvisor` | `core/model/grade` | Judges what a grade does to the rendered picture |
| `PresetStore` | `core/data` | `presets.json` in app storage |
| `GradeController`, `GradePanel`, `ColorWheel` | `app/editor` | State and UI |

**Styles.** Natural, Editorial, Cinematic, Teal & Orange, Moody, Earthy, Golden Hour, Warm, Cool,
Film, Vintage, Faded Film, Matte, Muted, Pastel, Soft Portrait, Vibrant, High Contrast, Monochrome,
Dramatic Mono. No commercial or bundled LUTs: each table is generated from the style's numbers.

**Table stages:** colour balance → selective HSL → black-and-white mix → tone and channel curves →
saturation (overall, by tone, vibrance) → shadow, midtone and highlight wheels → black point →
highlight roll-off → skin protection.

**Adaptation.** Measured on the corrected, ungraded photo and stored with the grade, so preview,
export and reopening give the same result.

| The photo | The style |
|---|---|
| Is already warm (or cool) | Shifts further that way are reduced, by up to 75% |
| Is dark | Keeps more of its shadows: less crush, lift and vignette; lower overall strength |
| Has bright highlights | Gets a softer shoulder and less brightening |
| Is contrasty (or flat) | Gets a gentler (or slightly stronger) curve |
| Has strong colour (or muted) | Saturation boosts are cut (or cuts are eased) |
| Is already full of a wheel's hue | That tint is reduced |
| Has skin-like colours | Those hues are held while tone still applies |
| Is noisy | Gets less grain |
| Is mostly blue | A black-and-white red filter is eased toward neutral |

"Fit to this photo" turns adaptation off. If corrections or framing change later, the panel offers
to refit; it never changes a chosen grade by itself.

**Suggestions** are not picked from the catalogue. `GradeDesigner` reads the corrected photo
(luminance percentiles, the tint of its shadows and lights, its leading hue, colour bands, how much
each channel varies, where the light falls) and computes a grade for each approach that applies:

| Approach | Offered when | Computed from the photo |
|---|---|---|
| Clean & Clear | Always | Curve from the percentiles; color cast mostly removed; vibrance by how muted it is |
| Two-color split | There is color to work with | Leading hue against its opposite; band hue shifts by distance |
| Color Pop | Color is not already strong | Bands that are present, by how much room chroma has |
| Golden Glow | Not already warm, flat or mostly foliage | Amber by how far the light is from warm |
| Blue Hour | Not already cold | Cold push by the warmth it has to overturn |
| Deep & Moody | Not already very dark | Midtones pulled down, tints from the highlights, vignette from center light |
| Light & Airy | Not flat or already bright | Midtones and blacks lifted by the headroom |
| Faded Film | Not flat | Tinted from the palette's second color; muted by the chroma present |
| Color accent | A second color exists | That palette color kept, the rest drained |
| Black & White | Always | Channel mix from where the photo varies most; curve from its range |

Each design is rendered, eased while it damages the picture, strengthened if it barely shows, and
dropped if it repeats another. The approaches and how far each leans are design judgements.

**Performance.** The table is rebuilt only when the style changes; intensity is a shader uniform.
It is stored as a 2D strip and interpolated in the shader, because a 3D float texture read back as
zero on the emulator's GPU. Thumbnails render at 240 px from a reduced proxy.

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

`core/model/Engines.kt` defines `ImageAnalyzer` (implemented by `OpenCvImageAnalyzer`) and
`RecommendationEngine` (implemented by `AdaptiveRecommender`).

A new kind of suggestion needs: a `RecommendationKind` entry (its position is its turn in the
search), a `Goal` with a `Criterion`, candidates and a limit in `AdaptiveRecommender`, wording, and
a test in `RecommendationTest`.

A new grading style needs: a `GradeStyle` in `GradeCatalog`; a new suggested approach needs a
`DesignKind` and its function in `GradeDesigner`.
A new style control needs: a field in `GradeStyle` (default neutral), its maths in `GradeLut`, any
adaptation in `GradeAdapter`, a slider in `GradePanel`, and a test in `GradeTest`.

A new measurement needs: a field in `ImageProfile.kt`, its computation in `core/analysis`, a test on
a synthetic image, and a higher `ImageProfile.VERSION`.

A new creative style needs: a `CreativeStyle` entry in `core/model` (with its group and text
fields), its drawing in `CreativeCompositor`, and `CreativeRenderTest` covers it from the enum.

A new adjustment needs: an `Adjustment` entry, a uniform in `EditRenderer`, its maths in
`Shaders`, and a test in `RenderTest`. The UI control appears from the enum.

## Dependencies and licences

| Component | Licence | Shipped |
|---|---|---|
| AndroidX (Core, Activity, Lifecycle, Navigation, Compose, Room, DataStore, ExifInterface) | Apache 2.0 | yes |
| Kotlin stdlib, kotlinx coroutines and serialization | Apache 2.0 | yes |
| Okio, Guava ListenableFuture, JetBrains annotations, JSpecify | Apache 2.0 | yes |
| Protocol Buffers (inside DataStore) | BSD 3-Clause | yes |
| OpenCV 4.14.0 (`org.opencv:opencv`), with FlatBuffers, ADE, oneTBB, cpufeatures, KleidiCV | Apache 2.0 | yes |
| Inside OpenCV: libjpeg-turbo, libpng, libtiff, libwebp, OpenJPEG, OpenEXR, Protocol Buffers, ITT API, Carotene | BSD, IJG, libpng, libtiff licences | yes |
| Intel IPP, inside the x86_64 OpenCV library only | Intel Simplified Software License | emulator APK only |
| LLVM C++ runtime (`libc++_shared`) | Apache 2.0 with LLVM exceptions | yes |
| JUnit 4 | EPL 1.0 | tests only |
| AndroidX Test | Apache 2.0 | tests only |

All are free and allow commercial use and redistribution. Intel IPP is the one component that is not
open source: it is redistributable in binary form only, without modification or reverse engineering,
and the ARM APKs for phones do not contain it. the required texts ship in
`app/src/main/assets/licenses.txt`. Icons are original vectors in this repository. There are no
bundled fonts, images or LUTs.

## Known limitations

- Creative effects use the phone's own fonts, so lettering can differ a little between devices.
- A full-resolution export with a creative effect needs a second bitmap of the same size.
- Grading looks were checked on an emulator against twelve landscape and abstract stock images. No
  camera photos and no portraits, so skin handling is tested only numerically.
- Skin is recognised by colour alone, so warm sand, wood or sunset sky can be treated as skin.
- A grade is fitted to the whole frame; it cannot treat a subject and its background differently.
- Grain is faint or absent in small thumbnails and is best judged in an export.
- Presets can be saved and deleted, not renamed or shared.
- Analysis thresholds are engineering judgements, checked on synthetic images and a handful of
  sample photos. They have not been calibrated against camera photos or people's opinions.
- Analysis describes the original, not the edited result.
- Statistics cannot tell intent: a sunset can read as a cast, smooth subjects as soft, fine texture
  as noise, a pale scene as hazy, and a dark object against a pale wall as backlight.
- Suggestions judge numbers, not beauty. Expect some that are unwanted: a deliberately faded or
  tinted grade can be "corrected", and local contrast can leave a faint halo around a subject
  against a bright sky.
- Suggestions were tuned on synthetic images and a few dozen public sample photos, several with
  faults added on purpose. They have not been checked against camera photos or people's choices,
  and skin tones in particular need that.
- There is no subject recognition: foliage is inferred from hue shares, and a cast over mostly
  green scenes is left alone even if real.
- Finding suggestions renders a few hundred trials. It took up to about two minutes on the
  emulator; time on phones is unmeasured.
- Suggestions are evaluated on the current crop. After a large change, use **Re-evaluate**.
- Noise is hard to measure when a photo has no smooth area. Heavy JPEG compression or phone
  denoising can hide noise or soften detail.
- Motion blur and missed focus are not told apart.
- A few sharp regions are enough to call a photo sharp, so a missed subject with a crisp
  background is not flagged.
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
| V1 | Core photo editor |
| V2 | Image analysis engine |
| V3 | Intelligent recommendations and automatic enhancement |
| **V4** | Professional adaptive colour grading (this) |
| V5 | On-device semantic image understanding and selective editing |
| V6 | Personalised photographic intelligence |
