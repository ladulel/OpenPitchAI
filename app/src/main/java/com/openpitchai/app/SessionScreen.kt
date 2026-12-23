package com.openpitchai.app

import androidx.compose.ui.semantics.selected
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsBottomHeight
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.CalendarToday
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.DragIndicator
import androidx.compose.material.icons.rounded.Draw
import androidx.compose.material.icons.rounded.Groups
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.IosShare
import androidx.compose.material.icons.rounded.LibraryBooks
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.PictureAsPdf
import androidx.compose.material.icons.rounded.Remove
import androidx.compose.material.icons.rounded.School
import androidx.compose.material.icons.rounded.Tag
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.openpitchai.app.ui.theme.LocalStudio
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.roundToInt

private const val DEFAULT_TARGET = 60
private const val STEP_MINUTES = 5
/** Age groups shown as a grid in four bands, so 25 options scan at a glance. */
val AGE_GROUP_BANDS: List<Pair<String, List<String>>> = listOf(
    "Mini" to (5..8).map { "U$it" },
    "Youth" to (9..12).map { "U$it" },
    "Teen" to (13..19).map { "U$it" },
    "Adult" to listOf("U21", "U23", "Adult", "O30", "O35", "O40+")
)
val AGE_GROUPS: List<String> = AGE_GROUP_BANDS.flatMap { it.second }
val TOPIC_SUGGESTIONS = listOf("Build-up", "Pressing", "Finishing", "Transition", "Set pieces", "Possession", "Defending")

