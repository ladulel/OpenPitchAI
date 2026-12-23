package com.openpitchai.app

import android.content.Intent
import android.net.Uri
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.CloudOff
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Forum
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.OpenInNew
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.openpitchai.app.ui.theme.LocalStudio
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/** The app's Co-Coach state; null where no hub is provided (previews, canvas tests), which hides the AI chrome. */
val LocalAgentHub = staticCompositionLocalOf<AgentHub?> { null }

/** Per-screen Co-Coach UI state: the request in flight and the last conversational reply. */
@Stable
class CoCoachUiState {
    var draft by mutableStateOf("")
    var busy by mutableStateOf(false)
    var progress by mutableIntStateOf(0)
    var bubble by mutableStateOf<AgentOutcome?>(null)
    /** The prompt field has focus (the keyboard is up or coming): the editor holds the pitch still meanwhile. */
    var typing by mutableStateOf(false)
    var job: Job? = null
    fun cancel() { job?.cancel(); job = null; busy = false; progress = 0 }
}

private val EDITOR_SUGGESTIONS = listOf(
    "5v2 rondo in a 15x15 yard square",
    "10x30 passing ladder with cones every 10 yards",
    "8v6 half-pitch build-out with two mini-goals at midfield",
    "Tidy this up",
    "Add 2 defenders",
    "What is a third-man run?"
)

// ---------------------------------------------------------------- bar

/**
 * The Co-Coach prompt bar: agent badge (opens Connect agent), prompt field, send / history.
 * Docked under the pitch, or as a floating pill above the dock (WorkspacePrefs.isDockedAiBar).
 */
@Composable
fun CoCoachBar(
    hub: AgentHub,
    state: CoCoachUiState,
    onSend: (String) -> Unit,
    onOpenChat: () -> Unit,
    onConnect: () -> Unit,
    modifier: Modifier = Modifier
) {
    val cs = MaterialTheme.colorScheme
    Row(
        modifier.fillMaxWidth().height(DesignTokens.CoCoach.BAR_HEIGHT.dp).padding(start = 6.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        AgentBadgeButton(hub, onConnect)
        Box(
            Modifier.weight(1f).height(44.dp).clip(RoundedCornerShape(DesignTokens.CoCoach.FIELD_RADIUS.dp))
                .background(cs.surfaceVariant).padding(start = 14.dp, end = 6.dp),
            contentAlignment = Alignment.CenterStart
        ) {
            if (state.busy) {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }) {
                    CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp, color = cs.primary)
                    Text(
                        if (state.progress > 0) "Writing… ${state.progress} characters" else "Thinking with ${hub.badge}…",
                        style = MaterialTheme.typography.bodyMedium, color = cs.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(start = 10.dp).weight(1f)
                    )
                }
            } else {
                BasicTextField(
                    value = state.draft,
                    onValueChange = { state.draft = it.take(2000) },
                    singleLine = true,
                    textStyle = MaterialTheme.typography.bodyLarge.copy(color = cs.onSurface),
                    cursorBrush = SolidColor(cs.primary),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send, capitalization = KeyboardCapitalization.Sentences),
                    keyboardActions = KeyboardActions(onSend = { if (state.draft.isNotBlank()) onSend(state.draft.trim()) }),
                    modifier = Modifier.fillMaxWidth().onFocusChanged { state.typing = it.isFocused }.semantics { contentDescription = "Ask Co-Coach" },
                    decorationBox = { inner ->
                        if (state.draft.isEmpty()) Text(
                            "Ask Co-Coach: “5v2 rondo, 15x15”", style = MaterialTheme.typography.bodyLarge,
                            color = cs.onSurfaceVariant.copy(alpha = 0.8f), maxLines = 1, overflow = TextOverflow.Ellipsis
                        )
                        inner()
                    }
                )
            }
        }
        when {
            state.busy -> IconButton(onClick = { state.cancel() }) { Icon(Icons.Rounded.Stop, contentDescription = "Stop") }
            state.draft.isNotBlank() -> SendButton { onSend(state.draft.trim()) }
            else -> IconButton(onClick = onOpenChat) { Icon(Icons.Rounded.Forum, contentDescription = "Co-Coach chat history", tint = cs.onSurfaceVariant) }
        }
    }
}

@Composable
private fun SendButton(onClick: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    Box(
        Modifier.padding(start = 4.dp).size(48.dp).clip(CircleShape).clickable(onClick = onClick)
            .semantics { role = Role.Button; contentDescription = "Send to Co-Coach" },
        contentAlignment = Alignment.Center
    ) {
        Box(Modifier.size(40.dp).clip(CircleShape).background(cs.primary), contentAlignment = Alignment.Center) {
            Icon(Icons.AutoMirrored.Rounded.Send, null, tint = cs.onPrimary, modifier = Modifier.size(20.dp))
        }
    }
}

