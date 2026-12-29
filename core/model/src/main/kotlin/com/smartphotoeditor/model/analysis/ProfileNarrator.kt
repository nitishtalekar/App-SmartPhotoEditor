package com.smartphotoeditor.model.analysis

import com.smartphotoeditor.model.HslBand
import java.util.Locale
import kotlin.math.roundToInt

/** Plain-language wording for a profile. Inferences are always phrased as possibilities. */
object ProfileNarrator {

    fun summary(profile: ImageProfile): String {
        val l = profile.measurements.lighting
        val tone = when {
            l.median < 0.25f -> "a dark photo"
            l.median > 0.7f -> "a bright photo"
            else -> "a photo with mostly middle tones"
        }
        val contrast = when {
            l.spread < 0.38f -> "gentle contrast"
            l.spread > 0.75f -> "strong contrast"
            else -> "moderate contrast"
        }
        val color = when {
            profile.has(Characteristic.MONOCHROME) -> "almost no color"
            profile.has(Characteristic.MUTED) -> "muted color"
            profile.has(Characteristic.VIVID) -> "vivid color"
            else -> "natural-strength color"
        }
        return "This is $tone with $contrast and $color."
    }

    fun name(characteristic: Characteristic): String = when (characteristic) {
        Characteristic.LOW_LIGHT -> "Low light"
        Characteristic.FLAT_LIGHT -> "Flat lighting"
        Characteristic.HIGH_CONTRAST -> "High contrast"
        Characteristic.BACKLIT -> "Possibly backlit"
        Characteristic.WARM -> "Warm tones"
        Characteristic.COOL -> "Cool tones"
        Characteristic.MONOCHROME -> "Monochrome"
        Characteristic.MUTED -> "Muted color"
        Characteristic.VIVID -> "Vivid color"
    }

    fun title(issue: Issue): String = when (issue) {
        Issue.HIGHLIGHT_CLIPPING -> "Blown highlights"
        Issue.SHADOW_CLIPPING -> "Solid black areas"
        Issue.DARK_EXPOSURE -> "May be darker than intended"
        Issue.BRIGHT_EXPOSURE -> "May be brighter than intended"
        Issue.LOW_CONTRAST -> "Narrow tonal range"
        Issue.COLOR_CAST -> "Color cast"
        Issue.CHANNEL_CLIPPING -> "Very strong color is losing detail"
        Issue.SOFT_DETAIL -> "Soft detail"
        Issue.NOISE -> "Visible noise"
        Issue.HAZE -> "Haze"
    }

    fun explanation(finding: Finding<Issue>): String {
        fun value(measure: Measure) = finding.evidence.find { it.measure == measure }?.value ?: 0f
        return when (finding.kind) {
            Issue.HIGHLIGHT_CLIPPING ->
                "${percent(value(Measure.HIGHLIGHT_CLIPPED))} of the photo is pure white, with no detail to recover there. " +
                    "That is normal for lamps, the sun or reflections."
            Issue.SHADOW_CLIPPING ->
                "${percent(value(Measure.SHADOW_CLIPPED))} of the photo is pure black. " +
                    "That may be intended for silhouettes or night skies."
            Issue.DARK_EXPOSURE ->
                "Most tones are dark and nothing reaches bright white. If this is a night or moody scene, that is expected."
            Issue.BRIGHT_EXPOSURE ->
                "Most tones are light and there are no real darks. Snow, fog and high-key shots naturally look like this."
            Issue.LOW_CONTRAST ->
                "The photo does not use the full range from black to white. This can be a soft, deliberate look."
            Issue.COLOR_CAST ->
                "The colors lean ${castName(value(Measure.CAST_A), value(Measure.CAST_B))}. " +
                    "This could be the light itself, such as a sunset or indoor lamps, or the subject's own color."
            Issue.CHANNEL_CLIPPING ->
                "A color channel is at its maximum in ${percent(value(Measure.CHANNEL_CLIPPED))} of the photo, " +
                    "so texture in those colors may be flattened."
            Issue.SOFT_DETAIL ->
                "Even the crispest edges are soft. This can be missed focus, movement, or a subject without hard edges."
            Issue.NOISE ->
                "Smooth areas show grain or color speckling. Fine natural texture can also read as noise."
            Issue.HAZE ->
                "Dark areas are lifted and colors are weak, as haze or mist would cause. Pale scenes look similar."
        }
    }

    private fun castName(a: Float, b: Float): String {
        val warmth = when { b > 3f -> "yellow"; b < -3f -> "blue"; else -> null }
        val tint = when { a > 3f -> "magenta"; a < -3f -> "green"; else -> null }
        return listOfNotNull(warmth, tint).joinToString(" and ").ifEmpty { "slightly off neutral" }
    }

