package com.smartphotoeditor.editor

import android.graphics.SurfaceTexture
import android.view.TextureView
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.PointerEventTimeoutCancellationException
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.toSize
import androidx.compose.ui.viewinterop.AndroidView
import com.smartphotoeditor.model.EditState
import com.smartphotoeditor.model.NormRect
import com.smartphotoeditor.model.PixelSize
import com.smartphotoeditor.render.PreviewEngine
import com.smartphotoeditor.render.PreviewFrame
import com.smartphotoeditor.render.ViewRect
import com.smartphotoeditor.ui.LocalCanvasColor
import com.smartphotoeditor.ui.Space
import com.smartphotoeditor.ui.loop
import com.smartphotoeditor.ui.scan

/**
 * The photograph. Pinch to zoom, drag to pan, double-tap to toggle zoom, press and hold to see
 * the original. In crop mode the whole frame is shown with a crop overlay.
 */
@Composable
fun PreviewArea(
    engine: PreviewEngine,
    edit: EditState,
    upright: PixelSize,
    interactive: Boolean,
    cropping: Boolean,
    splitCompare: Boolean,
    onCropChange: (NormRect) -> Unit,
    onCropCommit: () -> Unit,
    modifier: Modifier = Modifier,
    /** The photo is being worked on: a light passes over it. */
    reading: Boolean = false,
) {
    val viewport = remember { Viewport() }
    var viewSize by remember { mutableStateOf(Size.Zero) }
    var holding by remember { mutableStateOf(false) }
    var split by remember { mutableFloatStateOf(0.5f) }

    // Cropping works on the photo itself, so frames and captions step aside.
    val shown = if (cropping) edit.copy(geometry = edit.geometry.copy(crop = NormRect()), creative = null) else edit
    val imageSize = shown.geometry.outputSize(upright)
    LaunchedEffect(cropping, imageSize) { viewport.reset() }

    val margin = with(LocalDensity.current) { (if (cropping) 28.dp else 8.dp).toPx() }
    val rect = viewport.rect(viewSize, imageSize, margin)
    val canvasColor = LocalCanvasColor.current
    val splitX = if (splitCompare && !cropping) rect.left + rect.width * split else null

    LaunchedEffect(shown, rect, canvasColor, interactive, holding, splitX) {
        if (viewSize != Size.Zero) {
            engine.submit(
                PreviewFrame(
                    edit = shown,
                    dest = ViewRect(rect.left, rect.top, rect.width, rect.height),
                    background = canvasColor.toArgb(),
                    interactive = interactive,
                    showOriginal = holding,
                    splitX = splitX,
                ),
            )
        }
    }

    val currentRect by rememberUpdatedState(rect)
    val splitting by rememberUpdatedState(splitCompare)

    Box(
        modifier
            .clipToBounds()
            .background(canvasColor)
            .onSizeChanged { viewSize = it.toSize() },
    ) {
        AndroidView(
            modifier = Modifier.fillMaxSize(),
            factory = { context ->
                TextureView(context).apply {
                    surfaceTextureListener = object : TextureView.SurfaceTextureListener {
                        override fun onSurfaceTextureAvailable(st: SurfaceTexture, w: Int, h: Int) = engine.attach(st, w, h)
                        override fun onSurfaceTextureSizeChanged(st: SurfaceTexture, w: Int, h: Int) = engine.resize(w, h)
                        override fun onSurfaceTextureUpdated(st: SurfaceTexture) = Unit
                        override fun onSurfaceTextureDestroyed(st: SurfaceTexture): Boolean {
                            engine.detach(st)
                            return false
                        }
                    }
                }
            },
        )

        if (cropping) {
            CropOverlay(edit.geometry, upright, rect, onCropChange, onCropCommit, Modifier.fillMaxSize())
        } else {
            Box(
                Modifier
                    .fillMaxSize()
                    .semantics {
                        contentDescription = "Photo preview"
                        customActions = listOf(
                            CustomAccessibilityAction(if (holding) "Show edited photo" else "Show original photo") {
                                holding = !holding
                                true
                            },
                        )
                    }
                    .pointerInput(viewport) {
                        var lastTap = 0L
                        awaitEachGesture {
                            val down = awaitFirstDown()
                            var moved = false
                            var multi = false
                            var travelled = Offset.Zero
                            val nearDivider = splitting &&
                                kotlin.math.abs(down.position.x - (currentRect.left + currentRect.width * split)) < 32.dp.toPx()

                            // Wait briefly: a finger that stays still is asking for the original.
                            var pressedLong = false
                            try {
                                withTimeout(HOLD_MILLIS) {
                                    while (true) {
                                        val event = awaitPointerEvent()
                                        if (event.changes.size > 1) break
                                        travelled += event.calculatePan()
                                        if (travelled.getDistance() > viewConfiguration.touchSlop) break
                                        if (event.changes.none { it.pressed }) break
                                    }
                                }
                            } catch (e: PointerEventTimeoutCancellationException) {
                                pressedLong = true
                            }
                            if (pressedLong && !nearDivider) holding = true

                            var upTime = down.uptimeMillis
                            var event = currentEvent
                            while (event.changes.any { it.pressed }) {
                                event = awaitPointerEvent()
                                upTime = event.changes.first().uptimeMillis
                                val pressed = event.changes.count { it.pressed }
                                if (pressed > 1) {
                                    multi = true
                                    holding = false
                                }
                                val delta = event.calculatePan()
                                travelled += delta
                                if (travelled.getDistance() > viewConfiguration.touchSlop) moved = true
                                if (multi) {
                                    viewport.transform(
                                        event.calculateCentroid(useCurrent = false), delta, event.calculateZoom(), size.toSize(),
                                    )
                                } else if (!holding && moved) {
                                    if (nearDivider) {
                                        val x = event.changes.first().position.x
                                        split = ((x - currentRect.left) / currentRect.width).coerceIn(0f, 1f)
                                    } else {
                                        viewport.transform(event.changes.first().position, delta, 1f, size.toSize())
                                    }
                                }
                                event.changes.forEach { if (it.positionChanged()) it.consume() }
                            }
                            holding = false
                            if (!moved && !multi && !pressedLong) {
                                if (upTime - lastTap < viewConfiguration.doubleTapTimeoutMillis) {
                                    viewport.toggleZoom(down.position, size.toSize())
                                    lastTap = 0L
                                } else {
                                    lastTap = upTime
                                }
                            }
                        }
                    },
            )
            if (splitX != null) {
                Canvas(Modifier.fillMaxSize()) {
                    val top = rect.top.coerceAtLeast(0f)
                    val bottom = rect.bottom.coerceAtMost(size.height)
                    drawLine(Color.Black.copy(alpha = 0.5f), Offset(splitX, top), Offset(splitX, bottom), 4.dp.toPx())
                    drawLine(Color.White, Offset(splitX, top), Offset(splitX, bottom), 2.dp.toPx())
                    drawCircle(Color.White, 10.dp.toPx(), Offset(splitX, (top + bottom) / 2))
                }
            }
        }

        if (reading && !cropping) Scan(rect)

        if (holding || splitX != null) {
            Text(
                when {
                    holding -> "Original"
                    else -> "Original  |  Edited"
                },
                Modifier
                    .align(Alignment.TopCenter)
                    .padding(Space.s)
                    .background(Color.Black.copy(alpha = 0.6f), MaterialTheme.shapes.medium)
                    .padding(horizontal = 12.dp, vertical = 4.dp),
                color = Color.White,
                style = MaterialTheme.typography.labelMedium,
            )
        }
    }
}

@Composable
private fun Scan(area: Rect) {
    val phase = loop(1600)
    val color = MaterialTheme.colorScheme.primary
    Canvas(Modifier.fillMaxSize()) { scan(area, phase.value, color) }
}

private const val HOLD_MILLIS = 250L
