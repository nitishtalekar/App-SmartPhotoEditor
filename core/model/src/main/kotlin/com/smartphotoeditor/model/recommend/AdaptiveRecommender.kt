package com.smartphotoeditor.model.recommend

import com.smartphotoeditor.model.Adjustment
import com.smartphotoeditor.model.EditState
import com.smartphotoeditor.model.HslBand
import com.smartphotoeditor.model.HslShift
import com.smartphotoeditor.model.RecommendationEngine
import com.smartphotoeditor.model.analysis.ImageProfile
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow

/** Renders an edit at reduced size. Implementations must use the editor's own pipeline. */
fun interface CandidateRenderer {
    suspend fun render(edit: EditState): Rendered
}

/** [finished] is false while more looks are still being evaluated. */
data class Suggestions(val plans: List<Plan>, val finished: Boolean, val candidates: Int)

/**
 * Finds corrections by trying them. For each [RecommendationKind] in turn it searches the control's
 * whole range on top of what has already been accepted, narrowing in on the value whose rendered
 * picture scores best, and keeps it only if it clearly helps the problem that kind addresses.
 * Running in order
 * means each step sees the effect of the ones before it.
 */
class AdaptiveRecommender(private val renderer: CandidateRenderer) : RecommendationEngine<ImageProfile> {

    private class Change(
        val adjustments: Map<Adjustment, Float> = emptyMap(),
        val hsl: Map<HslBand, HslShift> = emptyMap(),
    ) {
        fun scaled(factor: Float) = Change(
            adjustments.mapValues { (a, v) -> a.coerce(v * factor) }.filterValues { it != 0f },
            hsl.mapValues { (_, s) -> HslShift(s.hue * factor, (s.saturation * factor).roundToInt().toFloat(), s.luminance * factor) },
        )

        operator fun plus(other: Change) = Change(adjustments + other.adjustments, hsl + other.hsl)

        fun on(state: EditState): EditState =
            Composer.add(state, Recommendation(RecommendationKind.EXPOSURE, "", "", "", adjustments, hsl, 0f), 1f)
    }

    /** A change and how the picture scores with it. */
    private class Trial(val change: Change, val cost: Float, val stats: RenderStats)

    private val cache = HashMap<EditState, RenderStats>()
    private var rendered = 0

    private suspend fun stats(edit: EditState): RenderStats {
        currentCoroutineContext().ensureActive()
        // Vignette and grain are deliberate effects that would be measured as faults.
        val measured = edit.with(Adjustment.VIGNETTE, 0f).with(Adjustment.GRAIN, 0f)
        return cache.getOrPut(measured) {
            rendered++
            Statistics.of(renderer.render(measured))
        }
    }

    override fun recommend(analysis: ImageProfile, current: EditState): Flow<Suggestions> = flow {
        val intent = Intent.of(analysis)
        // The corrections come first: every look starts from the corrected photo.
        val suggested = corrections(intent, analysis, current)
        val plans = mutableListOf(suggested)
        emit(Suggestions(plans.toList(), finished = false, rendered))

        val corrected = suggested.items.fold(current) { state, item -> Composer.add(state, item, 1f) }
        val looks = Looks(analysis, intent, ::stats)
        for (look in Look.entries - Look.SUGGESTED) {
            val state = looks.apply(look, corrected) ?: continue
            val plan = Plan(look, itemsFor(current, state, suggested, stats(corrected)))
            if (plan.items.isNotEmpty() && plans.none { distance(it, plan) < MIN_DIFFERENCE }) {
                plans += plan
                emit(Suggestions(plans.toList(), finished = false, rendered))
            }
        }
        emit(Suggestions(plans.toList(), finished = true, rendered))
    }

