package com.openpitchai.app

import android.graphics.Paint
import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalDensity
import kotlin.math.min

/** Display name of each tool, used for labels and accessibility. */
/** Short UI name; the schema's "Transition" style is what coaches call a counter run. */
fun LineStyle.short(): String = if (this == LineStyle.TRANSITION_COUNTER) "Counter" else label

fun Tool.label(): String = when (this) {
    Tool.Select -> "Move"
    Tool.Eraser -> "Eraser"
    is Tool.PlacePlayer -> when (team) { Team.HOME -> "Home"; Team.AWAY -> "Away"; Team.NEUTRAL -> "Neutral"; Team.GOALKEEPER -> "GK" }
    is Tool.PlaceEquipment -> type.label
    is Tool.DrawLine -> if (plain) (if (style == LineStyle.DASHED_RUN) "Dashed line" else "Line") else style.short()
    is Tool.DrawZone -> if (shape == ZoneShape.RECTANGLE) "Zone" else "Ellipse"
    Tool.AddLabel -> "Text"
}

fun Tool.hint(): String = when (this) {
    Tool.Select -> "Tap to select · drag to move · drag on grass to box-select"
    Tool.Eraser -> "Swipe across items, lift to erase"
    is Tool.PlacePlayer -> "Tap to place · drag for a precise drop"
    is Tool.PlaceEquipment -> if (type == EquipmentType.CONE) "Tap for a cone · drag out a box for four" else "Tap to place · drag for a precise drop"
    is Tool.DrawLine -> if (plain) "Drag a straight line, no arrowhead · it snaps level, upright and at 45 degrees · bend it with the middle dot"
        else "Drag from start to finish · bend it with the middle dot"
    is Tool.DrawZone -> "Drag out a box"
    Tool.AddLabel -> "Tap the grass to add text"
}

/**
 * The tool's real on-pitch artwork in miniature (same [ItemArt] code as the board), so the dock
 * shows exactly what a tap will drop. Glyph tools (Move, Eraser, Text, Zone) are drawn here too.
 */
