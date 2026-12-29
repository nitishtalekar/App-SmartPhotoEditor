package com.smartphotoeditor.model

/** 2D affine map: x' = a*x + b*y + c, y' = d*x + e*y + f. */
data class Affine(val a: Float, val b: Float, val c: Float, val d: Float, val e: Float, val f: Float) {

    fun mapX(x: Float, y: Float): Float = a * x + b * y + c
    fun mapY(x: Float, y: Float): Float = d * x + e * y + f

    /** Returns the map that applies this first and then [next]. */
    fun then(next: Affine): Affine = Affine(
        next.a * a + next.b * d,
        next.a * b + next.b * e,
        next.a * c + next.b * f + next.c,
        next.d * a + next.e * d,
        next.d * b + next.e * e,
        next.d * c + next.e * f + next.f,
    )

    /** Column-major 3x3 for glUniformMatrix3fv. */
    fun toColumnMajor3x3(): FloatArray = floatArrayOf(a, d, 0f, b, e, 0f, c, f, 1f)

    companion object {
        val IDENTITY = Affine(1f, 0f, 0f, 0f, 1f, 0f)
        fun translate(x: Float, y: Float) = Affine(1f, 0f, x, 0f, 1f, y)
        fun scale(x: Float, y: Float) = Affine(x, 0f, 0f, 0f, y, 0f)
    }
}
