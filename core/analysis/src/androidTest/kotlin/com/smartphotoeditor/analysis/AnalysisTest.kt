package com.smartphotoeditor.analysis

import android.graphics.Bitmap
import android.graphics.Color
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.smartphotoeditor.model.AnalysisImage
import com.smartphotoeditor.model.HslBand
import com.smartphotoeditor.model.ImageAnalyzer
import com.smartphotoeditor.model.analysis.Characteristic
import com.smartphotoeditor.model.analysis.ImageProfile
import com.smartphotoeditor.model.analysis.Issue
import java.io.File
import java.util.Random
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.opencv.android.OpenCVLoader
import org.opencv.core.CvType
import org.opencv.core.Mat
import org.opencv.core.Size
import org.opencv.imgproc.Imgproc

/** Synthetic images with known properties. */
@RunWith(AndroidJUnit4::class)
class AnalysisTest {

    private val w = 800
    private val h = 600
    private val analyzer = OpenCvImageAnalyzer()

    private fun image(width: Int = w, height: Int = h, pixel: (Int, Int) -> Int) =
        AnalysisImage(width, height, IntArray(width * height) { pixel(it % width, it / width) })

    private fun analyze(image: AnalysisImage): ImageProfile = runBlocking { analyzer.analyze(image) }

    private fun grey(v: Int) = Color.rgb(v.coerceIn(0, 255), v.coerceIn(0, 255), v.coerceIn(0, 255))

    private fun squares(low: Int, high: Int) = image { x, y -> grey(if ((x / 50 + y / 50) % 2 == 0) low else high) }

    private fun blurred(source: AnalysisImage, sigma: Double): AnalysisImage {
        check(OpenCVLoader.initLocal())
        val mat = Mat(source.height, source.width, CvType.CV_8UC1)
        mat.put(0, 0, ByteArray(source.argb.size) { Color.red(source.argb[it]).toByte() })
        val out = Mat()
        Imgproc.GaussianBlur(mat, out, Size(0.0, 0.0), sigma)
        val bytes = ByteArray(source.argb.size).also { out.get(0, 0, it) }
        return AnalysisImage(source.width, source.height, IntArray(bytes.size) { grey(bytes[it].toInt() and 255) })
    }

    @Test fun flatGreyHasExactStatisticsAndNoDetail() {
        val p = analyze(image { _, _ -> grey(128) })
        val l = p.measurements.lighting
        assertEquals(128 / 255f, l.median, 0.002f)
        assertEquals(128 / 255f, l.mean, 0.002f)
        assertEquals(0f, l.contrast, 0.001f)
        assertEquals(w * h, l.histograms.luma[128])
        assertEquals(w * h, l.histograms.red.sum())
        assertNull(p.measurements.detail.edgeWidth)
        assertEquals(0f, p.measurements.detail.lumaNoise, 0.01f)
        assertTrue(p.has(Characteristic.MONOCHROME))
        assertNull(p.issue(Issue.COLOR_CAST))
        assertNull(p.issue(Issue.SOFT_DETAIL))
    }

    @Test fun gradientSpansTheFullRange() {
        val l = analyze(image { x, _ -> grey(x * 255 / (w - 1)) }).measurements.lighting
        assertEquals(0.5f, l.median, 0.01f)
        assertEquals(0.05f, l.percentiles.p05, 0.01f)
        assertEquals(0.95f, l.percentiles.p95, 0.01f)
        assertEquals(0.9f, l.spread, 0.02f)
        assertTrue(l.dynamicRangeStops > 9f)
    }

    @Test fun clippingIsMeasuredAtBothEnds() {
        val p = analyze(image { x, _ -> grey(if (x < w / 4) 0 else if (x >= w * 3 / 4) 255 else 120) })
        assertEquals(0.25f, p.measurements.lighting.shadowClipped, 0.005f)
        assertEquals(0.25f, p.measurements.lighting.highlightClipped, 0.005f)
        assertNotNull(p.issue(Issue.HIGHLIGHT_CLIPPING))
        assertNotNull(p.issue(Issue.SHADOW_CLIPPING))
        assertTrue(p.has(Characteristic.HIGH_CONTRAST))
    }

