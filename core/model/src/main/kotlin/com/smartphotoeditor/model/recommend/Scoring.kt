package com.smartphotoeditor.model.recommend

import com.smartphotoeditor.model.Adjustment
import com.smartphotoeditor.model.EditState
import com.smartphotoeditor.model.HslBand
import com.smartphotoeditor.model.analysis.Characteristic
import com.smartphotoeditor.model.analysis.ImageProfile
import com.smartphotoeditor.model.analysis.Issue
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

/*
 * Scoring. A candidate's cost is a weighted sum of independent penalties:
 *  - goals: how far the render still is from a range that is usually comfortable,
 *  - guards: damage it did compared with the photo as it was,
 *  - restraint: how much it changed at all.
 * Lower is better. These are technical heuristics, not a measure of beauty: the ranges bend to
 * what the photo appears to intend, and the user decides.
 */

/**
 * The knobs that make one look differ from another. [Look.SUGGESTED] and [Look.BALANCED] are
 * close to the defaults. All numbers are engineering judgements.
 */
data class Style(
    val look: Look,
    val medianLow: Float = 0.36f,
    val medianHigh: Float = 0.62f,
    val whitePoint: Float = 0.94f,
    val blackPoint: Float = 0.05f,
    val spreadLow: Float = 0.58f,
    val spreadHigh: Float = 0.86f,
    val chroma: Float = 17f,
    /** Local contrast is raised toward the current value times this, up to [localContrastCap]. */
    val localContrastGain: Float = 1.15f,
    val localContrastCap: Float = 0.07f,
    val acutance: Float = 1.5f,
    /** Share of a colour cast that is left in place. */
    val castKeep: Float = 0.3f,
    /** Cost of changing the photo at all. */
    val restraint: Float = 1f,
    /** Scales every candidate magnitude. */
    val reach: Float = 1f,
    val kinds: Set<RecommendationKind> = RecommendationKind.entries.toSet(),
) {
    companion object {
        fun of(look: Look): Style = when (look) {
            Look.SUGGESTED -> Style(look)
            Look.SUBTLE -> Style(look, restraint = 2.5f, reach = 0.55f, castKeep = 0.55f)
            Look.NATURAL -> Style(
                look, medianLow = 0.34f, spreadLow = 0.55f, castKeep = 0.55f, restraint = 1.5f, reach = 0.8f,
                kinds = RecommendationKind.entries.toSet() -
                    setOf(RecommendationKind.COLOR_MIX, RecommendationKind.CLARITY),
            )
            Look.BALANCED -> Style(
                look, medianLow = 0.39f, medianHigh = 0.60f, whitePoint = 0.96f, blackPoint = 0.03f,
                spreadLow = 0.65f, chroma = 20f, localContrastGain = 1.22f, castKeep = 0.2f, restraint = 0.6f,
            )
            Look.DETAIL -> Style(
                look, localContrastGain = 1.45f, localContrastCap = 0.10f, acutance = 1.8f, restraint = 0.6f,
            )
            Look.COLOR -> Style(look, chroma = 28f, restraint = 0.6f, reach = 1.15f, castKeep = 0.4f)
            Look.DRAMATIC -> Style(
                look, medianLow = 0.30f, medianHigh = 0.52f, whitePoint = 0.97f, blackPoint = 0.015f,
                spreadLow = 0.80f, spreadHigh = 0.93f, localContrastGain = 1.5f, localContrastCap = 0.10f,
                restraint = 0.35f, reach = 1.2f, castKeep = 0.45f,
            )
        }
    }
}

