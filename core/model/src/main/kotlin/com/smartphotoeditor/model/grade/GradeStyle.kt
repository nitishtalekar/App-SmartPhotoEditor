package com.smartphotoeditor.model.grade

import com.smartphotoeditor.model.HslBand
import com.smartphotoeditor.model.HslShift
import com.smartphotoeditor.model.ToneCurve
import kotlinx.serialization.Serializable

/**
 * One colour wheel: a tint of [hue] degrees and [amount] 0..100, and a brightness change
 * [luminance] -100..100, applied to one tonal range.
 */
@Serializable
data class Wheel(val hue: Float = 0f, val amount: Float = 0f, val luminance: Float = 0f) {
    val isNeutral: Boolean get() = amount == 0f && luminance == 0f
}

/** How much each channel contributes to a monochrome picture, in percent. */
@Serializable
data class Mixer(val red: Float = 30f, val green: Float = 59f, val blue: Float = 11f)

/**
 * A creative look as editable data. Unless stated, values are -100..100 and 0 changes nothing.
 * [GradeLut] turns a style into colours; nothing here depends on a particular photo.
 */
@Serializable
data class GradeStyle(
    val id: String,
    val name: String,
    val description: String,
    /** Styles of one family are similar in spirit; recommendations spread across families. */
    val family: String,
    val curve: ToneCurve = ToneCurve(),
    val red: ToneCurve = ToneCurve(),
    val green: ToneCurve = ToneCurve(),
    val blue: ToneCurve = ToneCurve(),
    val shadows: Wheel = Wheel(),
    val midtones: Wheel = Wheel(),
    val highlights: Wheel = Wheel(),
    /** Positive widens the highlight wheel's range, negative the shadow wheel's. */
    val balance: Float = 0f,
    val warmth: Float = 0f,
    val tint: Float = 0f,
    val saturation: Float = 0f,
    val vibrance: Float = 0f,
    val shadowSaturation: Float = 0f,
    val highlightSaturation: Float = 0f,
    val hsl: Map<HslBand, HslShift> = emptyMap(),
    val monochrome: Boolean = false,
    val mixer: Mixer = Mixer(),
    /** Positive lifts the black point (matte), negative crushes it. */
    val blacks: Float = 0f,
    /** 0..100: soft shoulder that keeps highlights off pure white. */
    val rolloff: Float = 0f,
    /** 0..100. */
    val grain: Float = 0f,
    /** Negative darkens corners, like the manual control. */
    val vignette: Float = 0f,
) {
    fun hsl(band: HslBand): HslShift = hsl[band] ?: HslShift()

    fun wheel(range: ToneRange): Wheel = when (range) {
        ToneRange.SHADOWS -> shadows
        ToneRange.MIDTONES -> midtones
        ToneRange.HIGHLIGHTS -> highlights
    }

    fun withWheel(range: ToneRange, wheel: Wheel): GradeStyle = when (range) {
        ToneRange.SHADOWS -> copy(shadows = wheel)
        ToneRange.MIDTONES -> copy(midtones = wheel)
        ToneRange.HIGHLIGHTS -> copy(highlights = wheel)
    }

    fun withHsl(band: HslBand, shift: HslShift): GradeStyle =
        copy(hsl = if (shift.isNeutral) hsl - band else hsl + (band to shift))
}

enum class ToneRange(val label: String) { SHADOWS("Shadows"), MIDTONES("Midtones"), HIGHLIGHTS("Highlights") }

/**
 * The creative layer of an edit, separate from corrections. [style] is embedded, so a project
 * looks the same after presets are changed or deleted. [adaptation] is what was measured on
 * this photo when the style was chosen, which keeps rendering a pure function of the edit.
 */
@Serializable
data class Grade(
    val style: GradeStyle,
    val adaptation: Adaptation = Adaptation(),
    /** 0..[MAX_INTENSITY]; 1 is the style as designed for this photo. */
    val intensity: Float = 1f,
    val enabled: Boolean = true,
    /** Off renders the style exactly as written. */
    val adaptive: Boolean = true,
) {
    /** The style as it applies to this photo. */
    fun resolved(): GradeStyle = if (adaptive) GradeAdapter.resolve(style, adaptation) else style

    /**
     * 0..[MAX_INTENSITY], including the photo's own restraint. Black and white is never held
     * back or pushed past 1: either would let colour, or inverted colour, show through.
     */
    val strength: Float
        get() = when {
            style.monochrome -> intensity.coerceAtMost(1f)
            adaptive -> intensity * adaptation.strength
            else -> intensity
        }

    companion object {
        const val MAX_INTENSITY = 1.5f
    }
}
