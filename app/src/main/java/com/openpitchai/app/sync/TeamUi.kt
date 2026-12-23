package com.openpitchai.app.sync

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Block
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Computer
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Dialpad
import androidx.compose.material.icons.rounded.Groups
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material.icons.rounded.LinkOff
import androidx.compose.material.icons.rounded.PersonAdd
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.QrCodeScanner
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.openpitchai.app.DesignTokens
import com.openpitchai.app.ItemKind
import com.openpitchai.app.RecentItem
import com.openpitchai.app.ThumbBox
import com.openpitchai.app.playersLabel
import com.openpitchai.app.ui.theme.LocalStudio
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

// ---------------------------------------------------------------- state

/** The engine's state for the screens, refreshed whenever the engine changes. */
@Composable
fun rememberSyncSnapshot(hub: SyncHub): SyncSnapshot {
    val snap by hub.engine.published.collectAsState()
    return snap
}

/** Turns relay and link errors into one sentence a coach can act on. */
fun friendly(e: Throwable): String = when (e) {
    is LinkException -> e.message ?: "This link is damaged."
    is SyncEngine.PinJoinException -> e.message ?: "The PIN did not work."
    is RelayException -> when (e.code) {
        "admin_cannot_leave" -> "You are the team admin. Hand the team to another coach first, or delete it."
        "not_admin" -> "Only the team admin can do that."
        "pin_denied" -> "The coach declined your request."
        "network" -> "Could not reach the sync server. Check the connection and try again."
        "bad_invite" -> "This invite is no longer valid. Ask a team member for a fresh QR code."
        "not_found", "bad_pin", "pin_not_found" -> if (e.status == 404) "That PIN is wrong or has expired. Ask for a fresh one." else e.message ?: "Not found."
        "expired" -> e.message ?: "That PIN expired."
        "full" -> "This team is full."
        "rate_limited" -> "Too many tries. Wait a few minutes and try again."
        "insecure_relay" -> "This sync server is not secure (HTTPS)."
        else -> e.message ?: "The sync server said no (${e.status})."
    }
    else -> e.message ?: "Something went wrong."
}

private fun copyText(context: Context, label: String, text: String) {
    context.getSystemService(ClipboardManager::class.java)?.setPrimaryClip(ClipData.newPlainText(label, text))
}

private fun shareText(context: Context, title: String, text: String) {
    context.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text).putExtra(Intent.EXTRA_SUBJECT, title), title))
}

// ---------------------------------------------------------------- shared pieces

@Composable
private fun PageHeader(title: String, onBack: () -> Unit, actions: @Composable () -> Unit = {}) {
    Row(Modifier.fillMaxWidth().heightIn(min = 64.dp).padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back") }
        Text(title, style = MaterialTheme.typography.titleLarge, maxLines = 1, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f).semantics { heading() })
        actions()
    }
}

@Composable
private fun Page(title: String, onBack: () -> Unit, actions: @Composable () -> Unit = {}, content: @Composable () -> Unit) {
    val insets = WindowInsets.safeDrawing.asPaddingValues()
    val dir = LocalLayoutDirection.current
    Column(
        Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)
            .padding(start = insets.calculateStartPadding(dir), end = insets.calculateEndPadding(dir), top = insets.calculateTopPadding())
    ) {
        PageHeader(title, onBack, actions)
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(start = 20.dp, end = 20.dp, bottom = insets.calculateBottomPadding() + 24.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) { content() }
    }
}

@Composable
fun SyncCard(title: String? = null, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    Surface(
        shape = RoundedCornerShape(DesignTokens.Chrome.CARD_RADIUS.dp), color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, LocalStudio.current.hairline), modifier = modifier.fillMaxWidth()
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            if (title != null) Text(title, style = MaterialTheme.typography.titleMedium, modifier = Modifier.semantics { heading() })
            content()
        }
    }
}

@Composable
private fun Muted(text: String, modifier: Modifier = Modifier) =
    Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = modifier)

@Composable
private fun ErrorText(text: String?) {
    if (text != null) Text(text, style = MaterialTheme.typography.bodyMedium, color = LocalStudio.current.danger,
        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
}

/** A clock that ticks once a second while [active], for countdowns. */
@Composable
fun rememberTicker(active: Boolean): Long {
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(active) { while (active) { now = System.currentTimeMillis(); delay(1000) } }
    return now
}

/** 4:32 */
fun clock(ms: Long): String { val t = maxOf(0L, ms) / 1000; return "${t / 60}:${(t % 60).toString().padStart(2, '0')}" }

/** The four safety-code digits, large and monospaced, read out digit by digit. */
@Composable
private fun SafetyCode(code: String, modifier: Modifier = Modifier) {
    val spaced = code.chunked(1).joinToString(" ")
    Text(spaced, fontFamily = FontFamily.Monospace, fontSize = 36.sp, fontWeight = FontWeight.Bold, modifier = modifier.semantics { contentDescription = "Safety code $spaced" })
}

/** Round initials badge plus a name: who made a team item. */
@Composable
fun AuthorBadge(name: String, mine: Boolean, modifier: Modifier = Modifier) {
    val cs = MaterialTheme.colorScheme
    val initials = name.split(' ', '-').filter { it.isNotBlank() }.take(2).joinToString("") { it.first().uppercase() }.ifBlank { "?" }
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        Box(
            Modifier.size(20.dp).clip(CircleShape).background(if (mine) cs.primary else cs.secondaryContainer),
            contentAlignment = Alignment.Center
        ) { Text(initials, fontSize = 9.sp, fontWeight = FontWeight.Bold, color = if (mine) cs.onPrimary else cs.onSecondaryContainer) }
        Text(if (mine) "You" else name, style = MaterialTheme.typography.labelMedium, color = cs.onSurfaceVariant, maxLines = 1,
            overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(start = 6.dp))
    }
}

