package com.smartphotoeditor.model.grade

import com.smartphotoeditor.model.CurvePoint
import com.smartphotoeditor.model.HslBand
import com.smartphotoeditor.model.HslShift
import com.smartphotoeditor.model.ToneCurve
import com.smartphotoeditor.model.analysis.ImageProfile
import com.smartphotoeditor.model.recommend.Frame
import com.smartphotoeditor.model.recommend.Statistics
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sqrt

/** A grade computed for one photo, and why it came out the way it did. */
data class Design(val kind: DesignKind, val style: GradeStyle, val reason: String)

/** A way of approaching a photo. None has fixed values: every number comes from [PhotoReading]. */
enum class DesignKind { LIGHT, SEPARATION, VIVID, GOLDEN, COOL, DEEP, AIRY, FILM, ACCENT, MONO }

/** A design that has been rendered and held within safe limits. */
class FittedDesign(val design: Design, val grade: Grade, val frame: Frame)

/** A tint: its hue in degrees and how far from grey it is, 0..1. */
data class Tint(val hue: Float, val strength: Float)

/** What grades are computed from, measured on the corrected, ungraded picture. */
data class PhotoReading(
    val p05: Float,
    val p25: Float,
    val p50: Float,
    val p75: Float,
    val p95: Float,
    val chroma: Float,
    /** Lab b* of the estimated light: positive is warm. */
    val castB: Float,
    val highlights: Float,
    val deepShadow: Float,
    val shadowTint: Tint,
    val highlightTint: Tint,
    /** The hue carrying the most colour. */
    val keyHue: Float,
    /** Share of all colour that lies near [keyHue]. */
    val concentration: Float,
    /** Share of the picture that has visible colour. */
    val colored: Float,
    val bandFraction: List<Float>,
    val skin: Float,
    /** Luminance variation carried by red, green and blue. */
    val channelSpread: List<Float>,
    /** Positive when the middle of the frame is brighter than its surroundings. */
    val centerLight: Float,
    val monochrome: Boolean,
    val lowKey: Boolean,
    val noisy: Boolean,
    /** The strongest colour in the palette that is not the leading one, if the photo has one. */
    val accentHue: Float?,
) {
    val spread: Float get() = p95 - p05

    companion object {
        private const val SECTORS = 36

        private fun apart(a: Float, b: Float) = abs((a - b + 540f) % 360f - 180f)

        fun of(frame: Frame, profile: ImageProfile?): PhotoReading {
            val stats = Statistics.image(frame)
            val traits = PhotoTraits.of(frame, profile)
            val count = frame.argb.size
            val levels = FloatArray(count) { i ->
                val p = frame.argb[i]
                ColorMath.luma(((p shr 16) and 255) / 255f, ((p shr 8) and 255) / 255f, (p and 255) / 255f)
            }
            val sorted = levels.copyOf().also { it.sort() }
            fun percentile(share: Float) = sorted[((count - 1) * share).roundToInt()]
            val low = percentile(0.33f)
            val high = percentile(0.67f)

            val shadows = DoubleArray(3)
            val lights = DoubleArray(3)
            var shadowCount = 0
            var lightCount = 0
            val hues = FloatArray(SECTORS)
            var colored = 0
            val sum = DoubleArray(3)
            val squares = DoubleArray(3)
            val c = FloatArray(3)
            for (i in 0 until count) {
                val p = frame.argb[i]
                c[0] = ((p shr 16) and 255) / 255f
                c[1] = ((p shr 8) and 255) / 255f
                c[2] = (p and 255) / 255f
                val y = levels[i]
                for (k in 0..2) {
                    sum[k] += c[k].toDouble()
                    squares[k] += (c[k] * c[k]).toDouble()
                }
                if (y <= low) {
                    for (k in 0..2) shadows[k] += (c[k] - y).toDouble()
                    shadowCount++
                } else if (y >= high) {
                    for (k in 0..2) lights[k] += (c[k] - y).toDouble()
                    lightCount++
                }
                val colour = maxOf(c[0], c[1], c[2]) - minOf(c[0], c[1], c[2])
                if (colour > 0.08f) {
                    colored++
                    val sector = (ColorMath.hue(c[0], c[1], c[2]) / (360f / SECTORS)).toInt().coerceIn(0, SECTORS - 1)
                    hues[sector] += colour
                }
            }

            fun tint(total: DoubleArray, n: Int): Tint {
                if (n == 0) return Tint(0f, 0f)
                val d = FloatArray(3) { (total[it] / n).toFloat() }
                val strength = maxOf(d[0], d[1], d[2]) - minOf(d[0], d[1], d[2])
                return Tint(ColorMath.hue(0.5f + d[0], 0.5f + d[1], 0.5f + d[2]), strength)
            }

            // A peak is judged with its neighbours, so one narrow spike does not win.
            fun around(i: Int) = (-2..2).sumOf { hues[(i + it + SECTORS) % SECTORS].toDouble() }.toFloat()
            val peak = (0 until SECTORS).maxBy { around(it) }
            val total = hues.sum()
            // The exact hue is the weighted middle of what lies around the peak.
            val offset = if (total > 0f) {
                (-2..2).sumOf { it * hues[(peak + it + SECTORS) % SECTORS].toDouble() }.toFloat() / around(peak)
            } else 0f

            val keyHue = ((peak + 0.5f + offset) * 360f / SECTORS + 360f) % 360f
            // Prefer the palette the analysis reports; without it, the next peak of the hues.
            val fromPalette = profile?.measurements?.color?.palette.orEmpty().mapNotNull { swatch ->
                val r = (swatch.argb shr 16 and 255) / 255f
                val g = (swatch.argb shr 8 and 255) / 255f
                val b = (swatch.argb and 255) / 255f
                val colour = maxOf(r, g, b) - minOf(r, g, b)
                val hue = ColorMath.hue(r, g, b)
                if (colour < 0.12f || apart(hue, keyHue) < 50f) null else hue to colour * sqrt(swatch.fraction)
            }.maxByOrNull { it.second }?.first
            val second = (0 until SECTORS).filter { apart((it + 0.5f) * 360f / SECTORS, keyHue) >= 60f }
                .maxByOrNull { around(it) }
                ?.takeIf { total > 0f && around(it) / total > 0.08f }
                ?.let { (it + 0.5f) * 360f / SECTORS }

            return PhotoReading(
                accentHue = fromPalette ?: second,
                p05 = percentile(0.05f),
                p25 = percentile(0.25f),
                p50 = percentile(0.5f),
                p75 = percentile(0.75f),
                p95 = percentile(0.95f),
                chroma = stats.chroma,
                castB = stats.castB,
                highlights = stats.nearWhite + stats.clippedHigh,
                deepShadow = stats.deepShadow + stats.clippedLow,
                shadowTint = tint(shadows, shadowCount),
                highlightTint = tint(lights, lightCount),
                keyHue = keyHue,
                concentration = if (total > 0f) around(peak) / total else 0f,
                colored = colored.toFloat() / count,
                bandFraction = stats.bandFraction,
                skin = traits.skin,
                channelSpread = List(3) {
                    val mean = sum[it] / count
                    sqrt((squares[it] / count - mean * mean).coerceAtLeast(0.0)).toFloat()
                },
                centerLight = profile?.measurements?.lighting?.let { it.centerMedian - it.surroundMedian } ?: 0f,
                monochrome = traits.monochrome,
                lowKey = traits.lowKey,
                noisy = traits.noisy,
            )
        }
    }
}

