package com.smartphotoeditor.model

import com.smartphotoeditor.model.grade.Grade
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/**
 * The complete, serializable description of an edit. The original photo is never modified;
 * every rendered image is a function of (original, EditState).
 */
@Serializable
data class EditState(
    val version: Int = CURRENT_VERSION,
    val adjustments: Map<Adjustment, Float> = emptyMap(),
    val hsl: Map<HslBand, HslShift> = emptyMap(),
    val curves: Map<CurveChannel, ToneCurve> = emptyMap(),
    val geometry: Geometry = Geometry(),
    /** Off renders without [adjustments], [hsl] and [curves], which are kept. */
    val correctionsEnabled: Boolean = true,
    /** The creative layer, rendered after corrections. */
    val grade: Grade? = null,
    /** Captions, frames and film effects, drawn last over the finished picture. */
    val creative: Creative? = null,
) {
    operator fun get(adjustment: Adjustment): Float = adjustments[adjustment] ?: adjustment.neutral

    fun curve(channel: CurveChannel): ToneCurve = curves[channel] ?: ToneCurve()
    fun hsl(band: HslBand): HslShift = hsl[band] ?: HslShift()

    val isNeutral: Boolean get() = this == EditState()

    fun with(adjustment: Adjustment, value: Float): EditState {
        val v = adjustment.coerce(value)
        return copy(adjustments = if (v == adjustment.neutral) adjustments - adjustment else adjustments + (adjustment to v))
    }

    fun withHsl(band: HslBand, shift: HslShift): EditState {
        val s = HslShift(
            shift.hue.coerceIn(-100f, 100f),
            shift.saturation.coerceIn(-100f, 100f),
            shift.luminance.coerceIn(-100f, 100f),
        )
        return copy(hsl = if (s.isNeutral) hsl - band else hsl + (band to s))
    }

    fun withCurve(channel: CurveChannel, curve: ToneCurve): EditState =
        copy(curves = if (curve.isIdentity) curves - channel else curves + (channel to curve))

    fun reset(adjustment: Adjustment): EditState = copy(adjustments = adjustments - adjustment)

    fun reset(category: AdjustmentCategory): EditState =
        copy(adjustments = adjustments.filterKeys { it.category != category })

    fun resetHsl(): EditState = copy(hsl = emptyMap())
    fun resetCurves(): EditState = copy(curves = emptyMap())
    fun resetGeometry(): EditState = copy(geometry = Geometry())

    /** What the renderer applies as corrections: nothing while they are switched off. */
    val corrections: EditState
        get() = if (correctionsEnabled) copy(grade = null, creative = null) else EditState(geometry = geometry)

    /** Just the corrections, switched on: what suggestions are made from and compared with. */
    fun technical(): EditState = copy(grade = null, creative = null, correctionsEnabled = true)

    /** The grade to render, if one is chosen and switched on. */
    val activeGrade: Grade? get() = grade?.takeIf { it.enabled }

    /** Same framing with no tonal or colour changes: the "before" image. */
    fun originalForComparison(): EditState = EditState(geometry = geometry)

    fun toJson(): String = json.encodeToString(this)

    companion object {
        const val CURRENT_VERSION = 1
        private val json = Json {
            ignoreUnknownKeys = true
            coerceInputValues = true
        }

        fun fromJson(text: String): EditState = json.decodeFromString(text)
    }
}
