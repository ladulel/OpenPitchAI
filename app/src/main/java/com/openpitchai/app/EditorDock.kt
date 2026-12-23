package com.openpitchai.app

import androidx.compose.foundation.layout.offset

import kotlin.math.min
import kotlin.math.max
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.TextUnit
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material.icons.rounded.NearMe
import androidx.compose.material.icons.rounded.Title
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.openpitchai.app.ui.theme.LocalStudio

/** Equipment behind the "Gear" cell (cones and balls have their own cells). */
val GEAR_TOOLS = listOf(
    EquipmentType.GOAL_FULL, EquipmentType.GOAL_MINI, EquipmentType.DISC_MARKER, EquipmentType.MANNEQUIN,
    EquipmentType.POLE, EquipmentType.HURDLE, EquipmentType.AGILITY_LADDER, EquipmentType.REBOUNDER, EquipmentType.COACH
)

/** Which dock cell a tool belongs to (line and zone variants share one cell each, gear shares the Gear cell). */
/** Dock cells. ZONE is the shared markup cell: box, ellipse or text, remembering the last one used. */
enum class DockSlot { MOVE, ERASER, HOME, AWAY, NEUTRAL, GK, CONE, BALL, GEAR, PASS, RUN, DRIBBLE, SHOT, ZONE }

fun Tool.slot(): DockSlot = when (this) {
    Tool.Select -> DockSlot.MOVE
    Tool.Eraser -> DockSlot.ERASER
    is Tool.PlacePlayer -> when (team) { Team.HOME -> DockSlot.HOME; Team.AWAY -> DockSlot.AWAY; Team.NEUTRAL -> DockSlot.NEUTRAL; Team.GOALKEEPER -> DockSlot.GK }
    is Tool.PlaceEquipment -> when (type) { EquipmentType.CONE -> DockSlot.CONE; EquipmentType.BALL -> DockSlot.BALL; else -> DockSlot.GEAR }
    is Tool.DrawLine -> if (plain) DockSlot.PASS else when (style) { LineStyle.DASHED_RUN -> DockSlot.RUN; LineStyle.SNAKED_DRIBBLE -> DockSlot.DRIBBLE; LineStyle.SHOT -> DockSlot.SHOT; else -> DockSlot.PASS }
    is Tool.DrawZone -> DockSlot.ZONE
    Tool.AddLabel -> DockSlot.ZONE
}

/** Placement tools (thumb row nearest the pitch / left rail) and drawing tools (bottom row / right rail). */
val PLACE_ROW = listOf(DockSlot.HOME, DockSlot.AWAY, DockSlot.NEUTRAL, DockSlot.GK, DockSlot.CONE, DockSlot.BALL, DockSlot.GEAR)
// Seven cells per row keeps every cell >= 48 dp wide on a 360 dp phone at 1.3x font; Text lives in the Zone cell.
val DRAW_ROW = listOf(DockSlot.MOVE, DockSlot.ERASER, DockSlot.PASS, DockSlot.RUN, DockSlot.DRIBBLE, DockSlot.SHOT, DockSlot.ZONE)

/** Landscape split rails: placement under one thumb, drawing under the other (left-handed swaps the sides). */
val PLACE_RAIL = listOf(DockSlot.MOVE) + PLACE_ROW
val DRAW_RAIL = DRAW_ROW.filter { it != DockSlot.MOVE }

/**
 * Remembers the last variant used in each shared cell (gear type, ellipse vs rectangle, and the Pass cell's
 * Pass / Counter / Line / Dashed line). The plain Line variants share the Pass cell, so the dock keeps seven cells.
 */
class DockMemory {
    var gear: EquipmentType = EquipmentType.GOAL_MINI
    var passTool: Tool.DrawLine = Tool.DrawLine(LineStyle.SOLID_PASS)
    var zoneShape: ZoneShape = ZoneShape.RECTANGLE
    var markText: Boolean = false

    fun toolFor(slot: DockSlot): Tool = when (slot) {
        DockSlot.MOVE -> Tool.Select
        DockSlot.ERASER -> Tool.Eraser
        DockSlot.HOME -> Tool.PlacePlayer(Team.HOME)
        DockSlot.AWAY -> Tool.PlacePlayer(Team.AWAY)
        DockSlot.NEUTRAL -> Tool.PlacePlayer(Team.NEUTRAL)
        DockSlot.GK -> Tool.PlacePlayer(Team.GOALKEEPER)
        DockSlot.CONE -> Tool.PlaceEquipment(EquipmentType.CONE)
        DockSlot.BALL -> Tool.PlaceEquipment(EquipmentType.BALL)
        DockSlot.GEAR -> Tool.PlaceEquipment(gear)
        DockSlot.PASS -> passTool
        DockSlot.RUN -> Tool.DrawLine(LineStyle.DASHED_RUN)
        DockSlot.DRIBBLE -> Tool.DrawLine(LineStyle.SNAKED_DRIBBLE)
        DockSlot.SHOT -> Tool.DrawLine(LineStyle.SHOT)
        DockSlot.ZONE -> if (markText) Tool.AddLabel else Tool.DrawZone(zoneShape)
    }