/** Sparkle in a circle, ringed in the accent when a cloud agent is connected; tap to connect or switch. */
@Composable
fun AgentBadgeButton(hub: AgentHub, onClick: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    val online = !hub.isOffline
    Box(
        Modifier.size(48.dp).clip(CircleShape).clickable(onClick = onClick)
            .semantics { role = Role.Button; contentDescription = "Co-Coach: ${if (online) hub.badge else "offline engine"}. Connect agent" },
        contentAlignment = Alignment.Center
    ) {
        Box(
            Modifier.size(38.dp).clip(CircleShape).background(if (online) cs.primaryContainer else cs.surfaceVariant)
                .border(1.5.dp, if (online) cs.primary else cs.outlineVariant, CircleShape),
            contentAlignment = Alignment.Center
        ) {
            Icon(Icons.Rounded.AutoAwesome, null, tint = if (online) cs.onPrimaryContainer else cs.onSurfaceVariant, modifier = Modifier.size(20.dp))
        }
    }
}

/** The agent's last conversational reply, above the bar; it stays until dismissed or the next prompt. */
@Composable
fun ReplyBubble(outcome: AgentOutcome?, onOpenChat: () -> Unit, onDismiss: () -> Unit, action: Pair<String, () -> Unit>? = null, modifier: Modifier = Modifier) {
    AnimatedVisibility(
        visible = outcome != null, modifier = modifier,
        enter = fadeIn(tween(160)) + expandVertically(tween(180), expandFrom = Alignment.Bottom),
        exit = fadeOut(tween(110)) + shrinkVertically(tween(140), shrinkTowards = Alignment.Bottom)
    ) {
        val o = outcome ?: return@AnimatedVisibility
        val cs = MaterialTheme.colorScheme
        Surface(
            shape = RoundedCornerShape(18.dp), color = cs.surface, shadowElevation = 6.dp,
            border = BorderStroke(1.dp, if (o.failed) LocalStudio.current.danger.copy(alpha = 0.6f) else LocalStudio.current.hairline),
            modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp).semantics { liveRegion = LiveRegionMode.Polite }
        ) {
            Column(Modifier.padding(start = 14.dp, top = 10.dp, end = 4.dp, bottom = 4.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(if (o.failed) Icons.Rounded.CloudOff else Icons.Rounded.AutoAwesome, null, tint = if (o.failed) LocalStudio.current.danger else cs.primary, modifier = Modifier.size(16.dp))
                    Text(o.source, style = MaterialTheme.typography.labelMedium, color = cs.onSurfaceVariant, modifier = Modifier.padding(start = 6.dp).weight(1f), maxLines = 1)
                    IconButton(onClick = onDismiss, modifier = Modifier.size(36.dp)) { Icon(Icons.Rounded.Close, contentDescription = "Dismiss reply", modifier = Modifier.size(18.dp)) }
                }
                Text(
                    o.message, style = MaterialTheme.typography.bodyMedium, color = cs.onSurface,
                    maxLines = DesignTokens.CoCoach.MAX_BUBBLE_LINES, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(end = 10.dp)
                )
                o.note?.let { Text(it, style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant, modifier = Modifier.padding(top = 4.dp, end = 10.dp), maxLines = 2) }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    action?.let { (label, run) -> TextButton(onClick = run) { Text(label) } }
                    TextButton(onClick = onOpenChat) { Text("Open chat") }
                }
            }
        }
    }
}

// ---------------------------------------------------------------- ghost diff bar

