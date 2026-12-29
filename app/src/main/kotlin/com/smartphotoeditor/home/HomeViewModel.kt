package com.smartphotoeditor.home

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.smartphotoeditor.AppContainer
import com.smartphotoeditor.data.Project
import com.smartphotoeditor.model.EditState
import java.io.File
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/** [projects] is null until the first database read completes. */
class HomeViewModel(private val app: AppContainer) : ViewModel() {
    val projects: StateFlow<List<Project>?> =
        app.projects.projects.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    val thumbnailVersion = app.saver.thumbnailVersion
    val importing = MutableStateFlow(false)
    val error = MutableStateFlow<String?>(null)

    private val opened = Channel<String>(Channel.BUFFERED)
    val openProject = opened.receiveAsFlow()

    fun import(uri: Uri) {
        if (importing.value) return
        importing.value = true
        viewModelScope.launch {
            val id = app.projects.newId()
            try {
                val imported = app.importer.import(uri, app.projects.directory(id))
                app.saver.writeThumbnail(imported.source.file, File(app.projects.directory(id), "thumbnail.jpg"), EditState())
                app.projects.create(id, projectName(imported.displayName), imported.source.file)
                opened.send(id)
            } catch (e: IOException) {
                error.value = e.message ?: "The photo could not be imported."
            } catch (e: SecurityException) {
                error.value = "Access to that photo was refused."
            } catch (e: OutOfMemoryError) {
                error.value = "Not enough memory to import this photo."
            } finally {
                importing.value = false
            }
        }
    }

    /** The photo picker reports a bare media id as the file name, which means nothing to anyone. */
    private fun projectName(fileName: String): String =
        if (fileName.any { !it.isDigit() }) fileName
        else "Photo " + SimpleDateFormat("d MMM, HH.mm", Locale.getDefault()).format(Date())

    fun rename(id: String, name: String) {
        viewModelScope.launch { app.projects.rename(id, name) }
    }

    fun delete(id: String) {
        viewModelScope.launch { app.projects.delete(id) }
    }
}