    /** A look as one item per kind of change from [base], keeping the wording of untouched corrections. */
    private suspend fun itemsFor(base: EditState, state: EditState, suggested: Plan, before: RenderStats): List<Recommendation> {
        val after = stats(state)
        val total = delta(base, state)
        return RecommendationKind.entries.mapNotNull { kind ->
            val change = Change(
                total.adjustments.filterKeys { kindOf(it) == kind },
                if (kind == RecommendationKind.COLOR_MIX) total.hsl else emptyMap(),
            )
            if (change.adjustments.isEmpty() && change.hsl.isEmpty()) return@mapNotNull null
            suggested.items.find { it.kind == kind && it.adjustments == change.adjustments && it.hsl == change.hsl }
                ?: describe(kind, change, LOOK_RELEVANCE, before, after)
        }
    }

    private fun kindOf(adjustment: Adjustment): RecommendationKind? = when (adjustment) {
        Adjustment.EXPOSURE -> RecommendationKind.EXPOSURE
        Adjustment.BRIGHTNESS -> RecommendationKind.TONAL_BALANCE
        Adjustment.CONTRAST -> RecommendationKind.CONTRAST
        Adjustment.HIGHLIGHTS -> RecommendationKind.HIGHLIGHTS
        Adjustment.SHADOWS -> RecommendationKind.SHADOWS
        Adjustment.WHITES, Adjustment.BLACKS -> RecommendationKind.LEVELS
        Adjustment.TEMPERATURE -> RecommendationKind.WHITE_BALANCE
        Adjustment.TINT -> RecommendationKind.COLOR_CAST
        Adjustment.SATURATION -> RecommendationKind.SATURATION
        Adjustment.VIBRANCE -> RecommendationKind.VIBRANCE
        Adjustment.SHARPNESS -> RecommendationKind.SHARPENING
        Adjustment.CLARITY -> RecommendationKind.CLARITY
        Adjustment.NOISE_REDUCTION -> RecommendationKind.NOISE_REDUCTION
        Adjustment.VIGNETTE -> RecommendationKind.VIGNETTE
        Adjustment.FADE -> RecommendationKind.FADE
        Adjustment.GRAIN -> null
    }

    private suspend fun corrections(intent: Intent, profile: ImageProfile, base: EditState): Plan {
        val style = Style()
        val start = stats(base)
        val scorer = Scorer(style, intent, start, base)
        var state = base
        val items = mutableListOf<Recommendation>()
        for (kind in order(intent)) {
            if (kind == RecommendationKind.VIGNETTE || kind == RecommendationKind.FADE) continue
            if (items.any { it.kind == kind }) continue
            val before = stats(state)
            if (!applies(kind, intent, profile, before)) continue
            val primary = goals(kind)
            val problem = primary.sumOf { scorer.penalty(it, before).toDouble() }.toFloat()
            if (problem < MIN_PROBLEM) continue

            val originalCost = scorer.cost(before, state)
            val found = solve(kind, state, Trial(Change(), originalCost, before), scorer, intent)
            val chosen = found.change
            if (chosen.adjustments.isEmpty() && chosen.hsl.isEmpty()) continue
            val bestStats = found.stats
            val bestCost = found.cost
            val remaining = primary.sumOf { scorer.penalty(it, bestStats).toDouble() }.toFloat()
            val solved = problem - remaining
            // A severe problem is worth improving even when the limits only allow part of the way.
            val needed = (problem * 0.15f).coerceIn(MIN_SOLVED, MAX_NEEDED)
            if (solved < needed || originalCost - bestCost < MIN_GAIN) continue

            val next = chosen.on(state)
            if (next == state) continue
            items += describe(kind, delta(state, next), relevance(kind, intent, problem, solved), before, bestStats)
            state = next
        }
        return Plan(Look.SUGGESTED, backOff(base, items, scorer))
    }

    /**
     * A photo already known to be noisy is cleaned first, so that later brightening and contrast
     * are judged by how much grain they bring back. Noise keeps its usual turn near the end too,
     * for grain that only shows once those steps have been made.
     */
    private fun order(intent: Intent): List<RecommendationKind> =
        if (intent.noisy) {
            listOf(RecommendationKind.NOISE_REDUCTION) + RecommendationKind.entries
        } else RecommendationKind.entries

