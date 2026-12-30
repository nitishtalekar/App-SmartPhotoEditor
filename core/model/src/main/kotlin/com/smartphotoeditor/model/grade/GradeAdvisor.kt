package com.smartphotoeditor.model.grade

import com.smartphotoeditor.model.recommend.Frame
import kotlin.math.abs

/** Something about a photo that a style may be made for. Each scores 0..1. */
enum class Trait(val reason: String, val of: (PhotoTraits) -> Float) {
    WARM_LIGHT("Builds on the warm light", { ramp(it.castB, 3f, 18f) }),
    COOL_LIGHT("Suits the cool light", { ramp(-it.castB, 2f, 16f) }),
    DARK("Works with the deep shadows", { ramp(-it.median, -0.42f, -0.18f) }),
    BRIGHT("Suits the bright, open tones", { ramp(it.median, 0.48f, 0.68f) }),
    CONTRASTY("Makes use of the strong contrast", { ramp(it.spread, 0.6f, 0.85f) }),
    FLAT("Adds shape to the soft light", { ramp(-it.spread, -0.6f, -0.3f) }),
    COLORFUL("Makes the most of the color", { ramp(it.chroma, 16f, 36f) }),
    QUIET_COLOR("Suits the restrained color", { ramp(-it.chroma, -20f, -6f) }),
    PEOPLE("Kind to the warm skin-like tones", {
        // Under very warm light, sky and sand read as skin too.
        if (it.skin > 0.6f) 0f else ramp(it.skin, 0.03f, 0.2f) * (1f - ramp(it.castB, 8f, 20f))
    }),
    FOLIAGE("Shapes the greens", { ramp(it.hueShare(100f, 40f), 0.04f, 0.25f) }),
    SKY_WATER("Shapes the blues", { ramp(it.hueShare(210f, 30f), 0.04f, 0.25f) }),
    WARM_AND_COOL("Separates the warm and cool areas", {
        ramp(minOf(it.hueShare(30f, 30f), it.hueShare(200f, 40f)), 0.01f, 0.1f)
    }),
    MONO_SOURCE("Already close to black and white", { if (it.monochrome) 1f else 0f }),
}

private fun ramp(value: Float, from: Float, to: Float) = ((value - from) / (to - from)).coerceIn(0f, 1f)

data class GradeSuggestion(val styleId: String, val reason: String)

/** One rendered style awaiting judgement. */
class GradedCandidate(val style: GradeStyle, val frame: Frame)

/**
 * Chooses a handful of looks to show first. This judges fit with a style's artistic direction
 * and damage to the picture; it is separate from the correction scorer and picks no winner.
 */
object GradeAdvisor {
    const val COUNT = 5
    private const val PER_FAMILY = 1
    private const val MIN_DIFFERENCE = 7f
    private const val MIN_CHANGE = 4f
    /** Fewer looks are better than filling the row with ones that do not suit. */
    private const val MIN_SCORE = 0.15f

    private class Affinity(val base: Float, vararg val weights: Pair<Trait, Float>)

    private val affinities: Map<String, Affinity> = mapOf(
        "natural" to Affinity(0.55f, Trait.QUIET_COLOR to 0.1f),
        "editorial" to Affinity(0.3f, Trait.PEOPLE to 0.3f, Trait.BRIGHT to 0.2f, Trait.FOLIAGE to 0.1f),
        "cinematic" to Affinity(0.35f, Trait.DARK to 0.3f, Trait.CONTRASTY to 0.2f, Trait.WARM_AND_COOL to 0.3f, Trait.BRIGHT to -0.25f),
        "teal_orange" to Affinity(0.2f, Trait.WARM_AND_COOL to 0.55f, Trait.SKY_WATER to 0.2f, Trait.PEOPLE to 0.2f, Trait.FOLIAGE to -0.2f),
        "moody" to Affinity(0.15f, Trait.DARK to 0.55f, Trait.FOLIAGE to 0.25f, Trait.BRIGHT to -0.3f),
        "earthy" to Affinity(0.2f, Trait.FOLIAGE to 0.45f, Trait.WARM_LIGHT to 0.2f, Trait.SKY_WATER to -0.2f),
        "golden_hour" to Affinity(0.2f, Trait.WARM_LIGHT to 0.45f, Trait.PEOPLE to 0.1f, Trait.COOL_LIGHT to -0.3f, Trait.DARK to -0.2f),
        "warm" to Affinity(0.3f, Trait.PEOPLE to 0.15f, Trait.COOL_LIGHT to 0.15f, Trait.WARM_LIGHT to -0.1f),
        "cool" to Affinity(0.2f, Trait.COOL_LIGHT to 0.4f, Trait.SKY_WATER to 0.35f, Trait.WARM_LIGHT to -0.3f, Trait.PEOPLE to -0.25f),
        "film" to Affinity(0.4f, Trait.PEOPLE to 0.15f, Trait.CONTRASTY to 0.2f, Trait.WARM_LIGHT to 0.1f),
        "vintage" to Affinity(0.22f, Trait.WARM_LIGHT to 0.25f, Trait.QUIET_COLOR to 0.15f),
        "faded_film" to Affinity(0.22f, Trait.CONTRASTY to 0.3f, Trait.QUIET_COLOR to 0.15f, Trait.FLAT to -0.25f),
        "matte" to Affinity(0.25f, Trait.CONTRASTY to 0.3f, Trait.FLAT to -0.3f),
        "muted" to Affinity(0.2f, Trait.COLORFUL to 0.35f, Trait.QUIET_COLOR to 0.1f),
        "pastel" to Affinity(0.1f, Trait.BRIGHT to 0.55f, Trait.FLAT to 0.15f, Trait.DARK to -0.5f, Trait.CONTRASTY to -0.2f),
        "soft_portrait" to Affinity(0.1f, Trait.PEOPLE to 0.65f, Trait.DARK to -0.15f),
        "vibrant" to Affinity(0.25f, Trait.QUIET_COLOR to 0.2f, Trait.FLAT to 0.25f, Trait.COLORFUL to -0.1f, Trait.SKY_WATER to 0.15f, Trait.PEOPLE to -0.15f),
        "high_contrast" to Affinity(0.15f, Trait.FLAT to 0.5f, Trait.CONTRASTY to -0.3f, Trait.DARK to -0.2f),
        "monochrome" to Affinity(0.3f, Trait.CONTRASTY to 0.2f, Trait.QUIET_COLOR to 0.2f, Trait.MONO_SOURCE to 0.6f),
        "dramatic_mono" to Affinity(0.2f, Trait.CONTRASTY to 0.3f, Trait.SKY_WATER to 0.2f, Trait.MONO_SOURCE to 0.5f, Trait.PEOPLE to -0.2f),
    )

