package com.smartphotoeditor.model.recommend

import com.smartphotoeditor.model.HslBand
import com.smartphotoeditor.model.analysis.ToneStatistics
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cbrt
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/** A rendered image as ARGB ints. */
class Frame(val width: Int, val height: Int, val argb: IntArray)

/**
 * One rendered candidate: the whole picture at reduced size, plus two pieces at full preview
 * resolution where noise and edges can be seen.
 */
class Rendered(val whole: Frame, val smooth: Frame, val busy: Frame)

/** Tone and colour of a rendered frame. Levels are 0..1 of the encoded range. */
data class ImageStats(
    val median: Float,
    val p005: Float,
    val p05: Float,
    val p95: Float,
    val p995: Float,
    val clippedHigh: Float,
    val clippedLow: Float,
    /** Very bright but not clipped: where highlight detail lives. */
    val nearWhite: Float,
    /** Dark but not solid black: where shadow detail lives. */
    val deepShadow: Float,
    val channelClipped: Float,
    val chroma: Float,
    val oversaturated: Float,
    val meanA: Float,
    val meanB: Float,
    /** Estimated colour of the light (Lab a*, b*), as the analysis estimates it. */
    val castA: Float,
    val castB: Float,
    val localContrast: Float,
    val bandFraction: List<Float>,
    val bandSaturation: List<Float>,
) {
    val spread: Float get() = p95 - p05
    val cast: Float get() = hypot(castA, castB)
}

data class DetailStats(
    /** Luminance noise in 8-bit levels, in the smoothest blocks. */
    val noise: Float,
    val chromaNoise: Float,
    /** How fast the strongest edges fall apart when blurred: higher is crisper. 1 is no edge. */
    val acutance: Float,
    /** Mean gradient of the strongest edges after a slight blur, so grain does not count. */
    val edgeEnergy: Float,
)

data class RenderStats(val image: ImageStats, val detail: DetailStats)

object Statistics {

    private val linear = FloatArray(256) { ToneStatistics.linear(it / 255f) }

    fun of(rendered: Rendered) = RenderStats(image(rendered.whole), detail(rendered.smooth, rendered.busy))

    private fun luma(p: Int) =
        (((p shr 16) and 255) * 2126 + ((p shr 8) and 255) * 7152 + (p and 255) * 722 + 5000) / 10000

    fun image(frame: Frame): ImageStats {
        val w = frame.width
        val h = frame.height
        val count = w * h
        val histogram = IntArray(256)
        val levels = IntArray(count)
        var channelHigh = 0
        var chromaSum = 0.0
        var vivid = 0
        var aSum = 0.0
        var bSum = 0.0
        val channelSum = DoubleArray(3)
        val bandCount = IntArray(HslBand.entries.size)
        val bandSaturation = DoubleArray(HslBand.entries.size)
        val lab = FloatArray(2)

        for (i in 0 until count) {
            val p = frame.argb[i]
            val r = (p shr 16) and 255
            val g = (p shr 8) and 255
            val b = p and 255
            val y = luma(p)
            levels[i] = y
            histogram[y]++
            val hi = maxOf(r, g, b)
            val lo = minOf(r, g, b)
            if (hi >= 254 && y < 253) channelHigh++
            channelSum[0] += linear[r].toDouble()
            channelSum[1] += linear[g].toDouble()
            channelSum[2] += linear[b].toDouble()
            lab(linear[r], linear[g], linear[b], lab)
            val chroma = hypot(lab[0], lab[1])
            chromaSum += chroma
            aSum += lab[0]
            bSum += lab[1]
            val saturation = if (hi == 0) 0f else (hi - lo).toFloat() / hi
            if (saturation > 0.85f && hi > 50) vivid++
            if (chroma > CHROMATIC) {
                val band = nearestBand(hue(r, g, b, hi, lo))
                bandCount[band]++
                bandSaturation[band] += saturation.toDouble()
            }
        }

        val p95Level = (ToneStatistics.percentile(histogram, 0.95f) * 255).toInt()
        val cast = lightColour(frame, levels, channelSum, p95Level)
        return ImageStats(
            median = ToneStatistics.percentile(histogram, 0.5f),
            p005 = ToneStatistics.percentile(histogram, 0.005f),
            p05 = ToneStatistics.percentile(histogram, 0.05f),
            p95 = ToneStatistics.percentile(histogram, 0.95f),
            p995 = ToneStatistics.percentile(histogram, 0.995f),
            clippedHigh = ToneStatistics.share(histogram, 253..255),
            clippedLow = ToneStatistics.share(histogram, 0..2),
            nearWhite = ToneStatistics.share(histogram, 232..252),
            deepShadow = ToneStatistics.share(histogram, 3..56),
            channelClipped = channelHigh.toFloat() / count,
            chroma = (chromaSum / count).toFloat(),
            oversaturated = vivid.toFloat() / count,
            meanA = (aSum / count).toFloat(),
            meanB = (bSum / count).toFloat(),
            castA = cast.first,
            castB = cast.second,
            localContrast = localContrast(levels, w, h),
            bandFraction = bandCount.map { it.toFloat() / count },
            bandSaturation = bandCount.indices.map {
                if (bandCount[it] == 0) 0f else (bandSaturation[it] / bandCount[it]).toFloat()
            },
        )
    }

