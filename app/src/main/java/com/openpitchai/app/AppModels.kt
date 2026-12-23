package com.openpitchai.app

import android.content.Context
import java.util.UUID
import kotlinx.serialization.json.Json

/** App-only settings and helper models. Nothing here is part of the shared .openpitchai file format. */
data class WorkspacePrefs(
    val measurementUnit: MeasurementUnit = MeasurementUnit.YARDS,
    val isNightStudio: Boolean = false,
    val playbookFeedUrl: String = "",
    /** Editor tool layout: false = docked bars (default), true = edge-to-edge pitch with floating pills. */
    val isFloatingTools: Boolean = false,
    /** Landscape split rails swapped so placement tools sit under the left thumb. */
    val isLeftHanded: Boolean = false,
    /** Co-Coach presence: true = docked prompt bar under the pitch (default), false = on-demand from the top bar. */
    val isDockedAiBar: Boolean = true,
    /** Display-only size of item art on the board; never written into exercises (items keep their own `scale`). */
    val itemSize: ItemSize = ItemSize.MEDIUM
)

/** App-level "Item size" setting. Multipliers live in [DesignTokens.Item] and docs/design-tokens.json. */
enum class ItemSize(val label: String, val scale: Float) {
    SMALL("Small", DesignTokens.Item.SIZE_SMALL),
    MEDIUM("Medium", DesignTokens.Item.SIZE_MEDIUM),
    LARGE("Large", DesignTokens.Item.SIZE_LARGE)
}

data class CustomStamp(
    val id: String = UUID.randomUUID().toString(),
    val name: String,
    val category: String,
    val graphic: Graphic
)

/** How players are drawn on the board. App preference only; not part of the file format. */
enum class PlayerIconStyle(val label: String) { TACTICAL_PAWN("Tactical pawns"), GEOMETRIC_BADGE("Geometric badges") }

/** Tiny SharedPreferences wrapper for app-level display choices. */
class AppPrefs(context: Context) {
    private val sp = context.applicationContext.getSharedPreferences("openpitchai", Context.MODE_PRIVATE)
    var night: Boolean
        get() = sp.getBoolean("night", false)
        set(value) { sp.edit().putBoolean("night", value).apply() }
    var iconStyle: PlayerIconStyle
        get() = runCatching { PlayerIconStyle.valueOf(sp.getString("iconStyle", null) ?: "") }.getOrDefault(PlayerIconStyle.TACTICAL_PAWN)
        set(value) { sp.edit().putString("iconStyle", value.name).apply() }
    /** Daily "Check for updates" when the app opens. Off by default; the coach turns it on in About. */
    var autoUpdateCheck: Boolean
        get() = sp.getBoolean("autoUpdateCheck", false)
        set(value) { sp.edit().putBoolean("autoUpdateCheck", value).apply() }
    var lastUpdateCheck: Long
        get() = sp.getLong("lastUpdateCheck", 0L)
        set(value) { sp.edit().putLong("lastUpdateCheck", value).apply() }
    /** Editor layout prefs; persisted field by field so they survive restarts. */
    var workspace: WorkspacePrefs
        get() = WorkspacePrefs(
            isNightStudio = night,
            isFloatingTools = sp.getBoolean("floatingTools", false),
            isLeftHanded = sp.getBoolean("leftHanded", false),
            isDockedAiBar = sp.getBoolean("dockedAiBar", true),
            itemSize = runCatching { ItemSize.valueOf(sp.getString("itemSize", null) ?: "") }.getOrDefault(ItemSize.MEDIUM)
        )
        set(value) {
            sp.edit().putBoolean("floatingTools", value.isFloatingTools).putBoolean("leftHanded", value.isLeftHanded)
                .putBoolean("dockedAiBar", value.isDockedAiBar).putString("itemSize", value.itemSize.name).apply()
        }