@Composable
private fun MemberName(name: String, me: Boolean, subtitle: String, modifier: Modifier = Modifier) {
    val cs = MaterialTheme.colorScheme
    val initials = name.split(' ', '-').filter { it.isNotBlank() }.take(2).joinToString("") { it.first().uppercase() }.ifBlank { "?" }
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(36.dp).clip(CircleShape).background(if (me) cs.primary else cs.secondaryContainer), contentAlignment = Alignment.Center) {
            Text(initials, fontSize = 13.sp, fontWeight = FontWeight.Bold, color = if (me) cs.onPrimary else cs.onSecondaryContainer)
        }
        Column(Modifier.weight(1f).padding(start = 12.dp)) {
            Text(name, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (subtitle.isNotBlank()) Text(subtitle, style = MaterialTheme.typography.labelMedium, color = cs.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

/** "Live", "Connecting…", "Offline · 2 waiting": the push channel and the outbox at a glance. */
@Composable
fun SyncStatusPill(status: SyncStatus, modifier: Modifier = Modifier) {
    if (status.state == "off") return
    val cs = MaterialTheme.colorScheme
    val (dot, label) = when (status.state) {
        "live" -> Color(0xFF16A34A) to "Live"
        "connecting" -> Color(0xFFF59E0B) to "Connecting…"
        else -> cs.outline to "Offline"
    }
    val text = label + if (status.pending > 0) " · ${status.pending} waiting" else ""
    Row(
        modifier.clip(RoundedCornerShape(12.dp)).background(cs.surfaceVariant).padding(horizontal = 10.dp, vertical = 4.dp)
            .semantics(mergeDescendants = true) { contentDescription = "Sync: $text"; liveRegion = LiveRegionMode.Polite },
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(Modifier.size(8.dp).clip(CircleShape).background(dot))
        Text(text, style = MaterialTheme.typography.labelMedium, color = cs.onSurfaceVariant, modifier = Modifier.padding(start = 6.dp))
    }
}

private fun TeamItemView.meta(): String = when {
    exercise != null -> listOfNotNull(
        com.openpitchai.app.PRESET_SHORT[exercise.graphic.pitch],
        exercise.graphic.players.size.takeIf { it > 0 }?.let { playersLabel(it) },
        exercise.durationMinutes?.let { "$it min" }
    ).joinToString(" · ")
    session != null -> listOfNotNull(
        session.ageGroup, "${session.exercises.size} exercise${if (session.exercises.size == 1) "" else "s"}",
        session.exercises.sumOf { it.durationMinutes ?: 0 }.takeIf { it > 0 }?.let { "$it min" }
    ).joinToString(" · ")
    else -> ""
}

/** One team item in a list: thumbnail, title, kind, who made it; a menu with what this coach may do. */
@Composable
fun TeamItemRow(
    item: TeamItemView, canDelete: Boolean, onOpen: () -> Unit, onCopy: () -> Unit, onDelete: () -> Unit
) {
    var menu by remember { mutableStateOf(false) }
    val cs = MaterialTheme.colorScheme
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).clickable(onClick = onOpen)
            .semantics(mergeDescendants = true) { role = Role.Button; contentDescription = "Open ${item.title} by ${if (item.mine) "you" else item.authorName}" }
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        val g = item.exercise?.graphic ?: item.session?.exercises?.firstOrNull()?.graphic
        if (g != null) ThumbBox(g, Modifier.size(72.dp, 56.dp))
        else Box(Modifier.size(72.dp, 56.dp).clip(RoundedCornerShape(10.dp)).background(cs.surfaceVariant))
        Column(Modifier.weight(1f).padding(horizontal = 14.dp)) {
            Text(item.title, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Row(Modifier.padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    if (item.kind == "session") "Session" else "Exercise", style = MaterialTheme.typography.labelSmall,
                    color = if (item.kind == "session") cs.onPrimaryContainer else cs.onSurfaceVariant,
                    modifier = Modifier.clip(RoundedCornerShape(6.dp)).background(if (item.kind == "session") cs.primaryContainer else cs.surfaceVariant)
                        .padding(horizontal = 6.dp, vertical = 2.dp)
                )
                Text(item.meta(), style = MaterialTheme.typography.labelMedium, color = cs.onSurfaceVariant, maxLines = 1,
                    overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(start = 6.dp))
            }
            AuthorBadge(item.authorName, item.mine, Modifier.padding(top = 6.dp))
        }
        Box {
            IconButton(onClick = { menu = true }) { Icon(Icons.Rounded.MoreVert, contentDescription = "Options for ${item.title}") }
            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }, shape = RoundedCornerShape(16.dp)) {
                if (!item.mine) DropdownMenuItem(text = { Text("Copy to my work") }, leadingIcon = { Icon(Icons.Rounded.ContentCopy, null) }, onClick = { menu = false; onCopy() })
                if (item.mine || canDelete) DropdownMenuItem(
                    text = { Text(if (item.mine) "Stop sharing" else "Remove from team", color = LocalStudio.current.danger) },
                    onClick = { menu = false; onDelete() }
                )
            }
        }
    }
}

// ---------------------------------------------------------------- teams home

