package com.smartphotoeditor.data

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.smartphotoeditor.model.Adjustment
import com.smartphotoeditor.model.EditState
import java.io.File
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ProjectRepositoryTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val name = "test-projects.db"

    @After
    fun clean() {
        context.deleteDatabase(name)
    }

    @Test
    fun projectsSurviveReopeningAndCanBeRenamedAndDeleted() = runBlocking {
        var repository = ProjectRepository(context, name)
        val id = repository.newId()
        val original = File(repository.directory(id).apply { mkdirs() }, "original.jpg").apply { writeBytes(byteArrayOf(1)) }
        repository.create(id, "Harbour", original)
        val edit = EditState().with(Adjustment.EXPOSURE, 0.5f)
        repository.saveEdit(id, edit)
        repository.close()

        repository = ProjectRepository(context, name)
        assertEquals(edit, repository.find(id)!!.edit)
        repository.rename(id, "  Harbour at dawn ")
        assertEquals("Harbour at dawn", repository.projects.first().single().name)
        repository.delete(id)
        assertNull(repository.find(id))
        assertFalse(repository.directory(id).exists())
        repository.close()
    }
}
