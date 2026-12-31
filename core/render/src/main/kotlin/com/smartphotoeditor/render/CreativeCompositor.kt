package com.smartphotoeditor.render

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RadialGradient
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import com.smartphotoeditor.model.Creative
import com.smartphotoeditor.model.CreativeStyle
import java.util.Random
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Draws a [Creative] effect over a finished photo. Preview, export and thumbnails all call
 * [compose], so this is the only implementation of these effects. Every size is a fraction of
 * the picture, so a small preview and a full export look the same.
 */
object CreativeCompositor {

    private val SERIF: Typeface = Typeface.SERIF
    private val SERIF_BOLD: Typeface = Typeface.create(Typeface.SERIF, Typeface.BOLD)
    private val SERIF_ITALIC: Typeface = Typeface.create(Typeface.SERIF, Typeface.ITALIC)
    private val SANS: Typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    private val SANS_BOLD: Typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
    private val CONDENSED: Typeface = Typeface.create("sans-serif-condensed", Typeface.NORMAL)
    private val MONO_BOLD: Typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)

    /** A new bitmap the size of [photo] with [creative] applied. [photo] is left as it was. */
    fun compose(photo: Bitmap, creative: Creative): Bitmap {
        val result = Bitmap.createBitmap(photo.width, photo.height, Bitmap.Config.ARGB_8888)
        val scene = Scene(photo, result, creative)
        var complete = false
        try {
            scene.draw()
            result.setHasAlpha(false)
            complete = true
            return result
        } finally {
            if (!complete) result.recycle()
        }
    }

    private class Scene(val photo: Bitmap, val result: Bitmap, val creative: Creative) {
        val canvas = Canvas(result)
        val w = photo.width.toFloat()
        val h = photo.height.toFloat()

        /** The unit for type and margins: the width, held back on wide pictures. */
        val u = min(w, h * 0.8f)
        val wide = w > h
        val amount = creative.amount.coerceIn(0f, 1f)

        private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
        private val bitmapPaint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)

        fun line(index: Int) = creative.line(index)

        fun draw() = when (creative.style) {
            CreativeStyle.SUBTITLE_CLASSIC -> subtitles(Color.WHITE)
            CreativeStyle.SUBTITLE_YELLOW -> subtitles(Color.rgb(255, 227, 77))
            CreativeStyle.SUBTITLE_BOXED -> boxedSubtitle()
            CreativeStyle.SUBTITLE_SPEAKERS -> speakers()
            CreativeStyle.SUBTITLE_SOUND -> soundCue()
            CreativeStyle.SUBTITLE_CENTRE -> centreTitle()
            CreativeStyle.POSTER_EPIC -> epicPoster()
            CreativeStyle.POSTER_INDIE -> indiePoster()
            CreativeStyle.POSTER_RETRO -> retroPoster()
            CreativeStyle.POSTER_MAGAZINE -> magazine()
            CreativeStyle.PHOTO_BOOTH -> photoBooth()
            CreativeStyle.FILM_STRIP -> filmStrip()
            CreativeStyle.THREE_SHOT -> threeShot()
            CreativeStyle.POSTAGE_STAMP -> stamp()
            CreativeStyle.ALBUM_COVER -> album()
            CreativeStyle.LIGHT_LEAK -> lightLeak()
            CreativeStyle.DISPOSABLE -> disposable()
            CreativeStyle.CYANOTYPE -> cyanotype()
            CreativeStyle.GLASSES_3D -> glasses()
            CreativeStyle.VHS -> vhs()
        }

        // --- Drawing helpers ---

        private fun base(filter: ColorMatrix? = null) {
            canvas.drawBitmap(photo, 0f, 0f, filtered(filter))
        }

        private fun filtered(filter: ColorMatrix?): Paint =
            if (filter == null) bitmapPaint
            else Paint(bitmapPaint).apply { colorFilter = ColorMatrixColorFilter(filter) }

        /** Fills [target] with the photo, cropped around ([focusX], [focusY]) and enlarged by [zoom]. */
        private fun place(
            target: RectF,
            zoom: Float = 1f,
            focusX: Float = 0.5f,
            focusY: Float = 0.5f,
            filter: ColorMatrix? = null,
        ) {
            val scale = max(target.width() / w, target.height() / h) * zoom
            val sw = target.width() / scale
            val sh = target.height() / scale
            val left = (focusX * w - sw / 2).coerceIn(0f, max(0f, w - sw))
            val top = (focusY * h - sh / 2).coerceIn(0f, max(0f, h - sh))
            val source = Rect(left.toInt(), top.toInt(), (left + sw).roundToInt(), (top + sh).roundToInt())
            canvas.drawBitmap(photo, source, target, filtered(filter))
        }

        private fun rect(left: Float, top: Float, right: Float, bottom: Float, color: Int) {
            fill.color = color
            canvas.drawRect(left, top, right, bottom, fill)
        }

        /** Darkens (or tints) from clear at [from] to [color] at [to]. */
        private fun fade(from: Float, to: Float, color: Int) {
            val paint = Paint()
            paint.shader = LinearGradient(0f, from, 0f, to, color and 0x00FFFFFF, color, Shader.TileMode.CLAMP)
            canvas.drawRect(0f, min(from, to), w, max(from, to), paint)
        }

        private fun type(face: Typeface, size: Float, color: Int, align: Paint.Align = Paint.Align.CENTER) =
            Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG or Paint.LINEAR_TEXT_FLAG).apply {
                typeface = face
                textSize = size
                this.color = color
                textAlign = align
            }

        /** One line, shrunk if it would be wider than [maxWidth]. */
        private fun text(value: String, x: Float, y: Float, paint: Paint, maxWidth: Float = w * 0.92f) {
            if (value.isEmpty()) return
            val wanted = paint.measureText(value)
            if (wanted > maxWidth) paint.textSize *= maxWidth / wanted
            canvas.drawText(value, x, y, paint)
        }

        private fun wrap(value: String, paint: Paint, maxWidth: Float): List<String> {
            val lines = mutableListOf<String>()
            var line = ""
            for (word in value.split(' ').filter { it.isNotEmpty() }) {
                val joined = if (line.isEmpty()) word else "$line $word"
                if (line.isNotEmpty() && paint.measureText(joined) > maxWidth) {
                    lines += line
                    line = word
                } else {
                    line = joined
                }
            }
            if (line.isNotEmpty()) lines += line
            return lines
        }

        // --- Subtitles ---

        private class Caption(val text: String, val color: Int, val italic: Boolean = false)

        private val captionSize get() = u * (0.03f + 0.028f * amount)

        /** Lines stacked up from the bottom edge, outlined so they read over anything. */
        private fun captions(items: List<Caption>, boxed: Boolean = false) {
            val size = captionSize
            var y = h - h * 0.055f
            for (item in items.asReversed()) {
                val paint = type(if (item.italic) Typeface.create(SANS, Typeface.ITALIC) else SANS, size, item.color)
                for (part in wrap(item.text, paint, w * 0.86f).asReversed()) {
                    if (boxed) {
                        val half = paint.measureText(part) / 2 + size * 0.45f
                        rect(w / 2 - half, y - size * 1.05f, w / 2 + half, y + size * 0.34f, 0xCC000000.toInt())
                    } else {
                        val edge = Paint(paint).apply {
                            style = Paint.Style.STROKE
                            strokeWidth = size * 0.16f
                            strokeJoin = Paint.Join.ROUND
                            color = 0xCC000000.toInt()
                            setShadowLayer(size * 0.25f, 0f, 0f, 0xAA000000.toInt())
                        }
                        text(part, w / 2, y, edge)
                    }
                    text(part, w / 2, y, paint)
                    y -= size * if (boxed) 1.45f else 1.28f
                }
            }
        }

        private fun subtitles(color: Int) {
            base()
            captions(listOf(Caption(line(0), color)))
        }

        private fun boxedSubtitle() {
            base()
            captions(listOf(Caption(line(0), Color.WHITE)), boxed = true)
        }

        private fun speakers() {
            base()
            captions(
                listOf(line(0) to Color.WHITE, line(1) to Color.rgb(255, 227, 77))
                    .filter { it.first.isNotBlank() }
                    .map { Caption("– ${it.first}", it.second) },
            )
        }

        private fun soundCue() {
            base()
            captions(
                listOf(Caption(line(0), Color.rgb(207, 216, 220), italic = true), Caption(line(1), Color.WHITE))
                    .filter { it.text.isNotBlank() },
            )
        }

        private fun centreTitle() {
            base()
            canvas.drawColor(Color.argb(((0.2f + 0.35f * amount) * 255).toInt(), 0, 0, 0))
            val small = type(SANS, u * 0.03f, Color.WHITE).apply { letterSpacing = 0.35f }
            text(line(0), w / 2, h * 0.47f, small)
            text(line(1), w / 2, h * 0.47f + u * 0.11f, type(SERIF, u * 0.09f, Color.WHITE))
        }

        // --- Posters ---

        private fun credits(color: Int, y: Float) = text(
            "DIRECTED BY YOU  •  PHOTOGRAPHY BY YOU  •  A CURVEWISE PICTURE",
            w / 2, y, type(CONDENSED, u * 0.022f, color),
        )

        private fun epicPoster() {
            base()
            val cream = Color.rgb(244, 234, 216)
            fade(h * 0.5f, h, Color.argb(((0.5f + 0.45f * amount) * 255).toInt(), 0, 0, 0))
            val tagline = type(SERIF, u * 0.028f, cream).apply {
                letterSpacing = 0.3f
                setShadowLayer(u * 0.012f, 0f, 0f, 0xAA000000.toInt())
            }
            text(line(1).uppercase(), w / 2, h * 0.075f, tagline)
            text(line(0).uppercase(), w / 2, h * 0.855f, type(SERIF_BOLD, u * 0.15f, cream), w * 0.88f)
            credits(0xAAF4EAD8.toInt(), h * 0.905f)
            text(line(2).uppercase(), w / 2, h * 0.95f, type(CONDENSED, u * 0.026f, cream))
        }

        private fun indiePoster() {
            canvas.drawColor(Color.rgb(241, 237, 228))
            place(RectF(w * 0.08f, h * 0.07f, w * 0.92f, h * 0.77f))
            val ink = Color.rgb(29, 29, 29)
            text(line(0), w * 0.08f, h * 0.87f, type(SERIF, u * 0.09f, ink, Paint.Align.LEFT), w * 0.84f)
            val grey = Color.rgb(102, 102, 102)
            text(line(1), w * 0.08f, h * 0.925f, type(SERIF_ITALIC, u * 0.03f, grey, Paint.Align.LEFT), w * 0.5f)
            text("IN SELECT CINEMAS", w * 0.92f, h * 0.925f, type(SANS, u * 0.022f, grey, Paint.Align.RIGHT), w * 0.3f)
        }

        private fun retroPoster() {
            base(sepia(0.55f * amount))
            val stripes = intArrayOf(0xFFF2B134.toInt(), 0xFFED7D31.toInt(), 0xFFC8452F.toInt(), 0xFF5A2A27.toInt())
            stripes.forEachIndexed { i, color -> rect(0f, h * (0.76f + i * 0.06f), w, h * (0.82f + i * 0.06f) + 1f, color) }
            val cream = Color.rgb(255, 240, 207)
            val title = type(SERIF_BOLD, u * 0.14f, cream).apply {
                setShadowLayer(1f, u * 0.008f, u * 0.008f, 0xFF5A2A27.toInt())
            }
            text(line(0), w / 2, h * 0.742f, title, w * 0.9f)
            text(line(1).uppercase(), w / 2, h * 0.925f, type(SANS_BOLD, u * 0.03f, cream))
        }

        private fun magazine() {
            base()
            val yellow = Color.rgb(255, 227, 77)
            fun shadowed(face: Typeface, size: Float, color: Int, align: Paint.Align) =
                type(face, size, color, align).apply { setShadowLayer(u * 0.016f, 0f, 0f, 0x99000000.toInt()) }
            val masthead = shadowed(SERIF_BOLD, u * 0.3f, Color.WHITE, Paint.Align.CENTER)
            text(line(0).uppercase(), w / 2, h * 0.05f + u * 0.17f, masthead, w * 0.94f)
            text(line(3), w * 0.95f, h * 0.05f + u * 0.23f, shadowed(SANS, u * 0.025f, Color.WHITE, Paint.Align.RIGHT), w * 0.4f)
            fun column(value: String, x: Float, y: Float, align: Paint.Align, color: Int) {
                val paint = shadowed(SERIF_BOLD, u * 0.048f, color, align)
                wrap(value.uppercase(), paint, w * 0.36f).take(4).forEachIndexed { i, part ->
                    text(part, x, y + i * u * 0.058f, Paint(paint), w * 0.4f)
                }
            }
            column(line(1), w * 0.05f, h * 0.34f, Paint.Align.LEFT, yellow)
            column(line(2), w * 0.95f, h * 0.76f, Paint.Align.RIGHT, Color.WHITE)
        }

        // --- Prints ---

        private fun photoBooth() {
            canvas.drawColor(Color.rgb(32, 32, 32))
            val paper = Color.rgb(246, 243, 234)
            val mono = ColorMatrix().apply { setSaturation(1f - amount) }
            val shots = listOf(Triple(1f, 0.5f, 0.45f), Triple(1.35f, 0.4f, 0.42f), Triple(1.7f, 0.62f, 0.4f), Triple(1.2f, 0.55f, 0.45f))
            val ink = type(MONO_BOLD, u * 0.032f, Color.rgb(34, 34, 34))
            if (wide) {
                // A strip lying on its side.
                val gap = w * 0.012f
                val fw = (w * 0.94f - gap * 3) / 4
                val fh = min(fw * 1.2f, h * 0.7f)
                val top = (h - fh) / 2 - h * 0.04f
                rect(w * 0.015f, top - gap * 2, w * 0.985f, top + fh + h * 0.12f, paper)
                shots.forEachIndexed { i, (zoom, fx, fy) ->
                    val left = w * 0.03f + i * (fw + gap)
                    place(RectF(left, top, left + fw, top + fh), zoom, fx, fy, mono)
                }
                text(line(0), w / 2, top + fh + h * 0.075f, ink)
            } else {
                val fw = w * 0.42f
                val left = (w - fw) / 2
                val fh = h * 0.2f
                rect(left - w * 0.03f, h * 0.015f, left + fw + w * 0.03f, h * 0.985f, paper)
                shots.forEachIndexed { i, (zoom, fx, fy) ->
                    val top = h * 0.035f + i * (fh + h * 0.014f)
                    place(RectF(left, top, left + fw, top + fh), zoom, fx, fy, mono)
                }
                text(line(0), w / 2, h * 0.955f, ink, fw)
            }
        }

        private fun filmStrip() {
            canvas.drawColor(Color.rgb(12, 11, 10))
            // The perforations run along the long edges.
            val band = 0.11f * min(w, h)
            val long = max(w, h)
            if (wide) place(RectF(w * 0.035f, band, w * 0.965f, h - band))
            else place(RectF(band, h * 0.035f, w - band, h * 0.965f))
            fill.color = Color.rgb(233, 228, 216)
            val short = min(w, h)
            var at = long * 0.015f
            while (at < long) {
                for (side in floatArrayOf(short * 0.025f, short * 0.925f)) {
                    val hole =
                        if (wide) RectF(at, side, at + long * 0.032f, side + short * 0.05f)
                        else RectF(side, at, side + short * 0.05f, at + long * 0.032f)
                    canvas.drawRoundRect(hole, short * 0.008f, short * 0.008f, fill)
                }
                at += long / 16
            }
            val print = type(MONO_BOLD, short * 0.026f, Color.rgb(255, 165, 58))
            canvas.save()
            if (!wide) canvas.rotate(-90f, short * 0.095f, h / 2)
            text(line(0), if (wide) w / 2 else short * 0.095f, if (wide) short * 0.1f else h / 2, print, long * 0.8f)
            canvas.restore()
        }

        private fun threeShot() {
            canvas.drawColor(Color.BLACK)
            val gap = 0.012f * max(w, h)
            val shots = listOf(Triple(1f, 0.5f, 0.5f), Triple(1.8f, 0.5f, 0.42f), Triple(3f, 0.45f, 0.4f))
            shots.forEachIndexed { i, (zoom, fx, fy) ->
                val panel = if (wide) {
                    val pw = (w - 4 * gap) / 3
                    RectF(gap + i * (pw + gap), gap, gap + i * (pw + gap) + pw, h - gap)
                } else {
                    val ph = (h - 4 * gap) / 3
                    RectF(gap, gap + i * (ph + gap), w - gap, gap + i * (ph + gap) + ph)
                }
                place(panel, zoom, fx, fy)
                val size = u * (0.025f + 0.024f * amount)
                val paint = type(SANS, size, Color.rgb(255, 227, 77))
                val edge = Paint(paint).apply {
                    style = Paint.Style.STROKE
                    strokeWidth = size * 0.18f
                    strokeJoin = Paint.Join.ROUND
                    color = 0xCC000000.toInt()
                }
                wrap(line(i), paint, panel.width() * 0.9f).asReversed().forEachIndexed { row, part ->
                    val y = panel.bottom - size * 0.6f - row * size * 1.25f
                    text(part, panel.centerX(), y, Paint(edge), panel.width() * 0.92f)
                    text(part, panel.centerX(), y, Paint(paint), panel.width() * 0.92f)
                }
            }
        }

        // --- Collectibles ---

        private fun stamp() {
            val backing = Color.rgb(44, 51, 56)
            canvas.drawColor(backing)
            val card = RectF(w * 0.08f, h * 0.08f, w * 0.92f, h * 0.92f)
            rect(card.left, card.top, card.right, card.bottom, Color.rgb(245, 240, 225))
            fill.color = backing
            val radius = u * 0.018f
            val across = max(4, (card.width() / (u * 0.047f)).roundToInt())
            val down = max(4, (card.height() / (u * 0.047f)).roundToInt())
            for (i in 0..across) {
                val x = card.left + card.width() * i / across
                canvas.drawCircle(x, card.top, radius, fill)
                canvas.drawCircle(x, card.bottom, radius, fill)
            }
            for (i in 0..down) {
                val y = card.top + card.height() * i / down
                canvas.drawCircle(card.left, y, radius, fill)
                canvas.drawCircle(card.right, y, radius, fill)
            }
            val cw = card.width()
            val ch = card.height()
            place(
                RectF(card.left + cw * 0.08f, card.top + ch * 0.06f, card.right - cw * 0.08f, card.top + ch * 0.86f),
                filter = sepia(0.6f * amount),
            )
            val ink = Color.rgb(51, 41, 28)
            val baseline = card.top + ch * 0.94f
            text(line(0).uppercase(), card.left + cw * 0.08f, baseline, type(SERIF_BOLD, u * 0.045f, ink, Paint.Align.LEFT), cw * 0.6f)
            text(line(1), card.right - cw * 0.08f, baseline, type(SERIF_BOLD, u * 0.055f, ink, Paint.Align.RIGHT), cw * 0.2f)

            val mark = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeWidth = u * 0.005f
                color = 0xCC1A1A1A.toInt()
            }
            canvas.save()
            canvas.translate(card.right - u * 0.2f, card.top + u * 0.17f)
            canvas.rotate(-12f)
            canvas.drawCircle(0f, 0f, u * 0.12f, mark)
            canvas.drawCircle(0f, 0f, u * 0.092f, mark)
            text(line(2), 0f, u * 0.011f, type(SANS_BOLD, u * 0.028f, 0xFF1A1A1A.toInt()), u * 0.17f)
            for (row in -2..2) {
                val wave = Path()
                for (step in 0..20) {
                    val x = u * 0.12f + step * u * 0.009f
                    val y = row * u * 0.028f + sin(step.toFloat()) * u * 0.008f
                    if (step == 0) wave.moveTo(x, y) else wave.lineTo(x, y)
                }
                canvas.drawPath(wave, mark)
            }
            canvas.restore()
        }

        private fun album() {
            canvas.drawColor(Color.rgb(22, 22, 22))
            val side = min(h * 0.74f, w * 0.72f)
            // The record shows by at most 44% of its width; the pair is centred.
            val left = if (wide) (w - side * 1.3f) / 2 else w * 0.04f
            val top = (h - side) / 2
            val cx = left + side * (0.7f + 0.15f * amount)
            val cy = h / 2
            val reach = min(side * 0.46f, w - cx - u * 0.01f)
            fill.color = Color.rgb(5, 5, 5)
            canvas.drawCircle(cx, cy, reach, fill)
            val groove = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeWidth = side * 0.002f
                color = 0x22FFFFFF
            }
            var r = reach * 0.4f
            while (r < reach * 0.97f) {
                canvas.drawCircle(cx, cy, r, groove)
                r += side * 0.012f
            }
            fill.color = Color.rgb(232, 72, 44)
            canvas.drawCircle(cx, cy, reach * 0.28f, fill)
            val sleeve = RectF(left, top, left + side, top + side)
            fill.color = Color.BLACK
            fill.setShadowLayer(side * 0.05f, 0f, 0f, 0xCC000000.toInt())
            canvas.drawRect(sleeve, fill)
            fill.clearShadowLayer()
            place(sleeve)
            text(line(0).uppercase(), left, top - u * 0.035f, type(SANS_BOLD, u * 0.075f, Color.WHITE, Paint.Align.LEFT), w - left * 2)
            text(line(1), left, sleeve.bottom + u * 0.07f, type(SERIF, u * 0.042f, Color.rgb(187, 187, 187), Paint.Align.LEFT), w - left * 2)
        }

        // --- Light and film ---

        private fun lightLeak() {
            base()
            val reach = max(w, h * 0.8f)
            fun glow(x: Float, y: Float, radius: Float, red: Int, green: Int, blue: Int) {
                val paint = Paint().apply {
                    xfermode = PorterDuffXfermode(PorterDuff.Mode.SCREEN)
                    shader = RadialGradient(
                        x * w, y * h, radius * reach,
                        Color.argb((amount * 255).toInt(), red, green, blue), Color.argb(0, red, green, blue),
                        Shader.TileMode.CLAMP,
                    )
                }
                canvas.drawRect(0f, 0f, w, h, paint)
            }
            glow(0f, 0.15f, 0.9f, 255, 90, 20)
            glow(0.1f, 0.55f, 0.55f, 255, 30, 60)
            glow(1f, 0.02f, 0.6f, 255, 190, 60)
        }

        private fun disposable() {
            base()
            val grain = Grain(seed = 7, strength = 40f * amount)
            perRow { row, y ->
                for (x in row.indices) {
                    val p = row[x]
                    val n = grain.at(x, y)
                    row[x] = rgb(
                        Color.red(p) * (1 + 0.06f * amount) + 18 * amount + n,
                        Color.green(p) + 12 * amount + n,
                        Color.blue(p) * (1 - 0.1f * amount) + 14 * amount + n,
                    )
                }
            }
            val stamp = type(MONO_BOLD, u * 0.055f, Color.rgb(255, 154, 46), Paint.Align.RIGHT).apply {
                setShadowLayer(u * 0.015f, 0f, 0f, 0xFFFF5A00.toInt())
            }
            text(line(0), w - u * 0.07f, h - u * 0.075f, stamp)
        }

        private fun cyanotype() {
            base()
            val grain = Grain(seed = 9, strength = 22f)
            perRow { row, y ->
                for (x in row.indices) {
                    val p = row[x]
                    val l = 0.2126f * Color.red(p) + 0.7152f * Color.green(p) + 0.0722f * Color.blue(p)
                    val t = ((l / 255f - 0.5f) * 1.15f + 0.5f).coerceIn(0f, 1f)
                    val n = grain.at(x, y)
                    row[x] = rgb(
                        Color.red(p) * (1 - amount) + (14 + t * 222 + n) * amount,
                        Color.green(p) * (1 - amount) + (44 + t * 196 + n) * amount,
                        Color.blue(p) * (1 - amount) + (92 + t * 138 + n) * amount,
                    )
                }
            }
            // A hand-brushed paper edge.
            val random = Random(9)
            val brush = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeJoin = Paint.Join.ROUND
                color = Color.rgb(238, 232, 216)
            }
            for (pass in 0 until 4) {
                brush.strokeWidth = u * (0.035f - pass * 0.006f)
                brush.alpha = if (pass == 0) 255 else 128
                val m = u * (0.02f + pass * 0.006f)
                fun jitter() = random.nextFloat() * u * 0.013f
                val edge = Path()
                edge.moveTo(0f, m + jitter())
                for (i in 1..40) edge.lineTo(i / 40f * w, m + jitter())
                for (i in 0..40) edge.lineTo(w - m - jitter(), i / 40f * h)
                for (i in 40 downTo 0) edge.lineTo(i / 40f * w, h - m - jitter())
                for (i in 40 downTo 0) edge.lineTo(m + jitter(), i / 40f * h)
                edge.close()
                canvas.drawPath(edge, brush)
            }
        }

        private fun glasses() {
            base()
            val shift = (w * 0.025f * amount).roundToInt()
            split(shift)
        }

        private fun vhs() {
            // A tape holds little detail: shrink and enlarge again.
            val soft = Bitmap.createScaledBitmap(
                photo, max(2, (w / (1f + 1.8f * amount * w / 600f)).roundToInt()), max(2, (h / (1f + 1.8f * amount * w / 600f)).roundToInt()), true,
            )
            val tone = ColorMatrix().apply { setSaturation(1f + 0.5f * amount) }
            val contrast = 1f - 0.12f * amount
            val lift = 128f * (1f - contrast)
            tone.postConcat(
                ColorMatrix(
                    floatArrayOf(
                        contrast, 0f, 0f, 0f, lift,
                        0f, contrast, 0f, 0f, lift,
                        0f, 0f, contrast, 0f, lift,
                        0f, 0f, 0f, 1f, 0f,
                    ),
                ),
            )
            canvas.drawBitmap(soft, null, RectF(0f, 0f, w, h), filtered(tone))
            if (soft !== photo) soft.recycle()
            split((w * 0.013f * amount).roundToInt())

            val pitch = h / 187f
            var y = 0f
            while (y < h) {
                rect(0f, y, w, y + pitch / 2, Color.argb((72 * amount).toInt(), 0, 0, 0))
                y += pitch
            }
            val random = Random(5)
            val copy = result.copy(Bitmap.Config.ARGB_8888, false)
            repeat(4) {
                val top = (h * (0.78f + random.nextFloat() * 0.2f)).toInt()
                val height = max(1, (h * (0.004f + random.nextFloat() * 0.018f)).toInt())
                val dx = (random.nextFloat() - 0.5f) * w * 0.1f * amount
                val source = Rect(0, top, copy.width, min(copy.height, top + height))
                canvas.drawBitmap(copy, source, RectF(dx, top.toFloat(), dx + w, source.bottom.toFloat()), bitmapPaint)
            }
            copy.recycle()

            fun osd(align: Paint.Align) = type(MONO_BOLD, u * 0.048f, Color.WHITE, align).apply {
                setShadowLayer(u * 0.007f, 0f, 0f, Color.BLACK)
            }
            text("PLAY ▶", w * 0.07f, u * 0.1f, osd(Paint.Align.LEFT))
            text("SP", w * 0.93f, u * 0.1f, osd(Paint.Align.RIGHT))
            text(line(0), w * 0.07f, h - u * 0.08f, osd(Paint.Align.LEFT))
        }

        // --- Pixel work, a row at a time so large exports need no second copy ---

        private fun perRow(change: (IntArray, Int) -> Unit) {
            val row = IntArray(result.width)
            for (y in 0 until result.height) {
                result.getPixels(row, 0, row.size, 0, y, row.size, 1)
                change(row, y)
                result.setPixels(row, 0, row.size, 0, y, row.size, 1)
            }
        }

        /** Moves red one way and leaves green and blue the other. */
        private fun split(shift: Int) {
            if (shift == 0) return
            val source = IntArray(result.width)
            perRow { row, _ ->
                row.copyInto(source)
                val last = row.size - 1
                for (x in row.indices) {
                    val red = source[min(last, x + shift)]
                    val rest = source[max(0, x - shift)]
                    row[x] = (rest and 0xFF00FFFF.toInt()) or (red and 0x00FF0000)
                }
            }
        }

        /** Fixed noise on a grid tied to the picture, not to its pixel count. */
        private inner class Grain(seed: Long, strength: Float) {
            private val random = Random(seed)
            private val values = FloatArray(SIZE * SIZE) { (random.nextFloat() - 0.5f) * strength }
            private val scale = min(1f, GRAIN_EDGE / max(w, h))

            fun at(x: Int, y: Int): Float =
                values[((y * scale).toInt() and (SIZE - 1)) * SIZE + ((x * scale).toInt() and (SIZE - 1))]
        }

        private fun rgb(r: Float, g: Float, b: Float): Int = Color.rgb(
            r.toInt().coerceIn(0, 255), g.toInt().coerceIn(0, 255), b.toInt().coerceIn(0, 255),
        )

        /** Blends toward a warm monochrome. */
        private fun sepia(amount: Float): ColorMatrix {
            val keep = 1f - amount
            return ColorMatrix(
                floatArrayOf(
                    0.393f * amount + keep, 0.769f * amount, 0.189f * amount, 0f, 0f,
                    0.349f * amount, 0.686f * amount + keep, 0.168f * amount, 0f, 0f,
                    0.272f * amount, 0.534f * amount, 0.131f * amount + keep, 0f, 0f,
                    0f, 0f, 0f, 1f, 0f,
                ),
            )
        }
    }

    private const val SIZE = 512
    private const val GRAIN_EDGE = 1400f
}
