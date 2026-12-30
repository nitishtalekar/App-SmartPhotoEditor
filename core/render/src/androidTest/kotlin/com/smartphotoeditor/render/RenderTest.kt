package com.smartphotoeditor.render

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import androidx.exifinterface.media.ExifInterface
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.smartphotoeditor.imaging.PhotoSource
import com.smartphotoeditor.model.Adjustment
import com.smartphotoeditor.model.CurveChannel
import com.smartphotoeditor.model.EditState
import com.smartphotoeditor.model.Geometry
import com.smartphotoeditor.model.HslBand
import com.smartphotoeditor.model.HslShift
import com.smartphotoeditor.model.NormRect
import com.smartphotoeditor.model.ToneCurve
import com.smartphotoeditor.model.grade.Grade
import com.smartphotoeditor.model.grade.GradeCatalog
import com.smartphotoeditor.model.grade.GradeLut
import com.smartphotoeditor.model.grade.GradeStyle
import java.io.File
import kotlin.math.abs
import kotlin.random.Random
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Runs the real shaders on synthetic images. */
@RunWith(AndroidJUnit4::class)
class RenderTest {
    private val cache = InstrumentationRegistry.getInstrumentation().targetContext.cacheDir

    private fun png(name: String, width: Int, height: Int, paint: (Canvas) -> Unit): PhotoSource {
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        paint(Canvas(bitmap))
        val file = File(cache, "$name.png")
        file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        return PhotoSource.open(file)
    }

    private fun solid(color: Int) = png("solid_${Integer.toHexString(color)}", 64, 64) { it.drawColor(color) }

    /** Random colour blocks plus gradients: exercises every part of the tone range. */
    private fun busy(width: Int = 700, height: Int = 500) = png("busy_${width}x$height", width, height) { canvas ->
        val random = Random(7)
        val paint = Paint()
        for (y in 0 until height step 20) for (x in 0 until width step 20) {
            paint.color = Color.rgb(random.nextInt(256), random.nextInt(256), random.nextInt(256))
            canvas.drawRect(x.toFloat(), y.toFloat(), x + 20f, y + 20f, paint)
        }
        for (x in 0 until width) {
            paint.color = Color.rgb(x * 255 / width, x * 255 / width, x * 255 / width)
            canvas.drawRect(x.toFloat(), 0f, x + 1f, height / 4f, paint)
        }
    }

    private fun render(source: PhotoSource, edit: EditState, tile: Int = 1024, longEdge: Int? = null): Bitmap =
        runBlocking { OfflineRenderer(tile).render(source, edit, longEdge) }

    private fun pixel(color: Int, edit: EditState): Int = render(solid(color), edit).getPixel(32, 32)

    private fun luma(c: Int) = 0.2126f * Color.red(c) + 0.7152f * Color.green(c) + 0.0722f * Color.blue(c)
    private fun chroma(c: Int) =
        maxOf(Color.red(c), Color.green(c), Color.blue(c)) - minOf(Color.red(c), Color.green(c), Color.blue(c))

    private fun maxDifference(a: Bitmap, b: Bitmap): Int {
        assertEquals(a.width, b.width)
        assertEquals(a.height, b.height)
        val pa = IntArray(a.width * a.height).also { a.getPixels(it, 0, a.width, 0, 0, a.width, a.height) }
        val pb = IntArray(pa.size).also { b.getPixels(it, 0, b.width, 0, 0, b.width, b.height) }
        var worst = 0
        for (i in pa.indices) {
            worst = maxOf(
                worst,
                abs(Color.red(pa[i]) - Color.red(pb[i])),
                abs(Color.green(pa[i]) - Color.green(pb[i])),
                abs(Color.blue(pa[i]) - Color.blue(pb[i])),
            )
        }
        return worst
    }

    private fun edit(adjustment: Adjustment, value: Float) = EditState().with(adjustment, value)

    @Test
    fun neutralEditReproducesTheOriginal() {
        val source = busy()
        val original = source.decodeProxy(2048)
        assertTrue(maxDifference(original, render(source, EditState())) <= 1)
    }