/** Teams and devices: your name, your teams, create, join, link a computer, sync status and server. */
@Composable
fun TeamsHomeScreen(
    hub: SyncHub, onBack: () -> Unit, onOpenTeam: (String) -> Unit, onJoin: () -> Unit, onDevices: () -> Unit
) {
    val snap = rememberSyncSnapshot(hub)
    val status by hub.engine.status.collectAsState()
    val scope = rememberCoroutineScope()
    var creating by remember { mutableStateOf(false) }
    var editName by remember { mutableStateOf(false) }
    var serverOpen by remember { mutableStateOf(false) }

    Page("Teams and devices", onBack, actions = { SyncStatusPill(status, Modifier.padding(end = 12.dp)) }) {
        Muted("Share sessions and drills with your staff, and keep this phone in step with your computer. Everything is end-to-end encrypted: the sync server only ever sees scrambled data.")

        SyncCard("Your name") {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(snap.displayName.ifBlank { "Not set" }, style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                TextButton(onClick = { editName = true }) { Text(if (snap.displayName.isBlank()) "Set" else "Change") }
            }
            Muted("Team mates see this next to what you share.")
        }

        SyncCard("Your teams") {
            if (snap.teams.isEmpty()) Muted("No teams yet. Create one for your staff, or join with the QR code or PIN a coach shows you.")
            snap.teams.forEach { t ->
                Row(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable { onOpenTeam(t.sid) }
                        .semantics(mergeDescendants = true) { role = Role.Button }.padding(vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(Modifier.size(40.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primaryContainer), contentAlignment = Alignment.Center) {
                        Icon(Icons.Rounded.Groups, null, tint = MaterialTheme.colorScheme.onPrimaryContainer)
                    }
                    Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                        Text(t.name, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(
                            when {
                                t.space.removed -> "You were removed"
                                t.space.gone -> "Deleted"
                                else -> "${t.space.members.size} coach${if (t.space.members.size == 1) "" else "es"} · ${t.items.size} shared" + if (t.isAdmin) " · Admin" else ""
                            },
                            style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Button(onClick = { creating = true }, modifier = Modifier.heightIn(min = 48.dp)) { Text("Create a team") }
                OutlinedButton(onClick = onJoin, modifier = Modifier.heightIn(min = 48.dp)) {
                    Icon(Icons.Rounded.QrCodeScanner, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("Join")
                }
            }
        }

        SyncCard("Your devices") {
            val linked = snap.pairs.filter { it.space.active }.flatMap { it.others }
            Muted(
                if (linked.isEmpty()) "Link your computer to keep the same library on both. Open the web app on the computer, choose Link devices, then scan its QR code."
                else "Linked: " + linked.joinToString { (it.name ?: "Device") + (it.device?.let { d -> " ($d)" } ?: "") }
            )
            OutlinedButton(onClick = onDevices, modifier = Modifier.heightIn(min = 48.dp)) {
                Icon(Icons.Rounded.Computer, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text(if (linked.isEmpty()) "Link a computer" else "Manage devices")
            }
        }

        SyncCard {
            Row(Modifier.fillMaxWidth().clickable { serverOpen = !serverOpen }.padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("Sync server", style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                Text(if (serverOpen) "Hide" else "Show", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
            }
            if (serverOpen) {
                var url by remember { mutableStateOf(hub.relay) }
                Muted("Used for new teams, links and PINs. Existing teams keep their own server. Your club can run its own (see the relay folder in the source).")
                OutlinedTextField(url, { url = it }, singleLine = true, label = { Text("Server address") }, modifier = Modifier.fillMaxWidth(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri))
                val ok = SyncLinks.allowedRelay(url.trim().trimEnd('/'))
                if (!ok) ErrorText("Use an https:// address (http:// only works on a local network).")
                var saved by remember { mutableStateOf(false) }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    TextButton(enabled = ok, onClick = { hub.relay = url; saved = true }) { Text("Save") }
                    TextButton(onClick = { url = SyncHub.defaultRelay(); hub.relay = url; saved = true }) { Text("Use default") }
                    if (saved && url.trim().trimEnd('/') == hub.relay) Muted("Saved")
                }
            }
        }
    }

    if (editName) NameDialog(snap.displayName, onDismiss = { editName = false }) { n -> scope.launch { hub.engine.setDisplayName(n) }; editName = false }
    if (creating) CreateTeamDialog(hub, snap.displayName, onDismiss = { creating = false }) { sid -> creating = false; onOpenTeam(sid) }
}

@Composable
private fun NameDialog(current: String, onDismiss: () -> Unit, onSave: (String) -> Unit) {
    var v by remember { mutableStateOf(current) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Your name") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Muted("Used in every team and on your linked devices.")
                OutlinedTextField(v, { if (it.length <= 40) v = it }, singleLine = true, label = { Text("Name") }, placeholder = { Text("Coach Sam") })
            }
        },
        confirmButton = { TextButton(enabled = v.isNotBlank(), onClick = { onSave(v) }) { Text("Save") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}

@Composable
private fun CreateTeamDialog(hub: SyncHub, currentName: String, onDismiss: () -> Unit, onCreated: (String) -> Unit) {
    val scope = rememberCoroutineScope()
    var team by remember { mutableStateOf("") }
    var name by remember { mutableStateOf(currentName) }
    var busy by remember { mutableStateOf(false) }
    var err by remember { mutableStateOf<String?>(null) }
    AlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        title = { Text("Create a team") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(team, { if (it.length <= 60) team = it }, singleLine = true, label = { Text("Team name") }, placeholder = { Text("U12 coaches") })
                OutlinedTextField(name, { if (it.length <= 40) name = it }, singleLine = true, label = { Text("Your name, as team mates see it") })
                Muted("You are the team admin: you invite coaches and can remove them.")
                ErrorText(err)
            }
        },
        confirmButton = {
            TextButton(enabled = !busy && team.isNotBlank() && name.isNotBlank(), onClick = {
                busy = true; err = null
                scope.launch {
                    try {
                        if (name.trim() != currentName) hub.engine.setDisplayName(name)
                        val s = hub.engine.createTeam(team, hub.relay)
                        onCreated(s.sid)
                    } catch (e: Exception) { err = friendly(e) } finally { busy = false }
                }
            }) { Text(if (busy) "Creating…" else "Create") }
        },
        dismissButton = { TextButton(enabled = !busy, onClick = onDismiss) { Text("Cancel") } }
    )
}

// ---------------------------------------------------------------- join (team or device)

private enum class JoinMode(val label: String) { SCAN("Scan"), PIN("PIN"), LINK("Link") }

/**
 * Join a team or link this phone to a computer: scan the QR code, type the 6-digit PIN, or paste the link.
 * A link opened from outside the app (App Link) arrives as [initialLink] and goes straight to the confirm step.
 */
@Composable
fun JoinScreen(hub: SyncHub, initialLink: String?, pairing: Boolean, onBack: () -> Unit, onJoined: (SpaceState) -> Unit) {
    val scope = rememberCoroutineScope()
    val snap = rememberSyncSnapshot(hub)
    var mode by remember { mutableStateOf(if (initialLink != null) JoinMode.LINK else JoinMode.SCAN) }
    var params by remember { mutableStateOf<LinkParams?>(initialLink?.let { runCatching { SyncLinks.parse(it) }.getOrNull() }) }
    var err by remember { mutableStateOf(initialLink?.let { l -> runCatching { SyncLinks.parse(l) }.exceptionOrNull()?.let(::friendly) }) }
    var busy by remember { mutableStateOf(false) }
    var sas by remember { mutableStateOf<String?>(null) }
    var deadline by remember { mutableLongStateOf(0L) }
    var failure by remember { mutableStateOf<SyncEngine.PinJoinException?>(null) }
    var pinJob by remember { mutableStateOf<Job?>(null) }
    var pin by remember { mutableStateOf("") }
    var link by remember { mutableStateOf(initialLink ?: "") }
    var name by remember(snap.displayName) { mutableStateOf(snap.displayName) }

    fun accept(text: String) {
        err = null
        try { params = SyncLinks.parse(text) } catch (e: Exception) { err = friendly(e) }
    }

    fun join(p: LinkParams) {
        busy = true; err = null
        scope.launch {
            try {
                if (name.isNotBlank() && name.trim() != snap.displayName) hub.engine.setDisplayName(name)
                onJoined(hub.engine.joinByParams(p))
            } catch (e: Exception) { err = friendly(e) } finally { busy = false }
        }
    }

    val p = params
    if (p != null) {
        val pair = p.t == "pair"
        Page(if (pair) "Link this phone" else "Join ${p.n ?: "team"}", onBack = { if (initialLink != null) onBack() else params = null }) {
            SyncCard {
                Text(if (pair) "Link this phone to your computer" else "Join “${p.n ?: "this team"}”", style = MaterialTheme.typography.titleMedium)
                Muted(
                    if (pair) "Both devices will keep the same library, and teams you belong to come along, so you are the same coach everywhere."
                    else "You will see what the team shares and can share your own work. Only the author of an item can change it; copy anything to make your own version."
                )
                Muted("Sync server: ${SyncLinks.relayBase(p.r).substringAfter("://")}")
                if (!pair || snap.displayName.isBlank()) OutlinedTextField(name, { if (it.length <= 40) name = it }, singleLine = true,
                    label = { Text("Your name, as team mates see it") }, modifier = Modifier.fillMaxWidth())
                ErrorText(err)
                Button(enabled = !busy && (pair || name.isNotBlank()), onClick = { join(p) }, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                    if (busy) { CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp); Spacer(Modifier.width(8.dp)) }
                    Text(if (pair) "Link" else "Join team")
                }
            }
        }
        return
    }

    Page(if (pairing) "Link a computer" else "Join a team", onBack) {
        Muted(
            if (pairing) "On the computer, open the web app and choose Link devices. Then scan the QR code it shows, or type its PIN."
            else "Ask a coach in the team to open Invite, then scan the QR code, type the PIN, or paste the link they sent."
        )
        Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp)).background(MaterialTheme.colorScheme.surfaceVariant).padding(4.dp)) {
            JoinMode.entries.forEach { m ->
                val on = m == mode
                Box(
                    Modifier.weight(1f).heightIn(min = 44.dp).clip(RoundedCornerShape(20.dp))
                        .background(if (on) MaterialTheme.colorScheme.surface else Color.Transparent)
                        .clickable { mode = m; err = null }.semantics { role = Role.Tab },
                    contentAlignment = Alignment.Center
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(when (m) { JoinMode.SCAN -> Icons.Rounded.QrCodeScanner; JoinMode.PIN -> Icons.Rounded.Dialpad; JoinMode.LINK -> Icons.Rounded.Link }, null, Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp)); Text(m.label, style = MaterialTheme.typography.labelLarge)
                    }
                }
            }
        }
        when (mode) {
            JoinMode.SCAN -> {
                QrScanner(onResult = ::accept, fallbackHint = "Type the PIN or paste the link instead.")
                Muted("Point the camera at the QR code on the other screen.")
                ErrorText(err)
            }
            JoinMode.PIN -> {
                val f = failure
                if (f != null) SyncCard {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(when (f.reason) { SyncEngine.PinFailure.DENIED -> Icons.Rounded.Block; SyncEngine.PinFailure.EXPIRED -> Icons.Rounded.Schedule; SyncEngine.PinFailure.CANCELLED -> Icons.Rounded.LinkOff },
                            null, tint = LocalStudio.current.danger)
                        Text(when (f.reason) {
                            SyncEngine.PinFailure.DENIED -> "Request declined"
                            SyncEngine.PinFailure.EXPIRED -> "Request timed out"
                            SyncEngine.PinFailure.CANCELLED -> "PIN cancelled"
                        }, style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(start = 10.dp).semantics { heading(); liveRegion = LiveRegionMode.Polite })
                    }
                    Muted(f.message ?: "")
                    Button(onClick = { failure = null; sas = null; pin = "" }, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text("Try another PIN") }
                } else if (sas != null) {
                    val now = rememberTicker(true)
                    SyncCard {
                        Text("Waiting for approval", style = MaterialTheme.typography.titleMedium, modifier = Modifier.semantics { heading() })
                        Text("Safety code", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        SafetyCode(sas!!)
                        Muted("The coach sees your name and these four digits. If their screen shows different digits, they should deny.")
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                            Text("Waiting · ${clock(deadline - now)} left", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(start = 10.dp).semantics { liveRegion = LiveRegionMode.Polite })
                        }
                        TextButton(onClick = { pinJob?.cancel(); pinJob = null; sas = null; busy = false }, modifier = Modifier.heightIn(min = 48.dp)) { Text("Cancel") }
                    }
                } else {
                    OutlinedTextField(
                        pin, { v -> pin = v.filter(Char::isDigit).take(6) }, singleLine = true, label = { Text("6-digit PIN") },
                        textStyle = MaterialTheme.typography.headlineSmall.copy(fontFamily = FontFamily.Monospace, letterSpacing = 6.sp),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword), modifier = Modifier.fillMaxWidth()
                    )
                    if (!pairing) OutlinedTextField(name, { if (it.length <= 40) name = it }, singleLine = true,
                        label = { Text("Your name, as team mates see it") }, modifier = Modifier.fillMaxWidth())
                    Muted("A PIN works once. The coach who shows it sees your name and approves you. It uses this phone's sync server (${hub.relay.substringAfter("://")}).")
                    ErrorText(err)
                    Button(
                        enabled = !busy && pin.length == 6 && (pairing || name.isNotBlank()),
                        onClick = {
                            busy = true; err = null; failure = null
                            val typed = pin
                            pinJob = scope.launch {
                                try {
                                    if (name.isNotBlank() && name.trim() != snap.displayName) hub.engine.setDisplayName(name)
                                    val s = hub.engine.joinByPin(typed, hub.relay, onSas = { code -> sas = code; pin = "" }, onDeadline = { deadline = it })
                                    onJoined(s)
                                } catch (e: CancellationException) { throw e
                                } catch (e: SyncEngine.PinJoinException) { failure = e; sas = null
                                } catch (e: Exception) { err = friendly(e); sas = null } finally { busy = false }
                            }
                        },
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                    ) { Text(if (busy) "Checking…" else "Continue") }
                }
            }
            JoinMode.LINK -> {
                OutlinedTextField(link, { link = it }, label = { Text("Invite link") }, placeholder = { Text("https://…/join#v=1&…") },
                    modifier = Modifier.fillMaxWidth(), minLines = 2, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri))
                ErrorText(err)
                Button(enabled = link.isNotBlank(), onClick = { accept(link.trim()) }, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text("Continue") }
            }
        }
    }
}

