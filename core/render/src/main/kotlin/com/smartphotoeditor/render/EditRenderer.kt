package com.smartphotoeditor.render

import android.opengl.GLES30
import com.smartphotoeditor.model.Adjustment
import com.smartphotoeditor.model.Affine
import com.smartphotoeditor.model.CurveChannel
import com.smartphotoeditor.model.ToneBase
import com.smartphotoeditor.model.ToneCurve
import com.smartphotoeditor.model.grade.GradeLut
import com.smartphotoeditor.model.grade.GradeStyle

/** A decoded piece of the original. [rawToTexture] maps stored-image pixels to texture coordinates. */
internal class SourceTexture(val id: Int, val rawToTexture: Affine)

internal class TileRect(val x: Int, val y: Int, val width: Int, val height: Int)

/**
 * The single processing pipeline used by preview, export and thumbnails:
 * geometry -> noise reduction -> tone and colour corrections -> sharpening
 * -> creative grade -> fade, vignette and grain.
 * Requires a current GL context.
 */
internal class EditRenderer {
    private val geometry = Program(Shaders.FULLSCREEN_VERTEX, Shaders.GEOMETRY)
    private val denoise = Program(Shaders.FULLSCREEN_VERTEX, Shaders.DENOISE)
    private val tone = Program(Shaders.FULLSCREEN_VERTEX, Shaders.TONE)
    private val finish = Program(Shaders.FULLSCREEN_VERTEX, Shaders.FINISH)

    // 10 bits per channel between passes, so an untouched photo round-trips exactly.
    private val first = RenderTarget(GLES30.GL_RGB10_A2)
    private val second = RenderTarget(GLES30.GL_RGB10_A2)
    private val third = RenderTarget(GLES30.GL_RGB10_A2)

    private var baseTexture = 0
    private var curveTexture = 0
    private var curveKey: Map<CurveChannel, ToneCurve>? = null
    private var lutTexture = 0
    private var lutKey: Pair<GradeStyle, Float>? = null

    fun setToneBase(base: ToneBase) {
        Gl.deleteTexture(baseTexture)
        baseTexture = Gl.createTexture()
        val buffer = Gl.directBuffer(base.luma.size).put(base.luma).apply { position(0) }
        GLES30.glPixelStorei(GLES30.GL_UNPACK_ALIGNMENT, 1)
        GLES30.glTexImage2D(
            GLES30.GL_TEXTURE_2D, 0, GLES30.GL_R8, base.width, base.height, 0,
            GLES30.GL_RED, GLES30.GL_UNSIGNED_BYTE, buffer,
        )
        GLES30.glPixelStorei(GLES30.GL_UNPACK_ALIGNMENT, 4)
        Gl.check("tone base")
    }

    private fun updateCurves(plan: RenderPlan) {
        if (curveKey == plan.corrections.curves && curveTexture != 0) return
        Gl.deleteTexture(curveTexture)
        curveTexture = Gl.createTexture()
        val table = RenderPlan.curveTable(plan.corrections)
        val buffer = Gl.directBuffer(table.size * 4).asFloatBuffer().put(table).apply { position(0) }
        GLES30.glTexImage2D(
            GLES30.GL_TEXTURE_2D, 0, GLES30.GL_RGBA16F, RenderPlan.CURVE_SAMPLES, 2, 0,
            GLES30.GL_RGBA, GLES30.GL_FLOAT, buffer,
        )
        curveKey = plan.corrections.curves
        Gl.check("curves")
    }

    /** Rebuilds the grade table only when the adapted style changes; intensity is a uniform. */
    private fun updateLut(plan: RenderPlan) {
        val style = plan.look ?: return
        val grade = plan.grade ?: return
        val skin = if (grade.adaptive) grade.adaptation.skinProtection else 0f
        // Grain and vignette are not in the table.
        val key = style.copy(grain = 0f, vignette = 0f) to skin
        if (lutKey == key && lutTexture != 0) return
        Gl.deleteTexture(lutTexture)
        lutTexture = Gl.cubeTexture(GradeLut.SIZE, GradeLut.build(style, skin))
        lutKey = key
    }

