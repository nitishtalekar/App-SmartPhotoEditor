package com.smartphotoeditor.analysis

import com.smartphotoeditor.model.analysis.Histograms
import com.smartphotoeditor.model.analysis.LightingMetrics
import com.smartphotoeditor.model.analysis.ToneStatistics
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt
import org.opencv.core.Mat

/** Rec. 709 weights on the encoded values, matching the editor's tone controls. */
internal fun luminance(rgb: ByteArray, pixel: Int): Int =
    (rgb.level(pixel * 3) * 2126 + rgb.level(pixel * 3 + 1) * 7152 + rgb.level(pixel * 3 + 2) * 722 + 5000) / 10000

internal object LightingAnalysis {
    private const val BLOCK = 32

    fun measure(image: Mat): LightingMetrics {
        val w = image.cols()
        val h = image.rows()
        val rgb = image.bytes()
        val luma = ByteArray(w * h) { luminance(rgb, it).toByte() }

        val histogram = IntArray(256)
        val red = IntArray(256)
        val green = IntArray(256)
        val blue = IntArray(256)
        val center = IntArray(256)
        val surround = IntArray(256)
        for (y in 0 until h) {
            val middleRow = y >= h / 4 && y < h - h / 4
            for (x in 0 until w) {
                val i = y * w + x
                val v = luma.level(i)
                histogram[v]++
                red[rgb.level(i * 3)]++
                green[rgb.level(i * 3 + 1)]++
                blue[rgb.level(i * 3 + 2)]++
                if (middleRow && x >= w / 4 && x < w - w / 4) center[v]++ else surround[v]++
            }
        }

        val percentiles = ToneStatistics.percentiles(histogram)
        return LightingMetrics(
            histograms = Histograms(histogram.toList(), red.toList(), green.toList(), blue.toList()),
            mean = ToneStatistics.mean(histogram),
            median = percentiles.p50,
            percentiles = percentiles,
            zones = ToneStatistics.zones(histogram),
            highlightClipped = ToneStatistics.share(histogram, 253..255),
            shadowClipped = ToneStatistics.share(histogram, 0..2),
            blackPoint = percentiles.p005,
            whitePoint = percentiles.p995,
            dynamicRangeStops = ToneStatistics.dynamicRangeStops(percentiles.p005, percentiles.p995),
            contrast = ToneStatistics.deviation(histogram),
            spread = percentiles.p95 - percentiles.p05,
            localContrast = localContrast(luma, w, h),
            centerMedian = ToneStatistics.percentile(center, 0.5f),
            surroundMedian = ToneStatistics.percentile(surround, 0.5f),
        )
    }

    private fun localContrast(luma: ByteArray, w: Int, h: Int): Float {
        val block = max(4, min(BLOCK, min(w, h)))
        val deviations = ArrayList<Float>()
        for (top in 0..h - block step block) {
            for (left in 0..w - block step block) {
                var sum = 0L
                var squares = 0L
                for (y in top until top + block) {
                    for (x in left until left + block) {
                        val v = luma.level(y * w + x)
                        sum += v
                        squares += v * v
                    }
                }
                val n = (block * block).toDouble()
                val variance = squares / n - (sum / n) * (sum / n)
                deviations += (sqrt(max(0.0, variance)) / 255.0).toFloat()
            }
        }
        if (deviations.isEmpty()) return 0f
        deviations.sort()
        return deviations[deviations.size / 2]
    }
}