    /** Corrections that are each safe can still add up; if together they do harm, all are eased. */
    private suspend fun backOff(base: EditState, items: List<Recommendation>, scorer: Scorer): List<Recommendation> {
        var result = items
        repeat(2) {
            val all = result.fold(base) { state, item -> Composer.add(state, item, 1f) }
            if (result.isEmpty() || scorer.guards(stats(all)) <= MAX_HARM) return result
            result = result.map { item ->
                val eased = Change(item.adjustments, item.hsl).scaled(0.8f)
                item.copy(adjustments = eased.adjustments, hsl = eased.hsl)
            }
        }
        return result
    }

    private fun delta(from: EditState, to: EditState) = Change(
        Adjustment.entries.filter { from[it] != to[it] }.associateWith { to[it] - from[it] },
        HslBand.entries.filter { from.hsl(it) != to.hsl(it) }.associateWith {
            val a = from.hsl(it)
            val b = to.hsl(it)
            HslShift(b.hue - a.hue, b.saturation - a.saturation, b.luminance - a.luminance)
        },
    )

    private fun goals(kind: RecommendationKind): List<Goal> = when (kind) {
        RecommendationKind.EXPOSURE -> listOf(Goal.BRIGHTNESS)
        RecommendationKind.WHITE_BALANCE, RecommendationKind.COLOR_CAST -> listOf(Goal.CAST)
        RecommendationKind.HIGHLIGHTS -> listOf(Goal.HIGHLIGHTS)
        RecommendationKind.SHADOWS -> listOf(Goal.SHADOWS, Goal.BRIGHTNESS)
        RecommendationKind.LEVELS -> listOf(Goal.WHITE_POINT, Goal.BLACK_POINT, Goal.SPREAD)
        RecommendationKind.TONAL_BALANCE -> listOf(Goal.BRIGHTNESS)
        RecommendationKind.CONTRAST -> listOf(Goal.SPREAD)
        RecommendationKind.VIBRANCE -> listOf(Goal.COLOR)
        RecommendationKind.SATURATION -> listOf(Goal.SATURATION)
        RecommendationKind.COLOR_MIX -> listOf(Goal.BANDS)
        RecommendationKind.CLARITY -> listOf(Goal.LOCAL_CONTRAST)
        RecommendationKind.NOISE_REDUCTION -> listOf(Goal.NOISE)
        RecommendationKind.SHARPENING -> listOf(Goal.ACUTANCE)
        RecommendationKind.VIGNETTE, RecommendationKind.FADE -> emptyList()
    }

    private fun applies(
        kind: RecommendationKind, intent: Intent, profile: ImageProfile, now: RenderStats,
    ): Boolean = when (kind) {
        // Foliage and flowers tint a frame without the light doing so.
        RecommendationKind.WHITE_BALANCE, RecommendationKind.COLOR_CAST ->
            !intent.monochrome && intent.castConfidence >= MIN_CAST_CONFIDENCE && !coloredSubject(profile)
        RecommendationKind.EXPOSURE, RecommendationKind.TONAL_BALANCE, RecommendationKind.SHADOWS -> !intent.lowKey
        RecommendationKind.VIBRANCE -> !intent.monochrome
        RecommendationKind.NOISE_REDUCTION ->
            (intent.noisy || now.detail.noise > 3.5f) && profile.measurements.detail.noiseReliability > 0.2f
        // Sharpening restores slightly soft edges; it cannot rescue missed focus, and amplifies grain.
        RecommendationKind.SHARPENING -> {
            val width = profile.measurements.detail.sharpestEdgeWidth
            width != null && width > 1f && width < 2.5f && now.detail.noise < 6f
        }
        else -> true
    }

    /** Green and magenta rarely come from the light; much of either points to the subject. */
    private fun coloredSubject(profile: ImageProfile): Boolean {
        fun share(band: HslBand) = profile.measurements.color.hueBands.firstOrNull { it.band == band }?.fraction ?: 0f
        val green = share(HslBand.GREEN)
        // Sunlit foliage spreads across the yellow and green bands.
        val foliage = green > 0.12f && green + share(HslBand.YELLOW) > 0.45f
        return foliage || green > SUBJECT_HUE || share(HslBand.MAGENTA) > SUBJECT_HUE
    }

