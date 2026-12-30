package com.smartphotoeditor.ui

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.unit.dp

/*
 * How the app shows that it is working on a photo: a light that reads across the picture, and
 * placeholders where results are about to appear. All animated values are read while drawing, so
 * nothing recomposes per frame.
 */

/** 0..1, over and over. */
@Composable
fun loop(millis: Int, reverse: Boolean = false): State<Float> =
    rememberInfiniteTransition(label = "loading").animateFloat(
        0f, 1f,
        infiniteRepeatable(
            tween(millis, easing = if (reverse) FastOutSlowInEasing else LinearEasing),
            if (reverse) RepeatMode.Reverse else RepeatMode.Restart,
        ),
        label = "phase",
    )

/** A soft highlight that travels across a placeholder. */
fun Modifier.shimmer(): Modifier = composed {
    val phase = loop(1300)
    val base = MaterialTheme.colorScheme.surfaceContainerHigh
    val light = MaterialTheme.colorScheme.primary.copy(alpha = 0.22f)
    background(base).drawWithContent {
        drawContent()
        val x = size.width * (phase.value * 3f - 1.5f)
        drawRect(
            Brush.linearGradient(
                listOf(Color.Transparent, light, Color.Transparent),
                start = Offset(x, 0f),
                end = Offset(x + size.width, size.height),
            ),
        )
    }
}

/** Stands where a rendered look is about to appear. */
@Composable
fun SkeletonTile(modifier: Modifier = Modifier) {
    Column(modifier.padding(2.dp).clearAndSetSemantics {}, horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.fillMaxWidth().aspectRatio(1f).padding(3.dp).clip(MaterialTheme.shapes.small).shimmer())
        Box(Modifier.padding(vertical = 4.dp).width(44.dp).height(8.dp).clip(MaterialTheme.shapes.small).shimmer())
    }
}

/** A breathing spark beside what is being done. */
@Composable
fun Thinking(text: String, modifier: Modifier = Modifier) {
    val pulse = loop(800, reverse = true)
    Row(
        modifier.clearAndSetSemantics {
            contentDescription = text
            liveRegion = LiveRegionMode.Polite
        },
        horizontalArrangement = Arrangement.spacedBy(Space.s),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            AppIcons.Enhance, null,
            Modifier.size(20.dp).graphicsLayer {
                val scale = 0.75f + 0.25f * pulse.value
                scaleX = scale
                scaleY = scale
                alpha = 0.5f + 0.5f * pulse.value
            },
            tint = MaterialTheme.colorScheme.primary,
        )
        Text(text, style = MaterialTheme.typography.labelLarge)
    }
}

/** A band of light passing down over [area], with a bright leading edge. */
fun DrawScope.scan(area: Rect, phase: Float, color: Color) {
    val band = area.height * 0.22f
    // Starts and ends outside the picture, so each pass enters and leaves cleanly.
    val y = area.top + (area.height + band) * phase
    clipRect(area.left, area.top, area.right, area.bottom) {
        drawRect(
            Brush.verticalGradient(listOf(Color.Transparent, color.copy(alpha = 0.35f)), startY = y - band, endY = y),
            topLeft = Offset(area.left, y - band),
            size = androidx.compose.ui.geometry.Size(area.width, band),
        )
        drawLine(color, Offset(area.left, y), Offset(area.right, y), 2.dp.toPx())
    }
}
