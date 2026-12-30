package com.smartphotoeditor.render

import android.graphics.Bitmap
import android.opengl.GLES30
import com.smartphotoeditor.imaging.PhotoSource
import com.smartphotoeditor.model.Affine
import com.smartphotoeditor.model.EditState
import com.smartphotoeditor.model.Geometry
import com.smartphotoeditor.model.NormRect
import com.smartphotoeditor.model.PixelSize
import com.smartphotoeditor.model.recommend.CandidateRenderer
import com.smartphotoeditor.model.recommend.DetailRegions
import com.smartphotoeditor.model.recommend.Frame
import com.smartphotoeditor.model.recommend.Rendered
import java.util.concurrent.Executors
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

/**
 * Small, fast renders of one original for trying out candidate edits and for thumbnails, through
 * the same [EditRenderer] as preview and export. Owns a GL context on its own thread; call
 * [close] when done. Cancellation takes effect between renders.
 */
class ProxyRenderer(private val source: PhotoSource) : CandidateRenderer, AutoCloseable {

    private val executor = Executors.newSingleThreadExecutor { Thread(it, "candidate-render") }
    private val dispatcher = executor.asCoroutineDispatcher()

    // Confined to the render thread.
    private var gpu: Gpu? = null
    private var regions: Pair<Geometry, Pair<NormRect, NormRect>>? = null

    private class Proxy(val texture: Int, val size: PixelSize)

    private inner class Gpu {
        val egl = EglCore()
        val renderer = EditRenderer()
        val target = RenderTarget(GLES30.GL_RGBA8)
        private var largeProxy: Proxy? = null

        /** Only corrections need full-resolution detail, so grading never pays for it. */
        val large: Proxy
            get() = largeProxy ?: upload(source.decodeProxy(PreviewEngine.FULL_EDGE)).also { largeProxy = it }
        val small = upload(source.decodeProxy(SMALL_EDGE))

        init {
            renderer.setToneBase(source.toneBase())
        }

        private fun upload(bitmap: Bitmap): Proxy {
            val proxy = Proxy(Gl.textureFrom(bitmap), PixelSize(bitmap.width, bitmap.height))
            bitmap.recycle()
            return proxy
        }

        fun render(proxy: Proxy, edit: EditState, output: PixelSize): Frame {
            val plan = RenderPlan(edit, proxy.size, source.exifOrientation, output)
            val texture = SourceTexture(proxy.texture, Affine.scale(1f / proxy.size.width, 1f / proxy.size.height))
            renderer.render(texture, plan, TileRect(0, 0, output.width, output.height), target)
            val pixels = Gl.directBuffer(output.width * output.height * 4)
            GLES30.glReadPixels(0, 0, output.width, output.height, GLES30.GL_RGBA, GLES30.GL_UNSIGNED_BYTE, pixels)
            Gl.check("read candidate")
            val bytes = ByteArray(pixels.capacity()).also { pixels.get(it) }
            return Frame(
                output.width, output.height,
                IntArray(output.width * output.height) { i ->
                    val o = i * 4
                    (0xFF shl 24) or ((bytes[o].toInt() and 255) shl 16) or
                        ((bytes[o + 1].toInt() and 255) shl 8) or (bytes[o + 2].toInt() and 255)
                },
            )
        }

        fun release() {
            renderer.release()
            target.release()
            largeProxy?.let { Gl.deleteTexture(it.texture) }
            Gl.deleteTexture(small.texture)
            egl.close()
        }
    }

    private fun gpu(): Gpu = gpu ?: Gpu().also { gpu = it }

    private fun outputSize(proxy: PixelSize, edit: EditState, longEdge: Int): PixelSize =
        edit.geometry.outputSize(Geometry.uprightSize(proxy, source.exifOrientation)).fitLongEdge(longEdge)

    private fun whole(gpu: Gpu, edit: EditState, longEdge: Int): Frame =
        gpu.render(gpu.small, edit, outputSize(gpu.small.size, edit, longEdge))

    /** The flattest and busiest parts of the current framing, as sub-rectangles of its crop. */
    private fun regions(gpu: Gpu, edit: EditState): Pair<NormRect, NormRect> {
        regions?.let { (geometry, chosen) -> if (geometry == edit.geometry) return chosen }
        val full = outputSize(gpu.large.size, edit, PreviewEngine.FULL_EDGE)
        val overview = whole(gpu, edit.originalForComparison(), CANDIDATE_EDGE)
        val size = (DETAIL_SIZE.toFloat() * overview.width / full.width).roundToInt().coerceAtLeast(8)
        val (smooth, busy) = DetailRegions.choose(overview, size)
        val crop = edit.geometry.crop
        fun rect(region: DetailRegions.Region) = NormRect(
            crop.left + crop.width * region.left / overview.width,
            crop.top + crop.height * region.top / overview.height,
            crop.left + crop.width * (region.left + region.size).coerceAtMost(overview.width) / overview.width,
            crop.top + crop.height * (region.top + region.size).coerceAtMost(overview.height) / overview.height,
        )
        return (rect(smooth) to rect(busy)).also { regions = edit.geometry to it }
    }

    override suspend fun render(edit: EditState): Rendered = withContext(dispatcher) {
        val gpu = gpu()
        val (smooth, busy) = regions(gpu, edit)
        fun detail(rect: NormRect): Frame {
            val cropped = edit.copy(geometry = edit.geometry.copy(crop = rect))
            return gpu.render(gpu.large, cropped, outputSize(gpu.large.size, cropped, MAX_DETAIL_SIZE))
        }
        Rendered(whole(gpu, edit, CANDIDATE_EDGE), detail(smooth), detail(busy))
    }

    /** A reduced render of [edit] as pixels, for judging grades. */
    suspend fun frame(edit: EditState, longEdge: Int = CANDIDATE_EDGE): Frame =
        withContext(dispatcher) { whole(gpu(), edit, longEdge) }

    /** A small upright picture of [edit], for choosing between looks. */
    suspend fun thumbnail(edit: EditState, longEdge: Int = CANDIDATE_EDGE): Bitmap = withContext(dispatcher) {
        val frame = whole(gpu(), edit, longEdge)
        Bitmap.createBitmap(frame.argb, frame.width, frame.height, Bitmap.Config.ARGB_8888)
    }

    override fun close() {
        executor.execute {
            gpu?.release()
            gpu = null
        }
        executor.shutdown()
    }

    private companion object {
        const val SMALL_EDGE = 768
        const val CANDIDATE_EDGE = 384
        const val DETAIL_SIZE = 256
        const val MAX_DETAIL_SIZE = 256
    }
}