    @Test fun darkWithAndWithoutLights() {
        val dim = analyze(image { x, _ -> grey(20 + x % 30) })
        assertTrue(dim.has(Characteristic.LOW_LIGHT))
        assertNotNull(dim.issue(Issue.DARK_EXPOSURE))

        val night = analyze(image { x, y -> if (x % 100 < 12 && y % 100 < 12) grey(250) else grey(20 + x % 30) })
        assertTrue(night.has(Characteristic.LOW_LIGHT))
        assertNull(night.issue(Issue.DARK_EXPOSURE))
    }

    @Test fun darkCentreAgainstBrightSurroundLooksBacklit() {
        val p = analyze(image { x, y -> grey(if (x in w / 4..w * 3 / 4 && y in h / 4..h * 3 / 4) 40 else 220) })
        assertTrue(p.has(Characteristic.BACKLIT))
        assertTrue(p.characteristics.first { it.kind == Characteristic.BACKLIT }.confidence <= 0.6f)
    }

    @Test fun tintedNeutralsReadAsACast() {
        val p = analyze(image { x, y ->
            val v = 60 + (x / 40 + y / 40) % 5 * 35
            Color.rgb(v + 18, v, v - 25)
        })
        val color = p.measurements.color
        assertTrue(p.has(Characteristic.WARM))
        assertTrue(color.greyWorld.b > 6f && color.greyEdge.b > 6f)
        assertTrue(color.estimatedKelvin!! < 5500)
        assertNotNull(p.issue(Issue.COLOR_CAST))
    }

    @Test fun warmLightOverAVariedSceneReadsAsACast() {
        val surfaces = listOf(
            grey(60), grey(110), grey(160), grey(210), grey(130), grey(190),
            Color.rgb(60, 90, 160), Color.rgb(70, 140, 80), Color.rgb(160, 70, 70),
        )
        val p = analyze(image { x, y ->
            val c = surfaces[(x / 40 + y / 40 * 4) % surfaces.size]
            Color.rgb(minOf(255, Color.red(c) * 115 / 100), Color.green(c), Color.blue(c) * 72 / 100)
        })
        val cast = p.issue(Issue.COLOR_CAST)!!
        assertTrue("confidence ${cast.confidence}", cast.confidence >= 0.3f)
    }

    @Test fun neutralGreysAreAboutDaylightWhite() {
        val color = analyze(squares(60, 200)).measurements.color
        assertEquals(6500f, color.estimatedKelvin!!.toFloat(), 200f)
        assertEquals(1f, color.redToGreen, 0.01f)
        assertEquals(1f, color.blueToGreen, 0.01f)
    }

    @Test fun paletteAndHueBandsFollowTheColours() {
        // 50% red, 30% blue, 20% green.
        val p = analyze(image { x, _ ->
            when {
                x < w / 2 -> Color.rgb(200, 30, 30)
                x < w * 8 / 10 -> Color.rgb(30, 60, 200)
                else -> Color.rgb(40, 160, 60)
            }
        })
        val color = p.measurements.color
        assertEquals(3, color.palette.size)
        assertEquals(0.5f, color.palette[0].fraction, 0.02f)
        assertTrue(abs(Color.red(color.palette[0].argb) - 200) < 6)
        fun share(band: HslBand) = color.hueBands.first { it.band == band }.fraction
        assertEquals(0.5f, share(HslBand.RED), 0.01f)
        assertEquals(0.3f, share(HslBand.BLUE), 0.01f)
        assertEquals(0.2f, share(HslBand.GREEN), 0.01f)
        assertTrue(p.has(Characteristic.VIVID))
    }

    @Test fun saturatedSubjectWithoutNeutralsIsNotConfidentlyACast() {
        val p = analyze(image { x, y -> Color.rgb(230, 100 + (x / 40 + y / 40) % 3 * 20, 20) })
        assertTrue((p.issue(Issue.COLOR_CAST)?.confidence ?: 0f) < 0.45f)
    }