    fun note(tool: Tool) {
        when (tool) {
            is Tool.PlaceEquipment -> if (tool.type != EquipmentType.CONE && tool.type != EquipmentType.BALL) gear = tool.type
            is Tool.DrawLine -> if (tool.slot() == DockSlot.PASS) passTool = tool
            is Tool.DrawZone -> { zoneShape = tool.shape; markText = false }
            Tool.AddLabel -> markText = true
            else -> Unit
        }
    }
}

/** The Pass cell's label: one short word whichever variant it holds (a dashed line is still "Line"). */
private fun passLabel(t: Tool.DrawLine) = when {
    t.plain -> "Line"
    t.style == LineStyle.TRANSITION_COUNTER -> "Counter"
    else -> "Pass"
}

private fun slotLabel(slot: DockSlot, mem: DockMemory): String = when (slot) {
    DockSlot.GEAR -> "Gear"   // the art shows which item; a fixed word keeps every label the same size
    DockSlot.PASS -> passLabel(mem.passTool)
    DockSlot.ZONE -> if (mem.markText) "Text" else "Zone"
    else -> mem.toolFor(slot).label()
}

/** One tool cell: the item's real art over a short label; selected = tinted pill with an accent rim. */
@Composable
fun DockCell(
    slot: DockSlot,
    ctrl: EditorController,
    mem: DockMemory,
    onPick: (Tool) -> Unit,
    modifier: Modifier = Modifier,
    showLabel: Boolean = true,
    height: Dp = 54.dp,
    labelSize: TextUnit = 11.sp
) {
    val tool = mem.toolFor(slot)
    val active = ctrl.tool.slot() == slot
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(if (pressed) 0.92f else 1f, tween(90), label = "press")
    val cs = MaterialTheme.colorScheme
    val bg by animateColorAsState(if (active) cs.primaryContainer else Color.Transparent, tween(140), label = "bg")
    val labelColor = if (active) cs.onPrimaryContainer else cs.onSurfaceVariant
    val view = LocalView.current
    val label = slotLabel(slot, mem)
    Column(
        modifier = modifier
            .heightIn(min = height)
            .scale(scale)
            .clip(RoundedCornerShape(14.dp))
            .background(bg)
            .then(if (active) Modifier.border(1.5.dp, cs.primary, RoundedCornerShape(14.dp)) else Modifier)
            .clickable(interactionSource = interaction, indication = null) {
                view.studioHaptic(Haptic.TICK)
                onPick(tool)
            }
            .semantics {
                role = Role.Tab; selected = active
                contentDescription = "${if (slot == DockSlot.GEAR || slot == DockSlot.PASS) tool.label() else label} tool. ${tool.hint()}"
            }
            .padding(vertical = 5.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Box(Modifier.size(28.dp), contentAlignment = Alignment.Center) {
            when (slot) {
                DockSlot.MOVE -> Icon(Icons.Rounded.NearMe, null, tint = if (active) cs.primary else cs.onSurface, modifier = Modifier.size(24.dp))
                DockSlot.ZONE -> if (tool == Tool.AddLabel) Icon(Icons.Rounded.Title, null, tint = if (active) cs.primary else cs.onSurface, modifier = Modifier.size(22.dp).offset(x = (-2).dp, y = 2.dp))
                    else ToolArt(tool, ctrl.graphic, Modifier.size(28.dp), ctrl.iconStyle, ink = cs.onSurface)
                else -> ToolArt(
                    tool, ctrl.graphic, Modifier.size(28.dp), ctrl.iconStyle, ink = cs.onSurface,
                    colorHex = when (tool) {
                        is Tool.PlaceEquipment -> ctrl.equipColorFor(tool.type)
                        is Tool.DrawLine -> ctrl.lineColorFor(tool.style, tool.plain).takeIf { it != Palette.lineDefault(tool.style, tool.plain) }
                        else -> null
                    }
                )
            }
            if (slot == DockSlot.GEAR || slot == DockSlot.ZONE) {
                Icon(
                    Icons.Rounded.KeyboardArrowUp, null, tint = cs.onSurfaceVariant,
                    modifier = Modifier.align(Alignment.TopEnd).size(14.dp).background(cs.surface, CircleShape)
                )
            }
        }
        if (showLabel) {
            // One size for the whole dock (see rememberDockLabelSize), so no label looks smaller than its neighbours.
            Text(
                label, style = MaterialTheme.typography.labelSmall, fontSize = labelSize, color = labelColor,
                maxLines = 1, softWrap = false, overflow = TextOverflow.Clip,
                modifier = Modifier.padding(top = 2.dp)
            )
        }
    }
}

/** Portrait dock: placement row above drawing row, every cell at least 48 dp wide on a 360 dp phone. */
@Composable
fun ToolDock(ctrl: EditorController, mem: DockMemory, onPick: (Tool) -> Unit, modifier: Modifier = Modifier) {
    BoxWithConstraints(modifier.padding(horizontal = 4.dp, vertical = 4.dp)) {
        val cols = max(PLACE_ROW.size, DRAW_ROW.size)
        val labelSize = rememberDockLabelSize((maxWidth - 2.dp * (cols - 1)) / cols, mem)
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            for (row in listOf(PLACE_ROW, DRAW_ROW)) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                    row.forEach { slot -> DockCell(slot, ctrl, mem, onPick, Modifier.weight(1f), labelSize = labelSize) }
                }
            }
        }
    }
}