    @Test
    fun toneControlsMoveLuminanceTheRightWay() {
        val mid = Color.rgb(110, 110, 110)
        val dark = Color.rgb(50, 50, 50)
        val bright = Color.rgb(210, 210, 210)
        val cases = listOf(
            Triple(Adjustment.EXPOSURE, 1f, mid),
            Triple(Adjustment.BRIGHTNESS, 60f, mid),
            Triple(Adjustment.HIGHLIGHTS, 60f, bright),
            Triple(Adjustment.SHADOWS, 60f, dark),
            Triple(Adjustment.WHITES, 60f, bright),
            Triple(Adjustment.BLACKS, 60f, dark),
            Triple(Adjustment.FADE, 80f, Color.BLACK),
        )
        for ((adjustment, amount, color) in cases) {
            val up = luma(pixel(color, edit(adjustment, amount)))
            assertTrue("$adjustment up: $up", up > luma(color) + 4)
            if (adjustment.min < 0) {
                val down = luma(pixel(color, edit(adjustment, -amount)))
                assertTrue("$adjustment down: $down", down < luma(color) - 4)
            }
        }
    }

    @Test
    fun contrastSpreadsTones() {
        val dark = Color.rgb(60, 60, 60)
        val bright = Color.rgb(195, 195, 195)
        val more = edit(Adjustment.CONTRAST, 70f)
        assertTrue(luma(pixel(dark, more)) < 55)
        assertTrue(luma(pixel(bright, more)) > 200)
    }

    @Test
    fun colorControls() {
        val grey = Color.rgb(128, 128, 128)
        val warm = pixel(grey, edit(Adjustment.TEMPERATURE, 60f))
        assertTrue(Color.red(warm) > Color.blue(warm) + 10)
        val magenta = pixel(grey, edit(Adjustment.TINT, 60f))
        assertTrue(Color.green(magenta) < Color.red(magenta) - 5)

        val muted = Color.rgb(140, 110, 100)
        assertEquals(0, chroma(pixel(muted, edit(Adjustment.SATURATION, -100f))))
        assertTrue(chroma(pixel(muted, edit(Adjustment.SATURATION, 60f))) > chroma(muted))
        assertTrue(chroma(pixel(muted, edit(Adjustment.VIBRANCE, 80f))) > chroma(muted))
    }

    @Test
    fun hslChangesOnlyTheSelectedHue() {
        val red = Color.rgb(200, 40, 40)
        val blue = Color.rgb(40, 80, 200)
        val grey = Color.rgb(128, 128, 128)
        val state = EditState().withHsl(HslBand.RED, HslShift(saturation = -100f))
        assertTrue(chroma(pixel(red, state)) < 10)
        assertTrue(chroma(pixel(blue, state)) >= chroma(blue) - 2)
        assertEquals(128f, luma(pixel(grey, state)), 2f)
    }

    @Test
    fun curvesApplyToLumaAndChannels() {
        val grey = Color.rgb(128, 128, 128)
        val lift = ToneCurve().withPoint(0.5f, 0.75f)
        assertTrue(luma(pixel(grey, EditState().withCurve(CurveChannel.LUMINANCE, lift))) > 180)
        assertTrue(luma(pixel(grey, EditState().withCurve(CurveChannel.RGB, lift))) > 180)
        val red = pixel(grey, EditState().withCurve(CurveChannel.RED, lift))
        assertTrue(Color.red(red) > 180)
        assertEquals(128f, Color.green(red).toFloat(), 2f)
    }

    @Test
    fun sharpnessAndClarityIncreaseEdgeContrast() {
        val edge = png("edge", 128, 128) {
            it.drawColor(Color.rgb(90, 90, 90))
            it.drawRect(64f, 0f, 128f, 128f, Paint().apply { color = Color.rgb(160, 160, 160) })
        }
        for (adjustment in listOf(Adjustment.SHARPNESS, Adjustment.CLARITY)) {
            val out = render(edge, edit(adjustment, 90f))
            val step = luma(out.getPixel(64, 64)) - luma(out.getPixel(63, 64))
            assertTrue("$adjustment step $step", step > 75)
        }
    }