/** Accept / Save as new progression / Reject, with a legend for the halos on the pitch. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun GhostDiffBar(diff: GhostDiff, onReject: () -> Unit, onProgression: () -> Unit, onAccept: () -> Unit, modifier: Modifier = Modifier) {
    val cs = MaterialTheme.colorScheme
    Column(modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp).semantics { liveRegion = LiveRegionMode.Polite }) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Rounded.AutoAwesome, null, tint = cs.primary, modifier = Modifier.size(18.dp))
            Text(
                diff.outcome.message, style = MaterialTheme.typography.bodyMedium, color = cs.onSurface, maxLines = 2, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(start = 8.dp).weight(1f)
            )
        }
        FlowRow(Modifier.padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            val d = DesignTokens.GhostDiff
            LegendDot(Color(d.ADDED), "${diff.added.size} added")
            LegendDot(Color(d.MOVED), "${diff.movedFrom.size} moved")
            LegendDot(Color(d.REMOVED), "${diff.removedCount} removed")
            Text(diff.outcome.source, style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant, modifier = Modifier.align(Alignment.CenterVertically))
        }
        diff.outcome.note?.let { Text(it, style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant, maxLines = 2, modifier = Modifier.padding(top = 2.dp)) }
        androidx.compose.foundation.layout.BoxWithConstraints(Modifier.fillMaxWidth()) {
            // Narrow phones / large text: two rows, so every label stays whole.
            val roomy = maxWidth >= 340.dp && LocalDensity.current.fontScale <= 1.15f
            val reject: @Composable () -> Unit = {
                TextButton(onClick = onReject, modifier = Modifier.heightIn(min = 48.dp)) { Text("Reject", color = LocalStudio.current.danger) }
            }
            val progression: @Composable (Modifier) -> Unit = { m ->
                OutlinedButton(
                    onClick = onProgression, contentPadding = PaddingValues(horizontal = 12.dp),
                    modifier = m.heightIn(min = 48.dp).semantics { contentDescription = "Save as new progression" }
                ) {
                    Icon(Icons.Rounded.ContentCopy, null, modifier = Modifier.size(16.dp))
                    Text("Save as progression", maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(start = 6.dp))
                }
            }
            val accept: @Composable (Modifier) -> Unit = { m ->
                Button(onClick = onAccept, modifier = m.heightIn(min = 48.dp), contentPadding = PaddingValues(horizontal = 18.dp)) {
                    Icon(Icons.Rounded.Check, null, modifier = Modifier.size(18.dp)); Text("Accept", modifier = Modifier.padding(start = 6.dp))
                }
            }
            if (roomy) Row(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                reject(); progression(Modifier.weight(1f)); accept(Modifier)
            } else Column(Modifier.fillMaxWidth().padding(top = 6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    reject(); progression(Modifier.weight(1f))
                }
                accept(Modifier.fillMaxWidth())
            }
        }
    }
}

@Composable
private fun LegendDot(color: Color, text: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(10.dp).clip(CircleShape).background(color.copy(alpha = 0.3f)).border(2.dp, color, CircleShape))
        Text(text, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(start = 5.dp))
    }
}

// ---------------------------------------------------------------- chat sheet

/** The conversation for one exercise or session, with suggestions when it is empty. */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun ChatSheet(
    hub: AgentHub,
    scope: String,
    state: CoCoachUiState,
    title: String,
    onSend: (String) -> Unit,
    onConnect: () -> Unit,
    onDismiss: () -> Unit,
    suggestions: List<String> = EDITOR_SUGGESTIONS
) {
    val sheet = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val cs = MaterialTheme.colorScheme
    val thread = remember(scope, hub.chatVersion) { hub.thread(scope) }
    val list = rememberLazyListState()
    LaunchedEffect(thread.size, state.busy) { if (thread.isNotEmpty()) list.animateScrollToItem(thread.size) }
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheet, containerColor = cs.surface) {
        Column(Modifier.fillMaxWidth().navigationBarsPadding().imePadding()) {
            Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Co-Coach", style = MaterialTheme.typography.titleLarge, modifier = Modifier.semantics { heading() })
                    Text(title, style = MaterialTheme.typography.labelMedium, color = cs.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                TextButton(onClick = onConnect) {
                    Icon(Icons.Rounded.AutoAwesome, null, modifier = Modifier.size(16.dp))
                    Text(hub.badge, modifier = Modifier.padding(start = 6.dp).widthIn(max = 150.dp), maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                if (thread.isNotEmpty()) IconButton(onClick = { hub.clearThread(scope) }) { Icon(Icons.Rounded.DeleteOutline, contentDescription = "Clear this conversation") }
            }
            HorizontalDivider(Modifier.padding(top = 8.dp), color = LocalStudio.current.hairline)
            LazyColumn(
                state = list,
                // Shrinks (down to nothing) when the keyboard needs the room, so the input row always stays visible.
                modifier = Modifier.weight(1f, fill = false).fillMaxWidth().heightIn(max = 460.dp),
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                if (thread.isEmpty()) item {
                    Column {
                        Text(
                            if (hub.isOffline) "The offline engine draws rondos, ladders, small-sided games, build-outs and finishing drills, and edits what is on the pitch. Connect your own agent for anything else."
                            else "Ask for a drill, a change to this one, or a coaching question. Every suggestion is previewed on the pitch before anything changes.",
                            style = MaterialTheme.typography.bodyMedium, color = cs.onSurfaceVariant
                        )
                        FlowRow(Modifier.padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            suggestions.forEach { s -> SuggestionChip(s) { onSend(s) } }
                        }
                    }
                }
                items(thread) { e -> ChatBubble(e) }
                if (state.busy) item {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                        Text(if (state.progress > 0) "Writing… ${state.progress} characters" else "Thinking with ${hub.badge}…", style = MaterialTheme.typography.bodyMedium, color = cs.onSurfaceVariant, modifier = Modifier.padding(start = 10.dp))
                    }
                }
            }
            HorizontalDivider(color = LocalStudio.current.hairline)
            Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(
                    value = state.draft, onValueChange = { state.draft = it.take(2000) },
                    placeholder = { Text("Ask for a drill or a change") },
                    maxLines = 4, enabled = !state.busy,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send, capitalization = KeyboardCapitalization.Sentences),
                    keyboardActions = KeyboardActions(onSend = { if (state.draft.isNotBlank()) onSend(state.draft.trim()) }),
                    shape = RoundedCornerShape(22.dp), modifier = Modifier.weight(1f)
                )
                if (state.busy) IconButton(onClick = { state.cancel() }) { Icon(Icons.Rounded.Stop, contentDescription = "Stop") }
                else SendButton { if (state.draft.isNotBlank()) onSend(state.draft.trim()) }
            }
        }
    }
}

