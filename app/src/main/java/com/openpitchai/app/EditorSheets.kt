package com.openpitchai.app

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.foundation.Canvas
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Flip
import androidx.compose.material.icons.rounded.Remove
import androidx.compose.material.icons.rounded.ScreenRotation
import androidx.compose.material.icons.rounded.TableRows
import androidx.compose.material.icons.rounded.ViewColumn
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.openpitchai.app.ui.theme.LocalStudio

@Composable
fun SheetHeading(text: String, modifier: Modifier = Modifier) {
    Text(text, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = modifier.padding(top = 18.dp, bottom = 8.dp))
}

/** Pitch ▾ sheet: preset, orientation, overlays, mirroring and kit colours in one place. */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun PitchSheet(ctrl: EditorController, itemSize: ItemSize, onItemSize: (ItemSize) -> Unit, onOffPitch: (Int) -> Unit, onDismiss: () -> Unit) {
    val state = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val g = ctrl.graphic
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = state, containerColor = MaterialTheme.colorScheme.surface) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 20.dp).navigationBarsPadding().padding(bottom = 16.dp)) {
            Text("Pitch", style = MaterialTheme.typography.titleLarge)
            SheetHeading("Format")
            PitchPreset.entries.chunked(4).forEach { row ->
                Row(Modifier.fillMaxWidth().padding(bottom = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    row.forEach { p -> PresetCard(p, g.isHorizontalPitch, g.pitch == p, Modifier.weight(1f)) { val off = ctrl.setPreset(p); if (off > 0) onOffPitch(off) } }
                }
            }
            SheetHeading("Orientation")
            OrientationToggle(g.isHorizontalPitch, ctrl::setHorizontal)
            SheetHeading("Guides")
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                SheetChip(Icons.Rounded.ViewColumn, "5 channels", g.showVerticalChannels) { ctrl.toggleChannels() }
                SheetChip(Icons.Rounded.TableRows, "Thirds", g.showFieldThirds) { ctrl.toggleThirds() }
                SheetChip(Icons.Rounded.Flip, "Mirror ↔", false) { ctrl.mirrorX() }
                SheetChip(Icons.Rounded.Flip, "Mirror ↕", false, rotateIcon = true) { ctrl.mirrorY() }
            }
            SheetHeading("Item size")
            ItemSizeToggle(itemSize, onItemSize)
            Text(
                "How big players, cones and balls look on this phone. Only the drawing changes: drills and exports keep their layout.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 6.dp)
            )
            SheetHeading("Kit colours")
            listOf(Team.HOME, Team.AWAY, Team.NEUTRAL, Team.GOALKEEPER).forEach { team ->
                val current = when (team) {
                    Team.HOME -> g.homeKit?.primaryColorHex ?: Palette.HOME
                    Team.AWAY -> g.awayKit?.primaryColorHex ?: Palette.AWAY
                    Team.NEUTRAL -> g.neutralKit?.primaryColorHex ?: Palette.NEUTRAL
                    Team.GOALKEEPER -> g.homeKit?.gkColorHex ?: Palette.GOALKEEPER
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    ToolArt(Tool.PlacePlayer(team), g, Modifier.size(30.dp), ctrl.iconStyle)
                    Text(teamName(team), style = MaterialTheme.typography.labelLarge, modifier = Modifier.width(68.dp).padding(start = 8.dp))
                    Row(Modifier.weight(1f), horizontalArrangement = Arrangement.SpaceBetween) {
                        (Palette.KITS + if (team == Team.GOALKEEPER) listOf("#22C55E") else emptyList()).take(6).forEach { hex ->
                            ColourDot(hex, selected = current.equals(hex, true), size = 44.dp) { ctrl.setKit(team, hex) }
                        }
                    }
                }
            }
            Text(
                "Kits are colour-blind safe and every player gets a white rim, so red on green still reads.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 8.dp)
            )
        }
    }
}

