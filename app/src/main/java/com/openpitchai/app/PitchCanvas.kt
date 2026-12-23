package com.openpitchai.app

import android.os.Build
import android.view.HapticFeedbackConstants
import android.view.View
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.filled.FitScreen
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

/** Maps the canvas' haptic intents onto platform constants (falls back gracefully on older devices). */
fun View.studioHaptic(kind: Haptic) {
    val c = when (kind) {
        Haptic.TICK -> if (Build.VERSION.SDK_INT >= 34) HapticFeedbackConstants.SEGMENT_FREQUENT_TICK else HapticFeedbackConstants.CLOCK_TICK
        Haptic.CONFIRM -> if (Build.VERSION.SDK_INT >= 30) HapticFeedbackConstants.CONFIRM else HapticFeedbackConstants.VIRTUAL_KEY
        Haptic.HEAVY -> if (Build.VERSION.SDK_INT >= 30) HapticFeedbackConstants.REJECT else HapticFeedbackConstants.LONG_PRESS
    }
    performHapticFeedback(c)
}

/** The interactive pitch: draws via [PitchRenderer], handles every gesture via [pitchGestures], hosts the on-canvas overlays. */
@Composable
fun PitchCanvas(
    ctrl: EditorController,
    onRequestLabel: (worldX: Float, worldY: Float) -> Unit,
    onDeleted: (count: Int) -> Unit,
    modifier: Modifier = Modifier,
    trashBottomPadding: androidx.compose.ui.unit.Dp = 16.dp
) {
    val density = LocalDensity.current.density
    val renderer = remember(density) { PitchRenderer(density) }
    val focus = remember { FocusRequester() }
    val view = LocalView.current
    val hooks = remember(ctrl) {
        GestureHooks(
            onRequestLabel = onRequestLabel,
            haptic = { view.studioHaptic(it) },
            onTouch = { runCatching { focus.requestFocus() } },
            onDeleted = onDeleted
        )
    }
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }

    val origin = remember { floatArrayOf(0f, 0f) }
    Box(
        modifier = modifier
            .onGloballyPositioned { val p = it.positionInRoot(); origin[0] = p.x; origin[1] = p.y }
            .focusRequester(focus)
            .focusable()
            .onKeyEvent { ev ->
                if (ev.type != KeyEventType.KeyDown) return@onKeyEvent false
                when {
                    ev.key == Key.Delete || ev.key == Key.Backspace -> {
                        if (ctrl.selection.isEmpty()) false else { val n = ctrl.selection.size; ctrl.deleteSelection(); onDeleted(n); true }
                    }
                    ev.key == Key.Escape -> { ctrl.clearSelection(); true }
                    ev.isCtrlPressed && ev.key == Key.Z && !ev.isShiftPressed -> { ctrl.undo(); true }
                    ev.isCtrlPressed && (ev.key == Key.Y || (ev.key == Key.Z && ev.isShiftPressed)) -> { ctrl.redo(); true }
                    ev.isCtrlPressed && ev.key == Key.D -> { ctrl.duplicateSelection(); true }
                    else -> false
                }
            }
    ) {
        Canvas(
            modifier = Modifier
                .fillMaxSize()
                .semantics {
                    contentDescription = "Pitch, ${ctrl.graphic.pitch.label}, ${playersLabel(ctrl.graphic.players.size)}, " +
                        "${ctrl.graphic.equipment.size} equipment items, ${ctrl.graphic.lines.size} lines"
                }
                .onSizeChanged { ctrl.setViewport(it.width.toFloat(), it.height.toFloat(), density) }
                // While a Co-Coach suggestion is previewed the pitch is read-only: accept, save or reject it first.
                .then(if (ctrl.ghostDiff == null) Modifier.pitchGestures(ctrl, hooks) else Modifier)
        ) {
            if (ctrl.viewW <= 0f) return@Canvas
            renderer.iconStyle = ctrl.iconStyle
            renderer.itemScale = ctrl.itemScale
            // The scale bar stays inside the fitted area, which already excludes chrome and the option-pill reserve.
            renderer.chromeInsets = ctrl.fitInsets
            drawIntoCanvas { c ->
                renderer.draw(c.nativeCanvas, ctrl.ghostDiff?.graphic ?: ctrl.graphic, ctrl.layout(), ctrl.transform(), ctrl.night, ctrl)
            }
        }

        ctrl.radial?.let { RadialMenuView(ctrl, it) { view.studioHaptic(Haptic.TICK) } }

        TrashPill(
            visible = ctrl.dragging && ctrl.tool != Tool.Eraser && ctrl.selection.isNotEmpty(),
            danger = ctrl.overDelete,
            ctrl = ctrl,
            origin = origin,
            modifier = Modifier.align(Alignment.BottomCenter)
                .padding(bottom = trashBottomPadding + with(LocalDensity.current) { ctrl.chromeInsets.bottom.toDp() })
        )

        AnimatedVisibility(
            visible = ctrl.zoom > 1.02f,
            enter = fadeIn(tween(150)) + scaleIn(initialScale = 0.9f),
            exit = fadeOut(tween(120)),
            modifier = Modifier.align(Alignment.TopEnd).padding(10.dp).padding(
                top = with(LocalDensity.current) { ctrl.chromeInsets.top.toDp() },
                end = with(LocalDensity.current) { ctrl.chromeInsets.right.toDp() }
            )
        ) {
            Surface(
                shape = RoundedCornerShape(20.dp),
                color = Color(0xE60F172A),
                modifier = Modifier
                    .clip(RoundedCornerShape(20.dp))
                    .clickable(onClickLabel = "Fit pitch to screen") { ctrl.resetCamera() }
            ) {
                Row(Modifier.height(40.dp).padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Default.FitScreen, contentDescription = null, tint = Color.White, modifier = Modifier.size(18.dp))
                    Text(
                        "${"%.1f".format(ctrl.zoom)}×  Fit", color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(start = 6.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun TrashPill(visible: Boolean, danger: Boolean, ctrl: EditorController, origin: FloatArray, modifier: Modifier) {
    val grow by animateFloatAsState(if (danger) 1.12f else 1f, spring(dampingRatio = 0.5f, stiffness = 700f), label = "trash")
    AnimatedVisibility(
        visible = visible,
        enter = slideInVertically(tween(160)) { it } + fadeIn(tween(160)),
        exit = slideOutVertically(tween(120)) { it } + fadeOut(tween(120)),
        modifier = modifier
    ) {
        DisposableEffect(Unit) {
            onDispose { ctrl.trashLeft = 0f; ctrl.trashRight = 0f; ctrl.trashTop = 0f; ctrl.trashBottom = 0f }
        }
        Surface(
            modifier = Modifier
                .scale(grow)
                .onGloballyPositioned {
                    // Canvas-local bounds (root bounds minus the canvas origin), with generous slop below for thumbs.
                    val b = it.boundsInRoot()
                    val ox = origin[0]; val oy = origin[1]
                    val slop = 12f * ctrl.density
                    ctrl.trashLeft = b.left - ox - slop; ctrl.trashRight = b.right - ox + slop
                    ctrl.trashTop = b.top - oy - slop; ctrl.trashBottom = b.bottom - oy + slop * 3
                },
            shape = RoundedCornerShape(28.dp),
            color = if (danger) Color(0xFFDC2626) else Color(0xF00F172A),
            border = BorderStroke(1.dp, Color(0x33FFFFFF)),
            shadowElevation = 8.dp
        ) {
            Row(Modifier.height(52.dp).padding(horizontal = 20.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Outlined.Delete, contentDescription = null, tint = Color.White)
                Text(
                    if (danger) "Release to delete" else "Drag here to delete",
                    color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.padding(start = 8.dp)
                )
            }
        }
    }
}

private data class RadialItem(val label: String, val tool: Tool)

private val RADIAL_ITEMS = listOf(
    RadialItem("Home", Tool.PlacePlayer(Team.HOME)),
    RadialItem("Away", Tool.PlacePlayer(Team.AWAY)),
    RadialItem("Cone", Tool.PlaceEquipment(EquipmentType.CONE)),
    RadialItem("Ball", Tool.PlaceEquipment(EquipmentType.BALL))
)

/** Long-press on empty grass: a thumb-reach arc of the four most common drops, right above the finger. */
@Composable
private fun RadialMenuView(ctrl: EditorController, menu: RadialMenu, onPick: () -> Unit) {
    val d = LocalDensity.current.density
    val radius = 76f * d
    val half = 30f * d
    val cx = menu.screenX.coerceIn(radius + half, (ctrl.viewW - radius - half).coerceAtLeast(radius + half))
    val cy = menu.screenY.coerceIn(radius + half + 10f * d, (ctrl.viewH - half).coerceAtLeast(radius + half))
    val angles = listOf(-72.0, -24.0, 24.0, 72.0)
    var shown by remember(menu) { mutableStateOf(false) }
    LaunchedEffect(menu) { shown = true }
    val t by animateFloatAsState(if (shown) 1f else 0f, spring(dampingRatio = 0.62f, stiffness = 520f), label = "radial")
    // Drop marker where the item will land.
    Box(
        Modifier
            .offset { IntOffset((menu.screenX - 7f * d).roundToInt(), (menu.screenY - 7f * d).roundToInt()) }
            .size(14.dp)
            .clip(CircleShape)
            .scale(t)
            .then(Modifier)
    ) { Surface(color = Color.White, shape = CircleShape, border = BorderStroke(2.dp, Color(0xFF0284C7)), modifier = Modifier.fillMaxSize()) {} }
    RADIAL_ITEMS.forEachIndexed { i, item ->
        val a = Math.toRadians(angles[i])
        val x = cx + (sin(a) * radius * t).toFloat()
        val y = cy - (cos(a) * radius * t).toFloat()
        Surface(
            modifier = Modifier
                .offset { IntOffset((x - half).roundToInt(), (y - half).roundToInt()) }
                .size(60.dp)
                .scale(0.6f + 0.4f * t)
                .clip(CircleShape)
                .clickable {
                    ctrl.placeAt(item.tool, menu.worldX, menu.worldY)
                    ctrl.radial = null
                    onPick()
                }
                .semantics { contentDescription = "Place ${item.label} here" },
            shape = CircleShape,
            color = MaterialTheme.colorScheme.surface,
            shadowElevation = 6.dp,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                ToolArt(item.tool, ctrl.graphic, Modifier.size(28.dp), ctrl.iconStyle)
                Text(item.label, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurface)
            }
        }
    }
}