    @Test
    fun noiseReductionLowersVariance() {
        val noisy = png("noisy", 128, 128) { canvas ->
            val random = Random(3)
            val paint = Paint()
            for (y in 0 until 128) for (x in 0 until 128) {
                val v = 128 + random.nextInt(-10, 11)
                paint.color = Color.rgb(v, v, v)
                canvas.drawPoint(x + 0.5f, y + 0.5f, paint)
            }
        }
        fun deviation(b: Bitmap): Float {
            var sum = 0f
            for (y in 10 until 118) for (x in 10 until 118) sum += abs(luma(b.getPixel(x, y)) - 128f)
            return sum / (108 * 108)
        }
        val before = deviation(render(noisy, EditState()))
        val after = deviation(render(noisy, edit(Adjustment.NOISE_REDUCTION, 100f)))
        assertTrue("before $before after $after", after < before * 0.6f)
    }

    @Test
    fun vignetteAffectsCornersNotCentre() {
        val source = png("flat", 200, 150) { it.drawColor(Color.rgb(150, 150, 150)) }
        val out = render(source, edit(Adjustment.VIGNETTE, -80f))
        assertEquals(150f, luma(out.getPixel(100, 75)), 2f)
        assertTrue(luma(out.getPixel(1, 1)) < 90)
    }

    @Test
    fun grainAddsDeterministicTexture() {
        val source = png("flat2", 200, 150) { it.drawColor(Color.rgb(128, 128, 128)) }
        val first = render(source, edit(Adjustment.GRAIN, 80f))
        assertEquals(0, maxDifference(first, render(source, edit(Adjustment.GRAIN, 80f))))
        assertTrue(maxDifference(first, render(source, EditState())) > 5)
    }

    private val everything: EditState
        get() {
            var state = EditState()
            Adjustment.entries.forEach {
                state = state.with(it, if (it == Adjustment.EXPOSURE) 0.4f else 35f)
            }
            return state
                .withHsl(HslBand.GREEN, HslShift(20f, 30f, -20f))
                .withCurve(CurveChannel.LUMINANCE, ToneCurve().withPoint(0.3f, 0.25f))
                .copy(
                    geometry = Geometry(quarterTurns = 1, straightenDegrees = 6f, crop = NormRect(0.1f, 0.1f, 0.95f, 0.9f)),
                    grade = Grade(GradeCatalog.find("cinematic")!!),
                )
        }

    private val neutralStyle = GradeStyle("n", "Neutral", "", "test")

    @Test
    fun aNeutralGradeReproducesTheOriginal() {
        val source = busy()
        val out = render(source, EditState(grade = Grade(neutralStyle, adaptive = false)))
        assertTrue(maxDifference(source.decodeProxy(2048), out) <= 1)
    }

    @Test
    fun theShaderLookupMatchesTheStyleMaths() {
        val style = GradeCatalog.find("teal_orange")!!.copy(vignette = 0f)
        val edit = EditState(grade = Grade(style, adaptive = false))
        for (color in listOf(Color.rgb(40, 40, 40), Color.rgb(200, 150, 120), Color.rgb(60, 120, 200))) {
            val expected = GradeLut.apply(style, Color.red(color) / 255f, Color.green(color) / 255f, Color.blue(color) / 255f)
            val out = pixel(color, edit)
            // The 33 point table is interpolated, so allow a few levels.
            assertEquals(expected[0] * 255f, Color.red(out).toFloat(), 3f)
            assertEquals(expected[1] * 255f, Color.green(out).toFloat(), 3f)
            assertEquals(expected[2] * 255f, Color.blue(out).toFloat(), 3f)
        }
    }

