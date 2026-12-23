package com.openpitchai.app

import androidx.compose.material.icons.automirrored.outlined.HelpOutline
import androidx.compose.ui.res.stringResource
import androidx.compose.material.icons.outlined.Info

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.DarkMode
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.Groups
import androidx.compose.material.icons.rounded.IosShare
import androidx.compose.material.icons.rounded.LightMode
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.res.painterResource
import androidx.compose.foundation.Image
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.openpitchai.app.ui.theme.LocalStudio

private enum class LibraryFilter(val label: String) { ALL("All"), SESSIONS("Sessions"), EXERCISES("Exercises"), TEAM("Team") }

/** Two big choices (New Session, New Exercise), a quick-resume strip and the saved library. */
@Composable
fun StartScreen(
    recent: List<RecentItem>,
    night: Boolean,
    onToggleNight: () -> Unit,
    onAbout: () -> Unit,
    /** Opens the "How to use" guide (the ? button beside the About button). */
    onHelp: () -> Unit,
    updateAvailable: String?,
    onNewExercise: () -> Unit,
    onNewSession: () -> Unit,
    onOpen: (RecentItem) -> Unit,
    onDelete: (RecentItem) -> Unit,
    /** Team sync: the Team tab's content, the header button and the "Share with team" menu item. Null hides them. */
    team: StartTeam? = null,
    /** Opens the "Support Future Stars" page; null hides the heart (no donate link configured). */
    onSupport: (() -> Unit)? = null
) {
    val context = LocalContext.current
    var filter by remember { mutableStateOf(LibraryFilter.ALL) }
    var connect by remember { mutableStateOf(false) }
    val hub = LocalAgentHub.current
    if (hub != null && connect) ConnectAgentSheet(hub, onDismiss = { connect = false })
    val dir = LocalLayoutDirection.current
    val insets = WindowInsets.safeDrawing.asPaddingValues()
    val filtered = recent.filter {
        when (filter) { LibraryFilter.ALL, LibraryFilter.TEAM -> true; LibraryFilter.SESSIONS -> it.kind == ItemKind.SESSION; LibraryFilter.EXERCISES -> it.kind == ItemKind.EXERCISE }
    }
    val share: (RecentItem) -> Unit = { item ->
        item.exercise?.let { StorageAndExport.shareExerciseFile(context, it) }
        item.session?.let { StorageAndExport.shareSessionFile(context, it) }
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background),
        contentPadding = PaddingValues(
            start = insets.calculateStartPadding(dir) + 20.dp, end = insets.calculateEndPadding(dir) + 20.dp,
            top = insets.calculateTopPadding() + 8.dp, bottom = insets.calculateBottomPadding() + 24.dp
        ),
        verticalArrangement = Arrangement.spacedBy(0.dp)
    ) {
        item {
            Row(Modifier.fillMaxWidth().height(64.dp), verticalAlignment = Alignment.CenterVertically) {
                Wordmark(Modifier.weight(1f))
                team?.let { t ->
                    IconButton(onClick = t.onTeams) {
                        Box {
                            Icon(Icons.Rounded.Groups, contentDescription = "Teams and devices" + if (t.status.state != "off") ", sync ${t.status.state}" else "")
                            if (t.status.state != "off") Box(
                                Modifier.align(Alignment.TopEnd).size(8.dp).clip(CircleShape).background(
                                    when (t.status.state) { "live" -> Color(0xFF16A34A); "connecting" -> Color(0xFFF59E0B); else -> MaterialTheme.colorScheme.outline }
                                )
                            )
                        }
                    }
                }
                IconButton(onClick = onToggleNight) {
                    Icon(if (night) Icons.Rounded.LightMode else Icons.Rounded.DarkMode, contentDescription = if (night) "Switch to Daylight Studio" else "Switch to Night Studio")
                }
                IconButton(onClick = onHelp) {
                    Icon(Icons.AutoMirrored.Outlined.HelpOutline, contentDescription = stringResource(R.string.help_open_cd))
                }
                IconButton(onClick = onAbout) {
                    Icon(Icons.Outlined.Info, contentDescription = "About OpenPitchAI and updates")
                }
            }
            if (updateAvailable != null) {
                Surface(
                    onClick = onAbout, shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.primaryContainer,
                    modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp)
                ) {
                    Text(
                        "OpenPitchAI $updateAvailable is available. See what's new",
                        style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onPrimaryContainer,
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp)
                    )
                }
            }
            Row(Modifier.fillMaxWidth().padding(bottom = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "Free session planner. Everything saves on this phone.",
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f)
                )
                if (onSupport != null) IconButton(onClick = onSupport) {
                    Icon(Icons.Rounded.Favorite, contentDescription = "Support Future Stars", tint = MaterialTheme.colorScheme.primary)
                }
            }
        }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                ChoiceCard(
                    title = "New session", body = "Plan a full practice, slot by slot",
                    filled = false, modifier = Modifier.weight(1f), onClick = onNewSession
                ) { SessionGlyph(Modifier.size(64.dp, 52.dp)) }
                ChoiceCard(
                    title = "New exercise", body = "Sketch one drill on a blank pitch",
                    filled = true, modifier = Modifier.weight(1f), onClick = onNewExercise
                ) { ExerciseGlyph(Modifier.size(64.dp, 52.dp)) }
            }
        }
        hub?.let { h ->
            item { CoCoachEntryCard(h, onConnect = { connect = true }, modifier = Modifier.padding(top = 12.dp)) }
        }

        if (recent.isEmpty()) {
            if (team != null) item {
                Column(Modifier.padding(top = 32.dp)) {
                    SectionTitle("Team")
                    team.tab()
                }
            }
            item {
                Column(Modifier.padding(top = 32.dp)) {
                    SectionTitle("Recent")
                    Surface(
                        shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surface,
                        border = BorderStroke(1.dp, LocalStudio.current.hairline), modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(Modifier.padding(20.dp)) {
                            Text("Nothing here yet", style = MaterialTheme.typography.titleSmall)
                            Text(
                                "Exercises and sessions you make appear here, ready to pick up again. Saved exercises can be dropped into any session.",
                                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(top = 4.dp)
                            )
                        }
                    }
                }
            }
        } else {
            item {
                SectionTitle("Pick up where you left off", Modifier.padding(top = 28.dp))
                LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    items(recent.take(8), key = { "r" + it.kind + it.id }) { item -> ResumeCard(item, onOpen) }
                }
            }
            item {
                Row(Modifier.padding(top = 28.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("Library", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f).semantics { heading() })
                    LibraryFilter.entries.filter { it != LibraryFilter.TEAM || team != null }.forEach { f ->
                        FilterPill(f.label, filter == f) { filter = f }
                    }
                }
            }
            if (filter == LibraryFilter.TEAM && team != null) item { team.tab() }
            else items(filtered, key = { "l" + it.kind + it.id }) { item ->
                LibraryRow(
                    item, onOpen = { onOpen(item) }, onShare = { share(item) }, onDelete = { onDelete(item) },
                    shared = team?.sharedIds?.contains(item.id) == true,
                    onShareToTeam = team?.takeIf { it.hasTeams }?.let { t -> { t.onShareToTeam(item) } }
                )
            }
            if (filtered.isEmpty() && filter != LibraryFilter.TEAM) item {
                Text(
                    if (filter == LibraryFilter.SESSIONS) "No sessions yet. Start one with New session." else "No exercises yet.",
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(vertical = 16.dp)
                )
            }
        }
    }
}

