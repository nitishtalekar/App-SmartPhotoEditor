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
 * Finds corrections by trying them. For each [RecommendationKind] in turn it renders several
 * strengths on top of what has already been accepted, scores the pictures, refines around the
 * best, and keeps it only if it clearly helps the problem that kind addresses. Running in order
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

        val isEmpty get() = adjustments.isEmpty() && hsl.isEmpty()

        /** No single suggestion moves a control further than a careful editor usually would. */
        fun limited(reach: Float) = Change(
            adjustments.mapValues { (a, v) ->
                val limit = a.coerce(LIMITS.getValue(a) * reach)
                v.coerceIn(-limit, limit)
            },
            hsl,
        )

        fun on(state: EditState): EditState =
            Composer.add(state, Recommendation(RecommendationKind.EXPOSURE, "", "", "", adjustments, hsl, 0f), 1f)
    }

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
        val plans = mutableListOf<Plan>()
        for (look in Look.entries) {
            if (look == Look.COLOR && intent.monochrome) continue
            val plan = plan(Style.of(look), intent, analysis, current)
            val distinct = plans.none { distance(it, plan) < MIN_DIFFERENCE }
            if (look == Look.SUGGESTED || (plan.items.isNotEmpty() && distinct)) {
                plans += plan
                emit(Suggestions(plans.toList(), finished = false, rendered))
            }
        }
        emit(Suggestions(plans.toList(), finished = true, rendered))
    }

    private suspend fun plan(style: Style, intent: Intent, profile: ImageProfile, base: EditState): Plan {
        val start = stats(base)
        val scorer = Scorer(style, intent, start, base)
        var state = base
        val items = mutableListOf<Recommendation>()
        for (kind in order(intent)) {
            if (kind !in style.kinds || items.any { it.kind == kind }) continue
            val before = stats(state)
            if (!applies(kind, intent, profile, style, before)) continue
            val primary = goals(kind)
            val problem = primary.sumOf { scorer.penalty(it, before).toDouble() }.toFloat()
            if (problem < MIN_PROBLEM) continue

            val coarse = candidates(kind, before, intent).map { it.scaled(style.reach).limited(style.reach) }.filterNot { it.isEmpty }
            var best: Change? = null
            var bestCost = scorer.cost(before, state)
            var bestStats = before
            suspend fun consider(change: Change) {
                val edit = change.on(state)
                if (edit == state) return
                val result = stats(edit)
                val cost = scorer.cost(result, edit)
                if (cost < bestCost) {
                    best = change
                    bestCost = cost
                    bestStats = result
                }
            }
            val originalCost = bestCost
            coarse.forEach { consider(it) }
            val found = best ?: continue
            consider(found.scaled(0.75f))
            consider(found.scaled(1.25f).limited(style.reach))
            val chosen = best ?: continue

            val remaining = primary.sumOf { scorer.penalty(it, bestStats).toDouble() }.toFloat()
            val solved = problem - remaining
            // A severe problem is worth improving even when the limits only allow part of the way.
            val needed = (problem * 0.15f).coerceIn(MIN_SOLVED, MAX_NEEDED)
            if (solved < needed || originalCost - bestCost < MIN_GAIN) continue

            val next = chosen.on(state)
            items += describe(kind, delta(state, next), relevance(kind, intent, problem, solved), before, bestStats)
            state = next
        }
        return Plan(style.look, backOff(base, items, scorer))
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
    }

    private fun applies(
        kind: RecommendationKind, intent: Intent, profile: ImageProfile, style: Style, now: RenderStats,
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
            val widest = if (style.look == Look.DETAIL) 3f else 2.5f
            val crispest = if (style.look == Look.DETAIL) 0.7f else 1f
            width != null && width > crispest && width < widest && now.detail.noise < 6f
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

    private fun candidates(kind: RecommendationKind, now: RenderStats, intent: Intent): List<Change> {
        fun steps(adjustment: Adjustment, vararg values: Float) = values.map { Change(mapOf(adjustment to it)) }
        return when (kind) {
            RecommendationKind.EXPOSURE ->
                steps(Adjustment.EXPOSURE, -0.7f, -0.45f, -0.3f, -0.15f, 0.15f, 0.3f, 0.5f, 0.8f, 1.2f)
            RecommendationKind.WHITE_BALANCE ->
                steps(Adjustment.TEMPERATURE, -28f, -20f, -12f, -6f, 6f, 12f, 20f, 28f)
            RecommendationKind.COLOR_CAST -> steps(Adjustment.TINT, -14f, -9f, -5f, 5f, 9f, 14f)
            RecommendationKind.HIGHLIGHTS -> steps(Adjustment.HIGHLIGHTS, -18f, -30f, -45f, -60f)
            RecommendationKind.SHADOWS -> steps(Adjustment.SHADOWS, 12f, 22f, 34f, 48f)
            RecommendationKind.LEVELS -> buildList {
                for (white in floatArrayOf(0f, 10f, 22f, 36f)) {
                    for (black in floatArrayOf(0f, -10f, -22f, -36f)) {
                        add(Change(mapOf(Adjustment.WHITES to white, Adjustment.BLACKS to black)))
                    }
                }
            }
            RecommendationKind.TONAL_BALANCE -> steps(Adjustment.BRIGHTNESS, -16f, -8f, 8f, 16f)
            RecommendationKind.CONTRAST -> steps(Adjustment.CONTRAST, -18f, -9f, 9f, 17f, 26f, 36f)
            RecommendationKind.VIBRANCE -> steps(Adjustment.VIBRANCE, 8f, 14f, 21f, 28f)
            RecommendationKind.SATURATION -> steps(Adjustment.SATURATION, -5f, -10f, -16f)
            RecommendationKind.COLOR_MIX -> mixCandidates(now.image, intent)
            RecommendationKind.CLARITY -> steps(Adjustment.CLARITY, 5f, 9f, 13f, 18f)
            RecommendationKind.NOISE_REDUCTION -> steps(Adjustment.NOISE_REDUCTION, 18f, 32f, 48f, 66f)
            RecommendationKind.SHARPENING -> steps(Adjustment.SHARPNESS, 10f, 18f, 27f, 36f)
        }.map { if (it.adjustments.values.all { v -> v == 0f } && it.hsl.isEmpty()) Change() else it }
    }

    /** Calms bands that are nearly pure and lifts pale sky or foliage, at three strengths. */
    private fun mixCandidates(image: ImageStats, intent: Intent): List<Change> {
        if (intent.monochrome) return emptyList()
        fun direction(band: HslBand): Float {
            val i = band.ordinal
            if (image.bandFraction[i] < 0.06f) return 0f
            val saturation = image.bandSaturation[i]
            return when {
                saturation > 0.8f -> -1f
                (band == HslBand.GREEN || band == HslBand.AQUA || band == HslBand.BLUE) && saturation in 0.15f..0.45f -> 1f
                else -> 0f
            }
        }
        val directions = HslBand.entries.associateWith(::direction).filterValues { it != 0f }
        if (directions.isEmpty()) return emptyList()
        return floatArrayOf(8f, 14f, 22f).map { amount ->
            Change(hsl = directions.mapValues { HslShift(saturation = it.value * amount) })
        }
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
        val wording = Wording.of(kind, change.adjustments, change.hsl, before, after)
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
        const val VERSION = 2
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
    }
}
