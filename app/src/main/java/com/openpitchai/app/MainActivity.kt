package com.openpitchai.app

import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.MaterialTheme
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.background
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.unit.dp
import androidx.compose.runtime.collectAsState
import com.openpitchai.app.sync.DevicesScreen
import com.openpitchai.app.sync.JoinRequestBanner
import com.openpitchai.app.sync.JoinScreen
import com.openpitchai.app.sync.OpenRequest
import com.openpitchai.app.sync.rememberTicker
import com.openpitchai.app.sync.SyncHub
import com.openpitchai.app.sync.TeamItemView
import com.openpitchai.app.sync.TeamItemViewer
import com.openpitchai.app.sync.TeamLibraryTab
import com.openpitchai.app.sync.TeamScreen
import com.openpitchai.app.sync.TeamsHomeScreen
import com.openpitchai.app.sync.rememberSyncSnapshot
import com.openpitchai.app.sync.toLocalRecord
import com.openpitchai.app.ui.theme.OpenPitchAITheme
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    private val sync by lazy { SyncHub.get(this) }
    /** A team or device link opened from outside the app (App Link, QR scanned by the system camera). */
    private val joinLinks = MutableStateFlow<String?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val store = sync.store
        val prefs = AppPrefs(this)
        if (prefs.firstUseAt == 0L) prefs.firstUseAt = System.currentTimeMillis()  // starts the "no note in the first days" clock
        GeminiNanoProvider.appContext = applicationContext
        val hub = AgentHub(KeyVault(this), ChatStore(this), prefs) {
            store.recent(60).mapNotNull { it.session }.filter { !it.debriefNotes.isNullOrBlank() }.take(5)
                .map { (it.title ?: it.date ?: "Session") to it.debriefNotes!! }
        }
        val link = intent?.data?.takeIf(::isJoinLink)
        if (savedInstanceState == null && link != null) joinLinks.value = link.toString()
        val incoming = if (savedInstanceState == null && link == null) intent?.data?.let { readIncoming(it) } else null
        setContent {
            androidx.compose.runtime.CompositionLocalProvider(LocalAgentHub provides hub) { OpenPitchApp(store, prefs, incoming, sync, joinLinks) }
        }
    }

    override fun onNewIntent(intent: android.content.Intent) {
        super.onNewIntent(intent)
        intent.data?.takeIf(::isJoinLink)?.let { joinLinks.value = it.toString() }
    }

    override fun onStart() { super.onStart(); sync.resume() }
    override fun onResume() { super.onResume(); SupportNote.onResume() }
    override fun dispatchTouchEvent(ev: android.view.MotionEvent): Boolean { sync.touch(); return super.dispatchTouchEvent(ev) }
    override fun onStop() { sync.pause(); super.onStop() }

    private fun isJoinLink(uri: Uri) = (uri.scheme == "https" || uri.scheme == "http") && uri.path?.trimEnd('/')?.endsWith("/join") == true

    private fun readIncoming(uri: Uri): Incoming = try {
        val text = contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }
        if (text == null) Incoming.Failed("Could not open that file.")
        else {
            val file = Codec.sanitize(Codec.decode(text))
            when {
                file.exercise != null -> Incoming.OneExercise(file.exercise)
                file.session != null -> Incoming.OneSession(file.session)
                else -> Incoming.OnePack(file.pack!!.exercises)
            }
        }
    } catch (e: Exception) {
        Incoming.Failed("Not a valid OpenPitchAI file: ${e.message}")
    }
}

/** A file opened from outside the app (share sheet, file manager, chat attachment). */
private sealed interface Incoming {
    data class OneExercise(val exercise: Exercise) : Incoming
    data class OneSession(val session: Session) : Incoming
    data class OnePack(val exercises: List<Exercise>) : Incoming
    data class Failed(val message: String) : Incoming
}

private enum class Screen { START, SESSION, EDITOR, ABOUT, TEAMS, TEAM, JOIN, DEVICES, VIEW, GUIDE, WELCOME }

