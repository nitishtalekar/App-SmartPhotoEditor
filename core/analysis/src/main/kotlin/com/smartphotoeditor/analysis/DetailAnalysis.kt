package com.smartphotoeditor.analysis

import com.smartphotoeditor.model.analysis.DetailMetrics
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt
import org.opencv.core.Core
import org.opencv.core.CvType
import org.opencv.core.Mat
import org.opencv.core.MatOfDouble
import org.opencv.core.Size
import org.opencv.imgproc.Imgproc

internal object DetailAnalysis {
    private const val REBLUR_SIGMA = 1.0
    private const val MIN_EDGES = 100
    private const val CRISP = 1.3f
    private const val BLOCK = 16

    fun measure(detailImage: Mat, statisticsImage: Mat): DetailMetrics = MatScope().use { mats ->
        val w = detailImage.cols()
        val h = detailImage.rows()
        val gray = mats.mat().also { Imgproc.cvtColor(detailImage, it, Imgproc.COLOR_RGB2GRAY) }
        val smooth = mats.mat().also { Imgproc.GaussianBlur(gray, it, Size(0.0, 0.0), 2.0) }
        val gradient = gradient(mats, gray)
        val structure = gradient(mats, smooth)

        val noise = noise(mats, detailImage, gray, structure)
        val edges = edges(mats, gray, gradient, noise.luma)

        val grid = FloatArray(DetailMetrics.GRID_COLUMNS * DetailMetrics.GRID_ROWS)
        val cells = IntArray(grid.size)
        for (y in 0 until h) {
            val row = y * DetailMetrics.GRID_ROWS / h
            for (x in 0 until w) {
                val cell = row * DetailMetrics.GRID_COLUMNS + x * DetailMetrics.GRID_COLUMNS / w
                grid[cell] += gradient[y * w + x]
                cells[cell]++
            }
        }

        val laplacian = mats.mat().also { Imgproc.Laplacian(gray, it, CvType.CV_32F) }
        val mean = mats.add(MatOfDouble())
        val deviation = mats.add(MatOfDouble())
        Core.meanStdDev(laplacian, mean, deviation)
        val sigma = deviation.get(0, 0)[0]

        DetailMetrics(
            edgeWidth = edges.typical,
            sharpestEdgeWidth = edges.sharpest,
            edgeCount = edges.count,
            sharpArea = edges.sharpArea,
            laplacianVariance = (sigma * sigma).toFloat(),
            lumaNoise = noise.luma,
            chromaNoise = noise.chroma,
            noiseReliability = noise.reliability,
            smoothArea = noise.smoothArea,
            texturedArea = noise.texturedArea,
            darkChannel = darkChannel(mats, statisticsImage),
            detailGrid = grid.indices.map { if (cells[it] == 0) 0f else grid[it] / cells[it] },
        )
    }

    /** Sobel gradient magnitude in levels per pixel. */
    private fun gradient(mats: MatScope, gray: Mat): FloatArray {
        val dx = mats.mat().also { Imgproc.Sobel(gray, it, CvType.CV_32F, 1, 0, 3, 1.0 / 8) }
        val dy = mats.mat().also { Imgproc.Sobel(gray, it, CvType.CV_32F, 0, 1, 3, 1.0 / 8) }
        return mats.mat().also { Core.magnitude(dx, dy, it) }.floats()
    }

    private class Edges(val typical: Float?, val sharpest: Float?, val count: Int, val sharpArea: Float)

    /**
     * Zhuo and Sim: blurring an edge again by a known amount lowers its gradient by a factor that
     * reveals how blurred it already was, independently of the edge's contrast.
     */
    private fun edges(mats: MatScope, gray: Mat, gradient: FloatArray, noise: Float): Edges {
        val w = gray.cols()
        val h = gray.rows()
        val reblurred = mats.mat().also { Imgproc.GaussianBlur(gray, it, Size(0.0, 0.0), REBLUR_SIGMA) }
        val weaker = gradient(mats, reblurred)
        // Canny keeps one pixel per edge, at its steepest point.
        val canny = mats.mat().also { Imgproc.Canny(gray, it, 30.0, 80.0) }.bytes()
        val threshold = max(6f, noise * 3)

        val widths = FloatArray(gradient.size)
        var count = 0
        val regionEdges = IntArray(REGIONS * REGIONS)
        val regionCrisp = IntArray(REGIONS * REGIONS)
        for (y in 2 until h - 2) {
            for (x in 2 until w - 2) {
                val i = y * w + x
                if (canny[i] == 0.toByte() || gradient[i] < threshold || weaker[i] <= 0f) continue
                val ratio = gradient[i] / weaker[i]
                if (ratio <= 1.005f) continue
                val width = (REBLUR_SIGMA / sqrt(ratio * ratio - 1.0)).toFloat().coerceAtMost(10f)
                widths[count++] = width
                val region = y * REGIONS / h * REGIONS + x * REGIONS / w
                regionEdges[region]++
                if (width <= CRISP) regionCrisp[region]++
            }
        }
        if (count < MIN_EDGES) return Edges(null, null, count, 0f)
        widths.sort(0, count)
        val withEdges = regionEdges.indices.filter { regionEdges[it] >= 20 }
        val crisp = withEdges.count { regionCrisp[it] > regionEdges[it] / 5 }
        return Edges(
            widths[count / 2], widths[count / 5], count,
            if (withEdges.isEmpty()) 0f else crisp.toFloat() / withEdges.size,
        )
    }