    /** "Support Future Stars" note: when the app was first used, when the note last showed, and "Don't show again". */
    var firstUseAt: Long
        get() = sp.getLong("firstUseAt", 0L)
        set(value) { sp.edit().putLong("firstUseAt", value).apply() }
    var supportNoteLastShown: Long
        get() = sp.getLong("supportNoteLastShown", 0L)
        set(value) { sp.edit().putLong("supportNoteLastShown", value).apply() }
    var supportNoteOff: Boolean
        get() = sp.getBoolean("supportNoteOff", false)
        set(value) { sp.edit().putBoolean("supportNoteOff", value).apply() }

    /** The three welcome cards were shown (or skipped, or not needed because the library already had items). */
    var welcomeSeen: Boolean
        get() = sp.getBoolean("welcomeSeen", false)
        set(value) { sp.edit().putBoolean("welcomeSeen", value).apply() }

    /** Which agent the Co-Coach talks to (null provider = offline engine). Not secret: the key is in [KeyVault]. */
    var agent: AgentConfig
        get() = AgentConfig(
            provider = sp.getString("agentProvider", null)?.let { runCatching { AgentProvider.valueOf(it) }.getOrNull() },
            model = sp.getString("agentModel", "") ?: "",
            baseUrl = sp.getString("agentBaseUrl", "") ?: "",
            effort = sp.getString("agentEffort", "high") ?: "high"
        )
        set(value) {
            sp.edit().putString("agentProvider", value.provider?.name).putString("agentModel", value.model)
                .putString("agentBaseUrl", value.baseUrl).putString("agentEffort", value.effort).apply()
        }

    /** The coach's own club game-model notes, sent to the agent and searched by the offline engine. */
    var clubNotes: String
        get() = sp.getString("clubNotes", "") ?: ""
        set(value) { sp.edit().putString("clubNotes", value.take(4000)).apply() }

    /** Coach-typed session topics, offered again in every session's Topic picker. */
    var savedTopics: List<String>
        get() = readList("savedTopics")
        set(value) = writeList("savedTopics", value)

    /** Coach-typed age groups (e.g. "U15 girls"), offered again in the Age group picker. */
    var savedAgeGroups: List<String>
        get() = readList("savedAgeGroups")
        set(value) = writeList("savedAgeGroups", value)

    /** Ids of exercises whose Horizontal / Vertical the coach set by hand while the pitch was still empty. */
    var orientationChosen: List<String>
        get() = readList("orientationChosen")
        set(value) = writeList("orientationChosen", value)

    /** Exercises where the coach dismissed the "Turn to fit" chip. */
    var turnToFitDismissed: List<String>
        get() = readList("turnToFitDismissed")
        set(value) = writeList("turnToFitDismissed", value)

    private fun readList(key: String): List<String> =
        runCatching { Json.decodeFromString<List<String>>(sp.getString(key, null) ?: "[]") }.getOrDefault(emptyList())

    private fun writeList(key: String, value: List<String>) { sp.edit().putString(key, Json.encodeToString(value)).apply() }
}

/**
 * Saved custom tags (topics, age groups): stable insertion order, no case-insensitive duplicates, at most [MAX].
 * Pure, so it is unit tested; storage lives in [AppPrefs].
 */
object SavedTags {
    const val MAX = 50
    const val MAX_LENGTH = 32

    fun clean(value: String): String = value.trim().replace(Regex("\\s+"), " ").take(MAX_LENGTH)

    /** Adds [value] at the end unless an equal tag (ignoring case) is already saved or built in; drops the oldest past [MAX]. */
    fun add(saved: List<String>, value: String, builtIn: List<String> = emptyList()): List<String> {
        val v = clean(value)
        if (v.isEmpty() || saved.any { it.equals(v, true) } || builtIn.any { it.equals(v, true) }) return saved
        return (saved + v).takeLast(MAX)
    }

    fun remove(saved: List<String>, value: String): List<String> = saved.filterNot { it.equals(value, true) }

    /** Built-ins first, then saved tags, without case-insensitive repeats and without those in [exclude]. */
    fun options(builtIn: List<String>, saved: List<String>, exclude: List<String> = emptyList()): List<String> {
        val out = ArrayList<String>()
        (builtIn + saved).forEach { t -> if (out.none { it.equals(t, true) } && exclude.none { it.equals(t, true) }) out += t }
        return out
    }
}
