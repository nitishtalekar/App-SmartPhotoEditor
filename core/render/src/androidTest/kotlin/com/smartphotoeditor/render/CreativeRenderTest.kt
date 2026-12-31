package com.smartphotoeditor.render

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.smartphotoeditor.imaging.PhotoSource
import com.smartphotoeditor.model.Creative
import com.smartphotoeditor.model.CreativeStyle
import com.smartphotoeditor.model.EditState
import java.io.File
import java.time.LocalDate
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Every creative effect, on a tall and a wide picture. */
@RunWith(AndroidJUnit4::class)
class CreativeRenderTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    private fun picture(width: Int, height: Int): Bitmap {
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val paint = Paint()
        for (y in 0 until height step 40) for (x in 0 until width step 40) {
            paint.color = Color.rgb(x * 255 / width, y * 255 / height, (x + y) % 255)
            canvas.drawRect(x.toFloat(), y.toFloat(), x + 40f, y + 40f, paint)
        }
        return bitmap
    }

    private fun creative(style: CreativeStyle) = Creative(style, style.defaultLines(LocalDate.of(2026, 12, 31)))

    @Test
    fun everyStyleChangesThePictureAndKeepsItsSize() {
        // Pictures are kept in the app's files so they can be pulled and looked at.
        val out = File(context.filesDir, "creative").apply { mkdirs() }
        for ((shape, photo) in listOf("tall" to picture(600, 750), "wide" to picture(750, 500))) {
            for (style in CreativeStyle.entries) {
                val result = CreativeCompositor.compose(photo, creative(style))
                assertEquals(photo.width, result.width)
                assertEquals(photo.height, result.height)
                assertFalse("$style $shape", result.sameAs(photo))
                assertTrue("$style $shape", result.sameAs(CreativeCompositor.compose(photo, creative(style))))
                File(out, "${shape}_${style.name}.png").outputStream().use {
                    result.compress(Bitmap.CompressFormat.PNG, 100, it)
                }
            }
        }
    }

    @Test
    fun exportDrawsTheEffect() {
        val file = File(context.cacheDir, "creative_source.png")
        file.outputStream().use { picture(300, 400).compress(Bitmap.CompressFormat.PNG, 100, it) }
        val source = PhotoSource.open(file)
        val plain = runBlocking { OfflineRenderer().render(source, EditState()) }
        val styled = runBlocking {
            OfflineRenderer().render(source, EditState(creative = creative(CreativeStyle.FILM_STRIP)))
        }
        assertTrue(styled.sameAs(CreativeCompositor.compose(plain, creative(CreativeStyle.FILM_STRIP))))
    }
}
