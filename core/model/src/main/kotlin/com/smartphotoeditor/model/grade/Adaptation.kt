package com.smartphotoeditor.model.grade

import com.smartphotoeditor.model.CurvePoint
import com.smartphotoeditor.model.HslShift
import com.smartphotoeditor.model.ToneCurve
import com.smartphotoeditor.model.analysis.Characteristic
import com.smartphotoeditor.model.analysis.ImageProfile
import com.smartphotoeditor.model.analysis.Issue
import com.smartphotoeditor.model.recommend.Frame
import com.smartphotoeditor.model.recommend.Statistics
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.serialization.Serializable

/**
 * What matters about one photo for grading, measured on the corrected, ungraded render (what
 * the grade actually receives). The analysis adds what the pixels alone cannot say, such as
 * whether darkness is part of the picture.
 */
data class PhotoTraits(
    val median: Float = 0.5f,
    val spread: Float = 0.6f,
    val deepShadow: Float = 0.15f,
    val highlights: Float = 0.02f,
    val chroma: Float = 18f,
    val oversaturated: Float = 0f,
    /** Lab a*, b* of the estimated light: positive b* is warm. */
    val castA: Float = 0f,
    val castB: Float = 0f,
    /** Share of pixels near each 30 degree hue sector, weighted by saturation. */
    val hues: List<Float> = List(HUE_SECTORS) { 0f },
    /** Share of pixels whose colour could be skin. Colour alone cannot tell skin from wood. */
    val skin: Float = 0f,
    val monochrome: Boolean = false,
    val lowKey: Boolean = false,
    val noisy: Boolean = false,
) {
    /** Share of coloured pixels within [width] degrees of [hue]. */
    fun hueShare(hue: Float, width: Float = 30f): Float {
        var sum = 0f
        hues.forEachIndexed { i, share ->
            val centre = i * 360f / HUE_SECTORS
            val distance = abs(hue - centre).let { minOf(it, 360f - it) }
            if (distance <= width) sum += share
        }
        return sum
    }

    companion object {
        const val HUE_SECTORS = 12

        fun of(frame: Frame, profile: ImageProfile?): PhotoTraits {
            val stats = Statistics.image(frame)
            val hues = FloatArray(HUE_SECTORS)
            var skin = 0f
            for (p in frame.argb) {
                val r = ((p shr 16) and 255) / 255f
                val g = ((p shr 8) and 255) / 255f
                val b = (p and 255) / 255f
                val hi = maxOf(r, g, b)
                val chroma = hi - minOf(r, g, b)
                if (chroma > 0.08f) {
                    val sector = (ColorMath.hue(r, g, b) / (360f / HUE_SECTORS)).roundToInt() % HUE_SECTORS
                    hues[sector] += (chroma * 3f).coerceAtMost(1f)
                }
                skin += ColorMath.skinLikelihood(r, g, b)
            }
            val count = frame.argb.size.toFloat()
            val dark = stats.median < 0.3f
            return PhotoTraits(
                median = stats.median,
                spread = stats.spread,
                deepShadow = stats.deepShadow + stats.clippedLow,
                highlights = stats.nearWhite + stats.clippedHigh,
                chroma = stats.chroma,
                oversaturated = stats.oversaturated,
                castA = stats.castA,
                castB = stats.castB,
                hues = hues.map { it / count },
                skin = skin / count,
                monochrome = stats.chroma < 2.5f || profile?.has(Characteristic.MONOCHROME) == true,
                lowKey = dark && profile != null &&
                    (profile.has(Characteristic.LOW_LIGHT) || profile.issue(Issue.DARK_EXPOSURE) == null),
                noisy = profile?.issue(Issue.NOISE) != null,
            )
        }
    }
}

/**
 * How one photo bends every style. All are 0..1 except [strength] and [saturationBoost].
 * Stored with the edit; values are rounded so that small re-measurements do not count as change.
 */
@Serializable
data class Adaptation(
    /** How much of a warm shift to leave out because the photo is already warm. */
    val warmRestraint: Float = 0f,
    val coolRestraint: Float = 0f,
    val shadowProtection: Float = 0f,
    val highlightProtection: Float = 0f,
    val contrasty: Float = 0f,
    val flat: Float = 0f,
    val vivid: Float = 0f,
    val muted: Float = 0f,
    val skinProtection: Float = 0.35f,
    val noisy: Boolean = false,
    /** Share of the photo already in each 30 degree hue sector. */
    val palette: List<Float> = emptyList(),
    /** Overall multiplier on intensity. */
    val strength: Float = 1f,
)

object GradeAdapter {

    private fun ramp(value: Float, from: Float, to: Float) = ((value - from) / (to - from)).coerceIn(0f, 1f)
    private fun step(value: Float) = (value * 20f).roundToInt() / 20f

