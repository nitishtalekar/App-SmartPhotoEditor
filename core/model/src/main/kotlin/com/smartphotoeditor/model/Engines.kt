package com.smartphotoeditor.model

/*
 * Extension points for later versions. V1 has no implementations and no UI for them.
 *
 * The contract: an engine reads pixels, never writes them. It can only propose an EditState,
 * which the editor commits to history like any manual change, so it stays visible and undoable.
 */

/** A small upright sRGB copy of the photo, as ARGB ints. */
class AnalysisImage(val width: Int, val height: Int, val argb: IntArray)

fun interface ImageAnalyzer<R> {
    suspend fun analyze(image: AnalysisImage): R
}

data class EditProposal(val title: String, val reason: String, val apply: (EditState) -> EditState)

fun interface RecommendationEngine<A> {
    suspend fun recommend(analysis: A, current: EditState): List<EditProposal>
}
