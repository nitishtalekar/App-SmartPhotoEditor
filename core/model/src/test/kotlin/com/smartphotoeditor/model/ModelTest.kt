package com.smartphotoeditor.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class EditStateTest {
    @Test
    fun `serialization round trips every kind of edit`() {
        val state = EditState()
            .with(Adjustment.EXPOSURE, 0.75f)
            .withHsl(HslBand.BLUE, HslShift(10f, -20f, 30f))
            .withCurve(CurveChannel.RED, ToneCurve().withPoint(0.5f, 0.7f))
            .copy(geometry = Geometry(1, true, false, 2.5f, NormRect(0.1f, 0.2f, 0.9f, 0.8f), AspectPreset.FREE))
        assertEquals(state, EditState.fromJson(state.toJson()))
    }

    @Test
    fun `values are clamped and neutral values are not stored`() {
        assertEquals(2.5f, EditState().with(Adjustment.EXPOSURE, 9f)[Adjustment.EXPOSURE], 0f)
        assertTrue(EditState().with(Adjustment.CONTRAST, 40f).with(Adjustment.CONTRAST, 0f).isNeutral)
        assertTrue(EditState().with(Adjustment.SHARPNESS, -10f).isNeutral)
    }

    @Test
    fun `category reset leaves other categories alone`() {
        val state = EditState().with(Adjustment.CONTRAST, 10f).with(Adjustment.TINT, 10f)
        val reset = state.reset(AdjustmentCategory.LIGHT)
        assertEquals(0f, reset[Adjustment.CONTRAST], 0f)
        assertEquals(10f, reset[Adjustment.TINT], 0f)
    }
}

class EditHistoryTest {
    private val a = EditState().with(Adjustment.CONTRAST, 1f)
    private val b = EditState().with(Adjustment.CONTRAST, 2f)

    @Test
    fun `undo and redo walk the committed states`() {
        val history = EditHistory().commit(a).commit(b)
        assertEquals(a, history.undo().present)
        assertEquals(EditState(), history.undo().undo().present)
        assertEquals(b, history.undo().redo().present)
    }

    @Test
    fun `a new commit discards redo and unchanged commits are ignored`() {
        assertFalse(EditHistory().commit(a).undo().commit(b).canRedo)
        assertFalse(EditHistory().commit(EditState()).canUndo)
    }
}

class CurveTest {
    @Test
    fun `identity curve returns its input`() {
        val f = ToneCurve().evaluator()
        for (i in 0..10) assertEquals(i / 10f, f(i / 10f), 1e-5f)
    }

    @Test
    fun `curve passes through its points without overshooting`() {
        val curve = ToneCurve().withPoint(0.25f, 0.1f).withPoint(0.3f, 0.8f)
        val f = curve.evaluator()
        curve.points.forEach { assertEquals(it.y, f(it.x), 1e-4f) }
        var previous = 0f
        for (i in 0..200) {
            val value = f(i / 200f)
            assertTrue("monotone", value >= previous - 1e-5f)
            previous = value
        }
    }
}

class GeometryTest {
    private val source = PixelSize(400, 300)

    /** The stored pixel that lands at the centre of output pixel (x, y). */
    private fun pick(g: Geometry, exif: Int, x: Int, y: Int): Pair<Int, Int> {
        val out = g.outputSize(Geometry.uprightSize(source, exif))
        val m = g.outputToSource(source, exif, out)
        return m.mapX(x + 0.5f, y + 0.5f).toInt() to m.mapY(x + 0.5f, y + 0.5f).toInt()
    }

    @Test
    fun `neutral geometry is the identity`() {
        assertEquals(source, Geometry().outputSize(source))
        assertEquals(10 to 20, pick(Geometry(), 1, 10, 20))
    }

    @Test
    fun `clockwise turn brings the bottom left corner to the top left`() {
        val g = Geometry().rotateClockwise()
        assertEquals(PixelSize(300, 400), g.outputSize(source))
        assertEquals(0 to 299, pick(g, 1, 0, 0))
    }

    @Test
    fun `exif orientation 6 behaves like a clockwise turn`() {
        assertEquals(pick(Geometry().rotateClockwise(), 1, 7, 13), pick(Geometry(), 6, 7, 13))
    }

    @Test
    fun `every exif orientation maps corners inside the stored image`() {
        for (exif in 1..8) {
            val out = Geometry().outputSize(Geometry.uprightSize(source, exif))
            for ((x, y) in listOf(0 to 0, out.width - 1 to out.height - 1)) {
                val (sx, sy) = pick(Geometry(), exif, x, y)
                assertTrue("orientation $exif gave $sx,$sy", sx in 0..399 && sy in 0..299)
            }
        }
    }

    @Test
    fun `flip then turn keeps the picture as seen`() {
        val flippedThenTurned = Geometry().mirrorHorizontally().rotateClockwise()
        // Output of a 300x400 turned view: its top-left shows what was bottom-right after flipping.
        assertEquals(399 to 299, pick(flippedThenTurned, 1, 0, 0))
    }

    @Test
    fun `four turns are a no-op`() {
        var g = Geometry(crop = NormRect(0.25f, 0f, 1f, 0.5f), flipHorizontal = true)
        val start = g
        repeat(4) { g = g.rotateClockwise() }
        assertEquals(start, g)
    }

    @Test
    fun `straightened corners stay inside the source`() {
        for (angle in listOf(-30f, -7f, 3f, 30f)) {
            val g = Geometry(straightenDegrees = angle)
            val out = g.outputSize(source)
            val m = g.outputToSource(source, 1, out)
            for (x in listOf(0f, out.width.toFloat())) for (y in listOf(0f, out.height.toFloat())) {
                assertTrue(m.mapX(x, y) in -1f..401f)
                assertTrue(m.mapY(x, y) in -1f..301f)
            }
        }
    }

    @Test
    fun `aspect presets give the requested ratio`() {
        val g = Geometry().withAspect(AspectPreset.SQUARE, source)
        val out = g.outputSize(source)
        assertEquals(out.width, out.height)
    }

    @Test
    fun `locked crop drag keeps ratio and stays inside the frame`() {
        val r = CropMath.drag(NormRect(0.2f, 0.2f, 0.8f, 0.8f), CropHandle.BOTTOM_RIGHT, 2f, 0f, 1f)
        assertEquals(r.width, r.height, 1e-5f)
        assertTrue(r.right <= 1f && r.bottom <= 1f)
    }
}

class FileNamesTest {
    @Test
    fun `path characters are removed`() {
        assertEquals("_etc_passwd", FileNames.sanitize("../etc/passwd").trimStart('.'))
        assertEquals("photo", FileNames.sanitize("   "))
    }
}
