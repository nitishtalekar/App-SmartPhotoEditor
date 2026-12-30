package com.smartphotoeditor.render

import com.smartphotoeditor.model.Adjustment
import com.smartphotoeditor.model.Affine
import com.smartphotoeditor.model.CurveChannel
import com.smartphotoeditor.model.EditState
import com.smartphotoeditor.model.HslBand
import com.smartphotoeditor.model.PixelSize
import com.smartphotoeditor.model.grade.Grade
import com.smartphotoeditor.model.grade.GradeStyle
import kotlin.math.ceil
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

/** Everything needed to render one edit at one output size. */
internal class RenderPlan(
    val edit: EditState,
    val rawSize: PixelSize,
    exifOrientation: Int,
    val output: PixelSize,
) {
    /** Manual and suggested changes, empty while corrections are switched off. */
    val corrections: EditState = edit.corrections

    /** The creative grade, with the style already adapted to the photo. */
    val grade: Grade? = edit.activeGrade?.takeIf { it.strength > 0f }
    val look: GradeStyle? = grade?.resolved()

    val gradeStrength: Float = grade?.strength ?: 0f

    /** Grain and vignette come from both layers. */
    val grain: Float = (
        corrections[Adjustment.GRAIN] +
            // A small picture of a grainy photo averages the grain away.
            (look?.grain ?: 0f) * gradeStrength * min(1f, output.longEdge / GRAIN_EDGE)
        ).coerceIn(0f, 100f) / 100f
    val vignette: Float =
        (corrections[Adjustment.VIGNETTE] + (look?.vignette ?: 0f) * gradeStrength).coerceIn(-100f, 100f) / 100f

    val outputToRaw: Affine = edit.geometry.outputToSource(rawSize, exifOrientation, output)

    /** Source pixels covered by one output pixel. */
    val rawPerOutput: Float = hypot(outputToRaw.a, outputToRaw.d)

    /** Output pixels per pixel of a 2048-long-edge version of the source: scales filter radii. */
    private val detailScale: Float = rawSize.longEdge / REFERENCE_EDGE / rawPerOutput

    val filterRadius: Float = max(0.5f, detailScale)

    /** Extra border a tile needs so neighbourhood filters see the same pixels as a whole render. */
    val tilePadding: Int = ceil(filterRadius * 3.5f).toInt() + 2

    fun unit(adjustment: Adjustment): Float = corrections[adjustment] / 100f

    val exposureGain: Float = 2f.pow(corrections[Adjustment.EXPOSURE])

    /** Linear-light channel gains, normalised to keep luminance. */
    fun whiteBalance(): FloatArray {
        val t = unit(Adjustment.TEMPERATURE)
        val m = unit(Adjustment.TINT)
        if (t == 0f && m == 0f) return floatArrayOf(1f, 1f, 1f)
        val r = 2f.pow(0.4f * t + 0.1f * m)
        val g = 2f.pow(-0.3f * m)
        val b = 2f.pow(-0.4f * t + 0.1f * m)
        val y = 0.2126f * r + 0.7152f * g + 0.0722f * b
        return floatArrayOf(r / y, g / y, b / y)
    }

    fun hslUniforms(): FloatArray = FloatArray(HslBand.entries.size * 3).also { values ->
        HslBand.entries.forEachIndexed { i, band ->
            val shift = corrections.hsl(band)
            values[i * 3] = shift.hue / 100f
            values[i * 3 + 1] = shift.saturation / 100f
            values[i * 3 + 2] = shift.luminance / 100f
        }
    }

    companion object {
        const val REFERENCE_EDGE = 2048f
        /** The long edge the grain shader is laid out for. */
        const val GRAIN_EDGE = 1400f
        const val CURVE_SAMPLES = 256

        /** Two RGBA rows: row 0 is the per-channel curves, row 1 the luminance curve. */
        fun curveTable(edit: EditState): FloatArray {
            val table = FloatArray(CURVE_SAMPLES * 2 * 4)
            val master = edit.curve(CurveChannel.RGB).evaluator()
            val channels = listOf(CurveChannel.RED, CurveChannel.GREEN, CurveChannel.BLUE)
                .map { edit.curve(it).evaluator() }
            val luminance = edit.curve(CurveChannel.LUMINANCE).evaluator()
            for (i in 0 until CURVE_SAMPLES) {
                val x = i / (CURVE_SAMPLES - 1f)
                for (ch in 0..2) table[i * 4 + ch] = channels[ch](master(x))
                table[(CURVE_SAMPLES + i) * 4] = luminance(x)
            }
            return table
        }
    }
}
