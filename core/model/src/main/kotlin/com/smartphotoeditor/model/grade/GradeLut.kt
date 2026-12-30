package com.smartphotoeditor.model.grade

import com.smartphotoeditor.model.HslBand
import com.smartphotoeditor.model.HslShift
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.pow

/**
 * Turns a [GradeStyle] into a 3D lookup table: all of a grade's per-pixel colour maths lives
 * here. Grain and vignette depend on position and are applied by the renderer.
 *
 * Stages: colour balance, selective HSL, monochrome mix, tone and channel curves, saturation,
 * colour wheels, black point, highlight roll-off, skin protection.
 */
object GradeLut {
    const val SIZE = 33

    /**
     * RGB triples for a [size] cube, red changing fastest (the layout `glTexImage3D` expects).
     * [skinProtection] 0..1 holds skin-like colours to their own hue while tone still applies.
     */
    fun build(style: GradeStyle, skinProtection: Float = 0f, size: Int = SIZE): FloatArray {
        val table = FloatArray(size * size * size * 3)
        val mapper = Mapper(style, skinProtection)
        val c = FloatArray(3)
        var at = 0
        for (b in 0 until size) {
            for (g in 0 until size) {
                for (r in 0 until size) {
                    c[0] = r / (size - 1f)
                    c[1] = g / (size - 1f)
                    c[2] = b / (size - 1f)
                    mapper.map(c)
                    table[at++] = c[0]
                    table[at++] = c[1]
                    table[at++] = c[2]
                }
            }
        }
        return table
    }

    /** One colour through [style], for tests and for the colour wheels' own drawing. */
    fun apply(style: GradeStyle, r: Float, g: Float, b: Float, skinProtection: Float = 0f): FloatArray =
        floatArrayOf(r, g, b).also { Mapper(style, skinProtection).map(it) }

    /** The colour direction of a wheel hue: luminance removed, largest component 1. */
    private fun tintDirection(hue: Float): FloatArray {
        val rgb = FloatArray(3)
        ColorMath.hslToRgb(hue, 1f, 0.5f, rgb)
        val y = ColorMath.luma(rgb[0], rgb[1], rgb[2])
        for (i in 0..2) rgb[i] -= y
        val peak = rgb.maxOf { abs(it) }
        for (i in 0..2) rgb[i] /= peak
        return rgb
    }

    private class Mapper(private val s: GradeStyle, private val skinProtection: Float) {
        private val master = s.curve.evaluator()
        private val channels = listOf(s.red, s.green, s.blue).map { it.evaluator() }
        private val tints = ToneRange.entries.map { tintDirection(s.wheel(it).hue) }
        private val bands: List<HslShift> = HslBand.entries.map { s.hsl(it) }
        private val input = FloatArray(3)
        private val toned = FloatArray(3)

        private val warmth = s.warmth / 100f
        private val tintShift = s.tint / 100f
        private val gains = floatArrayOf(
            2f.pow(0.22f * warmth + 0.05f * tintShift),
            2f.pow(-0.14f * tintShift),
            2f.pow(-0.24f * warmth + 0.05f * tintShift),
        )

        fun map(c: FloatArray) {
            c.copyInto(input)
            balance(c)
            if (s.hsl.isNotEmpty()) selective(c)
            if (s.monochrome) monochrome(c)

            ColorMath.retone(c, master(ColorMath.luma(c[0], c[1], c[2])))
            for (i in 0..2) c[i] = channels[i](c[i])
            // What the tone stages alone do, kept for skin protection.
            val tonedY = ColorMath.luma(c[0], c[1], c[2])

            saturate(c)
            wheels(c)
            finish(c)
            if (skinProtection > 0f && !s.monochrome) protectSkin(c, tonedY)
        }

        /** White-balance style gains that leave luminance alone. */
        private fun balance(c: FloatArray) {
            if (warmth == 0f && tintShift == 0f) return
            val y = ColorMath.luma(c[0], c[1], c[2])
            for (i in 0..2) c[i] *= gains[i]
            val now = ColorMath.luma(c[0], c[1], c[2])
            if (now > 0f) for (i in 0..2) c[i] *= y / now
            ColorMath.fit(c, y)
        }

