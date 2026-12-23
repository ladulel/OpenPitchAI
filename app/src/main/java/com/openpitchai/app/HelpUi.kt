package com.openpitchai.app

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.openpitchai.app.ui.theme.LocalStudio
import kotlinx.coroutines.launch

/** A guide picture: real pitch art for the topic, framed on the drill. Decorative, so TalkBack skips it. */
@Composable
fun HelpIllustration(key: String, modifier: Modifier = Modifier) {
    val graphic = remember(key) { HelpArt.graphic(key) }
    val night = LocalStudio.current.night
    val style = LocalIconStyle.current
    androidx.compose.foundation.layout.BoxWithConstraints(
        modifier.clip(RoundedCornerShape(10.dp)).background(androidx.compose.ui.graphics.Color(if (night) 0xFF14442A else 0xFF27794C)).clearAndSetSemantics { }
    ) {
        // Items are sized for the picture, not the phone: a small card thumbnail gets small pawns, a large picture bigger ones.
        val w = constraints.maxWidth
        val renderer = remember(style, w) { PitchRenderer((w / 440f).coerceAtLeast(0.4f)).also { it.showRulers = false; it.iconStyle = style } }
        androidx.compose.foundation.Canvas(Modifier.fillMaxSize()) {
            if (size.width <= 0f || size.height <= 0f) return@Canvas
            drawIntoCanvas { renderer.draw(it.nativeCanvas, graphic, PitchLayout.of(graphic), HelpArt.camera(graphic, size.width, size.height), night, null) }
        }
    }
}

/** The "How to use" guide: a searchable list of topics, and each topic's page with its optional "Try it". */
@Composable
fun HelpScreen(
    content: HelpContent,
    initialTopic: String?,
    onBack: () -> Unit,
    onTry: (sampleId: String) -> Unit,
    onShowWelcome: () -> Unit
) {
    var open by remember(initialTopic) { mutableStateOf(content.topic(initialTopic)?.id) }
    var query by remember { mutableStateOf("") }
    // A guide opened at a topic (from the editor, or back from a sample) leaves in one step; browsing from the list steps back to the list first.
    var browsed by remember(initialTopic) { mutableStateOf(initialTopic == null) }
    val topic = content.topic(open)
    val back = { if (topic != null && browsed) open = null else onBack() }
    BackHandler { back() }
    val insets = WindowInsets.safeDrawing.asPaddingValues()
    val dir = LocalLayoutDirection.current
    Column(
        Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)
            .padding(start = insets.calculateStartPadding(dir), end = insets.calculateEndPadding(dir), top = insets.calculateTopPadding())
    ) {
        Row(Modifier.fillMaxWidth().heightIn(min = 64.dp).padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = { back() }) {
                Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = stringResource(R.string.help_back_cd))
            }
            Text(
                topic?.title ?: stringResource(R.string.help_title), style = MaterialTheme.typography.titleLarge,
                maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f).semantics { heading() }
            )
        }
        if (topic == null) TopicList(content, query, { query = it }, { open = it.id; browsed = true }, onShowWelcome, insets.calculateBottomPadding())
        else TopicPage(topic, onTry, insets.calculateBottomPadding())
    }
}

@Composable
private fun TopicList(
    content: HelpContent, query: String, onQuery: (String) -> Unit, onOpen: (HelpTopic) -> Unit,
    onShowWelcome: () -> Unit, bottomInset: androidx.compose.ui.unit.Dp
) {
    val shown = Help.search(content.topics, query)
    LazyColumn(
        Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(10.dp),
        contentPadding = androidx.compose.foundation.layout.PaddingValues(start = 20.dp, end = 20.dp, top = 4.dp, bottom = bottomInset + 24.dp)
    ) {
        item {
            OutlinedTextField(
                value = query, onValueChange = onQuery, singleLine = true, shape = RoundedCornerShape(16.dp),
                placeholder = { Text(stringResource(R.string.help_search_hint)) },
                leadingIcon = { Icon(Icons.Rounded.Search, null) },
                trailingIcon = if (query.isNotEmpty()) ({
                    IconButton(onClick = { onQuery("") }) { Icon(Icons.Rounded.Close, contentDescription = stringResource(R.string.help_search_clear_cd)) }
                }) else null,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp)
            )
        }
        if (shown.isEmpty()) item {
            Text(
                stringResource(R.string.help_no_results, query.trim()), style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 12.dp)
            )
        }
        items(shown, key = { it.id }) { t -> TopicCard(t) { onOpen(t) } }
        item {
            TextButton(onClick = onShowWelcome, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.help_show_welcome)) }
        }
    }
}

@Composable
private fun TopicCard(t: HelpTopic, onClick: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    val desc = stringResource(R.string.help_topic_cd, t.title, t.summary)
    Surface(
        shape = RoundedCornerShape(DesignTokens.Chrome.CARD_RADIUS.dp), color = cs.surface,
        border = androidx.compose.foundation.BorderStroke(1.dp, LocalStudio.current.hairline),
        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(DesignTokens.Chrome.CARD_RADIUS.dp)).clickable(onClick = onClick)
            .semantics(mergeDescendants = true) { role = Role.Button; contentDescription = desc }
    ) {
        Row(Modifier.heightIn(min = 76.dp).padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
            HelpIllustration(t.illustration, Modifier.size(width = 84.dp, height = 60.dp))
            Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                Text(t.title, style = MaterialTheme.typography.titleSmall, color = cs.onSurface)
                Text(t.summary, style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant, modifier = Modifier.padding(top = 2.dp))
            }
            Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, null, tint = cs.onSurfaceVariant)
        }
    }
}

