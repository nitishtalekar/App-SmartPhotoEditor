package com.smartphotoeditor.model

import kotlin.math.max

/**
 * Blurred luminance of the source, used for local contrast (clarity) and for the highlight and
 * shadow masks. It is computed once from a small proxy, so preview and export share it exactly.
 */
class ToneBase(val width: Int, val height: Int, val luma: ByteArray) {

    companion object {
        const val LONG_EDGE = 512

        fun fromArgb(argb: IntArray, width: Int, height: Int): ToneBase {
            require(argb.size == width * height)
            var plane = FloatArray(argb.size) { i ->
                val p = argb[i]
                0.2126f * ((p shr 16) and 255) + 0.7152f * ((p shr 8) and 255) + 0.0722f * (p and 255)
            }
            val radius = max(1, max(width, height) / 48)
            repeat(3) {
                plane = blur(plane, width, height, radius, horizontal = true)
                plane = blur(plane, width, height, radius, horizontal = false)
            }
            return ToneBase(width, height, ByteArray(plane.size) { (plane[it] + 0.5f).toInt().coerceIn(0, 255).toByte() })
        }

        private fun blur(src: FloatArray, w: Int, h: Int, r: Int, horizontal: Boolean): FloatArray {
            val out = FloatArray(src.size)
            val length = if (horizontal) w else h
            val lines = if (horizontal) h else w
            val stride = if (horizontal) 1 else w
            val lineStride = if (horizontal) w else 1
            val norm = 1f / (2 * r + 1)
            for (line in 0 until lines) {
                val start = line * lineStride
                fun at(i: Int) = src[start + i.coerceIn(0, length - 1) * stride]
                var sum = 0f
                for (i in -r..r) sum += at(i)
                for (i in 0 until length) {
                    out[start + i * stride] = sum * norm
                    sum += at(i + r + 1) - at(i - r)
                }
            }
            return out
        }
    }
}
