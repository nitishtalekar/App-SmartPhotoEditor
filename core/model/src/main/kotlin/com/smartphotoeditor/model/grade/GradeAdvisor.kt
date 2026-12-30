package com.smartphotoeditor.model.grade

import com.smartphotoeditor.model.recommend.Frame
import kotlin.math.abs

data class GradeSuggestion(val styleId: String, val reason: String)

/** Judges what a grade does to a rendered picture. It picks no winner. */
object GradeAdvisor {

    /** What a style costs this photo: lost detail at both ends, garish colour, distorted skin. */
    fun harm(base: Frame, graded: Frame): Float {
        require(base.argb.size == graded.argb.size)
        var clippedHigh = 0
        var clippedLow = 0
        var garish = 0
        var skinWeight = 0f
        var skinError = 0f
        for (i in base.argb.indices) {
            val a = base.argb[i]
            val b = graded.argb[i]
            val r0 = ((a shr 16) and 255) / 255f
            val g0 = ((a shr 8) and 255) / 255f
            val b0 = (a and 255) / 255f
            val r1 = ((b shr 16) and 255) / 255f
            val g1 = ((b shr 8) and 255) / 255f
            val b1 = (b and 255) / 255f
            val y0 = ColorMath.luma(r0, g0, b0)
            val y1 = ColorMath.luma(r1, g1, b1)
            if (y1 > 0.985f && y0 <= 0.985f) clippedHigh++
            if (y1 < 0.012f && y0 >= 0.03f) clippedLow++
            val hi0 = maxOf(r0, g0, b0)
            val hi1 = maxOf(r1, g1, b1)
            val s0 = if (hi0 > 0f) (hi0 - minOf(r0, g0, b0)) / hi0 else 0f
            val s1 = if (hi1 > 0f) (hi1 - minOf(r1, g1, b1)) / hi1 else 0f
            if (s1 > 0.9f && s0 <= 0.9f && hi1 > 0.2f) garish++
            val skin = ColorMath.skinLikelihood(r0, g0, b0)
            if (skin > 0f && hi1 - minOf(r1, g1, b1) > 0.04f) {
                var turn = abs(ColorMath.hue(r1, g1, b1) - ColorMath.hue(r0, g0, b0))
                if (turn > 180f) turn = 360f - turn
                skinWeight += skin
                skinError += skin * turn
            }
        }
        val n = base.argb.size.toFloat()
        var harm = clippedHigh / n * 4f + clippedLow / n * 3f + garish / n * 2f
        if (skinWeight > n * 0.02f) harm += ((skinError / skinWeight - 6f) / 30f).coerceIn(0f, 0.6f)
        return harm
    }

    /** Mean absolute channel difference in 8-bit levels. */
    fun difference(a: Frame, b: Frame): Float {
        var sum = 0L
        for (i in a.argb.indices) {
            val p = a.argb[i]
            val q = b.argb[i]
            sum += abs(((p shr 16) and 255) - ((q shr 16) and 255)) +
                abs(((p shr 8) and 255) - ((q shr 8) and 255)) + abs((p and 255) - (q and 255))
        }
        return sum / (a.argb.size * 3f)
    }
}