/** Session Plan Overview: header (time budget, intensity flow, packing list) over reorderable exercise slots. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SessionScreen(
    session: Session,
    library: () -> List<Exercise>,
    onChange: (Session) -> Unit,
    onOpenExercise: (Exercise) -> Unit,
    onCreateExercise: () -> Unit,
    onBack: () -> Unit,
    savedTopics: List<String> = emptyList(),
    onSavedTopicsChange: (List<String>) -> Unit = {},
    savedAgeGroups: List<String> = emptyList(),
    onSavedAgeGroupsChange: (List<String>) -> Unit = {}
) {
    val context = LocalContext.current
    val view = LocalView.current
    var menu by remember { mutableStateOf(false) }
    var addSheet by remember { mutableStateOf(false) }
    var dialog by remember { mutableStateOf<String?>(null) }
    val current by rememberUpdatedState(session)

    fun updateExercises(list: List<Exercise>) = onChange(current.copy(exercises = list))
    fun move(from: Int, to: Int) {
        val list = current.exercises.toMutableList()
        if (from !in list.indices || to !in list.indices || from == to) return
        list.add(to, list.removeAt(from)); updateExercises(list)
    }

    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        Surface(color = MaterialTheme.colorScheme.surface) {
            Row(Modifier.statusBarsPadding().height(56.dp).fillMaxWidth().padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back") }
                InlineTitleField(
                    value = session.title ?: "", placeholder = "Untitled session",
                    onChange = { onChange(current.copy(title = it.ifBlank { null })) },
                    description = "Session title, tap to rename", modifier = Modifier.weight(1f).padding(horizontal = 4.dp)
                )
                Box {
                    IconButton(onClick = { menu = true }) { Icon(Icons.Rounded.MoreVert, contentDescription = "Share and export") }
                    DropdownMenu(expanded = menu, onDismissRequest = { menu = false }, shape = RoundedCornerShape(16.dp)) {
                        DropdownMenuItem(text = { Text("Share PDF packet") }, leadingIcon = { Icon(Icons.Rounded.PictureAsPdf, null) },
                            onClick = { menu = false; StorageAndExport.shareSessionPdf(context, current) }, enabled = session.exercises.isNotEmpty())
                        DropdownMenuItem(text = { Text("Share storyboard image") }, leadingIcon = { Icon(Icons.Rounded.Image, null) },
                            onClick = { menu = false; StorageAndExport.shareSessionStoryboard(context, current) }, enabled = session.exercises.isNotEmpty())
                        DropdownMenuItem(text = { Text("Share .openpitchai file") }, leadingIcon = { Icon(Icons.Rounded.IosShare, null) },
                            onClick = { menu = false; StorageAndExport.shareSessionFile(context, current) })
                    }
                }
            }
        }
        HorizontalDivider(color = LocalStudio.current.hairline)

        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).imePadding().padding(horizontal = 16.dp)) {
            // Optional details as tappable chips.
            FlowRow(Modifier.padding(top = 14.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                DetailChip(Icons.Rounded.CalendarToday, session.date?.let(::prettyDate) ?: "Date", session.date != null) { dialog = "date" }
                DetailChip(Icons.Rounded.School, session.ageGroup ?: "Age group", session.ageGroup != null) { dialog = "age" }
                val autoPlayers = session.exercises.maxOfOrNull { it.graphic.players.size } ?: 0
                DetailChip(
                    Icons.Rounded.Groups,
                    session.playerCount?.let { playersLabel(it) } ?: if (autoPlayers > 0) playersLabel(autoPlayers) else "Players",
                    session.playerCount != null
                ) { dialog = "players" }
                session.topicTags.forEach { tag ->
                    DetailChip(null, tag, true, trailing = Icons.Rounded.Close, desc = "Remove topic $tag") {
                        onChange(current.copy(topicTags = current.topicTags - tag))
                    }
                }
                DetailChip(Icons.Rounded.Tag, "Topic", false) { dialog = "topic" }
            }

            BudgetPanel(session, onTarget = { onChange(current.copy(targetDurationMinutes = it)) })
            PackingList(session)

            SectionHeading("Exercises", Modifier.padding(top = 22.dp))
            ReorderableSlots(
                exercises = session.exercises,
                onMove = ::move,
                onOpen = onOpenExercise,
                onMinutes = { ex, m -> updateExercises(current.exercises.map { if (it.id == ex.id) it.copy(durationMinutes = m) else it }) },
                onClone = { i, ex ->
                    val copy = ex.copy(id = newId("ex"), title = "${ex.displayTitle} – progression", parentExerciseId = ex.id)
                    updateExercises(current.exercises.toMutableList().also { it.add(i + 1, copy) })
                    view.studioHaptic(Haptic.CONFIRM)
                },
                onRemove = { ex -> updateExercises(current.exercises.filter { it.id != ex.id }) },
                onDragTick = { view.studioHaptic(Haptic.TICK) }
            )
            // Empty sessions start with three placeholder slots; afterwards one add slot follows the list.
            val placeholders = if (session.exercises.isEmpty()) 3 else 1
            repeat(placeholders) { k ->
                AddSlot(session.exercises.size + k + 1, Modifier.padding(top = 10.dp)) { addSheet = true }
            }

            SectionHeading("Debrief", Modifier.padding(top = 26.dp))
            var notes by remember(session.id) { mutableStateOf(session.debriefNotes ?: "") }
            OutlinedTextField(
                value = notes,
                onValueChange = { notes = it.take(4000); onChange(current.copy(debriefNotes = notes.ifBlank { null })) },
                placeholder = { Text("What worked, what to change next time") },
                minLines = 3,
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(Modifier.height(24.dp))
            Spacer(Modifier.windowInsetsBottomHeight(WindowInsets.navigationBars))
        }
    }

    val hub = LocalAgentHub.current
    var generate by remember { mutableStateOf(false) }
    var connect by remember { mutableStateOf(false) }
    if (addSheet) AddExerciseSheet(
        library = remember { library() },
        onDismiss = { addSheet = false },
        onCreate = { addSheet = false; onCreateExercise() },
        onGenerate = if (hub != null) ({ addSheet = false; generate = true }) else null,
        onPick = { ex ->
            addSheet = false
            updateExercises(current.exercises + ex.copy(id = newId("ex"), durationMinutes = ex.durationMinutes ?: 15))
        }
    )
    if (hub != null && generate) GenerateExerciseSheet(
        hub, current,
        horizontal = current.exercises.lastOrNull()?.graphic?.isHorizontalPitch ?: false,
        onAdd = { ex -> generate = false; updateExercises(current.exercises + ex); view.studioHaptic(Haptic.CONFIRM) },
        onAddSession = { s ->
            generate = false
            updateExercises(current.exercises + s.exercises)
            if (current.title.isNullOrBlank() && s.title != null) onChange(current.copy(title = s.title))
            view.studioHaptic(Haptic.CONFIRM)
        },
        onConnect = { connect = true },
        onDismiss = { generate = false }
    )
    if (hub != null && connect) ConnectAgentSheet(hub, onDismiss = { connect = false })
    when (dialog) {
        "date" -> DateDialog(session.date, onDismiss = { dialog = null }) { onChange(current.copy(date = it)); dialog = null }
        "age" -> TagPickerDialog(
            title = "Age group",
            bands = AGE_GROUP_BANDS,
            saved = savedAgeGroups,
            chosen = listOfNotNull(session.ageGroup),
            compactChips = true,
            customHint = "Or type your own, e.g. U15 girls",
            onDismiss = { dialog = null },
            onClear = if (session.ageGroup != null) ({ onChange(current.copy(ageGroup = null)); dialog = null }) else null,
            onSavedChange = onSavedAgeGroupsChange
        ) { picked, custom ->
            if (custom) onSavedAgeGroupsChange(SavedTags.add(savedAgeGroups, picked, AGE_GROUPS))
            onChange(current.copy(ageGroup = SavedTags.clean(picked))); dialog = null
        }
        "players" -> PlayersDialog(session.playerCount, onDismiss = { dialog = null }) { onChange(current.copy(playerCount = it)); dialog = null }
        "topic" -> TagPickerDialog(
            title = "Topic",
            bands = listOf("Suggested" to TOPIC_SUGGESTIONS),
            saved = savedTopics,
            chosen = session.topicTags,
            customHint = "Or type your own",
            onDismiss = { dialog = null },
            onClear = null,
            onSavedChange = onSavedTopicsChange
        ) { picked, custom ->
            val tag = SavedTags.clean(picked)
            if (custom) onSavedTopicsChange(SavedTags.add(savedTopics, tag, TOPIC_SUGGESTIONS))
            if (current.topicTags.none { it.equals(tag, true) }) onChange(current.copy(topicTags = (current.topicTags + tag).take(12)))
            dialog = null
        }
    }
}

@Composable
private fun SectionHeading(text: String, modifier: Modifier = Modifier) {
    Text(text, style = MaterialTheme.typography.titleMedium, modifier = modifier.padding(bottom = 10.dp).semantics { heading() })
}

@Composable
private fun DetailChip(
    icon: ImageVector?, label: String, set: Boolean, trailing: ImageVector? = null, desc: String = label, onClick: () -> Unit
) {
    val cs = MaterialTheme.colorScheme
    Row(
        Modifier.heightIn(min = 40.dp).clip(RoundedCornerShape(20.dp))
            .background(if (set) cs.surface else Color.Transparent)
            .border(1.dp, if (set) cs.outline else LocalStudio.current.hairline, RoundedCornerShape(20.dp))
            .clickable(onClick = onClick)
            .semantics { role = Role.Button; contentDescription = desc }
            .padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (icon != null) Icon(icon, null, tint = if (set) cs.primary else cs.onSurfaceVariant, modifier = Modifier.size(16.dp).padding(end = 0.dp))
        Text(label, style = MaterialTheme.typography.labelLarge, color = if (set) cs.onSurface else cs.onSurfaceVariant,
            modifier = Modifier.padding(start = if (icon != null) 6.dp else 0.dp))
        if (trailing != null) Icon(trailing, null, tint = cs.onSurfaceVariant, modifier = Modifier.padding(start = 4.dp).size(16.dp))
    }
}

private fun prettyDate(iso: String): String = runCatching {
    LocalDate.parse(iso).format(DateTimeFormatter.ofPattern("EEE d MMM", Locale.getDefault()))
}.getOrDefault(iso)

private fun intensityLevel(e: Exercise): Int = when (e.intensityLoad) {
    IntensityLoad.LOW_TECHNICAL -> 1; IntensityLoad.MEDIUM_TACTICAL -> 2; IntensityLoad.HIGH_CONDITIONING -> 3; null -> 0
}

/** "45 / 60 min planned · 15m open" with a timeline whose bar heights show the intensity flow. */
@Composable
private fun BudgetPanel(session: Session, onTarget: (Int) -> Unit) {
    val cs = MaterialTheme.colorScheme
    val studio = LocalStudio.current
    val planned = session.exercises.sumOf { it.durationMinutes ?: 0 }
    val target = session.targetDurationMinutes ?: DEFAULT_TARGET
    val left = target - planned
    Surface(
        shape = RoundedCornerShape(20.dp), color = cs.surface, border = BorderStroke(1.dp, studio.hairline),
        modifier = Modifier.fillMaxWidth().padding(top = 16.dp)
    ) {
        Column(Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f).semantics(mergeDescendants = true) {}) {
                    Text("$planned / $target min", style = MaterialTheme.typography.headlineSmall)
                    Text(
                        when { left > 0 -> "${left}m open"; left == 0 -> "Right on time"; else -> "${-left}m over" },
                        style = MaterialTheme.typography.labelLarge,
                        color = when { left < 0 -> studio.danger; left == 0 -> cs.primary; else -> cs.onSurfaceVariant }
                    )
                }
                Text("Target", style = MaterialTheme.typography.labelMedium, color = cs.onSurfaceVariant, modifier = Modifier.padding(end = 2.dp))
                RoundStep(Icons.Rounded.Remove, "Shorten target by $STEP_MINUTES minutes") { onTarget((target - STEP_MINUTES).coerceAtLeast(STEP_MINUTES)) }
                RoundStep(Icons.Rounded.Add, "Lengthen target by $STEP_MINUTES minutes") { onTarget((target + STEP_MINUTES).coerceAtMost(300)) }
            }
            IntensityTimeline(session.exercises, target, Modifier.fillMaxWidth().height(44.dp).padding(top = 10.dp))
            Row(Modifier.padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("Intensity flow", style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant, modifier = Modifier.weight(1f))
                listOf("Low" to 1, "Med" to 2, "High" to 3).forEach { (t, lvl) ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(width = 8.dp, height = (4 + lvl * 3).dp).clip(RoundedCornerShape(2.dp)).background(intensityColor(lvl)))
                        Text(t, style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant, modifier = Modifier.padding(start = 4.dp))
                    }
                }
            }
        }
    }
}

