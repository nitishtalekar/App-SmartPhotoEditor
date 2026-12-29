package com.smartphotoeditor.model

import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlinx.serialization.Serializable

/** Crop rectangle as fractions of the frame (the image after rotation, flip and straighten). */
@Serializable
data class NormRect(val left: Float = 0f, val top: Float = 0f, val right: Float = 1f, val bottom: Float = 1f) {
    val width: Float get() = right - left
    val height: Float get() = bottom - top
    val isFull: Boolean get() = left == 0f && top == 0f && right == 1f && bottom == 1f
}

/** [ratio] is width / height; null means unconstrained, and ORIGINAL follows the frame. */
@Serializable
enum class AspectPreset(val label: String, val ratio: Float?) {
    FREE("Free", null),
    ORIGINAL("Original", null),
    SQUARE("1:1", 1f),
    R4_5("4:5", 4f / 5f),
    R5_4("5:4", 5f / 4f),
    R3_2("3:2", 3f / 2f),
    R2_3("2:3", 2f / 3f),
    R4_3("4:3", 4f / 3f),
    R3_4("3:4", 3f / 4f),
    R16_9("16:9", 16f / 9f),
    R9_16("9:16", 9f / 16f),
}

data class PixelSize(val width: Int, val height: Int) {
    val longEdge: Int get() = max(width, height)

    fun fitLongEdge(limit: Int): PixelSize =
        if (longEdge <= limit) this
        else {
            val s = limit.toFloat() / longEdge
            PixelSize(max(1, (width * s).roundToInt()), max(1, (height * s).roundToInt()))
        }
}

/**
 * Non-destructive geometry, applied in this order to the upright (EXIF-corrected) image:
 * quarter turns (clockwise), flips, straighten (zoomed so no empty corners appear), crop.
 */