    /** Fit of a style's direction with a photo, and the trait that argues for it most. */
    private fun fit(id: String, traits: PhotoTraits): Pair<Float, String> {
        val affinity = affinities[id] ?: return 0f to ""
        var score = affinity.base
        var strongest = 0.12f
        var reason = "A versatile starting point"
        for ((trait, weight) in affinity.weights) {
            val part = weight * trait.of(traits)
            score += part
            if (part > strongest) {
                strongest = part
                reason = trait.reason
            }
        }
        return score to reason
    }

    /** What a style costs this photo: lost detail at both ends, garish colour, distorted skin. */
    fun harm(base: Frame, graded: Frame): Float {
        require(base.argb.size == graded.argb.size)
        var clippedHigh = 0
        var clippedLow = 0
        var garish = 0
        var skinWeight = 0f
        var skinError = 0f
        for (i in base.argb.indices) {
            val a = base.argb[i]
            val b = graded.argb[i]
            val r0 = ((a shr 16) and 255) / 255f
            val g0 = ((a shr 8) and 255) / 255f
            val b0 = (a and 255) / 255f
            val r1 = ((b shr 16) and 255) / 255f
            val g1 = ((b shr 8) and 255) / 255f
            val b1 = (b and 255) / 255f
            val y0 = ColorMath.luma(r0, g0, b0)
            val y1 = ColorMath.luma(r1, g1, b1)
            if (y1 > 0.985f && y0 <= 0.985f) clippedHigh++
            if (y1 < 0.012f && y0 >= 0.03f) clippedLow++
            val hi0 = maxOf(r0, g0, b0)
            val hi1 = maxOf(r1, g1, b1)
            val s0 = if (hi0 > 0f) (hi0 - minOf(r0, g0, b0)) / hi0 else 0f
            val s1 = if (hi1 > 0f) (hi1 - minOf(r1, g1, b1)) / hi1 else 0f
            if (s1 > 0.9f && s0 <= 0.9f && hi1 > 0.2f) garish++
            val skin = ColorMath.skinLikelihood(r0, g0, b0)
            if (skin > 0f && hi1 - minOf(r1, g1, b1) > 0.04f) {
                var turn = abs(ColorMath.hue(r1, g1, b1) - ColorMath.hue(r0, g0, b0))
                if (turn > 180f) turn = 360f - turn
                skinWeight += skin
                skinError += skin * turn
            }
        }
        val n = base.argb.size.toFloat()
        var harm = clippedHigh / n * 4f + clippedLow / n * 3f + garish / n * 2f
        if (skinWeight > n * 0.02f) harm += ((skinError / skinWeight - 6f) / 30f).coerceIn(0f, 0.6f)
        return harm
    }

    /** Mean absolute channel difference in 8-bit levels. */
    fun difference(a: Frame, b: Frame): Float {
        var sum = 0L
        for (i in a.argb.indices) {
            val p = a.argb[i]
            val q = b.argb[i]
            sum += abs(((p shr 16) and 255) - ((q shr 16) and 255)) +
                abs(((p shr 8) and 255) - ((q shr 8) and 255)) + abs((p and 255) - (q and 255))
        }
        return sum / (a.argb.size * 3f)
    }

    /**
     * Up to [COUNT] looks that suit the photo and differ from it and from each other, in
     * catalogue order so that no ranking is implied.
     */
    fun suggest(traits: PhotoTraits, base: Frame, candidates: List<GradedCandidate>): List<GradeSuggestion> {
        class Scored(val candidate: GradedCandidate, val score: Float, val reason: String)
        val scored = candidates.mapNotNull {
            val (fit, reason) = fit(it.style.id, traits)
            val change = difference(base, it.frame)
            if (change < MIN_CHANGE) null else Scored(it, fit - harm(base, it.frame) * 1.5f, reason)
        }.sortedByDescending { it.score }

        val chosen = mutableListOf<Scored>()
        for (next in scored) {
            if (chosen.size == COUNT || next.score < MIN_SCORE) break
            val family = chosen.count { it.candidate.style.family == next.candidate.style.family }
            if (family < PER_FAMILY && chosen.all { difference(it.candidate.frame, next.candidate.frame) >= MIN_DIFFERENCE }) {
                chosen += next
            }
        }
        val order = candidates.map { it.style.id }
        return chosen.sortedBy { order.indexOf(it.candidate.style.id) }
            .map { GradeSuggestion(it.candidate.style.id, it.reason) }
    }
}
