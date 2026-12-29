package com.smartphotoeditor.model.analysis

import kotlin.math.abs
import kotlin.math.hypot

/**
 * Turns measurements into characteristics and possible issues. Deliberately conservative: a
 * dark photo is not assumed to be underexposed, nor a warm one to be wrongly balanced, and
 * anything that depends on intent carries a confidence well below certainty.
 *
 * Thresholds are engineering judgements checked against synthetic images and a few photographs,
 * not a trained model.
 */
object ProfileInterpreter {

    fun interpret(measurements: Measurements): ImageProfile = ImageProfile(
        ImageProfile.VERSION,
        measurements,
        characteristics(measurements),
        issues(measurements).sortedByDescending { it.confidence },
    )

    /** 0 at [from], 1 at [to]; works in either direction. */
    private fun ramp(value: Float, from: Float, to: Float) = ((value - from) / (to - from)).coerceIn(0f, 1f)

    private fun evidence(vararg items: Pair<Measure, Float>) = items.map { Evidence(it.first, it.second) }

    private fun characteristics(m: Measurements): List<Finding<Characteristic>> {
        val l = m.lighting
        val c = m.color
        val found = mutableListOf<Finding<Characteristic>>()
        fun add(kind: Characteristic, confidence: Float, vararg items: Pair<Measure, Float>) {
            found += Finding(kind, confidence.coerceIn(0f, 0.95f), evidence(*items))
        }

        if (l.median < 0.24f && l.percentiles.p75 < 0.42f) {
            add(Characteristic.LOW_LIGHT, 0.5f + 0.4f * ramp(l.median, 0.24f, 0.08f), Measure.MEDIAN to l.median)
        }
        if (l.spread < 0.38f && l.localContrast < 0.06f && found.none { it.kind == Characteristic.LOW_LIGHT }) {
            add(Characteristic.FLAT_LIGHT, 0.45f + 0.4f * ramp(l.spread, 0.38f, 0.15f),
                Measure.SPREAD to l.spread, Measure.LOCAL_CONTRAST to l.localContrast)
        }
        val bothEnds = l.zones.blacks + l.zones.shadows > 0.2f && l.zones.highlights + l.zones.whites > 0.12f
        if (l.spread > 0.72f && bothEnds) {
            add(Characteristic.HIGH_CONTRAST, 0.55f + 0.35f * ramp(l.spread, 0.72f, 0.95f), Measure.SPREAD to l.spread)
        }
        val difference = l.surroundMedian - l.centerMedian
        if (difference > 0.25f && l.surroundMedian > 0.55f && l.centerMedian < 0.42f) {
            // Position alone cannot tell a backlit subject from a dark object against a pale wall.
            add(Characteristic.BACKLIT, 0.3f + 0.3f * ramp(difference, 0.25f, 0.55f),
                Measure.CENTER_MEDIAN to l.centerMedian, Measure.SURROUND_MEDIAN to l.surroundMedian)
        }
        if (c.meanChroma < 4f) {
            add(Characteristic.MONOCHROME, 0.95f - 0.1f * c.meanChroma / 4f, Measure.CHROMA to c.meanChroma)
        } else {
            if (c.average.b > 9f && c.average.a > -6f) {
                add(Characteristic.WARM, 0.5f + 0.4f * ramp(c.average.b, 9f, 30f), Measure.AVERAGE_B to c.average.b)
            } else if (c.average.b < -7f) {
                add(Characteristic.COOL, 0.5f + 0.4f * ramp(c.average.b, -7f, -28f), Measure.AVERAGE_B to c.average.b)
            }
            if (c.meanChroma < 14f) {
                add(Characteristic.MUTED, 0.5f + 0.4f * ramp(c.meanChroma, 14f, 6f), Measure.CHROMA to c.meanChroma)
            } else if (c.meanChroma > 42f || c.highlySaturated > 0.3f) {
                add(Characteristic.VIVID, 0.5f + 0.4f * maxOf(ramp(c.meanChroma, 42f, 65f), ramp(c.highlySaturated, 0.3f, 0.6f)),
                    Measure.CHROMA to c.meanChroma, Measure.HIGHLY_SATURATED to c.highlySaturated)
            }
        }
        return found
    }