@Composable
private fun intensityColor(level: Int): Color = when (level) {
    // Fixed ramp (sky, indigo, orange) so Low and Med stay apart in Night, where the accent is also sky blue.
    in 1..3 -> Color(android.graphics.Color.parseColor(Palette.INTENSITY[level - 1])); else -> MaterialTheme.colorScheme.outline
}

@Composable
private fun IntensityTimeline(exercises: List<Exercise>, target: Int, modifier: Modifier) {
    val cs = MaterialTheme.colorScheme
    val colors = (0..3).map { intensityColor(it) }
    val track = cs.surfaceVariant
    val total = maxOf(target, exercises.sumOf { it.durationMinutes ?: 0 }).coerceAtLeast(1)
    val desc = if (exercises.isEmpty()) "No exercises yet" else exercises.mapIndexed { i, e ->
        "${i + 1}: ${e.durationMinutes ?: 0} min, ${e.intensityLoad?.label ?: "intensity not set"}"
    }.joinToString("; ")
    Canvas(modifier.semantics { contentDescription = "Timeline. $desc" }) {
        val gap = 3.dp.toPx(); val r = 4.dp.toPx()
        drawRoundRect(track, Offset(0f, size.height - 6.dp.toPx()), Size(size.width, 6.dp.toPx()), CornerRadius(r))
        var x = 0f
        exercises.forEach { e ->
            val w = size.width * (e.durationMinutes ?: 0) / total
            val lvl = intensityLevel(e)
            val h = size.height * (if (lvl == 0) 0.25f else 0.3f + 0.233f * lvl)
            if (w > gap) drawRoundRect(colors[lvl], Offset(x, size.height - h), Size(w - gap, h), CornerRadius(r))
            x += w
        }
        // Target marker when over budget.
        val tx = size.width * target / total
        if (tx < size.width - 1f) drawLine(Color(0xFFDC2626), Offset(tx, 0f), Offset(tx, size.height), 2.dp.toPx())
    }
}

