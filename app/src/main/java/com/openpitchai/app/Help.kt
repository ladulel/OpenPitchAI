package com.openpitchai.app

import android.content.Context
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * The in-app guide. Its copy lives in docs/help-content.json, shared with the web app and copied into the app's
 * assets at build time (task copyHelpContent). Everything here is plain logic so it is unit tested without a device.
 */
@Serializable
data class HelpItem(val heading: String, val text: String)

@Serializable
data class HelpTopic(
    val id: String,
    val title: String,
    val summary: String,
    /** A key from [HelpArt]. */
    val illustration: String,
    /** A key from [HelpSamples]; null means no "Try it" button. */
    val trySample: String? = null,
    val keywords: List<String> = emptyList(),
    val items: List<HelpItem>
)

@Serializable
data class WelcomeCard(val id: String, val title: String, val body: String, val illustration: String)

@Serializable
data class HelpContent(val version: Int = 1, val welcome: List<WelcomeCard>, val topics: List<HelpTopic>, val support: SupportCopy = SupportCopy()) {
    fun topic(id: String?): HelpTopic? = topics.firstOrNull { it.id == id }
}

/** Topic ids the UI refers to. HelpContentTest checks that every one exists in help-content.json. */
object HelpIds {
    const val GETTING_STARTED = "getting-started"
    const val DRAWING = "drawing"
    const val EDITING = "editing"
    const val PITCH = "pitch"
    const val TIDY = "tidy"
    const val SESSIONS = "sessions"
    const val TEAMS = "teams"
    const val COCOACH = "cocoach"
    const val EXPORT = "export"
    const val LOOK = "look"

    /** In the order the guide lists them. */
    val ALL = listOf(GETTING_STARTED, DRAWING, EDITING, PITCH, TIDY, SESSIONS, TEAMS, COCOACH, EXPORT, LOOK)

    /** Where the editor's "How to use" menu item opens. */
    const val FROM_EDITOR = DRAWING
}

object Help {
    const val ASSET = "help-content.json"
    private val json = Json { ignoreUnknownKeys = true }
    @Volatile private var cached: HelpContent? = null

    fun parse(text: String): HelpContent = json.decodeFromString(HelpContent.serializer(), text)

    fun load(context: Context): HelpContent = cached ?: synchronized(this) {
        cached ?: parse(context.applicationContext.assets.open(ASSET).bufferedReader().use { it.readText() }).also { cached = it }
    }

    /**
     * Topics matching every word of [query] (case-insensitive) in the title, summary, keywords or text. Title matches
     * come first, then the rest in guide order. A blank query lists every topic.
     */
    fun search(topics: List<HelpTopic>, query: String): List<HelpTopic> {
        val words = query.lowercase().split(Regex("\\s+")).filter { it.isNotBlank() }
        if (words.isEmpty()) return topics
        fun haystack(t: HelpTopic) = (listOf(t.title, t.summary) + t.keywords + t.items.flatMap { listOf(it.heading, it.text) }).joinToString(" ").lowercase()
        return topics.filter { t -> haystack(t).let { h -> words.all { it in h } } }
            .sortedBy { t -> if (words.all { it in t.title.lowercase() }) 0 else 1 }
    }
}

/**
 * Whether the three welcome cards appear. Only a truly fresh install (nothing in the library, never shown) sees them.
 * An install that already has items, for example one that updated from a version without the cards, is marked as
 * having seen them without showing anything.
 */
object WelcomeGate {
    enum class Decision { SHOW, MARK_SEEN_SILENTLY, ALREADY_SEEN }

    fun decide(seen: Boolean, libraryItems: Int): Decision = when {
        seen -> Decision.ALREADY_SEEN
        libraryItems > 0 -> Decision.MARK_SEEN_SILENTLY
        else -> Decision.SHOW
    }
}

/**
 * A "Try it" sample opened in the editor. Edits stay in memory: nothing is written to the library and nothing reaches
 * the sync outbox, because the library (whose save hook feeds sync) is only touched by [keep], which makes a new
 * exercise with its own id. [save] is that hook; the app passes the library's save.
 */
class Sandbox(val sample: Exercise, private val save: (Exercise) -> Unit) {
    var current: Exercise = sample
        private set
    var kept: Exercise? = null
        private set

    /** The editor's autosave. Memory only. */
    fun edited(exercise: Exercise) { current = exercise }

    /** "Keep a copy": a brand new exercise (fresh id, no "Sample:" in the title) saved to the library. */
    fun keep(): Exercise {
        val copy = current.copy(
            id = newId("ex"),
            title = HelpSamples.keptTitle(current.title),
            parentExerciseId = null,
            updatedAt = null, authorId = null
        )
        save(copy)
        kept = copy
        return copy
    }
}

/** Sample drills for "Try it". They are built by the offline engine so they match what a coach would draw. */
object HelpSamples {
    const val DRAWING_RONDO = "drawing-rondo"
    const val EDITING_POSSESSION = "editing-possession"
    const val TIDY_MESSY = "tidy-messy"
    const val TEAMS_BUILDOUT = "teams-buildout"
    val ALL = listOf(DRAWING_RONDO, EDITING_POSSESSION, TIDY_MESSY, TEAMS_BUILDOUT)

    /** Sample exercises carry this id prefix; the library refuses them, so a sample can never be saved or synced by mistake. */
    const val ID_PREFIX = "sample-"
    fun isSample(id: String) = id.startsWith(ID_PREFIX)

    const val PREFIX = "Sample: "
    fun keptTitle(title: String?): String = (title ?: "").removePrefix(PREFIX).ifBlank { "Untitled exercise" }

