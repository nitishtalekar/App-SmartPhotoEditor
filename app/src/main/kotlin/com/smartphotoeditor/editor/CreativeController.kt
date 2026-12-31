package com.smartphotoeditor.editor

import android.graphics.Bitmap
import android.util.Log
import com.smartphotoeditor.AppContainer
import com.smartphotoeditor.imaging.PhotoSource
import com.smartphotoeditor.model.Creative
import com.smartphotoeditor.model.CreativeStyle
import com.smartphotoeditor.model.EditState
import com.smartphotoeditor.render.CreativeCompositor
import com.smartphotoeditor.render.ProxyRenderer
import java.io.IOException
import java.time.LocalDate
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class CreativeUiState(
    /** Each style on this photo, filled in as they are drawn. */
    val thumbnails: Map<CreativeStyle, Bitmap> = emptyMap(),
    val error: String? = null,
)

/** The captions, frames and film effects of the open photo; every change is an undoable edit. */
class CreativeController(
    private val scope: CoroutineScope,
    private val app: AppContainer,
    private val editor: EditorViewModel,
) {
    private val _state = MutableStateFlow(CreativeUiState())
    val state: StateFlow<CreativeUiState> = _state.asStateFlow()

    private var job: Job? = null

    /** The edit, without an effect, that the thumbnails were drawn on. */
    private var rendered: EditState? = null

    private val present: EditState get() = editor.state.value.history.present

    /** Draws every style on the photo as it stands. Does nothing if that has not changed. */
    fun refresh() {
        val file = editor.state.value.project?.original ?: return
        val base = present.copy(creative = null)
        if (rendered == base && _state.value.error == null) return
        rendered = base
        job?.cancel()
        _state.update { it.copy(error = null) }
        job = scope.launch {
            try {
                val source = withContext(Dispatchers.IO) { PhotoSource.open(file) }
                val photo = ProxyRenderer(source).use { it.thumbnail(base, THUMBNAIL_EDGE) }
                val today = LocalDate.now()
                withContext(Dispatchers.Default) {
                    for (style in CreativeStyle.entries) {
                        ensureActive()
                        val picture = CreativeCompositor.compose(photo, Creative(style, style.defaultLines(today)))
                        _state.update { it.copy(thumbnails = it.thumbnails + (style to picture)) }
                    }
                }
            } catch (e: IOException) {
                failed(e.message ?: "The effects could not be previewed.", e)
            } catch (e: IllegalStateException) {
                failed("This device could not preview the effects.", e)
            } catch (e: OutOfMemoryError) {
                failed("Not enough memory to preview the effects.", e)
            }
        }
    }

    private fun failed(message: String, cause: Throwable) {
        Log.w("CreativeController", message, cause)
        rendered = null
        _state.update { it.copy(error = message) }
    }

    /** Puts [style] on the photo, replacing any other; choosing the current one takes it off. */
    fun select(style: CreativeStyle) {
        val today = LocalDate.now()
        editor.apply {
            val current = it.creative
            it.copy(
                creative = when {
                    current == null -> Creative(style, style.defaultLines(today))
                    current.style == style -> null
                    else -> current.restyled(style, today)
                },
            )
        }
    }

    fun setLines(lines: List<String>) = editor.apply {
        it.copy(creative = it.creative?.copy(lines = lines.map { line -> line.trim().take(Creative.MAX_LINE) }))
    }

    /** Live change while the slider moves; [commit] records it. */
    fun setAmount(amount: Float) = editor.preview { it.copy(creative = it.creative?.copy(amount = amount)) }

    fun commit() = editor.commit()

    fun clear() = editor.apply { it.copy(creative = null) }

    private companion object {
        const val THUMBNAIL_EDGE = 320
    }
}
