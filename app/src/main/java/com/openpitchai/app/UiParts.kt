package com.openpitchai.app

import androidx.compose.foundation.layout.width
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.openpitchai.app.ui.theme.LocalStudio

/** The coach's chosen player look, so every thumbnail matches the editor. */
val LocalIconStyle = staticCompositionLocalOf { PlayerIconStyle.TACTICAL_PAWN }

/** Title that is edited in place: tap, type, done. No separate edit mode. */
@Composable
fun InlineTitleField(
    value: String,
    placeholder: String,
    onChange: (String) -> Unit,
    description: String,
    modifier: Modifier = Modifier
) {
    val focus = LocalFocusManager.current
    val style = MaterialTheme.typography.titleMedium
    BasicTextField(
        value = value,
        onValueChange = { onChange(it.take(120)) },
        singleLine = true,
        textStyle = style.copy(color = MaterialTheme.colorScheme.onSurface),
        cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done, capitalization = KeyboardCapitalization.Sentences),
        keyboardActions = KeyboardActions(onDone = { focus.clearFocus() }),
        modifier = modifier.semantics { contentDescription = description },
        decorationBox = { inner ->
            Box(Modifier.height(48.dp), contentAlignment = Alignment.CenterStart) {
                if (value.isEmpty()) {
                    Text(placeholder, style = style, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                inner()
            }
        }
    )
}

/** Small static render of a graphic, as shown on recent/session cards. Keeps the pitch's true aspect. */
@Composable
fun PitchThumbnail(graphic: Graphic, height: Dp, modifier: Modifier = Modifier, corner: Dp = 6.dp) {
    val layout = PitchLayout.of(graphic)
    val aspect = ((layout.right - layout.left) + 2 * ViewTransform.MARGIN) / ((layout.bottom - layout.top) + 2 * ViewTransform.MARGIN)
    val density = LocalDensity.current
    val heightPx = with(density) { height.toPx() }
    val style = LocalIconStyle.current
    val night = LocalStudio.current.night
    val renderer = remember(heightPx, aspect, style) {
        PitchRenderer((heightPx * aspect / 360f).coerceAtLeast(0.35f)).also { it.showRulers = false; it.iconStyle = style }
    }
    Canvas(modifier.height(height).aspectRatio(aspect).clip(RoundedCornerShape(corner))) {
        drawIntoCanvas { renderer.drawStatic(it.nativeCanvas, graphic, size.width, size.height, night) }
    }
}

/** Fills a fixed box with a thumbnail fitted and centred on surround turf, so cards line up whatever the pitch shape. */
@Composable
fun ThumbBox(graphic: Graphic, modifier: Modifier) {
    val night = LocalStudio.current.night
    androidx.compose.foundation.layout.BoxWithConstraints(
        modifier.clip(RoundedCornerShape(10.dp)).background(androidx.compose.ui.graphics.Color(if (night) 0xFF14442A else 0xFF27794C)),
        contentAlignment = Alignment.Center
    ) {
        val layout = PitchLayout.of(graphic)
        val aspect = ((layout.right - layout.left) + 2 * ViewTransform.MARGIN) / ((layout.bottom - layout.top) + 2 * ViewTransform.MARGIN)
        val h = minOf(maxHeight, maxWidth / aspect)
        PitchThumbnail(graphic, h, corner = 0.dp)
    }
}

/** Compact icon + text meta, e.g. "12 min". */
@Composable
fun MetaText(text: String, modifier: Modifier = Modifier, leading: (@Composable () -> Unit)? = null) {
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        if (leading != null) { Box(Modifier.size(16.dp), contentAlignment = Alignment.Center) { leading() }; Box(Modifier.padding(start = 4.dp)) }
        Text(text, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
    }
}


/** True inside an option pill laid out as a vertical lane (landscape, beside the drawing rail). */
val LocalLaneVertical = androidx.compose.runtime.compositionLocalOf { false }

/** Scrollable row (portrait pills) or column (landscape side lane) of pill actions. */
@Composable
fun Lane(vertical: Boolean, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    androidx.compose.runtime.CompositionLocalProvider(LocalLaneVertical provides vertical) {
        if (vertical) androidx.compose.foundation.layout.Column(
            modifier.verticalScroll(androidx.compose.foundation.rememberScrollState()),
            horizontalAlignment = androidx.compose.ui.Alignment.CenterHorizontally,
            verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(2.dp)
        ) { content() }
        else androidx.compose.foundation.layout.Row(
            modifier.horizontalScroll(androidx.compose.foundation.rememberScrollState()),
            verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
            horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(2.dp)
        ) { content() }
    }
}

/** A thin separator that follows the lane direction. */
@Composable
fun LaneDivider() {
    val c = MaterialTheme.colorScheme.outlineVariant
    if (LocalLaneVertical.current) androidx.compose.material3.HorizontalDivider(Modifier.width(28.dp).padding(vertical = 4.dp), color = c)
    else androidx.compose.material3.VerticalDivider(Modifier.height(28.dp).padding(horizontal = 4.dp), color = c)
}

/** "1 player", "2 players". */
fun playersLabel(n: Int): String = if (n == 1) "1 player" else "$n players"
