package com.smartphotoeditor.imaging

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import java.io.File
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/** Copies a picked photo into app storage, so the project never depends on a temporary grant. */
class PhotoImporter(private val context: Context) {

    class Imported(val source: PhotoSource, val displayName: String)

    suspend fun import(uri: Uri, directory: File): Imported = withContext(Dispatchers.IO) {
        if (!directory.isDirectory && !directory.mkdirs()) throw IOException("Could not create the project folder.")
        val partial = File(directory, "original.part")
        var finished = false
        try {
            val input = context.contentResolver.openInputStream(uri) ?: throw IOException("The photo could not be opened.")
            input.use { stream ->
                partial.outputStream().use { out ->
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        ensureActive()
                        val read = stream.read(buffer)
                        if (read < 0) break
                        out.write(buffer, 0, read)
                    }
                }
            }
            val probe = PhotoSource.open(partial)
            val original = File(directory, if (probe.mimeType == "image/png") "original.png" else "original.jpg")
            if (!partial.renameTo(original)) throw IOException("Could not store the photo.")
            val source = PhotoSource.open(original)
            finished = true
            Imported(source, displayName(uri))
        } finally {
            if (!finished) directory.deleteRecursively()
        }
    }

    private fun displayName(uri: Uri): String {
        val name = context.contentResolver
            .query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
            ?.use { if (it.moveToFirst()) it.getString(0) else null }
        return name?.substringBeforeLast('.')?.takeIf { it.isNotBlank() } ?: "Untitled"
    }
}
