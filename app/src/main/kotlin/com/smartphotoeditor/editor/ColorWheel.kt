package com.smartphotoeditor.editor

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import com.smartphotoeditor.model.grade.Wheel
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * A grading wheel: direction picks the hue, distance from the middle its strength. Double-tap
 * clears the tint. The sliders beside it give the same values precisely.
 */
@Composable
fun ColorWheel(
    label: String,
    wheel: Wheel,
    selected: Boolean,
    onSelect: () -> Unit,
    onChange: (Wheel) -> Unit,
    onFinished: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val current by rememberUpdatedState(wheel)
    val select by rememberUpdatedState(onSelect)
    val change by rememberUpdatedState(onChange)
    val finished by rememberUpdatedState(onFinished)
    val colors = MaterialTheme.colorScheme
    val hues = remember { (0..12).map { Color.hsl(it * 30f % 360f, 0.7f, 0.5f) } }

    Canvas(
        modifier
            .aspectRatio(1f)
            .semantics {
                contentDescription = "$label color wheel"
                stateDescription = "Hue ${wheel.hue.roundToInt()} degrees, strength ${wheel.amount.roundToInt()}"
                onClick("Select $label") { select(); true }
            }
            .pointerInput(Unit) {
                var lastTap = 0L
                awaitEachGesture {
                    val down = awaitFirstDown()
                    down.consume()
                    select()
                    val radius = size.width / 2f - INSET.dp.toPx()
                    var moved = false
                    var event = currentEvent
                    var upTime = down.uptimeMillis
                    while (event.changes.any { it.pressed }) {
                        event = awaitPointerEvent()
                        val pointer = event.changes.first()
                        upTime = pointer.uptimeMillis
                        // A small movement is needed, so selecting a wheel does not change it.
                        if ((pointer.position - down.position).getDistance() > viewConfiguration.touchSlop) moved = true
                        if (moved) {
                            val dx = pointer.position.x - size.width / 2f
                            val dy = pointer.position.y - size.height / 2f
                            val hue = (Math.toDegrees(atan2(dy, dx).toDouble()).toFloat() + 360f) % 360f
                            val amount = (hypot(dx, dy) / radius * 100f).coerceIn(0f, 100f)
                            change(current.copy(hue = hue.roundToInt().toFloat(), amount = amount.roundToInt().toFloat()))
                        }
                        event.changes.forEach { it.consume() }
                    }
                    if (moved) {
                        finished()
                    } else if (upTime - lastTap < viewConfiguration.doubleTapTimeoutMillis) {
                        change(current.copy(amount = 0f))
                        finished()
                        lastTap = 0L
                    } else {
                        lastTap = upTime
                    }
                }
            },
    ) {
        val centre = Offset(size.width / 2, size.height / 2)
        val radius = size.width / 2 - INSET.dp.toPx()
        drawCircle(Brush.sweepGradient(hues, centre), radius, centre)
        drawCircle(
            Brush.radialGradient(listOf(Color(0xFF808080), Color(0x00808080)), centre, radius), radius, centre,
        )
        drawCircle(
            if (selected) colors.onSurface else colors.outlineVariant,
            radius + 2.dp.toPx(), centre, style = Stroke(if (selected) 2.dp.toPx() else 1.dp.toPx()),
        )
        val angle = Math.toRadians(wheel.hue.toDouble())
        val reach = radius * wheel.amount / 100f
        val puck = centre + Offset((cos(angle) * reach).toFloat(), (sin(angle) * reach).toFloat())
        drawCircle(Color.Black.copy(alpha = 0.6f), 8.dp.toPx(), puck, style = Stroke(3.dp.toPx()))
        drawCircle(Color.White, 8.dp.toPx(), puck, style = Stroke(2.dp.toPx()))
    }
}

private const val INSET = 6
