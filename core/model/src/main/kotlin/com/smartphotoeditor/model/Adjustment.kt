package com.smartphotoeditor.model

import kotlinx.serialization.Serializable

enum class AdjustmentCategory { LIGHT, COLOR, DETAIL, EFFECTS }

/**
 * Every scalar control. Manual sliders and future automatic engines write the same values.
 * Values are in UI units; [neutral] is always 0 so an absent entry means "unchanged".
 * Persisted by name: rename entries only with a migration.
 */
@Serializable
enum class Adjustment(
    val category: AdjustmentCategory,
    val label: String,
    val min: Float,
    val max: Float,
    val step: Float = 1f,
) {
    EXPOSURE(AdjustmentCategory.LIGHT, "Exposure", -2.5f, 2.5f, 0.05f),
    BRIGHTNESS(AdjustmentCategory.LIGHT, "Brightness", -100f, 100f),
    CONTRAST(AdjustmentCategory.LIGHT, "Contrast", -100f, 100f),
    HIGHLIGHTS(AdjustmentCategory.LIGHT, "Highlights", -100f, 100f),
    SHADOWS(AdjustmentCategory.LIGHT, "Shadows", -100f, 100f),
    WHITES(AdjustmentCategory.LIGHT, "Whites", -100f, 100f),
    BLACKS(AdjustmentCategory.LIGHT, "Blacks", -100f, 100f),
    TEMPERATURE(AdjustmentCategory.COLOR, "Temperature", -100f, 100f),
    TINT(AdjustmentCategory.COLOR, "Tint", -100f, 100f),
    SATURATION(AdjustmentCategory.COLOR, "Saturation", -100f, 100f),
    VIBRANCE(AdjustmentCategory.COLOR, "Vibrance", -100f, 100f),
    SHARPNESS(AdjustmentCategory.DETAIL, "Sharpness", 0f, 100f),
    CLARITY(AdjustmentCategory.DETAIL, "Clarity", -100f, 100f),
    NOISE_REDUCTION(AdjustmentCategory.DETAIL, "Noise reduction", 0f, 100f),
    VIGNETTE(AdjustmentCategory.EFFECTS, "Vignette", -100f, 100f),
    GRAIN(AdjustmentCategory.EFFECTS, "Film grain", 0f, 100f),
    FADE(AdjustmentCategory.EFFECTS, "Fade", 0f, 100f);

    val neutral: Float get() = 0f

    fun coerce(value: Float): Float {
        if (value.isNaN()) return neutral
        val snapped = Math.round(value / step) * step
        return snapped.coerceIn(min, max)
    }
}

@Serializable
enum class HslBand(val label: String, val centerHue: Float) {
    RED("Red", 0f),
    ORANGE("Orange", 30f),
    YELLOW("Yellow", 60f),
    GREEN("Green", 120f),
    AQUA("Aqua", 180f),
    BLUE("Blue", 225f),
    PURPLE("Purple", 275f),
    MAGENTA("Magenta", 320f),
}

/** Each component is in -100..100. */
@Serializable
data class HslShift(val hue: Float = 0f, val saturation: Float = 0f, val luminance: Float = 0f) {
    val isNeutral: Boolean get() = hue == 0f && saturation == 0f && luminance == 0f
}
