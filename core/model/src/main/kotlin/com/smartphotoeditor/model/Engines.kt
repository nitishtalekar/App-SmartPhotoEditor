package com.smartphotoeditor.model

/*
 * Engine contracts. Analysis (V2) is implemented in core:analysis; recommendation is a later
 * version and has no implementation or UI yet.
 *
 * An engine reads pixels, never writes them. It can only propose an EditState, which the editor
 * commits to history like any manual change, so it stays visible and undoable.
 */

/**
 * The upright original as ARGB ints in sRGB, long edge at most 4096. [sourceWidth] and
 * [sourceHeight] are the full upright dimensions.
 */
class AnalysisImage(
    val width: Int,
    val height: Int,
    val argb: IntArray,
    val sourceWidth: Int = width,
    val sourceHeight: Int = height,
)

fun interface ImageAnalyzer<R> {
    suspend fun analyze(image: AnalysisImage): R
}

data class EditProposal(val title: String, val reason: String, val apply: (EditState) -> EditState)

fun interface RecommendationEngine<A> {
    suspend fun recommend(analysis: A, current: EditState): List<EditProposal>
}