/**
 * The largest size (up to 11 sp, at least 8 sp) at which every dock label fits its cell. Measured against the
 * longest possible label, so switching Pass to Counter never changes the size.
 */
@Composable
fun rememberDockLabelSize(cellWidth: Dp, mem: DockMemory): TextUnit {
    val measurer = rememberTextMeasurer()
    val style = MaterialTheme.typography.labelSmall
    val density = LocalDensity.current
    val labels = remember { DockSlot.entries.map { slotLabelFor(it) }.distinct() + listOf("Text", "Counter", "Line", "Dashed") }
    return remember(cellWidth, density.fontScale, density.density, style) {
        val widest = labels.maxOf { measurer.measure(it, style.copy(fontSize = DesignTokens.Chrome.DOCK_LABEL_MAX_SP.sp), softWrap = false, maxLines = 1).size.width }
        val avail = with(density) { (cellWidth - 4.dp).toPx() }
        val f = if (widest <= 0) 1f else min(1f, avail / widest)
        (DesignTokens.Chrome.DOCK_LABEL_MAX_SP * f).coerceAtLeast(DesignTokens.Chrome.DOCK_LABEL_MIN_SP).sp
    }
}

private fun slotLabelFor(slot: DockSlot): String = when (slot) {
    DockSlot.GEAR -> "Gear"
    DockSlot.PASS -> "Pass"
    else -> DockMemory().toolFor(slot).label()
}

/** Landscape split-thumb rail: a 2-column grid of cells hugging one screen edge. */
@Composable
fun ToolRail(slots: List<DockSlot>, ctrl: EditorController, mem: DockMemory, onPick: (Tool) -> Unit, modifier: Modifier = Modifier, extra: @Composable () -> Unit = {}) {
    val labelSize = rememberDockLabelSize(50.dp, mem)
    Column(modifier.width(116.dp).padding(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterVertically)) {
        slots.chunked(2).forEach { pair ->
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                pair.forEach { DockCell(it, ctrl, mem, onPick, Modifier.width(50.dp), height = 52.dp, labelSize = labelSize) }
                if (pair.size == 1) Spacer(Modifier.width(50.dp))
            }
        }
        extra()
    }
}

/**
 * Floating options for the active tool, shown over the bottom of the pitch when nothing is selected:
 * gear picker, cone colours, line styles + auto numbering, zone shape, multi-select.
 */