@Composable
private fun RoundStep(icon: ImageVector, desc: String, onClick: () -> Unit) {
    IconButton(onClick = onClick, modifier = Modifier.size(48.dp)) {
        Box(Modifier.size(34.dp).border(1.dp, MaterialTheme.colorScheme.outline, CircleShape), contentAlignment = Alignment.Center) {
            Icon(icon, contentDescription = desc, modifier = Modifier.size(18.dp))
        }
    }
}

/** Cones by colour, balls, goals, mannequins, plus bibs by team colour (largest squad any exercise needs). */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PackingList(session: Session) {
    if (session.exercises.isEmpty()) return
    val cs = MaterialTheme.colorScheme
    val gear = session.exercises.flatMap { it.graphic.equipment }
    val groups = gear.groupBy { it.type to (if (it.type == EquipmentType.CONE || it.type == EquipmentType.DISC_MARKER) (it.colorHex ?: "").uppercase() else "") }
        .entries.sortedBy { it.key.first.ordinal }
    val bibs = listOf(Team.HOME, Team.AWAY, Team.NEUTRAL, Team.GOALKEEPER).mapNotNull { team ->
        val n = session.exercises.maxOfOrNull { ex -> ex.graphic.players.count { it.team == team } } ?: 0
        if (n == 0) null else team to n
    }
    if (groups.isEmpty() && bibs.isEmpty()) return
    val sample = session.exercises.first().graphic
    SectionHeading("Packing list", Modifier.padding(top = 22.dp))
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        groups.forEach { (key, items) ->
            val (type, colour) = key
            PackItem("${items.size}", if (colour.isNotEmpty()) "${colourName(colour)} ${type.label.lowercase()}s" else "${type.label.lowercase()}${if (items.size == 1) "" else "s"}") {
                ToolArt(Tool.PlaceEquipment(type), sample, Modifier.size(20.dp), ink = cs.onSurface, colorHex = colour.ifEmpty { null })
            }
        }
        bibs.forEach { (team, n) ->
            val graphic = session.exercises.first { ex -> ex.graphic.players.any { it.team == team } }.graphic
            PackItem("$n", "${teamName(team).lowercase()} bibs") { ToolArt(Tool.PlacePlayer(team), graphic, Modifier.size(20.dp), LocalIconStyle.current) }
        }
    }
}