// ---------------------------------------------------------------- invite panel (QR, link, PIN)

/** The "<name> wants to join" card: who, the safety code to compare, and two clear buttons. */
@Composable
private fun RequestPanel(req: JoinRequest, pair: Boolean, leftMs: Long, busy: Boolean, onApprove: () -> Unit, onDeny: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    Surface(shape = RoundedCornerShape(16.dp), color = cs.primaryContainer, contentColor = cs.onPrimaryContainer, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Text(
                when {
                    req.name == null -> "Someone entered the PIN…"
                    pair -> "${req.name}'s ${req.device ?: "device"} wants to link"
                    else -> "${req.name} wants to join"
                },
                style = MaterialTheme.typography.titleMedium, textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                modifier = Modifier.semantics { heading(); liveRegion = LiveRegionMode.Polite }
            )
            Text("Safety code", style = MaterialTheme.typography.labelLarge)
            SafetyCode(req.sas)
            Text(
                if (req.name != null) "Approve only if their screen shows the same four digits." else "Waiting for their name. If you did not give this PIN to anyone, deny it.",
                style = MaterialTheme.typography.bodyMedium, textAlign = androidx.compose.ui.text.style.TextAlign.Center
            )
            // Stacked, so both stay one line at 360dp with a large font.
            Column(Modifier.fillMaxWidth().padding(top = 4.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = onApprove, enabled = !busy && req.name != null, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                    Icon(Icons.Rounded.Check, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("Approve")
                }
                OutlinedButton(
                    onClick = onDeny, enabled = !busy, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                    border = BorderStroke(1.dp, LocalStudio.current.danger)
                ) { Text("Deny", color = LocalStudio.current.danger) }
            }
            Text("${clock(leftMs)} to decide", style = MaterialTheme.typography.labelMedium)
        }
    }
}

