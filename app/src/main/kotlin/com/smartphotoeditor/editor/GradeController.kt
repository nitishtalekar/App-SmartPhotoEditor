package com.smartphotoeditor.editor

import android.graphics.Bitmap
import android.util.Log
import com.smartphotoeditor.AppContainer
import com.smartphotoeditor.imaging.PhotoSource
import com.smartphotoeditor.model.EditState
import com.smartphotoeditor.model.grade.Adaptation
import com.smartphotoeditor.model.grade.Grade
import com.smartphotoeditor.model.grade.GradeAdapter
import com.smartphotoeditor.model.grade.GradeAdvisor
import com.smartphotoeditor.model.grade.GradeCatalog
import com.smartphotoeditor.model.grade.GradeStyle
import com.smartphotoeditor.model.grade.GradeSuggestion
import com.smartphotoeditor.model.grade.GradedCandidate
import com.smartphotoeditor.model.grade.PhotoTraits
import com.smartphotoeditor.model.recommend.Frame
import com.smartphotoeditor.render.ProxyRenderer
import java.io.IOException
import java.util.UUID
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class GradeUiState(
    val working: Boolean = false,
    val error: String? = null,
    /** What was measured on the photo as it is now; null until measured. */
    val adaptation: Adaptation? = null,
    val thumbnails: Map<String, Bitmap> = emptyMap(),
    val baseThumbnail: Bitmap? = null,
    val suggestions: List<GradeSuggestion> = emptyList(),
    val presets: List<GradeStyle> = emptyList(),
    /** Shown in the preview while a look or "ungraded" is held. */
    val peek: EditState? = null,
    /** The left side of the comparison divider. */
    val pinned: EditState? = null,
) {
    val styles: List<GradeStyle> get() = GradeCatalog.styles + presets
    fun style(id: String): GradeStyle? = styles.find { it.id == id }
}

/**
 * The creative layer of the open photo. Like suggestions, every change goes through the view
 * model, so grades are ordinary undoable edits.
 */