/**
 * Computes grades for one photo: the tone curve from its own histogram, tint hues from its own
 * colours, and amounts from how much colour and contrast it already has.
 */
object GradeDesigner {

    /** Change to the picture, in 8-bit levels, below which a grade is not worth offering. */
    private const val MIN_CHANGE = 4f
    private const val MIN_SLOPE = 0.6f
    private const val MAX_SLOPE = 1.9f
    private const val MIN_DIFFERENCE = 7f
    private const val MAX_HARM = 0.2f

    fun design(reading: PhotoReading): List<Design> = listOfNotNull(
        light(reading), separation(reading), vivid(reading), golden(reading), cool(reading),
        deep(reading), airy(reading), film(reading), accent(reading), mono(reading),
    )

    /** The adaptation a designed grade carries: it already fits, so only skin is still protected. */
    fun adaptation(reading: PhotoReading) =
        // Sand and wood read as skin too, so much of it is not taken at its word.
        Adaptation(skinProtection = if (reading.skin in 0.02f..0.35f) 0.75f else 0.3f)

    /**
     * Renders each design and corrects it from the result: eased while it damages the picture,
     * strengthened when it barely shows, and dropped when it repeats another.
     */
    suspend fun fit(
        base: Frame,
        designs: List<Design>,
        adaptation: Adaptation,
        render: suspend (Grade) -> Frame,
        onFitted: suspend (FittedDesign) -> Unit = {},
    ): List<FittedDesign> {
        val kept = mutableListOf<FittedDesign>()
        for (design in designs) {
            var style = design.style
            var frame = render(Grade(style, adaptation))
            if (GradeAdvisor.difference(base, frame) < MIN_CHANGE * 2) {
                style = scaled(style, 1.35f)
                frame = render(Grade(style, adaptation))
            }
            var tries = 0
            while (GradeAdvisor.harm(base, frame) > MAX_HARM && tries++ < 3) {
                style = scaled(style, 0.75f)
                frame = render(Grade(style, adaptation))
            }
            if (GradeAdvisor.difference(base, frame) < MIN_CHANGE) continue
            if (kept.any { GradeAdvisor.difference(it.frame, frame) < MIN_DIFFERENCE }) continue
            val named = style.copy(id = identify(design.kind, style))
            val fitted = FittedDesign(design.copy(style = named), Grade(named, adaptation), frame)
            kept += fitted
            onFitted(fitted)
        }
        return kept
    }