/** What the photo appears to intend, fixed before any candidate is tried. */
data class Intent(
    /** A dark scene that reads as deliberate (night, moody): its brightness is left alone. */
    val lowKey: Boolean,
    /** A bright scene without signs of over-exposure (snow, high key). */
    val highKey: Boolean,
    val monochrome: Boolean,
    /** 0 when no cast is suspected; a warm sunset rates low. */
    val castConfidence: Float,
    val noisy: Boolean,
    /** A dark middle against bright surroundings. */
    val backlit: Boolean = false,
    /** 0..1: how much richer than usual this photo's colour can be; less where it may be skin. */
    val colorRoom: Float = 1f,
    val hazy: Boolean = false,
) {
    companion object {
        fun of(profile: ImageProfile): Intent {
            val l = profile.measurements.lighting
            val night = l.percentiles.p99 >= 0.7f
            // Very dark yet richly coloured is usually dusk or stage light, not a missed exposure.
            val dusk = l.median < 0.2f && profile.measurements.color.meanChroma > 18f
            return Intent(
                lowKey = dusk ||
                    profile.has(Characteristic.LOW_LIGHT) && (profile.issue(Issue.DARK_EXPOSURE) == null || night),
                highKey = l.median > 0.66f && profile.issue(Issue.BRIGHT_EXPOSURE) == null,
                monochrome = profile.has(Characteristic.MONOCHROME),
                castConfidence = profile.issue(Issue.COLOR_CAST)?.confidence ?: 0f,
                noisy = profile.issue(Issue.NOISE) != null,
                backlit = profile.has(Characteristic.BACKLIT),
                colorRoom = colorRoom(profile),
                hazy = profile.issue(Issue.HAZE) != null,
            )
        }

        /** Warm hues are where skin lives; many distinct hues can carry more colour. */
        private fun colorRoom(profile: ImageProfile): Float {
            val bands = profile.measurements.color.hueBands
            val warm = bands.filter { it.band == HslBand.RED || it.band == HslBand.ORANGE }.sumOf { it.fraction.toDouble() }
            val hues = bands.count { it.fraction > 0.06f }
            return (0.9f + 0.05f * hues - 0.4f * warm.toFloat()).coerceIn(0.7f, 1.15f)
        }
    }
}

enum class Goal { BRIGHTNESS, WHITE_POINT, BLACK_POINT, HIGHLIGHTS, SHADOWS, SPREAD, CAST, COLOR, SATURATION, BANDS, LOCAL_CONTRAST, NOISE, ACUTANCE }

/** A modular penalty. [measure] returns 0 when there is nothing to fix. */
class Criterion(val goal: Goal, val weight: Float, val measure: (RenderStats) -> Float)

/** Penalties for one photo, one starting edit and one style. */
class Scorer(private val style: Style, private val intent: Intent, private val base: RenderStats, private val baseEdit: EditState) {

    private val b = base.image

    // Targets bend to the starting point, so a photo is nudged rather than normalised.
    private val medianLow = if (intent.lowKey) min(b.median, style.medianLow)
    else min(style.medianLow + if (intent.backlit) 0.05f else 0f, b.median + 0.13f)
    // A photo being brightened or darkened should stop near the edge of the range, not cross it.
    private val medianHigh = when {
        intent.highKey -> max(b.median, style.medianHigh)
        b.median < medianLow -> medianLow + 0.08f
        else -> max(style.medianHigh, b.median - 0.14f)
    }
    private val localTarget = min(style.localContrastCap, b.localContrast * style.localContrastGain)
    private val whiteTarget = if (intent.lowKey) b.p995 else style.whitePoint
    private val spreadLow = if (intent.lowKey) min(style.spreadLow, b.spread * 1.1f) else style.spreadLow
    // The less certain the cast, the more of it stays.
    private val noiseTarget = if (intent.noisy) 1.2f else 2.5f
    private val castAllowed = b.cast * (1f - intent.castConfidence * (1f - style.castKeep))

    val goals: List<Criterion> = listOf(
        Criterion(Goal.BRIGHTNESS, 3f) { max(0f, medianLow - it.image.median) + max(0f, it.image.median - medianHigh) },
        Criterion(Goal.WHITE_POINT, 0.6f) { max(0f, whiteTarget - it.image.p995) },
        Criterion(Goal.BLACK_POINT, 0.6f) { max(0f, it.image.p005 - style.blackPoint * if (intent.hazy) 0.5f else 1f) },
        Criterion(Goal.HIGHLIGHTS, 1f) { max(0f, it.image.nearWhite - 0.1f) },
        Criterion(Goal.SHADOWS, 0.5f) { if (intent.lowKey) 0f else max(0f, it.image.deepShadow - 0.3f) },
        Criterion(Goal.SPREAD, 1f) {
            max(0f, spreadLow - it.image.spread) + max(0f, it.image.spread - style.spreadHigh)
        },
        Criterion(Goal.CAST, 2f * intent.castConfidence) { max(0f, it.image.cast - castAllowed) / 40f },
        Criterion(Goal.COLOR, 1f) { if (intent.monochrome) 0f else max(0f, style.chroma * intent.colorRoom - it.image.chroma) / 60f },
        Criterion(Goal.SATURATION, 1f) { max(0f, it.image.oversaturated - 0.12f) + 2f * it.image.channelClipped },
        Criterion(Goal.BANDS, 2f) { s -> HslBand.entries.sumOf { bandPenalty(s.image, it).toDouble() }.toFloat() },
        Criterion(Goal.LOCAL_CONTRAST, 5f) { max(0f, localTarget - it.image.localContrast) },
        // Colour noise is half of what is seen, and is what the filter removes best.
        Criterion(Goal.NOISE, 2f) {
            (max(0f, it.detail.noise - noiseTarget) + 0.7f * max(0f, it.detail.chromaNoise - noiseTarget)) / 60f
        },
        Criterion(Goal.ACUTANCE, 0.5f) {
            if (it.detail.edgeEnergy == 0f) 0f else max(0f, style.acutance - it.detail.acutance)
        },
    )