class GradeController(
    private val scope: CoroutineScope,
    private val app: AppContainer,
    private val editor: EditorViewModel,
) {
    private val _state = MutableStateFlow(GradeUiState())
    val state: StateFlow<GradeUiState> = _state.asStateFlow()

    private var job: Job? = null

    /** The ungraded edit the thumbnails were rendered from. */
    private var rendered: EditState? = null

    private val present: EditState get() = editor.state.value.history.present

    /** Renders every look on the photo as it stands. Does nothing if that has not changed. */
    fun refresh() {
        val file = editor.state.value.project?.original ?: return
        val base = present.copy(grade = null)
        if (rendered == base && _state.value.error == null) return
        rendered = base
        job?.cancel()
        _state.update { it.copy(working = true, error = null, suggestions = emptyList()) }
        job = scope.launch {
            try {
                val presets = app.presets.read()
                _state.update { it.copy(presets = presets) }
                val profile = app.analysis.profile(file)
                val source = withContext(Dispatchers.IO) { PhotoSource.open(file) }
                ProxyRenderer(source).use { renderer ->
                    val frame = renderer.frame(base, THUMBNAIL_EDGE)
                    val traits = withContext(Dispatchers.Default) { PhotoTraits.of(frame, profile) }
                    val adaptation = GradeAdapter.adapt(traits)
                    _state.update {
                        it.copy(adaptation = adaptation, baseThumbnail = frame.bitmap(), thumbnails = emptyMap())
                    }
                    val candidates = ArrayList<GradedCandidate>()
                    for (style in _state.value.styles) {
                        val graded = renderer.frame(base.copy(grade = Grade(style, adaptation)), THUMBNAIL_EDGE)
                        if (GradeCatalog.find(style.id) != null) candidates += GradedCandidate(style, graded)
                        _state.update { it.copy(thumbnails = it.thumbnails + (style.id to graded.bitmap())) }
                    }
                    val suggestions = withContext(Dispatchers.Default) { GradeAdvisor.suggest(traits, frame, candidates) }
                    _state.update { it.copy(working = false, suggestions = suggestions) }
                }
            } catch (e: IOException) {
                failed(e.message ?: "This photo could not be graded.", e)
            } catch (e: IllegalStateException) {
                failed("This device could not render the looks.", e)
            } catch (e: OutOfMemoryError) {
                failed("Not enough memory to render the looks.", e)
            }
        }
    }

    private fun Frame.bitmap(): Bitmap = Bitmap.createBitmap(argb, width, height, Bitmap.Config.ARGB_8888)

    private fun failed(message: String, cause: Throwable) {
        Log.w("GradeController", message, cause)
        rendered = null
        _state.update { it.copy(working = false, error = message) }
    }

    /** The grade [style] would become on this photo. */
    private fun gradeFor(style: GradeStyle): Grade? {
        val adaptation = _state.value.adaptation ?: return null
        return Grade(style, adaptation, adaptive = present.grade?.adaptive ?: true)
    }

    fun select(style: GradeStyle) {
        val grade = gradeFor(style) ?: return
        editor.apply { it.copy(grade = grade) }
    }

    fun clear() = editor.apply { it.copy(grade = null) }

    fun setGradeEnabled(on: Boolean) = editor.apply { it.copy(grade = it.grade?.copy(enabled = on)) }

    fun setCorrectionsEnabled(on: Boolean) = editor.apply { it.copy(correctionsEnabled = on) }

    /** Live change while a control moves; [commit] records it. Using a control switches the grade on. */
    fun change(block: (Grade) -> Grade) = editor.preview { edit ->
        edit.copy(grade = edit.grade?.let { block(it).copy(enabled = true) })
    }

    fun changeStyle(block: (GradeStyle) -> GradeStyle) = change { it.copy(style = block(it.style)) }

    fun commit() = editor.commit()

    fun revert() {
        val saved = present.grade?.let { _state.value.style(it.style.id) } ?: return
        change { it.copy(style = saved) }
        commit()
    }

    /** Adapts the current grade to the photo as it is now. */
    fun readapt() {
        val adaptation = _state.value.adaptation ?: return
        change { it.copy(adaptation = adaptation) }
        commit()
    }

    fun savePreset(name: String) {
        val grade = present.grade ?: return
        val clean = name.trim().take(MAX_NAME)
        if (clean.isEmpty()) return
        val from = grade.style.name
        val style = grade.style.copy(
            id = "preset-${UUID.randomUUID()}", name = clean, family = "mine", description = "Your preset, from $from",
        )
        scope.launch {
            val presets = app.presets.save(style) ?: return@launch presetFailed()
            _state.update { s ->
                // The new preset looks like its source until the next full render.
                val thumbnail = s.thumbnails[grade.style.id]
                s.copy(
                    presets = presets,
                    thumbnails = if (thumbnail == null) s.thumbnails else s.thumbnails + (style.id to thumbnail),
                )
            }
            editor.apply { it.copy(grade = it.grade?.copy(style = style)) }
            rendered = null
            refresh()
        }
    }

    /** The photo keeps its look: the style is stored in the edit. */
    fun deletePreset(id: String) {
        scope.launch {
            val presets = app.presets.delete(id) ?: return@launch presetFailed()
            _state.update { it.copy(presets = presets, thumbnails = it.thumbnails - id) }
        }
    }

    private fun presetFailed() = _state.update { it.copy(error = "The preset file could not be updated.") }

    fun peek(style: GradeStyle) {
        val grade = gradeFor(style) ?: return
        _state.update { it.copy(peek = present.copy(grade = grade)) }
    }

    fun peekUngraded() = _state.update { it.copy(peek = present.copy(grade = null)) }

    fun endPeek() = _state.update { it.copy(peek = null) }

    fun pin() = _state.update { it.copy(pinned = present) }

    fun unpin() = _state.update { it.copy(pinned = null) }

    private companion object {
        const val THUMBNAIL_EDGE = 240
        const val MAX_NAME = 24
    }
}