@Composable
private fun SuggestionChip(text: String, onClick: () -> Unit) {
    Surface(
        shape = RoundedCornerShape(18.dp), color = MaterialTheme.colorScheme.surfaceVariant,
        modifier = Modifier.heightIn(min = 40.dp).clip(RoundedCornerShape(18.dp)).clickable(onClick = onClick).semantics { role = Role.Button }
    ) {
        Box(Modifier.padding(horizontal = 14.dp, vertical = 10.dp)) { Text(text, style = MaterialTheme.typography.labelLarge) }
    }
}

@Composable
private fun ChatBubble(e: ChatEntry) {
    val cs = MaterialTheme.colorScheme
    val studio = LocalStudio.current
    Row(Modifier.fillMaxWidth(), horizontalArrangement = if (e.fromCoach) Arrangement.End else Arrangement.Start) {
        Surface(
            shape = RoundedCornerShape(topStart = 18.dp, topEnd = 18.dp, bottomStart = if (e.fromCoach) 18.dp else 4.dp, bottomEnd = if (e.fromCoach) 4.dp else 18.dp),
            color = if (e.fromCoach) cs.primary else cs.surfaceVariant,
            border = if (e.failed) BorderStroke(1.dp, studio.danger.copy(alpha = 0.6f)) else null,
            modifier = Modifier.widthIn(max = 300.dp)
        ) {
            Column(Modifier.padding(horizontal = 14.dp, vertical = 10.dp)) {
                Text(e.text, style = MaterialTheme.typography.bodyMedium, color = if (e.fromCoach) cs.onPrimary else cs.onSurface)
                if (!e.fromCoach) {
                    val tag = when (e.kind) {
                        ReplyKind.EXERCISE.name -> "Drill"; ReplyKind.PATCH.name -> "Change"; ReplyKind.SESSION.name -> "Session plan"; else -> null
                    }
                    val meta = listOfNotNull(e.source.ifBlank { null }, tag, e.outcome).joinToString(" · ")
                    if (meta.isNotEmpty()) Text(meta, style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant, modifier = Modifier.padding(top = 4.dp))
                    e.note?.let { Text(it, style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant, modifier = Modifier.padding(top = 2.dp)) }
                }
            }
        }
    }
}

// ---------------------------------------------------------------- connect agent

