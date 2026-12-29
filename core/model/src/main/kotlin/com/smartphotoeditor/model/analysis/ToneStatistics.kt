package com.smartphotoeditor.model.analysis

import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.sqrt

/** Statistics over 256-level histograms. */
object ToneStatistics {

    fun linear(level: Float): Float =
        if (level <= 0.04045f) level / 12.92f else ((level + 0.055f) / 1.055f).pow(2.4f)

    /** Smallest level (0..1) at or below which [fraction] of the pixels lie. */
    fun percentile(histogram: IntArray, fraction: Float): Float {
        val total = histogram.sumOf { it.toLong() }
        if (total == 0L) return 0f
        val wanted = maxOf(1L, kotlin.math.ceil(total * fraction.toDouble()).toLong())
        var seen = 0L
        for (level in histogram.indices) {
            seen += histogram[level]
            if (seen >= wanted) return level / 255f
        }
        return 1f
    }

    fun percentiles(h: IntArray) = Percentiles(
        percentile(h, 0.005f), percentile(h, 0.01f), percentile(h, 0.05f), percentile(h, 0.25f),
        percentile(h, 0.5f), percentile(h, 0.75f), percentile(h, 0.95f), percentile(h, 0.99f),
        percentile(h, 0.995f),
    )

    fun mean(histogram: IntArray): Float {
        var sum = 0.0
        var total = 0L
        for (level in histogram.indices) {
            sum += level.toDouble() * histogram[level]
            total += histogram[level]
        }
        return if (total == 0L) 0f else (sum / total / 255.0).toFloat()
    }

    fun deviation(histogram: IntArray): Float {
        val mean = mean(histogram) * 255.0
        var sum = 0.0
        var total = 0L
        for (level in histogram.indices) {
            sum += (level - mean) * (level - mean) * histogram[level]
            total += histogram[level]
        }
        return if (total == 0L) 0f else (sqrt(sum / total) / 255.0).toFloat()
    }

    fun share(histogram: IntArray, levels: IntRange): Float {
        val total = histogram.sumOf { it.toLong() }
        return if (total == 0L) 0f else levels.sumOf { histogram[it].toLong() }.toFloat() / total
    }

    fun zones(h: IntArray) = TonalZones(
        share(h, 0..25), share(h, 26..76), share(h, 77..178), share(h, 179..229), share(h, 230..255),
    )

    fun dynamicRangeStops(blackPoint: Float, whitePoint: Float): Float {
        val floor = linear(1f / 255f)
        val ratio = (linear(whitePoint) + floor) / (linear(blackPoint) + floor)
        return (ln(ratio.toDouble()) / ln(2.0)).toFloat().coerceAtLeast(0f)
    }
}
