package com.smartphotoeditor.analysis

import com.smartphotoeditor.model.AnalysisImage
import com.smartphotoeditor.model.ImageAnalyzer
import com.smartphotoeditor.model.analysis.ImageProfile
import com.smartphotoeditor.model.analysis.Measurements
import com.smartphotoeditor.model.analysis.ProfileInterpreter
import java.io.IOException
import kotlin.math.max
import kotlin.math.roundToInt
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.opencv.android.OpenCVLoader
import org.opencv.core.CvException
import org.opencv.core.CvType
import org.opencv.core.Mat
import org.opencv.core.Size
import org.opencv.imgproc.Imgproc

/**
 * Measures a photo at two fixed scales so results do not depend on the camera's resolution:
 * detail (sharpness, noise) with the long edge at [DETAIL_EDGE], tone and colour at
 * [STATISTICS_EDGE]. Photos smaller than that are never enlarged.
 */
class OpenCvImageAnalyzer(
    private val dispatcher: CoroutineDispatcher = Dispatchers.Default,
) : ImageAnalyzer<ImageProfile> {

    override suspend fun analyze(image: AnalysisImage): ImageProfile = withContext(dispatcher) {
        if (!OpenCVLoader.initLocal()) throw IOException("The analysis library could not be loaded.")
        try {
            measure(image)
        } catch (e: CvException) {
            throw IOException("This photo could not be analyzed.", e)
        }
    }

    private fun CoroutineScope.measure(image: AnalysisImage): ImageProfile =
        MatScope().use { mats ->
            val full = mats.add(rgbMat(image))
            val detailImage = mats.reduce(full, DETAIL_EDGE)
            ensureActive()
            val statisticsImage = mats.reduce(detailImage, STATISTICS_EDGE)
            val lighting = LightingAnalysis.measure(statisticsImage)
            ensureActive()
            val color = ColorAnalysis.measure(statisticsImage)
            ensureActive()
            val detail = DetailAnalysis.measure(detailImage, statisticsImage)
            ensureActive()
            ProfileInterpreter.interpret(
                Measurements(
                    image.sourceWidth, image.sourceHeight, detailImage.cols(), detailImage.rows(),
                    lighting, color, detail,
                ),
            )
        }

    private fun rgbMat(image: AnalysisImage): Mat {
        val bytes = ByteArray(image.width * image.height * 3)
        for (i in image.argb.indices) {
            val p = image.argb[i]
            bytes[i * 3] = (p shr 16).toByte()
            bytes[i * 3 + 1] = (p shr 8).toByte()
            bytes[i * 3 + 2] = p.toByte()
        }
        return Mat(image.height, image.width, CvType.CV_8UC3).also { it.put(0, 0, bytes) }
    }

    private fun MatScope.reduce(source: Mat, edge: Int): Mat {
        val longEdge = max(source.cols(), source.rows())
        if (longEdge <= edge) return source
        val scale = edge.toDouble() / longEdge
        val size = Size(
            max(1, (source.cols() * scale).roundToInt()).toDouble(),
            max(1, (source.rows() * scale).roundToInt()).toDouble(),
        )
        return mat().also { Imgproc.resize(source, it, size, 0.0, 0.0, Imgproc.INTER_AREA) }
    }

    companion object {
        const val DETAIL_EDGE = 2048
        const val STATISTICS_EDGE = 1024
    }
}