@Composable
private fun PresetCard(p: PitchPreset, horizontal: Boolean, selected: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    Column(
        modifier
            .clip(RoundedCornerShape(14.dp))
            .border(if (selected) 2.dp else 1.dp, if (selected) cs.primary else cs.outlineVariant, RoundedCornerShape(14.dp))
            .background(if (selected) cs.primaryContainer else Color.Transparent)
            .clickable(onClick = onClick)
            .semantics { role = Role.RadioButton; this.selected = selected; contentDescription = p.label }
            .padding(6.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Box(Modifier.height(52.dp).fillMaxWidth(), contentAlignment = Alignment.Center) {
            PitchThumbnail(Graphic.blank(p, horizontal), 50.dp)
        }
        Text(
            PRESET_SHORT.getValue(p), style = MaterialTheme.typography.labelSmall, maxLines = 1, overflow = TextOverflow.Ellipsis,
            color = if (selected) cs.onPrimaryContainer else cs.onSurface, textAlign = TextAlign.Center, modifier = Modifier.padding(top = 4.dp)
        )
    }
}

/** Small | Medium | Large item art (app display setting). */
@Composable
fun ItemSizeToggle(current: ItemSize, onChange: (ItemSize) -> Unit) {
    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
        ItemSize.entries.forEachIndexed { i, size ->
            SegmentedButton(
                selected = current == size,
                onClick = { onChange(size) },
                shape = SegmentedButtonDefaults.itemShape(i, ItemSize.entries.size),
                icon = {},
                colors = SegmentedButtonDefaults.colors(
                    activeContainerColor = MaterialTheme.colorScheme.primaryContainer,
                    activeContentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                    activeBorderColor = MaterialTheme.colorScheme.primary
                ),
                modifier = Modifier.heightIn(min = 48.dp),
                label = { Text(size.label, maxLines = 1) }
            )
        }
    }
}

/** Horizontal | Vertical segmented control; each segment carries a small pitch glyph in that direction. */
@Composable
fun OrientationToggle(horizontal: Boolean, onChange: (Boolean) -> Unit) {
    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
        listOf(true, false).forEachIndexed { i, h ->
            SegmentedButton(
                selected = horizontal == h,
                onClick = { onChange(h) },
                shape = SegmentedButtonDefaults.itemShape(i, 2),
                icon = {},
                colors = SegmentedButtonDefaults.colors(
                    activeContainerColor = MaterialTheme.colorScheme.primaryContainer,
                    activeContentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                    activeBorderColor = MaterialTheme.colorScheme.primary
                ),
                modifier = Modifier.heightIn(min = 48.dp),
                label = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        PitchGlyph(h, if (horizontal == h) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant)
                        Text(if (h) "Horizontal" else "Vertical", modifier = Modifier.padding(start = 8.dp), maxLines = 1)
                    }
                }
            )
        }
    }
}

@Composable
private fun PitchGlyph(horizontal: Boolean, color: Color) {
    Canvas(Modifier.size(if (horizontal) 22.dp else 16.dp, if (horizontal) 16.dp else 22.dp)) {
        val sw = 1.5.dp.toPx()
        drawRoundRect(color, style = Stroke(sw), cornerRadius = CornerRadius(2.dp.toPx()))
        if (horizontal) drawLine(color, Offset(size.width / 2, 0f), Offset(size.width / 2, size.height), sw)
        else drawLine(color, Offset(0f, size.height / 2), Offset(size.width, size.height / 2), sw)
    }
}