@Composable
private fun OpenPitchApp(store: LibraryStore, prefs: AppPrefs, incoming: Incoming?, sync: SyncHub, joinLinks: MutableStateFlow<String?>) {
    val context = androidx.compose.ui.platform.LocalContext.current
    var night by remember { mutableStateOf(prefs.night) }
    var iconStyle by remember { mutableStateOf(prefs.iconStyle) }
    var workspace by remember { mutableStateOf(prefs.workspace) }
    var savedTopics by remember { mutableStateOf(prefs.savedTopics) }
    var savedAgeGroups by remember { mutableStateOf(prefs.savedAgeGroups) }
    // First launch only: three welcome cards, when nothing is in the library yet and no link or file was opened.
    // An install that already has items is marked as having seen them, without showing anything.
    var screen by remember {
        val firstRun = incoming == null && joinLinks.value == null
        val decision = if (firstRun) WelcomeGate.decide(prefs.welcomeSeen, store.recent(1).size) else WelcomeGate.Decision.ALREADY_SEEN
        if (decision == WelcomeGate.Decision.MARK_SEEN_SILENTLY) prefs.welcomeSeen = true
        mutableStateOf(if (decision == WelcomeGate.Decision.SHOW) Screen.WELCOME else Screen.START)
    }
    val helpContent = remember { Help.load(context) }
    var guideTopic by remember { mutableStateOf<String?>(null) }
    var guideBack by remember { mutableStateOf(Screen.START) }
    var welcomeBack by remember { mutableStateOf(Screen.START) }
    // A "Try it" sample open in the editor. It lives in memory only; see Sandbox.
    var sandbox by remember { mutableStateOf<Sandbox?>(null) }
    var session by remember { mutableStateOf<Session?>(null) }
    var editing by remember { mutableStateOf<Exercise?>(null) }
    var editingInSession by remember { mutableStateOf(false) }
    var recent by remember { mutableStateOf(store.recent()) }
    val snackbar = remember { SnackbarHostState() }
    var update by remember { mutableStateOf<UpdateResult?>(null) }
    // Opt-in daily update check (off by default). A plain GET of version.json; nothing about the phone is sent.
    LaunchedEffect(Unit) {
        val now = System.currentTimeMillis()
        if (prefs.autoUpdateCheck && now - prefs.lastUpdateCheck > UpdateChecker.DAY_MS) {
            update = UpdateChecker.check()
            prefs.lastUpdateCheck = now
        }
    }
    val scope = rememberCoroutineScope()
    val portrait = LocalConfiguration.current.let { it.screenHeightDp >= it.screenWidthDp }

    fun setNight(value: Boolean) { night = value; prefs.night = value }

    // "Support Future Stars": a gentle inline note after a share, export or print (Support.kt has the rules).
    var supportNote by remember { mutableStateOf(false) }
    val supportReady by SupportNote.ready.collectAsState()
    val inSample = sandbox != null
    LaunchedEffect(supportReady) {
        if (!supportReady) return@LaunchedEffect
        SupportNote.consume()
        val now = System.currentTimeMillis()
        if (SupportGate.shouldShow(BuildConfig.DONATE_URL, prefs.firstUseAt, prefs.supportNoteLastShown, prefs.supportNoteOff, now, inSample, helpContent.support)) {
            prefs.supportNoteLastShown = now
            supportNote = true
        }
    }
    fun goStart() { recent = store.recent(); screen = Screen.START }
    fun openGuide(topic: String?, from: Screen) { guideTopic = topic; guideBack = from; screen = Screen.GUIDE }
    fun openWelcome(from: Screen) { welcomeBack = from; screen = Screen.WELCOME }
    fun finishWelcome() {
        prefs.welcomeSeen = true
        val back = welcomeBack
        welcomeBack = Screen.START
        if (back == Screen.START) goStart() else screen = back
    }
    fun startSample(id: String) {
        val sample = HelpSamples.build(id) ?: return
        sandbox = Sandbox(sample) { store.save(it) }
        guideTopic = helpContent.topics.firstOrNull { it.trySample == id }?.id; guideBack = Screen.START
        editing = sample; editingInSession = false; screen = Screen.EDITOR
    }

    // ---- team sync and linked devices ----
    var teamSid by remember { mutableStateOf<String?>(null) }
    var joinLink by remember { mutableStateOf<String?>(null) }
    var joinPairing by remember { mutableStateOf(false) }
    var viewing by remember { mutableStateOf<TeamItemView?>(null) }
    var backFromView by remember { mutableStateOf(Screen.START) }
    var shareChoice by remember { mutableStateOf<RecentItem?>(null) }
    val syncSnap = rememberSyncSnapshot(sync)
    val syncStatus by sync.engine.status.collectAsState()
    val syncVersion by sync.engine.version.collectAsState()
    val pendingLink by joinLinks.collectAsState()
    // Someone who entered one of our PINs waits for Approve or Deny: a banner with Review, unless that screen is already open.
    var inviteOpen by remember { mutableStateOf(false) }
    var openTeamInvite by remember { mutableStateOf(0) }
    var openDevicesInvite by remember { mutableStateOf(0) }
    val anyRequest = syncSnap.teams.any { it.space.requests.isNotEmpty() } || syncSnap.pairs.any { it.space.requests.isNotEmpty() }
    val requestNow = rememberTicker(anyRequest)
    val requests = syncSnap.openRequests(requestNow)
    fun reviewRequest(r: OpenRequest) {
        if (r.pair) { openDevicesInvite++; screen = Screen.DEVICES }
        else { teamSid = r.sid; openTeamInvite++; screen = Screen.TEAM }
    }
    val snacked = remember { HashSet<String>() }
    val editorRequest = requests.firstOrNull()?.takeIf { screen == Screen.EDITOR && it.request.inviteId !in snacked }
    LaunchedEffect(editorRequest?.request?.inviteId) {
        editorRequest?.let { r ->
            snacked += r.request.inviteId
            val who = r.request.name ?: "Someone"
            val res = snackbar.showSnackbar(if (r.pair) "$who wants to link" else "$who wants to join ${r.spaceName}", actionLabel = "Review", duration = androidx.compose.material3.SnackbarDuration.Long)
            if (res == SnackbarResult.ActionPerformed) reviewRequest(r)
        }
    }
    // Items arriving from a linked device show up in the library at once.
    LaunchedEffect(syncVersion) { if (screen == Screen.START) recent = store.recent() }
    LaunchedEffect(pendingLink) {
        pendingLink?.let { joinLink = it; joinPairing = false; screen = Screen.JOIN; joinLinks.value = null }
    }
    LaunchedEffect(syncStatus.notice) {
        syncStatus.notice?.let { snackbar.showSnackbar(it); sync.engine.notice(null) }
    }
    fun message(text: String) { scope.launch { snackbar.currentSnackbarData?.dismiss(); snackbar.showSnackbar(text) } }
    fun copyToMyWork(item: TeamItemView) {
        val rec = sync.engine.copyToMyWork(item)
        rec.exercise?.let(store::save); rec.session?.let(store::save)
        recent = store.recent()
        scope.launch {
            snackbar.currentSnackbarData?.dismiss()
            val r = snackbar.showSnackbar("Copied “${rec.title}” to your library", actionLabel = "Open")
            if (r == SnackbarResult.ActionPerformed) {
                rec.exercise?.let { editing = it; editingInSession = false; screen = Screen.EDITOR }
                rec.session?.let { session = it; screen = Screen.SESSION }
            }
        }
    }
    fun openTeamItem(item: TeamItemView, from: Screen) {
        // Your own shared item opens your own copy, ready to edit; edits reach the team by themselves.
        val local = item.localId?.let { id -> store.loadExercise(id)?.let { RecentItem(ItemKind.EXERCISE, id, 0, exercise = it) } ?: store.loadSession(id)?.let { RecentItem(ItemKind.SESSION, id, 0, session = it) } }
        when {
            item.mine && local?.exercise != null -> { editing = local.exercise; editingInSession = false; screen = Screen.EDITOR }
            item.mine && local?.session != null -> { session = local.session; screen = Screen.SESSION }
            else -> { viewing = item; backFromView = from; screen = Screen.VIEW }
        }
    }
    fun shareToTeam(item: RecentItem) {
        val teams = syncSnap.activeTeams.filter { it.hasKey }
        when {
            teams.isEmpty() -> message("This device is still waiting for the team key.")
            teams.size == 1 -> scope.launch { sync.engine.share(teams[0].sid, item.toLocalRecord()); message("Shared “${item.title}” with ${teams[0].name}") }
            else -> shareChoice = item
        }
    }

    fun newExercise(durationMinutes: Int? = null): Exercise {
        val preset = PitchPreset.HALF_PITCH
        return Exercise(
            durationMinutes = durationMinutes,
            graphic = Graphic.blank(preset, horizontal = defaultHorizontal(portrait, PitchSpecs.of(preset)))
        )
    }

    LaunchedEffect(Unit) {
        when (incoming) {
            is Incoming.OneExercise -> { store.save(incoming.exercise); editing = incoming.exercise; editingInSession = false; screen = Screen.EDITOR }
            is Incoming.OneSession -> { store.save(incoming.session); session = incoming.session; screen = Screen.SESSION }
            is Incoming.OnePack -> {
                incoming.exercises.forEach(store::save)
                recent = store.recent()
                snackbar.showSnackbar("Imported ${incoming.exercises.size} exercises")
            }
            is Incoming.Failed -> snackbar.showSnackbar(incoming.message)
            null -> Unit
        }
    }

    OpenPitchAITheme(darkTheme = night) {
      androidx.compose.runtime.CompositionLocalProvider(LocalIconStyle provides iconStyle) {
      androidx.compose.material3.Surface(color = MaterialTheme.colorScheme.background, contentColor = MaterialTheme.colorScheme.onBackground) {
        Box(Modifier.fillMaxSize()) {
            when (screen) {
                Screen.START -> StartScreen(
                    recent = recent,
                    night = night,
                    onToggleNight = { setNight(!night) },
                    onAbout = { screen = Screen.ABOUT },
                    onHelp = { openGuide(null, Screen.START) },
                    onSupport = if (SupportGate.enabled(BuildConfig.DONATE_URL)) ({ openLink(context, BuildConfig.DONATE_URL) }) else null,
                    updateAvailable = (update as? UpdateResult.Available)?.info?.versionName,
                    onNewExercise = { editing = newExercise(); editingInSession = false; screen = Screen.EDITOR },
                    onNewSession = { session = Session(exercises = emptyList()); screen = Screen.SESSION },
                    onOpen = { item ->
                        when (item.kind) {
                            ItemKind.EXERCISE -> { editing = item.exercise; editingInSession = false; screen = Screen.EDITOR }
                            ItemKind.SESSION -> { session = item.session; screen = Screen.SESSION }
                        }
                    },
                    team = StartTeam(
                        status = syncStatus,
                        hasTeams = syncSnap.activeTeams.isNotEmpty(),
                        sharedIds = syncSnap.shared.filterValues { it.isNotEmpty() }.keys,
                        onTeams = { screen = Screen.TEAMS },
                        onShareToTeam = ::shareToTeam,
                        tab = {
                            TeamLibraryTab(
                                sync, onOpenTeam = { teamSid = it; screen = Screen.TEAM }, onTeams = { screen = Screen.TEAMS },
                                onOpenItem = { openTeamItem(it, Screen.START) }, onCopy = ::copyToMyWork
                            )
                        }
                    ),
                    onDelete = { item ->
                        store.delete(item.kind, item.id)
                        recent = store.recent()
                        scope.launch {
                            snackbar.currentSnackbarData?.dismiss()
                            val r = snackbar.showSnackbar("Deleted ${item.title}", actionLabel = "Undo")
                            if (r == SnackbarResult.ActionPerformed) {
                                item.exercise?.let(store::save); item.session?.let(store::save)
                                recent = store.recent()
                            }
                        }
                    }
                )

                Screen.WELCOME -> WelcomeScreen(helpContent, onDone = ::finishWelcome)

                Screen.GUIDE -> HelpScreen(
                    helpContent, guideTopic,
                    onBack = { if (guideBack == Screen.EDITOR && editing == null) goStart() else screen = guideBack },
                    onTry = ::startSample,
                    onShowWelcome = { openWelcome(Screen.GUIDE) }
                )

                Screen.TEAMS -> {
                    BackHandler { goStart() }
                    TeamsHomeScreen(
                        sync, onBack = { goStart() }, onOpenTeam = { teamSid = it; screen = Screen.TEAM },
                        onJoin = { joinLink = null; joinPairing = false; screen = Screen.JOIN },
                        onDevices = { screen = Screen.DEVICES }
                    )
                }

                Screen.TEAM -> teamSid?.let { sid ->
                    BackHandler { screen = Screen.TEAMS }
                    TeamScreen(
                        sync, sid, localItems = { store.recent(500) },
                        onBack = { screen = Screen.TEAMS },
                        onOpenItem = { openTeamItem(it, Screen.TEAM) },
                        onCopy = ::copyToMyWork, onMessage = ::message,
                        openInvite = openTeamInvite, onInviteOpen = { inviteOpen = it }
                    )
                }

                Screen.JOIN -> {
                    val back = { screen = if (joinPairing) Screen.DEVICES else Screen.TEAMS }
                    BackHandler { back() }
                    JoinScreen(
                        sync, joinLink, joinPairing, onBack = back,
                        onJoined = { s ->
                            joinLink = null
                            if (s.isTeam) { teamSid = s.sid; screen = Screen.TEAM; message("Joined ${s.name.ifBlank { "the team" }}") }
                            else { screen = Screen.DEVICES; message("Linked. Your library will stay in step.") }
                        }
                    )
                }

                Screen.DEVICES -> {
                    BackHandler { screen = Screen.TEAMS }
                    DevicesScreen(
                        sync, onBack = { screen = Screen.TEAMS },
                        onScan = { joinLink = null; joinPairing = true; screen = Screen.JOIN }, onMessage = ::message,
                        openInvite = openDevicesInvite, onInviteOpen = { inviteOpen = it }
                    )
                }

                Screen.VIEW -> viewing?.let { item ->
                    val back = { if (backFromView == Screen.START) goStart() else screen = backFromView }
                    BackHandler { back() }
                    TeamItemViewer(item, onBack = back, onCopy = { copyToMyWork(item) })
                }

                Screen.ABOUT -> {
                    BackHandler { goStart() }
                    AboutScreen(prefs, update, onResult = { update = it }, onBack = { goStart() }, support = helpContent.support)
                }

                Screen.SESSION -> session?.let { s ->
                    BackHandler { goStart() }
                    SessionScreen(
                        session = s,
                        library = { store.recent(200).mapNotNull { it.exercise } },
                        savedTopics = savedTopics,
                        onSavedTopicsChange = { savedTopics = it; prefs.savedTopics = it },
                        savedAgeGroups = savedAgeGroups,
                        onSavedAgeGroupsChange = { savedAgeGroups = it; prefs.savedAgeGroups = it },
                        onChange = { session = it; store.save(it) },
                        onOpenExercise = { editing = it; editingInSession = true; screen = Screen.EDITOR },
                        onCreateExercise = {
                            val ex = newExercise(durationMinutes = 10)
                            val updated = s.copy(exercises = s.exercises + ex)
                            session = updated; store.save(updated)
                            editing = ex; editingInSession = true; screen = Screen.EDITOR
                        },
                        onBack = { goStart() }
                    )
                }

                Screen.EDITOR -> editing?.let { ex ->
                    EditorScreen(
                        exercise = ex,
                        night = night,
                        iconStyle = iconStyle,
                        workspace = workspace,
                        inSession = editingInSession,
                        onWorkspaceChange = { workspace = it; prefs.workspace = it },
                        onNightChange = { setNight(it) },
                        onIconStyleChange = { iconStyle = it; prefs.iconStyle = it },
                        onStartSession = if (editingInSession || sandbox != null) null else { e: Exercise ->
                            val s = Session(exercises = listOf(e.copy(durationMinutes = e.durationMinutes ?: 15)))
                            store.save(s); session = s; screen = Screen.SESSION
                        },
                        onExerciseChange = { changed ->
                            when {
                                // A Try it sample never reaches the library (and so never the sync hook): memory only.
                                HelpSamples.isSample(changed.id) -> sandbox?.let { it.edited(changed); editing = changed }
                                else -> {
                                    editing = changed
                                    if (editingInSession) {
                                        session = session?.let { s -> s.copy(exercises = s.exercises.map { if (it.id == changed.id) changed else it }).also(store::save) }
                                    } else store.save(changed)
                                }
                            }
                        },
                        onBack = {
                            when {
                                sandbox != null -> { sandbox = null; editing = null; screen = Screen.GUIDE }
                                editingInSession -> screen = Screen.SESSION
                                else -> goStart()
                            }
                        },
                        sandbox = sandbox != null,
                        onKeepSample = {
                            sandbox?.let { sb ->
                                val copy = sb.keep()
                                sandbox = null; editing = copy; recent = store.recent()
                                message(context.getString(R.string.sandbox_kept))
                            }
                        },
                        onHelp = { openGuide(HelpIds.FROM_EDITOR, Screen.EDITOR) },
                        onSaveProgression = { prog ->
                            if (editingInSession) session = session?.let { s ->
                                val i = s.exercises.indexOfFirst { it.id == prog.parentExerciseId }
                                val list = s.exercises.toMutableList().also { it.add(if (i >= 0) i + 1 else it.size, prog) }
                                s.copy(exercises = list).also(store::save)
                            } else store.save(prog)
                        },
                        onOpenExercise = { other -> editing = other; screen = Screen.EDITOR },
                        onOpenSession = { s -> store.save(s); session = s; screen = Screen.SESSION }
                    )
                }
            }
            shareChoice?.let { item ->
                androidx.compose.material3.AlertDialog(
                    onDismissRequest = { shareChoice = null },
                    title = { androidx.compose.material3.Text("Share with which team?") },
                    text = {
                        androidx.compose.foundation.layout.Column {
                            syncSnap.activeTeams.filter { it.hasKey }.forEach { t ->
                                androidx.compose.material3.TextButton(onClick = {
                                    shareChoice = null
                                    scope.launch { sync.engine.share(t.sid, item.toLocalRecord()); message("Shared “${item.title}” with ${t.name}") }
                                }) { androidx.compose.material3.Text(t.name) }
                            }
                        }
                    },
                    confirmButton = { androidx.compose.material3.TextButton(onClick = { shareChoice = null }) { androidx.compose.material3.Text("Cancel") } }
                )
            }
            requests.firstOrNull()?.takeIf { !inviteOpen && screen != Screen.JOIN && screen != Screen.EDITOR }?.let { r ->
                JoinRequestBanner(r, onReview = { reviewRequest(r) },
                    modifier = Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(start = 12.dp, end = 12.dp, bottom = 12.dp))
            }
            if (supportNote) SupportNoteCard(
                helpContent.support,
                onSupport = { supportNote = false; openLink(context, BuildConfig.DONATE_URL) },
                onNotNow = { supportNote = false },
                onNever = { supportNote = false; prefs.supportNoteOff = true },
                modifier = Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(start = 12.dp, end = 12.dp, bottom = 12.dp)
            )
            SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(bottom = 8.dp))
        }
      }
      }
    }
}
