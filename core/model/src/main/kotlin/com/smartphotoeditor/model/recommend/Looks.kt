package com.smartphotoeditor.model.recommend

import com.smartphotoeditor.model.Adjustment
import com.smartphotoeditor.model.EditState
import com.smartphotoeditor.model.HslBand
import com.smartphotoeditor.model.HslShift
import com.smartphotoeditor.model.analysis.ImageProfile
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/*
 * The looks beyond the corrections. Each has its own intent, is offered only where the photo has
 * room for it, and sizes its moves by measuring renders: a control is turned until the picture
 * reaches a target set from its own measurements, or until it would start to lose detail.
 */
internal class Looks(
    private val profile: ImageProfile,
    private val intent: Intent,
    private val measure: suspend (EditState) -> RenderStats,
) {

    /** The corrected [state] taken toward [look], or null when the photo has no room for it. */
    suspend fun apply(look: Look, state: EditState): EditState? {
        val start = measure(state)
        val image = start.image
        val edit = Edit(state, start)
        when (look) {
            Look.SUGGESTED -> return state
            Look.BRIGHT -> {
                if (intent.lowKey || image.median > 0.66f || image.nearWhite > 0.25f) return null
                val median = min(0.7f, image.median + 0.14f)
                edit.until(Adjustment.EXPOSURE, 0.9f) { it.image.median >= median }
                edit.until(Adjustment.SHADOWS, 40f) { it.image.deepShadow <= image.deepShadow * 0.4f }
                edit.by(Adjustment.BLACKS, 14f)
                edit.by(Adjustment.CONTRAST, -10f)
                if (image.nearWhite > 0.03f) edit.by(Adjustment.HIGHLIGHTS, -28f)
            }
            Look.DEEP -> {
                if (image.median < 0.22f) return null
                val median = max(0.2f, image.median - 0.11f)
                val spread = min(0.93f, image.spread + 0.1f)
                edit.until(Adjustment.EXPOSURE, -0.7f) { it.image.median <= median }
                edit.until(Adjustment.CONTRAST, 36f) { it.image.spread >= spread }
                edit.by(Adjustment.BLACKS, -18f)
                edit.by(Adjustment.HIGHLIGHTS, -20f)
                edit.by(Adjustment.CLARITY, 14f)
                edit.by(Adjustment.VIGNETTE, -30f)
            }
            Look.COLOR -> {
                if (intent.monochrome || image.chroma > 38f) return null
                edit.until(Adjustment.VIBRANCE, 60f) { it.image.chroma >= image.chroma * 1.3f + 3f }
                edit.until(Adjustment.SATURATION, 22f) { it.image.chroma >= image.chroma * 1.5f + 5f }
                edit.by(Adjustment.CONTRAST, 10f)
                for (band in paletteBands()) {
                    val sky = band == HslBand.BLUE || band == HslBand.AQUA
                    edit.band(band, saturation = 22f, luminance = if (sky) -14f else 0f)
                }
            }
            Look.WARM -> {
                if (intent.monochrome || image.meanB > 16f) return null
                edit.until(Adjustment.TEMPERATURE, 65f) { it.image.meanB >= image.meanB + 11f }
                edit.by(Adjustment.TINT, 4f)
                edit.by(Adjustment.SHADOWS, 10f)
                for (band in listOf(HslBand.ORANGE, HslBand.YELLOW)) {
                    if (share(band) > 0.05f) edit.band(band, saturation = 10f, luminance = 8f)
                }
            }
            Look.COOL -> {
                if (intent.monochrome || image.meanB < -12f) return null
                edit.until(Adjustment.TEMPERATURE, -65f) { it.image.meanB <= image.meanB - 11f }
                edit.by(Adjustment.SATURATION, -8f)
                edit.by(Adjustment.WHITES, 10f)
                edit.by(Adjustment.HIGHLIGHTS, -10f)
                if (share(HslBand.BLUE) > 0.05f) edit.band(HslBand.BLUE, saturation = 18f, luminance = -8f)
            }
            Look.SOFT -> {
                // A flat photo has no contrast to spare.
                if (image.spread < 0.6f) return null
                edit.by(Adjustment.FADE, 32f)
                edit.by(Adjustment.CONTRAST, -18f)
                edit.by(Adjustment.HIGHLIGHTS, -25f)
                edit.by(Adjustment.SHADOWS, 18f)
                edit.by(Adjustment.CLARITY, -14f)
                if (!intent.monochrome) edit.by(Adjustment.SATURATION, -14f)
            }
            Look.CRISP -> {
                if (intent.noisy || start.detail.noise > 6f) return null
                val local = image.localContrast * 1.4f + 0.008f
                edit.until(Adjustment.CLARITY, 45f) { it.image.localContrast >= local }
                edit.by(Adjustment.SHARPNESS, 25f)
                edit.by(Adjustment.SHADOWS, 16f)
                if (image.nearWhite > 0.02f) edit.by(Adjustment.HIGHLIGHTS, -22f)
            }
        }
        return edit.state
    }

    private inner class Edit(var state: EditState, private val start: RenderStats) {

        fun by(adjustment: Adjustment, delta: Float) {
            state = state.with(adjustment, adjustment.coerce(state[adjustment] + delta))
        }

        fun band(band: HslBand, saturation: Float = 0f, luminance: Float = 0f) {
            val now = state.hsl(band)
            state = state.withHsl(
                band, HslShift(now.hue, now.saturation + saturation, now.luminance + luminance),
            )
        }

        /** The least of [adjustment], up to [end], that [reached] accepts without doing harm. */
        suspend fun until(adjustment: Adjustment, end: Float, reached: (RenderStats) -> Boolean) {
            val from = state
            fun at(share: Float) = from.with(adjustment, adjustment.coerce(from[adjustment] + end * share))
            if (reached(measure(from))) return
            var low = 0f
            var high = 1f
            var chosen = measure(at(1f)).let { if (reached(it) || harmed(it)) null else 1f }
            if (chosen == null) {
                repeat(STEPS) {
                    val middle = (low + high) / 2
                    val result = measure(at(middle))
                    if (reached(result) || harmed(result)) high = middle else low = middle
                }
                chosen = if (harmed(measure(at(high)))) low else high
            }
            if (abs(chosen) > 0f) state = at(chosen)
        }

        private fun harmed(now: RenderStats): Boolean {
            val a = start.image
            val b = now.image
            return b.clippedHigh - a.clippedHigh > 0.02f || b.clippedLow - a.clippedLow > 0.04f ||
                b.channelClipped - a.channelClipped > 0.03f || b.oversaturated - a.oversaturated > 0.1f
        }
    }

    private fun share(band: HslBand) =
        profile.measurements.color.hueBands.firstOrNull { it.band == band }?.fraction ?: 0f

    /** The band that covers most of the photo, and the one holding its most colourful swatch. */
    private fun paletteBands(): List<HslBand> {
        val color = profile.measurements.color
        val main = color.hueBands.filter { it.saturation < 0.75f && it.fraction > 0.06f }
            .maxByOrNull { it.fraction }?.band
        val accent = color.palette.mapNotNull { swatch ->
            val r = (swatch.argb shr 16 and 255) / 255f
            val g = (swatch.argb shr 8 and 255) / 255f
            val b = (swatch.argb and 255) / 255f
            val high = maxOf(r, g, b)
            val range = high - minOf(r, g, b)
            if (range < 0.15f) return@mapNotNull null
            val hue = 60f * when (high) {
                r -> ((g - b) / range + 6f) % 6f
                g -> (b - r) / range + 2f
                else -> (r - g) / range + 4f
            }
            val band = HslBand.entries.minBy { abs((hue - it.centerHue + 540f) % 360f - 180f) }
            band to range
        }.filter { it.first != main }.maxByOrNull { it.second }?.first
        return listOfNotNull(main, accent)
    }

    private companion object {
        const val STEPS = 4
    }
}