    /**
     * The value of each control [kind] writes that scores best on this photo. [start] is the
     * picture without any of them; it is returned when nothing improves on it.
     */
    private suspend fun solve(
        kind: RecommendationKind, state: EditState, start: Trial, scorer: Scorer, intent: Intent,
    ): Trial {
        suspend fun trial(change: Change): Trial {
            val edit = change.on(state)
            val result = stats(edit)
            return Trial(change, scorer.cost(result, edit), result)
        }

        /** Searches one control from 0 toward each of [ends], keeping what [from] already holds. */
        suspend fun slide(adjustment: Adjustment, from: Trial, vararg ends: Float): Trial {
            val limit = adjustment.coerce(LIMITS.getValue(adjustment))
            return search(from, ends.map { it * abs(limit) }) { value ->
                val snapped = adjustment.coerce(value)
                if (snapped == 0f) from else trial(from.change + Change(mapOf(adjustment to snapped)))
            }
        }

        val both = floatArrayOf(-1f, 1f)
        return when (kind) {
            RecommendationKind.EXPOSURE -> slide(Adjustment.EXPOSURE, start, *both)
            RecommendationKind.WHITE_BALANCE -> slide(Adjustment.TEMPERATURE, start, *both)
            RecommendationKind.COLOR_CAST -> slide(Adjustment.TINT, start, *both)
            RecommendationKind.HIGHLIGHTS -> slide(Adjustment.HIGHLIGHTS, start, -1f)
            RecommendationKind.SHADOWS -> slide(Adjustment.SHADOWS, start, 1f)
            // Each end of the range is found in turn, then the first is revisited.
            RecommendationKind.LEVELS -> {
                val white = slide(Adjustment.WHITES, start, 1f)
                slide(Adjustment.BLACKS, white, -1f)
            }
            RecommendationKind.TONAL_BALANCE -> slide(Adjustment.BRIGHTNESS, start, *both)
            RecommendationKind.CONTRAST -> slide(Adjustment.CONTRAST, start, *both)
            RecommendationKind.VIBRANCE -> slide(Adjustment.VIBRANCE, start, 1f)
            RecommendationKind.SATURATION -> slide(Adjustment.SATURATION, start, -1f)
            RecommendationKind.CLARITY -> slide(Adjustment.CLARITY, start, 1f)
            RecommendationKind.NOISE_REDUCTION -> slide(Adjustment.NOISE_REDUCTION, start, 1f)
            RecommendationKind.SHARPENING -> slide(Adjustment.SHARPNESS, start, 1f)
            // Every colour band gets its own amount.
            RecommendationKind.COLOR_MIX -> {
                var best = start
                for ((band, direction) in mixBands(start.stats.image, intent)) {
                    val from = best
                    best = search(from, listOf(direction * MIX_LIMIT)) { value ->
                        val amount = value.roundToInt().toFloat()
                        if (amount == 0f) from
                        else trial(from.change + Change(hsl = mapOf(band to HslShift(saturation = amount))))
                    }
                }
                best
            }
            RecommendationKind.VIGNETTE, RecommendationKind.FADE -> start
        }
    }

    /**
     * Looks along the way from 0 to each of [ends], then closes in around the best point with
     * ever smaller steps.
     */
    private suspend fun search(start: Trial, ends: List<Float>, trial: suspend (Float) -> Trial): Trial {
        var best = start
        var at = 0f
        var span = 0f
        suspend fun consider(value: Float) {
            val next = trial(value)
            if (next.cost < best.cost) {
                best = next
                at = value
            }
        }
        for (end in ends) {
            for (share in PROBES) consider(end * share)
        }
        if (best === start) return start
        span = ends.maxOf { abs(it) } * PROBES.first() / 2
        val low = minOf(0f, ends.min())
        val high = maxOf(0f, ends.max())
        repeat(REFINEMENTS) {
            val centre = at
            consider((centre - span).coerceIn(low, high))
            consider((centre + span).coerceIn(low, high))
            span /= 2
        }
        return best
    }