@Composable
private fun PackItem(count: String, label: String, art: @Composable () -> Unit) {
    val cs = MaterialTheme.colorScheme
    Row(
        Modifier.heightIn(min = 36.dp).clip(RoundedCornerShape(12.dp)).background(cs.surface).border(1.dp, LocalStudio.current.hairline, RoundedCornerShape(12.dp))
            .semantics(mergeDescendants = true) { contentDescription = "$count $label" }
            .padding(horizontal = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        art()
        Text(count, style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(start = 6.dp))
        Text(label, style = MaterialTheme.typography.labelMedium, color = cs.onSurfaceVariant, modifier = Modifier.padding(start = 4.dp))
    }
}

/** Slot cards in a plain column: long-press the grip (or the card) and drag to reorder. */
@Composable
private fun ReorderableSlots(
    exercises: List<Exercise>,
    onMove: (Int, Int) -> Unit,
    onOpen: (Exercise) -> Unit,
    onMinutes: (Exercise, Int?) -> Unit,
    onClone: (Int, Exercise) -> Unit,
    onRemove: (Exercise) -> Unit,
    onDragTick: () -> Unit
) {
    val heights = remember { mutableStateMapOf<String, Int>() }
    var draggingId by remember { mutableStateOf<String?>(null) }
    var dragOffset by remember { mutableFloatStateOf(0f) }
    val list by rememberUpdatedState(exercises)
    val spacingPx = with(androidx.compose.ui.platform.LocalDensity.current) { 10.dp.toPx() }

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        exercises.forEachIndexed { index, ex ->
            val dragging = draggingId == ex.id
            val elevation by animateDpAsState(if (dragging) 10.dp else 0.dp, label = "lift")
            Box(
                Modifier
                    .onSizeChanged { heights[ex.id] = it.height }
                    .offset { IntOffset(0, if (dragging) dragOffset.roundToInt() else 0) }
                    .then(if (dragging) Modifier.shadow(elevation, RoundedCornerShape(18.dp)) else Modifier)
                    .pointerInput(ex.id) {
                        detectDragGesturesAfterLongPress(
                            onDragStart = { draggingId = ex.id; dragOffset = 0f; onDragTick() },
                            onDragEnd = { draggingId = null; dragOffset = 0f },
                            onDragCancel = { draggingId = null; dragOffset = 0f },
                            onDrag = { change, amount ->
                                change.consume()
                                dragOffset += amount.y
                                val i = list.indexOfFirst { it.id == ex.id }
                                if (i < 0) return@detectDragGesturesAfterLongPress
                                if (dragOffset > 0 && i < list.lastIndex) {
                                    val h = (heights[list[i + 1].id] ?: 0) + spacingPx
                                    if (dragOffset > h / 2) { onMove(i, i + 1); dragOffset -= h; onDragTick() }
                                } else if (dragOffset < 0 && i > 0) {
                                    val h = (heights[list[i - 1].id] ?: 0) + spacingPx
                                    if (-dragOffset > h / 2) { onMove(i, i - 1); dragOffset += h; onDragTick() }
                                }
                            }
                        )
                    }
            ) {
                SlotCard(
                    index, ex, count = exercises.size,
                    onOpen = { onOpen(ex) },
                    onMinutes = { onMinutes(ex, it) },
                    onClone = { onClone(index, ex) },
                    onRemove = { onRemove(ex) },
                    onMoveBy = { d -> onMove(index, index + d) }
                )
            }
        }
    }
}