/**
 * Bring-your-own-key setup: pick a preset, paste a key (stored encrypted, never shown again), test the
 * connection, pick a model from the provider's own list. Also holds the club game-model notes.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun ConnectAgentSheet(hub: AgentHub, onDismiss: () -> Unit) {
    val sheet = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val cs = MaterialTheme.colorScheme
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    LaunchedEffect(Unit) { hub.nanoSupported = GeminiNanoProvider.isSupported() }

    var provider by remember { mutableStateOf(hub.config.provider) }
    var model by remember { mutableStateOf(hub.config.model) }
    var baseUrl by remember { mutableStateOf(hub.config.baseUrl) }
    var effort by remember { mutableStateOf(hub.config.effort) }
    var key by remember { mutableStateOf("") }
    var showKey by remember { mutableStateOf(false) }
    var models by remember { mutableStateOf<List<ModelChoice>>(emptyList()) }
    var testing by remember { mutableStateOf(false) }
    var result by remember { mutableStateOf<Pair<Boolean, String>?>(null) }
    var notes by remember { mutableStateOf(hub.clubNotes) }
    var keyVersion by remember { mutableIntStateOf(0) }

    fun choose(p: AgentProvider?) {
        if (p == provider) return
        provider = p; key = ""; models = emptyList(); result = null; showKey = false
        model = if (p == hub.config.provider) hub.config.model else p?.defaultModel ?: ""
        baseUrl = if (p == hub.config.provider) hub.config.baseUrl else ""
    }
    val cfg = AgentConfig(provider, model.trim(), if (provider == AgentProvider.OLLAMA) baseUrl.trim() else "", effort)
    val saved = remember(provider, keyVersion) { provider?.let { hub.keyHint(it) } }
    val needsKey = provider?.needsKey == true
    val canSave = provider == null || ((!needsKey || key.isNotBlank() || saved != null) && (model.isNotBlank() || provider == AgentProvider.GEMINI_NANO))

    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheet, containerColor = cs.surface) {
        Column(Modifier.fillMaxWidth().navigationBarsPadding().imePadding().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp)) {
            Text("Connect your agent", style = MaterialTheme.typography.titleLarge, modifier = Modifier.semantics { heading() })
            Text(
                "Bring your own key. It is encrypted on this phone, never shared in exports, and only sent to the provider you pick. The offline engine needs no key.",
                style = MaterialTheme.typography.bodyMedium, color = cs.onSurfaceVariant, modifier = Modifier.padding(top = 4.dp)
            )
            FlowRow(Modifier.padding(top = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                PresetChip("Offline engine", provider == null) { choose(null) }
                AgentProvider.entries.filter { it != AgentProvider.GEMINI_NANO || hub.nanoSupported }.forEach { p ->
                    PresetChip(p.short, provider == p, connected = hub.config.provider == p) { choose(p) }
                }
            }

            when (provider) {
                null -> Text(
                    "Draws rondos, passing ladders, small-sided games, build-outs and finishing drills from plain English, edits the drill on the pitch (add 2 defenders, narrow by 5 yards, rebalance for 14, tidy), and answers from the tactical dictionary. Works with no signal.",
                    style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 16.dp)
                )
                else -> Column(Modifier.padding(top = 16.dp)) {
                    Text(provider!!.label, style = MaterialTheme.typography.titleMedium)
                    if (provider == AgentProvider.GEMINI_NANO) Text(
                        "Runs on this phone with no key and no internet. It answers coaching questions; drawings come from the offline engine.",
                        style = MaterialTheme.typography.bodyMedium, color = cs.onSurfaceVariant, modifier = Modifier.padding(top = 4.dp)
                    )
                    if (needsKey) {
                        OutlinedTextField(
                            value = key, onValueChange = { key = it.trim(); result = null },
                            label = { Text(if (saved != null) "Replace key (saved ••••$saved)" else "API key") },
                            placeholder = { Text(provider!!.keyHint) },
                            singleLine = true,
                            visualTransformation = if (showKey) VisualTransformation.None else PasswordVisualTransformation(),
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, autoCorrectEnabled = false),
                            leadingIcon = { Icon(Icons.Rounded.Key, null) },
                            trailingIcon = {
                                IconButton(onClick = { showKey = !showKey }) {
                                    Icon(if (showKey) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility, contentDescription = if (showKey) "Hide key" else "Show key")
                                }
                            },
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier.fillMaxWidth().padding(top = 10.dp)
                        )
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            TextButton(onClick = { runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(provider!!.keyPage))) } }) {
                                Icon(Icons.Rounded.OpenInNew, null, modifier = Modifier.size(16.dp)); Text("Get a key", modifier = Modifier.padding(start = 6.dp))
                            }
                            Spacer(Modifier.weight(1f))
                            if (saved != null) TextButton(onClick = { hub.removeKey(provider!!); keyVersion++; result = null }) {
                                Text("Remove saved key", color = LocalStudio.current.danger)
                            }
                        }
                    }
                    if (provider == AgentProvider.OLLAMA) OutlinedTextField(
                        value = baseUrl, onValueChange = { baseUrl = it.trim(); result = null },
                        label = { Text("Server on your network") }, placeholder = { Text(AgentProvider.OLLAMA.defaultBaseUrl) },
                        supportingText = { Text("Plain http is allowed only for private addresses (192.168.x, 10.x, .local).") },
                        singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, autoCorrectEnabled = false),
                        shape = RoundedCornerShape(14.dp), modifier = Modifier.fillMaxWidth().padding(top = 10.dp)
                    )
                    Row(Modifier.padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        FilledTonalButton(
                            enabled = !testing && (!needsKey || key.isNotBlank() || saved != null),
                            onClick = {
                                testing = true; result = null
                                scope.launch {
                                    val r = hub.test(cfg, key)
                                    testing = false
                                    r.onSuccess { list ->
                                        models = list
                                        if (model.isBlank() || (list.isNotEmpty() && list.none { it.id == model } && provider != AgentProvider.ANTHROPIC)) model = list.firstOrNull()?.id ?: model
                                        result = true to if (list.isEmpty()) "Connected." else "Connected. ${list.size} models available."
                                    }.onFailure { result = false to (it.message ?: "Could not connect") }
                                }
                            }
                        ) {
                            if (testing) CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp) else Icon(Icons.Rounded.Check, null, modifier = Modifier.size(18.dp))
                            Text("Test connection", modifier = Modifier.padding(start = 8.dp))
                        }
                        result?.let { (ok, msg) ->
                            Text(
                                msg, style = MaterialTheme.typography.bodySmall, color = if (ok) cs.primary else LocalStudio.current.danger,
                                modifier = Modifier.padding(start = 12.dp).weight(1f).semantics { liveRegion = LiveRegionMode.Polite }, maxLines = 3
                            )
                        }
                    }
                    if (provider != AgentProvider.GEMINI_NANO) ModelPicker(model, models, onPick = { model = it })
                    if (provider == AgentProvider.ANTHROPIC) {
                        Text("Effort", style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(top = 14.dp))
                        Text("Higher effort thinks longer and costs more. High suits drawing whole sessions.", style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
                        Row(Modifier.padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            AnthropicProvider.EFFORTS.forEach { e -> PresetChip(e.replaceFirstChar { it.uppercase() }, effort == e) { effort = e } }
                        }
                    }
                }
            }

            HorizontalDivider(Modifier.padding(vertical = 18.dp), color = LocalStudio.current.hairline)
            Text("Club game model", style = MaterialTheme.typography.titleMedium)
            Text("How your club plays. Sent with every request and used by the offline engine's answers.", style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
            OutlinedTextField(
                value = notes, onValueChange = { notes = it.take(4000) },
                placeholder = { Text("e.g. 4-3-3. Build through the 6. Press high when their keeper plays short.") },
                minLines = 3, maxLines = 8, shape = RoundedCornerShape(14.dp),
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
                modifier = Modifier.fillMaxWidth().padding(top = 8.dp)
            )
            Row(Modifier.fillMaxWidth().padding(top = 16.dp, bottom = 20.dp), horizontalArrangement = Arrangement.End) {
                TextButton(onClick = onDismiss) { Text("Cancel") }
                Button(
                    enabled = canSave,
                    onClick = {
                        hub.connect(cfg, key.ifBlank { null })
                        hub.saveClubNotes(notes)
                        onDismiss()
                    },
                    modifier = Modifier.padding(start = 8.dp).heightIn(min = 48.dp)
                ) { Text(if (provider == null) "Use offline engine" else "Connect") }
            }
        }
    }
}

@Composable
private fun PresetChip(label: String, on: Boolean, connected: Boolean = false, onClick: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    Surface(
        shape = RoundedCornerShape(20.dp),
        color = if (on) cs.secondary else cs.surfaceVariant,
        border = if (connected && !on) BorderStroke(1.5.dp, cs.primary) else null,
        modifier = Modifier.heightIn(min = 40.dp).clip(RoundedCornerShape(20.dp)).clickable(onClick = onClick)
            .semantics { role = Role.RadioButton; selected = on; contentDescription = label + if (connected) ", connected" else "" }
    ) {
        Row(Modifier.padding(horizontal = 14.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            if (connected) Box(Modifier.size(7.dp).clip(CircleShape).background(if (on) cs.onSecondary else cs.primary))
            Text(label, style = MaterialTheme.typography.labelLarge, color = if (on) cs.onSecondary else cs.onSurface, modifier = Modifier.padding(start = if (connected) 6.dp else 0.dp))
        }
    }
}

/** Model id: picked from the provider's list after Test connection, or typed. */
@Composable
private fun ModelPicker(model: String, models: List<ModelChoice>, onPick: (String) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box(Modifier.padding(top = 10.dp)) {
        OutlinedTextField(
            value = model, onValueChange = { onPick(it.trim()) },
            label = { Text("Model") },
            placeholder = { Text(if (models.isEmpty()) "Test connection to list models" else "Pick a model") },
            supportingText = { if (model.isNotBlank()) Text(AgentConfig.prettyModel(model)) },
            singleLine = true, shape = RoundedCornerShape(14.dp),
            keyboardOptions = KeyboardOptions(autoCorrectEnabled = false),
            trailingIcon = if (models.isEmpty()) null else ({
                IconButton(onClick = { open = true }) { Icon(Icons.Rounded.ExpandMore, contentDescription = "Choose a model") }
            }),
            modifier = Modifier.fillMaxWidth()
        )
        DropdownMenu(expanded = open, onDismissRequest = { open = false }, modifier = Modifier.heightIn(max = 360.dp)) {
            models.forEach { m ->
                DropdownMenuItem(
                    text = { Column { Text(m.label, maxLines = 1, overflow = TextOverflow.Ellipsis); if (m.label != m.id) Text(m.id, style = MaterialTheme.typography.labelSmall, maxLines = 1) } },
                    onClick = { onPick(m.id); open = false }
                )
            }
        }
    }
}

