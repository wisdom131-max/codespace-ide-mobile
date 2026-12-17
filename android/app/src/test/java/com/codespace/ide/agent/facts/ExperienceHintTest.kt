package com.codespace.ide.agent.facts

import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue

/**
 * 2026-12-17 (owner): "the copilot should be able to decide when to use this new feature because
 * simple tasks can get the work done but complex ones... so it could save tokens by burning a
 * little."
 *
 * The store, the tools and the panel were all built; the missing piece was that nothing told the
 * model lessons existed, so "deciding" was not possible. The hint is that little spend, and these
 * tests pin both halves of the bargain: it appears only when there is something to recall, and it
 * stays one short line so it cannot quietly become a paragraph in every request.
 */
class ExperienceHintTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private fun save(task: String = "build the debug apk", problem: String = "gradle ran out of memory") =
        ExperienceStore.add(
            tmp.root, task, "run_command", problem,
            "raise the heap and run one module at a time", "one module at a time", 1_000L,
        )

    @Test
    fun nothingIsSaidWhenThereIsNothingToRecall() {
        // A fresh install must send exactly what it sent before: zero lessons, zero bytes.
        assertEquals("", ExperienceStore.hint(tmp.root))
        assertEquals("", ExperienceStore.hint(null))
    }

    @Test
    fun theHintSaysLessonsExistAndLeavesTheDecisionToTheModel() {
        save()
        val hint = ExperienceStore.hint(tmp.root)
        assertTrue("it must say something", hint.isNotBlank())
        assertTrue("the count is what tells it there is anything there", hint.contains("1"))
        assertTrue("it must name the tool that retrieves them", hint.contains("recall_experience"))
        assertTrue("simple work must be told to skip it", hint.contains("skip simple"))
    }

    @Test
    fun theCountFollowsWhatIsSaved() {
        save()
        save(problem = "the emulator would not boot")
        assertTrue("two lessons, two said", ExperienceStore.hint(tmp.root).contains("2"))
    }

    @Test
    fun theHintStaysCheap() {
        // The owner's trade is "a little" token spend for a large saving. A cap on the line is the
        // only thing that keeps a later edit from turning it into a paragraph.
        save()
        val hint = ExperienceStore.hint(tmp.root)
        assertTrue("the hint grew to " + hint.length + " chars", hint.length <= 110)
    }

    @Test
    fun theHintCarriesNoLessonText() {
        // It reports availability, not content: the whole point is that the text costs nothing until
        // the model asks for it.
        save(problem = "gradle ran out of memory")
        assertTrue(!ExperienceStore.hint(tmp.root).contains("out of memory"))
    }
}
