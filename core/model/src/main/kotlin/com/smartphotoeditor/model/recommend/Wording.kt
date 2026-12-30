package com.smartphotoeditor.model.recommend

import com.smartphotoeditor.model.Adjustment
import com.smartphotoeditor.model.HslBand
import com.smartphotoeditor.model.HslShift
import kotlin.math.roundToInt

/** Plain-language text for a suggestion, quoting what changed in the trial render. */
internal object Wording {

    class Text(val name: String, val issue: String, val explanation: String)

    private fun level(value: Float) = (value * 100).roundToInt()

    fun of(
        kind: RecommendationKind,
        adjustments: Map<Adjustment, Float>,
        hsl: Map<HslBand, HslShift>,
        before: RenderStats,
        after: RenderStats,
    ): Text {
        val b = before.image
        val a = after.image
        fun up(adjustment: Adjustment) = (adjustments[adjustment] ?: 0f) > 0f
        return when (kind) {
            RecommendationKind.EXPOSURE -> if (up(Adjustment.EXPOSURE)) Text(
                "Brighten exposure", "The photo sits dark",
                "Lifts the whole picture. Middle brightness goes from ${level(b.median)} to ${level(a.median)} out of 100.",
            ) else Text(
                "Lower exposure", "The photo sits bright",
                "Darkens the whole picture. Middle brightness goes from ${level(b.median)} to ${level(a.median)} out of 100.",
            )
            RecommendationKind.WHITE_BALANCE -> Text(
                if (up(Adjustment.TEMPERATURE)) "Warm the white balance" else "Cool the white balance",
                if (up(Adjustment.TEMPERATURE)) "Colors may lean blue" else "Colors may lean yellow",
                "Eases the tint without removing it all. If the light really was that color, leave this off.",
            )
            RecommendationKind.COLOR_CAST -> Text(
                "Neutralize color cast",
                if (up(Adjustment.TINT)) "Colors may lean green" else "Colors may lean magenta",
                "Shifts the green and magenta balance toward neutral. Leave it off if the tint is intended.",
            )
            RecommendationKind.HIGHLIGHTS -> Text(
                "Recover highlights", "Bright areas are close to white",
                "Brings back texture in bright areas. Parts that are already pure white stay white.",
            )
            RecommendationKind.SHADOWS -> Text(
                "Open shadows", "Dark areas hide detail",
                "Lifts dark areas while leaving the bright ones largely as they are.",
            )
            RecommendationKind.LEVELS -> Text(
                "Set black and white points", "The darkest and brightest tones fall short",
                "Stretches the tones from ${level(b.p005)}–${level(b.p995)} to ${level(a.p005)}–${level(a.p995)} out of 100.",
            )
            RecommendationKind.TONAL_BALANCE -> Text(
                "Balance midtones",
                if (up(Adjustment.BRIGHTNESS)) "Midtones are heavy" else "Midtones are pale",
                "Moves the middle tones and keeps black and white where they are.",
            )
            RecommendationKind.CONTRAST -> if (up(Adjustment.CONTRAST)) Text(
                "Add contrast", "Tones are bunched together",
                "Separates lights from darks for more depth.",
            ) else Text(
                "Soften contrast", "Lights and darks are very far apart",
                "Pulls the extremes toward the middle.",
            )
            RecommendationKind.VIBRANCE -> Text(
                "Enrich muted color", "Colors are quiet",
                "Raises the weaker colors first and goes easy on skin tones.",
            )
            RecommendationKind.SATURATION -> Text(
                "Calm saturation", "Some colors are so strong they lose texture",
                "Lowers color strength a little across the photo.",
            )
            RecommendationKind.COLOR_MIX -> {
                val calmed = hsl.filterValues { it.saturation < 0 }.keys.joinToString(" and ") { it.label.lowercase() }
                val lifted = hsl.filterValues { it.saturation > 0 }.keys.joinToString(" and ") { it.label.lowercase() }
                val parts = listOfNotNull(
                    "Calms $calmed".takeIf { calmed.isNotEmpty() },
                    "enriches $lifted".takeIf { lifted.isNotEmpty() },
                )
                Text(
                    "Tune individual colors",
                    if (lifted.isEmpty()) "Very strong $calmed" else "Pale $lifted",
                    parts.joinToString(", and ").replaceFirstChar { it.uppercase() } + ". Other colors are left alone.",
                )
            }
            RecommendationKind.CLARITY -> Text(
                "Add clarity", "Texture looks flat",
                "Raises local contrast so surfaces have more definition.",
            )
            RecommendationKind.NOISE_REDUCTION -> Text(
                "Reduce noise", "Smooth areas look grainy",
                "Smooths grain and color speckles. Judge the finest detail in an export.",
            )
            RecommendationKind.SHARPENING -> Text(
                "Sharpen", "Edges are slightly soft",
                "Firms up edges without boosting flat areas. It cannot fix missed focus.",
            )
            // Only looks write effects, and they are worded by [styled].
            RecommendationKind.VIGNETTE, RecommendationKind.FADE -> styled(adjustments, hsl)
        }
    }

    /** A part of a look: it says what moves, since nothing was wrong to begin with. */
    fun styled(adjustments: Map<Adjustment, Float>, hsl: Map<HslBand, HslShift>): Text {
        if (hsl.isNotEmpty()) {
            val bands = hsl.keys.joinToString(" and ") { it.label.lowercase() }
            return Text(
                "Tune ${bands}s", "Colors taken from this photo",
                "Changes the strength and depth of the ${bands}s. Other colors are left alone.",
            )
        }
        val up = adjustments.values.first() > 0f
        val (name, effect) = when (adjustments.keys.first()) {
            Adjustment.EXPOSURE, Adjustment.BRIGHTNESS ->
                if (up) "Brighter" to "Lifts the whole picture." else "Darker" to "Takes the whole picture down."
            Adjustment.CONTRAST ->
                if (up) "More contrast" to "Pushes lights and darks apart." else "Softer contrast" to "Draws lights and darks together."
            Adjustment.HIGHLIGHTS ->
                if (up) "Lift highlights" to "Raises the bright areas." else "Calm highlights" to "Holds back the bright areas."
            Adjustment.SHADOWS ->
                if (up) "Lift shadows" to "Shows more in the dark areas." else "Deepen shadows" to "Makes the dark areas heavier."
            Adjustment.WHITES, Adjustment.BLACKS ->
                "Shape the ends" to "Moves the darkest and brightest tones."
            Adjustment.TEMPERATURE ->
                if (up) "Warmer light" to "Moves the whole picture toward amber." else "Cooler light" to "Moves the whole picture toward blue."
            Adjustment.TINT -> "Shift tint" to "Balances green against magenta."
            Adjustment.SATURATION ->
                if (up) "Stronger color" to "Raises every color." else "Quieter color" to "Lowers every color."
            Adjustment.VIBRANCE ->
                if (up) "Enrich muted color" to "Raises the weaker colors most." else "Mute color" to "Lowers the weaker colors most."
            Adjustment.CLARITY ->
                if (up) "More texture" to "Raises local contrast." else "Softer texture" to "Smooths local contrast."
            Adjustment.SHARPNESS -> "Sharpen" to "Firms up edges."
            Adjustment.NOISE_REDUCTION -> "Reduce noise" to "Smooths grain and color speckles."
            Adjustment.VIGNETTE -> "Shade the edges" to "Darkens the corners to hold the eye."
            Adjustment.FADE -> "Faded blacks" to "Lifts black toward grey."
            Adjustment.GRAIN -> "Film grain" to "Adds texture."
        }
        return Text(name, "Part of this look", effect)
    }
}
