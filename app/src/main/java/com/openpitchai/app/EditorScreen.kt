package com.openpitchai.app

import androidx.compose.material.icons.rounded.Close

import androidx.compose.material.icons.rounded.ScreenRotation

import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideInHorizontally
import androidx.compose.material.icons.rounded.Fullscreen
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.boundsInParent
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.Notes
import androidx.compose.material.icons.automirrored.rounded.PlaylistAdd
import androidx.compose.material.icons.automirrored.rounded.Redo
import androidx.compose.material.icons.automirrored.rounded.Undo
import androidx.compose.material.icons.rounded.AutoFixHigh
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Forum
import androidx.compose.material.icons.rounded.Key
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.material.icons.automirrored.rounded.HelpOutline
import androidx.compose.ui.res.stringResource
import androidx.compose.material.icons.rounded.DarkMode
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.IosShare
import androidx.compose.material.icons.rounded.LightMode
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.SportsSoccer
import androidx.compose.material.icons.rounded.SwapHoriz
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.VerticalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.openpitchai.app.ui.theme.LocalStudio
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

private data class LabelEdit(val worldX: Float, val worldY: Float, val editId: String?, val initial: String)

/**
 * The editor: the pitch takes the screen between a slim top bar + quick-context bar and a
 * two-row thumb dock (portrait), or between split thumb rails (landscape). Edits autosave
 * (debounced) through [onExerciseChange]; nothing here asks for confirmation; undo covers all.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun EditorScreen(
    exercise: Exercise,
    night: Boolean,
    iconStyle: PlayerIconStyle,
    workspace: WorkspacePrefs,
    inSession: Boolean,
    onWorkspaceChange: (WorkspacePrefs) -> Unit,
    onNightChange: (Boolean) -> Unit,
    onIconStyleChange: (PlayerIconStyle) -> Unit,
    onExerciseChange: (Exercise) -> Unit,
    onStartSession: ((Exercise) -> Unit)?,
    onBack: () -> Unit,
    /** Saves a Co-Coach suggestion as a new exercise that links back to this one (parentExerciseId). */
    onSaveProgression: (Exercise) -> Unit = {},
    onOpenExercise: (Exercise) -> Unit = {},
    /** A SESSION reply: save it and open it. */
    onOpenSession: (Session) -> Unit = {},
    /** True for a "Try it" sample: a strip says changes are not saved and offers Keep a copy. */
    sandbox: Boolean = false,
    onKeepSample: () -> Unit = {},
    /** Opens the guide (the three-dot menu item "How to use"). */
    onHelp: (() -> Unit)? = null
) {
    val context = LocalContext.current
    val view = LocalView.current
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }
    val ctrl = remember(exercise.id) {
        EditorController(exercise.graphic, night, if (exercise.graphic.isEmpty) Tool.PlacePlayer(Team.HOME) else Tool.Select)
    }
    val mem = remember(exercise.id) { DockMemory() }
    var meta by remember(exercise.id) { mutableStateOf(exercise) }
    val savedState = remember(exercise.id) { arrayOf<Any?>(exercise.graphic, exercise) }

    fun snapshot() = meta.copy(title = meta.title?.ifBlank { null }, graphic = ctrl.graphic)
    fun flush() {
        if (savedState[0] != ctrl.graphic || savedState[1] != meta) {
            savedState[0] = ctrl.graphic; savedState[1] = meta
            onExerciseChange(snapshot())
        }
    }

    LaunchedEffect(ctrl) {
        snapshotFlow { ctrl.graphic to meta }.collectLatest { delay(300); flush() }
    }
    DisposableEffect(ctrl) { onDispose { flush() } }
    val imeOpen = rememberUpdatedState(WindowInsets.isImeVisible)
    val co = remember(exercise.id) { CoCoachUiState() }
    // Fresh empty pitches take the orientation that shows them largest, re-checked as the view or chrome changes.
    LaunchedEffect(ctrl) {
        ctrl.autoOrient = exercise.graphic.isEmpty && !OrientationChoices.has(AppPrefs(context), exercise.id)
        snapshotFlow { Triple(ctrl.viewW, ctrl.viewH, ctrl.fitInsets) }.collect {
            // The keyboard shrinks the view while the coach types a prompt; that is not a reason to turn the pitch.
            if (imeOpen.value || co.typing) return@collect
            val before = ctrl.graphic
            ctrl.autoOrientNow()
            // An automatic flip is not an edit: move the save baseline with it, so opening a new exercise and leaving
            // without touching it still adds nothing to the library.
            if (ctrl.graphic !== before && savedState[0] == before) savedState[0] = ctrl.graphic
        }
    }
    LaunchedEffect(ctrl) {
        // Once something is drawn, or the coach picks Horizontal / Vertical, the orientation is theirs.
        snapshotFlow { ctrl.graphic.isEmpty to ctrl.autoOrient }.collect { (empty, auto) ->
            if (!auto && empty && ctrl.orientationChosen) OrientationChoices.add(AppPrefs(context), exercise.id)
            if (!empty) ctrl.autoOrient = false
        }
    }
    LaunchedEffect(night) { ctrl.night = night }
    LaunchedEffect(iconStyle) { ctrl.iconStyle = iconStyle }
    LaunchedEffect(workspace.itemSize) { ctrl.itemScale = workspace.itemSize.scale }

    // ---- Co-Coach ----
    // A "Try it" sample runs without Co-Coach: its chats are filed by exercise id, and a sample must leave no trace.
    val hub = if (sandbox) null else LocalAgentHub.current
    var showChat by remember { mutableStateOf(false) }
    var showConnect by remember { mutableStateOf(false) }
    val aiBar = hub != null && workspace.isDockedAiBar

    BackHandler {
        when {
            ctrl.ghostDiff != null -> { ctrl.rejectDiff(); hub?.resolve(exercise.id, "Rejected") }
            ctrl.selection.isNotEmpty() -> ctrl.clearSelection()
            else -> { flush(); onBack() }
        }
    }

    var labelEdit by remember { mutableStateOf<LabelEdit?>(null) }
    var playerEdit by remember { mutableStateOf<String?>(null) }
    var showPitch by remember { mutableStateOf(false) }
    var showDetails by remember { mutableStateOf(false) }
    val shownHints = ShownHints.tools

    fun toast(message: String, undo: Boolean = true) {
        scope.launch {
            snackbar.currentSnackbarData?.dismiss()
            val result = snackbar.showSnackbar(message, actionLabel = if (undo) "Undo" else null, duration = SnackbarDuration.Short)
            if (result == SnackbarResult.ActionPerformed) ctrl.undo()
        }
    }

    /** "N items are off the pitch: Fit them / Undo" after a preset switch that kept real sizes. */
    fun offPitchNotice(n: Int) {
        scope.launch {
            snackbar.currentSnackbarData?.dismiss()
            val v = TwoActionVisuals(if (n == 1) "1 item is off the pitch" else "$n items are off the pitch", "Fit them", "Undo")
            val r = snackbar.showSnackbar(v)
            when {
                r == SnackbarResult.ActionPerformed -> ctrl.fitIntoPitch()
                v.secondaryChosen -> ctrl.undo()
            }
        }
    }

    fun pick(tool: Tool) {
        ctrl.tool = tool
        mem.note(tool)
        ctrl.clearSelection()
    }

    fun sendPrompt(text: String) {
        val h = hub ?: return
        if (co.busy || text.isBlank() || ctrl.ghostDiff != null) return
        co.busy = true; co.progress = 0; co.bubble = null; co.draft = ""
        co.job = scope.launch {
            val out = h.ask(
                text, scope = exercise.id, exercise = snapshot(), session = null,
                unit = ctrl.graphic.displayUnit, horizontal = ctrl.graphic.isHorizontalPitch,
                onProgress = { co.progress = it }
            )
            co.busy = false; co.progress = 0
            val proposal = out.proposal
            when {
                proposal != null && (out.kind == ReplyKind.EXERCISE || out.kind == ReplyKind.PATCH) -> {
                    ctrl.showDiff(proposal, out)
                    if (!ctrl.ghostDiff!!.changed) { ctrl.rejectDiff(); h.resolve(exercise.id, "Nothing to change"); co.bubble = out.copy(message = out.message + " (Nothing on the pitch needed to change.)") }
                    else { showChat = false; view.studioHaptic(Haptic.CONFIRM) }
                }
                else -> co.bubble = out
            }
        }
    }
    fun acceptDiff() {
        val d = ctrl.acceptDiff() ?: return
        meta = fillEmptyDetails(meta, d.proposal)
        hub?.resolve(exercise.id, "Accepted")
        view.studioHaptic(Haptic.CONFIRM)
        toast("Applied: ${d.summary()}")
    }
    fun saveProgression() {
        val d = ctrl.rejectDiff() ?: return
        flush()
        val base = snapshot()
        val ex = d.proposal.copy(
            id = newId("ex"), parentExerciseId = base.id,
            title = d.proposal.title?.takeIf { it.isNotBlank() && it != base.title } ?: "${base.displayTitle} – progression",
            durationMinutes = d.proposal.durationMinutes ?: base.durationMinutes,
            graphic = d.graphic
        )
        onSaveProgression(ex)
        hub?.resolve(exercise.id, "Saved as progression")
        view.studioHaptic(Haptic.CONFIRM)
        scope.launch {
            snackbar.currentSnackbarData?.dismiss()
            val r = snackbar.showSnackbar("Saved “${ex.displayTitle}”", actionLabel = "Open", duration = SnackbarDuration.Short)
            if (r == SnackbarResult.ActionPerformed) { flush(); onOpenExercise(ex) }
        }
    }
    fun rejectDiff() {
        ctrl.rejectDiff() ?: return
        hub?.resolve(exercise.id, "Rejected")
        toast("Suggestion discarded", undo = false)
    }

    val onClear = {
        if (!ctrl.graphic.isEmpty) { ctrl.clearPitch(); view.studioHaptic(Haptic.HEAVY); toast("Pitch cleared") }
    }
    val onDeleteSelection = {
        val n = ctrl.selection.size
        if (n > 0) {
            ctrl.deleteSelection(); view.studioHaptic(Haptic.CONFIRM)
            toast(if (n == 1) "Deleted" else "Deleted $n items")
        }
    }
    val actions = EditorActions(
        onBack = { flush(); onBack() },
        onClear = onClear,
        onPitch = { showPitch = true },
        onDetails = { showDetails = true },
        onTidy = { val r = ctrl.tidy(); view.studioHaptic(if (r.changed) Haptic.CONFIRM else Haptic.TICK); toast(r.summary(), undo = r.changed) },
        onShareImage = { flush(); StorageAndExport.shareExercisePng(context, snapshot()) },
        onShareFile = { flush(); StorageAndExport.shareExerciseFile(context, snapshot()) },
        onStartSession = onStartSession?.let { cb -> { flush(); cb(snapshot()) } },
        onToggleNight = { onNightChange(!night) },
        onToggleIcons = {
            onIconStyleChange(if (iconStyle == PlayerIconStyle.TACTICAL_PAWN) PlayerIconStyle.GEOMETRIC_BADGE else PlayerIconStyle.TACTICAL_PAWN)
        },
        onToggleLeftHanded = { onWorkspaceChange(workspace.copy(isLeftHanded = !workspace.isLeftHanded)) },
        onToggleFloating = { onWorkspaceChange(workspace.copy(isFloatingTools = !workspace.isFloatingTools)) },
        night = night, iconStyle = iconStyle, leftHanded = workspace.isLeftHanded, floating = workspace.isFloatingTools,
        onCoCoach = if (hub != null) ({ showChat = true }) else null,
        onConnect = if (hub != null) ({ showConnect = true }) else null,
        onToggleAiBar = if (hub != null) ({ onWorkspaceChange(workspace.copy(isDockedAiBar = !workspace.isDockedAiBar)) }) else null,
        aiBar = aiBar,
        onHelp = onHelp?.let { cb -> { flush(); cb() } }
    )

    // Hint-only pills (Move, Eraser) appear briefly instead of sitting over the pitch: the first time the tool is
    // picked in this editor, and for Move again after a tap on empty grass.
    var transientHint by remember { mutableStateOf<Tool?>(null) }
    var hintTick by remember { mutableIntStateOf(0) }
    LaunchedEffect(hintTick) { if (transientHint != null) { delay(3500); transientHint = null } }
    LaunchedEffect(ctrl.emptyTaps) {
        if (ctrl.emptyTaps > 0 && ctrl.tool == Tool.Select) { transientHint = Tool.Select; hintTick++ }
    }
    LaunchedEffect(ctrl.tool) {
        if (transientHint != ctrl.tool) transientHint = null
        if ((ctrl.tool == Tool.Select || ctrl.tool == Tool.Eraser) && shownHints.add(ctrl.tool)) { transientHint = ctrl.tool; hintTick++ }
    }

    val overlays: @Composable (Modifier, Boolean) -> Unit = { mod, vertical ->
        val overlay = when {
            ctrl.dragging -> 0
            ctrl.selection.isNotEmpty() -> 1
            ctrl.tool.hasTray() -> 2
            transientHint != null && transientHint == ctrl.tool -> 2
            ctrl.tool == Tool.Select && ctrl.multiSelect -> 2   // keep the switch reachable while it is on
            else -> 0
        }
        AnimatedContent(
            targetState = overlay to ctrl.tool.slot(),
            transitionSpec = {
                if (vertical) (fadeIn(tween(160)) + slideInHorizontally(tween(180)) { it / 3 }) togetherWith
                    (fadeOut(tween(110)) + slideOutHorizontally(tween(110)) { it / 3 })
                else (fadeIn(tween(160)) + slideInVertically(tween(180)) { it / 3 }) togetherWith
                    (fadeOut(tween(110)) + slideOutVertically(tween(110)) { it / 3 })
            },
            contentAlignment = if (vertical) Alignment.Center else Alignment.BottomCenter,
            modifier = mod,
            label = "overlay"
        ) { (kind, _) ->
            when (kind) {
                1 -> SelectionBar(
                    ctrl = ctrl,
                    onDelete = onDeleteSelection,
                    onEditLabel = { id -> ctrl.graphic.labels.firstOrNull { it.id == id }?.let { labelEdit = LabelEdit(it.x, it.y, id, it.text) } },
                    onEditPlayer = { playerEdit = it },
                    vertical = vertical
                )
                2 -> ToolTray(ctrl, mem, ::pick, vertical = vertical)
                else -> Spacer(Modifier.height(1.dp))
            }
        }
    }
    var turnDismissed by remember(exercise.id) { mutableStateOf(exercise.id in AppPrefs(context).turnToFitDismissed) }
    val canvas: @Composable (Modifier) -> Unit = { mod ->
        Box(mod) {
            PitchCanvas(
                ctrl = ctrl,
                onRequestLabel = { x, y -> labelEdit = LabelEdit(x, y, null, "") },
                onDeleted = { n -> toast(if (n == 1) "Deleted" else "Deleted $n items") },
                modifier = Modifier.fillMaxSize()
            )
            val offer = !WindowInsets.isImeVisible && TurnToFit.shouldOffer(ctrl.graphic, ctrl.viewW, ctrl.viewH, ctrl.fitInsets, turnDismissed, ctrl.ghostDiff != null)
            if (offer) {
                val ins = ctrl.fitInsets
                val density = LocalDensity.current
                TurnToFitChip(
                    onTurn = { ctrl.turnToFit() },
                    onDismiss = {
                        turnDismissed = true
                        val p = AppPrefs(context); p.turnToFitDismissed = (p.turnToFitDismissed + exercise.id).distinct().takeLast(200)
                    },
                    modifier = Modifier.align(Alignment.TopEnd).padding(
                        top = with(density) { ins.top.toDp() } + 8.dp, end = with(density) { ins.right.toDp() } + 8.dp
                    )
                )
            }
        }
    }
    val title: @Composable (Boolean) -> Unit = { compact ->
        Column {
            EditorTopBar(ctrl, meta.title ?: "", { meta = meta.copy(title = it) }, actions, compact = compact)
            if (sandbox) SandboxStrip({ flush(); onKeepSample() })
        }
    }
    val railSlotsPlace = PLACE_RAIL
    val railSlotsDraw = DRAW_RAIL
    val railExtras: @Composable () -> Unit = {
        RailAction(Icons.Rounded.AutoFixHigh, "Tidy", enabled = !ctrl.graphic.isEmpty) { actions.onTidy() }
        RailAction(Icons.Rounded.DeleteOutline, "Trash", enabled = ctrl.selection.isNotEmpty(), danger = true) { onDeleteSelection() }
    }

    /** Where the Co-Coach lives: its bar (when docked), and the Ghost Diff controls whenever a suggestion is shown. */
    val aiStrip: @Composable (Modifier) -> Unit = { mod ->
        val d = ctrl.ghostDiff
        when {
            d != null -> GhostDiffBar(d, onReject = ::rejectDiff, onProgression = ::saveProgression, onAccept = ::acceptDiff, modifier = mod)
            aiBar -> CoCoachBar(hub!!, co, ::sendPrompt, onOpenChat = { showChat = true }, onConnect = { showConnect = true }, modifier = mod)
        }
    }
    val showStrip = ctrl.ghostDiff != null || aiBar
    val bubble: @Composable (Modifier) -> Unit = { mod ->
        val s = co.bubble?.session
        ReplyBubble(
            co.bubble, onOpenChat = { co.bubble = null; showChat = true }, onDismiss = { co.bubble = null },
            action = s?.let { "Open session" to { co.bubble = null; flush(); hub?.resolve(exercise.id, "Opened as session"); onOpenSession(it) } },
            modifier = mod
        )
    }

    FloatingSystemBars(floating = workspace.isFloatingTools, night = night)
    val density = LocalDensity.current
    val dp = density.density
    val overlayReserve = DesignTokens.Chrome.OVERLAY_RESERVE * dp
    // Option trays are hidden while a suggestion is shown, so the pitch may use their room.
    val diffing = ctrl.ghostDiff != null

    BoxWithConstraints(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        val landscape = maxWidth > maxHeight && maxWidth >= 560.dp
        val fullW = constraints.maxWidth.toFloat(); val fullH = constraints.maxHeight.toFloat()
        val sideInsets = WindowInsets.systemBars.union(WindowInsets.displayCutout)
        when {
            // ---- Docked, portrait: bars frame the pitch, nothing covers the grass but the option pills.
            !workspace.isFloatingTools && !landscape -> {
                LaunchedEffect(diffing) { ctrl.fitInsets = FitInsets(bottom = if (diffing) 0f else overlayReserve); ctrl.chromeInsets = FitInsets.NONE }
                val typing = WindowInsets.isImeVisible
                Column(Modifier.fillMaxSize().imePadding()) {
                    Surface(color = MaterialTheme.colorScheme.surface) {
                        Column(Modifier.statusBarsPadding()) {
                            title(false)
                            HorizontalDivider(color = LocalStudio.current.hairline)
                            ContextBar(ctrl, actions)
                        }
                    }
                    HorizontalDivider(color = LocalStudio.current.hairline)
                    Box(Modifier.weight(1f).fillMaxWidth().clipToBounds()) {
                        canvas(Modifier.fillMaxSize())
                        if (ctrl.ghostDiff == null) overlays(Modifier.align(Alignment.BottomCenter).padding(8.dp), false)
                        bubble(Modifier.align(Alignment.BottomCenter).padding(bottom = 8.dp))
                        EditorSnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter).padding(bottom = 76.dp))
                    }
                    if (showStrip) {
                        HorizontalDivider(color = LocalStudio.current.hairline)
                        Surface(color = MaterialTheme.colorScheme.surface) { aiStrip(Modifier) }
                    }
                    if (!typing) {
                        HorizontalDivider(color = LocalStudio.current.hairline)
                        Surface(color = MaterialTheme.colorScheme.surface) {
                            ToolDock(ctrl, mem, ::pick, Modifier.navigationBarsPadding())
                        }
                    }
                }
            }
            // ---- Docked, landscape: split thumb rails either side, top bar over the pitch column.
            !workspace.isFloatingTools -> {
                // Option pills open as a vertical lane beside the drawing rail; that strip is kept clear of the pitch.
                val lane = DesignTokens.Chrome.SIDE_LANE * dp
                LaunchedEffect(workspace.isLeftHanded, diffing) {
                    ctrl.fitInsets = if (diffing) FitInsets.NONE else if (workspace.isLeftHanded) FitInsets(left = lane) else FitInsets(right = lane)
                    ctrl.chromeInsets = FitInsets.NONE
                }
                val rail: @Composable (Boolean, WindowInsetsSides) -> Unit = { place, side ->
                    Surface(color = MaterialTheme.colorScheme.surface, modifier = Modifier.fillMaxHeight()) {
                        Box(Modifier.fillMaxHeight().windowInsetsPadding(sideInsets.only(side + WindowInsetsSides.Vertical)), contentAlignment = Alignment.Center) {
                            if (place) ToolRail(railSlotsPlace, ctrl, mem, ::pick) else ToolRail(railSlotsDraw, ctrl, mem, ::pick, extra = railExtras)
                        }
                    }
                }
                Row(Modifier.fillMaxSize()) {
                    rail(!workspace.isLeftHanded, WindowInsetsSides.Start)
                    VerticalDivider(color = LocalStudio.current.hairline)
                    Column(Modifier.weight(1f).fillMaxHeight()) {
                        Surface(color = MaterialTheme.colorScheme.surface) { Column(Modifier.statusBarsPadding()) { title(true) } }
                        HorizontalDivider(color = LocalStudio.current.hairline)
                        Box(Modifier.weight(1f).fillMaxWidth().clipToBounds().then(if (showStrip) Modifier else Modifier.windowInsetsPadding(WindowInsets.navigationBars.only(WindowInsetsSides.Bottom)))) {
                            canvas(Modifier.fillMaxSize())
                            if (ctrl.ghostDiff == null) overlays(Modifier.align(if (workspace.isLeftHanded) Alignment.CenterStart else Alignment.CenterEnd).padding(8.dp), true)
                            bubble(Modifier.align(Alignment.BottomCenter).padding(bottom = 8.dp).widthIn(max = 520.dp))
                            EditorSnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter).padding(bottom = 8.dp))
                        }
                        if (showStrip) {
                            HorizontalDivider(color = LocalStudio.current.hairline)
                            Surface(color = MaterialTheme.colorScheme.surface) {
                                Box(Modifier.imePadding().windowInsetsPadding(WindowInsets.navigationBars.only(WindowInsetsSides.Bottom))) { aiStrip(Modifier) }
                            }
                        }
                    }
                    VerticalDivider(color = LocalStudio.current.hairline)
                    rail(workspace.isLeftHanded, WindowInsetsSides.End)
                }
            }
            // ---- Floating, portrait: grass edge to edge; top controls and the dock are translucent pills.
            !landscape -> {
                var topEdge by remember { mutableFloatStateOf(0f) }
                var dockEdge by remember { mutableFloatStateOf(fullH) }
                LaunchedEffect(topEdge, dockEdge, fullH, diffing) {
                    ctrl.fitInsets = FitInsets(top = topEdge + 4f * dp, bottom = (fullH - dockEdge) + if (diffing) 0f else overlayReserve)
                    ctrl.chromeInsets = FitInsets(top = topEdge, bottom = fullH - dockEdge)
                }
                val typing = WindowInsets.isImeVisible
                Box(Modifier.fillMaxSize()) {
                    canvas(Modifier.fillMaxSize())
                    Column(
                        Modifier.align(Alignment.TopCenter).fillMaxWidth().statusBarsPadding().padding(horizontal = 8.dp).padding(top = 6.dp)
                            .onGloballyPositioned { topEdge = it.boundsInParent().bottom }
                    ) {
                        FloatingPill { title(false) }
                        Spacer(Modifier.height(6.dp))
                        FloatingPill { ContextBar(ctrl, actions) }
                    }
                    Column(
                        Modifier.align(Alignment.BottomCenter).fillMaxWidth().navigationBarsPadding().imePadding().padding(horizontal = 8.dp).padding(bottom = 6.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Box(contentAlignment = Alignment.BottomCenter) {
                            if (ctrl.ghostDiff == null) overlays(Modifier.padding(bottom = 8.dp), false)
                            bubble(Modifier.padding(bottom = 8.dp))
                            EditorSnackbarHost(snackbar, Modifier.padding(bottom = 68.dp))
                        }
                        // The bottom chrome (Co-Coach pill + dock) is measured as one block so the pitch fits above it.
                        Column(Modifier.onGloballyPositioned { if (!typing) dockEdge = it.boundsInRoot().top }) {
                            if (showStrip) {
                                FloatingPill(Modifier.fillMaxWidth()) { aiStrip(Modifier) }
                                if (!typing) Spacer(Modifier.height(6.dp))
                            }
                            if (!typing) FloatingPill { ToolDock(ctrl, mem, ::pick) }
                        }
                    }
                }
            }
            // ---- Floating, landscape: rails float at the screen edges, the top bar floats between them.
            else -> {
                var leftEdge by remember { mutableFloatStateOf(0f) }
                var rightEdge by remember { mutableFloatStateOf(fullW) }
                var topEdge by remember { mutableFloatStateOf(0f) }
                var stripEdge by remember { mutableFloatStateOf(fullH) }
                val navBottom = WindowInsets.navigationBars.getBottom(density).toFloat()
                val stripBottom = if (showStrip) (fullH - stripEdge) else navBottom
                LaunchedEffect(leftEdge, rightEdge, topEdge, fullW, stripBottom, workspace.isLeftHanded, diffing) {
                    val gap = 4f * dp
                    val lane = DesignTokens.Chrome.SIDE_LANE * dp
                    ctrl.chromeInsets = FitInsets(left = leftEdge + gap, top = topEdge + gap, right = fullW - rightEdge + gap, bottom = maxOf(stripBottom, navBottom))
                    ctrl.fitInsets = if (diffing) ctrl.chromeInsets else if (workspace.isLeftHanded) ctrl.chromeInsets.copy(left = ctrl.chromeInsets.left + lane)
                        else ctrl.chromeInsets.copy(right = ctrl.chromeInsets.right + lane)
                }
                val startPad = with(density) { leftEdge.toDp() } + 6.dp
                val endPad = with(density) { (fullW - rightEdge).toDp() } + 6.dp
                Box(Modifier.fillMaxSize()) {
                    canvas(Modifier.fillMaxSize())
                    val start = if (workspace.isLeftHanded) false else true
                    FloatingPill(
                        Modifier.align(Alignment.CenterStart).windowInsetsPadding(sideInsets.only(WindowInsetsSides.Start + WindowInsetsSides.Vertical))
                            .padding(6.dp).onGloballyPositioned { leftEdge = it.boundsInParent().right }
                    ) { if (start) ToolRail(railSlotsPlace, ctrl, mem, ::pick) else ToolRail(railSlotsDraw, ctrl, mem, ::pick, extra = railExtras) }
                    FloatingPill(
                        Modifier.align(Alignment.CenterEnd).windowInsetsPadding(sideInsets.only(WindowInsetsSides.End + WindowInsetsSides.Vertical))
                            .padding(6.dp).onGloballyPositioned { rightEdge = it.boundsInParent().left }
                    ) { if (start) ToolRail(railSlotsDraw, ctrl, mem, ::pick, extra = railExtras) else ToolRail(railSlotsPlace, ctrl, mem, ::pick) }
                    FloatingPill(
                        Modifier.align(Alignment.TopCenter).statusBarsPadding().padding(start = startPad, end = endPad, top = 6.dp)
                            .onGloballyPositioned { topEdge = it.boundsInParent().bottom }
                    ) { title(true) }
                    if (ctrl.ghostDiff == null) overlays(
                        Modifier.align(if (workspace.isLeftHanded) Alignment.CenterStart else Alignment.CenterEnd)
                            .padding(start = startPad, end = endPad, top = with(density) { topEdge.toDp() } + 6.dp, bottom = 6.dp),
                        true
                    )
                    if (showStrip) FloatingPill(
                        Modifier.align(Alignment.BottomCenter).navigationBarsPadding().imePadding()
                            .padding(start = startPad, end = endPad, bottom = 6.dp).widthIn(max = 640.dp)
                            .onGloballyPositioned { stripEdge = it.boundsInParent().top }
                    ) { aiStrip(Modifier) }
                    bubble(
                        Modifier.align(Alignment.BottomCenter).padding(start = startPad, end = endPad, bottom = with(density) { (fullH - stripEdge).toDp() } + 8.dp)
                            .widthIn(max = 520.dp)
                    )
                    EditorSnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(bottom = with(density) { if (showStrip) (fullH - stripEdge).toDp() else 0.dp } + 6.dp))
                }
            }
        }
    }

    labelEdit?.let { edit ->
        TextPromptDialog(
            title = if (edit.editId == null) "Add text" else "Edit text",
            initial = edit.initial,
            hint = "e.g. 20 x 30 yd, 2-touch max",
            onDismiss = { labelEdit = null },
            onConfirm = { text ->
                labelEdit = null
                if (text.isNotBlank()) {
                    if (edit.editId == null) ctrl.placeLabel(edit.worldX, edit.worldY, text.trim())
                    else ctrl.setLabelText(edit.editId, text.trim())
                }
            }
        )
    }
    playerEdit?.let { id ->
        val p = ctrl.graphic.players.firstOrNull { it.id == id }
        if (p == null) playerEdit = null else PlayerLabelDialog(
            initial = p.label,
            onDismiss = { playerEdit = null },
            onConfirm = { playerEdit = null; if (it.isNotBlank()) ctrl.setPlayerLabel(id, it) }
        )
    }
    if (showPitch) PitchSheet(
        ctrl, workspace.itemSize, onItemSize = { onWorkspaceChange(workspace.copy(itemSize = it)) },
        onOffPitch = { n -> showPitch = false; offPitchNotice(n) }, onDismiss = { showPitch = false }
    )
    if (hub != null && showChat) ChatSheet(
        hub, exercise.id, co, title = meta.displayTitle,
        onSend = ::sendPrompt, onConnect = { showConnect = true }, onDismiss = { showChat = false }
    )
    if (hub != null && showConnect) ConnectAgentSheet(hub, onDismiss = { showConnect = false })
    if (showDetails) ExerciseDetailsSheet(meta, ctrl.graphic, onChange = { meta = it }, onDismiss = { showDetails = false })
}

