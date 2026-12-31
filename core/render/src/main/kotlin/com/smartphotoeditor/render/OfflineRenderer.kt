package com.smartphotoeditor.render

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Rect
import android.opengl.GLES30
import com.smartphotoeditor.imaging.PhotoSource
import com.smartphotoeditor.model.Affine
import com.smartphotoeditor.model.EditState
import com.smartphotoeditor.model.PixelSize
import java.util.concurrent.Executors
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/**
 * Renders an edit to a bitmap, decoding and processing the original in tiles so photos larger
 * than the GPU's texture limit work and input memory stays bounded. Cancellable between tiles.
 */
class OfflineRenderer(private val tileSize: Int = 1024) {

    /** The output size for [edit], limited to [longEdge] when given. Never upscales. */
    fun outputSize(source: PhotoSource, edit: EditState, longEdge: Int?): PixelSize {
        val full = edit.geometry.outputSize(source.uprightSize)
        return if (longEdge == null) full else full.fitLongEdge(longEdge)
    }

    suspend fun render(source: PhotoSource, edit: EditState, longEdge: Int? = null): Bitmap {
        val executor = Executors.newSingleThreadExecutor { Thread(it, "offline-render") }
        try {
            return withContext(executor.asCoroutineDispatcher()) {
                val output = outputSize(source, edit, longEdge)
                val plan = RenderPlan(edit, source.rawSize, source.exifOrientation, output)
                val toneBase = source.toneBase()
                EglCore().use {
                    val renderer = EditRenderer()
                    val target = RenderTarget(GLES30.GL_RGBA8)
                    var result: Bitmap? = null
                    var complete = false
                    try {
                        renderer.setToneBase(toneBase)
                        val bitmap = Bitmap.createBitmap(output.width, output.height, Bitmap.Config.ARGB_8888)
                        result = bitmap
                        val canvas = Canvas(bitmap)
                        source.openRegions().use { regions ->
                            for (top in 0 until output.height step tileSize) {
                                for (left in 0 until output.width step tileSize) {
                                    ensureActive()
                                    renderTile(renderer, target, regions, plan, left, top, canvas)
                                }
                            }
                        }
                        bitmap.setHasAlpha(false)
                        ensureActive()
                        val finished = edit.creative?.let { creative ->
                            CreativeCompositor.compose(bitmap, creative).also { bitmap.recycle() }
                        } ?: bitmap
                        result = finished
                        complete = true
                        finished
                    } finally {
                        if (!complete) result?.recycle()
                        target.release()
                        renderer.release()
                    }
                }
            }
        } finally {
            executor.shutdown()
        }
    }

    private fun renderTile(
        renderer: EditRenderer,
        target: RenderTarget,
        regions: PhotoSource.RegionReader,
        plan: RenderPlan,
        left: Int,
        top: Int,
        canvas: Canvas,
    ) {
        val innerWidth = min(tileSize, plan.output.width - left)
        val innerHeight = min(tileSize, plan.output.height - top)
        val pad = plan.tilePadding
        val tile = TileRect(left - pad, top - pad, innerWidth + 2 * pad, innerHeight + 2 * pad)

        val sample = PhotoSource.sampleSizeFor(plan.rawPerOutput)
        val region = sourceRegion(plan.outputToRaw, tile, plan.output, plan.rawSize, sample)
        val decoded = regions.decode(region, sample)
        val texture = Gl.textureFrom(decoded)
        decoded.recycle()
        try {
            val rawToTexture = Affine.translate(-region.left.toFloat(), -region.top.toFloat())
                .then(Affine.scale(1f / region.width(), 1f / region.height()))
            renderer.render(SourceTexture(texture, rawToTexture), plan, tile, target)

            val pixels = Gl.directBuffer(tile.width * tile.height * 4)
            GLES30.glReadPixels(0, 0, tile.width, tile.height, GLES30.GL_RGBA, GLES30.GL_UNSIGNED_BYTE, pixels)
            Gl.check("read pixels")
            val rendered = Bitmap.createBitmap(tile.width, tile.height, Bitmap.Config.ARGB_8888)
            rendered.copyPixelsFromBuffer(pixels)
            canvas.drawBitmap(
                rendered,
                Rect(pad, pad, pad + innerWidth, pad + innerHeight),
                Rect(left, top, left + innerWidth, top + innerHeight),
                null,
            )
            rendered.recycle()
        } finally {
            Gl.deleteTexture(texture)
        }
    }

    /** Bounding box, in stored-image pixels, of everything the padded tile samples. */
    private fun sourceRegion(toRaw: Affine, tile: TileRect, output: PixelSize, raw: PixelSize, sample: Int): Rect {
        val xs = floatArrayOf(max(0, tile.x).toFloat(), min(output.width, tile.x + tile.width).toFloat())
        val ys = floatArrayOf(max(0, tile.y).toFloat(), min(output.height, tile.y + tile.height).toFloat())
        var minX = Float.MAX_VALUE
        var minY = Float.MAX_VALUE
        var maxX = -Float.MAX_VALUE
        var maxY = -Float.MAX_VALUE
        for (x in xs) for (y in ys) {
            val rx = toRaw.mapX(x, y)
            val ry = toRaw.mapY(x, y)
            minX = min(minX, rx)
            maxX = max(maxX, rx)
            minY = min(minY, ry)
            maxY = max(maxY, ry)
        }
        val margin = 2 * sample
        val l = ((floor(minX).toInt() - margin).coerceIn(0, raw.width - 1) / sample) * sample
        val t = ((floor(minY).toInt() - margin).coerceIn(0, raw.height - 1) / sample) * sample
        val r = ((ceil(maxX).toInt() + margin + sample - 1) / sample * sample).coerceIn(l + 1, raw.width)
        val b = ((ceil(maxY).toInt() + margin + sample - 1) / sample * sample).coerceIn(t + 1, raw.height)
        return Rect(l, t, r, b)
    }
}
