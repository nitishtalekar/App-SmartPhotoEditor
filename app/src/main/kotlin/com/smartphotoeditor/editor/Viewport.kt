package com.smartphotoeditor.editor

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import com.smartphotoeditor.model.PixelSize
import kotlin.math.max
import kotlin.math.min

/** Zoom and pan of the photo inside the preview area. */
@Stable
class Viewport {
    var zoom by mutableFloatStateOf(1f)
        private set
    var pan by mutableStateOf(Offset.Zero)
        private set

    fun reset() {
        zoom = 1f
        pan = Offset.Zero
    }

    /** Where the image lands: fitted inside [view] minus [margin], then zoomed and panned. */
    fun rect(view: Size, image: PixelSize, margin: Float): Rect {
        val availableW = max(1f, view.width - 2 * margin)
        val availableH = max(1f, view.height - 2 * margin)
        val fit = min(availableW / image.width, availableH / image.height)
        val w = image.width * fit * zoom
        val h = image.height * fit * zoom
        // Panning only reveals what zoom pushed off screen.
        val limitX = max(0f, (w - availableW) / 2)
        val limitY = max(0f, (h - availableH) / 2)
        val x = (view.width - w) / 2 + pan.x.coerceIn(-limitX, limitX)
        val y = (view.height - h) / 2 + pan.y.coerceIn(-limitY, limitY)
        return Rect(x, y, x + w, y + h)
    }

    /** Pinch about [centroid] so the point under the fingers stays put. */
    fun transform(centroid: Offset, panChange: Offset, zoomChange: Float, view: Size) {
        val next = (zoom * zoomChange).coerceIn(1f, MAX_ZOOM)
        val factor = next / zoom
        val fromCenter = centroid - Offset(view.width / 2, view.height / 2)
        pan = if (next == 1f) Offset.Zero else (pan - fromCenter) * factor + fromCenter + panChange
        zoom = next
    }

    fun toggleZoom(at: Offset, view: Size) {
        if (zoom > 1f) reset() else transform(at, Offset.Zero, 2.5f, view)
    }

    private companion object {
        const val MAX_ZOOM = 8f
    }
}
