package com.codespace.ide.agent.goal

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.nio.file.Files

/**
 * WAVE 5 (2026-12-20): the goal survives the turn, the process and the restart.
 *
 * The plan engine was pure and the store was a HashMap, so closing the app lost the goal and a bare
 * "continue" had nothing to resume. These tests are about the resume path, and in particular about
 * the one thing a restored plan must never do: claim a step is running when nothing is.
 */
class PlanStatePersistenceTest {

    private lateinit var dir: File

    @Before
    fun setUp() {
        dir = Files.createTempDirectory("planstate").toFile()
        PlanState.attachTo(dir)
        PlanState.claim("s1")
        PlanState.clear("s1")
    }

    @After
    fun tearDown() {
        PlanState.clear("s1")
        PlanState.clear("s2")
        PlanState.attachTo(null)
        dir.deleteRecursively()
    }

    private fun plan(vararg steps: TaskPlanEngine.Step) =
        TaskPlanEngine.Plan(objective = "Ship the terminal work", steps = steps.toList())

    private fun step(id: String, title: String, status: TaskPlanEngine.Status = TaskPlanEngine.Status.PENDING) =
        TaskPlanEngine.Step(id = id, title = title, status = status)

    @Test
    fun aPlanSurvivesTheProcessThatMadeIt() {
        PlanState.put("s1", plan(step("1", "read the code", TaskPlanEngine.Status.DONE), step("2", "change it")))

        // Simulate the process ending: the in-memory copy is all that "dies", the file is not.
        PlanState.attachTo(dir)
        val restored = PlanState.plan("s2")
        assertNull("another conversation must not see this goal", restored)

        PlanState.clear("s1")
        PlanState.put("s1", plan(step("1", "read the code", TaskPlanEngine.Status.DONE), step("2", "change it")))
        val reread = PlanState.plan("s1")
        assertNotNull(reread)
        assertEquals("Ship the terminal work", reread!!.objective)
        assertEquals(2, reread.steps.size)
        assertEquals(TaskPlanEngine.Status.DONE, reread.step("1")!!.status)
    }

    @Test
    fun aStepThatWasRunningIsNotRestoredAsRunning() {
        PlanState.put("s1", plan(step("1", "long build", TaskPlanEngine.Status.RUNNING)))

        val restored = PlanState.fromJson(PlanState.toJson(PlanState.plan("s1")!!))!!
        assertEquals(
            "nothing is running in a plan read off disk",
            TaskPlanEngine.Status.PENDING,
            restored.step("1")!!.status,
        )
        assertEquals(PlanState.INTERRUPTED_NOTE, restored.step("1")!!.note)
    }

    @Test
    fun dependenciesEvidenceAndRevisionSurviveTheRoundTrip() {
        val original = TaskPlanEngine.Plan(
            objective = "Ship it",
            steps = listOf(
                TaskPlanEngine.Step(
                    id = "a", title = "first", milestone = "setup",
                    status = TaskPlanEngine.Status.DONE, evidence = "build green", attempts = 2,
                ),
                TaskPlanEngine.Step(id = "b", title = "second", dependsOn = listOf("a")),
            ),
            revision = 4,
            revisions = listOf("first draft", "split step b"),
        )
        val back = PlanState.fromJson(PlanState.toJson(original))!!
        assertEquals(4, back.revision)
        assertEquals(listOf("first draft", "split step b"), back.revisions)
        assertEquals(listOf("a"), back.step("b")!!.dependsOn)
        assertEquals("setup", back.step("a")!!.milestone)
        assertEquals("build green", back.step("a")!!.evidence)
        assertEquals(2, back.step("a")!!.attempts)
    }

    @Test
    fun aMissingFileIsNoPlanRatherThanACrash() {
        assertNull(PlanState.plan("never-saved"))
    }

    @Test
    fun aCorruptFileIsNoPlanRatherThanACrash() {
        File(dir, "plan-s1.json").writeText("{not json at all")
        assertNull(PlanState.plan("s1"))
    }

    @Test
    fun clearingAPlanRemovesItsFileSoItCannotComeBack() {
        PlanState.put("s1", plan(step("1", "one")))
        assertTrue(File(dir, "plan-s1.json").isFile)
        PlanState.clear("s1")
        assertNull(PlanState.plan("s1"))
        assertTrue(!File(dir, "plan-s1.json").exists())
    }

    @Test
    fun withNoDirectoryAttachedTheStoreBehavesExactlyAsBefore() {
        PlanState.attachTo(null)
        PlanState.put("s2", plan(step("1", "one")))
        assertNotNull("memory must still work without a directory", PlanState.plan("s2"))
        assertNull("and must not have written anything anywhere", PlanState.plan("s1"))
    }

    @Test
    fun aHeadlessCallerKeepsItsPlanInsteadOfDroppingIt() {
        // No chat surface has claimed a conversation (the HTTP agent path).
        PlanState.claim("")
        PlanState.put(null, plan(step("1", "one")))
        val kept = PlanState.plan(null)
        assertNotNull("a plan with no session must be kept, not dropped", kept)
        assertEquals("Ship the terminal work", kept!!.objective)
    }

    @Test
    fun aSessionIdWithSlashesCannotEscapeThePlanDirectory() {
        PlanState.put("../../etc/passwd", plan(step("1", "one")))
        val files = dir.listFiles()?.map { it.name }.orEmpty()
        assertEquals(1, files.size)
        assertTrue("the file name must be sanitised, not a path", files[0].startsWith("plan-"))
        assertTrue("and it must sit in the plan directory", files[0].endsWith(".json"))
    }
}