@Composable
private fun Wordmark(modifier: Modifier) {
    val cs = MaterialTheme.colorScheme
    val measurer = androidx.compose.ui.text.rememberTextMeasurer()
    val base = MaterialTheme.typography.headlineMedium
    val name = buildAnnotatedString {
        append("OpenPitch")
        withStyle(SpanStyle(color = cs.primary)) { append("AI") }
    }
    // The app icon's tile (docs/brand: Night pitch) beside the name, as on the website header. With four buttons beside
    // it the name steps down a size until it fits whole; if even the smallest step cannot (a 360 dp phone at a large
    // font), the tile stands alone, because it already spells OPAI. Never a clipped "OpenPitch".
    androidx.compose.foundation.layout.BoxWithConstraints(modifier.semantics(mergeDescendants = true) { heading(); contentDescription = "OpenPitchAI" }) {
        val room = constraints.maxWidth - with(androidx.compose.ui.platform.LocalDensity.current) { (38.dp + 10.dp).roundToPx() }
        val style = listOf(28f, 26f, 24f, 22f, 20f, 18f).map { base.copy(fontSize = it.sp) }
            .firstOrNull { measurer.measure(name, it, maxLines = 1, softWrap = false).size.width <= room }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Image(painterResource(R.drawable.ic_brand_tile), null, Modifier.size(38.dp).clip(RoundedCornerShape(10.dp)))
            if (style != null) Text(
                name, style = style, color = cs.onBackground, maxLines = 1, softWrap = false,
                modifier = Modifier.padding(start = 10.dp).clearAndSetSemantics { }
            )
        }
    }
}

