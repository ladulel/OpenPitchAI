package com.openpitchai.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** docs/help-content.json is the guide's copy (shared with the web app); the UI refers to it by id. */
class HelpContentTest {

    private val content: HelpContent by lazy {
        val f = listOf(File("../docs/help-content.json"), File("docs/help-content.json")).first { it.isFile }
        Help.parse(f.readText())
    }

    @Test fun everyTopicTheUiNamesExists() {
        HelpIds.ALL.forEach { id -> assertNotNull("help-content.json has no topic \"$id\"", content.topic(id)) }
        assertEquals("The guide lists the topics in this order", HelpIds.ALL, content.topics.map { it.id })
        assertNotNull(content.topic(HelpIds.FROM_EDITOR))
        assertEquals("No topic nobody links to", HelpIds.ALL.toSet(), content.topics.map { it.id }.toSet())
    }

    @Test fun topicsAreComplete() {
        content.topics.forEach { t ->
            assertTrue("${t.id}: title", t.title.isNotBlank())
            assertTrue("${t.id}: summary", t.summary.isNotBlank())
            assertTrue("${t.id}: illustration ${t.illustration}", t.illustration in HelpArt.KEYS)
            assertTrue("${t.id}: needs items", t.items.isNotEmpty())
            t.items.forEach { item ->
                assertTrue("${t.id}/${item.heading}: heading", item.heading.isNotBlank())
                val sentences = item.text.split(Regex("(?<=[.!?])\\s+")).count { it.isNotBlank() }
                assertTrue("${t.id}/${item.heading}: $sentences sentences, want 2 to 4", sentences in 2..4)
            }
        }
        assertEquals("Topic ids are unique", content.topics.size, content.topics.map { it.id }.toSet().size)
    }

    @Test fun tryItTopicsAreTheFourWithSamples() {
        val withSample = content.topics.filter { it.trySample != null }.associate { it.id to it.trySample }
        assertEquals(
            mapOf(
                HelpIds.DRAWING to HelpSamples.DRAWING_RONDO, HelpIds.EDITING to HelpSamples.EDITING_POSSESSION,
                HelpIds.TIDY to HelpSamples.TIDY_MESSY, HelpIds.TEAMS to HelpSamples.TEAMS_BUILDOUT
            ),
            withSample
        )
        withSample.values.forEach { id -> assertNotNull("sample $id", HelpSamples.build(id!!)) }
    }

    @Test fun welcomeHasThreeCards() {
        assertEquals(listOf("Draw a drill", "Plan a session", "Share with your team"), content.welcome.map { it.title })
        content.welcome.forEach { assertTrue(it.illustration in HelpArt.KEYS); assertTrue(it.body.isNotBlank()) }
    }

    @Test fun everyIllustrationDraws() {
        HelpArt.KEYS.forEach { key -> assertNotNull(key, HelpArt.graphic(key)) }
        HelpArt.KEYS.filter { it != "pitch" }.forEach { assertFalse("$it should show something", HelpArt.graphic(it).isEmpty) }
    }

    @Test fun searchFindsTopicsByWordsAnywhere() {
        val all = content.topics
        assertEquals(all, Help.search(all, "  "))
        assertEquals(HelpIds.TEAMS, Help.search(all, "safety code").first().id)
        assertEquals(HelpIds.LOOK, Help.search(all, "fingerprint").first().id)
        assertEquals("Title matches rank first", HelpIds.TIDY, Help.search(all, "tidy").first().id)
        assertTrue("Both words must match", Help.search(all, "fingerprint offside").isEmpty())
        assertTrue(Help.search(all, "zzzz").isEmpty())
        assertTrue(HelpIds.COCOACH in Help.search(all, "OLLAMA").map { it.id })
    }

    // ---- the welcome cards ----

    @Test fun welcomeShowsOnlyOnAFreshInstall() {
        assertEquals(WelcomeGate.Decision.SHOW, WelcomeGate.decide(seen = false, libraryItems = 0))
    }

    @Test fun anInstallWithItemsNeverSeesWelcomeAndIsMarkedSeen() {
        assertEquals(WelcomeGate.Decision.MARK_SEEN_SILENTLY, WelcomeGate.decide(seen = false, libraryItems = 1))
        assertEquals(WelcomeGate.Decision.MARK_SEEN_SILENTLY, WelcomeGate.decide(seen = false, libraryItems = 4))
    }

    @Test fun welcomeNeverShowsAgain() {
        assertEquals(WelcomeGate.Decision.ALREADY_SEEN, WelcomeGate.decide(seen = true, libraryItems = 0))
        assertEquals(WelcomeGate.Decision.ALREADY_SEEN, WelcomeGate.decide(seen = true, libraryItems = 9))
    }

    // ---- Try it samples ----

