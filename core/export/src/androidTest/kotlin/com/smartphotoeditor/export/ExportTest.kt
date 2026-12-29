package com.smartphotoeditor.export

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.net.Uri
import androidx.exifinterface.media.ExifInterface
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.smartphotoeditor.imaging.PhotoImporter
import com.smartphotoeditor.imaging.PhotoSource
import com.smartphotoeditor.imaging.UnsupportedImageException
import com.smartphotoeditor.model.EditState
import com.smartphotoeditor.model.ExportSpec
import com.smartphotoeditor.model.ImageFormat
import com.smartphotoeditor.model.MetadataPolicy
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ExportTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    private fun photo(): File {
        val file = File(context.filesDir, "camera.jpg")
        val bitmap = Bitmap.createBitmap(120, 80, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.GRAY) }
        file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.JPEG, 95, it) }
        ExifInterface(file).apply {
            setAttribute(ExifInterface.TAG_MAKE, "TestCam")
            setLatLong(12.5, 45.25)
            saveAttributes()
        }
        return file
    }

    private fun export(policy: MetadataPolicy, format: ImageFormat = ImageFormat.JPEG): File = runBlocking {
        PhotoExporter(context).export(
            PhotoSource.open(photo()), EditState(), ExportSpec(format = format, metadata = policy, fileName = "a/b"),
        )
    }

    @Test
    fun locationIsRemovedByDefaultPolicyAndCameraDataKept() {
        val exif = ExifInterface(export(MetadataPolicy.KEEP_WITHOUT_LOCATION))
        assertNull(exif.latLong)
        assertEquals("TestCam", exif.getAttribute(ExifInterface.TAG_MAKE))
    }

    @Test
    fun keepAllAndRemoveAll() {
        assertNotNull(ExifInterface(export(MetadataPolicy.KEEP_ALL)).latLong)
        val stripped = ExifInterface(export(MetadataPolicy.REMOVE_ALL))
        assertNull(stripped.latLong)
        assertNull(stripped.getAttribute(ExifInterface.TAG_MAKE))
    }

    @Test
    fun pngExportIsNamedSafelyAndDecodes() {
        val file = export(MetadataPolicy.KEEP_WITHOUT_LOCATION, ImageFormat.PNG)
        assertEquals("a_b.png", file.name)
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.path, bounds)
        assertEquals("image/png", bounds.outMimeType)
        assertEquals(120, bounds.outWidth)
    }

    @Test
    fun savingTwiceCreatesTwoGalleryEntries() = runBlocking {
        val exporter = PhotoExporter(context)
        val file = export(MetadataPolicy.REMOVE_ALL)
        val first = exporter.saveToGallery(file, ImageFormat.JPEG)
        val second = exporter.saveToGallery(file, ImageFormat.JPEG)
        try {
            assertFalse(first == second)
        } finally {
            context.contentResolver.delete(first, null, null)
            context.contentResolver.delete(second, null, null)
        }
    }

    @Test
    fun importCopiesAndRejectsNonImages() = runBlocking {
        val importer = PhotoImporter(context)
        val source = photo()
        val before = source.readBytes()
        val folder = File(context.filesDir, "import-ok")
        val imported = importer.import(Uri.fromFile(source), folder)
        assertEquals(before.size, imported.source.file.length().toInt())

        val text = File(context.filesDir, "notes.jpg").apply { writeText("not a picture") }
        val bad = File(context.filesDir, "import-bad")
        assertThrows(UnsupportedImageException::class.java) {
            runBlocking { importer.import(Uri.fromFile(text), bad) }
        }
        assertFalse(bad.exists())
        folder.deleteRecursively()
        Unit
    }
}
