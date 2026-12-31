package com.smartphotoeditor.render

import android.graphics.Bitmap
import android.graphics.SurfaceTexture
import android.opengl.EGLSurface
import android.opengl.GLES30
import com.smartphotoeditor.model.Affine
import com.smartphotoeditor.model.Creative
import com.smartphotoeditor.model.EditState
import com.smartphotoeditor.model.PixelSize
import com.smartphotoeditor.model.ToneBase
import java.util.concurrent.Executors
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** The downscaled original used for interactive editing, in stored orientation. */
class PreviewImage(val proxy: Bitmap, val exifOrientation: Int, val toneBase: ToneBase) {
    val rawSize = PixelSize(proxy.width, proxy.height)
}

/** Where the rendered image sits inside the view, in view pixels. */
data class ViewRect(val left: Float, val top: Float, val width: Float, val height: Float)

/**
 * One thing to show. [interactive] renders at reduced resolution while a control is being
 * dragged. [splitX] shows the original left of that view position.
 */
data class PreviewFrame(
    val edit: EditState,
    val dest: ViewRect,
    val background: Int,
    val interactive: Boolean = false,
    val showOriginal: Boolean = false,
    val splitX: Float? = null,
    /** What the split shows on the left; the original when null. */
    val before: EditState? = null,
)

/**
 * Renders [PreviewFrame]s on its own GL thread. Only the newest frame is kept, so frames that
 * became obsolete during a render are skipped. Zoom and pan only move the already-processed
 * textures; the pipeline reruns only when the edit or resolution changes.
 */
class PreviewEngine : AutoCloseable {

    private data class Request(
        val image: PreviewImage? = null,
        val frame: PreviewFrame? = null,
        val viewWidth: Int = 0,
        val viewHeight: Int = 0,
        val surfaceGeneration: Int = 0,
    )

    private val executor = Executors.newSingleThreadExecutor { Thread(it, "preview-render") }
    private val scope = CoroutineScope(SupervisorJob() + executor.asCoroutineDispatcher())
    private val requests = MutableStateFlow(Request())
    private val _error = MutableStateFlow<String?>(null)
    val error: StateFlow<String?> = _error.asStateFlow()

    // Confined to the GL thread.
    private var gl: Gpu? = null
    private var window: EGLSurface? = null
    private var windowOwner: SurfaceTexture? = null

    init {
        scope.launch {
            requests.collect { request ->
                try {
                    draw(request)
                } catch (e: IllegalStateException) {
                    _error.value = "The preview could not be rendered on this device."
                    android.util.Log.e("PreviewEngine", "render failed", e)
                } catch (e: OutOfMemoryError) {
                    _error.value = "Not enough memory to render the preview."
                }
            }
        }
    }

    fun setImage(image: PreviewImage) = requests.update { it.copy(image = image) }

    fun submit(frame: PreviewFrame) = requests.update { it.copy(frame = frame) }

    fun attach(surface: SurfaceTexture, width: Int, height: Int) {
        scope.launch {
            try {
                val gpu = gpu()
                releaseWindow()
                window = gpu.egl.createWindowSurface(surface)
                windowOwner = surface
                requests.update {
                    it.copy(viewWidth = width, viewHeight = height, surfaceGeneration = it.surfaceGeneration + 1)
                }
            } catch (e: IllegalStateException) {
                _error.value = "The preview could not be started on this device."
                android.util.Log.e("PreviewEngine", "surface setup failed", e)
            }
        }
    }

    fun resize(width: Int, height: Int) = requests.update { it.copy(viewWidth = width, viewHeight = height) }

    /** Takes ownership of [surface] and releases it once the GL thread has let go of it. */
    fun detach(surface: SurfaceTexture) {
        if (scope.coroutineContext[kotlinx.coroutines.Job]?.isActive != true) {
            surface.release()
            return
        }
        scope.launch {
            if (windowOwner === surface) releaseWindow()
            surface.release()
        }
    }

    private fun gpu(): Gpu = gl ?: Gpu().also { gl = it }

    private fun releaseWindow() {
        window?.let { gl?.egl?.destroy(it) }
        window = null
        windowOwner = null
    }