@Composable
private fun TopicPage(t: HelpTopic, onTry: (String) -> Unit, bottomInset: androidx.compose.ui.unit.Dp) {
    val cs = MaterialTheme.colorScheme
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(start = 20.dp, end = 20.dp, bottom = bottomInset + 28.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        HelpIllustration(t.illustration, Modifier.fillMaxWidth().height(180.dp))
        Text(t.summary, style = MaterialTheme.typography.bodyLarge, color = cs.onSurfaceVariant, modifier = Modifier.padding(top = 8.dp))
        t.trySample?.let { sample ->
            Column(Modifier.padding(top = 6.dp, bottom = 4.dp)) {
                Button(onClick = { onTry(sample) }, modifier = Modifier.heightIn(min = 48.dp)) {
                    Icon(Icons.Rounded.PlayArrow, null, Modifier.size(20.dp)); Spacer(Modifier.width(8.dp)); Text(stringResource(R.string.help_try_it))
                }
                Text(stringResource(R.string.help_try_it_note), style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant, modifier = Modifier.padding(top = 6.dp))
            }
        }
        t.items.forEach { item ->
            Text(item.heading, style = MaterialTheme.typography.titleSmall, color = cs.onSurface, modifier = Modifier.padding(top = 14.dp).semantics { heading() })
            Text(item.text, style = MaterialTheme.typography.bodyMedium, color = cs.onSurface)
        }
    }
}

/** Three swipeable cards for a first launch. Skip and Done both finish; the caller remembers that they were seen. */
@Composable
fun WelcomeScreen(content: HelpContent, onDone: () -> Unit) {
    val cards = content.welcome
    val pager = rememberPagerState(pageCount = { cards.size })
    val scope = rememberCoroutineScope()
    val cs = MaterialTheme.colorScheme
    val last = pager.currentPage == cards.lastIndex
    val insets = WindowInsets.safeDrawing.asPaddingValues()
    val dir = LocalLayoutDirection.current
    BackHandler { onDone() }
    Column(
        Modifier.fillMaxSize().background(cs.background).padding(
            start = insets.calculateStartPadding(dir), end = insets.calculateEndPadding(dir),
            top = insets.calculateTopPadding(), bottom = insets.calculateBottomPadding()
        )
    ) {
        HorizontalPager(pager, Modifier.weight(1f).fillMaxWidth()) { i ->
            val c = cards[i]
            Column(
                Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 24.dp, vertical = 24.dp),
                verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally
            ) {
                HelpIllustration(c.illustration, Modifier.fillMaxWidth().height(240.dp))
                Text(
                    c.title, style = MaterialTheme.typography.headlineMedium, color = cs.onBackground, textAlign = TextAlign.Center,
                    modifier = Modifier.padding(top = 28.dp).semantics { heading() }
                )
                Text(
                    c.body, style = MaterialTheme.typography.bodyLarge, color = cs.onSurfaceVariant, textAlign = TextAlign.Center,
                    modifier = Modifier.padding(top = 12.dp)
                )
            }
        }
        Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                if (!last) TextButton(onClick = onDone, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.welcome_skip)) }
            }
            val pageDesc = stringResource(R.string.welcome_page_cd, pager.currentPage + 1, cards.size)
            Row(Modifier.semantics(mergeDescendants = true) { contentDescription = pageDesc }, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                repeat(cards.size) { i ->
                    Box(Modifier.size(if (i == pager.currentPage) 10.dp else 8.dp).clip(CircleShape).background(if (i == pager.currentPage) cs.primary else cs.outlineVariant))
                }
            }
            Box(Modifier.weight(1f), contentAlignment = Alignment.CenterEnd) {
                Button(
                    onClick = { if (last) onDone() else scope.launch { pager.animateScrollToPage(pager.currentPage + 1) } },
                    modifier = Modifier.heightIn(min = 48.dp)
                ) { Text(stringResource(if (last) R.string.welcome_done else R.string.welcome_next)) }
            }
        }
    }
}

/** Shown above a "Try it" sample in the editor: what it is, and the one way to keep it. */
@Composable
fun SandboxStrip(onKeep: () -> Unit, modifier: Modifier = Modifier) {
    val cs = MaterialTheme.colorScheme
    Row(
        modifier.fillMaxWidth().background(cs.secondaryContainer).padding(start = 16.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            stringResource(R.string.sandbox_label), style = MaterialTheme.typography.labelLarge, color = cs.onSecondaryContainer,
            modifier = Modifier.weight(1f).padding(vertical = 6.dp)
        )
        TextButton(onClick = onKeep, modifier = Modifier.heightIn(min = 48.dp)) {
            Text(stringResource(R.string.sandbox_keep), color = cs.primary, style = MaterialTheme.typography.labelLarge)
        }
    }
}
