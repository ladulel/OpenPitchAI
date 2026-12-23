package com.openpitchai.app

import androidx.compose.material3.HorizontalDivider
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowRightAlt
import androidx.compose.material.icons.automirrored.rounded.RotateRight
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.FlipToBack
import androidx.compose.material.icons.rounded.FlipToFront
import androidx.compose.material.icons.rounded.Layers
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material.icons.rounded.LinkOff
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.LockOpen
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.Remove
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.SwapHoriz
import androidx.compose.material.icons.rounded.SwapVert
import androidx.compose.material.icons.rounded.Tag
import androidx.compose.material.icons.rounded.ChangeHistory
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.openpitchai.app.ui.theme.LocalStudio

/**
 * Contextual pill for the current selection: only the actions that make sense for what is
 * selected, with Trash pinned on the right so deleting is always one tap.
 */
@Composable
fun SelectionBar(
    ctrl: EditorController,
    onDelete: () -> Unit,
    onEditLabel: (labelId: String) -> Unit,
    onEditPlayer: (playerId: String) -> Unit,
    modifier: Modifier = Modifier,
    vertical: Boolean = false
) {
    val g = ctrl.graphic
    val sel = ctrl.selection
    val players = g.players.filter { it.id in sel }
    val equipment = g.equipment.filter { it.id in sel }
    val lines = g.lines.filter { it.id in sel }
    val zones = g.zones.filter { it.id in sel }
    val labels = g.labels.filter { it.id in sel }
    var colourMode by remember(sel) { mutableStateOf(false) }
    val cs = MaterialTheme.colorScheme
    val studio = LocalStudio.current

    val only = sel.size == 1
    val cones = equipment.filter { it.type == EquipmentType.CONE || it.type == EquipmentType.DISC_MARKER }
    val goals = equipment.filter { it.type == EquipmentType.GOAL_FULL || it.type == EquipmentType.GOAL_MINI }
    val canColour = (equipment.any { it.type != EquipmentType.BALL } && cones.size != equipment.size) || lines.isNotEmpty() || zones.isNotEmpty() || labels.isNotEmpty()
    val canResize = players.isNotEmpty() || equipment.isNotEmpty()

    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(28.dp),
        color = studio.pill,
        shadowElevation = 8.dp,
        border = BorderStroke(1.dp, cs.outlineVariant)
    ) {
        val actions: @Composable () -> Unit = {
                if (colourMode) {
                    PillAction(Icons.Rounded.Close, "Back", { colourMode = false })
                    Palette.MARKUP.forEach { hex ->
                        ColourDot(hex, selected = false) { ctrl.recolorSelection(hex); colourMode = false }
                    }
                } else {
                    PillAction(Icons.Rounded.Close, "Done", { ctrl.clearSelection() }, desc = "Deselect")
                    if (!only) CountBadge(sel.size)

                    // Players: number, team, facing, unit, wedges.
                    if (players.isNotEmpty() && players.size == sel.size) {
                        if (only) PillAction(Icons.Rounded.Edit, "#${players[0].label}", { onEditPlayer(players[0].id) }, desc = "Edit player number or role")
                        PillAction(Icons.Rounded.SwapHoriz, teamName(players.first().team), {
                            val order = Team.entries
                            ctrl.setTeam(order[(order.indexOf(players.first().team) + 1) % order.size])
                        }, desc = "Change team, now ${teamName(players.first().team)}")
                        PillAction(Icons.AutoMirrored.Rounded.RotateRight, "Turn", { ctrl.rotateSelection(45f) }, desc = "Turn 45 degrees; or twist with two fingers")
                        if (players.size >= 2) {
                            val units = players.map { it.linkedUnitId }.distinct()
                            val linked = units.size == 1 && units[0] != null
                            PillAction(if (linked) Icons.Rounded.LinkOff else Icons.Rounded.Link, if (linked) "Unlink" else "Link",
                                { if (linked) ctrl.unlinkSelection() else ctrl.linkSelection() }, desc = if (linked) "Unlink unit" else "Link as a unit that moves together")
                        } else if (players[0].linkedUnitId != null) {
                            PillAction(Icons.Rounded.LinkOff, "Unlink", { ctrl.unlinkSelection() }, desc = "Remove from unit")
                        }
                        PillAction(Icons.Rounded.Layers, "Shadow", { ctrl.toggleCoverShadow() }, active = players.all { it.showCoverShadow },
                            desc = "Cover shadow behind the player")
                        if (players.any { it.team == Team.GOALKEEPER }) {
                            PillAction(Icons.Rounded.ChangeHistory, "GK arc", { ctrl.toggleGkArc() }, active = players.all { it.showGkAngleArc })
                        }
                    }

                    // Lines: style, arrow, number.
                    if (lines.isNotEmpty() && lines.size == sel.size) {
                        LineStyle.entries.forEach { style ->
                            val on = lines.all { it.style == style }
                            ArtAction(style.short(), on, { ctrl.setLineStyle(style) }) {
                                ToolArt(Tool.DrawLine(style), g, Modifier.size(24.dp), ink = cs.onSurface)
                            }
                        }
                        Divider()
                        PillAction(Icons.AutoMirrored.Rounded.ArrowRightAlt, "Arrow", { ctrl.toggleArrow() }, active = lines.all { it.hasArrow })
                        PillAction(Icons.Rounded.Tag, "Step #", { ctrl.toggleSequence() }, active = lines.all { it.sequenceNumber != null },
                            desc = "Sequence number badge")
                    }

                    // Cones: four one-tap colours.
                    if (cones.isNotEmpty() && cones.size == sel.size) {
                        Palette.CONES.forEach { hex ->
                            ColourDot(hex, selected = cones.all { it.colorHex.equals(hex, true) || (it.colorHex == null && hex == Palette.CONES[0] && it.type == EquipmentType.CONE) }) {
                                ctrl.recolorSelection(hex)
                            }
                        }
                    }

                    // Goals: flip.
                    if (goals.isNotEmpty() && goals.size == sel.size) {
                        PillAction(Icons.Rounded.SwapVert, "Flip", { ctrl.flipSelection() }, desc = "Flip goal 180 degrees")
                        PillAction(Icons.AutoMirrored.Rounded.RotateRight, "Turn", { ctrl.rotateSelection(90f) }, desc = "Turn goal 90 degrees")
                    } else if (equipment.isNotEmpty() && equipment.size == sel.size &&
                        equipment.any { it.type == EquipmentType.HURDLE || it.type == EquipmentType.AGILITY_LADDER || it.type == EquipmentType.REBOUNDER }) {
                        PillAction(Icons.AutoMirrored.Rounded.RotateRight, "Turn", { ctrl.rotateSelection(45f) })
                    }

                    // Zones: shape, lock, layer order.
                    if (zones.isNotEmpty() && zones.size == sel.size) {
                        ZoneShape.entries.forEach { shape ->
                            ArtAction(if (shape == ZoneShape.RECTANGLE) "Box" else "Ellipse", zones.all { it.shape == shape }, { ctrl.setZoneShape(shape) }) {
                                ToolArt(Tool.DrawZone(shape), g, Modifier.size(24.dp), ink = cs.onSurface)
                            }
                        }
                        val locked = zones.all { it.isLocked }
                        PillAction(if (locked) Icons.Rounded.Lock else Icons.Rounded.LockOpen, if (locked) "Locked" else "Lock",
                            { ctrl.toggleLock() }, active = locked, desc = "Lock zone so players can be dragged inside it")
                        if (only) {
                            PillAction(Icons.Rounded.FlipToFront, "To front", { ctrl.zoneToFront() })
                            PillAction(Icons.Rounded.FlipToBack, "To back", { ctrl.zoneToBack() })
                        }
                    }

                    // Labels.
                    if (labels.size == 1 && only) {
                        PillAction(Icons.Rounded.Edit, "Edit", { onEditLabel(labels[0].id) }, desc = "Edit text")
                        PillAction(Icons.AutoMirrored.Rounded.RotateRight, "Turn", { ctrl.rotateSelection(15f) }, desc = "Turn text 15 degrees")
                    }

                    if (canColour && !(cones.isNotEmpty() && cones.size == sel.size)) PillAction(Icons.Rounded.Palette, "Colour", { colourMode = true })
                    if (canResize) {
                        PillAction(Icons.Rounded.Remove, "Smaller", { ctrl.scaleSelection(0.85f) })
                        PillAction(Icons.Rounded.Add, "Bigger", { ctrl.scaleSelection(1.18f) })
                    }
                    PillAction(Icons.Rounded.ContentCopy, "Copy", { ctrl.duplicateSelection() }, desc = "Duplicate")
                }
        }
        val trash: @Composable () -> Unit = {
            PillAction(Icons.Rounded.DeleteOutline, "Delete", onDelete, tint = studio.danger,
                desc = if (sel.size == 1) "Delete selected item" else "Delete ${sel.size} selected items")
        }
        // Trash is pinned outside the scroll: always visible, always one tap.
        if (vertical) Column(Modifier.width(68.dp).padding(vertical = 4.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Lane(true, Modifier.weight(1f, fill = false)) { actions() }
            HorizontalDivider(Modifier.width(36.dp).padding(vertical = 4.dp), color = cs.outlineVariant)
            trash()
        } else Row(Modifier.height(60.dp), verticalAlignment = Alignment.CenterVertically) {
            Lane(false, Modifier.weight(1f, fill = false).padding(start = 4.dp)) { actions() }
            VerticalDivider(Modifier.fillMaxHeight().padding(vertical = 12.dp), color = cs.outlineVariant)
            Box(Modifier.padding(horizontal = 4.dp)) { trash() }
        }
    }
}