    private fun fromEngine(prompt: String, sampleId: String): Exercise {
        val ex = DrillParser.respond(prompt, horizontal = false).proposal ?: error("The offline engine drew nothing for \"$prompt\"")
        return ex.copy(id = ID_PREFIX + sampleId, title = PREFIX + (ex.title ?: prompt))
    }

    fun build(id: String): Exercise? = when (id) {
        DRAWING_RONDO -> fromEngine("5v2 rondo in a 15x15 yard square", id)
        EDITING_POSSESSION -> fromEngine("5v5 small-sided game 40x30 yards", id)
        TEAMS_BUILDOUT -> fromEngine("8v6 half-pitch build-out", id)
        TIDY_MESSY -> messy(id)
        else -> null
    }

    /** Cones nearly in a row, a back four nearly level, and a pass whose arrow stops just short of its player. */
    private fun messy(id: String): Exercise {
        var g = Graphic.blank(PitchPreset.HALF_PITCH, horizontal = false)
        val lay = PitchLayout.of(g)
        val upy = lay.upy
        fun x(u: Float) = lay.left + u * upy
        fun y(v: Float) = lay.top + v * upy
        val coneU = listOf(10f, 20f, 29f, 39f, 49f)
        val coneV = listOf(10f, 11.2f, 9.3f, 10.8f, 10.1f)
        coneU.indices.forEach { g = GraphicOps.addEquipment(g, EquipmentType.CONE, x(coneU[it]), y(coneV[it])).first }
        val backU = listOf(12f, 26f, 40f, 54f)
        val backV = listOf(30f, 31.1f, 29.2f, 30.6f)
        backU.indices.forEach { g = GraphicOps.addPlayer(g, Team.HOME, x(backU[it]), y(backV[it])).first }
        g = GraphicOps.addPlayer(g, Team.AWAY, x(30f), y(46f)).first
        g = GraphicOps.addPlayer(g, Team.AWAY, x(48f), y(50f)).first
        val a = g.players.last()
        g = GraphicOps.addLine(g, LineStyle.SOLID_PASS, x(40f), y(33f), a.x - 2.4f * upy, a.y - 0.4f * upy).first
        g = GraphicOps.addPlayer(g, Team.GOALKEEPER, x(33f), y(62f)).first
        return Exercise(id = ID_PREFIX + id, title = PREFIX + "Messy layout", durationMinutes = 10, graphic = g)
    }
}

/** Pictures for the guide: real pitch art from [GraphicOps] and the offline engine, drawn with the normal renderer. */
object HelpArt {
    val KEYS = listOf("start", "drawing", "editing", "pitch", "tidy", "session", "teams", "cocoach", "share", "night")

    private fun engine(prompt: String): Graphic = DrillParser.respond(prompt, horizontal = false).proposal!!.graphic

    fun graphic(key: String): Graphic = when (key) {
        "start" -> engine("4v2 rondo in a 12x12 yard square")
        "drawing" -> {
            val g = engine("5v2 rondo in a 15x15 yard square")
            val f = focus(g)!!
            GraphicOps.addLine(
                g, LineStyle.SOLID_PASS, f.minX - 20f, f.maxY + 26f, f.maxX + 20f, f.maxY + 26f, Palette.PLAIN_LINE, hasArrow = false
            ).first
        }
        "editing" -> engine("5v5 small-sided game 40x30 yards")
        "pitch" -> Graphic.blank(PitchPreset.FULL_11V11, horizontal = true)
        "tidy" -> LayoutTidier.tidyGraphic(HelpSamples.build(HelpSamples.TIDY_MESSY)!!.graphic)
        "session" -> engine("6v3 rondo in a 20x20 yard square")
        "teams" -> engine("8v6 half-pitch build-out")
        "cocoach" -> engine("5v2 rondo in a 15x15 yard square")
        "share" -> engine("10x30 passing ladder with cones every 10 yards")
        "night" -> engine("4v2 rondo in a 12x12 yard square")
        else -> Graphic.blank(PitchPreset.HALF_PITCH, horizontal = false)
    }


    /** The area the drill itself covers (players, gear, lines, zones, labels) in world units, or null for an empty pitch. */
    fun focus(g: Graphic): Bounds? {
        val xs = ArrayList<Float>(); val ys = ArrayList<Float>()
        g.players.forEach { xs += it.x; ys += it.y }
        g.equipment.forEach { xs += it.x; ys += it.y }
        g.lines.forEach { xs += it.startX; xs += it.endX; ys += it.startY; ys += it.endY }
        g.zones.forEach { xs += it.x; xs += it.x + it.width; ys += it.y; ys += it.y + it.height }
        g.labels.forEach { xs += it.x; ys += it.y }
        if (xs.isEmpty()) return null
        return Bounds(xs.min(), ys.min(), xs.max(), ys.max())
    }

    /** A camera that frames the drill (with a little room round it) instead of the whole pitch, so small drills read. */
    fun camera(g: Graphic, w: Float, h: Float): ViewTransform {
        val layout = PitchLayout.of(g)
        val f = focus(g) ?: return ViewTransform.build(layout, w, h, 1f, 500f, 500f)
        val bw = maxOf(f.maxX - f.minX, 90f); val bh = maxOf(f.maxY - f.minY, 90f)
        val wanted = minOf(w / (bw * 1.6f), h / (bh * 1.6f))
        val zoom = (wanted / ViewTransform.fitScale(layout, w, h)).coerceIn(1f, 3f)
        return ViewTransform.build(layout, w, h, zoom, f.cx, f.cy)
    }
}