/** Exercises whose orientation the coach picked by hand (kept in app prefs), so reopening an empty one keeps that choice. */
object OrientationChoices {
    fun has(prefs: AppPrefs, id: String) = id in prefs.orientationChosen
    fun add(prefs: AppPrefs, id: String) { if (id !in prefs.orientationChosen) prefs.orientationChosen = (prefs.orientationChosen + id).takeLast(200) }
}

/** Hint pills shown once per app run (not every time an exercise opens); after that only on an empty-grass tap. */
private object ShownHints { val tools = mutableSetOf<Tool>() }

class EditorActions(
    val onBack: () -> Unit,
    val onClear: () -> Unit,
    val onPitch: () -> Unit,
    val onDetails: () -> Unit,
    val onTidy: () -> Unit,
    val onShareImage: () -> Unit,
    val onShareFile: () -> Unit,
    val onStartSession: (() -> Unit)?,
    val onToggleNight: () -> Unit,
    val onToggleIcons: () -> Unit,
    val onToggleLeftHanded: () -> Unit,
    val onToggleFloating: () -> Unit,
    val night: Boolean,
    val iconStyle: PlayerIconStyle,
    val leftHanded: Boolean,
    val floating: Boolean,
    /** Co-Coach (null where no agent hub exists). */
    val onCoCoach: (() -> Unit)? = null,
    val onConnect: (() -> Unit)? = null,
    val onToggleAiBar: (() -> Unit)? = null,
    val aiBar: Boolean = true,
    /** Opens the guide at the Drawing topic. */
    val onHelp: (() -> Unit)? = null
)