@Composable
fun SheetChip(icon: ImageVector?, label: String, on: Boolean, rotateIcon: Boolean = false, onClick: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    Row(
        Modifier
            .heightIn(min = 44.dp)
            .clip(RoundedCornerShape(22.dp))
            .background(if (on) cs.primaryContainer else cs.surfaceVariant)
            .then(if (on) Modifier.border(1.5.dp, cs.primary, RoundedCornerShape(22.dp)) else Modifier)
            .clickable(onClick = onClick)
            .semantics { role = Role.Button; selected = on; contentDescription = label }
            .padding(horizontal = 14.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (on) Icon(Icons.Rounded.Check, null, tint = cs.onPrimaryContainer, modifier = Modifier.size(18.dp))
        else if (icon != null) Icon(icon, null, tint = cs.onSurface, modifier = Modifier.size(18.dp).then(if (rotateIcon) Modifier.rotate(90f) else Modifier))
        Text(label, style = MaterialTheme.typography.labelLarge, color = if (on) cs.onPrimaryContainer else cs.onSurface, modifier = Modifier.padding(start = 8.dp))
    }
}

/** Optional exercise metadata: nothing is required, everything saves as you type. */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun ExerciseDetailsSheet(exercise: Exercise, graphic: Graphic, onChange: (Exercise) -> Unit, onDismiss: () -> Unit) {
    val state = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var ex by remember { mutableStateOf(exercise) }
    fun update(e: Exercise) { ex = e; onChange(e) }
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = state, containerColor = MaterialTheme.colorScheme.surface) {
        Column(
            Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 20.dp).navigationBarsPadding().padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Text("Exercise details", style = MaterialTheme.typography.titleLarge)
            Text("All optional. Shown on session cards and in exports.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(8.dp))
            DetailField("Title", ex.title ?: "", "Untitled exercise", maxLength = 120) { update(ex.copy(title = it.ifBlank { null })) }
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.padding(top = 8.dp)) {
                Stepper("Minutes", ex.durationMinutes, 5, 1..300, Modifier.weight(1f)) { update(ex.copy(durationMinutes = it)) }
                Stepper("Sets", ex.sets, 1, 1..50, Modifier.weight(1f)) { update(ex.copy(sets = it)) }
            }
            DetailField("Work / rest or reps", ex.repsOrInterval ?: "", "e.g. 4 × 3 min, 1 min rest", maxLength = 200) { update(ex.copy(repsOrInterval = it.ifBlank { null })) }
            val pitchSize = PitchLayout.of(graphic).let { l ->
                val u = graphic.displayUnit
                val w = ((l.right - l.left) / l.upy * u.perYard).toInt(); val h = ((l.bottom - l.top) / l.upy * u.perYard).toInt()
                "$w × $h ${u.short}"
            }
            DetailField("Field size", ex.fieldDimensions ?: "", pitchSize, maxLength = 120) { update(ex.copy(fieldDimensions = it.ifBlank { null })) }
            SheetHeading("Intensity")
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                IntensityLoad.entries.forEach { load ->
                    SheetChip(null, load.label, ex.intensityLoad == load) {
                        update(ex.copy(intensityLoad = if (ex.intensityLoad == load) null else load))
                    }
                }
            }
            Spacer(Modifier.height(8.dp))
            DetailField("Set-up", ex.setupNotes ?: "", "Grid, groups, rotations", maxLength = 3000, lines = 3) { update(ex.copy(setupNotes = it.ifBlank { null })) }
            DetailField("Rules and scoring", ex.rulesAndScoring ?: "", "e.g. 8 passes = 1 point", maxLength = 3000, lines = 3) { update(ex.copy(rulesAndScoring = it.ifBlank { null })) }
            DetailField(
                "Coaching points (one per line)", ex.coachingPoints.joinToString("\n"), "Open body to receive\nScan before the ball arrives",
                maxLength = 6000, lines = 4
            ) { text -> update(ex.copy(coachingPoints = text.split('\n').map { it.trim() }.filter { it.isNotEmpty() }.take(30).map { it.take(400) })) }
        }
    }
}

@Composable
private fun DetailField(label: String, value: String, placeholder: String, maxLength: Int, lines: Int = 1, onChange: (String) -> Unit) {
    var text by remember { mutableStateOf(value) }
    OutlinedTextField(
        value = text,
        onValueChange = { text = it.take(maxLength); onChange(text) },
        label = { Text(label) },
        placeholder = { Text(placeholder, color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f)) },
        singleLine = lines == 1,
        minLines = lines,
        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
        shape = RoundedCornerShape(14.dp),
        modifier = Modifier.fillMaxWidth().padding(top = 6.dp)
    )
}

/** Compact - value + stepper with 48 dp buttons; empty until first tap. */
@Composable
fun Stepper(label: String, value: Int?, step: Int, range: IntRange, modifier: Modifier = Modifier, onChange: (Int?) -> Unit) {
    val cs = MaterialTheme.colorScheme
    Column(modifier) {
        Text(label, style = MaterialTheme.typography.labelMedium, color = cs.onSurfaceVariant)
        Row(
            Modifier.padding(top = 4.dp).fillMaxWidth().height(48.dp).clip(RoundedCornerShape(14.dp)).border(1.dp, cs.outlineVariant, RoundedCornerShape(14.dp)),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = {
                val v = value ?: return@IconButton
                onChange(if (v - step < range.first) null else v - step)
            }, enabled = value != null) { Icon(Icons.Rounded.Remove, "Less $label") }
            Text(
                value?.toString() ?: "–", style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center,
                modifier = Modifier.weight(1f)
            )
            IconButton(onClick = { onChange(((value ?: 0) + step).coerceIn(range)) }) { Icon(Icons.Rounded.Add, "More $label") }
        }
    }
}
