package com.smartphotoeditor.editor

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.smartphotoeditor.AppContainer
import com.smartphotoeditor.data.Project
import com.smartphotoeditor.imaging.PhotoSource
import com.smartphotoeditor.model.EditHistory
import com.smartphotoeditor.model.EditState
import com.smartphotoeditor.model.PixelSize
import com.smartphotoeditor.model.analysis.ImageProfile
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

/** The three jobs, and the read-only information about the photo that sits apart from them. */
enum class Section(val label: String) {
    ENHANCE("Enhance"), GRADE("Color"), ANALYSE("Analyse"), EDIT("Edit"), CREATIVE("Creative")
}

/** The manual tools inside [Section.EDIT]. */
enum class Tool(val label: String) {
    CROP("Crop"), LIGHT("Light"), COLOR("Color"), EFFECTS("Effects"), DETAIL("Detail"), CURVE("Curve"), MIX("Mix")
}

sealed interface AnalysisState {
    data object Idle : AnalysisState
    data object Running : AnalysisState
    data class Ready(val profile: ImageProfile) : AnalysisState
    data class Failed(val message: String) : AnalysisState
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
    val smart = SmartController(viewModelScope, app, this)
    val grading = GradeController(viewModelScope, app, this)
    val creative = CreativeController(viewModelScope, app, this)
    private val _analysis = MutableStateFlow<AnalysisState>(AnalysisState.Idle)
    val analysis: StateFlow<AnalysisState> = _analysis.asStateFlow()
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

    /** Analyses the original once it is first asked for; safe to call repeatedly, and to retry. */
    fun analyze() {
        val original = _state.value.project?.original ?: return
        val current = _analysis.value
        if (current is AnalysisState.Running || current is AnalysisState.Ready) return
        _analysis.value = AnalysisState.Running
        viewModelScope.launch {
            _analysis.value = try {
                AnalysisState.Ready(app.analysis.profile(original))
            } catch (e: IOException) {
                AnalysisState.Failed(e.message ?: "This photo could not be analysed.")
            } catch (e: OutOfMemoryError) {
                AnalysisState.Failed("Not enough memory to analyse this photo.")
            }
        }
    }

    /** Shows [change] without recording it, for use while a gesture is in progress. */
    fun preview(change: (EditState) -> EditState) = _state.update {
        var next = change(it.edit)
        // Moving a correction while they are switched off switches them back on, or nothing would show.
        val touched = next.adjustments != it.edit.adjustments || next.hsl != it.edit.hsl || next.curves != it.edit.curves
        if (touched && !next.correctionsEnabled) next = next.copy(correctionsEnabled = true)
        it.copy(draft = next)
    }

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
        smart.onHistoryMoved()
        save()
    }

    fun redo() {
        _state.update { it.copy(history = it.history.redo(), draft = null) }
        smart.onHistoryMoved()
        save()
    }

    fun resetAll() {
        smart.forget()
        apply { EditState() }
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