    fun adapt(traits: PhotoTraits): Adaptation {
        val dark = maxOf(ramp(-traits.median, -0.36f, -0.14f), ramp(traits.deepShadow, 0.3f, 0.6f))
        val hot = ramp(traits.highlights, 0.03f, 0.2f)
        val contrasty = ramp(traits.spread, 0.68f, 0.9f)
        val flat = ramp(-traits.spread, -0.48f, -0.22f)
        val skin = when {
            traits.skin < 0.02f -> 0.35f
            // Most of a frame in "skin" colours is more likely sand, wood or warm walls.
            traits.skin > 0.6f -> 0.35f
            else -> 0.75f
        }
        return Adaptation(
            warmRestraint = step(ramp(traits.castB, 5f, 22f) * 0.75f),
            coolRestraint = step(ramp(-traits.castB, 5f, 22f) * 0.75f),
            shadowProtection = step(dark),
            highlightProtection = step(hot),
            contrasty = step(contrasty),
            flat = step(flat),
            vivid = step(maxOf(ramp(traits.chroma, 24f, 48f), ramp(traits.oversaturated, 0.03f, 0.2f))),
            muted = step(if (traits.monochrome) 0f else ramp(-traits.chroma, -14f, -4f)),
            skinProtection = skin,
            noisy = traits.noisy,
            palette = traits.hues.map { step(it) },
            strength = step(1f - 0.2f * maxOf(ramp(-traits.median, -0.2f, -0.06f), hot, ramp(traits.spread, 0.85f, 0.97f))),
        )
    }

    private fun isWarm(hue: Float) = hue < 75f || hue > 330f
    private fun isCool(hue: Float) = hue in 150f..270f

    private fun presence(palette: List<Float>, hue: Float): Float {
        if (palette.isEmpty()) return 0f
        val width = 360f / palette.size
        var sum = 0f
        palette.forEachIndexed { i, share ->
            val distance = abs(hue - i * width).let { minOf(it, 360f - it) }
            if (distance <= width) sum += share
        }
        return sum
    }

    /** [style] as it should apply to a photo described by [a]. */
    fun resolve(style: GradeStyle, a: Adaptation): GradeStyle {
        fun wheel(w: Wheel): Wheel {
            var amount = w.amount
            if (isWarm(w.hue)) amount *= 1f - a.warmRestraint
            if (isCool(w.hue)) amount *= 1f - a.coolRestraint
            // A tint the photo is already full of would only flatten its palette.
            amount *= 1f - 0.45f * ramp(presence(a.palette, w.hue), 0.25f, 0.6f)
            var luminance = w.luminance
            if (luminance < 0f) luminance *= 1f - a.shadowProtection
            if (luminance > 0f) luminance *= 1f - a.highlightProtection
            return w.copy(amount = amount, luminance = luminance)
        }

        fun boost(value: Float) = when {
            value > 0f -> value * (1f - 0.75f * a.vivid) * (1f + 0.25f * a.muted)
            else -> value * (1f - 0.55f * a.muted)
        }

        // Contrast is the curve's distance from the diagonal.
        val contrastScale = 1f - 0.5f * a.contrasty + 0.2f * a.flat
        val curve = ToneCurve(
            style.curve.points.map { p ->
                var delta = (p.y - p.x) * contrastScale
                if (p.x < 0.5f && delta < 0f) delta *= 1f - 0.75f * a.shadowProtection
                if (p.x > 0.5f && delta > 0f) delta *= 1f - 0.6f * a.highlightProtection
                CurvePoint(p.x, (p.x + delta).coerceIn(0f, 1f))
            },
        )
        val warmth = style.warmth * (1f - if (style.warmth > 0f) a.warmRestraint else a.coolRestraint)
        val blacks = if (style.blacks < 0f) style.blacks * (1f - 0.85f * a.shadowProtection) * (1f - 0.5f * a.contrasty)
        else style.blacks * (1f - 0.6f * a.flat) * (1f - 0.5f * a.shadowProtection)

        // A red filter over a mostly blue photo would leave almost nothing: ease it toward neutral.
        val blue = ramp(presence(a.palette, 220f), 0.3f, 0.75f) * 0.85f
        fun ease(value: Float, neutral: Float) = value + (neutral - value) * blue
        val neutral = Mixer()
        val mixer = Mixer(
            ease(style.mixer.red, neutral.red),
            ease(style.mixer.green, neutral.green),
            ease(style.mixer.blue, neutral.blue),
        )

        return style.copy(
            mixer = mixer,
            curve = curve,
            shadows = wheel(style.shadows),
            midtones = wheel(style.midtones),
            highlights = wheel(style.highlights),
            warmth = warmth,
            saturation = boost(style.saturation),
            vibrance = boost(style.vibrance),
            hsl = style.hsl.mapValues { (_, s) -> HslShift(s.hue, boost(s.saturation), s.luminance) },
            blacks = blacks,
            rolloff = (style.rolloff + 45f * a.highlightProtection).coerceAtMost(100f),
            grain = style.grain * if (a.noisy) 0.4f else 1f,
            vignette = style.vignette * (1f - 0.6f * a.shadowProtection),
        )
    }
}