@Composable
private fun InvitePanel(hub: SyncHub, s: SpaceSnap, title: String) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    // Coming back to this panel shows the PIN still open on this device, and any request waiting on it.
    var pinId by remember(s.sid) {
        val now = System.currentTimeMillis()
        mutableStateOf(s.space.pins.entries.filter { (id, p) -> (SyncTime.ms(s.space.requests[id]?.expiresAt ?: p.expiresAt) ?: 0L) > now }
            .maxByOrNull { it.value.expiresAt }?.key)
    }
    var err by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    val link = s.link
    val pair = !s.space.isTeam
    @Composable fun LinkCard() = SyncCard(title) {
        if (link == null) { Muted("This device is waiting for the team key. It arrives when another member is online."); return@SyncCard }
        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            QrImage(link, "QR code to ${title.lowercase()}", Modifier.widthIn(max = 280.dp).fillMaxWidth())
        }
        Muted("Scan with the other phone's OpenPitchAI (Join → Scan), or with the computer's camera to open the web app.")
        @OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
        androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = { copyText(context, "Invite link", link); err = null }, modifier = Modifier.heightIn(min = 48.dp)) {
                Icon(Icons.Rounded.ContentCopy, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("Copy link")
            }
            OutlinedButton(onClick = { shareText(context, title, link) }, modifier = Modifier.heightIn(min = 48.dp)) {
                Icon(Icons.Rounded.Share, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("Share link")
            }
        }
        Text("Anyone with this code or link can join. Send it only to people you trust.", style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    @Composable fun PinCard() = SyncCard("Use a PIN instead") {
        Muted("For a device that cannot scan. A PIN works once, and you approve who used it.")
        val current = pinId
        val pin = current?.let { s.space.pins[it] }
        val request = current?.let { s.space.requests[it] }
        val answered = current?.let { s.space.claims[it] }
        val live = current != null && (pin != null || answered != null)
        val now = rememberTicker(live)
        val left = (request?.expiresAt ?: pin?.expiresAt)?.let(SyncTime::ms)?.minus(now) ?: 0L
        // Someone may enter the PIN, or a request waits for Approve: a poll-mode relay is asked every ~1.75 s meanwhile (9.6).
        if (live && answered == null && left > 0) androidx.compose.runtime.DisposableEffect(current, request != null) {
            val release = hub.engine.holdFast(left)
            onDispose { release() }
        }
        when {
            !live -> OutlinedButton(onClick = {
                err = null
                scope.launch { try { pinId = hub.engine.createPin(s.sid).inviteId } catch (e: Exception) { err = friendly(e) } }
            }, modifier = Modifier.heightIn(min = 48.dp)) {
                Icon(Icons.Rounded.Dialpad, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("Show a PIN")
            }
            answered != null -> {
                val who = answered.name ?: "They"
                if (answered.outcome == "denied") Text("Denied. $who ${if (answered.name != null) "was" else "were"} told no; nothing was sent.", style = MaterialTheme.typography.bodyLarge)
                else {
                    Text("$who can now ${if (pair) "link" else "join"}. Safety code", style = MaterialTheme.typography.titleSmall)
                    SafetyCode(answered.sas)
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(onClick = { pinId = null }, modifier = Modifier.heightIn(min = 48.dp)) { Text("Done") }
                    OutlinedButton(onClick = {
                        scope.launch { try { pinId = hub.engine.createPin(s.sid).inviteId } catch (e: Exception) { err = friendly(e) } }
                    }, modifier = Modifier.heightIn(min = 48.dp)) { Text("Another PIN") }
                }
            }
            left <= 0 -> {
                Muted(if (request != null) "Nobody answered the request in time, so it expired." else "That PIN expired.")
                OutlinedButton(onClick = {
                    scope.launch { try { pinId = hub.engine.createPin(s.sid).inviteId } catch (e: Exception) { err = friendly(e) } }
                }, modifier = Modifier.heightIn(min = 48.dp)) { Text("New PIN") }
            }
            request != null -> RequestPanel(request, pair, left, busy,
                onApprove = { busy = true; err = null; scope.launch { try { hub.engine.approveRequest(s.sid, request.inviteId) } catch (e: Exception) { err = friendly(e) } finally { busy = false } } },
                onDeny = { busy = true; err = null; scope.launch { try { hub.engine.denyRequest(s.sid, request.inviteId) } catch (e: Exception) { err = friendly(e) } finally { busy = false } } })
            else -> {
                val p = pin!!
                Text("${p.pin.take(3)} ${p.pin.drop(3)}", fontFamily = FontFamily.Monospace, fontSize = 40.sp, fontWeight = FontWeight.Bold,
                    modifier = Modifier.semantics { contentDescription = "PIN ${p.pin.chunked(1).joinToString(" ")}" })
                Muted("${clock(left)} left · waiting for the other device. Keep this screen open.")
            }
        }
        ErrorText(err)
    }
    // A request waiting for a decision comes first: that is what the coach came here for.
    val waiting = pinId?.let { s.space.requests[it] } != null && pinId?.let { s.space.claims[it] } == null
    if (waiting) { PinCard(); LinkCard() } else { LinkCard(); PinCard() }
    // Requests arrive by push; ask now and then in case the push channel is slow.
    val cur = pinId
    if (cur != null && s.space.claims[cur] == null) LaunchedEffect(cur) {
        while (true) { delay(2500); runCatching { hub.engine.refreshInfo(s.sid) } }
    }
}

/** A quiet, non-blocking prompt for a join request that arrives while the coach is elsewhere in the app. */
@Composable
fun JoinRequestBanner(request: OpenRequest, onReview: () -> Unit, modifier: Modifier = Modifier) {
    val cs = MaterialTheme.colorScheme
    val who = request.request.name?.let { if (request.pair) "$it's ${request.request.device ?: "device"}" else it } ?: "Someone"
    Surface(
        shape = RoundedCornerShape(16.dp), color = cs.inverseSurface, contentColor = cs.inverseOnSurface, shadowElevation = 6.dp,
        modifier = modifier.fillMaxWidth().semantics { liveRegion = LiveRegionMode.Polite }
    ) {
        Row(Modifier.padding(start = 14.dp, top = 4.dp, bottom = 4.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Rounded.PersonAdd, null, Modifier.size(20.dp))
            Text(
                if (request.pair) "$who wants to link" else "$who wants to join ${request.spaceName}",
                style = MaterialTheme.typography.bodyMedium, maxLines = 2, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f).padding(horizontal = 10.dp, vertical = 8.dp)
            )
            TextButton(onClick = onReview, modifier = Modifier.heightIn(min = 48.dp)) { Text("Review", color = cs.inversePrimary) }
        }
    }
}

// ---------------------------------------------------------------- one team

/** A destructive step waiting for the coach's yes; [label] names the action on the button. */
private class Confirm(val title: String, val label: String, val body: String, val danger: Boolean = true, val action: () -> Unit)

private enum class TeamTab(val label: String) { LIBRARY("Library"), MEMBERS("Coaches"), INVITE("Invite") }

@Composable
fun TeamScreen(
    hub: SyncHub, sid: String, localItems: () -> List<RecentItem>,
    onBack: () -> Unit, onOpenItem: (TeamItemView) -> Unit, onCopy: (TeamItemView) -> Unit, onMessage: (String) -> Unit,
    openInvite: Int = 0, onInviteOpen: (Boolean) -> Unit = {}
) {
    val snap = rememberSyncSnapshot(hub)
    val status by hub.engine.status.collectAsState()
    val scope = rememberCoroutineScope()
    var tab by remember { mutableStateOf(TeamTab.LIBRARY) }
    var menu by remember { mutableStateOf(false) }
    var confirm by remember { mutableStateOf<Confirm?>(null) }
    var sharing by remember { mutableStateOf(false) }
    var editName by remember { mutableStateOf(false) }
    var handOver by remember { mutableStateOf(false) }
    val t = snap.team(sid)
    LaunchedEffect(sid) { runCatching { hub.engine.sync(sid) } }
    // "Review" on the join-request banner lands on the Invite tab, where Approve and Deny live.
    LaunchedEffect(openInvite) { if (openInvite > 0) tab = TeamTab.INVITE }
    LaunchedEffect(tab) { onInviteOpen(tab == TeamTab.INVITE) }
    androidx.compose.runtime.DisposableEffect(Unit) { onDispose { onInviteOpen(false) } }

    if (t == null) {
        Page("Team", onBack) { Muted(if (snap.loaded) "This team is not on this device." else "Loading…") }
        return
    }
    val s = t.space
    val deleteConfirm = Confirm("Delete the team?", "Delete team", "Everyone loses access and the shared library is deleted from the sync server. Each coach keeps their own work on their own device.") {
        scope.launch { runCatching { hub.engine.deleteTeam(sid) }.onFailure { onMessage(friendly(it)) }.onSuccess { onBack() } }
    }
    fun nameOf(m: Member) = m.name ?: "A coach"
    fun makeAdmin(m: Member, thenLeave: Boolean) = Confirm(
        if (thenLeave) "Make ${nameOf(m)} admin and leave?" else "Make ${nameOf(m)} the admin?",
        if (thenLeave) "Hand over and leave" else "Make admin",
        (if (thenLeave) "" else "You become an ordinary coach. ") + "${nameOf(m)} can then remove coaches, reset the invite and remove items or the whole team. A team has one admin at a time." +
            if (thenLeave) " You stop seeing the team library; your own work stays on this device." else "",
        danger = thenLeave
    ) {
        scope.launch {
            runCatching { hub.engine.makeAdmin(sid, m.id); if (thenLeave) hub.engine.leave(sid) }
                .onFailure { onMessage(friendly(it)) }
                .onSuccess { if (thenLeave) onBack() else onMessage("${nameOf(m)} is now the admin") }
        }
    }
    Page(t.name, onBack, actions = {
        SyncStatusPill(status)
        Box {
            IconButton(onClick = { menu = true }) { Icon(Icons.Rounded.MoreVert, contentDescription = "Team options") }
            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }, shape = RoundedCornerShape(16.dp)) {
                DropdownMenuItem(text = { Text("Your name") }, onClick = { menu = false; editName = true })
                if (t.isAdmin && s.active) DropdownMenuItem(text = { Text("Reset invite code") }, onClick = {
                    menu = false
                    confirm = Confirm("Reset the invite?", "Reset", "The current QR code, link and any open PINs stop working, and the team key changes, so an old code cannot read anything shared from now on. Coaches already in the team are not affected.") {
                        scope.launch { runCatching { hub.engine.resetInvite(sid) }.onFailure { onMessage(friendly(it)) }.onSuccess { onMessage("Invite reset. Show the new code to anyone still joining.") } }
                    }
                })
                if (!s.active) DropdownMenuItem(text = { Text("Remove from this device", color = LocalStudio.current.danger) }, onClick = {
                    menu = false; scope.launch { hub.engine.forget(sid); onBack() }
                })
                else if (t.isAdmin) {
                    DropdownMenuItem(text = { Text("Leave the team") }, onClick = { menu = false; handOver = true })
                    DropdownMenuItem(text = { Text("Delete the team", color = LocalStudio.current.danger) }, onClick = { menu = false; confirm = deleteConfirm })
                }
                else DropdownMenuItem(text = { Text("Leave the team", color = LocalStudio.current.danger) }, onClick = {
                    menu = false
                    confirm = Confirm("Leave the team?", "Leave", "Your own work stays on this device. Items you shared stay with the team until you rejoin and remove them.") {
                        scope.launch { runCatching { hub.engine.leave(sid) }.onFailure { onMessage(friendly(it)) }.onSuccess { onBack() } }
                    }
                })
            }
        }
    }) {
        if (s.removed) SyncCard { Text("You were removed", style = MaterialTheme.typography.titleSmall); Muted("The admin removed you from this team. Your own work is still on this device.") }
        if (s.gone) SyncCard { Text("Team deleted", style = MaterialTheme.typography.titleSmall); Muted("This team was deleted. Your own work is still on this device.") }

        Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp)).background(MaterialTheme.colorScheme.surfaceVariant).padding(4.dp)) {
            TeamTab.entries.filter { it != TeamTab.INVITE || s.active }.forEach { x ->
                val on = x == tab
                Box(
                    Modifier.weight(1f).heightIn(min = 44.dp).clip(RoundedCornerShape(20.dp)).background(if (on) MaterialTheme.colorScheme.surface else Color.Transparent)
                        .clickable { tab = x }.semantics { role = Role.Tab },
                    contentAlignment = Alignment.Center
                ) { Text(x.label, style = MaterialTheme.typography.labelLarge) }
            }
        }

        when (tab) {
            TeamTab.LIBRARY -> {
                if (s.active) Muted("Open any item to view it. Only its author can change it; copy it to make your own version.")
                if (t.locked > 0) Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Rounded.Lock, null, Modifier.size(16.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    Muted(" ${t.locked} item${if (t.locked == 1) "" else "s"} waiting for the team key")
                }
                if (t.items.isEmpty()) SyncCard { Muted("Nothing shared yet. Share a session or drill from your library, and it appears here for the whole team.") }
                t.items.forEach { item ->
                    TeamItemRow(
                        item, canDelete = t.isAdmin,
                        onOpen = { onOpenItem(item) },
                        onCopy = { onCopy(item) },
                        onDelete = {
                            confirm = if (item.mine) Confirm("Stop sharing “${item.title}”?", "Stop sharing", "It leaves the team library. Your own copy stays in your library.") {
                                scope.launch { hub.engine.deleteTeamItem(sid, item.id) }
                            } else Confirm("Remove this item?", "Remove", "“${item.title}” by ${item.authorName} leaves the team library for everyone. Their own copy stays on their device.") {
                                scope.launch { hub.engine.deleteTeamItem(sid, item.id) }
                            }
                        }
                    )
                }
                if (s.active && t.hasKey) Button(onClick = { sharing = true }, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text("Share from my library") }
            }
            TeamTab.MEMBERS -> {
                SyncCard {
                    s.members.sortedWith(compareBy({ it.role != "admin" }, { it.joinedAt })).forEach { m ->
                        val me = m.id == s.memberId
                        var rowMenu by remember { mutableStateOf(false) }
                        Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
                            MemberName(
                                m.name ?: "A coach", me,
                                listOfNotNull(if (me) "You" else null, if (m.role == "admin") "Admin" else "Coach", m.device, if (m.id in s.needsKey) "waiting for the new key" else null).joinToString(" · "),
                                Modifier.weight(1f)
                            )
                            if (t.isAdmin && !me && s.active) Box {
                                IconButton(onClick = { rowMenu = true }) { Icon(Icons.Rounded.MoreVert, contentDescription = "Options for ${nameOf(m)}") }
                                DropdownMenu(expanded = rowMenu, onDismissRequest = { rowMenu = false }, shape = RoundedCornerShape(16.dp)) {
                                    DropdownMenuItem(text = { Text("Make admin") }, leadingIcon = { Icon(Icons.Rounded.Shield, null) }, onClick = { rowMenu = false; confirm = makeAdmin(m, false) })
                                    DropdownMenuItem(text = { Text("Remove from team", color = LocalStudio.current.danger) }, onClick = {
                                        rowMenu = false
                                        confirm = Confirm("Remove ${nameOf(m)}?", "Remove", "They lose access at once and the team key is changed, so nothing shared from now on reaches them. What they already copied stays with them.") {
                                            scope.launch { runCatching { hub.engine.removeMember(sid, m.id) }.onFailure { onMessage(friendly(it)) }.onSuccess { onMessage("${nameOf(m)} removed") } }
                                        }
                                    })
                                }
                            }
                        }
                    }
                }
            }
            TeamTab.INVITE -> InvitePanel(hub, t, "Join ${t.name}")
        }
    }

    confirm?.let { c ->
        AlertDialog(
            onDismissRequest = { confirm = null },
            title = { Text(c.title) }, text = { Text(c.body) },
            confirmButton = { TextButton(onClick = { confirm = null; c.action() }) { Text(c.label, color = if (c.danger) LocalStudio.current.danger else MaterialTheme.colorScheme.primary) } },
            dismissButton = { TextButton(onClick = { confirm = null }) { Text("Cancel") } }
        )
    }
    if (handOver) HandOverDialog(
        others = s.members.filter { it.id != s.memberId }.sortedBy { it.joinedAt }, nameOf = ::nameOf,
        onDismiss = { handOver = false },
        onPick = { m -> handOver = false; confirm = makeAdmin(m, true) },
        onDelete = { handOver = false; confirm = deleteConfirm }
    )
    if (editName) NameDialog(snap.displayName, onDismiss = { editName = false }) { n -> scope.launch { hub.engine.setDisplayName(n) }; editName = false }
    if (sharing) ShareToTeamDialog(t, localItems(), snap.shared, onDismiss = { sharing = false }) { item ->
        sharing = false
        scope.launch { hub.engine.share(sid, item.toLocalRecord()); onMessage("Shared “${item.title}”") }
    }
}

