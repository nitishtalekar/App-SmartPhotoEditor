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
enum class DesignKind { LIGHT, SEPARATION, HARMONY, MOOD, MONO }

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
) {
    val spread: Float get() = p95 - p05

    companion object {
        private const val SECTORS = 36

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

            return PhotoReading(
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
                keyHue = ((peak + 0.5f + offset) * 360f / SECTORS + 360f) % 360f,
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
    private const val MIN_CHANGE = 3f
    private const val MIN_DIFFERENCE = 5f
    private const val MAX_HARM = 0.12f

    fun design(reading: PhotoReading): List<Design> = listOfNotNull(
        light(reading), separation(reading), harmony(reading), mood(reading), mono(reading),
    )

    /** The adaptation a designed grade carries: it already fits, so only skin is still protected. */
    fun adaptation(reading: PhotoReading) =
        Adaptation(skinProtection = if (reading.skin in 0.02f..0.6f) 0.75f else 0.35f)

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

    /** Finishes the light: the curve moves this histogram's ends and middle toward a full print. */
    private fun light(r: PhotoReading): Design {
        val black = (r.p05 * 0.55f).coerceIn(0.015f, 0.07f)
        val white = r.p95 + (0.93f - r.p95) * 0.6f
        val middle = if (r.lowKey) r.p50 else r.p50 + (0.47f - r.p50) * 0.3f
        val snap = ((0.66f - r.spread) * 0.14f).coerceIn(0.008f, 0.05f)
        val curve = curve(
            r.p05 to black, r.p25 to r.p25 - snap, r.p50 to middle, r.p75 to r.p75 + snap, r.p95 to white,
        )
        // Tints reinforce what the light already does, less so where it already does it strongly.
        fun reinforce(tint: Tint, fallback: Float, amount: Float): Wheel {
            val hue = if (tint.strength > 0.02f) tint.hue else fallback
            return Wheel(whole(hue), whole(amount * (1f - tint.strength * 4f).coerceIn(0.3f, 1f)))
        }
        val warm = r.castB >= 0f
        val style = style(DesignKind.LIGHT, "Refined Light", r).copy(
            curve = curve,
            shadows = reinforce(r.shadowTint, if (warm) 220f else 215f, if (r.monochrome) 0f else 16f),
            highlights = reinforce(r.highlightTint, if (warm) 42f else 200f, if (r.monochrome) 0f else 16f),
            vibrance = if (r.monochrome) 0f else whole(((26f - r.chroma) * 1.6f).coerceIn(0f, 36f)),
            saturation = whole(-((r.chroma - 34f) * 0.7f).coerceIn(0f, 22f)),
        )
        val reason = when {
            r.spread < 0.55f -> "Opens up a tonal range that only uses ${percent(r.spread)} of black to white"
            r.p50 < 0.35f && !r.lowKey -> "Lifts midtones that sit at ${percent(r.p50)} brightness"
            r.p50 > 0.6f -> "Settles midtones that sit at ${percent(r.p50)} brightness"
            else -> "Shapes this photo's own tones, keeping its color direction"
        }
        return Design(DesignKind.LIGHT, style.named(reason), reason)
    }

    /** Sets the photo's main colour against its opposite. Needs colour to work with. */
    private fun separation(r: PhotoReading): Design? {
        if (r.monochrome || r.chroma < 7f || r.colored < 0.08f) return null
        val opposite = (r.keyHue + 180f) % 360f
        val warm = if (warmth(r.keyHue) >= warmth(opposite)) r.keyHue else opposite
        val cool = if (warm == r.keyHue) opposite else r.keyHue
        // Colourful pictures need less tint to separate.
        val room = (1f - (r.chroma - 12f) / 55f).coerceIn(0.4f, 1f)
        val hsl = bands(r) { band, share ->
            val toWarm = turn(band.centerHue, warm)
            val toCool = turn(band.centerHue, cool)
            val pull = if (abs(toWarm) <= abs(toCool)) toWarm else toCool
            when {
                abs(pull) > 75f -> HslShift(saturation = whole(-(14f + share * 70f).coerceAtMost(42f)))
                else -> HslShift(
                    hue = hueValue(pull * 0.45f),
                    saturation = whole(if (abs(turn(band.centerHue, r.keyHue)) < 30f) 12f * room else 0f),
                    // A darker cool side reads as depth.
                    luminance = if (pull == toCool) -10f else 0f,
                )
            }
        }
        val name = "${hueName(warm)} & ${hueName(cool)}"
        val style = style(DesignKind.SEPARATION, name, r).copy(
            curve = sCurve(r, 0.045f),
            shadows = Wheel(whole(cool), whole(52f * room)),
            highlights = Wheel(whole(warm), whole(38f * room)),
            hsl = hsl,
        )
        val reason = "Sets the ${hueName(r.keyHue).lowercase()} that leads this photo " +
            "against ${hueName(opposite).lowercase()}"
        return Design(DesignKind.SEPARATION, style.named(reason), reason)
    }

    /** Gathers the palette around the colour that already dominates. */
    private fun harmony(r: PhotoReading): Design? {
        if (r.monochrome || r.colored < 0.08f || r.concentration < 0.4f) return null
        val key = r.keyHue
        val hsl = bands(r) { band, share ->
            val distance = turn(band.centerHue, key)
            when {
                abs(distance) < 20f -> HslShift(saturation = whole(((24f - r.chroma) * 0.8f).coerceIn(-8f, 18f)))
                else -> HslShift(
                    hue = hueValue((distance * 0.35f).coerceIn(-28f, 28f)),
                    saturation = whole(-(12f + share * 60f).coerceAtMost(35f)),
                )
            }
        }
        val name = "${hueName(key)} Harmony"
        val style = style(DesignKind.HARMONY, name, r).copy(
            curve = curve(r.p05 to r.p05 + 0.03f, r.p50 to r.p50, r.p95 to r.p95 - 0.02f),
            shadows = Wheel(whole((key + 335f) % 360f), whole(30f * (1f - r.shadowTint.strength * 3f).coerceIn(0.4f, 1f))),
            midtones = Wheel(whole(key), 10f),
            highlights = Wheel(whole((key + 22f) % 360f), 18f),
            hsl = hsl,
        )
        val reason = "${percent(r.concentration)} of the color here is ${hueName(key).lowercase()}; " +
            "the rest is drawn toward it"
        return Design(DesignKind.HARMONY, style.named(reason), reason)
    }

    /** Leans into the photo's key: dim pictures go deeper, bright ones airier. */
    private fun mood(r: PhotoReading): Design {
        val deep = r.p50 < 0.47f
        val warm = r.castB >= 0f
        // A lit middle can carry a stronger vignette.
        val vignette = if (deep) -(14f + r.centerLight * 50f).coerceIn(6f, 32f) else 0f
        val curve = if (deep) {
            val room = (1f - r.deepShadow * 1.6f).coerceIn(0.25f, 1f)
            curve(
                r.p25 to r.p25 - 0.065f * room, r.p50 to r.p50 - 0.055f * room, r.p75 to r.p75 - 0.02f,
                r.p95 to r.p95 + (0.9f - r.p95) * 0.3f,
            )
        } else {
            val room = (1f - r.highlights * 3f).coerceIn(0.3f, 1f)
            curve(
                r.p05 to r.p05 + 0.08f, r.p25 to r.p25 + 0.08f * room, r.p50 to r.p50 + 0.06f * room,
                r.p95 to r.p95 - 0.01f,
            )
        }
        val name = (if (deep) "Deep " else "Airy ") + if (warm) "Warm" else "Cool"
        val colour = !r.monochrome
        // The lights keep the hue they have and the darks take its opposite, gentler on rich color.
        val lit = if (r.highlightTint.strength > 0.02f) r.highlightTint.hue else if (warm) 40f else 195f
        val tint = if (colour) (1.15f - r.chroma / 55f).coerceIn(0.45f, 1f) else 0f
        val style = style(DesignKind.MOOD, name, r).copy(
            curve = curve,
            warmth = if (colour) whole((r.castB * 1.2f).coerceIn(-22f, 22f) + if (warm) 8f else -8f) else 0f,
            shadows = Wheel(whole((lit + 180f) % 360f), whole(26f * tint)),
            highlights = Wheel(whole(lit), whole(22f * tint)),
            saturation = if (colour) whole(-(r.chroma * 0.7f).coerceIn(8f, 30f)) else 0f,
            blacks = if (deep) 0f else whole((28f - r.p05 * 120f).coerceIn(8f, 28f)),
            vignette = whole(vignette),
        )
        val light = if (warm) "warm" else "cool"
        val reason = if (deep) "Takes the low, $light light further and quiets the color"
        else "Takes the open, $light light further with soft blacks"
        return Design(DesignKind.MOOD, style.named(reason), reason)
    }

    /** Black and white mixed toward the channel that separates this photo's subjects best. */
    private fun mono(r: PhotoReading): Design? {
        if (!r.monochrome && r.chroma > 16f && r.spread < 0.65f) return null
        val power = r.channelSpread.map { it * it * it }
        val total = power.sum()
        val standard = listOf(30f, 59f, 11f)
        val mix = standard.indices.map {
            val own = if (total > 0f) power[it] / total * 100f else standard[it]
            whole(standard[it] * 0.4f + own * 0.6f)
        }
        val strongest = mix.indices.maxBy { mix[it] - standard[it] }
        val style = style(DesignKind.MONO, "Black & White", r).copy(
            monochrome = true,
            mixer = Mixer(mix[0], mix[1], mix[2]),
            curve = sCurve(r, ((0.82f - r.spread) * 0.22f).coerceIn(0.02f, 0.09f)),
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
        grain = if (r.noisy || kind != DesignKind.MONO && kind != DesignKind.MOOD) 0f else 10f,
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
            val near = y.coerceIn(x - 0.13f, x + 0.13f)
            points += CurvePoint(fine(x), fine(near.coerceIn(last.y + 0.01f, 0.99f)))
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