@Composable
private fun EditorTopBar(ctrl: EditorController, title: String, onTitle: (String) -> Unit, a: EditorActions, compact: Boolean) {
    var menu by remember { mutableStateOf(false) }
    Row(
        Modifier.height(56.dp).fillMaxWidth().padding(horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        IconButton(onClick = a.onBack) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back") }
        InlineTitleField(
            value = title, placeholder = "Untitled exercise", onChange = onTitle,
            description = "Exercise title, tap to rename",
            modifier = Modifier.weight(1f).padding(horizontal = 4.dp)
        )
        if (compact) {
            PitchChip(ctrl, a.onPitch)
            UnitToggle(ctrl, Modifier.padding(horizontal = 6.dp))
            ClearButton(ctrl, a.onClear)
        }
        // On-demand Co-Coach: with the bar hidden, the sparkle opens the chat.
        if (a.onCoCoach != null && !a.aiBar) IconButton(onClick = a.onCoCoach) { Icon(Icons.Rounded.AutoAwesome, contentDescription = "Co-Coach", tint = MaterialTheme.colorScheme.primary) }
        IconButton(onClick = { ctrl.undo() }, enabled = ctrl.canUndo && ctrl.ghostDiff == null) { Icon(Icons.AutoMirrored.Rounded.Undo, contentDescription = "Undo") }
        IconButton(onClick = { ctrl.redo() }, enabled = ctrl.canRedo && ctrl.ghostDiff == null) { Icon(Icons.AutoMirrored.Rounded.Redo, contentDescription = "Redo") }
        Box {
            IconButton(onClick = { menu = true }) { Icon(Icons.Rounded.MoreVert, contentDescription = "More options") }
            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }, shape = RoundedCornerShape(16.dp)) {
                MenuItem(Icons.AutoMirrored.Rounded.Notes, "Exercise details") { menu = false; a.onDetails() }
                a.onStartSession?.let { cb -> MenuItem(Icons.AutoMirrored.Rounded.PlaylistAdd, "Add to new session") { menu = false; cb() } }
                MenuItem(Icons.Rounded.AutoFixHigh, "Tidy layout") { menu = false; a.onTidy() }
                a.onCoCoach?.let { cb -> MenuItem(Icons.Rounded.Forum, "Co-Coach chat") { menu = false; cb() } }
                a.onConnect?.let { cb -> MenuItem(Icons.Rounded.Key, "Connect agent") { menu = false; cb() } }
                HorizontalDivider(Modifier.padding(vertical = 4.dp), color = LocalStudio.current.hairline)
                MenuItem(Icons.Rounded.Image, "Share image") { menu = false; a.onShareImage() }
                MenuItem(Icons.Rounded.IosShare, "Share .openpitchai file") { menu = false; a.onShareFile() }
                HorizontalDivider(Modifier.padding(vertical = 4.dp), color = LocalStudio.current.hairline)
                MenuItem(Icons.Rounded.SportsSoccer, if (a.iconStyle == PlayerIconStyle.TACTICAL_PAWN) "Show players as badges" else "Show players as pawns") { menu = false; a.onToggleIcons() }
                MenuItem(if (a.night) Icons.Rounded.LightMode else Icons.Rounded.DarkMode, if (a.night) "Daylight Studio" else "Night Studio") { menu = false; a.onToggleNight() }
                ToggleMenuItem(Icons.Rounded.Fullscreen, "Floating tools", a.floating) { menu = false; a.onToggleFloating() }
                a.onToggleAiBar?.let { cb -> ToggleMenuItem(Icons.Rounded.AutoAwesome, "Co-Coach bar", a.aiBar) { menu = false; cb() } }
                if (compact) MenuItem(Icons.Rounded.SwapHoriz, if (a.leftHanded) "Right-handed rails" else "Left-handed rails") { menu = false; a.onToggleLeftHanded() }
                a.onHelp?.let { cb ->
                    HorizontalDivider(Modifier.padding(vertical = 4.dp), color = LocalStudio.current.hairline)
                    MenuItem(Icons.AutoMirrored.Rounded.HelpOutline, stringResource(R.string.editor_menu_help)) { menu = false; cb() }
                }
            }
        }
    }
}