    @Test fun blurIsMeasuredAsEdgeWidth() {
        val sharp = squares(60, 200)
        val crisp = analyze(sharp).measurements.detail
        val soft = analyze(blurred(sharp, 3.0))
        val softer = soft.measurements.detail
        assertTrue("sharp edges read ${crisp.sharpestEdgeWidth}", crisp.sharpestEdgeWidth!! < 1.2f)
        assertEquals(3f, softer.sharpestEdgeWidth!!, 0.8f)
        assertTrue(crisp.laplacianVariance > softer.laplacianVariance * 5)
        assertNotNull(soft.issue(Issue.SOFT_DETAIL))
        assertNull(analyze(sharp).issue(Issue.SOFT_DETAIL))
    }

    @Test fun knownNoiseIsRecovered() {
        val random = Random(1)
        val noisy = analyze(image { x, _ -> grey((100 + x * 60 / w + random.nextGaussian() * 6).roundToInt()) })
        assertEquals(6f, noisy.measurements.detail.lumaNoise, 1f)
        assertNotNull(noisy.issue(Issue.NOISE))

        val clean = analyze(image { x, _ -> grey(100 + x * 60 / w) })
        assertTrue(clean.measurements.detail.lumaNoise < 1f)
        assertNull(clean.issue(Issue.NOISE))
    }

    @Test fun veiledSceneSuggestsHaze() {
        fun veil(v: Int) = 160 + v / 4
        val p = analyze(image { x, y ->
            if ((x / 40 + y / 40) % 2 == 0) Color.rgb(veil(40), veil(60), veil(50))
            else Color.rgb(veil(180), veil(170), veil(190))
        })
        assertNotNull(p.issue(Issue.HAZE))
        assertNotNull(p.issue(Issue.LOW_CONTRAST))
        assertTrue(p.issue(Issue.HAZE)!!.confidence <= 0.5f)
    }

    @Test fun resultsDoNotDependOnResolutionAndAreRepeatable() {
        fun scene(scale: Int) = image(1024 * scale, 768 * scale) { x, y ->
            val v = 40 + ((x / scale) / 64 + (y / scale) / 64) % 4 * 50
            Color.rgb(v, v * 3 / 4, 255 - v)
        }
        val small = analyze(scene(2))
        val large = analyze(scene(3))
        assertEquals(small.measurements.lighting.median, large.measurements.lighting.median, 0.01f)
        assertEquals(small.measurements.color.meanChroma, large.measurements.color.meanChroma, 1f)
        assertEquals(2048, large.measurements.analysedWidth)
        assertEquals(analyze(scene(2)), small)
    }

    @Test fun tinyImagesDoNotFail() {
        analyze(image(1, 1) { _, _ -> grey(10) })
        analyze(image(7, 300) { x, y -> grey(x * 30 + y % 2) })
    }

    @Test fun profileIsCachedUntilTheOriginalChanges() = runBlocking {
        val directory = File(InstrumentationRegistry.getInstrumentation().targetContext.cacheDir, "analysis-test")
        directory.deleteRecursively()
        directory.mkdirs()
        val original = File(directory, "original.png")
        fun write(color: Int) {
            val bitmap = Bitmap.createBitmap(120, 80, Bitmap.Config.ARGB_8888).apply { eraseColor(color) }
            original.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        }
        var runs = 0
        val counting = ImageAnalyzer<ImageProfile> { runs++; analyzer.analyze(it) }

        write(Color.rgb(90, 90, 90))
        val before = original.readBytes()
        val first = AnalysisRepository(counting).profile(original)
        assertEquals(first, AnalysisRepository(counting).profile(original))
        assertEquals(1, runs)
        assertTrue(before.contentEquals(original.readBytes()))

        File(directory, AnalysisRepository.FILE_NAME).writeText("not json")
        AnalysisRepository(counting).profile(original)
        assertEquals(2, runs)

        write(Color.rgb(200, 200, 200))
        original.setLastModified(original.lastModified() + 5_000)
        assertEquals(200 / 255f, AnalysisRepository(counting).profile(original).measurements.lighting.median, 0.01f)
        assertEquals(3, runs)
        directory.deleteRecursively()
        Unit
    }
}