@Composable
fun ToolTray(ctrl: EditorController, mem: DockMemory, onPick: (Tool) -> Unit, modifier: Modifier = Modifier, vertical: Boolean = false) {
    val tool = ctrl.tool
    val cs = MaterialTheme.colorScheme
    val studio = LocalStudio.current
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(26.dp),
        color = studio.pill,
        shadowElevation = 6.dp,
        border = BorderStroke(1.dp, cs.outlineVariant)
    ) {
        // Tray labels follow the dock's rule: one size that fits the longest label in a dock-sized cell, so a large
        // font scale on a 360 dp phone never pushes the last choice (e.g. 1-2-3) off the pill.
        val labelSize = rememberDockLabelSize(48.dp, mem)
        androidx.compose.runtime.CompositionLocalProvider(LocalTrayLabelSize provides labelSize) {
        val lanePad = Modifier.padding(horizontal = if (vertical) 4.dp else 6.dp, vertical = if (vertical) 6.dp else 4.dp)
        if (tool is Tool.DrawLine) {
            // Seven line choices can outgrow a 360 dp phone at a large font, so they scroll while 1-2-3 stays put.
            PinnedLane(vertical, lanePad, pinned = {
                TrayToggle("1-2-3", ctrl.autoNumberLines, "Number new lines in order") { ctrl.autoNumberLines = !ctrl.autoNumberLines }
            }) {
                LINE_CHOICES.forEach { (t, label) ->
                    TrayChoice(label, selected = tool == t, onClick = { onPick(t) }, desc = t.label()) {
                        ToolArt(t, ctrl.graphic, Modifier.size(26.dp), ink = cs.onSurface,
                            colorHex = ctrl.lineColorFor(t.style, t.plain).takeIf { it != Palette.lineDefault(t.style, t.plain) })
                    }
                }
            }
        } else
        Lane(vertical, lanePad) {
            when {
                tool is Tool.PlaceEquipment && tool.type in GEAR_TOOLS -> GEAR_TOOLS.forEach { type ->
                    val t = Tool.PlaceEquipment(type)
                    TrayChoice(type.label, selected = tool.type == type, onClick = { onPick(t) }) {
                        ToolArt(t, ctrl.graphic, Modifier.size(26.dp), ctrl.iconStyle, ink = cs.onSurface, colorHex = ctrl.equipColorFor(type))
                    }
                }
                tool is Tool.PlaceEquipment && tool.type == EquipmentType.CONE -> {
                    TrayHint("Colour")
                    val current = ctrl.equipColorFor(EquipmentType.CONE) ?: Palette.CONES[0]
                    Palette.CONES.forEach { hex ->
                        ColourDot(hex, selected = current.equals(hex, true), size = 44.dp) { ctrl.setEquipColor(EquipmentType.CONE, hex); onPick(tool) }
                    }
                    TrayHint("Drag for a cone box")
                }
                tool is Tool.DrawZone || tool == Tool.AddLabel -> {
                    ZoneShape.entries.forEach { shape ->
                        val t = Tool.DrawZone(shape)
                        TrayChoice(if (shape == ZoneShape.RECTANGLE) "Box" else "Ellipse", selected = (tool as? Tool.DrawZone)?.shape == shape, onClick = { onPick(t) }) {
                            ToolArt(t, ctrl.graphic, Modifier.size(26.dp), ink = cs.onSurface)
                        }
                    }
                    TrayChoice("Text", selected = tool == Tool.AddLabel, onClick = { onPick(Tool.AddLabel) }) {
                        Icon(Icons.Rounded.Title, null, tint = cs.onSurface, modifier = Modifier.size(24.dp))
                    }
                }
                tool == Tool.Select -> {
                    TrayToggle("Select several", ctrl.multiSelect, "Tap items to add them to the selection") { ctrl.multiSelect = !ctrl.multiSelect }
                    TrayHint("or drag a box")
                }
                else -> TrayHint(tool.hint())
            }
        }
        }
    }
}

/** Tray order for the line tools: the plain Line first (solid, dashed), then the dock's order, with Counter (a Pass-cell variant) last. */
val LINE_CHOICES: List<Pair<Tool.DrawLine, String>> =
    listOf(Tool.DrawLine(LineStyle.SOLID_PASS, plain = true) to "Line", Tool.DrawLine(LineStyle.DASHED_RUN, plain = true) to "Dashed") +
        listOf(LineStyle.SOLID_PASS, LineStyle.DASHED_RUN, LineStyle.SNAKED_DRIBBLE, LineStyle.SHOT, LineStyle.TRANSITION_COUNTER).map { Tool.DrawLine(it) to it.short() }

/** A scrolling lane of choices with one control pinned at its end (1-2-3), in either direction. */
@Composable
private fun PinnedLane(vertical: Boolean, modifier: Modifier, pinned: @Composable () -> Unit, content: @Composable () -> Unit) {
    androidx.compose.runtime.CompositionLocalProvider(LocalLaneVertical provides vertical) {
        if (vertical) Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
            Lane(true, Modifier.weight(1f, fill = false)) { content() }
            pinned()
        } else Row(modifier, verticalAlignment = Alignment.CenterVertically) {
            Lane(false, Modifier.weight(1f, fill = false)) { content() }
            pinned()
        }
    }
}

private val LocalTrayLabelSize = androidx.compose.runtime.compositionLocalOf { DesignTokens.Chrome.DOCK_LABEL_MAX_SP.sp }

