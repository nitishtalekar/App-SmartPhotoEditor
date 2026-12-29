package com.smartphotoeditor.editor

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.smartphotoeditor.AppContainer
import com.smartphotoeditor.data.Project
import com.smartphotoeditor.imaging.PhotoSource
import com.smartphotoeditor.model.EditHistory
import com.smartphotoeditor.model.EditState
import com.smartphotoeditor.model.PixelSize
import com.smartphotoeditor.render.PreviewEngine
import com.smartphotoeditor.render.PreviewImage
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

enum class Tool(val label: String) {
    CROP("Crop"), LIGHT("Light"), COLOR("Color"), EFFECTS("Effects"), DETAIL("Detail"), CURVE("Curve"), MIX("Mix")
}

data class EditorUiState(
    val loading: Boolean = true,
    val loadError: String? = null,
    val project: Project? = null,
    val uprightSize: PixelSize? = null,
    val history: EditHistory = EditHistory(),
    /** The value under the user's finger; not yet part of history. */
    val draft: EditState? = null,
) {
    val edit: EditState get() = draft ?: history.present
}

/** Holds editing state. Every change, manual or (later) automatic, goes through [preview] or [apply]. */
class EditorViewModel(private val projectId: String, private val app: AppContainer) : ViewModel() {
    private val _state = MutableStateFlow(EditorUiState())
    val state: StateFlow<EditorUiState> = _state.asStateFlow()
    val engine = PreviewEngine()
    private var proxy: PreviewImage? = null

    init {
        load()
    }

    private fun load() {
        viewModelScope.launch {
            try {
                val project = app.projects.find(projectId) ?: return@launch fail("This project no longer exists.")
                val edit = project.edit
                    ?: return@launch fail("The saved edits for this project cannot be read. They have been left untouched.")
                val (source, image) = withContext(Dispatchers.IO) {
                    val source = PhotoSource.open(project.original)
                    source to PreviewImage(
                        source.decodeProxy(PreviewEngine.FULL_EDGE), source.exifOrientation, source.toneBase(),
                    )
                }
                proxy = image
                engine.setImage(image)
                _state.update {
                    it.copy(loading = false, project = project, uprightSize = source.uprightSize, history = EditHistory(edit))
                }
            } catch (e: IOException) {
                fail(e.message ?: "The photo could not be opened.")
            } catch (e: OutOfMemoryError) {
                fail("Not enough memory to open this photo.")
            }
        }
    }

    private fun fail(message: String) = _state.update { it.copy(loading = false, loadError = message) }

    /** Shows [change] without recording it, for use while a gesture is in progress. */
    fun preview(change: (EditState) -> EditState) = _state.update { it.copy(draft = change(it.edit)) }

    /** Records the current draft as one undoable step. */
    fun commit() {
        _state.update { s -> s.draft?.let { s.copy(history = s.history.commit(it), draft = null) } ?: s }
        save()
    }

    fun apply(change: (EditState) -> EditState) {
        preview(change)
        commit()
    }

    fun undo() {
        _state.update { it.copy(history = it.history.undo(), draft = null) }
        save()
    }

    fun redo() {
        _state.update { it.copy(history = it.history.redo(), draft = null) }
        save()
    }

    private fun save() {
        val s = _state.value
        if (s.project != null) app.saver.saveEdit(projectId, s.history.present)
    }

    /** Called when the editor is left or backgrounded. */
    fun saveThumbnail() {
        val s = _state.value
        val project = s.project ?: return
        app.saver.updateThumbnail(project, s.history.present)
    }

    override fun onCleared() {
        saveThumbnail()
        engine.close()
    }
}
