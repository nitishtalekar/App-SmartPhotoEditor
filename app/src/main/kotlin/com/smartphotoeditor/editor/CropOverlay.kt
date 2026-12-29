package com.smartphotoeditor.editor

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.smartphotoeditor.model.AspectPreset
import com.smartphotoeditor.model.CropHandle
import com.smartphotoeditor.model.CropMath
import com.smartphotoeditor.model.Geometry
import com.smartphotoeditor.model.NormRect
import com.smartphotoeditor.model.PixelSize

@Composable
fun CropOverlay(
    geometry: Geometry,
    upright: PixelSize,
    imageRect: Rect,
    onChange: (NormRect) -> Unit,
    onCommit: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val current by rememberUpdatedState(geometry)
    val rect by rememberUpdatedState(imageRect)
    val frame = geometry.frameSize(upright)
    val frameRatio by rememberUpdatedState(frame.width.toFloat() / frame.height)
    val change by rememberUpdatedState(onChange)
    val commit by rememberUpdatedState(onCommit)

    Canvas(
        modifier
            .semantics { contentDescription = "Crop area. Drag a corner to resize, or drag inside to move." }
            .pointerInput(Unit) {
                var handle: CropHandle? = null
                var start = NormRect()
                var total = Offset.Zero
                detectDragGestures(
                    onDragStart = { at ->
                        start = current.crop
                        total = Offset.Zero
                        val crop = current.crop.toView(rect)
                        val reach = 40.dp.toPx()
                        val corners = listOf(
                            CropHandle.TOP_LEFT to crop.topLeft,
                            CropHandle.TOP_RIGHT to crop.topRight,
                            CropHandle.BOTTOM_LEFT to crop.bottomLeft,
                            CropHandle.BOTTOM_RIGHT to crop.bottomRight,
                        )
                        val nearest = corners.minBy { (it.second - at).getDistance() }
                        handle = when {
                            (nearest.second - at).getDistance() <= reach -> nearest.first
                            crop.contains(at) -> CropHandle.MOVE
                            else -> null
                        }
                    },
                    onDrag = { pointer, amount ->
                        val active = handle ?: return@detectDragGestures
                        pointer.consume()
                        total += amount
                        val aspect = current.aspect
                        val ratio = when (aspect) {
                            AspectPreset.FREE -> null
                            AspectPreset.ORIGINAL -> 1f
                            else -> aspect.ratio!! / frameRatio
                        }
                        change(CropMath.drag(start, active, total.x / rect.width, total.y / rect.height, ratio))
                    },
                    onDragEnd = { if (handle != null) commit() },
                    onDragCancel = { if (handle != null) commit() },
                )
            },
    ) {
        val crop = geometry.crop.toView(imageRect)
        val shade = Color.Black.copy(alpha = 0.6f)
        drawRect(shade, imageRect.topLeft, Size(imageRect.width, crop.top - imageRect.top))
        drawRect(shade, Offset(imageRect.left, crop.bottom), Size(imageRect.width, imageRect.bottom - crop.bottom))
        drawRect(shade, Offset(imageRect.left, crop.top), Size(crop.left - imageRect.left, crop.height))
        drawRect(shade, Offset(crop.right, crop.top), Size(imageRect.right - crop.right, crop.height))

        for (i in 1..2) {
            val x = crop.left + crop.width * i / 3
            val y = crop.top + crop.height * i / 3
            drawLine(Color.White.copy(alpha = 0.4f), Offset(x, crop.top), Offset(x, crop.bottom), 1.dp.toPx())
            drawLine(Color.White.copy(alpha = 0.4f), Offset(crop.left, y), Offset(crop.right, y), 1.dp.toPx())
        }
        drawRect(Color.White, crop.topLeft, crop.size, style = androidx.compose.ui.graphics.drawscope.Stroke(1.dp.toPx()))

        val length = 20.dp.toPx()
        val thick = 4.dp.toPx()
        listOf(
            Triple(crop.topLeft, 1f, 1f), Triple(crop.topRight, -1f, 1f),
            Triple(crop.bottomLeft, 1f, -1f), Triple(crop.bottomRight, -1f, -1f),
        ).forEach { (corner, dx, dy) ->
            drawLine(Color.White, corner, corner + Offset(dx * length, 0f), thick)
            drawLine(Color.White, corner, corner + Offset(0f, dy * length), thick)
        }
    }
}

private fun NormRect.toView(image: Rect) = Rect(
    image.left + left * image.width,
    image.top + top * image.height,
    image.left + right * image.width,
    image.top + bottom * image.height,
)