@Composable
private fun ToggleMenuItem(icon: androidx.compose.ui.graphics.vector.ImageVector, text: String, on: Boolean, onClick: () -> Unit) {
    DropdownMenuItem(
        text = { Text(text, style = MaterialTheme.typography.bodyLarge) },
        leadingIcon = { Icon(icon, null, tint = MaterialTheme.colorScheme.onSurfaceVariant) },
        trailingIcon = { androidx.compose.material3.Switch(checked = on, onCheckedChange = null, modifier = Modifier.semantics { contentDescription = text }) },
        onClick = onClick,
        modifier = Modifier.heightIn(min = 48.dp)
    )
}

/** Translucent rounded pill used by floating mode (16 dp corners, soft elevation, hairline). */
@Composable
fun FloatingPill(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(DesignTokens.Chrome.FLOATING_PILL_RADIUS.dp),
        color = MaterialTheme.colorScheme.surface.copy(alpha = DesignTokens.Chrome.FLOATING_PILL_ALPHA),
        shadowElevation = DesignTokens.Chrome.FLOATING_PILL_ELEVATION.dp,
        border = BorderStroke(1.dp, LocalStudio.current.hairline),
        content = content
    )
}

/** In floating mode the grass runs under the system bars, so their icons go light; restored when leaving. */
@Composable
private fun FloatingSystemBars(floating: Boolean, night: Boolean) {
    val view = LocalView.current
    DisposableEffect(floating, night) {
        val window = (view.context as? android.app.Activity)?.window
        val c = window?.let { androidx.core.view.WindowCompat.getInsetsController(it, view) }
        c?.isAppearanceLightStatusBars = !floating && !night
        c?.isAppearanceLightNavigationBars = !floating && !night
        onDispose {
            c?.isAppearanceLightStatusBars = !night
            c?.isAppearanceLightNavigationBars = !night
        }
    }
}