    /** The overall character of the colours, from how much of the frame each hue covers. */
    fun palette(color: ColorMetrics): String {
        val coloured = color.hueBands.sumOf { it.fraction.toDouble() }.toFloat()
        if (color.meanChroma < 4f) return "Black, white and gray"
        if (coloured < 0.25f) return "Mostly neutral"
        val main = color.hueBands.filter { it.fraction > coloured * 0.12f }.sortedByDescending { it.fraction }
        fun share(vararg bands: HslBand) =
            color.hueBands.filter { it.band in bands }.sumOf { it.fraction.toDouble() }.toFloat() / coloured
        return when {
            main.size == 1 -> "Mostly ${main[0].band.label.lowercase()}"
            main.size == 2 -> "Mainly ${main[0].band.label.lowercase()} and ${main[1].band.label.lowercase()}"
            share(HslBand.RED, HslBand.ORANGE, HslBand.YELLOW, HslBand.MAGENTA) > 0.8f -> "Warm hues"
            share(HslBand.GREEN, HslBand.AQUA, HslBand.BLUE, HslBand.PURPLE) > 0.8f -> "Cool hues"
            else -> "A mix of warm and cool hues"
        }
    }

    fun sharpness(detail: DetailMetrics): String {
        val width = detail.sharpestEdgeWidth ?: return "Too few edges to judge"
        return when {
            width > 2.5f -> "Soft"
            width > 1.7f -> "Slightly soft"
            detail.sharpArea < 0.4f -> "Crisp in places"
            else -> "Crisp"
        }
    }

    fun noise(detail: DetailMetrics): String = when {
        detail.noiseReliability <= 0.2f -> "Hard to judge"
        detail.lumaNoise > 7f || detail.chromaNoise > 6f -> "Strong"
        detail.lumaNoise > 3.5f || detail.chromaNoise > 3f -> "Some"
        else -> "Low"
    }

    fun contrast(lighting: LightingMetrics): String = when {
        lighting.spread < 0.38f -> "Gentle"
        lighting.spread > 0.75f -> "Strong"
        else -> "Moderate"
    }

    fun saturation(color: ColorMetrics): String = when {
        color.meanChroma < 4f -> "Almost none"
        color.meanChroma < 14f -> "Muted"
        color.meanChroma > 42f || color.highlySaturated > 0.3f -> "Vivid"
        else -> "Natural strength"
    }

    fun confidence(value: Float): String = when {
        value >= 0.7f -> "Likely"
        value >= 0.45f -> "Possible"
        else -> "Uncertain"
    }

    fun label(measure: Measure): String = when (measure) {
        Measure.MEDIAN -> "Median brightness"
        Measure.P99 -> "Brightest 1% starts at"
        Measure.P01 -> "Darkest 1% ends at"
        Measure.SPREAD -> "Tonal spread"
        Measure.LOCAL_CONTRAST -> "Local contrast"
        Measure.CENTER_MEDIAN -> "Brightness in the center"
        Measure.SURROUND_MEDIAN -> "Brightness around it"
        Measure.HIGHLIGHT_CLIPPED -> "Pure white"
        Measure.SHADOW_CLIPPED -> "Pure black"
        Measure.BLACK_POINT -> "Black point"
        Measure.WHITE_POINT -> "White point"
        Measure.CHANNEL_CLIPPED -> "Clipped in one channel"
        Measure.CHROMA -> "Mean chroma"
        Measure.HIGHLY_SATURATED -> "Highly saturated area"
        Measure.AVERAGE_A -> "Average a* (green to magenta)"
        Measure.AVERAGE_B -> "Average b* (blue to yellow)"
        Measure.CAST_A -> "Light estimate a*"
        Measure.CAST_B -> "Light estimate b*"
        Measure.NEAR_NEUTRAL -> "Near-gray area"
        Measure.SHARPEST_EDGE -> "Sharpest edge width"
        Measure.LUMA_NOISE -> "Brightness noise"
        Measure.CHROMA_NOISE -> "Color noise"
        Measure.DARK_CHANNEL -> "Dark channel"
    }

    fun format(measure: Measure, value: Float): String = when (measure) {
        Measure.HIGHLIGHT_CLIPPED, Measure.SHADOW_CLIPPED, Measure.CHANNEL_CLIPPED,
        Measure.HIGHLY_SATURATED, Measure.NEAR_NEUTRAL -> percent(value)
        Measure.CHROMA, Measure.AVERAGE_A, Measure.AVERAGE_B, Measure.CAST_A, Measure.CAST_B -> decimal(value)
        Measure.SHARPEST_EDGE -> "${decimal(value)} px"
        Measure.LUMA_NOISE, Measure.CHROMA_NOISE -> "${decimal(value)} levels"
        else -> level(value)
    }

    fun percent(fraction: Float): String = when {
        fraction <= 0f -> "0%"
        fraction < 0.001f -> "under 0.1%"
        fraction < 0.1f -> "${decimal(fraction * 100)}%"
        else -> "${(fraction * 100).roundToInt()}%"
    }

    /** A 0..1 level shown on the familiar 0..100 scale. */
    fun level(value: Float): String = (value * 100).roundToInt().toString()

    fun decimal(value: Float): String = String.format(Locale.US, "%.1f", value)
}