    private const val REGIONS = 8

    private class Noise(
        val luma: Float, val chroma: Float, val reliability: Float, val smoothArea: Float, val texturedArea: Float,
    )

    private class Block(val structure: Float, val luma: Float, val chroma: Float)

    /**
     * Immerkaer's operator cancels smooth gradients and leaves noise. It is applied per block and
     * only the blocks with the least structure are believed, since texture looks like noise to it.
     */
    private fun noise(mats: MatScope, image: Mat, gray: Mat, structure: FloatArray): Noise {
        val kernel = mats.add(Mat(3, 3, CvType.CV_32F))
        kernel.put(0, 0, floatArrayOf(1f, -2f, 1f, -2f, 4f, -2f, 1f, -2f, 1f))
        fun residual(channel: Mat): FloatArray =
            mats.mat().also { Imgproc.filter2D(channel, it, CvType.CV_32F, kernel) }.floats()

        val lab = mats.mat().also { Imgproc.cvtColor(image, it, Imgproc.COLOR_RGB2Lab) }
        val a = mats.mat().also { Core.extractChannel(lab, it, 1) }
        val b = mats.mat().also { Core.extractChannel(lab, it, 2) }
        val lumaResidual = residual(gray)
        val aResidual = residual(a)
        val bResidual = residual(b)
        val levels = gray.bytes()

        val w = gray.cols()
        val h = gray.rows()
        val scale = (sqrt(PI / 2) / 6).toFloat()
        val blocks = ArrayList<Block>()
        var total = 0
        var smooth = 0
        var textured = 0
        for (top in 0..h - BLOCK step BLOCK) {
            for (left in 0..w - BLOCK step BLOCK) {
                var structureSum = 0f
                var luma = 0f
                var chroma = 0f
                var clipped = 0
                for (y in top until top + BLOCK) {
                    for (x in left until left + BLOCK) {
                        val i = y * w + x
                        structureSum += structure[i]
                        luma += abs(lumaResidual[i])
                        chroma += abs(aResidual[i]) + abs(bResidual[i])
                        val v = levels.level(i)
                        if (v <= 2 || v >= 253) clipped++
                    }
                }
                val n = (BLOCK * BLOCK).toFloat()
                total++
                val mean = structureSum / n
                if (mean < 1f) smooth++
                if (mean > 6f) textured++
                // Clipped pixels have had their noise cut off.
                if (clipped < BLOCK) blocks += Block(mean, luma / n * scale, chroma / n / 2 * scale)
            }
        }
        if (blocks.isEmpty()) return Noise(0f, 0f, 0f, 0f, 0f)
        blocks.sortBy { it.structure }
        val chosen = blocks.subList(0, max(1, min(blocks.size, max(blocks.size / 5, 8))))
        fun median(values: List<Float>) = values.sorted()[values.size / 2]
        val typicalStructure = median(chosen.map { it.structure })
        val coverage = min(1f, blocks.size / 50f)
        return Noise(
            luma = median(chosen.map { it.luma }),
            chroma = median(chosen.map { it.chroma }),
            reliability = ((1f - (typicalStructure - 1f) / 5f).coerceIn(0f, 1f)) * coverage,
            smoothArea = smooth.toFloat() / total,
            texturedArea = textured.toFloat() / total,
        )
    }

    private fun darkChannel(mats: MatScope, image: Mat): Float {
        val rgb = image.bytes()
        val lowest = ByteArray(rgb.size / 3) {
            minOf(rgb.level(it * 3), rgb.level(it * 3 + 1), rgb.level(it * 3 + 2)).toByte()
        }
        val channel = mats.add(Mat(image.rows(), image.cols(), CvType.CV_8U)).also { it.put(0, 0, lowest) }
        val kernel = mats.add(Imgproc.getStructuringElement(Imgproc.MORPH_RECT, Size(15.0, 15.0)))
        val eroded = mats.mat().also { Imgproc.erode(channel, it, kernel) }
        return (Core.mean(eroded).`val`[0] / 255).toFloat()
    }
}
