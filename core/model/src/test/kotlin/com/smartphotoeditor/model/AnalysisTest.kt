package com.smartphotoeditor.model

import com.smartphotoeditor.model.analysis.ChannelClipping
import com.smartphotoeditor.model.analysis.Characteristic
import com.smartphotoeditor.model.analysis.Chromaticity
import com.smartphotoeditor.model.analysis.ColorMetrics
import com.smartphotoeditor.model.analysis.DetailMetrics
import com.smartphotoeditor.model.analysis.Histograms
import com.smartphotoeditor.model.analysis.Issue
import com.smartphotoeditor.model.analysis.LightingMetrics
import com.smartphotoeditor.model.analysis.Measurements
import com.smartphotoeditor.model.analysis.Percentiles
import com.smartphotoeditor.model.analysis.ProfileInterpreter
import com.smartphotoeditor.model.analysis.ProfileNarrator
import com.smartphotoeditor.model.analysis.TonalZones
import com.smartphotoeditor.model.analysis.ToneStatistics
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AnalysisTest {

    /** An unremarkable photo; tests change only what they are about. */
    private val lighting = LightingMetrics(
        histograms = Histograms(emptyList(), emptyList(), emptyList(), emptyList()),
        mean = 0.45f, median = 0.45f,
        percentiles = Percentiles(0.02f, 0.03f, 0.08f, 0.28f, 0.45f, 0.65f, 0.85f, 0.95f, 0.97f),
        zones = TonalZones(0.05f, 0.2f, 0.55f, 0.15f, 0.05f),
        highlightClipped = 0f, shadowClipped = 0f, blackPoint = 0.02f, whitePoint = 0.97f,
        dynamicRangeStops = 8f, contrast = 0.22f, spread = 0.65f, localContrast = 0.08f,
        centerMedian = 0.46f, surroundMedian = 0.45f,
    )
    private val color = ColorMetrics(
        meanSaturation = 0.3f, saturationBins = List(10) { 0.1f }, highlySaturated = 0.02f, meanChroma = 22f,
        average = Chromaticity(0f, 0f), redToGreen = 1f, blueToGreen = 1f, nearNeutral = 0.3f,
        greyWorld = Chromaticity(0f, 0f), greyEdge = Chromaticity(0f, 0f), brightPatch = Chromaticity(0f, 0f),
        estimatedKelvin = 6500, clipping = ChannelClipping(0f, 0f, 0f, 0f, 0f, 0f),
        hueBands = emptyList(), palette = emptyList(),
    )
    private val detail = DetailMetrics(
        edgeWidth = 1f, sharpestEdgeWidth = 0.8f, edgeCount = 5000, sharpArea = 0.8f, laplacianVariance = 200f,
        lumaNoise = 1f, chromaNoise = 0.8f, noiseReliability = 0.9f, smoothArea = 0.3f, texturedArea = 0.3f,
        darkChannel = 0.1f, detailGrid = List(24) { 3f },
    )

    private fun profile(
        l: LightingMetrics = lighting, c: ColorMetrics = color, d: DetailMetrics = detail,
    ) = ProfileInterpreter.interpret(Measurements(4000, 3000, 2048, 1536, l, c, d))

    @Test fun anOrdinaryPhotoRaisesNothing() {
        val p = profile()
        assertTrue(p.issues.isEmpty())
        assertTrue(p.characteristics.isEmpty())
    }

    @Test fun aNightSceneWithLampsIsLowLightButNotCalledUnderexposed() {
        val night = lighting.copy(median = 0.08f, percentiles = lighting.percentiles.copy(p50 = 0.08f, p75 = 0.15f, p99 = 0.92f))
        val p = profile(night)
        assertTrue(p.has(Characteristic.LOW_LIGHT))
        assertNull(p.issue(Issue.DARK_EXPOSURE))
    }

    @Test fun darkWithNothingBrightIsOnlyTentativelyFlagged() {
        val dim = lighting.copy(median = 0.1f, percentiles = lighting.percentiles.copy(p50 = 0.1f, p75 = 0.18f, p99 = 0.4f))
        val finding = profile(dim).issue(Issue.DARK_EXPOSURE)!!
        assertTrue(finding.confidence < 0.7f)
        assertTrue(ProfileNarrator.title(finding.kind).startsWith("May"))
    }

    @Test fun warmColourAloneIsNotACast() {
        // Warm overall, but the estimates of the light disagree: subject colour, not a cast.
        val warm = color.copy(
            average = Chromaticity(4f, 20f),
            greyWorld = Chromaticity(4f, 20f), greyEdge = Chromaticity(0f, 1f), brightPatch = Chromaticity(0f, 0f),
        )
        val p = profile(c = warm)
        assertTrue(p.has(Characteristic.WARM))
        assertNull(p.issue(Issue.COLOR_CAST))
    }

    @Test fun agreeingEstimatesSuggestACastWithoutCertainty() {
        val tinted = Chromaticity(0f, 18f)
        val finding = profile(c = color.copy(greyWorld = tinted, greyEdge = tinted, brightPatch = tinted))
            .issue(Issue.COLOR_CAST)!!
        assertTrue(finding.confidence in 0.45f..0.75f)
        assertTrue(ProfileNarrator.explanation(finding).contains("could be the light itself"))
    }

    @Test fun softEdgesAreReportedOnlyWhenEvenTheSharpestAreSoft() {
        assertNull(profile(d = detail.copy(edgeWidth = 3f)).issue(Issue.SOFT_DETAIL))
        assertTrue(profile(d = detail.copy(sharpestEdgeWidth = 3f)).issue(Issue.SOFT_DETAIL) != null)
        assertNull(profile(d = detail.copy(sharpestEdgeWidth = null, edgeCount = 0)).issue(Issue.SOFT_DETAIL))
    }

    @Test fun noiseIsNotReportedWhenThereWasNoSmoothAreaToMeasureIt() {
        val noisy = detail.copy(lumaNoise = 8f)
        assertTrue(profile(d = noisy).issue(Issue.NOISE) != null)
        assertNull(profile(d = noisy.copy(noiseReliability = 0f)).issue(Issue.NOISE))
    }

    @Test fun paleColourfulSceneIsNotHaze() {
        val pale = lighting.copy(blackPoint = 0.4f, spread = 0.4f)
        val d = detail.copy(darkChannel = 0.5f)
        assertTrue(profile(pale, color.copy(meanChroma = 10f), d).issue(Issue.HAZE) != null)
        assertNull(profile(pale, color.copy(meanChroma = 35f), d).issue(Issue.HAZE))
    }

    @Test fun greyPhotosAreMonochromeNotWarmOrMuted() {
        val p = profile(c = color.copy(meanChroma = 1f, average = Chromaticity(0f, 1f)))
        assertTrue(p.has(Characteristic.MONOCHROME))
        assertFalse(p.has(Characteristic.MUTED))
        assertTrue(ProfileNarrator.summary(p).contains("almost no color"))
    }

    @Test fun histogramStatistics() {
        val h = IntArray(256).also { it[0] = 25; it[100] = 50; it[255] = 25 }
        assertEquals(0f, ToneStatistics.percentile(h, 0.25f), 0f)
        assertEquals(100 / 255f, ToneStatistics.percentile(h, 0.5f), 0f)
        assertEquals(1f, ToneStatistics.percentile(h, 0.99f), 0f)
        assertEquals((100 * 50 + 255 * 25) / 100f / 255f, ToneStatistics.mean(h), 1e-5f)
        val zones = ToneStatistics.zones(h)
        assertEquals(1f, zones.blacks + zones.shadows + zones.midtones + zones.highlights + zones.whites, 1e-5f)
        assertEquals(0f, ToneStatistics.dynamicRangeStops(0.5f, 0.5f), 1e-5f)
    }
}
