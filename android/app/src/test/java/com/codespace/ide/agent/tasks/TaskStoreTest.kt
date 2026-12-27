package com.codespace.ide.agent.tasks

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TaskStoreTest {

    private fun dir(): File = File.createTempFile("tasks", "").let { it.delete(); it.mkdirs(); it }

    @Test
    fun aTaskSurvivesAndIsListedWithItsId() {
        val d = dir()
        val made = TaskStore.create(d, "c1", "wire the task tools", "four of them", "wiring")
        assertNotNull(made)
        val again = TaskStore.load(d, "c1")
        assertEquals(1, again.size)
        assertEquals("wire the task tools", again[0].subject)
        assertTrue(TaskStore.render(again).contains(made!!.id))
    }

    @Test
    fun aBlankSubjectCreatesNothing() {
        assertNull(TaskStore.create(dir(), "c1", "   ", "", ""))
    }

    @Test
    fun updateChangesStatusAndDeleteRemovesIt() {
        val d = dir()
        val made = TaskStore.create(d, "c1", "do the thing", "", "")!!
        val doing = TaskStore.update(d, "c1", made.id, status = "in_progress")
        assertEquals(TaskStore.IN_PROGRESS, doing!!.status)
        val gone = TaskStore.update(d, "c1", made.id, status = "deleted")
        assertEquals(TaskStore.DELETED, gone!!.status)
        assertEquals(0, TaskStore.load(d, "c1").size)
    }

    @Test
    fun anUnknownStatusIsRefusedAndChangesNothing() {
        val d = dir()
        val made = TaskStore.create(d, "c1", "do the thing", "", "")!!
        assertNull(TaskStore.normalise("halfway"))
        assertNull(TaskStore.update(d, "c1", made.id, status = "halfway"))
        assertEquals(TaskStore.PENDING, TaskStore.load(d, "c1")[0].status)
    }

    @Test
    fun oneConversationsTasksCannotSurfaceInAnother() {
        val d = dir()
        TaskStore.create(d, "c1", "only mine", "", "")
        assertEquals(0, TaskStore.load(d, "c2").size)
    }
}
