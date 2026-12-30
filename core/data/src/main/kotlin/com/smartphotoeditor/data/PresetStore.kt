package com.smartphotoeditor.data

import android.content.Context
import android.util.Log
import com.smartphotoeditor.model.grade.GradeStyle
import java.io.File
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerializationException
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/**
 * The user's own grading styles, in one file. A file that cannot be read is left where it is
 * and nothing is saved over it.
 */
class PresetStore(private val file: File) {

    constructor(context: Context) : this(File(context.filesDir, "presets.json"))

    private val json = Json { ignoreUnknownKeys = true }
    private val lock = Mutex()

    suspend fun read(): List<GradeStyle> = lock.withLock { withContext(Dispatchers.IO) { load().orEmpty() } }

    /** Adds [style], replacing one with the same id. Returns null if it could not be saved. */
    suspend fun save(style: GradeStyle): List<GradeStyle>? = change { list -> list.filterNot { it.id == style.id } + style }

    suspend fun delete(id: String): List<GradeStyle>? = change { list -> list.filterNot { it.id == id } }

    private suspend fun change(block: (List<GradeStyle>) -> List<GradeStyle>): List<GradeStyle>? = lock.withLock {
        withContext(Dispatchers.IO) {
            val next = block(load() ?: return@withContext null)
            try {
                val partial = File(file.path + ".part")
                partial.writeText(json.encodeToString(next))
                if (partial.renameTo(file)) next else null
            } catch (e: IOException) {
                Log.w(TAG, "Could not save presets", e)
                null
            }
        }
    }

    /** Null when a file exists but cannot be read. */
    private fun load(): List<GradeStyle>? {
        if (!file.exists()) return emptyList()
        return try {
            json.decodeFromString<List<GradeStyle>>(file.readText())
        } catch (e: IOException) {
            Log.w(TAG, "Could not read presets", e)
            null
        } catch (e: SerializationException) {
            Log.w(TAG, "Presets are unreadable", e)
            null
        } catch (e: IllegalArgumentException) {
            Log.w(TAG, "Presets are unreadable", e)
            null
        }
    }

    private companion object {
        const val TAG = "PresetStore"
    }
}
