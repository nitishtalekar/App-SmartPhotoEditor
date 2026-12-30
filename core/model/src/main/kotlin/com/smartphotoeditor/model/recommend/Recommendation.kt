package com.smartphotoeditor.model.recommend

import com.smartphotoeditor.model.Adjustment
import com.smartphotoeditor.model.EditState
import com.smartphotoeditor.model.HslBand
import com.smartphotoeditor.model.HslShift
import kotlinx.serialization.Serializable

/** Declared in the order corrections are searched: exposure first, detail last. */
@Serializable
enum class RecommendationKind {
    EXPOSURE, WHITE_BALANCE, COLOR_CAST, HIGHLIGHTS, SHADOWS, LEVELS, TONAL_BALANCE, CONTRAST,
    VIBRANCE, SATURATION, COLOR_MIX, CLARITY, NOISE_REDUCTION, SHARPENING,
    /** Effects belong to looks only; no correction is searched for them. */
    VIGNETTE, FADE,
}

/**
 * One suggested correction. [adjustments] and [hsl] are changes relative to the edit the
 * suggestion was evaluated on, at full (100%) strength. No two kinds write the same parameter,
 * so any selection can be combined without one transformation fighting another.
 */
@Serializable
data class Recommendation(
    val kind: RecommendationKind,
    val name: String,
    val issue: String,
    val explanation: String,
    val adjustments: Map<Adjustment, Float> = emptyMap(),
    val hsl: Map<HslBand, HslShift> = emptyMap(),
    /** 0..1: how much the rendered evidence supports it. Not a probability of being liked. */
    val relevance: Float,
)

@Serializable
enum class Look(val label: String, val description: String) {
    SUGGESTED("Suggested", "The corrections this photo's measurements support"),
    BRIGHT("Bright", "Light and open, with soft contrast"),
    DEEP("Dramatic", "Darker, with strong contrast and a shaded edge"),
    COLOR("Vivid", "Richer color, led by this photo's palette"),
    WARM("Warm", "Amber light with gentle shadows"),
    COOL("Cool", "Clean, blue-leaning light"),
    SOFT("Matte", "Faded blacks and quiet color"),
    CRISP("Crisp", "Texture, clarity and clean edges"),
}

@Serializable
data class Plan(val look: Look, val items: List<Recommendation>)

/** What the user has chosen from the plans. Everything here is off until asked for. */
@Serializable
data class Selection(
    val look: Look = Look.SUGGESTED,
    val enabled: Set<RecommendationKind> = emptySet(),
    val intensity: Map<RecommendationKind, Float> = emptyMap(),
) {
    fun intensity(kind: RecommendationKind): Float = intensity[kind] ?: 1f

    companion object {
        const val MAX_INTENSITY = 1.5f
    }
}

object Composer {

    /** [base] with the enabled items of [plan] added at their chosen strength. */
    fun compose(base: EditState, plan: Plan?, selection: Selection): EditState {
        var state = base
        plan?.items?.filter { it.kind in selection.enabled }?.forEach {
            state = add(state, it, selection.intensity(it.kind))
        }
        return state
    }

    fun add(state: EditState, item: Recommendation, strength: Float): EditState {
        var next = state
        for ((adjustment, delta) in item.adjustments) next = next.with(adjustment, next[adjustment] + delta * strength)
        for ((band, delta) in item.hsl) {
            val current = next.hsl(band)
            next = next.withHsl(
                band,
                HslShift(
                    Math.round(current.hue + delta.hue * strength).toFloat(),
                    Math.round(current.saturation + delta.saturation * strength).toFloat(),
                    Math.round(current.luminance + delta.luminance * strength).toFloat(),
                ),
            )
        }
        return next
    }

    /**
     * Three-way merge that never overwrites manual work. A parameter still holding what was
     * last [written] by a recommendation takes its [composed] value; one the user has since
     * moved keeps [current]. Curves and geometry are never touched.
     */
    fun merge(current: EditState, written: EditState, composed: EditState): EditState {
        var next = current
        for (adjustment in Adjustment.entries) {
            if (current[adjustment] == written[adjustment]) next = next.with(adjustment, composed[adjustment])
        }
        for (band in HslBand.entries) {
            if (current.hsl(band) == written.hsl(band)) next = next.withHsl(band, composed.hsl(band))
        }
        return next
    }

    /** True when the user has moved something this item would set, so the item cannot set it. */
    fun isOverridden(item: Recommendation, current: EditState, written: EditState): Boolean =
        item.adjustments.keys.any { current[it] != written[it] } || item.hsl.keys.any { current.hsl(it) != written.hsl(it) }
}

/** What is kept on disk; [engine] and [analysis] are the versions that produced it. */
@Serializable
data class SavedSuggestions(val engine: Int, val analysis: Int, val session: SmartSession)

/**
 * Suggestions for one photo and what has been done with them. [base] is the edit they were
 * evaluated on; [written] is the last state they produced.
 */
@Serializable
data class SmartSession(
    val base: EditState,
    val written: EditState,
    val plans: List<Plan>,
    val selection: Selection = Selection(),
) {
    val plan: Plan? get() = plans.find { it.look == selection.look }

    /** Applies a new selection to [current], returning the updated session and edit. */
    fun select(current: EditState, next: Selection): Pair<SmartSession, EditState> {
        val composed = Composer.compose(base, plans.find { it.look == next.look }, next)
        return copy(written = composed, selection = next) to Composer.merge(current, written, composed)
    }
}