    /** The values are part of the id, so a re-measured photo gives a grade that can be told apart. */
    private fun identify(kind: DesignKind, style: GradeStyle) =
        prefix(kind) + Integer.toHexString(style.copy(id = "").toString().hashCode())

    fun prefix(kind: DesignKind) = "smart-${kind.name.lowercase()}-"

    /** The kind that produced the style with [id], or null for catalogue looks and presets. */
    fun kindOf(id: String): DesignKind? = DesignKind.entries.find { id.startsWith(prefix(it)) }

    /** [style] with every departure from neutral multiplied by [factor]. */
    fun scaled(style: GradeStyle, factor: Float): GradeStyle {
        fun amount(value: Float, low: Float = -100f) = whole(value * factor).coerceIn(low, 100f)
        fun wheel(w: Wheel) = w.copy(amount = amount(w.amount, 0f), luminance = amount(w.luminance))
        return style.copy(
            curve = ToneCurve(style.curve.points.map { CurvePoint(it.x, fine(it.x + (it.y - it.x) * factor)) }),
            shadows = wheel(style.shadows),
            midtones = wheel(style.midtones),
            highlights = wheel(style.highlights),
            warmth = amount(style.warmth),
            saturation = amount(style.saturation),
            vibrance = amount(style.vibrance),
            hsl = style.hsl.mapValues { (_, s) -> HslShift(amount(s.hue), amount(s.saturation), amount(s.luminance)) },
            blacks = amount(style.blacks),
            vignette = amount(style.vignette),
        )
    }

    // Each approach follows. The constants are design judgements about how far to lean; what they
    // lean from, and toward which colours, is the photo's own.