/** An admin who wants to leave picks the next admin first, or deletes the team: leaving never deletes a team. */
@Composable
private fun HandOverDialog(others: List<Member>, nameOf: (Member) -> String, onDismiss: () -> Unit, onPick: (Member) -> Unit, onDelete: () -> Unit) {
    var pick by remember { mutableStateOf(others.firstOrNull()?.id) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (others.isNotEmpty()) "Hand over before you leave" else "You are the only coach") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (others.isEmpty()) Muted("Nobody else is in this team, so there is nobody to hand it to. Delete the team to leave it; your own work stays on this device.")
                else {
                    Muted("You are the admin. Choose who takes over, then you leave.")
                    Column(Modifier.selectableGroup().verticalScroll(rememberScrollState()).heightIn(max = 260.dp)) {
                        others.forEach { m ->
                            Row(
                                Modifier.fillMaxWidth().heightIn(min = 48.dp).clip(RoundedCornerShape(12.dp))
                                    .selectable(selected = pick == m.id, role = Role.RadioButton, onClick = { pick = m.id }),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                RadioButton(selected = pick == m.id, onClick = null, modifier = Modifier.padding(horizontal = 8.dp))
                                Text(nameOf(m), style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }
                    TextButton(onClick = onDelete, modifier = Modifier.heightIn(min = 48.dp)) { Text("Or delete the team for everyone", color = LocalStudio.current.danger) }
                }
            }
        },
        confirmButton = {
            if (others.isNotEmpty()) TextButton(enabled = pick != null, onClick = { others.firstOrNull { it.id == pick }?.let(onPick) }) { Text("Continue") }
            else TextButton(onClick = onDelete) { Text("Delete team", color = LocalStudio.current.danger) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}

fun RecentItem.toLocalRecord() = LocalRecord(
    if (kind == ItemKind.SESSION) "session" else "exercise", id, SyncTime.iso(modified), exercise, session
)

/** Pick something from the library to share with a team. Items already shared are marked. */
@Composable
fun ShareToTeamDialog(team: SpaceSnap, items: List<RecentItem>, shared: Map<String, Map<String, String>>, onDismiss: () -> Unit, onPick: (RecentItem) -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Share with ${team.name}") },
        text = {
            if (items.isEmpty()) Muted("Your library is empty.")
            else LazyColumn(Modifier.heightIn(max = 420.dp), contentPadding = PaddingValues(vertical = 4.dp)) {
                items(items, key = { it.kind.name + it.id }) { r ->
                    val on = shared[r.id]?.containsKey(team.sid) == true
                    Row(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).clickable(enabled = !on) { onPick(r) }.padding(vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        val g = r.exercise?.graphic ?: r.session?.exercises?.firstOrNull()?.graphic
                        if (g != null) ThumbBox(g, Modifier.size(56.dp, 42.dp)) else Box(Modifier.size(56.dp, 42.dp).clip(RoundedCornerShape(8.dp)).background(MaterialTheme.colorScheme.surfaceVariant))
                        Column(Modifier.weight(1f).padding(start = 12.dp)) {
                            Text(r.title, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(if (on) "Already shared" else if (r.kind == ItemKind.SESSION) "Session" else "Exercise",
                                style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Close") } }
    )
}

// ---------------------------------------------------------------- devices

@Composable
fun DevicesScreen(hub: SyncHub, onBack: () -> Unit, onScan: () -> Unit, onMessage: (String) -> Unit, openInvite: Int = 0, onInviteOpen: (Boolean) -> Unit = {}) {
    val snap = rememberSyncSnapshot(hub)
    val scope = rememberCoroutineScope()
    var showCode by remember { mutableStateOf(false) }
    var unlink by remember { mutableStateOf<Pair<SpaceSnap, Member>?>(null) }
    var err by remember { mutableStateOf<String?>(null) }
    val pairs = snap.pairs.filter { it.space.active }
    LaunchedEffect(openInvite) { if (openInvite > 0) showCode = true }
    LaunchedEffect(showCode) { onInviteOpen(showCode) }
    androidx.compose.runtime.DisposableEffect(Unit) { onDispose { onInviteOpen(false) } }

    Page("Your devices", onBack) {
        Muted("Linked devices keep the same library, and teams you belong to come along, so you are the same coach everywhere. Everything is end-to-end encrypted.")
        SyncCard("Link a computer") {
            Muted("On the computer, open the web app and choose Link devices. Then scan the QR code it shows, or type its PIN.")
            Button(onClick = onScan, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                Icon(Icons.Rounded.QrCodeScanner, null, Modifier.size(18.dp)); Spacer(Modifier.width(8.dp)); Text("Scan or type a PIN")
            }
        }
        SyncCard("Linked to this phone") {
            val all = pairs.flatMap { p -> p.others.map { p to it } }
            if (all.isEmpty()) Muted("No linked devices yet.")
            all.forEach { (p, m) ->
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Rounded.Computer, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    Column(Modifier.weight(1f).padding(start = 12.dp)) {
                        Text(m.device ?: "Device", style = MaterialTheme.typography.titleSmall)
                        Text(m.name ?: "", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    TextButton(onClick = { unlink = p to m }) { Text("Unlink", color = LocalStudio.current.danger) }
                }
            }
        }
        SyncCard("Link another phone") {
            if (!showCode) {
                Muted("Show a QR code here and scan it with the other phone.")
                OutlinedButton(onClick = {
                    err = null
                    scope.launch {
                        try { if (pairs.isEmpty()) hub.engine.createPair(hub.relay); showCode = true } catch (e: Exception) { err = friendly(e) }
                    }
                }, modifier = Modifier.heightIn(min = 48.dp)) { Text("Show a code") }
                ErrorText(err)
            }
        }
        if (showCode) snap.pairs.firstOrNull { it.space.active }?.let { InvitePanel(hub, it, "Link another device") }
    }
    unlink?.let { (p, m) ->
        AlertDialog(
            onDismissRequest = { unlink = null },
            title = { Text("Unlink this device?") },
            text = { Text("${m.device ?: "The device"} stops receiving your library and teams. What it already has stays on it.") },
            confirmButton = {
                TextButton(onClick = {
                    unlink = null
                    scope.launch {
                        runCatching { if (p.others.size <= 1) hub.engine.leave(p.sid) else hub.engine.removeMember(p.sid, m.id) }
                            .onFailure { onMessage(friendly(it)) }.onSuccess { onMessage("Unlinked") }
                    }
                }) { Text("Unlink", color = LocalStudio.current.danger) }
            },
            dismissButton = { TextButton(onClick = { unlink = null }) { Text("Cancel") } }
        )
    }
}

// ---------------------------------------------------------------- read-only viewer

/** Someone else's team item: look, don't touch. "Copy to my work" makes an editable copy in the library. */
@Composable
fun TeamItemViewer(item: TeamItemView, onBack: () -> Unit, onCopy: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    Page(item.title, onBack) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            AuthorBadge(item.authorName, item.mine)
            Spacer(Modifier.weight(1f))
            Row(
                Modifier.clip(RoundedCornerShape(12.dp)).background(cs.surfaceVariant).padding(horizontal = 10.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(Icons.Rounded.Lock, null, Modifier.size(14.dp), tint = cs.onSurfaceVariant)
                Text("Read-only", style = MaterialTheme.typography.labelMedium, color = cs.onSurfaceVariant, modifier = Modifier.padding(start = 4.dp))
            }
        }
        Button(onClick = onCopy, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
            Icon(Icons.Rounded.ContentCopy, null, Modifier.size(18.dp)); Spacer(Modifier.width(8.dp)); Text("Copy to my work")
        }
        item.exercise?.let { ExerciseCard(it, big = true) }
        item.session?.let { s ->
            SyncCard {
                Text(listOfNotNull(s.date, s.ageGroup, s.topicTags.takeIf { it.isNotEmpty() }?.joinToString()).joinToString(" · ").ifBlank { "Session" },
                    style = MaterialTheme.typography.labelLarge, color = cs.onSurfaceVariant)
                Text("${s.exercises.size} exercises · ${s.exercises.sumOf { it.durationMinutes ?: 0 }} min", style = MaterialTheme.typography.bodyMedium)
            }
            s.exercises.forEach { ExerciseCard(it, big = false) }
        }
    }
}

@Composable
private fun ExerciseCard(e: com.openpitchai.app.Exercise, big: Boolean) {
    SyncCard {
        Text(e.displayTitle, style = MaterialTheme.typography.titleMedium)
        ThumbBox(e.graphic, Modifier.fillMaxWidth().height(if (big) 300.dp else 200.dp))
        val facts = listOfNotNull(
            e.durationMinutes?.let { "$it min" }, e.sets?.let { "$it sets" }, e.repsOrInterval, e.fieldDimensions, e.intensityLoad?.label,
            e.graphic.players.size.takeIf { it > 0 }?.let { playersLabel(it) }
        )
        if (facts.isNotEmpty()) Text(facts.joinToString(" · "), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
        e.setupNotes?.takeIf { it.isNotBlank() }?.let { Labeled("Setup", it) }
        e.rulesAndScoring?.takeIf { it.isNotBlank() }?.let { Labeled("Rules and scoring", it) }
        if (e.coachingPoints.isNotEmpty()) Labeled("Coaching points", e.coachingPoints.joinToString("\n") { "• $it" })
    }
}

@Composable
private fun Labeled(label: String, text: String) {
    Column {
        Text(label, style = MaterialTheme.typography.labelLarge)
        Text(text, style = MaterialTheme.typography.bodyMedium)
    }
}

// ---------------------------------------------------------------- the Team tab of the library

/** The library's Team tab: every team's shared items, with author badges; or how to start. */
@Composable
fun TeamLibraryTab(
    hub: SyncHub, onOpenTeam: (String) -> Unit, onTeams: () -> Unit, onOpenItem: (TeamItemView) -> Unit, onCopy: (TeamItemView) -> Unit
) {
    val snap = rememberSyncSnapshot(hub)
    val scope = rememberCoroutineScope()
    val teams = snap.teams
    var removing by remember { mutableStateOf<Pair<SpaceSnap, TeamItemView>?>(null) }
    removing?.let { (t, item) ->
        AlertDialog(
            onDismissRequest = { removing = null },
            title = { Text(if (item.mine) "Stop sharing “${item.title}”?" else "Remove this item?") },
            text = { Text(if (item.mine) "It leaves the team library. Your own copy stays in your library." else "“${item.title}” by ${item.authorName} leaves the team library for everyone. Their own copy stays on their device.") },
            confirmButton = { TextButton(onClick = { removing = null; scope.launch { hub.engine.deleteTeamItem(t.sid, item.id) } }) { Text("Confirm", color = LocalStudio.current.danger) } },
            dismissButton = { TextButton(onClick = { removing = null }) { Text("Cancel") } }
        )
    }
    if (teams.isEmpty()) {
        SyncCard(modifier = Modifier.padding(top = 4.dp)) {
            Text("Plan with your staff", style = MaterialTheme.typography.titleSmall)
            Muted("Create a team, invite coaches with a QR code, and share sessions and drills. Everyone keeps their own work; team items open read-only for everyone but the author.")
            Button(onClick = onTeams, modifier = Modifier.heightIn(min = 48.dp)) { Icon(Icons.Rounded.Groups, null, Modifier.size(18.dp)); Spacer(Modifier.width(8.dp)); Text("Set up a team") }
        }
        return
    }
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        teams.forEach { t ->
            Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Rounded.Groups, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.primary)
                Text(t.name, style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f).padding(start = 6.dp), maxLines = 1, overflow = TextOverflow.Ellipsis)
                TextButton(onClick = { onOpenTeam(t.sid) }) { Text("Open team") }
            }
            if (!t.space.active) Muted(if (t.space.removed) "You were removed from this team." else "This team was deleted.")
            else if (t.items.isEmpty()) Muted("Nothing shared yet.", Modifier.padding(bottom = 8.dp))
            t.items.forEach { item ->
                TeamItemRow(item, canDelete = t.isAdmin, onOpen = { onOpenItem(item) }, onCopy = { onCopy(item) },
                    onDelete = { removing = t to item })
            }
        }
    }
}