    /** Renders [tile] of the output into [target], which is left bound. */
    fun render(source: SourceTexture, plan: RenderPlan, tile: TileRect, target: RenderTarget) {
        check(baseTexture != 0) { "Tone base not set" }
        updateCurves(plan)
        updateLut(plan)
        GLES30.glDisable(GLES30.GL_BLEND)
        GLES30.glDisable(GLES30.GL_DITHER)

        first.bind(tile.width, tile.height)
        geometry.use()
        geometry.texture("uSource", 0, source.id)
        geometry.mat3("uOutputToRaw", plan.outputToRaw.toColumnMajor3x3())
        geometry.mat3("uRawToTexture", source.rawToTexture.toColumnMajor3x3())
        geometry.place(plan, tile)
        draw()
        var image = first

        val noise = plan.unit(Adjustment.NOISE_REDUCTION)
        if (noise > 0f) {
            second.bind(tile.width, tile.height)
            denoise.use()
            denoise.texture("uImage", 0, image.texture)
            denoise.float("uStep", plan.filterRadius)
            denoise.float("uAmount", noise)
            draw()
            image = second
        }

        third.bind(tile.width, tile.height)
        tone.use()
        tone.texture("uImage", 0, image.texture)
        tone.texture("uBase", 1, baseTexture)
        tone.texture("uCurves", 2, curveTexture)
        val toBase = plan.outputToRaw.then(Affine.scale(1f / plan.rawSize.width, 1f / plan.rawSize.height))
        tone.mat3("uOutputToBase", toBase.toColumnMajor3x3())
        tone.place(plan, tile)
        val wb = plan.whiteBalance()
        tone.vec3("uWhiteBalance", wb[0], wb[1], wb[2])
        tone.float("uGain", plan.exposureGain)
        tone.float("uClarity", plan.unit(Adjustment.CLARITY))
        tone.float("uHighlights", plan.unit(Adjustment.HIGHLIGHTS))
        tone.float("uShadows", plan.unit(Adjustment.SHADOWS))
        tone.float("uWhites", plan.unit(Adjustment.WHITES))
        tone.float("uBlacks", plan.unit(Adjustment.BLACKS))
        tone.float("uBrightness", plan.unit(Adjustment.BRIGHTNESS))
        tone.float("uContrast", plan.unit(Adjustment.CONTRAST))
        tone.float("uSaturation", plan.unit(Adjustment.SATURATION))
        tone.float("uVibrance", plan.unit(Adjustment.VIBRANCE))
        tone.float("uUseCurves", if (plan.corrections.curves.isEmpty()) 0f else 1f)
        tone.float("uUseHsl", if (plan.corrections.hsl.isEmpty()) 0f else 1f)
        tone.vec3Array("uHsl[0]", plan.hslUniforms())
        draw()

        target.bind(tile.width, tile.height)
        finish.use()
        finish.texture("uImage", 0, third.texture)
        finish.place(plan, tile)
        finish.float("uSharpness", plan.unit(Adjustment.SHARPNESS))
        finish.float("uRadius", plan.filterRadius)
        finish.float("uFade", plan.unit(Adjustment.FADE))
        finish.float("uVignette", plan.vignette)
        finish.float("uGrain", plan.grain)
        finish.texture("uLut", 1, lutTexture)
        finish.float("uGrade", if (plan.look == null) 0f else plan.gradeStrength)
        draw()
        Gl.check("render")
    }

    private fun Program.place(plan: RenderPlan, tile: TileRect) {
        vec2("uTileOrigin", tile.x.toFloat(), tile.y.toFloat())
        vec2("uOutputSize", plan.output.width.toFloat(), plan.output.height.toFloat())
    }

    private fun draw() = GLES30.glDrawArrays(GLES30.GL_TRIANGLES, 0, 3)

    fun release() {
        listOf(geometry, denoise, tone, finish).forEach { it.release() }
        listOf(first, second, third).forEach { it.release() }
        Gl.deleteTexture(baseTexture)
        Gl.deleteTexture(curveTexture)
        Gl.deleteTexture(lutTexture)
        baseTexture = 0
        curveTexture = 0
        lutTexture = 0
    }
}