fun teamName(t: Team) = when (t) { Team.HOME -> "Home"; Team.AWAY -> "Away"; Team.NEUTRAL -> "Neutral"; Team.GOALKEEPER -> "GK" }

@Composable
private fun Divider() = LaneDivider()

@Composable
private fun CountBadge(n: Int) {
    Box(
        Modifier.padding(horizontal = 4.dp).clip(RoundedCornerShape(12.dp)).background(MaterialTheme.colorScheme.primaryContainer)
            .padding(horizontal = 10.dp, vertical = 4.dp)
    ) {
        Text(if (LocalLaneVertical.current) "$n\nselected" else "$n selected", style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onPrimaryContainer, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
    }
}

@Composable
private fun PillAction(
    icon: ImageVector, label: String, onClick: () -> Unit,
    tint: Color = Color.Unspecified, active: Boolean = false, desc: String = label
) {
    val cs = MaterialTheme.colorScheme
    val fg = when { tint != Color.Unspecified -> tint; active -> cs.onPrimaryContainer; else -> cs.onSurface }
    Column(
        modifier = Modifier
            .widthIn(min = 52.dp)
            .heightIn(min = 52.dp)
            .clip(RoundedCornerShape(18.dp))
            .background(if (active) cs.primaryContainer else Color.Transparent)
            .clickable(onClick = onClick)
            .semantics { role = Role.Button; contentDescription = if (active) "$desc, on" else desc }
            .padding(horizontal = 8.dp, vertical = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Icon(icon, contentDescription = null, tint = fg, modifier = Modifier.size(22.dp))
        Text(label, color = fg, style = MaterialTheme.typography.labelSmall, maxLines = 1)
    }
}

@Composable
private fun ArtAction(label: String, active: Boolean, onClick: () -> Unit, art: @Composable () -> Unit) {
    val cs = MaterialTheme.colorScheme
    Column(
        modifier = Modifier
            .widthIn(min = 52.dp)
            .heightIn(min = 52.dp)
            .clip(RoundedCornerShape(18.dp))
            .background(if (active) cs.primaryContainer else Color.Transparent)
            .clickable(onClick = onClick)
            .semantics { role = Role.RadioButton; contentDescription = if (active) "$label, current" else label }
            .padding(horizontal = 6.dp, vertical = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        art()
        Text(label, color = if (active) cs.onPrimaryContainer else cs.onSurfaceVariant, style = MaterialTheme.typography.labelSmall, maxLines = 1)
    }
}