@Composable
private fun SectionTitle(text: String, modifier: Modifier = Modifier) {
    Text(text, style = MaterialTheme.typography.titleMedium, modifier = modifier.padding(bottom = 10.dp).semantics { heading() })
}

@Composable
private fun ChoiceCard(
    title: String, body: String, filled: Boolean, modifier: Modifier, onClick: () -> Unit, art: @Composable () -> Unit
) {
    val cs = MaterialTheme.colorScheme
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(if (pressed) 0.97f else 1f, tween(110), label = "press")
    val fg = if (filled) cs.onPrimary else cs.onSurface
    val sub = if (filled) cs.onPrimary.copy(alpha = 0.86f) else cs.onSurfaceVariant
    Surface(
        modifier = modifier.heightIn(min = if (androidx.compose.ui.platform.LocalConfiguration.current.screenHeightDp < 520) 132.dp else 184.dp).scale(scale),
        shape = RoundedCornerShape(24.dp),
        color = if (filled) cs.primary else cs.surface,
        border = if (filled) null else BorderStroke(1.dp, LocalStudio.current.hairline),
        shadowElevation = if (filled) 2.dp else 0.dp,
        onClick = onClick,
        interactionSource = interaction
    ) {
        Column(Modifier.padding(16.dp).semantics(mergeDescendants = true) { role = Role.Button }) {
            Row(verticalAlignment = Alignment.Top) {
                Box(Modifier.weight(1f)) { art() }
                Box(
                    Modifier.size(36.dp).clip(CircleShape).background(if (filled) cs.onPrimary.copy(alpha = 0.18f) else cs.primaryContainer),
                    contentAlignment = Alignment.Center
                ) { Icon(Icons.Rounded.Add, null, tint = if (filled) cs.onPrimary else cs.onPrimaryContainer) }
            }
            Spacer(Modifier.weight(1f).heightIn(min = 16.dp))
            androidx.compose.foundation.text.BasicText(
                title, style = MaterialTheme.typography.titleLarge.copy(color = fg), maxLines = 1,
                autoSize = androidx.compose.foundation.text.TextAutoSize.StepBased(minFontSize = 14.sp, maxFontSize = MaterialTheme.typography.titleLarge.fontSize, stepSize = 0.5.sp)
            )
            Text(body, style = MaterialTheme.typography.bodySmall, color = sub, modifier = Modifier.padding(top = 2.dp))
        }
    }
}