    /**
     * A band that is both large and nearly pure loses texture; a large pale sky or foliage band
     * has room for more. Reds and oranges are never boosted, because skin lives there.
     */
    private fun bandPenalty(image: ImageStats, band: HslBand): Float {
        if (intent.monochrome) return 0f
        val i = band.ordinal
        val fraction = image.bandFraction[i]
        if (fraction < MIN_BAND) return 0f
        val over = max(0f, image.bandSaturation[i] - 0.8f)
        val dull = if (band in BOOSTABLE && b.bandSaturation[i] in 0.15f..0.45f) {
            max(0f, min(0.45f, b.bandSaturation[i] * 1.2f) - image.bandSaturation[i]) * 0.5f
        } else 0f
        return fraction * (over + dull)
    }

    /** Harm relative to the starting photo. */
    fun guards(stats: RenderStats): Float {
        val i = stats.image
        val d = stats.detail
        val newHighlights = max(0f, i.clippedHigh - b.clippedHigh - 0.002f) * 8f
        val newShadows = max(0f, i.clippedLow - b.clippedLow - 0.005f) * 5f
        val newChannel = max(0f, i.channelClipped - b.channelClipped - 0.005f) * 3f
        val newSaturation = max(0f, i.oversaturated - b.oversaturated - 0.02f) * 2f
        val noiseGain = (max(0f, d.noise - max(2f, base.detail.noise) - 0.3f) +
            max(0f, d.chromaNoise - max(2f, base.detail.chromaNoise) - 0.3f)) / 30f
        val detailLoss = if (base.detail.edgeEnergy == 0f) 0f
        // Grain inflates edge strength, so a noisy photo is expected to lose some when cleaned.
        else max(0f, 1f - d.edgeEnergy / base.detail.edgeEnergy - if (intent.noisy) 0.3f else 0.12f) * 0.6f
        val harshness = max(0f, i.spread - max(style.spreadHigh, b.spread)) * 2f
        // Without a suspected cast, the balance of the colours should stay where it is.
        val shift = hypot(i.meanA - b.meanA, i.meanB - b.meanB)
        val colourShift = max(0f, shift - 2f - 12f * intent.castConfidence) / 100f
        return newHighlights + newShadows + newChannel + newSaturation + noiseGain + detailLoss + harshness + colourShift
    }

    private fun restraint(stats: RenderStats, edit: EditState): Float {
        var moved = 0f
        for (adjustment in Adjustment.entries) {
            // Noise reduction has its own guard against lost detail and needs high values to work.
            val price = if (adjustment == Adjustment.NOISE_REDUCTION) 0.2f else 1f
            moved += price * abs(edit[adjustment] - baseEdit[adjustment]) / (adjustment.max - adjustment.min)
        }
        return style.restraint * (0.08f * moved + 0.2f * abs(stats.image.median - b.median))
    }

    fun penalty(goal: Goal, stats: RenderStats): Float = goals.first { it.goal == goal }.let { it.weight * it.measure(stats) }

    fun cost(stats: RenderStats, edit: EditState): Float =
        goals.sumOf { (it.weight * it.measure(stats)).toDouble() }.toFloat() + guards(stats) + restraint(stats, edit)

    companion object {
        private const val MIN_BAND = 0.06f
        private val BOOSTABLE = setOf(HslBand.GREEN, HslBand.AQUA, HslBand.BLUE)
    }
}
