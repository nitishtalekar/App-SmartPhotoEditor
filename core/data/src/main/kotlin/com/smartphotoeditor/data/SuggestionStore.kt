package com.smartphotoeditor.data

import android.util.Log
import com.smartphotoeditor.model.analysis.ImageProfile
import com.smartphotoeditor.model.recommend.AdaptiveRecommender
import com.smartphotoeditor.model.recommend.SavedSuggestions
import com.smartphotoeditor.model.recommend.SmartSession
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
 * Keeps a photo's suggestions and choices beside its original, so they are deleted with the
 * project. A file from an older engine or analysis version is ignored.
 */
class SuggestionStore {

    private val json = Json { ignoreUnknownKeys = true }
    private val lock = Mutex()

    private fun file(original: File) = File(original.parentFile, FILE_NAME)

    suspend fun read(original: File): SmartSession? = lock.withLock {
        withContext(Dispatchers.IO) {
            val file = file(original)
            if (!file.exists()) return@withContext null
            try {
                json.decodeFromString<SavedSuggestions>(file.readText())
                    .takeIf { it.engine == AdaptiveRecommender.VERSION && it.analysis == ImageProfile.VERSION }
                    ?.session
            } catch (e: IOException) {
                Log.w(TAG, "Saved suggestions could not be read", e)
                null
            } catch (e: SerializationException) {
                Log.w(TAG, "Saved suggestions are unreadable", e)
                null
            } catch (e: IllegalArgumentException) {
                Log.w(TAG, "Saved suggestions are unreadable", e)
                null
            }
        }
    }

    suspend fun write(original: File, session: SmartSession) = lock.withLock {
        withContext(Dispatchers.IO) {
            // The project may have been deleted while this was waiting.
            if (!original.exists()) return@withContext
            try {
                val target = file(original)
                val partial = File(target.path + ".part")
                partial.writeText(
                    json.encodeToString(SavedSuggestions(AdaptiveRecommender.VERSION, ImageProfile.VERSION, session)),
                )
                if (!partial.renameTo(target)) Log.w(TAG, "Could not save suggestions")
            } catch (e: IOException) {
                Log.w(TAG, "Could not save suggestions", e)
            }
        }
    }

    suspend fun delete(original: File) = lock.withLock {
        withContext(Dispatchers.IO) {
            file(original).delete()
            Unit
        }
    }

    private companion object {
        const val FILE_NAME = "suggestions.json"
        const val TAG = "SuggestionStore"
    }
}