    private const val CHROMATIC = 10f

    private fun hue(r: Int, g: Int, b: Int, hi: Int, lo: Int): Float {
        val d = (hi - lo).toFloat()
        if (d == 0f) return 0f
        val h = when (hi) {
            r -> ((g - b) / d + 6f) % 6f
            g -> (b - r) / d + 2f
            else -> (r - g) / d + 4f
        }
        return h * 60f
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

    private fun f(t: Float) = if (t > 0.008856f) cbrt(t) else 7.787f * t + 16f / 116f

    /** Writes CIE Lab a*, b* of a linear sRGB colour into [out]. */
    private fun lab(r: Float, g: Float, b: Float, out: FloatArray) {
        val fx = f((0.4124f * r + 0.3576f * g + 0.1805f * b) / 0.95047f)
        val fy = f(0.2126f * r + 0.7152f * g + 0.0722f * b)
        val fz = f((0.0193f * r + 0.1192f * g + 0.9505f * b) / 1.08883f)
        out[0] = 500f * (fx - fy)
        out[1] = 200f * (fy - fz)
    }

    /** Average of gray-world, gray-edge and brightest-pixel estimates, each at mid brightness. */
    private fun lightColour(frame: Frame, levels: IntArray, world: DoubleArray, bright: Int): Pair<Float, Float> {
        val w = frame.width
        val h = frame.height
        val edge = DoubleArray(3)
        val patch = DoubleArray(3)
        var patchCount = 0
        for (y in 0 until h) {
            for (x in 0 until w) {
                val i = y * w + x
                val p = frame.argb[i]
                if (x < w - 1 && y < h - 1) {
                    val right = frame.argb[i + 1]
                    val below = frame.argb[i + w]
                    for (c in 0..2) {
                        val shift = 16 - 8 * c
                        val here = linear[(p shr shift) and 255]
                        edge[c] += (abs(linear[(right shr shift) and 255] - here) +
                            abs(linear[(below shr shift) and 255] - here)).toDouble()
                    }
                }
                if (levels[i] >= bright && levels[i] < 253) {
                    patchCount++
                    for (c in 0..2) patch[c] += linear[(p shr (16 - 8 * c)) and 255].toDouble()
                }
            }
        }
        val estimates = mutableListOf(world)
        if (edge.all { it / (w * h) > 1e-4 }) estimates += edge
        if (patchCount >= w * h / 500) estimates += patch
        var a = 0f
        var b = 0f
        val lab = FloatArray(2)
        for (rgb in estimates) {
            val y = 0.2126 * rgb[0] + 0.7152 * rgb[1] + 0.0722 * rgb[2]
            if (y <= 1e-9) continue
            val scale = 0.2815 / y
            lab((rgb[0] * scale).toFloat(), (rgb[1] * scale).toFloat(), (rgb[2] * scale).toFloat(), lab)
            a += lab[0]
            b += lab[1]
        }
        return a / estimates.size to b / estimates.size
    }

    private fun localContrast(levels: IntArray, w: Int, h: Int): Float {
        val block = max(4, min(12, min(w, h)))
        val deviations = ArrayList<Float>()
        for (top in 0..h - block step block) {
            for (left in 0..w - block step block) {
                var sum = 0L
                var squares = 0L
                for (y in top until top + block) {
                    for (x in left until left + block) {
                        val v = levels[y * w + x]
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

    fun detail(smooth: Frame, busy: Frame): DetailStats {
        val (noise, chroma) = noise(smooth)
        val (acutance, energy) = edges(busy)
        return DetailStats(noise, chroma, acutance, energy)
    }

    private const val BLOCK = 16

    /** Immerkaer's operator on the smoothest fifth of blocks, for brightness and colour. */
    private fun noise(frame: Frame): Pair<Float, Float> {
        val w = frame.width
        val h = frame.height
        if (w < BLOCK + 2 || h < BLOCK + 2) return 0f to 0f
        val planes = Array(3) { FloatArray(w * h) }
        for (i in 0 until w * h) {
            val p = frame.argb[i]
            val y = luma(p)
            planes[0][i] = y.toFloat()
            planes[1][i] = ((p and 255) - y).toFloat()
            planes[2][i] = (((p shr 16) and 255) - y).toFloat()
        }
        fun residual(plane: FloatArray, i: Int) = abs(
            4 * plane[i] - 2 * (plane[i - 1] + plane[i + 1] + plane[i - w] + plane[i + w]) +
                plane[i - w - 1] + plane[i - w + 1] + plane[i + w - 1] + plane[i + w + 1],
        )

        class Block(val structure: Float, val luma: Float, val chroma: Float)
        val blocks = ArrayList<Block>()
        for (top in 1..h - BLOCK - 1 step BLOCK) {
            for (left in 1..w - BLOCK - 1 step BLOCK) {
                var structure = 0f
                var luma = 0f
                var chroma = 0f
                var clipped = 0
                for (y in top until top + BLOCK) {
                    for (x in left until left + BLOCK) {
                        val i = y * w + x
                        // Differences over two pixels respond to structure more than to grain.
                        structure += abs(planes[0][i + 1] - planes[0][i - 1]) + abs(planes[0][i + w] - planes[0][i - w])
                        luma += residual(planes[0], i)
                        chroma += residual(planes[1], i) + residual(planes[2], i)
                        if (planes[0][i] <= 2f || planes[0][i] >= 253f) clipped++
                    }
                }
                val n = (BLOCK * BLOCK).toFloat()
                if (clipped < BLOCK) blocks += Block(structure / n, luma / n, chroma / n / 2)
            }
        }
        if (blocks.isEmpty()) return 0f to 0f
        blocks.sortBy { it.structure }
        val chosen = blocks.subList(0, max(1, min(blocks.size, max(blocks.size / 5, 8))))
        val scale = (sqrt(PI / 2) / 6).toFloat()
        fun median(values: List<Float>) = values.sorted()[values.size / 2]
        return median(chosen.map { it.luma }) * scale to median(chosen.map { it.chroma }) * scale
    }

    private fun edges(frame: Frame): Pair<Float, Float> {
        val w = frame.width
        val h = frame.height
        if (w < 8 || h < 8) return 1f to 0f
        val gray = FloatArray(w * h) { luma(frame.argb[it]).toFloat() }
        val blurred = FloatArray(w * h)
        for (y in 1 until h - 1) {
            for (x in 1 until w - 1) {
                val i = y * w + x
                blurred[i] = (4 * gray[i] + 2 * (gray[i - 1] + gray[i + 1] + gray[i - w] + gray[i + w]) +
                    gray[i - w - 1] + gray[i - w + 1] + gray[i + w - 1] + gray[i + w + 1]) / 16f
            }
        }
        fun gradient(p: FloatArray, i: Int) = hypot(p[i + 1] - p[i - 1], p[i + w] - p[i - w]) / 2f

        val gradients = FloatArray((w - 4) * (h - 4))
        val indices = IntArray(gradients.size)
        var n = 0
        for (y in 2 until h - 2) {
            for (x in 2 until w - 2) {
                val i = y * w + x
                gradients[n] = gradient(gray, i)
                indices[n++] = i
            }
        }
        val sorted = gradients.copyOf().also { it.sort() }
        val threshold = max(4f, sorted[sorted.size * 95 / 100])
        var ratio = 0f
        var count = 0
        for (k in 0 until n) {
            if (gradients[k] < threshold) continue
            val weaker = gradient(blurred, indices[k])
            if (weaker <= 0f) continue
            ratio += min(4f, gradients[k] / weaker)
            count++
        }

        // Real edges survive a slight blur; grain largely does not.
        val soft = FloatArray(n) {
            val i = indices[it]
            val x = i % w
            val y = i / w
            if (x in 2 until w - 2 && y in 2 until h - 2) gradient(blurred, i) else 0f
        }
        val softSorted = soft.copyOf().also { it.sort() }
        val softThreshold = max(4f, softSorted[softSorted.size * 95 / 100])
        var energy = 0f
        var edges = 0
        for (value in soft) {
            if (value < softThreshold) continue
            energy += value
            edges++
        }
        return (if (count < 20) 1f else ratio / count) to (if (edges < 20) 0f else energy / edges)
    }
}

/** Where to look closely: the flattest square for noise and the busiest one for edges. */
object DetailRegions {
    data class Region(val left: Int, val top: Int, val size: Int)

    /** Positions in [frame] pixels of squares [size] wide, as (smoothest, busiest). */
    fun choose(frame: Frame, size: Int): Pair<Region, Region> {
        val s = min(size, min(frame.width, frame.height))
        var smooth = Region(0, 0, s)
        var busy = smooth
        var lowest = Float.MAX_VALUE
        var highest = -1f
        fun luma(x: Int, y: Int): Int {
            val p = frame.argb[y * frame.width + x]
            return (((p shr 16) and 255) * 2126 + ((p shr 8) and 255) * 7152 + (p and 255) * 722) / 10000
        }
        fun positions(extent: Int) = (0..4).map { (extent - s) * it / 4 }.distinct()
        for (top in positions(frame.height)) {
            for (left in positions(frame.width)) {
                var sum = 0f
                var usable = 0
                var total = 0
                for (y in top until top + s - 2 step 2) {
                    for (x in left until left + s - 2 step 2) {
                        val v = luma(x, y)
                        total++
                        if (v in 8..247) usable++
                        sum += abs(luma(x + 2, y) - v) + abs(luma(x, y + 2) - v)
                    }
                }
                val mean = if (total == 0) 0f else sum / total
                // Solid black or white is smooth but says nothing about noise.
                if (usable * 2 >= total && mean < lowest) {
                    lowest = mean
                    smooth = Region(left, top, s)
                }
                if (mean > highest) {
                    highest = mean
                    busy = Region(left, top, s)
                }
            }
        }
        return smooth to busy
    }
}
