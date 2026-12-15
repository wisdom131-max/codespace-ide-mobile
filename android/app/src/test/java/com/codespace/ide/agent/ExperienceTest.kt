package com.codespace.ide.agent

import com.codespace.ide.agent.facts.ExperienceStore
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * 2026-12-15 (owner): the copilot saves its own experience so a snag solved one way is not
 * re-solved the hard way in another session.
 */
class ExperienceTest {

    @get:Rule val tmp = TemporaryFolder()

    private fun dir(): File = tmp.newFolder()

    @Test fun aLessonSurvivesTheSession() {
        val d = dir()
        assertNull(ExperienceStore.add(d, "build the debug apk", "run_command",
            "gradle failed offline", "reran with --offline flag set in gradle.properties", "prefer the daemon", 1_000L))
        val loaded = ExperienceStore.load(d)
        assertEquals(1, loaded.size)
        assertEquals("run_command", loaded[0].tool)
        assertEquals("gradle failed offline", loaded[0].problem)
        assertTrue(loaded[0].route.contains("--offline"))
        assertEquals("prefer the daemon", loaded[0].faster)
    }

    @Test fun theSameSnagTwiceIsOneLessonWithTwoUses() {
        val d = dir()
        assertNull(ExperienceStore.add(d, "t", "read_file", "file not found", "listed the folder first", "", 1_000L))
        assertNull(ExperienceStore.add(d, "t", "read_file", "file not found", "listed the folder first", "", 2_000L))
        val loaded = ExperienceStore.load(d)
        assertEquals("no twin", 1, loaded.size)
        assertEquals("the use is counted", 2, loaded[0].uses)
        assertEquals("and it carries the later time", 2_000L, loaded[0].atMs)
    }

    @Test fun aLessonWithoutAProblemOrARouteIsRefused() {
        val d = dir()
        assertNotNull(ExperienceStore.add(d, "t", "tool", "", "route", "", 1L))
        assertNotNull(ExperienceStore.add(d, "t", "tool", "problem", "", "", 1L))
        assertTrue("nothing was written", ExperienceStore.load(d).isEmpty())
    }

    @Test fun aSecretIsRefusedRatherThanStored() {
        val d = dir()
        val refusal = ExperienceStore.add(d, "t", "web_fetch",
            "auth failed with sk-ant-api03-abcdefghijklmnopqrstuvwxyz123456", "rotated the key", "", 1L)
        assertNotNull("it must refuse", refusal)
        assertTrue(refusal!!.contains("secret"))
        assertTrue(ExperienceStore.load(d).isEmpty())
        assertTrue("and nothing secret reached the file",
            !ExperienceStore.file(d).let { it.isFile && it.readText().contains("sk-ant") })
    }

    @Test fun recallFindsTheLessonByWhatYouAreAboutToDo() {
        val d = dir()
        assertNull(ExperienceStore.add(d, "build", "run_command", "gradle offline failure", "set --offline", "", 1_000L))
        assertNull(ExperienceStore.add(d, "commit", "git_commit_push", "detached head", "checked out main first", "", 2_000L))
        val hit = ExperienceStore.recall(d, "gradle build offline")
        assertEquals(1, hit.size)
        assertTrue(hit[0].route.contains("--offline"))
    }

    @Test fun recallNeverInventsAMatch() {
        val d = dir()
        assertNull(ExperienceStore.add(d, "build", "run_command", "gradle offline failure", "set --offline", "", 1_000L))
        assertTrue(ExperienceStore.recall(d, "unrelated words entirely").isEmpty())
        assertTrue(ExperienceStore.recall(d, "").isEmpty())
    }

    @Test fun theBestOverlapComesFirst() {
        val d = dir()
        assertNull(ExperienceStore.add(d, "t", "read_file", "missing path", "list first", "", 1_000L))
        assertNull(ExperienceStore.add(d, "t", "run_command", "missing path and gradle daemon", "start daemon", "", 2_000L))
        val hit = ExperienceStore.recall(d, "missing path gradle")
        assertEquals(2, hit.size)
        assertTrue("the two-word match leads", hit[0].problem.contains("gradle"))
    }

    @Test fun theRenderedLessonNamesToolProblemAndRoute() {
        val d = dir()
        assertNull(ExperienceStore.add(d, "t", "run_command", "gradle offline failure", "set --offline", "use the daemon", 1L))
        val text = ExperienceStore.render(ExperienceStore.load(d))
        assertTrue(text.contains("[run_command]"))
        assertTrue(text.contains("route that worked"))
        assertTrue(text.contains("faster: use the daemon"))
        assertEquals("No lessons match that yet.", ExperienceStore.render(emptyList()))
    }

    @Test fun oldLessonsFallOffTheEnd() {
        val d = dir()
        for (i in 1..ExperienceStore.MAX_LESSONS + 5) {
            assertNull(ExperienceStore.add(d, "task " + i, "tool", "problem " + i, "route " + i, "", i.toLong()))
        }
        assertEquals(ExperienceStore.MAX_LESSONS, ExperienceStore.load(d).size)
        assertTrue("the newest is kept", ExperienceStore.load(d).first().problem == "problem " + (ExperienceStore.MAX_LESSONS + 5))
    }
}
