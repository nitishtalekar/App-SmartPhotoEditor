package com.smartphotoeditor.model

import kotlinx.serialization.Serializable

@Serializable
enum class CurveChannel(val label: String) {
    LUMINANCE("Luma"),
    RGB("RGB"),
    RED("Red"),
    GREEN("Green"),
    BLUE("Blue"),
}

@Serializable
data class CurvePoint(val x: Float, val y: Float)

/**
 * Control points in 0..1 with strictly increasing x. Interpolated with a monotone cubic
 * (Fritsch-Carlson), so the curve never overshoots between points.
 */
@Serializable
data class ToneCurve(val points: List<CurvePoint> = IDENTITY_POINTS) {

    val isIdentity: Boolean get() = points.all { it.x == it.y } && points.first().x == 0f && points.last().x == 1f

    fun evaluator(): (Float) -> Float {
        val p = points.sortedBy { it.x }
        if (p.size < 2) return { it }
        val n = p.size
        val d = FloatArray(n - 1) { (p[it + 1].y - p[it].y) / (p[it + 1].x - p[it].x) }
        val m = FloatArray(n)
        m[0] = d[0]
        m[n - 1] = d[n - 2]
        for (i in 1 until n - 1) m[i] = if (d[i - 1] * d[i] <= 0f) 0f else (d[i - 1] + d[i]) / 2f
        for (i in 0 until n - 1) {
            if (d[i] == 0f) {
                m[i] = 0f
                m[i + 1] = 0f
            } else {
                val a = m[i] / d[i]
                val b = m[i + 1] / d[i]
                val s = a * a + b * b
                if (s > 9f) {
                    val t = 3f / kotlin.math.sqrt(s)
                    m[i] = t * a * d[i]
                    m[i + 1] = t * b * d[i]
                }
            }
        }
        return { x ->
            when {
                x <= p[0].x -> p[0].y
                x >= p[n - 1].x -> p[n - 1].y
                else -> {
                    var i = 0
                    while (x > p[i + 1].x) i++
                    val h = p[i + 1].x - p[i].x
                    val t = (x - p[i].x) / h
                    val t2 = t * t
                    val t3 = t2 * t
                    ((2 * t3 - 3 * t2 + 1) * p[i].y + (t3 - 2 * t2 + t) * h * m[i] +
                        (-2 * t3 + 3 * t2) * p[i + 1].y + (t3 - t2) * h * m[i + 1]).coerceIn(0f, 1f)
                }
            }
        }
    }

    /** Adds a point, or moves an existing one that is within [MIN_GAP] on x. */
    fun withPoint(x: Float, y: Float): ToneCurve {
        val cx = x.coerceIn(0f, 1f)
        val cy = y.coerceIn(0f, 1f)
        val kept = points.filter { kotlin.math.abs(it.x - cx) >= MIN_GAP }
        return ToneCurve((kept + CurvePoint(cx, cy)).sortedBy { it.x })
    }

    /** Moves point [index] without letting it cross its neighbours. End points stay at x = 0 and 1. */
    fun movePoint(index: Int, x: Float, y: Float): ToneCurve {
        if (index !in points.indices) return this
        val nx = when (index) {
            0 -> 0f
            points.lastIndex -> 1f
            else -> x.coerceIn(points[index - 1].x + MIN_GAP, points[index + 1].x - MIN_GAP)
        }
        return ToneCurve(points.toMutableList().also { it[index] = CurvePoint(nx, y.coerceIn(0f, 1f)) })
    }

    fun removePoint(index: Int): ToneCurve =
        if (index <= 0 || index >= points.lastIndex) this
        else ToneCurve(points.filterIndexed { i, _ -> i != index })

    companion object {
        const val MIN_GAP = 0.04f
        val IDENTITY_POINTS = listOf(CurvePoint(0f, 0f), CurvePoint(1f, 1f))
    }
}