/** Three stacked slot bars with time stubs: a session at a glance. */
@Composable
private fun SessionGlyph(modifier: Modifier) {
    val cs = MaterialTheme.colorScheme
    val accent = cs.primary; val soft = cs.primaryContainer; val line = LocalStudio.current.hairline
    Canvas(modifier) {
        val rowH = size.height / 3.4f
        val widths = floatArrayOf(0.55f, 0.9f, 0.72f)
        for (i in 0..2) {
            val y = i * rowH * 1.2f
            drawRoundRect(soft, Offset(0f, y), Size(size.width, rowH), CornerRadius(rowH / 2))
            drawRoundRect(if (i == 1) accent else line, Offset(0f, y), Size(size.width * widths[i], rowH), CornerRadius(rowH / 2))
            drawCircle(Color.White, rowH * 0.22f, Offset(rowH / 2, y + rowH / 2))
        }
    }
}

/** A mini turf patch with a pass between two players: the editor at a glance. */
@Composable
private fun ExerciseGlyph(modifier: Modifier) {
    Canvas(modifier) {
        val turf = Color(0xFF2E8B57)
        drawRoundRect(turf, Offset.Zero, size, CornerRadius(10.dp.toPx()))
        val w = size.width; val h = size.height
        drawRoundRect(Color.White.copy(alpha = 0.9f), Offset(w * 0.3f, 0f), Size(w * 0.4f, h * 0.28f), CornerRadius(1f), style = androidx.compose.ui.graphics.drawscope.Stroke(1.4.dp.toPx()))
        drawLine(Color.White, Offset(w * 0.28f, h * 0.7f), Offset(w * 0.64f, h * 0.48f), 2.dp.toPx())
        drawCircle(Color.White, 6.dp.toPx(), Offset(w * 0.25f, h * 0.72f)); drawCircle(Color(0xFF2563EB), 4.6.dp.toPx(), Offset(w * 0.25f, h * 0.72f))
        drawCircle(Color.White, 6.dp.toPx(), Offset(w * 0.72f, h * 0.44f)); drawCircle(Color(0xFF2563EB), 4.6.dp.toPx(), Offset(w * 0.72f, h * 0.44f))
        drawCircle(Color.White, 6.dp.toPx(), Offset(w * 0.5f, h * 0.84f)); drawCircle(Color(0xFFFACC15), 4.6.dp.toPx(), Offset(w * 0.5f, h * 0.84f))
    }
}

private fun RecentItem.meta(): String = when (kind) {
    ItemKind.EXERCISE -> listOfNotNull(
        PRESET_SHORT[exercise!!.graphic.pitch],
        exercise.graphic.players.size.takeIf { it > 0 }?.let { playersLabel(it) },
        exercise.durationMinutes?.let { "$it min" }
    ).joinToString(" · ")
    ItemKind.SESSION -> {
        val n = session!!.exercises.size
        val mins = session.exercises.sumOf { it.durationMinutes ?: 0 }
        listOfNotNull(
            session.ageGroup,
            "$n exercise${if (n == 1) "" else "s"}",
            mins.takeIf { it > 0 }?.let { "$it min" },
            session.topicTags.firstOrNull()
        ).joinToString(" · ")
    }
}

private fun RecentItem.previewGraphic(): Graphic? = exercise?.graphic ?: session?.exercises?.firstOrNull()?.graphic

@Composable
private fun KindTag(kind: ItemKind) {
    val cs = MaterialTheme.colorScheme
    val session = kind == ItemKind.SESSION
    Text(
        if (session) "Session" else "Exercise",
        style = MaterialTheme.typography.labelSmall,
        color = if (session) cs.onPrimaryContainer else cs.onSurfaceVariant,
        modifier = Modifier.clip(RoundedCornerShape(6.dp)).background(if (session) cs.primaryContainer else cs.surfaceVariant)
            .padding(horizontal = 6.dp, vertical = 2.dp)
    )
}