    @Test
    fun gradeIntensityAndSwitchesAreIndependentOfCorrections() {
        val color = Color.rgb(90, 90, 90)
        val grade = Grade(GradeCatalog.find("cool")!!, adaptive = false)
        val corrections = EditState().with(Adjustment.EXPOSURE, 0.8f)
        val both = corrections.copy(grade = grade)
        val full = pixel(color, both)
        val half = pixel(color, both.copy(grade = grade.copy(intensity = 0.5f)))
        val corrected = pixel(color, corrections)
        fun blueness(c: Int) = Color.blue(c) - Color.red(c)
        assertTrue(blueness(full) > blueness(half))
        assertTrue(blueness(half) > blueness(corrected))
        assertEquals(corrected, pixel(color, both.copy(grade = grade.copy(enabled = false))))
        assertEquals(corrected, pixel(color, both.copy(grade = grade.copy(intensity = 0f))))
        assertEquals(pixel(color, EditState(grade = grade)), pixel(color, both.copy(correctionsEnabled = false)))
    }

    @Test
    fun tiledRenderingMatchesAWholeImageRender() {
        val source = busy()
        val whole = render(source, everything, tile = 2048)
        val tiled = render(source, everything, tile = 128)
        assertTrue("difference ${maxDifference(whole, tiled)}", maxDifference(whole, tiled) <= 2)
    }

    @Test
    fun previewMatchesExportAtTheSameSize() {
        val source = busy()
        val export = render(source, everything)
        // The preview path: one full-image texture, one pass.
        val preview = runBlocking {
            EglCore().use {
                val renderer = EditRenderer()
                val proxy = source.decodeProxy(PreviewEngine.FULL_EDGE)
                renderer.setToneBase(source.toneBase())
                val texture = Gl.textureFrom(proxy)
                val output = everything.geometry.outputSize(source.uprightSize)
                val plan = RenderPlan(everything, source.rawSize, source.exifOrientation, output)
                val target = RenderTarget(android.opengl.GLES30.GL_RGBA8)
                renderer.render(
                    SourceTexture(texture, com.smartphotoeditor.model.Affine.scale(1f / proxy.width, 1f / proxy.height)),
                    plan, TileRect(0, 0, output.width, output.height), target,
                )
                val pixels = Gl.directBuffer(output.width * output.height * 4)
                android.opengl.GLES30.glReadPixels(
                    0, 0, output.width, output.height,
                    android.opengl.GLES30.GL_RGBA, android.opengl.GLES30.GL_UNSIGNED_BYTE, pixels,
                )
                val bitmap = Bitmap.createBitmap(output.width, output.height, Bitmap.Config.ARGB_8888)
                bitmap.copyPixelsFromBuffer(pixels)
                renderer.release()
                target.release()
                Gl.deleteTexture(texture)
                bitmap
            }
        }
        assertTrue("difference ${maxDifference(export, preview)}", maxDifference(export, preview) <= 2)
    }

    @Test
    fun exifOrientationIsAppliedOnExport() {
        // Stored 80x40 with a red left half; orientation 6 means "rotate 90 clockwise to view".
        val bitmap = Bitmap.createBitmap(80, 40, Bitmap.Config.ARGB_8888)
        Canvas(bitmap).apply {
            drawColor(Color.BLUE)
            drawRect(0f, 0f, 40f, 40f, Paint().apply { color = Color.RED })
        }
        val file = File(cache, "rotated.jpg")
        file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.JPEG, 100, it) }
        ExifInterface(file).apply {
            setAttribute(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_ROTATE_90.toString())
            saveAttributes()
        }
        val out = render(PhotoSource.open(file), EditState())
        assertEquals(40, out.width)
        assertEquals(80, out.height)
        assertTrue(Color.red(out.getPixel(20, 10)) > 200)
        assertTrue(Color.blue(out.getPixel(20, 70)) > 200)
    }

    @Test
    fun imagesBeyondTheTextureLimitExportAtFullSize() {
        val source = png("huge", 6000, 1500) { it.drawColor(Color.rgb(100, 120, 140)) }
        val out = render(source, edit(Adjustment.SHARPNESS, 40f))
        assertEquals(6000, out.width)
        assertEquals(1500, out.height)
        assertEquals(luma(Color.rgb(100, 120, 140)), luma(out.getPixel(5999, 1499)), 2f)
        val small = render(source, EditState(), longEdge = 1000)
        assertEquals(1000, small.width)
        assertEquals(250, small.height)
    }
}