@Composable
private fun MenuItem(icon: androidx.compose.ui.graphics.vector.ImageVector, text: String, onClick: () -> Unit) {
    DropdownMenuItem(
        text = { Text(text, style = MaterialTheme.typography.bodyLarge) },
        leadingIcon = { Icon(icon, null, tint = MaterialTheme.colorScheme.onSurfaceVariant) },
        onClick = onClick,
        modifier = Modifier.heightIn(min = 48.dp)
    )
}

/** Quick-context bar: pitch selector, units, a live count, and one-tap Clear Pitch. */
@Composable
private fun ContextBar(ctrl: EditorController, a: EditorActions) {
    BoxWithConstraints(Modifier.fillMaxWidth()) {
    val narrow = maxWidth < 400.dp
    Row(
        Modifier.fillMaxWidth().height(52.dp).padding(start = 8.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        PitchChip(ctrl, a.onPitch, showThumb = !narrow)
        UnitToggle(ctrl, Modifier.padding(start = 8.dp))
        CountStrip(ctrl, Modifier.weight(1f).padding(horizontal = 6.dp))
        ClearButton(ctrl, a.onClear)
    }
    }
}

/** Live counts ("14 players, 8 cones, 6 balls") as tiny item glyphs, so they fit at 360 dp. */
@Composable
private fun CountStrip(ctrl: EditorController, modifier: Modifier) {
    val g = ctrl.graphic
    val cs = MaterialTheme.colorScheme
    val cones = g.equipment.count { it.type == EquipmentType.CONE || it.type == EquipmentType.DISC_MARKER }
    val balls = g.equipment.count { GraphicOps.isBall(it) }
    val items = listOfNotNull(
        g.players.size.takeIf { it > 0 }?.let { Triple(Tool.PlacePlayer(Team.HOME) as Tool, it, "players") },
        cones.takeIf { it > 0 }?.let { Triple(Tool.PlaceEquipment(EquipmentType.CONE) as Tool, it, "cones") },
        balls.takeIf { it > 0 }?.let { Triple(Tool.PlaceEquipment(EquipmentType.BALL) as Tool, it, "balls") }
    )
    val desc = items.joinToString(", ") { "${it.second} ${if (it.second == 1) it.third.dropLast(1) else it.third}" }.ifEmpty { "Empty pitch" }
    BoxWithConstraints(modifier.semantics(mergeDescendants = true) { contentDescription = desc }) {
    // Each count needs ~44 dp; on narrow phones show only what fits (players first).
    val fit = (maxWidth / 44.dp).toInt().coerceAtLeast(0)
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        items.take(fit).forEach { (tool, n, _) ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                ToolArt(tool, g, Modifier.size(18.dp), ctrl.iconStyle, ink = cs.onSurface)
                Text("$n", style = MaterialTheme.typography.labelLarge, color = cs.onSurfaceVariant, maxLines = 1, modifier = Modifier.padding(start = 3.dp))
            }
        }
    }
    }
}

