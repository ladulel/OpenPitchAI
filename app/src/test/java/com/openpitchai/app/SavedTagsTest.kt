package com.openpitchai.app

import org.junit.Assert.assertEquals
import org.junit.Test

class SavedTagsTest {

    private val builtIn = listOf("Build-up", "Pressing")

    @Test
    fun addKeepsInsertionOrder() {
        var saved = emptyList<String>()
        saved = SavedTags.add(saved, "Rondos")
        saved = SavedTags.add(saved, "Counter-press")
        saved = SavedTags.add(saved, "Width")
        assertEquals(listOf("Rondos", "Counter-press", "Width"), saved)
    }

    @Test
    fun duplicatesIgnoringCaseAreNotAddedTwice() {
        val saved = SavedTags.add(SavedTags.add(emptyList(), "Rondos"), "  rONDOS ")
        assertEquals(listOf("Rondos"), saved)
    }

    @Test
    fun builtInTopicsAreNotSavedAgain() {
        assertEquals(emptyList<String>(), SavedTags.add(emptyList(), "pressing", builtIn))
    }

    @Test
    fun blankAndWhitespaceAreCleaned() {
        assertEquals(emptyList<String>(), SavedTags.add(emptyList(), "   "))
        assertEquals(listOf("Third man run"), SavedTags.add(emptyList(), "  Third   man\trun "))
        assertEquals(SavedTags.MAX_LENGTH, SavedTags.add(emptyList(), "x".repeat(80)).single().length)
    }

    @Test
    fun cappedAtMaxDroppingTheOldest() {
        var saved = emptyList<String>()
        repeat(SavedTags.MAX + 5) { saved = SavedTags.add(saved, "Topic $it") }
        assertEquals(SavedTags.MAX, saved.size)
        assertEquals("Topic 5", saved.first())
        assertEquals("Topic ${SavedTags.MAX + 4}", saved.last())
    }

    @Test
    fun removeMatchesIgnoringCaseAndKeepsOrder() {
        val saved = listOf("A", "Rondos", "B")
        assertEquals(listOf("A", "B"), SavedTags.remove(saved, "rondos"))
        assertEquals(saved, SavedTags.remove(saved, "missing"))
    }

    @Test
    fun removingASavedTopicLeavesSessionsAlone() {
        val session = Session(id = "s1", title = "Tue", topicTags = listOf("Rondos"), exercises = emptyList())
        val saved = SavedTags.remove(listOf("Rondos"), "Rondos")
        assertEquals(emptyList<String>(), saved)
        assertEquals(listOf("Rondos"), session.topicTags)
    }

    @Test
    fun optionsListBuiltInsThenSavedWithoutRepeatsOrChosen() {
        val opts = SavedTags.options(builtIn, listOf("Rondos", "PRESSING", "Width"), exclude = listOf("width"))
        assertEquals(listOf("Build-up", "Pressing", "Rondos"), opts)
    }
}