    /** Bands that are nearly pure, to be calmed (-1), and pale sky or foliage, to be lifted (+1). */
    private fun mixBands(image: ImageStats, intent: Intent): List<Pair<HslBand, Float>> {
        if (intent.monochrome) return emptyList()
        return HslBand.entries.sortedByDescending { image.bandFraction[it.ordinal] }.mapNotNull { band ->
            val i = band.ordinal
            val saturation = image.bandSaturation[i]
            when {
                image.bandFraction[i] < 0.06f -> null
                saturation > 0.8f -> band to -1f
                (band == HslBand.GREEN || band == HslBand.AQUA || band == HslBand.BLUE) && saturation in 0.15f..0.45f ->
                    band to 1f
                else -> null
            }
        }.take(MIX_BANDS)
    }

    private fun relevance(kind: RecommendationKind, intent: Intent, problem: Float, solved: Float): Float {
        val size = ((problem - 0.01f) / 0.12f).coerceIn(0f, 1f)
        val fixed = (solved / problem).coerceIn(0f, 1f)
        var value = 0.3f + 0.35f * size + 0.3f * fixed
        if (kind == RecommendationKind.WHITE_BALANCE || kind == RecommendationKind.COLOR_CAST) {
            value *= 0.4f + 0.6f * intent.castConfidence
        }
        return value.coerceIn(0.2f, 0.95f)
    }

    private fun describe(
        kind: RecommendationKind, change: Change, relevance: Float, before: RenderStats, after: RenderStats,
    ): Recommendation {
        val wording = if (relevance == LOOK_RELEVANCE) Wording.styled(change.adjustments, change.hsl)
        else Wording.of(kind, change.adjustments, change.hsl, before, after)
        return Recommendation(
            kind, wording.name, wording.issue, wording.explanation, change.adjustments, change.hsl, relevance,
        )
    }

    /** Sum of parameter differences as shares of each control's range. */
    private fun distance(a: Plan, b: Plan): Float {
        val x = a.items.fold(EditState()) { s, item -> Composer.add(s, item, 1f) }
        val y = b.items.fold(EditState()) { s, item -> Composer.add(s, item, 1f) }
        val scalar = Adjustment.entries.sumOf { (abs(x[it] - y[it]) / (it.max - it.min)).toDouble() }
        val bands = HslBand.entries.sumOf { (abs(x.hsl(it).saturation - y.hsl(it).saturation) / 200f).toDouble() }
        return (scalar + bands).toFloat()
    }

    companion object {
        /** Raise when candidates, scores or wording change, so saved suggestions are redone. */
        const val VERSION = 4
        private const val LOOK_RELEVANCE = 0.55f
        private const val MIN_PROBLEM = 0.012f
        private const val MIN_SOLVED = 0.008f
        private const val MAX_NEEDED = 0.03f
        private const val MIN_GAIN = 0.005f
        private const val MAX_HARM = 0.03f
        private const val MIN_CAST_CONFIDENCE = 0.4f
        private const val SUBJECT_HUE = 0.3f

        /** Magnitude limits at normal reach. Controls absent here are never suggested. */
        private val LIMITS = mapOf(
            Adjustment.EXPOSURE to 1.2f, Adjustment.TEMPERATURE to 30f, Adjustment.TINT to 16f,
            Adjustment.HIGHLIGHTS to 65f, Adjustment.SHADOWS to 52f, Adjustment.WHITES to 40f,
            Adjustment.BLACKS to 40f, Adjustment.BRIGHTNESS to 18f, Adjustment.CONTRAST to 40f,
            Adjustment.VIBRANCE to 30f, Adjustment.SATURATION to 18f, Adjustment.CLARITY to 20f,
            Adjustment.NOISE_REDUCTION to 75f, Adjustment.SHARPNESS to 40f,
        )
        private const val MIN_DIFFERENCE = 0.1f
        /** Where a control's range is first sampled, as shares of its limit. */
        private val PROBES = floatArrayOf(0.25f, 0.6f, 1f)
        private const val REFINEMENTS = 3
        private const val MIX_LIMIT = 24f
        private const val MIX_BANDS = 3
    }
}