@Composable
private fun PitchChip(ctrl: EditorController, onClick: () -> Unit, showThumb: Boolean = true) {
    val cs = MaterialTheme.colorScheme
    Row(
        Modifier
            .height(40.dp)
            .clip(RoundedCornerShape(20.dp))
            .background(cs.surfaceVariant)
            .clickable(onClick = onClick)
            .semantics { role = Role.Button; contentDescription = "Pitch: ${ctrl.graphic.pitch.label}. Change pitch, rotate, overlays and kits" }
            .padding(start = 8.dp, end = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (showThumb) PitchThumbnail(Graphic.blank(ctrl.graphic.pitch, ctrl.graphic.isHorizontalPitch), 24.dp)
        Text(
            PRESET_SHORT.getValue(ctrl.graphic.pitch), style = MaterialTheme.typography.labelLarge, color = cs.onSurface,
            maxLines = 1, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(start = if (showThumb) 8.dp else 6.dp).widthIn(max = 116.dp)
        )
        Icon(Icons.Rounded.ExpandMore, null, tint = cs.onSurfaceVariant, modifier = Modifier.size(20.dp))
    }
}

/** yd | m segmented toggle; 48 dp tall touch area. */
@Composable
fun UnitToggle(ctrl: EditorController, modifier: Modifier = Modifier) {
    val cs = MaterialTheme.colorScheme
    Row(
        modifier.height(40.dp).clip(RoundedCornerShape(20.dp)).border(1.dp, cs.outlineVariant, RoundedCornerShape(20.dp)).padding(3.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        listOf(MeasurementUnit.YARDS, MeasurementUnit.METERS).forEach { u ->
            val on = ctrl.graphic.displayUnit == u
            Box(
                Modifier.fillMaxHeight().width(38.dp).clip(RoundedCornerShape(17.dp))
                    .background(if (on) cs.secondary else androidx.compose.ui.graphics.Color.Transparent)
                    .clickable { if (!on) ctrl.setUnit(u) }
                    .semantics { role = Role.RadioButton; selected = on; contentDescription = if (u == MeasurementUnit.YARDS) "Yards" else "Metres" },
                contentAlignment = Alignment.Center
            ) {
                Text(u.short, style = MaterialTheme.typography.labelLarge, color = if (on) cs.onSecondary else cs.onSurfaceVariant)
            }
        }
    }
}

@Composable
private fun ClearButton(ctrl: EditorController, onClear: () -> Unit) {
    val studio = LocalStudio.current
    val enabled = !ctrl.graphic.isEmpty
    val tint = if (enabled) studio.danger else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.38f)
    Row(
        Modifier
            .height(48.dp)
            .clip(RoundedCornerShape(24.dp))
            .clickable(enabled = enabled, onClick = onClear)
            .semantics { role = Role.Button; contentDescription = "Clear pitch" }
            .padding(horizontal = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(Icons.Rounded.DeleteSweep, null, tint = tint, modifier = Modifier.size(20.dp))
        Text("Clear", style = MaterialTheme.typography.labelLarge, color = tint, modifier = Modifier.padding(start = 4.dp))
    }
}

@Composable
private fun RailAction(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, enabled: Boolean, danger: Boolean = false, onClick: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    val tint = when { !enabled -> cs.onSurfaceVariant.copy(alpha = 0.38f); danger -> LocalStudio.current.danger; else -> cs.onSurface }
    Row(
        Modifier.width(104.dp).height(44.dp).clip(RoundedCornerShape(14.dp)).clickable(enabled = enabled, onClick = onClick)
            .semantics { role = Role.Button; contentDescription = label },
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center
    ) {
        Icon(icon, null, tint = tint, modifier = Modifier.size(20.dp))
        Text(label, style = MaterialTheme.typography.labelLarge, color = tint, modifier = Modifier.padding(start = 6.dp))
    }
}

val PRESET_SHORT = mapOf(
    PitchPreset.FULL_11V11 to "11v11", PitchPreset.HALF_PITCH to "Half pitch", PitchPreset.BUILD_UP_THIRD to "Build-up third",
    PitchPreset.SET_PIECE_BOX to "Set-piece box", PitchPreset.NINE_V_NINE to "9v9", PitchPreset.SEVEN_V_SEVEN to "7v7",
    PitchPreset.PENALTY_BOX to "Penalty box", PitchPreset.BLANK_GRASS to "Blank grass"
)

@Composable
fun TextPromptDialog(
    title: String,
    initial: String,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit,
    hint: String = "",
    confirmLabel: String = "Save",
    maxLength: Int = 200
) {
    var text by remember { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            OutlinedTextField(
                value = text, onValueChange = { text = it.take(maxLength) }, singleLine = true,
                placeholder = if (hint.isEmpty()) null else ({ Text(hint) }),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { onConfirm(text) }),
                shape = RoundedCornerShape(14.dp)
            )
        },
        confirmButton = { TextButton(onClick = { onConfirm(text) }) { Text(confirmLabel) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}

/** Number or role for a player, with one-tap common roles. */
@Composable
private fun PlayerLabelDialog(initial: String, onDismiss: () -> Unit, onConfirm: (String) -> Unit) {
    var text by remember { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Player number or role") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(
                    value = text, onValueChange = { text = it.take(12) }, singleLine = true,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { onConfirm(text) }),
                    shape = RoundedCornerShape(14.dp)
                )
                androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf("GK", "CB", "FB", "DM", "CM", "AM", "W", "ST").forEach { role ->
                        Surface(
                            shape = RoundedCornerShape(18.dp), color = MaterialTheme.colorScheme.surfaceVariant,
                            modifier = Modifier.heightIn(min = 40.dp).clip(RoundedCornerShape(18.dp)).clickable { onConfirm(role) }
                        ) {
                            Box(Modifier.padding(horizontal = 14.dp, vertical = 10.dp)) { Text(role, style = MaterialTheme.typography.labelLarge) }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = { onConfirm(text) }) { Text("Save") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}


/** A snackbar with two text actions; [secondaryChosen] tells the caller which one dismissed it. */
class TwoActionVisuals(
    override val message: String,
    override val actionLabel: String,
    val secondaryLabel: String
) : androidx.compose.material3.SnackbarVisuals {
    override val withDismissAction = false
    override val duration = SnackbarDuration.Long
    var secondaryChosen = false
}

@Composable
fun EditorSnackbarHost(state: SnackbarHostState, modifier: Modifier = Modifier) {
    androidx.compose.material3.SnackbarHost(state, modifier) { data ->
        val v = data.visuals
        if (v is TwoActionVisuals) {
            androidx.compose.material3.Snackbar(
                modifier = Modifier.padding(horizontal = 12.dp),
                action = {
                    Row {
                        androidx.compose.material3.TextButton(onClick = { v.secondaryChosen = true; data.dismiss() }) { Text(v.secondaryLabel) }
                        androidx.compose.material3.TextButton(onClick = { data.performAction() }) { Text(v.actionLabel) }
                    }
                }
            ) { Text(v.message) }
        } else androidx.compose.material3.Snackbar(data, modifier = Modifier.padding(horizontal = 12.dp))
    }
}

/** Small chip offered when the drawn pitch would show clearly bigger turned the other way (see [TurnToFit]). */
@Composable
fun TurnToFitChip(onTurn: () -> Unit, onDismiss: () -> Unit, modifier: Modifier = Modifier) {
    val cs = MaterialTheme.colorScheme
    Surface(shape = RoundedCornerShape(20.dp), color = cs.surface.copy(alpha = 0.94f), shadowElevation = 4.dp, modifier = modifier) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Row(
                Modifier.clickable(onClickLabel = "Turn the pitch to fit the screen", onClick = onTurn).heightIn(min = 40.dp)
                    .padding(start = 12.dp, end = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(Icons.Rounded.ScreenRotation, null, Modifier.size(16.dp), tint = cs.primary)
                Text("Turn to fit", style = MaterialTheme.typography.labelLarge, color = cs.primary, modifier = Modifier.padding(start = 6.dp))
            }
            IconButton(onClick = onDismiss, modifier = Modifier.size(40.dp)) {
                Icon(Icons.Rounded.Close, contentDescription = "Hide Turn to fit for this exercise", Modifier.size(16.dp), tint = cs.onSurfaceVariant)
            }
        }
    }
}
