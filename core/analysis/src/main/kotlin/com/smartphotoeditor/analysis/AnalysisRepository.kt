package com.smartphotoeditor.analysis

import com.smartphotoeditor.imaging.PhotoSource
import com.smartphotoeditor.model.AnalysisImage
import com.smartphotoeditor.model.ImageAnalyzer
import com.smartphotoeditor.model.analysis.ImageProfile
import java.io.File
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/**
 * Analyses each original once. The profile is cached beside it, so it is deleted with the
 * project, and is recomputed when the file or the algorithms change.
 */
class AnalysisRepository(private val analyzer: ImageAnalyzer<ImageProfile> = OpenCvImageAnalyzer()) {

    @Serializable
    private class Cached(val length: Long, val modified: Long, val profile: ImageProfile)

    private val json = Json { ignoreUnknownKeys = true }

    // One analysis at a time: each needs tens of megabytes.
    private val lock = Mutex()

    suspend fun profile(original: File): ImageProfile = lock.withLock {
        withContext(Dispatchers.IO) {
            val cache = File(original.parentFile, FILE_NAME)
            read(cache, original) ?: run {
                val image = load(original)
                ensureActive()
                analyzer.analyze(image).also { write(cache, original, it) }
            }
        }
    }

    private fun load(original: File): AnalysisImage {
        val source = PhotoSource.open(original)
        val bitmap = source.decodeUpright(DECODE_EDGE)
        val pixels = IntArray(bitmap.width * bitmap.height)
        bitmap.getPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
        val upright = source.uprightSize
        return AnalysisImage(bitmap.width, bitmap.height, pixels, upright.width, upright.height)
            .also { bitmap.recycle() }
    }

    private fun read(cache: File, original: File): ImageProfile? {
        if (!cache.isFile) return null
        val cached = try {
            json.decodeFromString<Cached>(cache.readText())
        } catch (e: SerializationException) {
            return null
        } catch (e: IllegalArgumentException) {
            return null
        } catch (e: IOException) {
            return null
        }
        return cached.profile.takeIf {
            it.version == ImageProfile.VERSION &&
                cached.length == original.length() && cached.modified == original.lastModified()
        }
    }

    /** The cache is an optimisation: failing to write it costs a recomputation, nothing more. */
    private fun write(cache: File, original: File, profile: ImageProfile) {
        try {
            val partial = File(cache.path + ".part")
            partial.writeText(json.encodeToString(Cached(original.length(), original.lastModified(), profile)))
            if (!partial.renameTo(cache)) partial.delete()
        } catch (e: IOException) {
            android.util.Log.w("AnalysisRepository", "Could not cache the analysis", e)
        }
    }

    companion object {
        const val FILE_NAME = "analysis.json"
        private const val DECODE_EDGE = 4096
    }
}
