package com.smartphotoeditor

import android.graphics.Bitmap
import android.util.Log
import com.smartphotoeditor.data.Project
import com.smartphotoeditor.data.ProjectRepository
import com.smartphotoeditor.data.SuggestionStore
import com.smartphotoeditor.imaging.PhotoSource
import com.smartphotoeditor.model.EditState
import com.smartphotoeditor.model.recommend.SmartSession
import com.smartphotoeditor.render.OfflineRenderer
import java.io.File
import java.io.IOException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Writes that must finish even if the user has already left the editor, so they run in an
 * application-lifetime scope. The mutexes keep them in the order they were requested.
 */
class ProjectSaver(private val repository: ProjectRepository, private val suggestions: SuggestionStore) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val editLock = Mutex()
    private val thumbnailLock = Mutex()
    private val _thumbnailVersion = MutableStateFlow(0)

    /** Bumped after every thumbnail write, so a library already on screen reloads them. */
    val thumbnailVersion: StateFlow<Int> = _thumbnailVersion.asStateFlow()

    fun saveEdit(id: String, edit: EditState) {
        scope.launch { editLock.withLock { repository.saveEdit(id, edit) } }
    }

    fun saveSuggestions(original: File, session: SmartSession) {
        scope.launch { suggestions.write(original, session) }
    }

    fun updateThumbnail(project: Project, edit: EditState) {
        scope.launch { writeThumbnail(project.original, project.thumbnail, edit) }
    }

    /** A failed thumbnail is cosmetic: it is logged and the previous one is kept. */
    suspend fun writeThumbnail(original: File, target: File, edit: EditState) = thumbnailLock.withLock {
        try {
            val source = PhotoSource.open(original)
            val bitmap = OfflineRenderer().render(source, edit, longEdge = 480)
            val partial = File(target.path + ".part")
            partial.outputStream().use { bitmap.compress(Bitmap.CompressFormat.JPEG, 88, it) }
            bitmap.recycle()
            if (partial.renameTo(target)) _thumbnailVersion.update { it + 1 }
            else Log.w("ProjectSaver", "Could not replace thumbnail")
        } catch (e: IOException) {
            Log.w("ProjectSaver", "Thumbnail failed", e)
        } catch (e: IllegalStateException) {
            Log.w("ProjectSaver", "Thumbnail rendering failed", e)
        }
    }
}
