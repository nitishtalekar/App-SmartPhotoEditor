package com.smartphotoeditor.model.grade

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/** Colour helpers on encoded sRGB, 0..1. */
internal object ColorMath {

    fun luma(r: Float, g: Float, b: Float) = 0.2126f * r + 0.7152f * g + 0.0722f * b

    fun smooth(from: Float, to: Float, x: Float): Float {
        val t = ((x - from) / (to - from)).coerceIn(0f, 1f)
        return t * t * (3f - 2f * t)
    }

    /** Hue in degrees of an RGB colour; 0 for grey. */
    fun hue(r: Float, g: Float, b: Float): Float {
        val hi = maxOf(r, g, b)
        val d = hi - minOf(r, g, b)
        if (d < 1e-5f) return 0f
        val h = when (hi) {
            r -> ((g - b) / d + 6f) % 6f
            g -> (b - r) / d + 2f
            else -> (r - g) / d + 4f
        }
        return h * 60f
    }

    fun hslToRgb(h: Float, s: Float, l: Float, out: FloatArray) {
        val chroma = (1f - abs(2f * l - 1f)) * s
        fun channel(n: Float): Float {
            val k = (n + h / 30f) % 12f
            return l - chroma * 0.5f * max(-1f, min(min(k - 3f, 9f - k), 1f))
        }
        out[0] = channel(0f)
        out[1] = channel(8f)
        out[2] = channel(4f)
    }

    /**
     * Moves [c] from its luminance to [to], keeping hue: scaling in the lights, shifting near
     * black, and drawing toward grey instead of clipping a channel.
     */
    fun retone(c: FloatArray, to: Float) {
        val from = luma(c[0], c[1], c[2])
        val weight = smooth(0f, 0.2f, from)
        for (i in 0..2) {
            val scaled = if (from > 0.0001f) c[i] * (to / from) else to
            c[i] = (c[i] + (to - from)) * (1f - weight) + scaled * weight
        }
        fit(c, to)
    }

    /** Pulls an out-of-range colour toward grey level [y] until every channel fits. */
    fun fit(c: FloatArray, y: Float) {
        val level = y.coerceIn(0f, 1f)
        val hi = maxOf(c[0], c[1], c[2])
        if (hi > 1f && hi > level) {
            val k = ((1f - level) / (hi - level)).coerceIn(0f, 1f)
            for (i in 0..2) c[i] = level + (c[i] - level) * k
        }
        val lo = minOf(c[0], c[1], c[2])
        if (lo < 0f && lo < level) {
            val k = (level / (level - lo)).coerceIn(0f, 1f)
            for (i in 0..2) c[i] = level + (c[i] - level) * k
        }
        for (i in 0..2) c[i] = c[i].coerceIn(0f, 1f)
    }

    /** How much a colour looks like it could be skin: warm hue, moderate saturation, not extreme. */
    fun skinLikelihood(r: Float, g: Float, b: Float): Float {
        val hi = maxOf(r, g, b)
        val lo = minOf(r, g, b)
        if (hi <= 0f || hi != r) return 0f
        val saturation = (hi - lo) / hi
        val h = hue(r, g, b)
        val signed = if (h > 180f) h - 360f else h
        val y = luma(r, g, b)
        return smooth(0f, 10f, signed) * (1f - smooth(34f, 46f, signed)) *
            smooth(0.12f, 0.24f, saturation) * (1f - smooth(0.62f, 0.78f, saturation)) *
            smooth(0.14f, 0.28f, y) * (1f - smooth(0.82f, 0.94f, y))
    }
}