    @Test fun samplesAreMarkedAndBuildReal() {
        HelpSamples.ALL.forEach { id ->
            val ex = HelpSamples.build(id)!!
            assertTrue("$id keeps its sample id", HelpSamples.isSample(ex.id))
            assertTrue("$id is labelled", ex.displayTitle.startsWith(HelpSamples.PREFIX))
            assertFalse("$id has something to work with", ex.graphic.isEmpty)
        }
        assertNull(HelpSamples.build("nope"))
    }

    @Test fun theTidySampleReallyNeedsTidying() {
        val r = LayoutTidier.tidy(HelpSamples.build(HelpSamples.TIDY_MESSY)!!.graphic)
        assertTrue(r.changed)
        assertTrue("cones, a line of players and the pass are all fixed: ${r.summary()}", r.conesAligned > 0 && r.playersAligned > 0 && r.arrowsSnapped > 0)
    }

    @Test fun aSampleNeverReachesTheLibraryUnlessKept() {
        val saved = ArrayList<Exercise>()
        val sample = HelpSamples.build(HelpSamples.DRAWING_RONDO)!!
        val sandbox = Sandbox(sample) { saved += it }
        // Many edits, as the editor's autosave would deliver them.
        var g = sandbox.current.graphic
        repeat(5) { g = GraphicOps.addPlayer(g, Team.HOME, 400f + it, 400f).first; sandbox.edited(sandbox.current.copy(graphic = g)) }
        assertTrue("nothing is saved by editing", saved.isEmpty())
        assertNull(sandbox.kept)
        assertEquals(g, sandbox.current.graphic)
        assertEquals("The sample itself is untouched", sample, sandbox.sample)
    }

    @Test fun keepACopyMakesOneNewExerciseWithTheChanges() {
        val saved = ArrayList<Exercise>()
        val sandbox = Sandbox(HelpSamples.build(HelpSamples.EDITING_POSSESSION)!!) { saved += it }
        val g = GraphicOps.addPlayer(sandbox.current.graphic, Team.AWAY, 500f, 500f).first
        sandbox.edited(sandbox.current.copy(graphic = g))
        val copy = sandbox.keep()
        assertEquals(listOf(copy), saved)
        assertFalse("a real id, so the library accepts it", HelpSamples.isSample(copy.id))
        assertNotEquals(sandbox.sample.id, copy.id)
        assertFalse(copy.displayTitle.startsWith("Sample"))
        assertEquals(g, copy.graphic)
        assertNull(copy.updatedAt); assertNull(copy.authorId); assertNull(copy.parentExerciseId)
    }

    @Test fun keptTitleDropsTheSamplePrefix() {
        assertEquals("6v3 rondo", HelpSamples.keptTitle("Sample: 6v3 rondo"))
        assertEquals("Untitled exercise", HelpSamples.keptTitle(null))
        assertEquals("Untitled exercise", HelpSamples.keptTitle("Sample: "))
    }
}

/** The real library and its sync hook (what feeds the sync outbox), on a temporary folder. */
class SampleNeverSyncsTest {
    private class Recorder : LibraryStore.Listener {
        val saved = ArrayList<String>(); val deleted = ArrayList<String>()
        override fun onSaved(kind: ItemKind, id: String) { saved += id }
        override fun onDeleted(kind: ItemKind, id: String) { deleted += id }
    }

    private fun withLibrary(body: (LibraryStore, Recorder, File) -> Unit) {
        val dir = kotlin.io.path.createTempDirectory("opai-lib").toFile()
        val before = LibraryStore.listener
        val rec = Recorder()
        LibraryStore.listener = rec
        try { body(LibraryStore(dir), rec, dir) } finally { LibraryStore.listener = before; dir.deleteRecursively() }
    }

    @Test fun editingASampleDoesNotTouchTheLibraryOrTheSyncHook() = withLibrary { store, rec, dir ->
        val sandbox = Sandbox(HelpSamples.build(HelpSamples.TEAMS_BUILDOUT)!!) { store.save(it) }
        repeat(3) { sandbox.edited(sandbox.current.copy(title = "Sample: edit $it")) }
        assertTrue(rec.saved.isEmpty())
        assertTrue(store.recent().isEmpty())
        assertTrue(dir.walkTopDown().none { it.isFile })
    }

    @Test fun evenAStraySaveOfASampleIsRefused() = withLibrary { store, rec, _ ->
        store.save(HelpSamples.build(HelpSamples.TIDY_MESSY)!!)
        assertTrue(rec.saved.isEmpty())
        assertTrue(store.recent().isEmpty())
    }

    @Test fun keepingACopyIsTheOnlyWayInAndItIsAnOrdinaryItem() = withLibrary { store, rec, _ ->
        val sandbox = Sandbox(HelpSamples.build(HelpSamples.DRAWING_RONDO)!!) { store.save(it) }
        val copy = sandbox.keep()
        assertEquals(listOf(copy.id), rec.saved)
        assertEquals(listOf(copy.id), store.recent().map { it.id })
        assertEquals(copy.graphic, store.loadExercise(copy.id)!!.graphic)
    }
}