@Composable
fun ToolArt(tool: Tool, graphic: Graphic?, modifier: Modifier, style: PlayerIconStyle = PlayerIconStyle.TACTICAL_PAWN, ink: Color = Color(0xFF0F172A), colorHex: String? = null) {
    val density = LocalDensity.current.density
    val inkArgb = ink.toArgb()
    val glyph = remember(density) {
        Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND }
    }
    Canvas(modifier) {
        val box = min(size.width, size.height)
        val cx = size.width / 2f; val cy = size.height / 2f
        drawIntoCanvas { cc ->
            val c = cc.nativeCanvas
            fun artFor(naturalDp: Float): Pair<ItemArt, Sizing> {
                val f = box / (naturalDp * density)
                val dpS = density * f
                val layout = PitchLayout.of(Graphic.blank(PitchPreset.BLANK_GRASS))
                val tr = ViewTransform(0.0001f, 500f, 500f, 1f, 1f, 1f)
                return ItemArt(dpS) to Sizing(tr, dpS, layout.upy)
            }
            when (tool) {
                is Tool.PlacePlayer -> {
                    val (art, s) = artFor(if (style == PlayerIconStyle.TACTICAL_PAWN) 44f else 38f)
                    val hex = when (tool.team) {
                        Team.HOME -> graphic?.homeKit?.primaryColorHex ?: Palette.HOME
                        Team.AWAY -> graphic?.awayKit?.primaryColorHex ?: Palette.AWAY
                        Team.NEUTRAL -> graphic?.neutralKit?.primaryColorHex ?: Palette.NEUTRAL
                        Team.GOALKEEPER -> graphic?.homeKit?.gkColorHex ?: Palette.GOALKEEPER
                    }
                    val sec = when (tool.team) {
                        Team.HOME -> graphic?.homeKit?.secondaryColorHex
                        Team.AWAY -> graphic?.awayKit?.secondaryColorHex
                        Team.NEUTRAL -> graphic?.neutralKit?.secondaryColorHex
                        Team.GOALKEEPER -> null
                    }
                    val primary = art.colorOf(hex, android.graphics.Color.BLUE)
                    val label = if (tool.team == Team.GOALKEEPER) "1" else ""
                    art.player(c, Player(id = "t", x = 0f, y = 0f, team = tool.team, label = label), cx, cy + box * 0.04f, s.playerR(1f), primary, art.secondaryFor(primary, sec), style)
                }
                is Tool.PlaceEquipment -> {
                    val natural = when (tool.type) {
                        EquipmentType.BALL -> 24f; EquipmentType.CONE -> 30f; EquipmentType.DISC_MARKER -> 24f
                        EquipmentType.GOAL_FULL -> 46f; EquipmentType.GOAL_MINI -> 27f; EquipmentType.MANNEQUIN -> 32f
                        EquipmentType.COACH -> 32f; EquipmentType.POLE -> 22f; EquipmentType.HURDLE -> 36f
                        EquipmentType.AGILITY_LADDER -> 76f; EquipmentType.REBOUNDER -> 40f
                    }
                    val (art, s) = artFor(natural)
                    val rot = if (tool.type == EquipmentType.AGILITY_LADDER) 90f else 0f
                    // White goal frames vanish on a white dock: draw them in the ink colour instead, like white lines.
                    val isGoal = tool.type == EquipmentType.GOAL_FULL || tool.type == EquipmentType.GOAL_MINI
                    val hex = if (isGoal && (colorHex == null || colorHex.equals("#FFFFFF", true))) String.format("#%08X", inkArgb) else colorHex
                    art.equipment(c, Equipment(id = "t", type = tool.type, x = 0f, y = 0f, colorHex = hex, rotation = rot), cx, cy + if (isGoal) box * 0.06f else 0f, s)
                }
                is Tool.DrawLine -> {
                    val (art, s) = artFor(30f)
                    // Map a diagonal world line onto the icon box.
                    val tr = ViewTransform(box / 100f, 50f, 50f, size.width, size.height, 1f)
                    val l = Line(id = "t", style = tool.style, startX = 12f, startY = 82f, endX = 88f, endY = 18f,
                        hasArrow = !tool.plain,
                        strokeWidth = (if (tool.plain) DesignTokens.Lines.PLAIN_STROKE else DesignTokens.Lines.defaultStroke(tool.style)) * 1.1f,
                        colorHex = colorHex)
                    art.line(c, l, tr, s, art.colorOf(colorHex ?: Palette.lineDefault(tool.style, tool.plain), android.graphics.Color.WHITE).let {
                        if (it == android.graphics.Color.WHITE) inkArgb else it
                    }, null)
                }
                is Tool.DrawZone -> {
                    glyph.style = Paint.Style.FILL; glyph.color = (inkArgb and 0x00FFFFFF) or 0x26000000
                    val r = box * 0.36f
                    if (tool.shape == ZoneShape.RECTANGLE) c.drawRect(cx - r, cy - r * 0.8f, cx + r, cy + r * 0.8f, glyph)
                    else c.drawOval(cx - r, cy - r * 0.8f, cx + r, cy + r * 0.8f, glyph)
                    glyph.style = Paint.Style.STROKE; glyph.color = inkArgb; glyph.strokeWidth = 1.8f * density
                    glyph.pathEffect = android.graphics.DashPathEffect(floatArrayOf(4f * density, 3f * density), 0f)
                    if (tool.shape == ZoneShape.RECTANGLE) c.drawRect(cx - r, cy - r * 0.8f, cx + r, cy + r * 0.8f, glyph)
                    else c.drawOval(cx - r, cy - r * 0.8f, cx + r, cy + r * 0.8f, glyph)
                    glyph.pathEffect = null
                }
                Tool.Eraser -> {
                    // A tilted two-tone eraser block with a sweep line.
                    c.save(); c.rotate(-35f, cx, cy)
                    val w = box * 0.62f; val h = box * 0.32f
                    glyph.style = Paint.Style.FILL
                    glyph.color = 0xFFF87171.toInt()
                    c.drawRoundRect(cx - w / 2f, cy - h / 2f, cx, cy + h / 2f, 3f * density, 3f * density, glyph)
                    glyph.color = inkArgb
                    c.drawRoundRect(cx - 1f * density, cy - h / 2f, cx + w / 2f, cy + h / 2f, 3f * density, 3f * density, glyph)
                    c.restore()
                    glyph.style = Paint.Style.STROKE; glyph.strokeWidth = 1.8f * density; glyph.color = inkArgb
                    c.drawLine(cx - box * 0.34f, cy + box * 0.36f, cx + box * 0.1f, cy + box * 0.36f, glyph)
                }
                Tool.Select, Tool.AddLabel -> Unit   // drawn with Material icons by the caller
            }
        }
    }
}
