package com.codespace.ide.agent

import com.codespace.ide.agent.facts.Fact
import com.codespace.ide.agent.facts.FactKind
import com.codespace.ide.agent.facts.FactScope
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 2026-12-15 (owner): "I talk about my app ... then my friend's app ... he should separate them and
 * when I ask about mine he gets to it quickly". Grouping is by the topic the save carried.
 */
class MemoryTopicGroupingTest {

    private fun f(id: String, content: String, topic: String = "", kind: FactKind = FactKind.OBSERVATION) =
        Fact(id = id, content = content, scope = FactScope.USER, topic = topic, kind = kind)

    private val mine = f("m1", "Build with ./gradlew :app:assembleDevDebug", "my app")
    private val mine2 = f("m2", "The release keystore lives in the drive folder", "my app")
    private val friends = f("f1", "Build the release with flutter build apk", "friend app")
    private val loose = f("l1", "Prefers dark theme")

    @Test fun twoSubjectsStayTwoGroups() {
        val groups = MemoryLifecycle.group(listOf(mine, mine2, friends, loose))
        assertEquals(setOf("my app", "friend app", MemoryLifecycle.UNTAGGED), groups.keys)
        assertEquals(2, groups["my app"]?.size)
        assertEquals(1, groups["friend app"]?.size)
    }

    @Test fun anUntaggedFactIsNeverCalledASubject() {
        val groups = MemoryLifecycle.group(listOf(loose))
        assertTrue(groups.containsKey(MemoryLifecycle.UNTAGGED))
    }

    @Test fun askingAboutMineReturnsMineFirst() {
        val routed = MemoryLifecycle.route("what was my app build command", listOf(friends, mine, mine2, loose))
        assertTrue("mine must come back", routed.any { it.id == "m1" })
        assertFalse("the friend's build must not lead", routed.firstOrNull()?.topic == "friend app")
    }

    @Test fun askingAboutTheFriendsAppReturnsTheirs() {
        val routed = MemoryLifecycle.route("how does my friend app build", listOf(mine, mine2, friends))
        assertTrue(routed.any { it.id == "f1" })
        assertTrue("the more specific topic wins over the shared word", routed.first().id == "f1")
        assertTrue(
            "two matched words beat one",
            MemoryLifecycle.topicScore("friend app", "how does my friend app build") >
                MemoryLifecycle.topicScore("my app", "how does my friend app build"),
        )
    }

    @Test fun topicMatchingIsWordBased() {
        assertTrue(MemoryLifecycle.topicMatches("my app", "what about my app"))
        assertFalse(MemoryLifecycle.topicMatches("", "anything"))
        assertFalse("no shared word means no match", MemoryLifecycle.topicMatches("friend app", "dark theme please"))
        assertTrue("a shared word alone still matches", MemoryLifecycle.topicMatches("friend app", "what about my app"))
    }

    @Test fun aSummaryIsItsOwnKindAndUnknownReadsAsObservation() {
        assertEquals(FactKind.SUMMARY, FactKind.parse("summary"))
        assertEquals(FactKind.OBSERVATION, FactKind.parse("something new"))
        assertEquals(FactKind.OBSERVATION, FactKind.parse(null))
        assertEquals("untagged by default", "", f("x", "y").topic)
    }

    @Test fun theToolAndThePromptCarryTheMechanism() {
        val tools = java.io.File("src/main/java/com/codespace/ide/agent/MemoryTools.kt").readText()
        assertTrue(tools.contains("topic = args.optString(\"topic\")"))
        assertTrue(tools.contains("FactKind.parse(args.optString(\"kind\"))"))
        val prompt = java.io.File("src/main/java/com/codespace/ide/chat/panel/ChatModePrompts.kt").readText()
        assertTrue(prompt.contains("pass topic"))
        assertTrue(prompt.contains("topic matches the query"))
    }
}
