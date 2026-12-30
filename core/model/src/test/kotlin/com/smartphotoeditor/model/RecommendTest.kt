package com.smartphotoeditor.model

import com.smartphotoeditor.model.recommend.Composer
import com.smartphotoeditor.model.recommend.DetailRegions
import com.smartphotoeditor.model.recommend.Frame
import com.smartphotoeditor.model.recommend.Look
import com.smartphotoeditor.model.recommend.Plan
import com.smartphotoeditor.model.recommend.Recommendation
import com.smartphotoeditor.model.recommend.RecommendationKind
import com.smartphotoeditor.model.recommend.SavedSuggestions
import com.smartphotoeditor.model.recommend.Selection
import com.smartphotoeditor.model.recommend.SmartSession
import com.smartphotoeditor.model.recommend.Statistics
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Random

class RecommendTest {

    private fun item(kind: RecommendationKind, vararg values: Pair<Adjustment, Float>) =
        Recommendation(kind, kind.name, "", "", values.toMap(), relevance = 0.5f)

    private val exposure = item(RecommendationKind.EXPOSURE, Adjustment.EXPOSURE to 0.6f)
    private val shadows = item(RecommendationKind.SHADOWS, Adjustment.SHADOWS to 30f)
    private val mix = Recommendation(
        RecommendationKind.COLOR_MIX, "Mix", "", "", hsl = mapOf(HslBand.BLUE to HslShift(saturation = 20f)), relevance = 0.5f,
    )
    private val suggested = Plan(Look.SUGGESTED, listOf(exposure, shadows, mix))
    private val dramatic = Plan(Look.DRAMATIC, listOf(item(RecommendationKind.CONTRAST, Adjustment.CONTRAST to 40f)))

    private val base = EditState().with(Adjustment.SHADOWS, 10f).with(Adjustment.FADE, 5f)
    private val start = SmartSession(base, base, listOf(suggested, dramatic))

    private fun on(vararg kinds: RecommendationKind) = Selection(Look.SUGGESTED, kinds.toSet())

    @Test fun nothingChangesUntilSomethingIsEnabled() {
        assertEquals(base, start.select(base, Selection()).second)
    }

    @Test fun enabledItemsAddToTheBaseAtTheirIntensity() {
        val selection = on(RecommendationKind.EXPOSURE, RecommendationKind.SHADOWS)
            .copy(intensity = mapOf(RecommendationKind.SHADOWS to 0.5f))
        val edit = start.select(base, selection).second
        assertEquals(0.6f, edit[Adjustment.EXPOSURE], 0.001f)
        assertEquals(25f, edit[Adjustment.SHADOWS], 0.001f)
        assertEquals(5f, edit[Adjustment.FADE], 0.001f)
    }

    @Test fun reapplyingNeverStacks() {
        var session = start
        var edit = base
        repeat(3) {
            val result = session.select(edit, on(RecommendationKind.SHADOWS, RecommendationKind.COLOR_MIX))
            session = result.first
            edit = result.second
        }
        assertEquals(40f, edit[Adjustment.SHADOWS], 0.001f)
        assertEquals(20f, edit.hsl(HslBand.BLUE).saturation, 0.001f)
    }

    @Test fun turningEverythingOffReturnsExactlyToTheBase() {
        val (session, edit) = start.select(
            base, on(RecommendationKind.EXPOSURE, RecommendationKind.SHADOWS, RecommendationKind.COLOR_MIX),
        )
        assertEquals(base, session.select(edit, Selection()).second)
    }

    @Test fun switchingLooksReplacesTheOldOne() {
        val (session, edit) = start.select(base, on(RecommendationKind.EXPOSURE, RecommendationKind.SHADOWS))
        val next = session.select(edit, Selection(Look.DRAMATIC, setOf(RecommendationKind.CONTRAST))).second
        assertEquals(base.with(Adjustment.CONTRAST, 40f), next)
    }

