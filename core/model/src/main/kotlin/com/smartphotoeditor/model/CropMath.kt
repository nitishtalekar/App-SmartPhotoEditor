package com.smartphotoeditor.model

import kotlin.math.abs
import kotlin.math.min

enum class CropHandle { TOP_LEFT, TOP_RIGHT, BOTTOM_LEFT, BOTTOM_RIGHT, MOVE }

object CropMath {
    const val MIN_SIZE = 0.08f

    /**
     * Drags [handle] by (dx, dy) in frame fractions. [ratio] is the locked width / height of the
     * crop expressed in frame fractions, or null when unconstrained.
     */
    fun drag(rect: NormRect, handle: CropHandle, dx: Float, dy: Float, ratio: Float?): NormRect {
        if (handle == CropHandle.MOVE) {
            val mx = dx.coerceIn(-rect.left, 1f - rect.right)
            val my = dy.coerceIn(-rect.top, 1f - rect.bottom)
            return NormRect(rect.left + mx, rect.top + my, rect.right + mx, rect.bottom + my)
        }
        val left = handle == CropHandle.TOP_LEFT || handle == CropHandle.BOTTOM_LEFT
        val top = handle == CropHandle.TOP_LEFT || handle == CropHandle.TOP_RIGHT
        val anchorX = if (left) rect.right else rect.left
        val anchorY = if (top) rect.bottom else rect.top
        val maxW = if (left) anchorX else 1f - anchorX
        val maxH = if (top) anchorY else 1f - anchorY
        var w = (rect.width + if (left) -dx else dx).coerceIn(min(MIN_SIZE, maxW), maxW)
        var h = (rect.height + if (top) -dy else dy).coerceIn(min(MIN_SIZE, maxH), maxH)
        if (ratio != null) {
            if (abs(dx) >= abs(dy * ratio)) h = w / ratio else w = h * ratio
            val shrink = min(1f, min(maxW / w, maxH / h))
            w *= shrink
            h *= shrink
        }
        val x0 = if (left) anchorX - w else anchorX
        val y0 = if (top) anchorY - h else anchorY
        return NormRect(
            x0.coerceAtLeast(0f), y0.coerceAtLeast(0f),
            (x0 + w).coerceAtMost(1f), (y0 + h).coerceAtMost(1f),
        )
    }
}
