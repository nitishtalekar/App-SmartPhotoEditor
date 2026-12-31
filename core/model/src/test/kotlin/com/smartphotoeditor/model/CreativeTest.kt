package com.smartphotoeditor.model

import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CreativeTest {
    private val today = LocalDate.of(2026, 12, 31)

    private fun creative(style: CreativeStyle) = Creative(style, style.defaultLines(today))

    @Test
    fun everyOptionHasStylesAndEveryStyleItsDefaults() {
        CreativeGroup.entries.forEach { assertTrue(it.label, CreativeStyle.of(it).isNotEmpty()) }
        CreativeStyle.entries.forEach { style ->
            assertEquals(style.label, style.fields.size, style.defaultLines(today).size)
            assertTrue(style.label, style.defaultLines(today).none { it.isBlank() })
        }
    }

    @Test
    fun dateLinesFollowTheDay() {
        assertEquals("'26 12 31", creative(CreativeStyle.DISPOSABLE).line(0))
        assertEquals("DEC 31 2026", creative(CreativeStyle.VHS).line(0))
    }

    @Test
    fun anEffectIsSavedWithTheEdit() {
        val edit = EditState(creative = creative(CreativeStyle.POSTER_EPIC).withLine(0, "Home").copy(amount = 0.25f))
        assertEquals(edit, EditState.fromJson(edit.toJson()))
        assertNull(EditState.fromJson("{}").creative)
    }

    @Test
    fun suggestionsAndGradesNeverSeeTheEffect() {
        val edit = EditState(creative = creative(CreativeStyle.FILM_STRIP))
        assertNull(edit.technical().creative)
        assertNull(edit.corrections.creative)
        assertNull(edit.originalForComparison().creative)
    }

    @Test
    fun changingStyleKeepsSharedWords() {
        val typed = creative(CreativeStyle.SUBTITLE_CLASSIC).withLine(0, "Hello")
        assertEquals("Hello", typed.restyled(CreativeStyle.SUBTITLE_YELLOW, today).line(0))
        assertEquals("Hello", typed.restyled(CreativeStyle.SUBTITLE_SOUND, today).line(1))
        assertEquals(
            CreativeStyle.ALBUM_COVER.defaultLines(today),
            typed.restyled(CreativeStyle.ALBUM_COVER, today).lines,
        )
    }
}
