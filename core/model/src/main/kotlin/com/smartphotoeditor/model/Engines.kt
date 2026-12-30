package com.smartphotoeditor.model

import com.smartphotoeditor.model.recommend.Suggestions
import kotlinx.coroutines.flow.Flow

/*
 * Engine contracts. Analysis is implemented in core:analysis, recommendation in
 * model.recommend.
 *
 * An engine reads pixels, never writes them. It can only propose parameter changes, which the
 * editor commits to history like any manual change, so they stay visible and undoable.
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

/**
 * Reads an analysis and the current edit, and emits suggestions as they are found. Implemented by
 * [com.smartphotoeditor.model.recommend.AdaptiveRecommender].
 */
fun interface RecommendationEngine<A> {
    fun recommend(analysis: A, current: EditState): Flow<Suggestions>
}