fun Tool.hasTray(): Boolean = when (this) {
    is Tool.PlaceEquipment -> type != EquipmentType.BALL
    is Tool.DrawLine, is Tool.DrawZone, Tool.AddLabel -> true
    // Move and Eraser pills are hints: shown briefly by the editor, not parked over the grass.
    else -> false
}

@Composable
private fun TrayHint(text: String) {
    val vertical = LocalLaneVertical.current
    Text(
        text, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
        textAlign = androidx.compose.ui.text.style.TextAlign.Center,
        modifier = if (vertical) Modifier.width(64.dp).padding(vertical = 4.dp) else Modifier.padding(horizontal = 10.dp),
        maxLines = if (vertical) 3 else 1
    )
}

@Composable
private fun TrayChoice(label: String, selected: Boolean, onClick: () -> Unit, desc: String = label, art: @Composable () -> Unit) {
    val cs = MaterialTheme.colorScheme
    Column(
        Modifier
            .widthIn(min = 42.dp)
            // Side lanes in landscape are short: a slightly shorter cell lets five line styles plus 1-2-3 fit a phone.
            .heightIn(min = if (LocalLaneVertical.current) 46.dp else 52.dp)
            .clip(RoundedCornerShape(16.dp))
            .background(if (selected) cs.primaryContainer else Color.Transparent)
            .clickable(onClick = onClick)
            .semantics { role = Role.RadioButton; this.selected = selected; contentDescription = desc }
            .padding(horizontal = 2.dp, vertical = if (LocalLaneVertical.current) 1.dp else 3.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        art()
        Text(label, style = MaterialTheme.typography.labelSmall.copy(fontSize = LocalTrayLabelSize.current),
            color = if (selected) cs.onPrimaryContainer else cs.onSurfaceVariant, maxLines = 1)
    }
}

@Composable
private fun TrayToggle(label: String, on: Boolean, desc: String, onClick: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    Row(
        Modifier
            .heightIn(min = if (LocalLaneVertical.current) 44.dp else 48.dp)
            .padding(horizontal = 2.dp)
            .clip(RoundedCornerShape(24.dp))
            .background(if (on) cs.primary else cs.surfaceVariant)
            // Off, the fill can match the night pill, so an outline keeps it reading as a button in both themes.
            .then(if (on) Modifier else Modifier.border(1.dp, cs.outline, RoundedCornerShape(24.dp)))
            .clickable(onClick = onClick)
            .semantics { role = Role.Switch; selected = on; contentDescription = "$label: $desc" }
            .then(if (LocalLaneVertical.current) Modifier.widthIn(max = 72.dp) else Modifier)
            .padding(horizontal = if (LocalLaneVertical.current) 8.dp else 10.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (on) Icon(Icons.Rounded.Check, null, tint = cs.onPrimary, modifier = Modifier.size(16.dp).padding(end = 2.dp))
        Text(label, style = MaterialTheme.typography.labelLarge.copy(fontSize = LocalTrayLabelSize.current * 1.25f),
            color = if (on) cs.onPrimary else cs.onSurface, maxLines = 2,
            textAlign = androidx.compose.ui.text.style.TextAlign.Center)
    }
}

/** A tappable colour swatch with a 48 dp target. */
@Composable
fun ColourDot(hex: String, selected: Boolean, size: Dp = 48.dp, onClick: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    val c = Color(android.graphics.Color.parseColor(hex))
    Box(
        Modifier.size(size).clip(CircleShape).clickable(onClick = onClick)
            .semantics { role = Role.RadioButton; this.selected = selected; contentDescription = "Colour ${colourName(hex)}" },
        contentAlignment = Alignment.Center
    ) {
        Box(
            Modifier.size(30.dp).clip(CircleShape).background(c)
                .border(if (selected) 3.dp else 1.dp, if (selected) cs.primary else cs.outline, CircleShape)
        )
        if (selected) Icon(
            Icons.Rounded.Check, null, modifier = Modifier.size(16.dp),
            tint = if ((0.299f * c.red + 0.587f * c.green + 0.114f * c.blue) > 0.62f) Color(0xFF0F172A) else Color.White
        )
    }
}

fun colourName(hex: String): String = when (hex.uppercase()) {
    "#F97316" -> "orange"; "#FACC15" -> "yellow"; "#2563EB" -> "blue"; "#DC2626" -> "red"; "#FFFFFF" -> "white"
    "#7C3AED" -> "purple"; "#22D3EE" -> "cyan"; "#0F172A" -> "black"; else -> hex
}