    /** A clean print: full tonal range, the light's tint mostly taken out, colour restored. */
    private fun light(r: PhotoReading): Design {
        val black = (r.p05 * 0.45f).coerceIn(0.01f, 0.06f)
        val white = r.p95 + (0.96f - r.p95) * 0.75f
        val middle = if (r.lowKey) r.p50 else r.p50 + (0.48f - r.p50) * 0.45f
        val snap = ((0.72f - r.spread) * 0.16f).coerceIn(0.015f, 0.07f)
        val curve = curve(r.p05 to black, r.p25 to r.p25 - snap, r.p50 to middle, r.p75 to r.p75 + snap, r.p95 to white)
        val style = style(DesignKind.LIGHT, "Clean & Clear", r).copy(
            curve = curve,
            warmth = if (r.monochrome) 0f else whole((-r.castB * 1.4f).coerceIn(-22f, 18f)),
            vibrance = if (r.monochrome) 0f else whole(((30f - r.chroma) * 1.5f).coerceIn(6f, 34f)),
        )
        val reason = when {
            r.spread < 0.55f -> "Opens up a tonal range that only uses ${percent(r.spread)} of black to white"
            abs(r.castB) > 7f -> "Takes most of the ${if (r.castB > 0) "warm" else "cool"} tint out for true color"
            else -> "A crisp, neutral finish built on this photo's own tones"
        }
        return Design(DesignKind.LIGHT, style.named(reason), reason)
    }

    /** Sets the photo's main colour hard against its opposite. */
    private fun separation(r: PhotoReading): Design? {
        if (r.monochrome || r.chroma < 7f || r.colored < 0.08f) return null
        val opposite = (r.keyHue + 180f) % 360f
        val warm = if (warmth(r.keyHue) >= warmth(opposite)) r.keyHue else opposite
        val across = if (warm == r.keyHue) opposite else r.keyHue
        // Violet in a sky or in shade reads as a fault, so the cool side stops at blue.
        val cool = if (across in 240f..345f) 218f else across
        val room = (1f - (r.chroma - 12f) / 60f).coerceIn(0.55f, 1f)
        val hsl = bands(r) { band, share ->
            val toWarm = turn(band.centerHue, warm)
            val toCool = turn(band.centerHue, cool)
            val pull = if (abs(toWarm) <= abs(toCool)) toWarm else toCool
            if (abs(pull) > 75f) HslShift(saturation = whole(-(20f + share * 70f).coerceAtMost(50f)))
            else HslShift(
                hue = hueValue(pull * 0.6f),
                saturation = whole(18f * room),
                luminance = if (pull == toCool) -18f else 6f,
            )
        }
        val name = "${hueName(warm)} & ${hueName(cool)}"
        val style = style(DesignKind.SEPARATION, name, r).copy(
            curve = sCurve(r, 0.06f),
            shadows = Wheel(whole(cool), whole(72f * room)),
            midtones = Wheel(whole(cool), whole(14f * room)),
            highlights = Wheel(whole(warm), whole(55f * room)),
            hsl = hsl,
        )
        val reason = "Sets the ${hueName(r.keyHue).lowercase()} that leads this photo " +
            "against ${hueName(if (warm == r.keyHue) cool else warm).lowercase()}"
        return Design(DesignKind.SEPARATION, style.named(reason), reason)
    }

    /** Every colour that is present, turned up as far as it has room to go. */
    private fun vivid(r: PhotoReading): Design? {
        if (r.monochrome || r.colored < 0.05f || r.chroma > 40f) return null
        val room = ((44f - r.chroma) / 30f).coerceIn(0.35f, 1f)
        val hsl = bands(r) { band, share ->
            val skin = r.skin in 0.02f..0.35f && (band == HslBand.ORANGE || band == HslBand.RED)
            if (share < 0.05f || skin) HslShift()
            else HslShift(
                saturation = whole(28f * room),
                luminance = if (band == HslBand.BLUE || band == HslBand.AQUA) -14f else 4f,
            )
        }
        val style = style(DesignKind.VIVID, "Color Pop", r).copy(
            curve = sCurve(r, 0.055f),
            vibrance = whole(70f * room),
            saturation = whole(14f * room),
            hsl = hsl,
        )
        val strongest = HslBand.entries.maxBy { r.bandFraction[it.ordinal] }.label.lowercase()
        val reason = "Drives up the color that is there, led by the ${strongest}s"
        return Design(DesignKind.VIVID, style.named(reason), reason)
    }