// ---------------------------------------------------------------- session "+ slot"

/** "Generate with AI" for an empty session slot: describe the drill, preview it, add it. */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun GenerateExerciseSheet(
    hub: AgentHub,
    session: Session,
    horizontal: Boolean,
    onAdd: (Exercise) -> Unit,
    onAddSession: (Session) -> Unit,
    onConnect: () -> Unit,
    onDismiss: () -> Unit
) {
    val sheet = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val cs = MaterialTheme.colorScheme
    val state = remember { CoCoachUiState() }
    val scope = rememberCoroutineScope()
    var result by remember { mutableStateOf<AgentOutcome?>(null) }
    val unit = session.exercises.lastOrNull()?.graphic?.displayUnit ?: MeasurementUnit.YARDS
    val ideas = remember(session.topicTags, session.playerCount) {
        val n = session.playerCount
        buildList {
            add(if (n != null && n >= 8) "${n / 2}v${n / 2 - 2} rondo in a 20x20 yard square" else "5v2 rondo in a 15x15 yard square")
            add("10x30 passing ladder with cones every 10 yards")
            if (n != null && n >= 10) add("${n / 2}v${n / 2} small-sided game with mini-goals") else add("4v4 small-sided game with mini-goals")
            add("8v6 half-pitch build-out with two mini-goals at midfield")
            add("Finishing drill with 6 attackers")
        }
    }
    fun send(text: String) {
        if (state.busy || text.isBlank()) return
        state.busy = true; result = null
        state.job = scope.launch {
            val out = hub.ask(
                text, scope = session.id, exercise = null, session = session, unit = unit, horizontal = horizontal,
                onProgress = { state.progress = it }
            )
            state.busy = false; state.progress = 0
            result = out
        }
    }
    ModalBottomSheet(onDismissRequest = { state.cancel(); onDismiss() }, sheetState = sheet, containerColor = cs.surface) {
        Column(Modifier.fillMaxWidth().navigationBarsPadding().imePadding().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Generate with AI", style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f).semantics { heading() })
                TextButton(onClick = onConnect) {
                    Icon(Icons.Rounded.AutoAwesome, null, modifier = Modifier.size(16.dp))
                    Text(hub.badge, modifier = Modifier.padding(start = 6.dp).widthIn(max = 140.dp), maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            Text("Describe the drill. You see it before it is added.", style = MaterialTheme.typography.bodyMedium, color = cs.onSurfaceVariant)
            OutlinedTextField(
                value = state.draft, onValueChange = { state.draft = it.take(2000) },
                placeholder = { Text("e.g. 6v3 rondo, 20x20 yards") }, enabled = !state.busy,
                minLines = 2, maxLines = 4, shape = RoundedCornerShape(16.dp),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send, capitalization = KeyboardCapitalization.Sentences),
                keyboardActions = KeyboardActions(onSend = { send(state.draft.trim()) }),
                modifier = Modifier.fillMaxWidth().padding(top = 12.dp).semantics { contentDescription = "Describe the drill" }
            )
            Row(Modifier.horizontalScroll(rememberScrollState()).padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ideas.forEach { s -> SuggestionChip(s) { state.draft = s; send(s) } }
            }
            Row(Modifier.fillMaxWidth().padding(top = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                if (state.busy) {
                    CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                    Text(if (state.progress > 0) "Writing… ${state.progress} characters" else "Thinking with ${hub.badge}…", style = MaterialTheme.typography.bodyMedium, color = cs.onSurfaceVariant, modifier = Modifier.padding(start = 10.dp).weight(1f))
                    TextButton(onClick = { state.cancel() }) { Text("Stop") }
                } else {
                    Spacer(Modifier.weight(1f))
                    Button(onClick = { send(state.draft.trim()) }, enabled = state.draft.isNotBlank(), modifier = Modifier.heightIn(min = 48.dp)) {
                        Icon(Icons.Rounded.AutoAwesome, null, modifier = Modifier.size(18.dp)); Text("Generate", modifier = Modifier.padding(start = 8.dp))
                    }
                }
            }
            result?.let { out ->
                val ex = out.proposal
                Surface(
                    shape = RoundedCornerShape(DesignTokens.Chrome.CARD_RADIUS.dp), color = cs.surfaceVariant,
                    modifier = Modifier.fillMaxWidth().padding(top = 16.dp)
                ) {
                    Column(Modifier.padding(14.dp)) {
                        if (ex != null) {
                            ThumbBox(ex.graphic, Modifier.fillMaxWidth().height(200.dp))
                            Text(ex.displayTitle, style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 10.dp))
                            Text(
                                listOfNotNull(PRESET_SHORT[ex.graphic.pitch], ex.graphic.players.size.takeIf { it > 0 }?.let { playersLabel(it) }, ex.durationMinutes?.let { "$it min" }).joinToString(" · "),
                                style = MaterialTheme.typography.labelMedium, color = cs.onSurfaceVariant
                            )
                        }
                        Text(out.message, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 6.dp), color = if (out.failed) LocalStudio.current.danger else cs.onSurface)
                        out.note?.let { Text(it, style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant, modifier = Modifier.padding(top = 4.dp)) }
                        Text(out.source, style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant, modifier = Modifier.padding(top = 4.dp))
                        Row(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.End) {
                            when {
                                ex != null -> {
                                    TextButton(onClick = { hub.resolve(session.id, "Rejected"); result = null }) { Text("Discard") }
                                    Button(onClick = {
                                        hub.resolve(session.id, "Added to session")
                                        onAdd(ex.copy(id = newId("ex"), durationMinutes = ex.durationMinutes ?: 15))
                                    }, modifier = Modifier.padding(start = 8.dp).heightIn(min = 48.dp)) { Text("Add to session") }
                                }
                                out.session != null -> Button(onClick = { hub.resolve(session.id, "Opened as session"); onAddSession(out.session) }, modifier = Modifier.heightIn(min = 48.dp)) {
                                    Text("Add all ${out.session.exercises.size} exercises")
                                }
                            }
                        }
                    }
                }
            }
            Spacer(Modifier.height(20.dp))
        }
    }
}

