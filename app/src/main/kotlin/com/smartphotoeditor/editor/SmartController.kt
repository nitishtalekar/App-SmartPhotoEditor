package com.smartphotoeditor.editor

import android.graphics.Bitmap
import android.util.Log
import com.smartphotoeditor.AppContainer
import com.smartphotoeditor.imaging.PhotoSource
import com.smartphotoeditor.model.EditState
import com.smartphotoeditor.model.analysis.ImageProfile
import com.smartphotoeditor.model.recommend.AdaptiveRecommender
import com.smartphotoeditor.model.recommend.Composer
import com.smartphotoeditor.model.recommend.Look
import com.smartphotoeditor.model.recommend.RecommendationKind
import com.smartphotoeditor.model.recommend.Selection
import com.smartphotoeditor.model.recommend.SmartSession
import com.smartphotoeditor.render.ProxyRenderer
import java.io.File
import java.io.IOException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class SmartState(
    val working: Boolean = false,
    val error: String? = null,
    val session: SmartSession? = null,
    /** The selection being dragged on an intensity slider, not yet part of history. */
    val pending: Selection? = null,
    val thumbnails: Map<Look, Bitmap> = emptyMap(),
    /** The unmodified starting point, shown beside the looks. */
    val baseThumbnail: Bitmap? = null,
    /** Shown in the preview while a "hold to preview" button is down. */
    val peek: EditState? = null,
) {
    val selection: Selection? get() = pending ?: session?.selection
}

/**
 * Suggestions for the open photo. Every change goes through the view model's preview and commit,
 * so applied suggestions are ordinary, undoable edits that the manual controls show.
 */
