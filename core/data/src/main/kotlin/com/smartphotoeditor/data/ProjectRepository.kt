package com.smartphotoeditor.data

import android.content.Context
import com.smartphotoeditor.model.EditState
import java.io.File
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerializationException

/** [edit] is null when the stored edit cannot be read, so it is never silently overwritten. */
data class Project(
    val id: String,
    val name: String,
    val createdAt: Long,
    val updatedAt: Long,
    val original: File,
    val thumbnail: File,
    val edit: EditState?,
)

/**
 * Projects live in two places: a row in Room, and a folder holding the private copy of the
 * original and the thumbnail. One instance per process.
 */
class ProjectRepository(context: Context, databaseName: String = "projects.db") {
    private val database = ProjectDatabase.open(context.applicationContext, databaseName)
    private val dao = database.projects()
    private val root = File(context.filesDir, "projects")

    val projects: Flow<List<Project>> = dao.observeAll().map { rows -> rows.map(::toProject) }

    fun newId(): String = UUID.randomUUID().toString()

    fun directory(id: String): File = File(root, id)

    suspend fun create(id: String, name: String, original: File) {
        require(original.parentFile == directory(id)) { "The original must be inside the project folder" }
        val now = System.currentTimeMillis()
        dao.insert(ProjectEntity(id, name, now, now, original.name, EditState().toJson()))
    }

    suspend fun find(id: String): Project? = dao.find(id)?.let(::toProject)

    suspend fun saveEdit(id: String, edit: EditState) = dao.updateEdit(id, edit.toJson(), System.currentTimeMillis())

    suspend fun rename(id: String, name: String) {
        val clean = name.trim().take(80)
        if (clean.isNotEmpty()) dao.rename(id, clean)
    }

    /** Removes the row and the app's private copy. The photo in the user's gallery is untouched. */
    suspend fun delete(id: String) {
        dao.delete(id)
        withContext(Dispatchers.IO) { directory(id).deleteRecursively() }
    }

    fun close() = database.close()

    private fun toProject(row: ProjectEntity): Project {
        val folder = directory(row.id)
        val edit = try {
            EditState.fromJson(row.editJson)
        } catch (e: SerializationException) {
            null
        } catch (e: IllegalArgumentException) {
            null
        }
        return Project(
            row.id, row.name, row.createdAt, row.updatedAt,
            File(folder, row.originalFile), File(folder, "thumbnail.jpg"), edit,
        )
    }
}
