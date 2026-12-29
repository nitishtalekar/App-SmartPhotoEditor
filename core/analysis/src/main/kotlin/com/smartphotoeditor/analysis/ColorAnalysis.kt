package com.smartphotoeditor.analysis

import com.smartphotoeditor.model.HslBand
import com.smartphotoeditor.model.analysis.ChannelClipping
import com.smartphotoeditor.model.analysis.Chromaticity
import com.smartphotoeditor.model.analysis.ColorMetrics
import com.smartphotoeditor.model.analysis.HueBand
import com.smartphotoeditor.model.analysis.Swatch
import com.smartphotoeditor.model.analysis.ToneStatistics
import kotlin.math.abs
import kotlin.math.cbrt
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import org.opencv.core.Core
import org.opencv.core.CvType
import org.opencv.core.Mat
import org.opencv.core.Size
import org.opencv.core.TermCriteria
import org.opencv.imgproc.Imgproc

internal object ColorAnalysis {
    private const val CLUSTERS = 6
    private const val PALETTE_EDGE = 160
    private const val MERGE_DISTANCE = 12f
    private const val CHROMATIC = 10f

    private val linear = FloatArray(256) { ToneStatistics.linear(it / 255f) }

    fun measure(image: Mat): ColorMetrics = MatScope().use { mats ->
        val rgb = image.bytes()
        val lab = mats.mat().also { Imgproc.cvtColor(image, it, Imgproc.COLOR_RGB2Lab) }.bytes()
        val hsv = mats.mat().also { Imgproc.cvtColor(image, it, Imgproc.COLOR_RGB2HSV_FULL) }.bytes()
        val count = rgb.size / 3

        val saturationBins = IntArray(10)
        var saturationSum = 0.0
        var saturationCount = 0
        var vivid = 0
        var chromaSum = 0.0
        var aSum = 0.0
        var bSum = 0.0
        var neutral = 0
        val channelSum = DoubleArray(3)
        val high = IntArray(3)
        val low = IntArray(3)
        val bandCount = IntArray(HslBand.entries.size)
        val bandSaturation = DoubleArray(HslBand.entries.size)
        val bandLuma = DoubleArray(HslBand.entries.size)
        val brightSum = DoubleArray(3)
        var brightCount = 0
        val brightThreshold = brightThreshold(rgb, count)

        for (i in 0 until count) {
            val l = lab.level(i * 3) * 100f / 255f
            val a = lab.level(i * 3 + 1) - 128f
            val b = lab.level(i * 3 + 2) - 128f
            val chroma = hypot(a, b)
            chromaSum += chroma
            aSum += a
            bSum += b
            if (chroma < 12f && l > 15f && l < 95f) neutral++

            var clipped = false
            for (c in 0..2) {
                val v = rgb.level(i * 3 + c)
                channelSum[c] += linear[v].toDouble()
                if (v >= 254) { high[c]++; clipped = true }
                if (v <= 1) low[c]++
            }

            val value = hsv.level(i * 3 + 2)
            val saturation = hsv.level(i * 3 + 1) / 255f
            if (value > 25) {
                saturationSum += saturation
                saturationCount++
                saturationBins[min(9, (saturation * 10).toInt())]++
                if (saturation > 0.85f && value > 50) vivid++
            }
            if (chroma > CHROMATIC) {
                val band = nearestBand(hsv.level(i * 3) * 360f / 256f)
                bandCount[band]++
                bandSaturation[band] += saturation.toDouble()
                bandLuma[band] += luminance(rgb, i) / 255.0
            }
            if (!clipped && luminance(rgb, i) >= brightThreshold) {
                brightCount++
                for (c in 0..2) brightSum[c] += linear[rgb.level(i * 3 + c)].toDouble()
            }
        }

        val greyWorld = DoubleArray(3) { channelSum[it] / count }
        val greyEdge = greyEdge(rgb, image.cols(), image.rows()) ?: greyWorld
        val fraction = { n: Int -> n.toFloat() / count }

        ColorMetrics(
            meanSaturation = if (saturationCount == 0) 0f else (saturationSum / saturationCount).toFloat(),
            saturationBins = saturationBins.map { if (saturationCount == 0) 0f else it.toFloat() / saturationCount },
            highlySaturated = fraction(vivid),
            meanChroma = (chromaSum / count).toFloat(),
            average = Chromaticity((aSum / count).toFloat(), (bSum / count).toFloat()),
            redToGreen = (channelSum[0] / max(channelSum[1], 1e-6)).toFloat(),
            blueToGreen = (channelSum[2] / max(channelSum[1], 1e-6)).toFloat(),
            nearNeutral = fraction(neutral),
            greyWorld = chromaticity(greyWorld),
            greyEdge = chromaticity(greyEdge),
            brightPatch = if (brightCount < count / 500) null
            else chromaticity(DoubleArray(3) { brightSum[it] / brightCount }),
            estimatedKelvin = kelvin(greyEdge),
            clipping = ChannelClipping(
                fraction(high[0]), fraction(high[1]), fraction(high[2]),
                fraction(low[0]), fraction(low[1]), fraction(low[2]),
            ),
            hueBands = HslBand.entries.mapIndexed { i, band ->
                val n = bandCount[i]
                HueBand(
                    band, fraction(n),
                    if (n == 0) 0f else (bandSaturation[i] / n).toFloat(),
                    if (n == 0) 0f else (bandLuma[i] / n).toFloat(),
                )
            },
            palette = palette(mats, image),
        )
    }