@Serializable
data class Geometry(
    val quarterTurns: Int = 0,
    val flipHorizontal: Boolean = false,
    val flipVertical: Boolean = false,
    val straightenDegrees: Float = 0f,
    val crop: NormRect = NormRect(),
    val aspect: AspectPreset = AspectPreset.FREE,
) {
    val isNeutral: Boolean
        get() = quarterTurns == 0 && !flipHorizontal && !flipVertical && straightenDegrees == 0f && crop.isFull

    fun rotateClockwise(): Geometry = copy(
        quarterTurns = (quarterTurns + 1) % 4,
        // A clockwise turn after a flip equals the other-axis flip after the turn.
        flipHorizontal = flipVertical,
        flipVertical = flipHorizontal,
        crop = NormRect(1f - crop.bottom, crop.left, 1f - crop.top, crop.right),
        aspect = when (aspect) {
            AspectPreset.R4_5 -> AspectPreset.R5_4
            AspectPreset.R5_4 -> AspectPreset.R4_5
            AspectPreset.R3_2 -> AspectPreset.R2_3
            AspectPreset.R2_3 -> AspectPreset.R3_2
            AspectPreset.R4_3 -> AspectPreset.R3_4
            AspectPreset.R3_4 -> AspectPreset.R4_3
            AspectPreset.R16_9 -> AspectPreset.R9_16
            AspectPreset.R9_16 -> AspectPreset.R16_9
            else -> aspect
        },
    )

    fun mirrorHorizontally(): Geometry = copy(
        flipHorizontal = !flipHorizontal,
        straightenDegrees = 0f - straightenDegrees,
        crop = NormRect(1f - crop.right, crop.top, 1f - crop.left, crop.bottom),
    )

    fun mirrorVertically(): Geometry = copy(
        flipVertical = !flipVertical,
        straightenDegrees = 0f - straightenDegrees,
        crop = NormRect(crop.left, 1f - crop.bottom, crop.right, 1f - crop.top),
    )

    /** Frame size for an upright image of size [upright]. */
    fun frameSize(upright: PixelSize): PixelSize =
        if (quarterTurns % 2 == 0) upright else PixelSize(upright.height, upright.width)

    /** Zoom needed so a frame tilted by [straightenDegrees] still covers itself. */
    fun straightenScale(frame: PixelSize): Float {
        val rad = Math.toRadians(straightenDegrees.toDouble())
        val ratio = max(frame.width.toFloat() / frame.height, frame.height.toFloat() / frame.width)
        return (abs(cos(rad)) + abs(sin(rad)) * ratio).toFloat()
    }

    /** Output size that keeps one output pixel per source pixel. */
    fun outputSize(upright: PixelSize): PixelSize {
        val frame = frameSize(upright)
        val s = straightenScale(frame)
        return PixelSize(
            max(1, (crop.width * frame.width / s).roundToInt()),
            max(1, (crop.height * frame.height / s).roundToInt()),
        )
    }

    /**
     * Maps output pixel coordinates to pixel coordinates of the stored (pre-EXIF) image.
     * [exifOrientation] is the EXIF tag value 1..8.
     */
    fun outputToSource(source: PixelSize, exifOrientation: Int, output: PixelSize): Affine {
        val upright = uprightSize(source, exifOrientation)
        val frame = frameSize(upright)
        val fw = frame.width.toFloat()
        val fh = frame.height.toFloat()
        val s = straightenScale(frame)
        val rad = Math.toRadians(straightenDegrees.toDouble())
        val cs = cos(rad).toFloat() / s
        val sn = sin(rad).toFloat() / s

        val toFrame = Affine(
            crop.width * fw / output.width, 0f, crop.left * fw,
            0f, crop.height * fh / output.height, crop.top * fh,
        )
        val unStraighten = Affine.translate(-fw / 2, -fh / 2)
            .then(Affine(cs, sn, 0f, -sn, cs, 0f))
            .then(Affine.scale(if (flipHorizontal) -1f else 1f, if (flipVertical) -1f else 1f))
            .then(Affine.translate(fw / 2, fh / 2))
        val uw = upright.width.toFloat()
        val uh = upright.height.toFloat()
        val unTurn = when (quarterTurns % 4) {
            1 -> Affine(0f, 1f, 0f, -1f, 0f, uh)
            2 -> Affine(-1f, 0f, uw, 0f, -1f, uh)
            3 -> Affine(0f, -1f, uw, 1f, 0f, 0f)
            else -> Affine.IDENTITY
        }
        return toFrame.then(unStraighten).then(unTurn).then(uprightToSource(source, exifOrientation))
    }

    /** Largest centred crop with the preset's ratio. FREE leaves the crop unchanged. */
    fun withAspect(preset: AspectPreset, upright: PixelSize): Geometry {
        if (preset == AspectPreset.FREE) return copy(aspect = preset)
        val frame = frameSize(upright)
        val frameRatio = frame.width.toFloat() / frame.height
        val ratio = preset.ratio ?: frameRatio
        val w = min(1f, ratio / frameRatio)
        val h = min(1f, frameRatio / ratio)
        return copy(aspect = preset, crop = NormRect((1 - w) / 2, (1 - h) / 2, (1 + w) / 2, (1 + h) / 2))
    }

    companion object {
        const val MAX_STRAIGHTEN = 30f

        fun uprightSize(source: PixelSize, exifOrientation: Int): PixelSize =
            if (exifOrientation in 5..8) PixelSize(source.height, source.width) else source

        fun uprightToSource(source: PixelSize, exifOrientation: Int): Affine {
            val w = source.width.toFloat()
            val h = source.height.toFloat()
            return when (exifOrientation) {
                2 -> Affine(-1f, 0f, w, 0f, 1f, 0f)
                3 -> Affine(-1f, 0f, w, 0f, -1f, h)
                4 -> Affine(1f, 0f, 0f, 0f, -1f, h)
                5 -> Affine(0f, 1f, 0f, 1f, 0f, 0f)
                6 -> Affine(0f, 1f, 0f, -1f, 0f, h)
                7 -> Affine(0f, -1f, w, -1f, 0f, h)
                8 -> Affine(0f, -1f, w, 1f, 0f, 0f)
                else -> Affine.IDENTITY
            }
        }
    }
}