@Composable
private fun SlotCard(
    index: Int, exercise: Exercise, count: Int,
    onOpen: () -> Unit, onMinutes: (Int?) -> Unit, onClone: () -> Unit, onRemove: () -> Unit, onMoveBy: (Int) -> Unit
) {
    val cs = MaterialTheme.colorScheme
    var menu by remember { mutableStateOf(false) }
    val minutes = exercise.durationMinutes
    val players = exercise.graphic.players.size
    val actions = buildList {
        if (index > 0) add(CustomAccessibilityAction("Move up") { onMoveBy(-1); true })
        if (index < count - 1) add(CustomAccessibilityAction("Move down") { onMoveBy(1); true })
        add(CustomAccessibilityAction("Clone as progression") { onClone(); true })
    }
    Surface(
        onClick = onOpen,
        shape = RoundedCornerShape(18.dp), color = cs.surface, border = BorderStroke(1.dp, LocalStudio.current.hairline),
        modifier = Modifier.fillMaxWidth().semantics { customActions = actions }
    ) {
        Column(Modifier.padding(start = 4.dp, end = 4.dp, top = 10.dp, bottom = 6.dp)) {
            Row(verticalAlignment = Alignment.Top) {
                Icon(Icons.Rounded.DragIndicator, contentDescription = "Long-press and drag to reorder", tint = cs.onSurfaceVariant,
                    modifier = Modifier.padding(top = 30.dp).size(20.dp))
                Box {
                    ThumbBox(exercise.graphic, Modifier.size(104.dp, 80.dp))
                    Box(
                        Modifier.padding(4.dp).size(24.dp).clip(CircleShape).background(cs.secondary),
                        contentAlignment = Alignment.Center
                    ) { Text("${index + 1}", style = MaterialTheme.typography.labelMedium, color = cs.onSecondary) }
                }
                Column(Modifier.weight(1f).padding(start = 12.dp)) {
                    Text(exercise.displayTitle, style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    val meta = listOfNotNull(
                        exercise.sets?.let { s -> "$s set${if (s == 1) "" else "s"}" + (exercise.repsOrInterval?.let { " · $it" } ?: "") }
                            ?: exercise.repsOrInterval,
                        players.takeIf { it > 0 }?.let { playersLabel(it) },
                        exercise.fieldDimensions,
                        exercise.intensityLoad?.label?.substringBefore(" /")
                    ).joinToString(" · ")
                    if (meta.isNotEmpty()) Text(meta, style = MaterialTheme.typography.labelMedium, color = cs.onSurfaceVariant, maxLines = 2,
                        overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 2.dp))
                    val detail = exercise.rulesAndScoring ?: exercise.coachingPoints.firstOrNull()
                    if (detail != null) Text(detail, style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant, maxLines = 2,
                        overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 4.dp))
                    if (exercise.coachingPoints.size > 1 || exercise.triggers.isNotEmpty()) {
                        Text(
                            listOfNotNull(
                                exercise.coachingPoints.size.takeIf { it > 0 }?.let { "$it coaching point${if (it == 1) "" else "s"}" },
                                exercise.triggers.size.takeIf { it > 0 }?.let { "$it trigger${if (it == 1) "" else "s"}" }
                            ).joinToString(" · "),
                            style = MaterialTheme.typography.labelSmall, color = cs.primary, modifier = Modifier.padding(top = 4.dp)
                        )
                    }
                }
            }
            Row(Modifier.padding(start = 20.dp, top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                RoundStep(Icons.Rounded.Remove, "Shorten exercise ${index + 1} by $STEP_MINUTES minutes") {
                    onMinutes(minutes?.let { if (it - STEP_MINUTES < 1) null else it - STEP_MINUTES })
                }
                Text(minutes?.let { "$it min" } ?: "– min", style = MaterialTheme.typography.labelLarge, modifier = Modifier.widthIn(min = 52.dp),
                    textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                RoundStep(Icons.Rounded.Add, "Lengthen exercise ${index + 1} by $STEP_MINUTES minutes") { onMinutes(((minutes ?: 0) + STEP_MINUTES).coerceAtMost(300)) }
                Spacer(Modifier.weight(1f))
                TextButton(onClick = onClone, modifier = Modifier.heightIn(min = 48.dp)) {
                    Icon(Icons.Rounded.ContentCopy, null, modifier = Modifier.size(16.dp))
                    Text("Progression", style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(start = 6.dp))
                }
                Box {
                    IconButton(onClick = { menu = true }) { Icon(Icons.Rounded.MoreVert, contentDescription = "More for exercise ${index + 1}") }
                    DropdownMenu(expanded = menu, onDismissRequest = { menu = false }, shape = RoundedCornerShape(16.dp)) {
                        if (index > 0) DropdownMenuItem(text = { Text("Move up") }, onClick = { menu = false; onMoveBy(-1) })
                        if (index < count - 1) DropdownMenuItem(text = { Text("Move down") }, onClick = { menu = false; onMoveBy(1) })
                        DropdownMenuItem(
                            text = { Text("Remove from session", color = LocalStudio.current.danger) },
                            leadingIcon = { Icon(Icons.Rounded.DeleteOutline, null, tint = LocalStudio.current.danger) },
                            onClick = { menu = false; onRemove() }
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun AddSlot(number: Int, modifier: Modifier, onClick: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    Box(
        modifier.fillMaxWidth().heightIn(min = 72.dp).clip(RoundedCornerShape(18.dp))
            .drawDashedBorder(cs.outline)
            .clickable(onClick = onClick)
            .semantics { role = Role.Button; contentDescription = "Add exercise $number" },
        contentAlignment = Alignment.Center
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(28.dp).clip(CircleShape).background(cs.primaryContainer), contentAlignment = Alignment.Center) {
                Icon(Icons.Rounded.Add, null, tint = cs.onPrimaryContainer, modifier = Modifier.size(18.dp))
            }
            Text("Add exercise", style = MaterialTheme.typography.labelLarge, color = cs.primary, modifier = Modifier.padding(start = 10.dp))
            Text("  ·  slot $number", style = MaterialTheme.typography.labelMedium, color = cs.onSurfaceVariant)
        }
    }
}

private fun Modifier.drawDashedBorder(color: Color): Modifier = this.drawBehind {
    drawRoundRect(
        color, cornerRadius = CornerRadius(18.dp.toPx()),
        style = androidx.compose.ui.graphics.drawscope.Stroke(
            width = 1.5.dp.toPx(),
            pathEffect = androidx.compose.ui.graphics.PathEffect.dashPathEffect(floatArrayOf(8.dp.toPx(), 6.dp.toPx()))
        )
    )
}

/** "+ slot" chooser: draw a new pitch, or drop in a saved exercise. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AddExerciseSheet(library: List<Exercise>, onDismiss: () -> Unit, onCreate: () -> Unit, onGenerate: (() -> Unit)?, onPick: (Exercise) -> Unit) {
    val state = rememberModalBottomSheetState(skipPartiallyExpanded = library.size > 3)
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = state, containerColor = MaterialTheme.colorScheme.surface) {
        LazyColumn(Modifier.navigationBarsPadding().padding(horizontal = 20.dp), contentPadding = androidx.compose.foundation.layout.PaddingValues(bottom = 16.dp)) {
            item {
                Text("Add an exercise", style = MaterialTheme.typography.titleLarge)
                Surface(
                    onClick = onCreate, shape = RoundedCornerShape(18.dp), color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.fillMaxWidth().padding(top = 14.dp)
                ) {
                    Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Rounded.Draw, null, tint = MaterialTheme.colorScheme.onPrimary)
                        Column(Modifier.padding(start = 14.dp)) {
                            Text("Draw new on pitch", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onPrimary)
                            Text("Blank half pitch, 10 minutes", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onPrimary.copy(alpha = 0.85f))
                        }
                    }
                }
                onGenerate?.let { gen ->
                    Surface(
                        onClick = gen, shape = RoundedCornerShape(18.dp), color = MaterialTheme.colorScheme.primaryContainer,
                        modifier = Modifier.fillMaxWidth().padding(top = 10.dp)
                    ) {
                        Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Rounded.AutoAwesome, null, tint = MaterialTheme.colorScheme.onPrimaryContainer)
                            Column(Modifier.padding(start = 14.dp)) {
                                Text("Generate with AI", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onPrimaryContainer)
                                Text("Describe it, preview it, add it", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.85f))
                            }
                        }
                    }
                }
                Row(Modifier.padding(top = 22.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Rounded.LibraryBooks, null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(18.dp))
                    Text("From your exercise library", style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(start = 8.dp))
                }
                if (library.isEmpty()) Text(
                    "Exercises you make with New exercise are saved here automatically.",
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(vertical = 8.dp)
                )
            }
            items(library, key = { it.id }) { ex ->
                Row(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).clickable { onPick(ex) }
                        .semantics(mergeDescendants = true) { role = Role.Button }.padding(vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    ThumbBox(ex.graphic, Modifier.size(72.dp, 56.dp))
                    Column(Modifier.weight(1f).padding(start = 14.dp)) {
                        Text(ex.displayTitle, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(
                            listOfNotNull(PRESET_SHORT[ex.graphic.pitch], ex.graphic.players.size.takeIf { it > 0 }?.let { playersLabel(it) }, ex.durationMinutes?.let { "$it min" }).joinToString(" · "),
                            style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Icon(Icons.Rounded.Add, contentDescription = "Add ${ex.displayTitle}", tint = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(end = 8.dp))
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DateDialog(current: String?, onDismiss: () -> Unit, onPick: (String?) -> Unit) {
    val initial = current?.let { runCatching { LocalDate.parse(it).atStartOfDay().toInstant(ZoneOffset.UTC).toEpochMilli() }.getOrNull() }
    val state = rememberDatePickerState(initialSelectedDateMillis = initial ?: System.currentTimeMillis())
    DatePickerDialog(
        onDismissRequest = onDismiss,
        confirmButton = {
            TextButton(onClick = {
                onPick(state.selectedDateMillis?.let { Instant.ofEpochMilli(it).atZone(ZoneOffset.UTC).toLocalDate().toString() })
            }) { Text("Set date") }
        },
        dismissButton = {
            Row {
                if (current != null) TextButton(onClick = { onPick(null) }) { Text("Clear") }
                TextButton(onClick = onDismiss) { Text("Cancel") }
            }
        }
    ) { DatePicker(state = state) }
}

/**
 * Grouped chip picker with a "Your own" band. Typed values are saved app-wide (not in the session) and offered
 * again in every session; the small ✕ removes one from that list with an inline Undo, and never touches
 * sessions that already use it.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TagPickerDialog(
    title: String,
    bands: List<Pair<String, List<String>>>,
    saved: List<String>,
    chosen: List<String>,
    compactChips: Boolean = false,
    customHint: String,
    onDismiss: () -> Unit,
    onClear: (() -> Unit)?,
    onSavedChange: (List<String>) -> Unit,
    onPick: (value: String, custom: Boolean) -> Unit
) {
    var custom by remember { mutableStateOf("") }
    var removed by remember { mutableStateOf<Pair<String, List<String>>?>(null) }
    val builtIn = bands.flatMap { it.second }
    val own = SavedTags.options(emptyList(), saved, exclude = builtIn)
    fun isChosen(v: String) = chosen.any { it.equals(v, true) }
    androidx.compose.material3.AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            // The chip list scrolls; the "type your own" field stays pinned below it so it is never cut at the fold
            // (large font, 360dp width).
            Column {
            Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                bands.forEach { (band, options) ->
                    if (bands.size > 1 || own.isNotEmpty() || removed != null) BandLabel(band)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        options.forEach { o -> PickChip(o, isChosen(o), compactChips) { onPick(o, false) } }
                    }
                }
                if (own.isNotEmpty() || removed != null) {
                    BandLabel("Your own")
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        own.forEach { o ->
                            PickChip(o, isChosen(o), compactChips, onRemove = {
                                removed = o to saved
                                onSavedChange(SavedTags.remove(saved, o))
                            }) { onPick(o, false) }
                        }
                    }
                    removed?.let { (name, before) ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("Removed \u201C$name\u201D from your list", style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f))
                            TextButton(onClick = { onSavedChange(before); removed = null }) { Text("Undo") }
                        }
                    }
                }
            }
                OutlinedTextField(
                    value = custom, onValueChange = { custom = it.take(SavedTags.MAX_LENGTH) }, singleLine = true,
                    placeholder = { Text(customHint) }, shape = RoundedCornerShape(14.dp),
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
                    modifier = Modifier.fillMaxWidth().padding(top = 8.dp)
                )
            }
        },
        confirmButton = {
            TextButton(onClick = { onPick(custom, builtIn.none { it.equals(custom.trim(), true) }) }, enabled = custom.isNotBlank()) { Text("Add") }
        },
        dismissButton = {
            Row {
                if (onClear != null) TextButton(onClick = onClear) { Text("Clear") }
                TextButton(onClick = onDismiss) { Text("Cancel") }
            }
        }
    )
}

@Composable
private fun BandLabel(text: String) {
    Text(text, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(top = 6.dp).semantics { heading() })
}

@Composable
private fun PickChip(label: String, on: Boolean, compact: Boolean, onRemove: (() -> Unit)? = null, onClick: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(12.dp)
    Row(
        Modifier
            .heightIn(min = 48.dp)
            .then(if (compact) Modifier.widthIn(min = 56.dp) else Modifier)
            .clip(shape)
            .background(if (on) cs.primaryContainer else cs.surface)
            .border(if (on) 1.5.dp else 1.dp, if (on) cs.primary else LocalStudio.current.hairline, shape)
            .clickable(onClick = onClick)
            .semantics(mergeDescendants = true) { role = Role.Button; selected = on }
            .padding(start = if (compact) 10.dp else 14.dp, end = if (onRemove != null) 0.dp else if (compact) 10.dp else 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center
    ) {
        Text(label, style = MaterialTheme.typography.labelLarge, color = if (on) cs.onPrimaryContainer else cs.onSurface, maxLines = 1)
        if (onRemove != null) {
            Box(
                Modifier.size(40.dp, 48.dp).clickable(onClick = onRemove).semantics { contentDescription = "Remove $label from your list"; role = Role.Button },
                contentAlignment = Alignment.Center
            ) { Icon(Icons.Rounded.Close, null, tint = cs.onSurfaceVariant, modifier = Modifier.size(16.dp)) }
        }
    }
}

@Composable
private fun PlayersDialog(current: Int?, onDismiss: () -> Unit, onPick: (Int?) -> Unit) {
    var n by remember { mutableIntStateOf(current ?: 14) }
    androidx.compose.material3.AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Players at practice") },
        text = {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center, modifier = Modifier.fillMaxWidth()) {
                RoundStep(Icons.Rounded.Remove, "One fewer player") { n = (n - 1).coerceAtLeast(1) }
                Text("$n", style = MaterialTheme.typography.displaySmall, modifier = Modifier.width(88.dp), textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                RoundStep(Icons.Rounded.Add, "One more player") { n = (n + 1).coerceAtMost(60) }
            }
        },
        confirmButton = { TextButton(onClick = { onPick(n) }) { Text("Save") } },
        dismissButton = {
            Row {
                if (current != null) TextButton(onClick = { onPick(null) }) { Text("Clear") }
                TextButton(onClick = onDismiss) { Text("Cancel") }
            }
        }
    )
}