        private fun selective(c: FloatArray) {
            val hi = maxOf(c[0], c[1], c[2])
            val lo = minOf(c[0], c[1], c[2])
            val chromatic = ColorMath.smooth(0.02f, 0.25f, hi - lo)
            if (chromatic == 0f) return
            val l = (hi + lo) * 0.5f
            val saturation = (hi - lo) / (1f - abs(2f * l - 1f)).coerceAtLeast(1e-5f)
            var h = ColorMath.hue(c[0], c[1], c[2])

            // Neighbouring band centres share a pixel between them.
            var lower = bands.lastIndex
            while (h < HslBand.entries[lower].centerHue) lower--
            val upper = (lower + 1) % bands.size
            val from = HslBand.entries[lower].centerHue
            val to = if (upper == 0) 360f else HslBand.entries[upper].centerHue
            val t = ColorMath.smooth(from, to, h)
            fun mix(a: Float, b: Float) = (a + (b - a) * t) / 100f * chromatic

            h = (h + mix(bands[lower].hue, bands[upper].hue) * 30f + 360f) % 360f
            val sat = (saturation * (1f + mix(bands[lower].saturation, bands[upper].saturation))).coerceIn(0f, 1f)
            val light = l.pow(2f.pow(-mix(bands[lower].luminance, bands[upper].luminance) * 0.6f))
            ColorMath.hslToRgb(h, sat, light, c)
        }

        private fun monochrome(c: FloatArray) {
            val m = s.mixer
            val total = (m.red + m.green + m.blue).takeIf { abs(it) > 1f } ?: 100f
            val y = ((c[0] * m.red + c[1] * m.green + c[2] * m.blue) / total).coerceIn(0f, 1f)
            c[0] = y
            c[1] = y
            c[2] = y
        }

        private fun saturate(c: FloatArray) {
            val y = ColorMath.luma(c[0], c[1], c[2])
            val spread = maxOf(c[0], c[1], c[2]) - minOf(c[0], c[1], c[2])
            val byTone = s.shadowSaturation / 100f * (1f - ColorMath.smooth(0.05f, 0.5f, y)) +
                s.highlightSaturation / 100f * ColorMath.smooth(0.5f, 0.95f, y)
            // Vibrance raises muted colours and leaves strong ones almost alone.
            val vibrance = s.vibrance / 100f * (1f - spread).coerceAtLeast(0f).pow(2)
            val factor = (1f + s.saturation / 100f) * (1f + byTone) * (1f + vibrance)
            for (i in 0..2) c[i] = y + (c[i] - y) * factor.coerceAtLeast(0f)
            ColorMath.fit(c, y)
        }

        private fun wheels(c: FloatArray) {
            var y = ColorMath.luma(c[0], c[1], c[2])
            val balance = s.balance / 100f * 0.2f
            val shadow = 1f - ColorMath.smooth(0.05f, 0.6f - balance, y)
            val highlight = ColorMath.smooth(0.4f - balance, 0.95f, y)
            val middle = (1f - shadow - highlight).coerceIn(0f, 1f)
            // Tints fade out at the very ends so black stays black and white stays white.
            val room = ColorMath.smooth(0f, 0.12f, y) * (1f - ColorMath.smooth(0.88f, 1f, y))

            val lift = (s.shadows.luminance * shadow + s.midtones.luminance * middle +
                s.highlights.luminance * highlight) / 100f * 0.16f
            if (lift != 0f) {
                y = (y + lift * ColorMath.smooth(0f, 0.1f, y)).coerceIn(0f, 1f)
                ColorMath.retone(c, y)
            }
            val weights = floatArrayOf(shadow, middle, highlight)
            val amounts = floatArrayOf(s.shadows.amount, s.midtones.amount, s.highlights.amount)
            for (range in 0..2) {
                val k = weights[range] * amounts[range] / 100f * 0.17f * room
                if (k != 0f) for (i in 0..2) c[i] += tints[range][i] * k
            }
            ColorMath.fit(c, y)
        }

        private fun finish(c: FloatArray) {
            val blacks = s.blacks / 100f
            val knee = 1f - 0.4f * s.rolloff / 100f
            val ceiling = 1f - 0.035f * s.rolloff / 100f
            for (i in 0..2) {
                var v = c[i]
                v = if (blacks >= 0f) v + blacks * 0.16f * (1f - v).pow(3)
                else (v - (-blacks) * 0.09f * (1f - v).pow(4)).coerceAtLeast(0f)
                if (s.rolloff > 0f && v > knee) {
                    val span = ceiling - knee
                    v = knee + span * (1f - exp(-(v - knee) / span))
                }
                c[i] = v.coerceIn(0f, 1f)
            }
        }

        private fun protectSkin(c: FloatArray, tonedY: Float) {
            val likelihood = ColorMath.skinLikelihood(input[0], input[1], input[2])
            if (likelihood == 0f) return
            val y = ColorMath.luma(c[0], c[1], c[2])
            input.copyInto(toned)
            ColorMath.retone(toned, (y + tonedY) / 2f)
            val k = likelihood * skinProtection
            for (i in 0..2) c[i] += (toned[i] - c[i]) * k
        }
    }
}