    private fun nearestBand(hue: Float): Int {
        var best = 0
        var distance = 360f
        HslBand.entries.forEachIndexed { i, band ->
            val d = abs(hue - band.centerHue).let { min(it, 360f - it) }
            if (d < distance) {
                distance = d
                best = i
            }
        }
        return best
    }

    private fun brightThreshold(rgb: ByteArray, count: Int): Int {
        val histogram = IntArray(256)
        for (i in 0 until count) histogram[luminance(rgb, i)]++
        return (ToneStatistics.percentile(histogram, 0.95f) * 255).roundToInt()
    }

    /** Grey-edge hypothesis (van de Weijer et al.): the average colour difference is neutral. */
    private fun greyEdge(rgb: ByteArray, w: Int, h: Int): DoubleArray? {
        val sum = DoubleArray(3)
        for (y in 0 until h - 1) {
            for (x in 0 until w - 1) {
                val i = (y * w + x) * 3
                for (c in 0..2) {
                    val here = linear[rgb.level(i + c)]
                    sum[c] += abs(linear[rgb.level(i + 3 + c)] - here) + abs(linear[rgb.level(i + w * 3 + c)] - here)
                }
            }
        }
        // A flat image has no edges to learn from.
        return sum.takeIf { total -> total.all { it / (w * h) > 1e-4 } }
    }

    private fun xyz(rgb: DoubleArray) = doubleArrayOf(
        0.4124 * rgb[0] + 0.3576 * rgb[1] + 0.1805 * rgb[2],
        0.2126 * rgb[0] + 0.7152 * rgb[1] + 0.0722 * rgb[2],
        0.0193 * rgb[0] + 0.1192 * rgb[1] + 0.9505 * rgb[2],
    )

    /** Lab a*b* of a linear colour scaled to a mid-grey brightness, so only its hue matters. */
    private fun chromaticity(rgb: DoubleArray): Chromaticity {
        val (x, y, z) = xyz(rgb)
        if (y <= 1e-6) return Chromaticity(0f, 0f)
        val scale = 0.2815 / y // Y of L* = 60
        fun f(t: Double) = if (t > 0.008856) cbrt(t) else 7.787 * t + 16.0 / 116.0
        val fx = f(x * scale / 0.95047)
        val fy = f(y * scale)
        val fz = f(z * scale / 1.08883)
        return Chromaticity((500 * (fx - fy)).toFloat(), (200 * (fy - fz)).toFloat())
    }

