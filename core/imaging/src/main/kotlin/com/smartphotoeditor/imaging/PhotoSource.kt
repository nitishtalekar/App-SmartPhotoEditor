package com.smartphotoeditor.imaging

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapRegionDecoder
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorSpace
import android.graphics.Matrix
import android.graphics.Rect
import androidx.exifinterface.media.ExifInterface
import com.smartphotoeditor.model.Geometry
import com.smartphotoeditor.model.PixelSize
import com.smartphotoeditor.model.ToneBase
import java.io.Closeable
import java.io.File
import java.io.IOException
import kotlin.math.max

class UnsupportedImageException(message: String) : IOException(message)

/**
 * Read-only access to a stored original. All decodes are 8-bit sRGB (embedded profiles such as
 * Display P3 are converted by the platform decoder), in the file's stored orientation.
 */
class PhotoSource private constructor(
    val file: File,
    val rawSize: PixelSize,
    val exifOrientation: Int,
    val mimeType: String,
) {
    val uprightSize: PixelSize get() = Geometry.uprightSize(rawSize, exifOrientation)

    /** Whole image in stored orientation with its long edge at most [longEdge]. Blocking. */
    fun decodeProxy(longEdge: Int): Bitmap {
        val options = decodeOptions()
        options.inSampleSize = sampleSizeFor(rawSize.longEdge.toFloat() / longEdge)
        val decoded = BitmapFactory.decodeFile(file.path, options)
            ?: throw UnsupportedImageException("The photo could not be decoded.")
        val target = rawSize.fitLongEdge(longEdge)
        val scaled =
            if (decoded.width > target.width || decoded.height > target.height) {
                Bitmap.createScaledBitmap(decoded, target.width, target.height, true)
                    .also { if (it !== decoded) decoded.recycle() }
            } else decoded
        return flatten(scaled)
    }

    fun openRegions(): RegionReader {
        @Suppress("DEPRECATION")
        val decoder = BitmapRegionDecoder.newInstance(file.path, false)
            ?: throw UnsupportedImageException("The photo could not be decoded.")
        return RegionReader(decoder)
    }

    /** Local-tone map shared by preview and export. Blocking. */
    fun toneBase(): ToneBase {
        val small = decodeProxy(ToneBase.LONG_EDGE)
        val pixels = IntArray(small.width * small.height)
        small.getPixels(pixels, 0, small.width, 0, 0, small.width, small.height)
        return ToneBase.fromArgb(pixels, small.width, small.height).also { small.recycle() }
    }

    /** Upright (EXIF-applied) copy, for thumbnails and future analysis. Blocking. */
    fun decodeUpright(longEdge: Int): Bitmap {
        val raw = decodeProxy(longEdge)
        val matrix = Matrix()
        when (exifOrientation) {
            2 -> matrix.postScale(-1f, 1f)
            3 -> matrix.postRotate(180f)
            4 -> matrix.postScale(1f, -1f)
            5 -> { matrix.postRotate(90f); matrix.postScale(-1f, 1f) }
            6 -> matrix.postRotate(90f)
            7 -> { matrix.postRotate(270f); matrix.postScale(-1f, 1f) }
            8 -> matrix.postRotate(270f)
            else -> return raw
        }
        return Bitmap.createBitmap(raw, 0, 0, raw.width, raw.height, matrix, true)
            .also { if (it !== raw) raw.recycle() }
    }

    class RegionReader(private val decoder: BitmapRegionDecoder) : Closeable {
        fun decode(region: Rect, sampleSize: Int): Bitmap {
            val options = decodeOptions().apply { inSampleSize = sampleSize }
            val bitmap = decoder.decodeRegion(region, options)
                ?: throw UnsupportedImageException("A region of the photo could not be decoded.")
            return flatten(bitmap)
        }

        override fun close() = decoder.recycle()
    }

    companion object {
        val SUPPORTED_TYPES = setOf("image/jpeg", "image/png")
        private const val MAX_PIXELS = 120_000_000L

        /** Blocking. Throws [UnsupportedImageException] for anything but a readable JPEG or PNG. */
        fun open(file: File): PhotoSource {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(file.path, bounds)
            val mime = bounds.outMimeType
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0 || mime == null) {
                throw UnsupportedImageException("This file is not a readable image.")
            }
            if (mime !in SUPPORTED_TYPES) {
                throw UnsupportedImageException("Only JPEG and PNG photos are supported.")
            }
            if (bounds.outWidth.toLong() * bounds.outHeight > MAX_PIXELS) {
                throw UnsupportedImageException("This photo is larger than 120 megapixels.")
            }
            val orientation = ExifInterface(file).getAttributeInt(
                ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL,
            )
            return PhotoSource(
                file,
                PixelSize(bounds.outWidth, bounds.outHeight),
                if (orientation in 1..8) orientation else 1,
                mime,
            )
        }

        /** Largest power of two that does not shrink below the target (factor = source / target). */
        fun sampleSizeFor(factor: Float): Int {
            var sample = 1
            while (sample * 2 <= max(1f, factor)) sample *= 2
            return sample
        }

        private fun decodeOptions() = BitmapFactory.Options().apply {
            inPreferredConfig = Bitmap.Config.ARGB_8888
            inPreferredColorSpace = ColorSpace.get(ColorSpace.Named.SRGB)
            inScaled = false
        }

        /** Transparent PNG areas are composited on white; editing works on opaque pixels. */
        private fun flatten(bitmap: Bitmap): Bitmap {
            if (!bitmap.hasAlpha()) return bitmap
            val opaque = Bitmap.createBitmap(bitmap.width, bitmap.height, Bitmap.Config.ARGB_8888)
            Canvas(opaque).apply {
                drawColor(Color.WHITE)
                drawBitmap(bitmap, 0f, 0f, null)
            }
            bitmap.recycle()
            opaque.setHasAlpha(false)
            return opaque
        }
    }
}
