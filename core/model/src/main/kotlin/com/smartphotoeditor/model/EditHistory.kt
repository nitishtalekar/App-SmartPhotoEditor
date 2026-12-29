package com.smartphotoeditor.model

/**
 * Immutable undo/redo stack. Only committed states are recorded; live slider drags are held
 * by the caller and committed once when the gesture ends.
 */
data class EditHistory(
    val present: EditState = EditState(),
    private val past: List<EditState> = emptyList(),
    private val future: List<EditState> = emptyList(),
) {
    val canUndo: Boolean get() = past.isNotEmpty()
    val canRedo: Boolean get() = future.isNotEmpty()

    fun commit(state: EditState): EditHistory =
        if (state == present) this
        else EditHistory(state, (past + present).takeLast(LIMIT), emptyList())

    fun undo(): EditHistory =
        if (!canUndo) this else EditHistory(past.last(), past.dropLast(1), listOf(present) + future)

    fun redo(): EditHistory =
        if (!canRedo) this else EditHistory(future.first(), past + present, future.drop(1))

    private companion object {
        const val LIMIT = 100
    }
}
