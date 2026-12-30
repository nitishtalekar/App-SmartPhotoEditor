package com.smartphotoeditor.editor

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp

/**
 * A lens-ring style dial: the scale slides under a fixed needle. The accent bar measures how far
 * the value is from neutral. Dragging is relative, so it can start anywhere; it pauses on zero.
 * Double-tap resets.
 */
@Composable
fun RulerDial(
    label: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    step: Float,
    valueText: String,
    onChange: (Float) -> Unit,
    onFinished: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val current by rememberUpdatedState(value)
    val change by rememberUpdatedState(onChange)
    val finished by rememberUpdatedState(onFinished)
    val haptics = LocalHapticFeedback.current
    val colors = MaterialTheme.colorScheme
    val span = range.endInclusive - range.start

    fun set(v: Float) {
        change((Math.round(v / step) * step).coerceIn(range.start, range.endInclusive))
        finished()
    }

    Canvas(
        modifier
            .fillMaxWidth()
            .height(48.dp)
            .semantics {
                contentDescription = label
                stateDescription = valueText
                progressBarRangeInfo = ProgressBarRangeInfo(value, range)
                setProgress { set(it); true }
            }
            .onKeyEvent {
                if (it.type != KeyEventType.KeyDown) return@onKeyEvent false
                when (it.key) {
                    Key.DirectionLeft -> { set(current - span / 100); true }
                    Key.DirectionRight -> { set(current + span / 100); true }
                    else -> false
                }
            }
            .focusable()
            .pointerInput(range) {
                detectTapGestures(onDoubleTap = { set(0f) })
            }
            .pointerInput(range) {
                var raw = 0f
                var detent = 0f
                detectHorizontalDragGestures(
                    onDragStart = { raw = current; detent = 0f },
                    onDragEnd = { finished() },
                    onDragCancel = { finished() },
                ) { pointer, dx ->
                    pointer.consume()
                    val delta = dx / (size.width * 1.4f) * span
                    // Crossing zero costs a little extra travel, so neutral is easy to find.
                    val next = raw + delta
                    if (range.start < 0f && raw != 0f && next * raw <= 0f) {
                        raw = 0f
                        detent = span * 0.03f
                        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    } else if (raw == 0f && detent > 0f) {
                        detent -= kotlin.math.abs(delta)
                    } else {
                        raw = next.coerceIn(range.start, range.endInclusive)
                    }
                    change((Math.round(raw / step) * step).coerceIn(range.start, range.endInclusive))
                }
            },
    ) {
        val center = size.width / 2
        val pixelsPerUnit = size.width * 1.4f / span
        val ticks = 40
        for (i in 0..ticks) {
            val v = range.start + span * i / ticks
            val x = center + (v - value) * pixelsPerUnit
            if (x < 0f || x > size.width) continue
            val major = i % 5 == 0
            val fade = (1f - kotlin.math.abs(x - center) / center * 0.75f).coerceIn(0f, 1f)
            val h = if (major) 16.dp.toPx() else 9.dp.toPx()
            drawLine(
                colors.onSurfaceVariant.copy(alpha = fade * if (major) 0.9f else 0.55f),
                Offset(x, size.height / 2 - h / 2), Offset(x, size.height / 2 + h / 2), 1.5.dp.toPx(), StrokeCap.Round,
            )
        }
        val zero = center - value * pixelsPerUnit
        if (zero in 0f..size.width) drawCircle(colors.onSurface, 2.5.dp.toPx(), Offset(zero, 6.dp.toPx()))
        if (value != 0f) {
            val from = zero.coerceIn(0f, size.width)
            drawLine(colors.primary, Offset(from, size.height - 5.dp.toPx()), Offset(center, size.height - 5.dp.toPx()), 3.dp.toPx(), StrokeCap.Round)
        }
        drawLine(
            if (value != 0f) colors.primary else colors.onSurface,
            Offset(center, 8.dp.toPx()), Offset(center, size.height - 8.dp.toPx()), 3.dp.toPx(), StrokeCap.Round,
        )
    }
}
