package com.smartphotoeditor.model

import com.smartphotoeditor.model.grade.Adaptation
import com.smartphotoeditor.model.grade.DesignKind
import com.smartphotoeditor.model.grade.Grade
import com.smartphotoeditor.model.grade.GradeAdapter
import com.smartphotoeditor.model.grade.GradeAdvisor
import com.smartphotoeditor.model.grade.GradeCatalog
import com.smartphotoeditor.model.grade.GradeDesigner
import com.smartphotoeditor.model.grade.GradeLut
import com.smartphotoeditor.model.grade.GradeStyle
import com.smartphotoeditor.model.grade.PhotoReading
import com.smartphotoeditor.model.grade.PhotoTraits
import com.smartphotoeditor.model.grade.Wheel
import com.smartphotoeditor.model.recommend.Frame
import kotlin.math.abs
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GradeTest {

    private val neutral = GradeStyle("n", "Neutral", "", "test")

    private fun luma(c: FloatArray) = 0.2126f * c[0] + 0.7152f * c[1] + 0.0722f * c[2]
    private fun chroma(c: FloatArray) = c.maxOrNull()!! - c.minOrNull()!!

    private fun hue(c: FloatArray): Float {
        val hi = c.maxOrNull()!!
        val d = hi - c.minOrNull()!!
        if (d == 0f) return 0f
        return 60f * when (hi) {
            c[0] -> ((c[1] - c[2]) / d + 6f) % 6f
            c[1] -> (c[2] - c[0]) / d + 2f
            else -> (c[0] - c[1]) / d + 4f
        }
    }

    private fun style(id: String) = GradeCatalog.find(id)!!

    /** Colours spread over the cube, as a small picture. */
    private val colours: List<FloatArray> = buildList {
        for (r in 0..4) for (g in 0..4) for (b in 0..4) add(floatArrayOf(r / 4f, g / 4f, b / 4f))
    }

    private fun frame(colours: List<FloatArray>) = Frame(
        colours.size, 1,
        IntArray(colours.size) { i ->
            val c = colours[i]
            (0xFF shl 24) or ((c[0] * 255).toInt() shl 16) or ((c[1] * 255).toInt() shl 8) or (c[2] * 255).toInt()
        },
    )

    private fun graded(style: GradeStyle) = colours.map { GradeLut.apply(style, it[0], it[1], it[2]) }

    @Test fun aNeutralStyleChangesNothing() {
        for (c in colours) {
            val out = GradeLut.apply(neutral, c[0], c[1], c[2])
            for (i in 0..2) assertEquals(c[i], out[i], 0.002f)
        }
    }

    @Test fun theTableHasRedChangingFastest() {
        val table = GradeLut.build(neutral, size = 3)
        assertEquals(0.5f, table[3], 0.001f)
        assertEquals(0f, table[4], 0.001f)
        assertEquals(0.5f, table[3 * 3 + 1], 0.001f)
        assertEquals(0.5f, table[9 * 3 + 2], 0.001f)
    }

    @Test fun catalogueIsVariedAndValid() {
        val styles = GradeCatalog.styles
        assertTrue(styles.size in 15..24)
        assertEquals(styles.size, styles.map { it.id }.toSet().size)
        for (s in styles) {
            val table = GradeLut.build(s, size = 9)
            assertTrue(s.id, table.all { it in 0f..1f })
        }
        // Every pair of looks must be visibly different over the colour cube.
        val frames = styles.associateWith { frame(graded(it)) }
        for ((i, a) in styles.withIndex()) {
            for (b in styles.drop(i + 1)) {
                val difference = GradeAdvisor.difference(frames.getValue(a), frames.getValue(b))
                assertTrue("${a.id} and ${b.id}: $difference", difference > 4f)
            }
        }
    }

    @Test fun greysStayInOrderUnderEveryStyle() {
        for (s in GradeCatalog.styles) {
            var last = -1f
            for (step in 0..32) {
                val v = step / 32f
                val y = luma(GradeLut.apply(s, v, v, v))
                assertTrue("${s.id} at $v: $y after $last", y >= last - 0.01f)
                last = y
            }
            assertTrue("${s.id} white $last", last > 0.8f)
        }
    }

    @Test fun monochromeStylesProduceGreyUnlessToned() {
        val out = GradeLut.apply(style("monochrome"), 0.8f, 0.3f, 0.2f)
        assertTrue(chroma(out) < 0.01f)
    }

    @Test fun splitToneCoolsShadowsAndWarmsHighlights() {
        val teal = style("teal_orange")
        val dark = GradeLut.apply(teal, 0.25f, 0.25f, 0.25f)
        val light = GradeLut.apply(teal, 0.75f, 0.75f, 0.75f)
        assertTrue(dark[2] > dark[0] + 0.02f)
        assertTrue(light[0] > light[2] + 0.02f)
    }

    @Test fun wheelsLeaveBlackAndWhiteAlone() {
        val s = neutral.copy(shadows = Wheel(200f, 100f), highlights = Wheel(30f, 100f))
        assertTrue(chroma(GradeLut.apply(s, 0f, 0f, 0f)) < 0.01f)
        assertTrue(chroma(GradeLut.apply(s, 1f, 1f, 1f)) < 0.01f)
    }

    @Test fun skinProtectionKeepsSkinHue() {
        val skin = floatArrayOf(0.78f, 0.58f, 0.47f)
        for (id in listOf("teal_orange", "cool", "faded_film", "vintage")) {
            val free = GradeLut.apply(style(id), skin[0], skin[1], skin[2])
            val held = GradeLut.apply(style(id), skin[0], skin[1], skin[2], skinProtection = 0.75f)
            assertTrue("$id ${hue(free)} ${hue(held)}", abs(hue(held) - hue(skin)) <= abs(hue(free) - hue(skin)) + 0.5f)
        }
    }

    @Test fun aWarmPhotoGetsLessWarmth() {
        val warm = GradeAdapter.adapt(PhotoTraits(castB = 25f))
        val golden = style("golden_hour")
        val resolved = GradeAdapter.resolve(golden, warm)
        assertTrue(resolved.warmth < golden.warmth * 0.5f)
        assertTrue(resolved.highlights.amount < golden.highlights.amount * 0.5f)
        // Cool tints are not held back by warmth.
        val cinematic = style("cinematic")
        assertEquals(cinematic.shadows.amount, GradeAdapter.resolve(cinematic, warm).shadows.amount, 0.001f)
    }

    @Test fun aDarkPhotoKeepsItsShadows() {
        val dark = GradeAdapter.adapt(PhotoTraits(median = 0.12f, deepShadow = 0.6f))
        for (id in listOf("moody", "high_contrast", "dramatic_mono", "cinematic")) {
            val plain = GradeLut.apply(style(id), 0.15f, 0.15f, 0.15f)
            val fitted = GradeLut.apply(GradeAdapter.resolve(style(id), dark), 0.15f, 0.15f, 0.15f)
            assertTrue("$id ${luma(plain)} -> ${luma(fitted)}", luma(fitted) > luma(plain))
        }
        assertTrue(Grade(style("moody"), dark).strength < 1f)
    }

    @Test fun strongColorIsNotPushedFurther() {
        val vivid = GradeAdapter.adapt(PhotoTraits(chroma = 55f, oversaturated = 0.25f))
        val vibrant = style("vibrant")
        val resolved = GradeAdapter.resolve(vibrant, vivid)
        assertTrue(resolved.vibrance < vibrant.vibrance * 0.4f)
        assertTrue(resolved.saturation < vibrant.saturation)
    }

    @Test fun brightPhotosGetMoreHighlightRollOff() {
        val hot = GradeAdapter.adapt(PhotoTraits(highlights = 0.3f))
        val s = style("high_contrast")
        assertTrue(GradeAdapter.resolve(s, hot).rolloff > s.rolloff + 30f)
    }

    @Test fun adaptationCanBeSwitchedOff() {
        val grade = Grade(style("golden_hour"), GradeAdapter.adapt(PhotoTraits(castB = 30f)), adaptive = false)
        assertEquals(style("golden_hour"), grade.resolved())
        assertEquals(1f, grade.strength, 0f)
    }

    @Test fun blackAndWhiteIsNeverDilutedByTheAdaptation() {
        val dark = GradeAdapter.adapt(PhotoTraits(median = 0.05f, deepShadow = 0.8f))
        assertEquals(1f, Grade(style("monochrome"), dark).strength, 0f)
        assertEquals(1f, Grade(style("monochrome"), dark, intensity = 1.5f).strength, 0f)
    }

    @Test fun aRedFilterIsEasedOnABluePhoto() {
        val blue = GradeAdapter.adapt(PhotoTraits(hues = List(12) { if (it == 7) 0.8f else 0f }))
        val s = style("dramatic_mono")
        val plain = GradeLut.apply(s, 0.05f, 0.2f, 0.9f)
        val eased = GradeLut.apply(GradeAdapter.resolve(s, blue), 0.05f, 0.2f, 0.9f)
        assertTrue(luma(eased) > luma(plain) + 0.03f)
    }

    private fun picture(pixel: (Float, Float) -> FloatArray) = frame(
        List(64 * 64) { pixel((it % 64) / 63f, (it / 64) / 63f) },
    ).let { Frame(64, 64, it.argb) }

    /** Orange over blue, both shaded, so there is colour to separate. */
    private val sunset = picture { x, y ->
        val v = 0.25f + 0.5f * x
        if (y < 0.6f) floatArrayOf(v * 1.3f, v * 0.85f, v * 0.45f) else floatArrayOf(v * 0.5f, v * 0.75f, v * 1.1f)
    }
    private val dimForest = picture { x, y ->
        val v = 0.05f + 0.3f * x * (0.5f + y / 2)
        floatArrayOf(v * 0.7f, v * 1.2f, v * 0.6f)
    }
    private val greyRamp = picture { x, _ -> floatArrayOf(0.2f + 0.6f * x, 0.2f + 0.6f * x, 0.2f + 0.6f * x) }

    private fun designs(frame: Frame) = GradeDesigner.design(PhotoReading.of(frame, null)).associateBy { it.kind }

    @Test fun differentPhotosGetDifferentNumbers() {
        val warm = designs(sunset)
        val green = designs(dimForest)
        for (kind in listOf(DesignKind.LIGHT, DesignKind.SEPARATION, DesignKind.DEEP)) {
            val a = warm.getValue(kind).style
            val b = green.getValue(kind).style
            assertTrue("$kind", a.curve != b.curve)
            assertTrue("$kind", a.shadows != b.shadows || a.highlights != b.highlights || a.hsl != b.hsl || a.warmth != b.warmth || a.vibrance != b.vibrance)
        }
        assertTrue(green.getValue(DesignKind.DEEP).style.vignette < 0f)
    }

    @Test fun tintsComeFromThePhotosOwnColours() {
        val reading = PhotoReading.of(dimForest, null)
        assertEquals(110f, reading.keyHue, 15f)
        val style = designs(dimForest).getValue(DesignKind.SEPARATION).style
        // Green sits opposite violet, which is held back to blue.
        val opposite = 218f
        assertTrue(listOf(style.shadows.hue, style.highlights.hue).any { abs(it - opposite) <= 1f })
    }

    @Test fun aGreyPhotoIsNotGivenColour() {
        val found = designs(greyRamp)
        assertNull(found[DesignKind.SEPARATION])
        assertNull(found[DesignKind.ACCENT])
        assertNull(found[DesignKind.GOLDEN])
        assertNotNull(found[DesignKind.MONO])
        val light = found.getValue(DesignKind.LIGHT).style
        assertEquals(0f, light.shadows.amount + light.highlights.amount + light.vibrance + light.warmth, 0f)
    }

    @Test fun fittedDesignsAreDistinctSafeAndRepeatable() = runBlocking {
        val reading = PhotoReading.of(sunset, null)
        suspend fun fit() = GradeDesigner.fit(
            sunset, GradeDesigner.design(reading), GradeDesigner.adaptation(reading),
            render = { grade ->
                val style = grade.resolved()
                Frame(64, 64, IntArray(sunset.argb.size) { i ->
                    val p = sunset.argb[i]
                    val c = GradeLut.apply(style, (p shr 16 and 255) / 255f, (p shr 8 and 255) / 255f, (p and 255) / 255f)
                    (0xFF shl 24) or ((c[0] * 255).toInt() shl 16) or ((c[1] * 255).toInt() shl 8) or (c[2] * 255).toInt()
                })
            },
        )
        val first = fit()
        assertTrue(first.size >= 6)
        for (f in first) {
            assertTrue(f.design.style.id, GradeAdvisor.harm(sunset, f.frame) < 0.45f)
            assertEquals(f.design.kind, GradeDesigner.kindOf(f.design.style.id))
        }
        assertEquals(first.map { it.design.style }, fit().map { it.design.style })
    }

    @Test fun harmCountsNewClipping() {
        val base = frame(listOf(floatArrayOf(0.9f, 0.9f, 0.9f), floatArrayOf(0.1f, 0.1f, 0.1f)))
        val crushed = frame(listOf(floatArrayOf(1f, 1f, 1f), floatArrayOf(0f, 0f, 0f)))
        assertTrue(GradeAdvisor.harm(base, crushed) > GradeAdvisor.harm(base, base) + 1f)
    }

    @Test fun editsWithoutAGradeStillLoadAndGradesRoundTrip() {
        val old = EditState.fromJson("""{"version":1,"adjustments":{"CONTRAST":20.0}}""")
        assertNull(old.grade)
        assertTrue(old.correctionsEnabled)
        val edit = old.copy(grade = Grade(style("film"), Adaptation(warmRestraint = 0.4f), intensity = 0.7f))
        assertEquals(edit, EditState.fromJson(edit.toJson()))
        assertNotNull(edit.activeGrade)
        assertNull(edit.technical().grade)
    }

    @Test fun switchingCorrectionsOffKeepsThem() {
        val edit = EditState().with(Adjustment.CONTRAST, 20f).copy(correctionsEnabled = false)
        assertEquals(0f, edit.corrections[Adjustment.CONTRAST], 0f)
        assertEquals(20f, edit[Adjustment.CONTRAST], 0f)
        assertEquals(20f, edit.technical().corrections[Adjustment.CONTRAST], 0f)
    }
}