// ---------------------------------------------------------------- start screen

/** Start-screen entry: which agent the Co-Coach uses, and the way to connect one. */
@Composable
fun CoCoachEntryCard(hub: AgentHub, onConnect: () -> Unit, modifier: Modifier = Modifier) {
    val cs = MaterialTheme.colorScheme
    Surface(
        onClick = onConnect, shape = RoundedCornerShape(DesignTokens.Chrome.CARD_RADIUS.dp), color = cs.surface,
        border = BorderStroke(1.dp, LocalStudio.current.hairline),
        modifier = modifier.fillMaxWidth().semantics { contentDescription = "Co-Coach: ${if (hub.isOffline) "offline engine" else hub.badge}. Connect agent" }
    ) {
        Row(Modifier.padding(horizontal = 14.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(40.dp).clip(CircleShape).background(cs.primaryContainer), contentAlignment = Alignment.Center) {
                Icon(Icons.Rounded.AutoAwesome, null, tint = cs.onPrimaryContainer, modifier = Modifier.size(22.dp))
            }
            Column(Modifier.weight(1f).padding(start = 12.dp)) {
                Text("Co-Coach", style = MaterialTheme.typography.titleSmall)
                Text(
                    if (hub.isOffline) "Offline engine ready. Connect your own AI for more." else "Connected: ${hub.badge}",
                    style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant, maxLines = 3, overflow = TextOverflow.Ellipsis
                )
            }
            Text(if (hub.isOffline) "Connect" else "Change", style = MaterialTheme.typography.labelLarge, color = cs.primary, modifier = Modifier.padding(start = 8.dp))
        }
    }
}

/** Fills the exercise details the coach left empty from an accepted suggestion; nothing they wrote is overwritten. */
fun fillEmptyDetails(mine: Exercise, from: Exercise): Exercise = mine.copy(
    title = mine.title?.takeIf { it.isNotBlank() } ?: from.title,
    durationMinutes = mine.durationMinutes ?: from.durationMinutes,
    sets = mine.sets ?: from.sets,
    repsOrInterval = mine.repsOrInterval ?: from.repsOrInterval,
    fieldDimensions = mine.fieldDimensions ?: from.fieldDimensions,
    intensityLoad = mine.intensityLoad ?: from.intensityLoad,
    setupNotes = mine.setupNotes ?: from.setupNotes,
    rulesAndScoring = mine.rulesAndScoring ?: from.rulesAndScoring,
    coachingPoints = mine.coachingPoints.ifEmpty { from.coachingPoints },
    triggers = mine.triggers.ifEmpty { from.triggers },
    tags = mine.tags.ifEmpty { from.tags }
)