class SmartController(
    private val scope: CoroutineScope,
    private val app: AppContainer,
    private val editor: EditorViewModel,
) {
    private val _state = MutableStateFlow(SmartState())
    val state: StateFlow<SmartState> = _state.asStateFlow()

    private var job: Job? = null
    private var opened = false

    /** Remembers which selection produced each committed edit, so undo and redo restore it. */
    private val ledger = HashMap<EditState, SmartSession>()

    private val present: EditState get() = editor.state.value.history.present
    private val original: File? get() = editor.state.value.project?.original

    /** Restores saved suggestions or starts finding them. Safe to call on every visit. */
    fun open() {
        if (opened || original == null) return
        opened = true
        val file = original ?: return
        _state.update { it.copy(working = true) }
        job = scope.launch {
            val saved = app.suggestions.read(file)
            if (saved == null) generate(file, present.technical())
            else {
                remember(saved)
                _state.update { it.copy(session = saved) }
                thumbnails(file, saved)
            }
        }
    }

    /** Evaluates the photo again, starting from how it looks now. */
    fun refresh() {
        val file = original ?: return
        job?.cancel()
        opened = true
        ledger.clear()
        _state.value = SmartState(working = true)
        job = scope.launch { generate(file, present.technical()) }
    }

    /** Drops the suggestions, for example when every edit is reset. */
    fun forget() {
        job?.cancel()
        opened = false
        ledger.clear()
        _state.value = SmartState()
        original?.let { scope.launch { app.suggestions.delete(it) } }
    }

    private suspend fun generate(file: File, base: EditState) = guarded {
        val profile: ImageProfile = app.analysis.profile(file)
        val source = withContext(Dispatchers.IO) { PhotoSource.open(file) }
        ProxyRenderer(source).use { renderer ->
            _state.update { it.copy(baseThumbnail = renderer.thumbnail(base)) }
            AdaptiveRecommender(renderer).recommend(profile, base).flowOn(Dispatchers.Default).collect { found ->
                val current = _state.value
                // Choices made while looks are still arriving are kept.
                val session = current.session?.copy(plans = found.plans)
                    ?: SmartSession(base, base, found.plans).also { ledger[base] = it }
                val missing = found.plans.filter { it.look !in current.thumbnails }.associate { plan ->
                    val all = Selection(plan.look, enabled = plan.items.mapTo(HashSet()) { it.kind })
                    plan.look to renderer.thumbnail(Composer.compose(base, plan, all))
                }
                _state.update {
                    it.copy(working = !found.finished, session = session, thumbnails = it.thumbnails + missing)
                }
                if (found.finished) app.saver.saveSuggestions(file, _state.value.session ?: session)
            }
        }
    }

    private suspend fun thumbnails(file: File, session: SmartSession) = guarded {
        val source = withContext(Dispatchers.IO) { PhotoSource.open(file) }
        ProxyRenderer(source).use { renderer ->
            val base = renderer.thumbnail(session.base)
            val looks = session.plans.associate { plan ->
                val all = Selection(plan.look, enabled = plan.items.mapTo(HashSet()) { it.kind })
                plan.look to renderer.thumbnail(Composer.compose(session.base, plan, all))
            }
            _state.update { it.copy(working = false, baseThumbnail = base, thumbnails = looks) }
        }
    }

    private suspend fun guarded(block: suspend () -> Unit) {
        try {
            block()
        } catch (e: IOException) {
            failed(e.message ?: "This photo could not be evaluated.", e)
        } catch (e: IllegalStateException) {
            failed("This device could not render the trial adjustments.", e)
        } catch (e: OutOfMemoryError) {
            failed("Not enough memory to evaluate this photo.", e)
        }
    }

    private fun failed(message: String, cause: Throwable) {
        Log.w("SmartController", message, cause)
        opened = false
        _state.update { it.copy(working = false, error = message) }
    }

    fun toggle(kind: RecommendationKind) = change {
        it.copy(enabled = if (kind in it.enabled) it.enabled - kind else it.enabled + kind)
    }

    /** Turns on everything in a look, at full strength. Null turns everything off. */
    fun choose(look: Look?) = change { current ->
        if (look == null) Selection(current.look, dismissed = current.dismissed)
        else {
            val items = _state.value.session?.plans?.find { it.look == look }?.items.orEmpty()
            Selection(look, enabled = items.mapTo(HashSet()) { it.kind })
        }
    }

    fun applyAll() = change { current ->
        val items = _state.value.session?.plan?.items.orEmpty()
        current.copy(enabled = items.map { it.kind }.filterNot { it in current.dismissed }.toSet())
    }

    fun reset() = change { Selection(it.look) }

    fun dismiss(kind: RecommendationKind) = change {
        it.copy(enabled = it.enabled - kind, intensity = it.intensity - kind, dismissed = it.dismissed + kind)
    }

    fun restoreDismissed() = change { it.copy(dismissed = emptySet()) }

    /** Live feedback while the slider moves; [commitIntensity] records it. */
    fun setIntensity(kind: RecommendationKind, value: Float) {
        val session = _state.value.session ?: return
        val selection = _state.value.selection ?: return
        val next = selection.copy(
            enabled = selection.enabled + kind,
            intensity = selection.intensity + (kind to value.coerceIn(0f, Selection.MAX_INTENSITY)),
        )
        _state.update { it.copy(pending = next) }
        val edit = session.select(present, next).second
        editor.preview { edit }
    }

    fun commitIntensity() {
        val pending = _state.value.pending ?: return
        change { pending }
    }

    private fun change(block: (Selection) -> Selection) {
        val session = _state.value.session ?: return
        val file = original ?: return
        val (next, edit) = session.select(present, block(session.selection))
        remember(next, edit)
        _state.update { it.copy(session = next, pending = null) }
        editor.apply { edit }
        // An unfinished set is not saved, or it would be restored as complete.
        if (!_state.value.working) app.saver.saveSuggestions(file, next)
    }

    private fun remember(session: SmartSession, edit: EditState = present) {
        ledger[edit.technical()] = session
    }

    fun onHistoryMoved() {
        val known = ledger[present.technical()] ?: return
        val session = _state.value.session ?: return
        val restored = session.copy(written = known.written, selection = known.selection)
        _state.update { it.copy(session = restored, pending = null) }
        val file = original ?: return
        if (!_state.value.working) app.saver.saveSuggestions(file, restored)
    }

    /** Shows the photo with this suggestion flipped on or off, without changing anything. */
    fun peek(kind: RecommendationKind) {
        val session = _state.value.session ?: return
        val selection = session.selection
        val flipped = if (kind in selection.enabled) selection.enabled - kind else selection.enabled + kind
        _state.update { it.copy(peek = session.select(present, selection.copy(enabled = flipped)).second) }
    }

    fun endPeek() = _state.update { it.copy(peek = null) }
}