    @Test fun manualChangesSurviveLaterSelections() {
        val (session, applied) = start.select(base, on(RecommendationKind.EXPOSURE))
        val manual = applied.with(Adjustment.EXPOSURE, -0.5f).with(Adjustment.GRAIN, 20f)
        assertTrue(Composer.isOverridden(exposure, manual, session.written))
        assertFalse(Composer.isOverridden(shadows, manual, session.written))

        val (after, edit) = session.select(manual, on(RecommendationKind.EXPOSURE, RecommendationKind.SHADOWS))
        assertEquals(-0.5f, edit[Adjustment.EXPOSURE], 0.001f)
        assertEquals(40f, edit[Adjustment.SHADOWS], 0.001f)
        assertEquals(20f, edit[Adjustment.GRAIN], 0.001f)

        val reset = after.select(edit, Selection()).second
        assertEquals(-0.5f, reset[Adjustment.EXPOSURE], 0.001f)
        assertEquals(10f, reset[Adjustment.SHADOWS], 0.001f)
    }

    @Test fun dismissedItemsAreNotApplied() {
        val selection = on(RecommendationKind.EXPOSURE).copy(dismissed = setOf(RecommendationKind.EXPOSURE))
        assertEquals(base, start.select(base, selection).second)
    }

    @Test fun savedSuggestionsRoundTrip() {
        val (session, _) = start.select(base, on(RecommendationKind.COLOR_MIX))
        val saved = SavedSuggestions(1, 1, session)
        assertEquals(saved, Json.decodeFromString<SavedSuggestions>(Json.encodeToString(saved)))
    }

    private fun frame(width: Int = 160, height: Int = 160, pixel: (Int, Int) -> Int) =
        Frame(width, height, IntArray(width * height) { pixel(it % width, it / width) })

    private fun grey(v: Int) = v.coerceIn(0, 255).let { (0xFF shl 24) or (it shl 16) or (it shl 8) or it }

    @Test fun statisticsMeasureKnownFrames() {
        val stats = Statistics.image(frame { x, _ -> grey(if (x < 40) 0 else if (x < 80) 255 else 120) })
        assertEquals(0.25f, stats.clippedLow, 0.001f)
        assertEquals(0.25f, stats.clippedHigh, 0.001f)
        assertEquals(0f, stats.chroma, 0.5f)
        assertEquals(0f, stats.cast, 0.5f)
    }

    @Test fun noiseAndAcutanceRespondAsExpected() {
        val random = Random(5)
        val clean = frame { x, _ -> grey(100 + x / 4) }
        val noisy = frame { x, _ -> grey(100 + x / 4 + (random.nextGaussian() * 6).toInt()) }
        val crisp = frame { x, y -> grey(if ((x / 20 + y / 20) % 2 == 0) 60 else 200) }
        val soft = frame { x, y ->
            var sum = 0
            for (dy in -3..3) for (dx in -3..3) sum += if (((x + dx + 80) / 20 + (y + dy + 80) / 20) % 2 == 0) 60 else 200
            grey(sum / 49)
        }
        assertTrue(Statistics.detail(clean, crisp).noise < 1f)
        assertEquals(6f, Statistics.detail(noisy, crisp).noise, 1.5f)
        assertTrue(Statistics.detail(clean, crisp).acutance > Statistics.detail(clean, soft).acutance + 0.2f)
    }

    @Test fun detailRegionsPickTheFlatAndTheBusyCorner() {
        val random = Random(2)
        val picture = frame(200, 200) { x, y -> grey(if (x < 100 && y < 100) 128 else 40 + random.nextInt(180)) }
        val (smooth, busy) = DetailRegions.choose(picture, 50)
        assertTrue(smooth.left + smooth.size <= 110 && smooth.top + smooth.size <= 110)
        assertTrue(busy.left >= 75 || busy.top >= 75)
    }
}
