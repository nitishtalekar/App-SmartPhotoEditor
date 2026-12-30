package com.smartphotoeditor.model.grade

import com.smartphotoeditor.model.CurvePoint
import com.smartphotoeditor.model.HslBand
import com.smartphotoeditor.model.HslShift
import com.smartphotoeditor.model.ToneCurve

/*
 * The built-in looks. Hues are HSL degrees (orange 30, yellow 55, teal 190, blue 220).
 * Split tones pair near-complements where separation is wanted and analogous hues where
 * harmony is wanted. All values are design judgements.
 */

private fun curve(vararg points: Pair<Float, Float>) = ToneCurve(points.map { CurvePoint(it.first, it.second) })

private fun hsl(vararg bands: Pair<HslBand, HslShift>) = bands.toMap()

private fun shift(hue: Float = 0f, saturation: Float = 0f, luminance: Float = 0f) = HslShift(hue, saturation, luminance)

object GradeCatalog {

    private val gentleS = curve(0f to 0f, 0.25f to 0.22f, 0.5f to 0.5f, 0.75f to 0.78f, 1f to 1f)
    private val strongS = curve(0f to 0f, 0.25f to 0.16f, 0.5f to 0.5f, 0.75f to 0.84f, 1f to 1f)

    val styles: List<GradeStyle> = listOf(
        GradeStyle(
            id = "natural", name = "Natural", family = "clean",
            description = "A little depth and color, close to how it looked",
            curve = curve(0f to 0f, 0.25f to 0.235f, 0.5f to 0.505f, 0.75f to 0.77f, 1f to 1f),
            highlights = Wheel(40f, 8f), shadows = Wheel(220f, 6f),
            vibrance = 14f, rolloff = 20f,
        ),
        GradeStyle(
            id = "editorial", name = "Editorial", family = "clean",
            description = "Crisp, restrained color with open whites",
            curve = curve(0f to 0f, 0.2f to 0.16f, 0.5f to 0.52f, 0.8f to 0.85f, 1f to 1f),
            shadows = Wheel(215f, 12f), highlights = Wheel(45f, 6f),
            saturation = -16f, rolloff = 15f,
            hsl = hsl(
                HslBand.ORANGE to shift(saturation = 6f, luminance = 10f),
                HslBand.YELLOW to shift(saturation = -30f),
                HslBand.GREEN to shift(saturation = -35f, luminance = -10f),
                HslBand.BLUE to shift(saturation = -10f, luminance = -12f),
            ),
        ),
        GradeStyle(
            id = "cinematic", name = "Cinematic", family = "cinema",
            description = "Cool deep shadows, warm highlights, soft shoulder",
            curve = curve(0f to 0f, 0.2f to 0.14f, 0.5f to 0.47f, 0.75f to 0.74f, 1f to 0.96f),
            shadows = Wheel(205f, 38f, -6f), midtones = Wheel(200f, 8f), highlights = Wheel(38f, 30f),
            saturation = -14f, blacks = 8f, rolloff = 50f, vignette = -18f, grain = 8f,
        ),
        GradeStyle(
            id = "teal_orange", name = "Teal & Orange", family = "cinema",
            description = "Complementary split that separates warm subjects",
            curve = gentleS,
            shadows = Wheel(188f, 52f), midtones = Wheel(188f, 6f), highlights = Wheel(30f, 40f),
            saturation = 4f, rolloff = 30f, vignette = -10f,
            hsl = hsl(
                HslBand.ORANGE to shift(saturation = 14f),
                HslBand.YELLOW to shift(hue = -35f),
                HslBand.GREEN to shift(hue = 60f, saturation = -35f),
                HslBand.BLUE to shift(hue = -45f, saturation = 8f, luminance = -12f),
                HslBand.PURPLE to shift(saturation = -30f),
            ),
        ),
        GradeStyle(
            id = "moody", name = "Moody", family = "dark",
            description = "Low, quiet light with muted color",
            curve = curve(0f to 0f, 0.25f to 0.17f, 0.5f to 0.41f, 0.75f to 0.66f, 1f to 0.93f),
            shadows = Wheel(215f, 24f), midtones = Wheel(180f, 8f), highlights = Wheel(42f, 16f),
            saturation = -28f, highlightSaturation = -15f, blacks = 6f, rolloff = 45f, vignette = -28f,
            hsl = hsl(
                HslBand.GREEN to shift(hue = 25f, saturation = -30f, luminance = -20f),
                HslBand.YELLOW to shift(saturation = -25f, luminance = -10f),
                HslBand.ORANGE to shift(saturation = 6f),
            ),
        ),
        GradeStyle(
            id = "earthy", name = "Earthy", family = "warm",
            description = "Olive greens, clay reds and soft amber",
            curve = curve(0f to 0f, 0.25f to 0.22f, 0.5f to 0.49f, 0.75f to 0.74f, 1f to 0.97f),
            shadows = Wheel(95f, 16f), midtones = Wheel(32f, 14f), highlights = Wheel(46f, 20f),
            saturation = -8f, blacks = 8f, rolloff = 35f,
            hsl = hsl(
                HslBand.RED to shift(hue = 20f, saturation = -8f, luminance = -8f),
                HslBand.YELLOW to shift(hue = -30f, saturation = -12f),
                HslBand.GREEN to shift(hue = -55f, saturation = -30f, luminance = -10f),
                HslBand.AQUA to shift(saturation = -45f),
                HslBand.BLUE to shift(hue = -25f, saturation = -35f),
            ),
        ),
        GradeStyle(
            id = "golden_hour", name = "Golden Hour", family = "warm",
            description = "Low-sun amber in the light, gentle shadows",
            curve = curve(0f to 0f, 0.25f to 0.255f, 0.5f to 0.535f, 0.75f to 0.79f, 1f to 0.99f),
            shadows = Wheel(18f, 16f), midtones = Wheel(36f, 26f, 6f), highlights = Wheel(44f, 46f),
            balance = 20f, warmth = 28f, vibrance = 14f, blacks = 5f, rolloff = 45f,
            hsl = hsl(
                HslBand.YELLOW to shift(hue = -20f, saturation = 10f),
                HslBand.GREEN to shift(hue = -35f, saturation = -10f),
                HslBand.BLUE to shift(saturation = -20f),
            ),
        ),
        GradeStyle(
            id = "warm", name = "Warm", family = "warm",
            description = "An even, friendly warmth without a split",
            curve = curve(0f to 0f, 0.5f to 0.515f, 1f to 1f),
            midtones = Wheel(30f, 12f), highlights = Wheel(38f, 14f),
            warmth = 42f, tint = 4f, vibrance = 8f, rolloff = 25f,
        ),
        GradeStyle(
            id = "cool", name = "Cool", family = "cool",
            description = "Clear blue air with neutral whites",
            curve = gentleS,
            shadows = Wheel(222f, 26f), midtones = Wheel(208f, 12f), highlights = Wheel(195f, 10f),
            warmth = -36f, saturation = -8f, rolloff = 20f,
            hsl = hsl(
                HslBand.ORANGE to shift(saturation = -6f),
                HslBand.YELLOW to shift(saturation = -30f),
                HslBand.AQUA to shift(saturation = 12f),
            ),
        ),
        GradeStyle(
            id = "film", name = "Film", family = "film",
            description = "Color negative: soft toe, green-blue shadows, creamy highlights",
            curve = curve(0f to 0.025f, 0.2f to 0.18f, 0.5f to 0.51f, 0.8f to 0.82f, 1f to 0.965f),
            red = curve(0f to 0f, 0.5f to 0.51f, 1f to 1f),
            blue = curve(0f to 0.03f, 0.5f to 0.495f, 1f to 0.94f),
            shadows = Wheel(160f, 18f), highlights = Wheel(48f, 22f),
            saturation = -6f, vibrance = 8f, highlightSaturation = -20f, rolloff = 55f, grain = 28f,
            hsl = hsl(
                HslBand.RED to shift(hue = 10f, saturation = 8f),
                HslBand.GREEN to shift(hue = 30f, saturation = -18f),
                HslBand.BLUE to shift(hue = -20f, saturation = -10f),
            ),
        ),
        GradeStyle(
            id = "vintage", name = "Vintage", family = "film",
            description = "Aged print: yellowed whites, dusty blues, lifted blacks",
            curve = curve(0f to 0f, 0.3f to 0.31f, 0.7f to 0.71f, 1f to 1f),
            red = curve(0f to 0.05f, 0.5f to 0.53f, 1f to 0.98f),
            green = curve(0f to 0.025f, 0.5f to 0.5f, 1f to 0.955f),
            blue = curve(0f to 0.11f, 0.5f to 0.47f, 1f to 0.84f),
            saturation = -26f, blacks = 18f, rolloff = 35f, grain = 32f, vignette = -22f,
            hsl = hsl(
                HslBand.RED to shift(hue = 15f, saturation = -5f),
                HslBand.BLUE to shift(hue = -35f, saturation = -20f),
                HslBand.GREEN to shift(hue = -25f, saturation = -20f),
            ),
        ),
        GradeStyle(
            id = "faded_film", name = "Faded Film", family = "faded",
            description = "Washed, sun-bleached color with a cool cast in the dark",
            curve = curve(0f to 0f, 0.25f to 0.27f, 0.5f to 0.52f, 0.75f to 0.75f, 1f to 0.93f),
            shadows = Wheel(198f, 30f, 8f), highlights = Wheel(30f, 16f),
            saturation = -30f, shadowSaturation = -20f, blacks = 48f, rolloff = 40f, grain = 36f,
            hsl = hsl(HslBand.YELLOW to shift(saturation = -15f), HslBand.RED to shift(saturation = 8f)),
        ),
        GradeStyle(
            id = "matte", name = "Matte", family = "faded",
            description = "Flat, velvety blacks and even color",
            curve = curve(0f to 0f, 0.2f to 0.215f, 0.5f to 0.5f, 0.8f to 0.79f, 1f to 0.95f),
            shadows = Wheel(250f, 8f),
            saturation = -10f, blacks = 38f, rolloff = 30f,
        ),
        GradeStyle(
            id = "muted", name = "Muted", family = "quiet",
            description = "Color held back so shape and light lead",
            curve = curve(0f to 0f, 0.25f to 0.24f, 0.5f to 0.5f, 0.75f to 0.76f, 1f to 0.98f),
            midtones = Wheel(40f, 6f),
            saturation = -42f, shadowSaturation = -15f, blacks = 5f, rolloff = 25f,
            hsl = hsl(HslBand.ORANGE to shift(saturation = 18f), HslBand.RED to shift(saturation = 10f)),
        ),
        GradeStyle(
            id = "pastel", name = "Pastel", family = "soft",
            description = "Bright, airy and powdery",
            curve = curve(0f to 0f, 0.25f to 0.34f, 0.5f to 0.61f, 0.75f to 0.82f, 1f to 0.97f),
            shadows = Wheel(265f, 20f, 10f), midtones = Wheel(340f, 8f), highlights = Wheel(175f, 12f),
            saturation = -20f, vibrance = 12f, shadowSaturation = -10f, blacks = 30f, rolloff = 55f,
            hsl = hsl(
                HslBand.RED to shift(hue = -12f, luminance = 15f),
                HslBand.GREEN to shift(hue = 30f, saturation = -12f, luminance = 20f),
                HslBand.BLUE to shift(hue = -20f, luminance = 18f),
            ),
        ),
        GradeStyle(
            id = "soft_portrait", name = "Soft Portrait", family = "soft",
            description = "Gentle contrast and luminous, even warm tones",
            curve = curve(0f to 0.02f, 0.25f to 0.285f, 0.5f to 0.535f, 0.75f to 0.77f, 1f to 0.975f),
            shadows = Wheel(15f, 12f), highlights = Wheel(34f, 16f),
            saturation = -8f, vibrance = 8f, blacks = 10f, rolloff = 60f, vignette = -12f,
            hsl = hsl(
                HslBand.ORANGE to shift(saturation = -6f, luminance = 14f),
                HslBand.RED to shift(saturation = -10f, luminance = 6f),
                HslBand.GREEN to shift(saturation = -25f),
            ),
        ),
        GradeStyle(
            id = "vibrant", name = "Vibrant", family = "punchy",
            description = "Rich, separated color with snap",
            curve = gentleS,
            vibrance = 55f, saturation = 12f, blacks = -6f, rolloff = 20f,
            hsl = hsl(
                HslBand.BLUE to shift(saturation = 18f, luminance = -10f),
                HslBand.AQUA to shift(saturation = 14f),
                HslBand.GREEN to shift(saturation = 10f),
            ),
        ),
        GradeStyle(
            id = "high_contrast", name = "High Contrast", family = "punchy",
            description = "Hard light: dense blacks and bright whites",
            curve = strongS,
            saturation = -6f, blacks = -18f, rolloff = 15f, vignette = -10f,
        ),
        GradeStyle(
            id = "monochrome", name = "Monochrome", family = "mono",
            description = "Balanced black and white with a full gray scale",
            curve = gentleS,
            monochrome = true, mixer = Mixer(34f, 56f, 10f), rolloff = 30f, grain = 12f,
        ),
        GradeStyle(
            id = "dramatic_mono", name = "Dramatic Mono", family = "mono",
            description = "Red-filter black and white: dark skies, hard edges",
            curve = curve(0f to 0f, 0.25f to 0.13f, 0.5f to 0.47f, 0.75f to 0.85f, 1f to 1f),
            monochrome = true, mixer = Mixer(70f, 34f, -4f),
            shadows = Wheel(222f, 6f), blacks = -20f, rolloff = 25f, grain = 30f, vignette = -32f,
        ),
    )

    fun find(id: String): GradeStyle? = styles.find { it.id == id }
}
