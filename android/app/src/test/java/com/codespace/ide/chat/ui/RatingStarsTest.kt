package com.codespace.ide.chat.ui

import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue

/**
 * 2026-12-17 (owner), in his words: "a thumbs up give one star thumbs down -1 star on zero stars
 * thumbs down: zero stars so no change, all providers can share a star... once 2 or more providers
 * are involved in completion of a task then no full star they all share the percentage the star only
 * fills up to the percentage it's provider got once it reaches 100 percent then it's a full star".
 *
 * Each test below is one clause of that sentence.
 */
class RatingStarsTest {

    @get:Rule
    val tmp = TemporaryFolder()

    // A plain path, created on first write: newFile() refuses a name that already exists.
    private val file get() = java.io.File(tmp.root, "ratings-stars.jsonl")

    private fun rate(text: String, up: Boolean, providers: List<String>) =
        RatingStore.saveIn(file, text, up, providers)

    // --- the star is worth one vote, shared -------------------------------------------------

    @Test
    fun oneProviderTakesTheWholeStar() {
        assertEquals(1.0, RatingRules.shares(listOf("cloudflare"))["cloudflare"]!!, 0.0001)
        assertEquals(100, RatingRules.percent(1.0))
    }

    @Test
    fun twoProvidersShareTheStarAndEachFillsToItsOwnShare() {
        val shares = RatingRules.shares(listOf("cloudflare", "openai"))
        assertEquals(0.5, shares["cloudflare"]!!, 0.0001)
        assertEquals(0.5, shares["openai"]!!, 0.0001)
        assertEquals("half a star is 50 percent", 50, RatingRules.percent(0.5))
    }

    @Test
    fun theSameProviderNamedTwiceDoesNotHalveItsOwnStar() {
        val shares = RatingRules.shares(listOf("cloudflare", "cloudflare"))
        assertEquals("one provider, one star", 1.0, shares["cloudflare"]!!, 0.0001)
    }

    // --- up adds, down subtracts, never below zero ------------------------------------------

    @Test
    fun aThumbsUpAddsOneStarAndAThumbsDownTakesOneAway() {
        assertEquals(1.0, RatingRules.apply(0.0, true, 1.0), 0.0001)
        assertEquals(0.0, RatingRules.apply(1.0, false, 1.0), 0.0001)
    }

    @Test
    fun aThumbsDownOnZeroStarsChangesNothing() {
        // The owner was explicit: "on zero stars thumbs down: zero stars so no change".
        assertEquals(0.0, RatingRules.apply(0.0, false, 1.0), 0.0001)
        assertEquals(0, RatingRules.percent(0.0))
    }

    @Test
    fun aStarNeverGoesPastFullOrBelowEmpty() {
        assertEquals("a second up on a full star stays full", 1.0, RatingRules.apply(1.0, true, 1.0), 0.0001)
        assertEquals(0.0, RatingRules.apply(0.0, false, 0.5), 0.0001)
    }

    // --- the store --------------------------------------------------------------------------

    @Test
    fun aRatedReplyGivesItsProviderAFullStar() {
        rate("the answer", true, listOf("cloudflare"))
        val scores = RatingStore.scoresIn(file)
        assertEquals(1, scores.size)
        assertEquals("cloudflare", scores[0].provider)
        assertEquals(100, scores[0].percent)
    }

    @Test
    fun changingYourMindReplacesTheEarlierVoteInsteadOfAddingToIt() {
        rate("the answer", true, listOf("cloudflare"))
        rate("the answer", false, listOf("cloudflare"))
        val scores = RatingStore.scoresIn(file)
        assertEquals("up then down is back to zero, not minus one", 0, scores[0].percent)
        // The counts describe the vote that survived, not the taps that were superseded, so the
        // panel cannot claim a provider holds an upvote the owner took back.
        assertEquals(0, scores[0].up)
        assertEquals(1, scores[0].down)
    }

    @Test
    fun tappingTheSameThumbTwiceDoesNotInflateTheStar() {
        rate("the answer", true, listOf("cloudflare"))
        rate("the answer", true, listOf("cloudflare"))
        assertEquals("a star is a vote, not a tap counter", 100, RatingStore.scoresIn(file)[0].percent)
    }

    @Test
    fun aRatingWithNoRecordedProviderIsStillCounted() {
        // Losing a vote silently would be worse than naming the gap honestly.
        rate("older reply", true, emptyList())
        val scores = RatingStore.scoresIn(file)
        assertEquals(1, scores.size)
        assertEquals(RatingRules.UNATTRIBUTED, scores[0].provider)
        assertEquals(100, scores[0].percent)
    }

    @Test
    fun aSharedTurnGivesEachProviderItsShare() {
        rate("the answer", true, listOf("cloudflare", "openai"))
        val scores = RatingStore.scoresIn(file)
        assertEquals(2, scores.size)
        assertEquals(50, scores[0].percent)
        assertEquals(50, scores[1].percent)
    }

    @Test
    fun theBestProviderIsListedFirst() {
        rate("first", true, listOf("cloudflare"))
        rate("second", true, listOf("openai", "cloudflare"))
        val scores = RatingStore.scoresIn(file)
        assertEquals("cloudflare", scores[0].provider)
        assertTrue(scores[0].percent >= scores[1].percent)
    }

    @Test
    fun nothingRatedMeansNoScores() {
        assertTrue(RatingStore.scoresIn(file).isEmpty())
    }

    // --- which providers served a reply -----------------------------------------------------

    @Test
    fun theProvidersOfAReplyAreReadBack() {
        RatingProviders.recordIn(file, "the answer", listOf("cloudflare"))
        assertEquals(listOf("cloudflare"), RatingProviders.forReplyIn(file, "the answer"))
    }

    @Test
    fun aReplyWithNoRecordedProviderReadsAsEmptyNotAsAFailure() {
        assertTrue(RatingProviders.forReplyIn(file, "never recorded").isEmpty())
    }

    @Test
    fun theKeyIgnoresSurroundingWhitespace() {
        // One reply must not become two because a newline slipped in at the edge.
        assertEquals(RatingStore.key("hello"), RatingStore.key("  hello\n"))
    }
}