    /** Late sun: amber light and golden greens, by as much as the photo is not already warm. */
    private fun golden(r: PhotoReading): Design? {
        // Amber over foliage that fills the frame only turns it to mustard.
        val leafy = bandShare(r, HslBand.GREEN) > 0.45f
        if (r.monochrome || r.castB > 16f || r.spread < 0.55f || leafy) return null
        val push = ((18f - r.castB) / 22f).coerceIn(0.35f, 1f)
        val hsl = bands(r) { band, _ ->
            when (band) {
                HslBand.GREEN -> HslShift(hue = hueValue(-24f), saturation = -10f)
                HslBand.YELLOW -> HslShift(hue = hueValue(-14f), saturation = 18f)
                HslBand.BLUE, HslBand.AQUA -> HslShift(saturation = -28f)
                else -> HslShift()
            }
        }
        val style = style(DesignKind.GOLDEN, "Golden Glow", r).copy(
            curve = curve(r.p05 to r.p05 + 0.025f, r.p50 to r.p50 + 0.045f, r.p95 to r.p95 - 0.01f),
            warmth = whole(55f * push),
            shadows = Wheel(22f, whole(30f * push)),
            midtones = Wheel(36f, whole(34f * push)),
            highlights = Wheel(46f, whole(60f * push)),
            vibrance = 14f,
            rolloff = 50f,
            hsl = hsl,
        )
        val reason = if (r.castB < 0f) "Turns the cool light here into low amber sun"
        else "Adds low-sun amber to light that is only mildly warm"
        return Design(DesignKind.GOLDEN, style.named(reason), reason)
    }

    /** The other way: blue air and quiet warm colours. */
    private fun cool(r: PhotoReading): Design? {
        if (r.monochrome || r.castB < -12f) return null
        val push = ((r.castB + 16f) / 24f).coerceIn(0.5f, 1f)
        val hsl = bands(r) { band, _ ->
            when (band) {
                HslBand.YELLOW -> HslShift(saturation = -35f)
                HslBand.GREEN -> HslShift(hue = hueValue(24f), saturation = -25f)
                HslBand.BLUE, HslBand.AQUA -> HslShift(saturation = 16f, luminance = -10f)
                else -> HslShift()
            }
        }
        val style = style(DesignKind.COOL, "Blue Hour", r).copy(
            curve = sCurve(r, 0.04f),
            warmth = whole(-58f * push),
            shadows = Wheel(222f, whole(58f * push)),
            midtones = Wheel(212f, whole(26f * push)),
            highlights = Wheel(190f, whole(18f * push)),
            saturation = -16f,
            hsl = hsl,
        )
        val reason = if (r.castB > 6f) "Flips the warm light here to a cold evening"
        else "Deepens the cool side into a cold evening"
        return Design(DesignKind.COOL, style.named(reason), reason)
    }

    private fun bandShare(r: PhotoReading, band: HslBand) = r.bandFraction[band.ordinal]

    /** Low and heavy: dark midtones, held color, a lit centre. */
    private fun deep(r: PhotoReading): Design? {
        if (r.p50 < 0.16f) return null
        val room = (1f - r.deepShadow).coerceIn(0.35f, 1f)
        val lit = if (r.highlightTint.strength > 0.02f) r.highlightTint.hue else if (r.castB >= 0f) 40f else 195f
        val tint = if (r.monochrome) 0f else 1f
        val style = style(DesignKind.DEEP, "Deep & Moody", r).copy(
            curve = curve(
                r.p25 to r.p25 - 0.11f * room, r.p50 to r.p50 - 0.12f * room, r.p75 to r.p75 - 0.06f,
                r.p95 to r.p95 - 0.01f,
            ),
            shadows = Wheel(whole((lit + 180f) % 360f), 30f * tint),
            highlights = Wheel(whole(lit), 20f * tint),
            saturation = if (r.monochrome) 0f else whole(-(r.chroma * 0.9f).coerceIn(14f, 34f)),
            vignette = whole(-(30f + r.centerLight * 40f).coerceIn(20f, 45f)),
        )
        val reason = "Pulls the ${percent(r.p50)} midtones down and lets the light areas carry the picture"
        return Design(DesignKind.DEEP, style.named(reason), reason)
    }

