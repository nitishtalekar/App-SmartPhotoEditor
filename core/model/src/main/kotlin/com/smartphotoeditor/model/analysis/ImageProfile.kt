package com.smartphotoeditor.model.analysis

import com.smartphotoeditor.model.HslBand
import kotlinx.serialization.Serializable

/*
 * The reusable description of one photograph. [LightingMetrics], [ColorMetrics] and
 * [DetailMetrics] are measurements. [Finding]s are inferences drawn from them, each with a
 * confidence and the numbers it rests on. Levels are 0..1 of the encoded sRGB range unless a
 * property says otherwise.
 */

/** Counts over 256 levels. */
@Serializable
data class Histograms(val luma: List<Int>, val red: List<Int>, val green: List<Int>, val blue: List<Int>)

@Serializable
data class Percentiles(
    val p005: Float, val p01: Float, val p05: Float, val p25: Float, val p50: Float,
    val p75: Float, val p95: Float, val p99: Float, val p995: Float,
)

/** Share of pixels in five luminance ranges; the five sum to one. */
@Serializable
data class TonalZones(val blacks: Float, val shadows: Float, val midtones: Float, val highlights: Float, val whites: Float)

@Serializable
data class LightingMetrics(
    val histograms: Histograms,
    val mean: Float,
    val median: Float,
    val percentiles: Percentiles,
    val zones: TonalZones,
    val highlightClipped: Float,
    val shadowClipped: Float,
    val blackPoint: Float,
    val whitePoint: Float,
    /** Stops between black and white point in the file's linear values, not the scene's range. */
    val dynamicRangeStops: Float,
    /** Standard deviation of luminance. */
    val contrast: Float,
    /** 95th minus 5th percentile. */
    val spread: Float,
    /** Median standard deviation inside small blocks. */
    val localContrast: Float,
    val centerMedian: Float,
    val surroundMedian: Float,
)

/** A colour in CIE Lab a* (green to magenta) and b* (blue to yellow). */
@Serializable
data class Chromaticity(val a: Float, val b: Float)

@Serializable
data class ChannelClipping(
    val redHigh: Float, val greenHigh: Float, val blueHigh: Float,
    val redLow: Float, val greenLow: Float, val blueLow: Float,
) {
    val worstHigh: Float get() = maxOf(redHigh, greenHigh, blueHigh)
}

/** [fraction] is of all pixels; [saturation] and [luminance] are means within the band. */
@Serializable
data class HueBand(val band: HslBand, val fraction: Float, val saturation: Float, val luminance: Float)

@Serializable
data class Swatch(val argb: Int, val fraction: Float)

@Serializable
data class ColorMetrics(
    /** HSV saturation of pixels that are not near black. */
    val meanSaturation: Float,
    /** Ten equal bins of that saturation, as shares. */
    val saturationBins: List<Float>,
    val highlySaturated: Float,
    /** Mean CIE Lab chroma, 0 for grey. */
    val meanChroma: Float,
    val average: Chromaticity,
    /** Linear-light channel means relative to green. */
    val redToGreen: Float,
    val blueToGreen: Float,
    /** Share of mid-toned pixels close to grey. */
    val nearNeutral: Float,
    /** Three independent estimates of the colour of the light. */
    val greyWorld: Chromaticity,
    val greyEdge: Chromaticity,
    /** Null when too few unclipped bright pixels exist. */
    val brightPatch: Chromaticity?,
    /** Correlated colour temperature of the grey-edge estimate; null if far from daylight hues. */
    val estimatedKelvin: Int?,
    val clipping: ChannelClipping,
    val hueBands: List<HueBand>,
    val palette: List<Swatch>,
)

/** Pixel-based values are measured with the long edge reduced to 2048 (never enlarged). */
@Serializable
data class DetailMetrics(
    /** Gaussian blur radius of typical edges, in pixels; null without enough edges. */
    val edgeWidth: Float?,
    /** The same for the crispest fifth of edges. */
    val sharpestEdgeWidth: Float?,
    val edgeCount: Int,
    /** Share of regions containing edges whose edges are crisp. */
    val sharpArea: Float,
    val laplacianVariance: Float,
    /** Noise standard deviation in 8-bit levels, estimated in the smoothest blocks. */
    val lumaNoise: Float,
    val chromaNoise: Float,
    /** 0..1: how smooth the blocks used for noise were, and therefore how far to trust it. */
    val noiseReliability: Float,
    val smoothArea: Float,
    val texturedArea: Float,
    /** Mean dark channel (He et al.); raised by haze, but also by any pale scene. */
    val darkChannel: Float,
    /** Mean gradient on a [GRID_COLUMNS] by [GRID_ROWS] grid, row by row. */
    val detailGrid: List<Float>,
) {
    companion object {
        const val GRID_COLUMNS = 6
        const val GRID_ROWS = 4
    }
}

@Serializable
data class Measurements(
    val sourceWidth: Int,
    val sourceHeight: Int,
    val analysedWidth: Int,
    val analysedHeight: Int,
    val lighting: LightingMetrics,
    val color: ColorMetrics,
    val detail: DetailMetrics,
)

/** Descriptions of how the photo looks. None of them is a fault. */
@Serializable
enum class Characteristic {
    LOW_LIGHT, FLAT_LIGHT, HIGH_CONTRAST, BACKLIT, WARM, COOL, MONOCHROME, MUTED, VIVID
}

/** Things that may or may not be unintended. */
@Serializable
enum class Issue {
    HIGHLIGHT_CLIPPING, SHADOW_CLIPPING, DARK_EXPOSURE, BRIGHT_EXPOSURE, LOW_CONTRAST,
    COLOR_CAST, CHANNEL_CLIPPING, SOFT_DETAIL, NOISE, HAZE
}

@Serializable
enum class Measure {
    MEDIAN, P99, P01, SPREAD, LOCAL_CONTRAST, CENTER_MEDIAN, SURROUND_MEDIAN,
    HIGHLIGHT_CLIPPED, SHADOW_CLIPPED, BLACK_POINT, WHITE_POINT, CHANNEL_CLIPPED,
    CHROMA, HIGHLY_SATURATED, AVERAGE_A, AVERAGE_B, CAST_A, CAST_B, NEAR_NEUTRAL,
    SHARPEST_EDGE, LUMA_NOISE, CHROMA_NOISE, DARK_CHANNEL
}

@Serializable
data class Evidence(val measure: Measure, val value: Float)

@Serializable
data class Finding<T>(val kind: T, val confidence: Float, val evidence: List<Evidence>)

@Serializable
data class ImageProfile(
    val version: Int,
    val measurements: Measurements,
    val characteristics: List<Finding<Characteristic>>,
    val issues: List<Finding<Issue>>,
) {
    fun has(characteristic: Characteristic) = characteristics.any { it.kind == characteristic }
    fun issue(issue: Issue) = issues.find { it.kind == issue }

    companion object {
        /** Raise when any algorithm or threshold changes, so cached profiles are recomputed. */
        const val VERSION = 1
    }
}