    private fun issues(m: Measurements): List<Finding<Issue>> {
        val l = m.lighting
        val c = m.color
        val d = m.detail
        val found = mutableListOf<Finding<Issue>>()
        fun add(kind: Issue, confidence: Float, vararg items: Pair<Measure, Float>) {
            found += Finding(kind, confidence.coerceIn(0f, 0.95f), evidence(*items))
        }

        if (l.highlightClipped > 0.005f) {
            add(Issue.HIGHLIGHT_CLIPPING, 0.55f + 0.4f * ramp(l.highlightClipped, 0.005f, 0.08f),
                Measure.HIGHLIGHT_CLIPPED to l.highlightClipped)
        }
        if (l.shadowClipped > 0.02f) {
            add(Issue.SHADOW_CLIPPING, 0.45f + 0.4f * ramp(l.shadowClipped, 0.02f, 0.2f),
                Measure.SHADOW_CLIPPED to l.shadowClipped)
        }
        // Dark with nothing bright anywhere. Night scenes with lamps keep a high 99th percentile.
        if (l.median < 0.25f && l.percentiles.p99 < 0.7f) {
            add(Issue.DARK_EXPOSURE, 0.3f + 0.35f * ramp(l.percentiles.p99, 0.7f, 0.3f),
                Measure.MEDIAN to l.median, Measure.P99 to l.percentiles.p99)
        }
        if (l.median > 0.76f && l.percentiles.p01 > 0.3f) {
            add(Issue.BRIGHT_EXPOSURE, 0.3f + 0.35f * ramp(l.percentiles.p01, 0.3f, 0.65f),
                Measure.MEDIAN to l.median, Measure.P01 to l.percentiles.p01)
        }
        val range = l.whitePoint - l.blackPoint
        if (range < 0.6f) {
            add(Issue.LOW_CONTRAST, 0.35f + 0.4f * ramp(range, 0.6f, 0.25f),
                Measure.BLACK_POINT to l.blackPoint, Measure.WHITE_POINT to l.whitePoint)
        }
        colorCast(c)?.let { found += it }
        if (c.clipping.worstHigh > 0.04f && c.clipping.worstHigh > l.highlightClipped * 3 + 0.02f) {
            add(Issue.CHANNEL_CLIPPING, 0.45f + 0.35f * ramp(c.clipping.worstHigh, 0.04f, 0.25f),
                Measure.CHANNEL_CLIPPED to c.clipping.worstHigh)
        }
        val sharpest = d.sharpestEdgeWidth
        if (sharpest != null && sharpest > 1.7f) {
            val support = ramp(d.edgeCount.toFloat(), 200f, 3000f)
            add(Issue.SOFT_DETAIL, (0.35f + 0.5f * ramp(sharpest, 1.7f, 4f)) * (0.6f + 0.4f * support),
                Measure.SHARPEST_EDGE to sharpest)
        }
        if ((d.lumaNoise > 3.5f || d.chromaNoise > 3f) && d.noiseReliability > 0.2f) {
            val strength = maxOf(ramp(d.lumaNoise, 3.5f, 12f), ramp(d.chromaNoise, 3f, 9f))
            add(Issue.NOISE, (0.4f + 0.45f * strength) * (0.5f + 0.5f * d.noiseReliability),
                Measure.LUMA_NOISE to d.lumaNoise, Measure.CHROMA_NOISE to d.chromaNoise)
        }
        // A pale subject also has a high dark channel, so reduced contrast and colour are required too.
        if (d.darkChannel > 0.38f && l.blackPoint > 0.15f && l.spread < 0.6f && c.meanChroma < 24f) {
            add(Issue.HAZE, 0.25f + 0.25f * ramp(d.darkChannel, 0.38f, 0.65f),
                Measure.DARK_CHANNEL to d.darkChannel, Measure.BLACK_POINT to l.blackPoint)
        }
        return found
    }

    /**
     * A cast is only suggested when the light-colour estimates agree. It can never be certain:
     * sunsets, tungsten rooms and single-coloured subjects look the same to statistics.
     */
    private fun colorCast(c: ColorMetrics): Finding<Issue>? {
        val estimates = listOfNotNull(c.greyWorld, c.greyEdge, c.brightPatch)
        val a = estimates.map { it.a }.average().toFloat()
        val b = estimates.map { it.b }.average().toFloat()
        val strength = hypot(a, b)
        if (strength < 6f) return null
        val disagreement = estimates.maxOf { hypot(it.a - a, it.b - b) }
        val agreement = 1f - ramp(disagreement / strength, 0.3f, 1f)
        val neutralSupport = 0.55f + 0.45f * ramp(c.nearNeutral, 0f, 0.15f)
        val dominantHue = c.hueBands.maxOfOrNull { it.fraction } ?: 0f
        // One hue covering the frame is more likely the subject, the more strongly coloured it is.
        val subjectColour = 1f - 0.6f * ramp(dominantHue, 0.55f, 0.85f) * ramp(c.meanChroma, 15f, 35f)
        val confidence = 0.7f * agreement * neutralSupport * subjectColour * (0.6f + 0.4f * ramp(strength, 6f, 18f))
        if (confidence < 0.2f || (abs(a) < 2f && abs(b) < 2f)) return null
        return Finding(
            Issue.COLOR_CAST, confidence,
            evidence(Measure.CAST_A to a, Measure.CAST_B to b, Measure.NEAR_NEUTRAL to c.nearNeutral),
        )
    }
}
