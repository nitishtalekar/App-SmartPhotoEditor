package com.smartphotoeditor.editor

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.smartphotoeditor.model.CurveChannel
import com.smartphotoeditor.model.ToneCurve

/** Tap to add a point, drag to move it, double-tap a point to remove it. */
@Composable
fun CurveEditor(
    channel: CurveChannel,
    curve: ToneCurve,
    onChange: (ToneCurve) -> Unit,
    onFinished: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val current by rememberUpdatedState(curve)
    val change by rememberUpdatedState(onChange)
    val finished by rememberUpdatedState(onFinished)
    val colors = MaterialTheme.colorScheme
    val lineColor = when (channel) {
        CurveChannel.RED -> Color(0xFFE5534B)
        CurveChannel.GREEN -> Color(0xFF3FA45B)
        CurveChannel.BLUE -> Color(0xFF4C8DEB)
        else -> colors.onSurface
    }

    Canvas(
        modifier
            .semantics { contentDescription = "${channel.label} tone curve, ${curve.points.size} points" }
            .pointerInput(channel) {
                detectTapGestures(
                    onTap = { at ->
                        val inset = 12.dp.toPx()
                        val p = at.toCurve(size.width.toFloat(), size.height.toFloat(), inset)
                        if (nearest(current, at, size.width.toFloat(), size.height.toFloat(), inset, 24.dp.toPx()) == null) {
                            change(current.withPoint(p.x, p.y))
                            finished()
                        }
                    },
                    onDoubleTap = { at ->
                        val index = nearest(current, at, size.width.toFloat(), size.height.toFloat(), 12.dp.toPx(), 28.dp.toPx())
                        if (index != null) {
                            change(current.removePoint(index))
                            finished()
                        }
                    },
                )
            }
            .pointerInput(channel) {
                var index: Int? = null
                // The drag's own copy: a point added at drag start is not recomposed yet.
                var working = ToneCurve()
                detectDragGestures(
                    onDragStart = { at ->
                        val w = size.width.toFloat()
                        val h = size.height.toFloat()
                        val inset = 12.dp.toPx()
                        working = current
                        index = nearest(working, at, w, h, inset, 32.dp.toPx()) ?: run {
                            val p = at.toCurve(w, h, inset)
                            working = working.withPoint(p.x, p.y)
                            change(working)
                            working.points.indices.minByOrNull { kotlin.math.abs(working.points[it].x - p.x) }
                        }
                    },
                    onDragEnd = { finished() },
                    onDragCancel = { finished() },
                ) { pointer, _ ->
                    val i = index ?: return@detectDragGestures
                    pointer.consume()
                    val p = pointer.position.toCurve(size.width.toFloat(), size.height.toFloat(), 12.dp.toPx())
                    working = working.movePoint(i, p.x, p.y)
                    change(working)
                }
            },
    ) {
        val inset = 12.dp.toPx()
        val w = size.width - 2 * inset
        val h = size.height - 2 * inset
        fun point(x: Float, y: Float) = Offset(inset + x * w, inset + (1 - y) * h)

        for (i in 0..4) {
            val f = i / 4f
            drawLine(colors.outlineVariant, point(f, 0f), point(f, 1f), 1.dp.toPx())
            drawLine(colors.outlineVariant, point(0f, f), point(1f, f), 1.dp.toPx())
        }
        drawLine(colors.outline, point(0f, 0f), point(1f, 1f), 1.dp.toPx())

        val evaluate = curve.evaluator()
        val path = Path()
        for (i in 0..96) {
            val x = i / 96f
            val p = point(x, evaluate(x))
            if (i == 0) path.moveTo(p.x, p.y) else path.lineTo(p.x, p.y)
        }
        drawPath(path, lineColor, style = Stroke(2.dp.toPx()))
        curve.points.forEach {
            drawCircle(colors.surface, 6.dp.toPx(), point(it.x, it.y))
            drawCircle(lineColor, 6.dp.toPx(), point(it.x, it.y), style = Stroke(2.dp.toPx()))
        }
    }
}

private fun Offset.toCurve(width: Float, height: Float, inset: Float) = Offset(
    ((x - inset) / (width - 2 * inset)).coerceIn(0f, 1f),
    (1f - (y - inset) / (height - 2 * inset)).coerceIn(0f, 1f),
)

private fun nearest(curve: ToneCurve, at: Offset, width: Float, height: Float, inset: Float, reach: Float): Int? {
    val distances = curve.points.map {
        Offset(inset + it.x * (width - 2 * inset) - at.x, inset + (1 - it.y) * (height - 2 * inset) - at.y).getDistance()
    }
    val index = distances.indices.minByOrNull { distances[it] } ?: return null
    return index.takeIf { distances[it] <= reach }
}