    private fun draw(request: Request) {
        val image = request.image ?: return
        val frame = request.frame ?: return
        val surface = window ?: return
        if (request.viewWidth <= 0 || request.viewHeight <= 0) return
        val gpu = gpu()
        gpu.egl.makeCurrent(surface)
        gpu.upload(image)

        val edited = if (frame.showOriginal) frame.edit.originalForComparison() else frame.edit
        gpu.process(gpu.edited, image, edited, frame.interactive)
        val editedTexture = gpu.compose(gpu.edited, edited)
        var originalTexture = editedTexture
        if (frame.splitX != null) {
            val before = frame.before ?: frame.edit.originalForComparison()
            gpu.process(gpu.original, image, before, false)
            originalTexture = gpu.compose(gpu.original, before)
        }

        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0)
        GLES30.glViewport(0, 0, request.viewWidth, request.viewHeight)
        val bg = frame.background
        GLES30.glClearColor(((bg shr 16) and 255) / 255f, ((bg shr 8) and 255) / 255f, (bg and 255) / 255f, 1f)
        GLES30.glClear(GLES30.GL_COLOR_BUFFER_BIT)
        gpu.present.use()
        gpu.present.texture("uEdited", 0, editedTexture)
        gpu.present.texture("uOriginal", 1, originalTexture)
        val d = frame.dest
        gpu.present.vec4("uRect", d.left, d.top, d.width, d.height)
        gpu.present.vec2("uViewSize", request.viewWidth.toFloat(), request.viewHeight.toFloat())
        gpu.present.float("uSplitX", frame.splitX ?: -1f)
        GLES30.glDrawArrays(GLES30.GL_TRIANGLE_STRIP, 0, 4)
        gpu.egl.swap(surface)
        _error.value = null
    }

    private class Cached {
        val target = RenderTarget(GLES30.GL_RGBA8)
        /** What [target] holds: the edit without its creative effect. */
        var edit: EditState? = null
        var longEdge = 0

        /** [target] read back, kept so changing only the effect does not rerun the pipeline. */
        var finished: Bitmap? = null
        var creative: Creative? = null
        var composed = 0

        fun discard() {
            finished?.recycle()
            finished = null
            Gl.deleteTexture(composed)
            composed = 0
            creative = null
        }
    }

    private class Gpu {
        val egl = EglCore()
        val renderer = EditRenderer()
        val present = Program(Shaders.PRESENT_VERTEX, Shaders.PRESENT_FRAGMENT)
        val edited = Cached()
        val original = Cached()
        private var uploaded: PreviewImage? = null
        private var texture = 0

        fun upload(image: PreviewImage) {
            if (uploaded === image) return
            Gl.deleteTexture(texture)
            texture = Gl.textureFrom(image.proxy)
            renderer.setToneBase(image.toneBase)
            uploaded = image
            edited.edit = null
            original.edit = null
            edited.discard()
            original.discard()
        }

        /** The texture to show for [edit]: the pipeline's output, with its effect drawn on if it has one. */
        fun compose(cache: Cached, edit: EditState): Int {
            val creative = edit.creative ?: return cache.target.texture
            if (cache.composed != 0 && cache.creative == creative) return cache.composed
            val finished = cache.finished ?: read(cache.target).also { cache.finished = it }
            val picture = CreativeCompositor.compose(finished, creative)
            Gl.deleteTexture(cache.composed)
            cache.composed = Gl.textureFrom(picture)
            cache.creative = creative
            picture.recycle()
            return cache.composed
        }

        private fun read(target: RenderTarget): Bitmap {
            target.bind(target.width, target.height)
            val pixels = Gl.directBuffer(target.width * target.height * 4)
            GLES30.glReadPixels(0, 0, target.width, target.height, GLES30.GL_RGBA, GLES30.GL_UNSIGNED_BYTE, pixels)
            Gl.check("read preview")
            return Bitmap.createBitmap(target.width, target.height, Bitmap.Config.ARGB_8888)
                .also { it.copyPixelsFromBuffer(pixels) }
        }

        fun process(cache: Cached, image: PreviewImage, edit: EditState, interactive: Boolean) {
            val longEdge = if (interactive) INTERACTIVE_EDGE else FULL_EDGE
            val pipeline = edit.copy(creative = null)
            // A full-resolution result also satisfies a later interactive request for the same edit.
            if (cache.edit == pipeline && cache.longEdge >= longEdge) return
            cache.discard()
            val upright = com.smartphotoeditor.model.Geometry.uprightSize(image.rawSize, image.exifOrientation)
            val output = edit.geometry.outputSize(upright).fitLongEdge(longEdge)
            val plan = RenderPlan(edit, image.rawSize, image.exifOrientation, output)
            val source = SourceTexture(texture, Affine.scale(1f / image.rawSize.width, 1f / image.rawSize.height))
            renderer.render(source, plan, TileRect(0, 0, output.width, output.height), cache.target)
            cache.edit = pipeline
            cache.longEdge = longEdge
        }

        fun release() {
            egl.makeOffscreenCurrent()
            renderer.release()
            present.release()
            edited.discard()
            original.discard()
            edited.target.release()
            original.target.release()
            Gl.deleteTexture(texture)
            egl.close()
        }
    }

    override fun close() {
        scope.launch {
            releaseWindow()
            gl?.release()
            gl = null
            scope.cancel()
            executor.shutdown()
        }
    }

    companion object {
        const val FULL_EDGE = 2048
        const val INTERACTIVE_EDGE = 1280
    }
}