    /** High and soft: lifted shadows, open middle, powdery colour. */
    private fun airy(r: PhotoReading): Design? {
        if (r.p50 > 0.72f || r.spread < 0.55f) return null
        val room = (1f - r.highlights * 2f).coerceIn(0.35f, 1f)
        val tint = if (r.monochrome) 0f else 1f
        val style = style(DesignKind.AIRY, "Light & Airy", r).copy(
            curve = curve(
                r.p05 to r.p05 + 0.11f, r.p25 to r.p25 + 0.14f * room, r.p50 to r.p50 + 0.13f * room,
                r.p95 to r.p95 + 0.01f,
            ),
            shadows = Wheel(if (r.castB >= 0f) 255f else 25f, 18f * tint),
            highlights = Wheel(if (r.castB >= 0f) 40f else 190f, 14f * tint),
            saturation = if (r.monochrome) 0f else -18f,
            blacks = whole((42f - r.p05 * 160f).coerceIn(10f, 40f)),
            rolloff = 55f,
        )
        val reason = "Lifts the ${percent(r.p50)} midtones and softens the darkest tones"
        return Design(DesignKind.AIRY, style.named(reason), reason)
    }

    /** A faded print, tinted from the photo's second colour. */
    private fun film(r: PhotoReading): Design? {
        if (r.spread < 0.55f) return null
        val tint = if (r.monochrome) 0f else 1f
        val shade = r.accentHue?.takeIf { warmth(it) < 0.5f } ?: 165f
        val style = style(DesignKind.FILM, "Faded Film", r).copy(
            curve = curve(r.p05 to r.p05 + 0.05f, r.p25 to r.p25 + 0.01f, r.p75 to r.p75 - 0.02f, r.p95 to r.p95 - 0.07f),
            shadows = Wheel(whole(shade), 42f * tint),
            highlights = Wheel(48f, 34f * tint),
            saturation = if (r.monochrome) 0f else whole(-(r.chroma * 1.1f).coerceIn(18f, 38f)),
            blacks = whole((55f - r.p05 * 150f).coerceIn(24f, 55f)),
            rolloff = 65f,
            grain = if (r.noisy) 0f else 34f,
        )
        val reason = "Faded blacks and soft whites, with ${hueName(shade).lowercase()} in the shadows"
        return Design(DesignKind.FILM, style.named(reason), reason)
    }

    /** One colour of the palette kept, the rest drained toward grey. */
    private fun accent(r: PhotoReading): Design? {
        if (r.monochrome || r.colored < 0.08f) return null
        // The second colour, so this differs from the grades built around the first.
        val keep = r.accentHue ?: r.keyHue.takeIf { r.concentration < 0.85f } ?: return null
        val hsl = bands(r) { band, _ ->
            if (abs(turn(band.centerHue, keep)) <= 40f) HslShift(saturation = 30f)
            else HslShift(saturation = -82f)
        }
        if (hsl.values.none { it.saturation > 0f }) return null
        val name = "${hueName(keep)} Accent"
        val style = style(DesignKind.ACCENT, name, r).copy(curve = sCurve(r, 0.05f), hsl = hsl)
        val reason = "Keeps the ${hueName(keep).lowercase()} from this photo's palette and quiets the rest"
        return Design(DesignKind.ACCENT, style.named(reason), reason)
    }