@Composable
private fun ResumeCard(item: RecentItem, onOpen: (RecentItem) -> Unit) {
    Surface(
        onClick = { onOpen(item) },
        shape = RoundedCornerShape(18.dp), color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, LocalStudio.current.hairline),
        modifier = Modifier.width(176.dp).semantics { contentDescription = "Open ${item.title}, ${if (item.kind == ItemKind.SESSION) "session" else "exercise"}" }
    ) {
        Column(Modifier.padding(8.dp)) {
            val g = item.previewGraphic()
            if (g != null) ThumbBox(g, Modifier.fillMaxWidth().height(112.dp))
            else Box(Modifier.fillMaxWidth().height(112.dp).clip(RoundedCornerShape(10.dp)).background(MaterialTheme.colorScheme.surfaceVariant), contentAlignment = Alignment.Center) {
                SessionGlyph(Modifier.size(64.dp, 52.dp))
            }
            Text(item.title, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 8.dp, start = 4.dp, end = 4.dp))
            Row(Modifier.padding(start = 4.dp, top = 4.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                KindTag(item.kind)
                Text(item.meta(), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1,
                    overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(start = 6.dp))
            }
        }
    }
}

@Composable
private fun FilterPill(label: String, on: Boolean, onClick: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    Box(
        Modifier.heightIn(min = 40.dp).clip(RoundedCornerShape(20.dp)).clickable(onClick = onClick)
            .semantics { role = Role.Tab; contentDescription = "Show $label" },
        contentAlignment = Alignment.Center
    ) {
        Text(
            label, style = MaterialTheme.typography.labelLarge, color = if (on) cs.onSecondary else cs.onSurfaceVariant,
            modifier = Modifier.clip(RoundedCornerShape(16.dp)).background(if (on) cs.secondary else Color.Transparent).padding(horizontal = 12.dp, vertical = 6.dp)
        )
    }
}

@Composable
private fun LibraryRow(
    item: RecentItem, onOpen: () -> Unit, onShare: () -> Unit, onDelete: () -> Unit,
    shared: Boolean = false, onShareToTeam: (() -> Unit)? = null
) {
    var menu by remember { mutableStateOf(false) }
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).clickable(onClick = onOpen)
            .semantics(mergeDescendants = true) { role = Role.Button }
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        val g = item.previewGraphic()
        if (g != null) ThumbBox(g, Modifier.size(72.dp, 56.dp))
        else Box(Modifier.size(72.dp, 56.dp).clip(RoundedCornerShape(10.dp)).background(MaterialTheme.colorScheme.surfaceVariant), contentAlignment = Alignment.Center) {
            SessionGlyph(Modifier.size(40.dp, 30.dp))
        }
        Column(Modifier.weight(1f).padding(horizontal = 14.dp)) {
            Text(item.title, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Row(Modifier.padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                KindTag(item.kind)
                if (shared) Icon(Icons.Rounded.Groups, contentDescription = "Shared with a team", tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.padding(start = 6.dp).size(16.dp))
                Text(item.meta(), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(start = 6.dp))
            }
        }
        Box {
            IconButton(onClick = { menu = true }) { Icon(Icons.Rounded.MoreVert, contentDescription = "Options for ${item.title}") }
            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }, shape = RoundedCornerShape(16.dp)) {
                if (onShareToTeam != null) DropdownMenuItem(
                    text = { Text(if (shared) "Shared with team" else "Share with team") }, leadingIcon = { Icon(Icons.Rounded.Groups, null) },
                    onClick = { menu = false; onShareToTeam() }
                )
                DropdownMenuItem(text = { Text("Share file") }, leadingIcon = { Icon(Icons.Rounded.IosShare, null) }, onClick = { menu = false; onShare() })
                DropdownMenuItem(
                    text = { Text("Delete", color = LocalStudio.current.danger) },
                    leadingIcon = { Icon(Icons.Rounded.DeleteOutline, null, tint = LocalStudio.current.danger) },
                    onClick = { menu = false; onDelete() }
                )
            }
        }
    }
}

/** What the start screen needs from team sync. */
class StartTeam(
    val status: com.openpitchai.app.sync.SyncStatus,
    val hasTeams: Boolean,
    val sharedIds: Set<String>,
    val onTeams: () -> Unit,
    val onShareToTeam: (RecentItem) -> Unit,
    val tab: @Composable () -> Unit
)