    /** McCamy's approximation, valid near the daylight locus only. */
    private fun kelvin(rgb: DoubleArray): Int? {
        val (x, y, z) = xyz(rgb)
        val total = x + y + z
        if (total <= 1e-6) return null
        val cx = x / total
        val cy = y / total
        val n = (cx - 0.3320) / (0.1858 - cy)
        val cct = 449 * n.pow(3) + 3525 * n.pow(2) + 6823.3 * n + 5520.33
        val tint = abs(chromaticity(rgb).a)
        return if (cct in 2000.0..12000.0 && tint < 15f) (cct / 100).roundToInt() * 100 else null
    }

    private fun palette(mats: MatScope, image: Mat): List<Swatch> {
        val scale = min(1.0, PALETTE_EDGE.toDouble() / max(image.cols(), image.rows()))
        val small = mats.mat()
        Imgproc.resize(
            image, small,
            Size(max(1.0, image.cols() * scale), max(1.0, image.rows() * scale)), 0.0, 0.0, Imgproc.INTER_AREA,
        )
        val labFloat = mats.mat()
        val unit = mats.mat().also { small.convertTo(it, CvType.CV_32F, 1.0 / 255) }
        Imgproc.cvtColor(unit, labFloat, Imgproc.COLOR_RGB2Lab)
        val samples = mats.add(labFloat.reshape(3, labFloat.total().toInt()))
        val labels = mats.mat()
        val centers = mats.mat()
        Core.setRNGSeed(7) // Same photo, same palette.
        val k = min(CLUSTERS, samples.rows())
        Core.kmeans(
            samples, k, labels, TermCriteria(TermCriteria.EPS + TermCriteria.COUNT, 30, 0.2), 3,
            Core.KMEANS_PP_CENTERS, centers,
        )
        val assigned = IntArray(samples.rows()).also { labels.get(0, 0, it) }
        val middle = centers.floats()
        val sizes = IntArray(k)
        assigned.forEach { sizes[it]++ }

        class Cluster(val lab: FloatArray, var size: Int)
        val merged = ArrayList<Cluster>()
        for (i in (0 until k).sortedByDescending { sizes[it] }) {
            if (sizes[i] == 0) continue
            val lab = floatArrayOf(middle[i * 3], middle[i * 3 + 1], middle[i * 3 + 2])
            val near = merged.find {
                val dl = it.lab[0] - lab[0]
                val da = it.lab[1] - lab[1]
                val db = it.lab[2] - lab[2]
                dl * dl + da * da + db * db < MERGE_DISTANCE * MERGE_DISTANCE
            }
            if (near == null) merged += Cluster(lab, sizes[i])
            else {
                val total = near.size + sizes[i]
                for (c in 0..2) near.lab[c] = (near.lab[c] * near.size + lab[c] * sizes[i]) / total
                near.size = total
            }
        }

        val labMat = mats.add(Mat(1, merged.size, CvType.CV_32FC3))
        merged.forEachIndexed { i, cluster -> labMat.put(0, i, cluster.lab) }
        val back = mats.mat().also { Imgproc.cvtColor(labMat, it, Imgproc.COLOR_Lab2RGB) }.floats()
        fun channel(v: Float) = (v * 255).roundToInt().coerceIn(0, 255)
        return merged.mapIndexed { i, cluster ->
            val argb = (0xFF shl 24) or (channel(back[i * 3]) shl 16) or (channel(back[i * 3 + 1]) shl 8) or
                channel(back[i * 3 + 2])
            Swatch(argb, cluster.size.toFloat() / samples.rows())
        }.filter { it.fraction >= 0.01f }.sortedByDescending { it.fraction }
    }
}
