package com.smartphotoeditor.export

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.annotation.TargetApi
import com.smartphotoeditor.imaging.ExifMetadata
import com.smartphotoeditor.imaging.PhotoSource
import com.smartphotoeditor.model.EditState
import com.smartphotoeditor.model.ExportSpec
import com.smartphotoeditor.model.FileNames
import com.smartphotoeditor.model.ImageFormat
import com.smartphotoeditor.render.OfflineRenderer
import java.io.File
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/**
 * Exports always start from the original, so a photo is compressed exactly once.
 * The result goes to a private file first; saving to the gallery never overwrites anything.
 */
class PhotoExporter(private val context: Context, private val renderer: OfflineRenderer = OfflineRenderer()) {

    private val directory get() = File(context.cacheDir, DIRECTORY)

    /** Renders and encodes into the app's cache. The previous export there is removed. */
    suspend fun export(source: PhotoSource, edit: EditState, spec: ExportSpec): File {
        val bitmap = renderer.render(source, edit, spec.longEdge)
        return withContext(Dispatchers.IO) {
            directory.deleteRecursively()
            if (!directory.mkdirs()) throw IOException("Could not prepare the export folder.")
            val file = File(directory, "${FileNames.sanitize(spec.fileName)}.${spec.format.extension}")
            var complete = false
            try {
                val format = if (spec.format == ImageFormat.PNG) Bitmap.CompressFormat.PNG else Bitmap.CompressFormat.JPEG
                file.outputStream().use { out ->
                    if (!bitmap.compress(format, spec.jpegQuality.coerceIn(1, 100), out)) {
                        throw IOException("The image could not be encoded.")
                    }
                }
                ensureActive()
                ExifMetadata.apply(source.file, file, spec.metadata)
                complete = true
                file
            } finally {
                bitmap.recycle()
                if (!complete) file.delete()
            }
        }
    }

    /**
     * Copies an exported file into Pictures/SmartPhotoEditor. Below Android 10 the caller must
     * already hold WRITE_EXTERNAL_STORAGE. Returns the gallery URI.
     */
    suspend fun saveToGallery(file: File, format: ImageFormat): Uri = withContext(Dispatchers.IO) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) saveScoped(file, format) else saveLegacy(file, format)
    }

    @TargetApi(Build.VERSION_CODES.Q)
    private fun saveScoped(file: File, format: ImageFormat): Uri {
        val resolver = context.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, file.name)
            put(MediaStore.Images.Media.MIME_TYPE, format.mimeType)
            put(MediaStore.Images.Media.RELATIVE_PATH, "${Environment.DIRECTORY_PICTURES}/$ALBUM")
            put(MediaStore.Images.Media.IS_PENDING, 1)
        }
        val uri = resolver.insert(MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY), values)
            ?: throw IOException("The gallery did not accept the photo.")
        var complete = false
        try {
            val out = resolver.openOutputStream(uri) ?: throw IOException("The gallery file could not be written.")
            out.use { stream -> file.inputStream().use { it.copyTo(stream) } }
            resolver.update(uri, ContentValues().apply { put(MediaStore.Images.Media.IS_PENDING, 0) }, null, null)
            complete = true
            return uri
        } finally {
            if (!complete) resolver.delete(uri, null, null)
        }
    }

    private fun saveLegacy(file: File, format: ImageFormat): Uri {
        @Suppress("DEPRECATION")
        val album = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES), ALBUM)
        if (!album.isDirectory && !album.mkdirs()) throw IOException("Could not create the album folder.")
        var target = File(album, file.name)
        var n = 1
        while (target.exists()) target = File(album, "${file.nameWithoutExtension} (${n++}).${file.extension}")
        file.copyTo(target)
        MediaScannerConnection.scanFile(context, arrayOf(target.path), arrayOf(format.mimeType), null)
        return Uri.fromFile(target)
    }

    companion object {
        /** Cache subfolder that the app's FileProvider exposes for sharing. */
        const val DIRECTORY = "exports"
        const val ALBUM = "SmartPhotoEditor"
    }
}