    /** Black and white mixed toward the channel that separates this photo's subjects best. */
    private fun mono(r: PhotoReading): Design {
        val power = r.channelSpread.map { it * it * it }
        val total = power.sum()
        val standard = listOf(30f, 59f, 11f)
        val mix = standard.indices.map {
            val own = if (total > 0f) power[it] / total * 100f else standard[it]
            whole(standard[it] * 0.3f + own * 0.7f)
        }
        val strongest = mix.indices.maxBy { mix[it] - standard[it] }
        val style = style(DesignKind.MONO, "Black & White", r).copy(
            monochrome = true,
            mixer = Mixer(mix[0], mix[1], mix[2]),
            curve = sCurve(r, ((0.9f - r.spread) * 0.22f).coerceIn(0.035f, 0.1f)),
        )
        val reason = if (r.monochrome || mix[strongest] - standard[strongest] < 8f) {
            "Full gray scale set from this photo's tones"
        } else "Weighted toward ${listOf("red", "green", "blue")[strongest]}, where this photo separates most"
        return Design(DesignKind.MONO, style.named(reason), reason)
    }

    private fun style(kind: DesignKind, name: String, r: PhotoReading) = GradeStyle(
        id = prefix(kind), name = name, description = "", family = "smart",
        // Brighter pictures need a softer shoulder.
        rolloff = whole((12f + r.highlights * 220f).coerceAtMost(60f)),
        grain = if (r.noisy || kind != DesignKind.MONO) 0f else 14f,
    )

    private fun GradeStyle.named(reason: String) = copy(description = reason)

    private fun sCurve(r: PhotoReading, amount: Float): ToneCurve {
        val scale = ((0.9f - r.spread) / 0.4f).coerceIn(0.25f, 1f)
        return curve(
            r.p05 to r.p05 * 0.75f, r.p25 to r.p25 - amount * scale, r.p50 to r.p50,
            r.p75 to r.p75 + amount * scale, r.p95 to r.p95 + (0.94f - r.p95) * 0.4f,
        )
    }

    /** A curve through the wanted (input, output) pairs that stays monotonic with fixed ends. */
    private fun curve(vararg wanted: Pair<Float, Float>): ToneCurve {
        val points = mutableListOf(CurvePoint(0f, 0f))
        for ((x, y) in wanted) {
            val last = points.last()
            if (x < last.x + ToneCurve.MIN_GAP * 2 || x > 1f - ToneCurve.MIN_GAP * 2) continue
            val near = y.coerceIn(x - 0.18f, x + 0.18f)
            // Too flat a stretch posterizes and too steep a one breaks smooth skies.
            val run = x - last.x
            val sloped = near.coerceIn(last.y + run * MIN_SLOPE, last.y + run * MAX_SLOPE)
            points += CurvePoint(fine(x), fine(sloped.coerceIn(last.y + 0.01f, 0.99f)))
        }
        points += CurvePoint(1f, 1f)
        return ToneCurve(points)
    }

    /** HSL changes for the bands that are really present. */
    private fun bands(r: PhotoReading, block: (HslBand, Float) -> HslShift): Map<HslBand, HslShift> =
        HslBand.entries.filter { r.bandFraction[it.ordinal] >= 0.02f }
            .associateWith { block(it, r.bandFraction[it.ordinal]) }
            .filterValues { !it.isNeutral }

    /** Signed degrees from [from] to [to], the short way. */
    private fun turn(from: Float, to: Float) = (to - from + 540f) % 360f - 180f

    /** A band hue control of 100 turns colours by 30 degrees. */
    private fun hueValue(degrees: Float) = whole((degrees / 30f * 100f).coerceIn(-100f, 100f))

    private fun warmth(hue: Float) = 1f - abs(turn(hue, 40f)) / 180f

    private fun hueName(hue: Float) = when {
        hue < 15f || hue >= 340f -> "Red"
        hue < 42f -> "Amber"
        hue < 70f -> "Gold"
        hue < 100f -> "Olive"
        hue < 160f -> "Green"
        hue < 200f -> "Teal"
        hue < 250f -> "Blue"
        hue < 295f -> "Violet"
        else -> "Rose"
    }

    private fun percent(share: Float) = "${(share * 100).roundToInt()}%"
    private fun whole(value: Float) = value.roundToInt().toFloat()
    private fun fine(value: Float) = (value * 200f).roundToInt() / 200f
}
