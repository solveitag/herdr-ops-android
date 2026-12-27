package com.solveitag.herdropsmobile

import android.Manifest
import android.content.Intent
import android.provider.Settings
import android.net.Uri
import android.os.Bundle
import android.os.Build
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.SecureFlagPolicy
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.time.Instant

class MainActivity : ComponentActivity() {
    private var foreground by mutableStateOf(false)
    private var foregroundVisit by mutableIntStateOf(0)
    private var alertOpen by mutableIntStateOf(0)
    private var alertNotice by mutableStateOf<AlertNotice?>(null)
    private fun receiveAlert(intent: Intent?) {
        when (intent?.action) {
            OPEN_ALERTS, OPEN_ALERT_EVENT -> {
                alertNotice = if (intent?.action == OPEN_ALERT_EVENT) AlertMonitoring.takeNotice() else null
                alertOpen++
            }
        }
    }
    override fun onStart() {
        super.onStart()
        foregroundVisit++
        foreground = true
        AlertMonitoring.foreground(this, true)
    }
    override fun onStop() {
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        foreground = false
        alertNotice = null
        AlertMonitoring.foreground(this, false)
        super.onStop()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        receiveAlert(intent)
    }

    private fun openHerdr() {
        // Launch only a known installed app. No terminal ID, key or private data
        // is sent through the intent and no terminal command is generated.
        val targets = listOf("dev.herdr.app", "dev.herdr.mobile")
            .mapNotNull { packageManager.getLaunchIntentForPackage(it) }
        if (targets.isEmpty()) {
            Toast.makeText(this, "Open your Herdr mobile app manually.", Toast.LENGTH_LONG).show()
            return
        }
        try {
            val intent = if (targets.size == 1) targets.first() else
                Intent.createChooser(targets.first(), "Open Herdr").apply {
                    putExtra(Intent.EXTRA_INITIAL_INTENTS, targets.drop(1).toTypedArray())
                }
            startActivity(intent)
        } catch (_: Exception) {
            Toast.makeText(this, "Open your Herdr mobile app manually.", Toast.LENGTH_LONG).show()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        receiveAlert(intent)
        enableEdgeToEdge()
        if (Build.VERSION.SDK_INT >= 33) setRecentsScreenshotEnabled(false)
        val demo = assets.open("demo.json").bufferedReader().use { parseSnapshot(it.readText()) }
        setContent { OpsApp(demo, foreground, foregroundVisit, alertOpen, alertNotice, { protected ->
            if (protected) window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
            else window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
        }, ::openHerdr, ::finish) { url ->
            if (url != null) try { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
            catch (_: Exception) { }
        } }
    }
}

private enum class Page(val title: String, val glyph: Int) {
    Home("Home", R.drawable.ic_nav_home),
    Board("Board", R.drawable.ic_nav_board), Agents("Agents", R.drawable.ic_nav_agents),
    PRs("PRs", R.drawable.ic_nav_pull), Attention("Alerts", R.drawable.ic_nav_alerts), Activity("Activity", R.drawable.ic_nav_home),
    Digest("Daily digest", R.drawable.ic_nav_home), Projects("Projects", R.drawable.ic_nav_home),
    Workspaces("Workspaces", R.drawable.ic_nav_agents), Feedback("Feedback", R.drawable.ic_nav_home), Preferences("Saved views", R.drawable.ic_nav_home)
}
private fun tone(value: String): Color = when (value) {
    "Current", "done", "Done", "SUCCESS", "MERGED", "All current" -> Color(0xFF168967)
    "blocked", "error", "ERROR", "FAILURE", "Approval requested", "Unavailable" -> Color(0xFFBD4747)
    "In Progress", "working", "PENDING", "OPEN" -> Color(0xFF248BB6)
    "In Review", "Cached", "REVIEW_REQUIRED", "Partial sync" -> Color(0xFFBD852D)
    "Queue" -> Color(0xFF8064BF)
    else -> Color(0xFF727D91)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun OpsApp(demo: Snapshot, foreground: Boolean, foregroundVisit: Int, alertOpen: Int, alertNotice: AlertNotice?, secure: (Boolean) -> Unit, openHerdr: () -> Unit, exitApp: () -> Unit, openLink: (String?) -> Unit) {
    var theme by remember { mutableStateOf("System") }
    val dark = theme == "Dark" || (theme == "System" && isSystemInDarkTheme())
    val colors = if (dark) darkColorScheme(primary = Color(0xFF8FCDFF), background = Color(0xFF101820),
        surface = Color(0xFF19242F), surfaceVariant = Color(0xFF253545), primaryContainer = Color(0xFF244966), onPrimaryContainer = Color(0xFFD2E9FF))
    else lightColorScheme(primary = Color(0xFF225D8A), background = Color(0xFFF3F6FA),
        surface = Color.White, surfaceVariant = Color(0xFFE6ECF2), primaryContainer = Color(0xFFDCEBFA), onPrimaryContainer = Color(0xFF164C76))
    MaterialTheme(colorScheme = colors) {
        val context = LocalContext.current
        val preferences = remember { ViewPreferences(context) }
        var alertPrefs by remember { mutableStateOf(preferences.alerts()) }
        var prefNotice by remember { mutableStateOf<String?>(null) }
        var viewRevision by remember { mutableIntStateOf(0) }
        // An active opt-in service owns an in-memory session; ordinary process
        // death still discards the key and all app data.
        val initialMonitor = remember { AlertMonitoring.session }
        val trustStore = remember { TrustedConnectionStore(context) }
        val initialTrust = remember { initialMonitor?.trusted ?: trustStore.load() }
        var trusted by remember { mutableStateOf(initialTrust) }
        var enrollmentBusy by remember { mutableStateOf(false) }
        var enrollmentError by remember { mutableStateOf(if (initialTrust == null && trustStore.hasRecord()) "Saved pairing cannot be opened. Enroll again." else null) }
        var rememberDevice by remember { mutableStateOf(true) }
        var selected by remember { mutableStateOf(Page.Home) }
        var search by remember { mutableStateOf("") }
        var searchOpen by remember { mutableStateOf(false) }
        var project by remember { mutableStateOf("All") }
        var lane by remember { mutableStateOf("In Progress") }
        var settings by remember { mutableStateOf(false) }
        var healthOpen by remember { mutableStateOf(false) }
        var helpOrigin by remember { mutableStateOf<HelpOrigin?>(null) }
        var exitConfirm by remember { mutableStateOf(false) }
        var allowScreenshots by remember { mutableStateOf(false) }
        var portInput by remember { mutableStateOf((initialMonitor?.port ?: initialTrust?.port ?: DEFAULT_BRIDGE_PORT).toString()) }
        var keyInput by remember { mutableStateOf("") }
        var port by remember { mutableIntStateOf(initialMonitor?.port ?: initialTrust?.port ?: DEFAULT_BRIDGE_PORT) }
        var labelFilter by remember(trusted, port) { mutableStateOf(LabelSelection()) }
        var prFilter by remember(trusted, port) { mutableStateOf("all") }
        var agentWorkspace by remember(trusted, port) { mutableStateOf("all") }
        var agentGrouping by remember(trusted, port) { mutableStateOf("workspace") }
        fun chooseProject(value: String) {
            if (project != value) { project = value; labelFilter = LabelSelection(); prFilter = "all" }
        }
        var sessionKey by remember { mutableStateOf<String?>(initialMonitor?.key) }
        var snapshot by remember { mutableStateOf<Snapshot?>(if (initialMonitor == null && initialTrust == null) demo else null) }
        var failure by remember { mutableStateOf<ConnectionFailure?>(null) }
        var attempt by remember(port, trusted) { mutableStateOf(ConnectionAttempt()) }
        var history by remember { mutableStateOf(SessionHealth()) }
        var timeline by remember { mutableStateOf(ActivityTimeline()) }
        var reportWeek by remember { mutableStateOf(false) }
        var activitySource by remember { mutableStateOf<ActivitySource?>(null) }
        val error = failure?.message
        var refresh by remember { mutableIntStateOf(0) }
        var refreshing by remember { mutableStateOf(false) }
        var verifiedVisit by remember { mutableIntStateOf(-1) }
        var verifiedRefresh by remember { mutableIntStateOf(-1) }
        var terminalAgentId by remember { mutableStateOf<String?>(null) }
        var reviewId by remember { mutableStateOf<String?>(null) }
        var focus by remember { mutableStateOf<AttentionTarget?>(null) }
        var pendingNotice by remember { mutableStateOf<AlertNotice?>(null) }
        var noticeRefresh by remember { mutableIntStateOf(-1) }
        var handledOpen by remember { mutableIntStateOf(0) }
        var noticeMessage by remember { mutableStateOf<String?>(null) }
        var decisionBusy by remember { mutableStateOf(false) }
        var decisionNotice by remember { mutableStateOf<String?>(null) }
        val uiScope = rememberCoroutineScope()
        val connectedIntent = trusted != null || sessionKey != null
        val live = connectedIntent || failure == ConnectionFailure.PAIRING_EXPIRED
        val monitoring = AlertMonitoring.session != null
        var pendingMonitor by remember { mutableStateOf<MonitorSession?>(null) }
        val notificationsPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            val pending = pendingMonitor
            pendingMonitor = null
            if (granted && pending != null && pending.matches(port, sessionKey, trusted)) {
                AlertMonitoring.start(context, pending.port, pending.key, pending.trusted)
            }
        }
        LaunchedEffect(alertOpen, foreground) {
            if (foreground && alertOpen > handledOpen) {
                handledOpen = alertOpen
                selected = Page.Attention; search = ""; searchOpen = false
                settings = false; healthOpen = false; helpOrigin = null; exitConfirm = false; terminalAgentId = null; reviewId = null; keyInput = ""
                focus = null; noticeMessage = null
                // Notification targets are hints. Require a fresh authenticated snapshot.
                pendingNotice = alertNotice?.takeIf { it.session === AlertMonitoring.session &&
                    it.session.matches(port, sessionKey, trusted) }
                if (connectedIntent) { refresh++; refreshing = true; noticeRefresh = refresh }
            }
        }
        LaunchedEffect(foreground, foregroundVisit, sessionKey, port) {
            reviewId = null
            terminalAgentId = null
            decisionNotice = null
            if (!foreground) { focus = null; pendingNotice = null; noticeMessage = null; exitConfirm = false }
        }
        val manualRefresh = { if (connectedIntent && !refreshing) { refreshing = true; refresh++ }; Unit }
        val secureWindow = shouldSecureWindow(live, settings, foreground, allowScreenshots)
        SideEffect { secure(secureWindow) }
        val dashboardListState = remember(selected, project, lane, search, focus, labelFilter, prFilter) { LazyListState() }
        val requestTrust = trusted
        val requestKey = if (requestTrust == null) sessionKey else null
        val requestPort = port
        val requestVisit = foregroundVisit
        val requestRefresh = refresh
        LaunchedEffect(requestTrust, requestKey, requestPort, foreground, requestVisit, requestRefresh) {
            val key = requestKey
            if (requestTrust == null && key == null) timeline = ActivityTimeline()
            if (requestTrust == null && key == null) {
                // Expired sessions discard the rejected key and private data.
                // Stay disconnected until the owner explicitly pairs or selects demo.
                if (failure != ConnectionFailure.PAIRING_EXPIRED) {
                    snapshot = demo; failure = null; attempt = ConnectionAttempt()
                }
                refreshing = false
                verifiedVisit = -1; verifiedRefresh = -1
                return@LaunchedEffect
            }
            if (!foreground) {
                timeline = timeline.gap()
                snapshot = dashboardSnapshot(snapshot, false)
                verifiedVisit = -1; verifiedRefresh = -1; refreshing = false
                return@LaunchedEffect
            }
            var consecutiveFailures = 0
            while (true) {
                try {
                    val (activeKey, fresh) = if (requestTrust != null)
                        requestTrust.read { fetchSnapshot(requestPort, it) }
                    else key!! to fetchSnapshot(requestPort, key!!)
                    sessionKey = activeKey
                    history = history.observe(fresh, Instant.now().toString())
                    timeline = timeline.observe(fresh.activityScope, activitySamples(fresh), Instant.now().toString())
                    snapshot = fresh
                    verifiedVisit = requestVisit
                    verifiedRefresh = requestRefresh
                    failure = null
                    attempt = ConnectionAttempt.success(Instant.now().toString())
                    consecutiveFailures = 0
                } catch (e: CancellationException) { throw e }
                catch (e: PairingException) {
                    if (AlertMonitoring.session?.key == key) AlertMonitoring.stop(context)
                    snapshot = null; history = SessionHealth(); timeline = ActivityTimeline()
                    failure = ConnectionFailure.PAIRING_EXPIRED
                    attempt = ConnectionAttempt.failed(e, Instant.now().toString(), 1, false)
                    sessionKey = null; keyInput = ""; allowScreenshots = false
                    pendingMonitor = null; pendingNotice = null
                    verifiedVisit = -1; verifiedRefresh = -1; refreshing = false
                    break
                } catch (e: Exception) {
                    timeline = timeline.gap()
                    snapshot = dashboardSnapshot(snapshot, false)
                    if (requestTrust != null) {
                        sessionKey = null
                        if (e is TrustRejectedException) {
                            snapshot = null; history = SessionHealth(); timeline = ActivityTimeline()
                            allowScreenshots = false; pendingNotice = null
                        }
                    }
                    verifiedVisit = -1; verifiedRefresh = -1
                    failure = classifySnapshotFailure(e)
                    consecutiveFailures = (consecutiveFailures + 1).coerceAtMost(4)
                    attempt = ConnectionAttempt.failed(e, Instant.now().toString(), consecutiveFailures, true)
                }
                refreshing = false
                delay(snapshotRetryDelayMs(consecutiveFailures))
            }
        }
        val verified = snapshotVerified(live, foreground, foregroundVisit, refresh, verifiedVisit, verifiedRefresh, error)
        val awaitingFresh = live && !verified
        val checking = awaitingFresh && error == null
        val data = dashboardSnapshot(snapshot, verified)
        val viewScopeKey = if (verified) viewScope(trusted, data) else null
        val savedSlots = remember(viewScopeKey, viewRevision) { (0..2).map { preferences.read(viewScopeKey, it) } }
        LaunchedEffect(verified, data, pendingNotice, noticeRefresh, refresh, error, selected) {
            val notice = pendingNotice
            if (notice != null && (selected != Page.Attention || error != null ||
                    notice.session !== AlertMonitoring.session || !notice.session.matches(port, sessionKey, trusted))) {
                pendingNotice = null
            } else if (notice != null && verified && refresh >= noticeRefresh && data != null) {
                focus = resolveNotice(data, notice.ids)
                noticeMessage = if (focus == null) "Alert changed, resolved, or multiple requests received. Showing current alerts." else null
                pendingNotice = null
            }
            if (focus != null && (error != null || (data != null && (verified || data.demo) && findAttention(data, focus!!) == null))) {
                focus = null
                noticeMessage = "That request is no longer current."
            }
        }
        val viewedAgent = data?.agents?.singleOrNull { it.id == terminalAgentId }
        val terminalAvailable = foreground && !settings && !healthOpen && helpOrigin == null && viewedAgent != null &&
            data != null && canPreviewTerminal(data, viewedAgent) && (data.demo || verified)
        LaunchedEffect(terminalAvailable) {
            if (!terminalAvailable) terminalAgentId = null
        }
        val review = if (verified) data?.approvals?.singleOrNull { it.id == reviewId } else null
        LaunchedEffect(review, foreground, verified) {
            if (!verified || review == null || !review.reviewable) reviewId = null
        }
        LaunchedEffect(data?.activityScope) {
            labelFilter = LabelSelection(); prFilter = "all"
        }
        LaunchedEffect(data?.projects) {
            if (data != null && project != "All" && project !in data.projects) chooseProject("All")
        }
        val reviewVisible = verified && review != null && review.reviewable && data?.demo == false
        val back = dashboardBackAction(
            overlayHandlesBack = terminalAvailable || settings || healthOpen || helpOrigin != null || exitConfirm || reviewVisible || (foreground && decisionNotice != null),
            decisionBusy = decisionBusy,
            hasFocus = focus != null,
            searching = searchOpen || search.isNotBlank(),
            onHome = selected == Page.Home
        )
        BackHandler(enabled = back != DashboardBackAction.Overlay) {
            when (back) {
                DashboardBackAction.Overlay, DashboardBackAction.Wait -> Unit
                DashboardBackAction.ClearFocus -> { focus = null; pendingNotice = null; noticeMessage = null }
                DashboardBackAction.CloseSearch -> { search = ""; searchOpen = false }
                DashboardBackAction.Home -> {
                    selected = Page.Home; search = ""; searchOpen = false
                    focus = null; pendingNotice = null; noticeMessage = null
                }
                DashboardBackAction.ConfirmExit -> exitConfirm = true
            }
        }
        if (terminalAvailable && viewedAgent != null && data != null) {
            key(viewedAgent.id, viewedAgent.terminalRef, port, sessionKey) {
                TerminalViewer(viewedAgent, data.demo, port, sessionKey, captureAllowed = !secureWindow,
                    close = { terminalAgentId = null }, openHerdr = openHerdr)
            }
        } else {
            Scaffold(
                containerColor = MaterialTheme.colorScheme.background,
                topBar = {
                    Header(data, live, selected !in setOf(Page.Home, Page.Digest, Page.Projects, Page.Workspaces, Page.Feedback, Page.Preferences), searchOpen, search, { search = it }, {
                        searchOpen = !searchOpen
                        if (!searchOpen) search = ""
                    }, { settings = true }, { healthOpen = true }, manualRefresh, refreshing, awaitingFresh, error, connectedIntent)
                },
                bottomBar = { BottomNavigation(selected, data) {
                    selected = it; focus = null; pendingNotice = null; noticeMessage = null
                    if (it == Page.Home) { search = ""; searchOpen = false }
                } }
            ) { padding ->
                Box(Modifier.fillMaxSize().padding(padding)) {
                    if (data != null) {
                        // Recreate the list only when filters/navigation change, not on periodic updates.
                        key(selected, project, lane, search, focus, labelFilter, prFilter) {
                            val listContent: @Composable () -> Unit = {
                                LazyColumn(Modifier.fillMaxSize(), state = dashboardListState, verticalArrangement = Arrangement.spacedBy(7.dp),
                                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp)) {
                                    when (selected) {
                                        Page.Home -> overviewContent(data, verified) { target ->
                                            selected = target; if (target !in setOf(Page.Preferences, Page.Feedback, Page.Workspaces)) { chooseProject("All"); lane = "In Progress"; labelFilter = LabelSelection(); prFilter = "all" }
                                            search = ""; searchOpen = false; focus = null; pendingNotice = null; noticeMessage = null
                                        }
                                        Page.Digest, Page.Projects -> reportingContent(data, timeline, verified,
                                            selected == Page.Digest, project, { chooseProject(it) }, reportWeek, { reportWeek = it }) { target, scoped ->
                                            selected = target; chooseProject(scoped); lane = "In Progress"
                                            search = ""; searchOpen = false; focus = null; pendingNotice = null; noticeMessage = null
                                        }
                                        Page.Activity -> activityContent(data, timeline, verified, activitySource, { activitySource = it }, project, { chooseProject(it) }, search, openLink, { terminalAgentId = it.id }) { event ->
                                            val latest = dashboardSnapshot(snapshot, verified)
                                            if (latest != null && activityDestination(event, latest, verified)) {
                                                project = activitySamples(latest)[event.source]?.singleOrNull { it.key == event.key }?.project ?: "All"
                                                search = when (event.source) { ActivitySource.Linear -> event.ticket.orEmpty(); ActivitySource.GitHub -> "#${event.key}"; ActivitySource.Core -> event.label; ActivitySource.Requests -> "" }
                                                searchOpen = search.isNotBlank(); labelFilter = LabelSelection(); prFilter = "all"
                                                selected = when (event.source) { ActivitySource.Linear -> Page.Board; ActivitySource.GitHub -> Page.PRs; ActivitySource.Core -> Page.Agents; ActivitySource.Requests -> Page.Attention }
                                                if (event.source == ActivitySource.Linear) lane = latest.issues.single { it.id == event.key }.lane
                                            }
                                        }
                                        Page.Workspaces -> workspaceContent(data) { workspace ->
                                            agentWorkspace = workspace; selected = Page.Agents; agentGrouping = "workspace"; search = ""; searchOpen = false
                                        }
                                        Page.Feedback -> feedbackContent(openLink)
                                        Page.Preferences -> {
                                            val scopeKey = viewScopeKey
                                            val current = SavedView(project, lane, labelFilter, prFilter)
                                            val slots = savedSlots
                                            savedViewsContent(scopeKey != null, current, slots, prefNotice, alertPrefs,
                                                save = { i ->
                                                    prefNotice = if (verified && preferences.save(scopeKey, i, current, data)) "View saved on this phone." else "Could not save. Check current filters and trusted connection."
                                                    viewRevision++
                                                }, apply = { i ->
                                                    val saved = slots[i]
                                                    if (verified && saved != null && validSavedView(saved, data)) {
                                                        project = saved.project; lane = saved.lane; labelFilter = saved.labels; prFilter = saved.prFilter
                                                        search = ""; searchOpen = false; selected = Page.Board; prefNotice = "Saved view applied."
                                                    } else prefNotice = "Saved view unavailable. Check project, labels and trusted connection."
                                                }, clear = { i ->
                                                    prefNotice = if (preferences.clear(i)) "View cleared." else "Could not clear view."
                                                    viewRevision++
                                                }, onAlerts = { next ->
                                                    if (preferences.saveAlerts(next)) { alertPrefs = next; prefNotice = "Notification settings saved." }
                                                    else prefNotice = "Could not save notification settings."
                                                })
                                        }
                                        Page.Board -> { item { TextButton(onClick = { selected = Page.Preferences; prefNotice = null }) { Text("Saved views") } }; boardContent(data, project, { chooseProject(it) }, lane, { lane = it }, search, openLink, checking, labelFilter, { labelFilter = it }) }
                                        Page.Agents -> agentsContent(data, search, openLink, openHerdr, checking, { terminalAgentId = it.id }, agentWorkspace, { agentWorkspace = it }, agentGrouping, { agentGrouping = it }) { reviewId = it.id }
                                        Page.PRs -> { item { TextButton(onClick = { selected = Page.Preferences; prefNotice = null }) { Text("Saved views") } }; prsContent(data, project, { chooseProject(it) }, search, openLink, checking, prFilter, { prFilter = it }) }
                                        Page.Attention -> attentionContent(data, search, openLink, openHerdr, checking, focus, noticeMessage,
                                            { focus = it; noticeMessage = null }, { terminalAgentId = it.id }) { reviewId = it.id }
                                    }
                                }
                            }
                            if (connectedIntent) PullToRefreshBox(isRefreshing = refreshing, onRefresh = manualRefresh,
                                modifier = Modifier.fillMaxSize()) { listContent() }
                            else listContent()
                        }
                    } else {
                        Column(Modifier.fillMaxSize().padding(20.dp), verticalArrangement = Arrangement.Center,
                            horizontalAlignment = Alignment.CenterHorizontally) {
                            if (error == null) CircularProgressIndicator(Modifier.size(30.dp))
                            Empty(error ?: "Connecting to your desktop…")
                            if (connectedIntent && error != null) {
                                TextButton(onClick = { healthOpen = true }) { Text("Connection status") }
                                OutlinedButton(onClick = manualRefresh, enabled = !refreshing) { Text("Retry connection") }
                            }
                            Button(onClick = { settings = true }) { Text("Connection settings") }
                            OutlinedButton(onClick = { helpOrigin = HelpOrigin.Disconnected },
                                modifier = Modifier.fillMaxWidth()) { Text("Help & setup") }
                        }
                    }
                }
            }
        }
        if (verified && review != null && review.reviewable && data?.demo == false) {
            ApprovalReview(review, decisionBusy, { reviewId = null }) { decision ->
                val key = sessionKey
                if (key != null && !decisionBusy && verified) {
                    decisionBusy = true
                    uiScope.launch {
                        try {
                            respondApproval(port, key, review.id, decision)
                            decisionNotice = "Decision submitted. Check the agent for its outcome."
                        } catch (e: CancellationException) { throw e }
                        catch (_: ApprovalExpiredException) { decisionNotice = "Request no longer pending. Check the desktop." }
                        catch (_: Exception) { decisionNotice = "Decision delivery uncertain. Check the desktop before retrying." }
                        finally {
                            reviewId = null
                            decisionBusy = false
                            refresh++
                        }
                    }
                }
            }
        }
        if (foreground && exitConfirm) AlertDialog(
            onDismissRequest = { exitConfirm = false },
            title = { Text("Close Engineering Ops?") },
            text = {
                Text(when {
                    monitoring -> "Closing the app may stop background alerts. Your saved pairing, if enabled, is kept."
                    trusted != null -> "Your saved pairing is kept. You can reconnect by reopening the app."
                    sessionKey != null -> "You may need to enter your session-only key again when you reopen the app."
                    else -> "You can reopen the app at any time."
                })
            },
            confirmButton = { TextButton(onClick = { exitConfirm = false; exitApp() }) { Text("Close app") } },
            dismissButton = { TextButton(onClick = { exitConfirm = false }) { Text("Stay") } }
        )
        if (foreground && decisionNotice != null) AlertDialog(
            onDismissRequest = { decisionNotice = null }, title = { Text("Approval status") },
            text = { Text(decisionNotice ?: "") },
            confirmButton = { TextButton(onClick = { decisionNotice = null }) { Text("Close") } })
        if (helpOrigin != null) HelpScreen(close = {
            when (helpOrigin) {
                HelpOrigin.Settings -> settings = true
                HelpOrigin.Health -> healthOpen = true
                HelpOrigin.Disconnected, null -> Unit
            }
            helpOrigin = null
        })
        if (healthOpen) AlertDialog(
            onDismissRequest = { healthOpen = false }, title = { Text("Connection status") },
            properties = DialogProperties(securePolicy = SecureFlagPolicy.SecureOn),
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (!live && data?.demo == true) Text("Fictional demo data")
                    else {
                        Text(when {
                            failure != null -> failure!!.message
                            awaitingFresh -> "Waiting for a fresh authenticated snapshot."
                            data?.demo == true -> "Connected to fictional demo bridge."
                            verified -> "Authenticated desktop connection."
                            else -> "Waiting for desktop snapshot."
                        }, fontWeight = FontWeight.SemiBold,
                            color = if (failure != null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface)
                        failure?.let { Text(it.guidance, style = MaterialTheme.typography.bodySmall) }
                        for (step in connectionSteps(failure, verified, trusted != null, data?.demo == true)) {
                            Text(step.name + ": " + step.state, fontWeight = FontWeight.SemiBold,
                                style = MaterialTheme.typography.bodySmall)
                            Text(step.detail, style = MaterialTheme.typography.bodySmall)
                        }
                        if (failure != null && attempt.failure == failure) {
                            attempt.stage?.let { Text("Last failed step: $it", style = MaterialTheme.typography.bodySmall) }
                        }
                        Text("Last completed connection attempt: " + healthTime(attempt.at), style = MaterialTheme.typography.bodySmall)
                        desktopListenerCheck(failure, port)?.let { command ->
                            Text("Desktop check (SSH / WSL)", fontWeight = FontWeight.SemiBold)
                            Text(command, style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace)
                            Text("No LISTEN row means no listener was observed on the configured desktop destination port. Verify the actual destination in Termius if it differs from the phone port. A listener alone does not prove bridge identity; an authenticated snapshot is the connection check.",
                                style = MaterialTheme.typography.bodySmall)
                        }
                        if (connectedIntent && failure != null) Text(attempt.retrySeconds?.let { "Automatic retry while the app is open (waiting $it seconds after a failed request). Retry now to refresh immediately." } ?: "Automatic retry while the app is open. Retry now to refresh immediately.",
                            style = MaterialTheme.typography.bodySmall)
                        Text("Last successful bridge response: " + healthTime(history.bridgeAt), style = MaterialTheme.typography.bodySmall)
                        if (awaitingFresh && data != null) Text("Last known data only. Requests and terminal previews are disabled until verified.",
                            style = MaterialTheme.typography.bodySmall)
                    }
                    HorizontalDivider()
                    for (source in sourceHealth(data, history, verified)) {
                        Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(source.name, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
                                StatusTag(source.state, source.state)
                            }
                            if (source.state !in setOf("Demo", "Not configured")) {
                                val label = if (source.name == "Herdr Core") "Last verified roster" else "Last successful fetch seen"
                                Text("$label: " + healthTime(source.lastSuccess), style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            source.detail?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                        }
                    }
                    if (live) Text("Background alerts: " + AlertMonitoring.status, style = MaterialTheme.typography.bodySmall)
                    if (connectedIntent) OutlinedButton(onClick = manualRefresh, enabled = !refreshing,
                        modifier = Modifier.fillMaxWidth()) { Text("Retry now") }
                    OutlinedButton(onClick = { healthOpen = false; helpOrigin = HelpOrigin.Health },
                        modifier = Modifier.fillMaxWidth()) { Text("Help & setup") }
                    if (live) TextButton(onClick = { healthOpen = false; settings = true },
                        modifier = Modifier.fillMaxWidth()) { Text("Connection settings") }
                }
            }, confirmButton = { TextButton(onClick = { healthOpen = false }) { Text("Close") } })
        if (settings) AlertDialog(
            onDismissRequest = { if (!enrollmentBusy) { settings = false; keyInput = "" } }, title = { Text("Connection settings") },
            properties = DialogProperties(securePolicy = SecureFlagPolicy.SecureOn),
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Version ${BuildConfig.VERSION_NAME} (build ${BuildConfig.VERSION_CODE})",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    OutlinedButton(enabled = !enrollmentBusy, onClick = {
                        keyInput = ""; settings = false; helpOrigin = HelpOrigin.Settings
                    }, modifier = Modifier.fillMaxWidth()) { Text("Help & setup") }
                    feedbackLinks.forEach { (label, url) -> TextButton(onClick = { openLink(url) }) { Text(label) } }
                    Text("Public links only. Remove confidential information before submitting; no workspace data is attached.", style = MaterialTheme.typography.bodySmall)
                    Text("Start the desktop bridge and your Termius local forward. Enter only the local port, not a URL.",
                        style = MaterialTheme.typography.bodyMedium)
                    OutlinedTextField(portInput, { portInput = it.filter(Char::isDigit).take(5) },
                        label = { Text("Local port") }, enabled = !enrollmentBusy, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = Modifier.fillMaxWidth())
                    portInput.toIntOrNull()?.takeIf { it in 1024..65535 }?.let { localPort ->
                        Text("Local endpoint: http://127.0.0.1:$localPort", style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    OutlinedTextField(keyInput, { keyInput = it.trim().take(64) }, label = { Text(if (rememberDevice) "One-time enrollment code" else "Session pairing key") },
                        enabled = !enrollmentBusy, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, autoCorrectEnabled = false), visualTransformation = PasswordVisualTransformation(), modifier = Modifier.fillMaxWidth())
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked = rememberDevice, enabled = !enrollmentBusy, onCheckedChange = { rememberDevice = it })
                        Text("Remember this phone", Modifier.weight(1f))
                    }
                    Text(if (trusted != null) "Trusted phone saved. Reconnects automatically when the tunnel returns."
                        else if (rememberDevice) "Use the one-time code from the desktop. No new code on normal restarts."
                        else "Session key stays in memory only.", style = MaterialTheme.typography.bodySmall)
                    enrollmentError?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
                    if (data?.demo == false) Text(
                        if (data.terminalViewEnabled) "Terminal preview enabled on desktop." else "Terminal preview disabled on desktop.",
                        style = MaterialTheme.typography.bodySmall)
                    HorizontalDivider()
                    Text("Background alerts", fontWeight = FontWeight.SemiBold)
                    NotificationChoices(alertPrefs) { next -> if (preferences.saveAlerts(next)) alertPrefs = next else Toast.makeText(context, "Could not save notification settings", Toast.LENGTH_SHORT).show() }
                    Text(AlertMonitoring.status, style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text("Check for new alerts while you use other apps. Keep Termius connected. Android may pause monitoring after extended use.",
                        style = MaterialTheme.typography.bodySmall)
                    if (monitoring) OutlinedButton(
                        onClick = { AlertMonitoring.stop(context) }, modifier = Modifier.fillMaxWidth()
                    ) { Text("Stop background alerts") }
                    else Button(enabled = verified && data?.demo == false, onClick = {
                        val key = sessionKey
                        if (key != null) {
                            if (AlertMonitoring.permissionGranted(context)) AlertMonitoring.start(context, port, key, trusted)
                            else if (Build.VERSION.SDK_INT >= 33 && context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
                                pendingMonitor = MonitorSession(port, key, trusted)
                                notificationsPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
                            } else {
                                context.startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                                    .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName))
                            }
                        }
                    }, modifier = Modifier.fillMaxWidth()) { Text("Enable background alerts") }
                    if (!monitoring && live && !AlertMonitoring.permissionGranted(context)) TextButton(
                        onClick = { context.startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                            .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)) }
                    ) { Text("Android notification settings") }
                    HorizontalDivider()
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked = allowScreenshots, onCheckedChange = { allowScreenshots = it })
                        Text("Allow live screenshots", modifier = Modifier.weight(1f))
                    }
                    if (allowScreenshots) Text("Screenshots may include private project and terminal data. Connection settings and approval reviews remain protected. This setting resets when you close the app.",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        listOf("System", "Light", "Dark").forEach { FilterChip(theme == it, { theme = it }, label = { Text(it) }) }
                    }
                    TextButton(enabled = !enrollmentBusy, onClick = {
                        try { trustStore.forget() } catch (_: Exception) {
                            enrollmentError = "Could not remove saved pairing. Retry or clear app data."
                            return@TextButton
                        }
                        preferences.forgetViews(); viewRevision++
                        trusted = null; enrollmentError = null
                        AlertMonitoring.stop(context); pendingMonitor = null; focus = null; pendingNotice = null; noticeMessage = null
                        sessionKey = null; snapshot = demo; history = SessionHealth(); timeline = ActivityTimeline(); verifiedVisit = -1; verifiedRefresh = -1; failure = null; attempt = ConnectionAttempt(); keyInput = ""; project = "All"; search = ""; searchOpen = false; settings = false; allowScreenshots = false
                    }) { Text("Forget on this phone / demo") }
                }
            },
            confirmButton = {
                Button(enabled = !enrollmentBusy && (portInput.toIntOrNull() ?: 0) in 1024..65535 && Regex("[A-Za-z0-9_-]{32}").matches(keyInput),
                    onClick = {
                        val selectedPort = portInput.toInt()
                        val code = keyInput
                        val persistent = rememberDevice
                        enrollmentBusy = true; enrollmentError = null
                        uiScope.launch {
                            try {
                                val enrolled = if (persistent) TrustedConnection.enroll(selectedPort, code) else null
                                if (enrolled != null) {
                                    try { trustStore.save(enrolled) }
                                    catch (_: Exception) { throw EnrollmentException(EnrollmentStage.STORAGE, EnrollmentProblem.STORAGE) }
                                } else trustStore.forget()
                                AlertMonitoring.stop(context); pendingMonitor = null; focus = null; pendingNotice = null; noticeMessage = null
                                port = selectedPort; snapshot = null; history = SessionHealth(); timeline = ActivityTimeline(); verifiedVisit = -1; verifiedRefresh = -1; failure = null; attempt = ConnectionAttempt()
                                trusted = enrolled; sessionKey = if (persistent) null else code
                                refresh++; keyInput = ""; project = "All"; search = ""; searchOpen = false; settings = false; allowScreenshots = false
                            } catch (e: CancellationException) { throw e }
                            catch (e: EnrollmentException) {
                                enrollmentError = e.displayMessage()
                            } catch (_: Exception) {
                                enrollmentError = "Connection setup failed. Check the bridge and try again."
                            } finally { enrollmentBusy = false }
                        }
                    }) { Text(if (enrollmentBusy) "Connecting…" else if (rememberDevice) "Pair phone" else "Connect once") }
            }, dismissButton = { TextButton(enabled = !enrollmentBusy, onClick = { settings = false; keyInput = "" }) { Text("Close") } }
        )
    }
}

@Composable private fun Glyph(id: Int, description: String? = null, modifier: Modifier = Modifier.size(22.dp)) {
    Icon(painterResource(id), contentDescription = description, modifier = modifier)
}

@Composable private fun Header(data: Snapshot?, live: Boolean, searchable: Boolean, searchOpen: Boolean, search: String,
    onSearch: (String) -> Unit, toggleSearch: () -> Unit, settings: () -> Unit, health: () -> Unit,
    refresh: () -> Unit, refreshing: Boolean, awaitingFresh: Boolean, connectionError: String?, canRefresh: Boolean) {
    Surface(color = MaterialTheme.colorScheme.surface, shadowElevation = 1.dp) {
        Column(Modifier.fillMaxWidth().statusBarsPadding().padding(horizontal = 12.dp)) {
            BoxWithConstraints {
                val compact = maxWidth < 350.dp || LocalDensity.current.fontScale > 1.3f
                Row(Modifier.fillMaxWidth().heightIn(min = 52.dp), verticalAlignment = Alignment.CenterVertically) {
                    Image(painterResource(R.drawable.ic_ops_brand), contentDescription = "Engineering Ops logo", modifier = Modifier.size(32.dp).clip(RoundedCornerShape(8.dp)))
                    Spacer(Modifier.width(8.dp))
                    Text(if (compact) "Eng Ops" else "Engineering Ops", style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                    if (data != null && searchable) IconButton(onClick = toggleSearch) { Glyph(if (searchOpen) R.drawable.ic_nav_close else R.drawable.ic_nav_search, if (searchOpen) "Close search" else "Search") }
                    IconButton(onClick = settings) { Glyph(R.drawable.ic_nav_settings, if (live) "Connection settings" else "Connect") }
                }
            }
            Row(Modifier.fillMaxWidth().heightIn(min = 40.dp), verticalAlignment = Alignment.CenterVertically) {
                val summary = if (awaitingFresh) "Cached" else data?.let(::integrationSummary) ?: if (live) "Not connected" else "Demo"
                val label = when {
                    live && !canRefresh -> "Pairing expired"
                    awaitingFresh && connectionError != null -> if (data != null) "Offline · Last snapshot" else "Not connected"
                    awaitingFresh -> if (data != null) "Refreshing…" else "Connecting…"
                    data?.demo == true -> if (live) "Demo bridge" else "Demo"
                    data != null -> "Live · $summary"
                    else -> summary
                }
                Row(Modifier.weight(1f).heightIn(min = 48.dp).clickable(onClick = health), verticalAlignment = Alignment.CenterVertically) {
                    Dot(summary)
                    Spacer(Modifier.width(6.dp))
                    Text(label, modifier = Modifier.weight(1f, fill = false), style = MaterialTheme.typography.labelMedium,
                        maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Glyph(R.drawable.ic_nav_chevron, "Connection status", Modifier.size(16.dp))
                }
                if (data != null && !data.demo && LocalDensity.current.fontScale <= 1.5f) {
                    lastUpdated(data.collectedAt)?.let { Text(it, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1) }
                }
                if (canRefresh) IconButton(onClick = refresh, enabled = !refreshing) {
                    if (refreshing || (awaitingFresh && connectionError == null)) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                    else Glyph(R.drawable.ic_nav_refresh, "Refresh snapshot")
                }
            }
            if (searchOpen && data != null && searchable) {
                val focus = remember { FocusRequester() }
                OutlinedTextField(value = search, onValueChange = onSearch,
                    modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp).focusRequester(focus), singleLine = true,
                    placeholder = { Text("Search", maxLines = 1) }, textStyle = MaterialTheme.typography.bodyMedium,
                    leadingIcon = { Glyph(R.drawable.ic_nav_search) },
                    trailingIcon = { if (search.isNotEmpty()) IconButton(onClick = { onSearch("") }) { Glyph(R.drawable.ic_nav_close, "Clear search") } })
                LaunchedEffect(Unit) { focus.requestFocus() }
            }
        }
    }
}

@Composable private fun BottomNavigation(selected: Page, data: Snapshot?, select: (Page) -> Unit) {
    NavigationBar(containerColor = MaterialTheme.colorScheme.surface, tonalElevation = 1.dp) {
        Page.entries.filter { it !in setOf(Page.Activity, Page.Digest, Page.Projects, Page.Workspaces, Page.Feedback, Page.Preferences) }.forEach { page ->
            val amount = when (page) {
                Page.Agents -> data?.agents?.size
                Page.PRs -> data?.takeIf(::githubCurrent)?.prs?.count { it.state == "OPEN" }
                Page.Attention -> data?.let(::attentionCount)
                else -> null
            }
            NavigationBarItem(selected = selected == page || (selected in setOf(Page.Activity, Page.Digest, Page.Projects, Page.Workspaces, Page.Feedback, Page.Preferences) && page == Page.Home), onClick = { select(page) },
                icon = {
                    BadgedBox(badge = {
                        if (amount != null && amount > 0) androidx.compose.material3.Badge(
                            containerColor = if (page == Page.Attention) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primaryContainer,
                            contentColor = if (page == Page.Attention) MaterialTheme.colorScheme.onError else MaterialTheme.colorScheme.onPrimaryContainer) {
                            Text(if (amount > 99) "99+" else amount.toString(), maxLines = 1)
                        }
                    }) { Glyph(page.glyph, if (page == Page.Attention) "Attention" else page.title, Modifier.size(24.dp)) }
                }, label = { Text(page.title, style = MaterialTheme.typography.labelSmall, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                colors = NavigationBarItemDefaults.colors(indicatorColor = MaterialTheme.colorScheme.primaryContainer,
                    selectedIconColor = MaterialTheme.colorScheme.onPrimaryContainer, selectedTextColor = MaterialTheme.colorScheme.primary))
        }
    }
}

@Composable private fun Dot(state: String, size: Int = 8) {
    Box(Modifier.size(size.dp).background(tone(state), RoundedCornerShape(100)))
}

@Composable private fun StatusTag(text: String, state: String) {
    Surface(color = tone(state).copy(alpha = 0.13f), shape = RoundedCornerShape(6.dp)) {
        Row(Modifier.padding(horizontal = 7.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Dot(state, 6); Spacer(Modifier.width(5.dp))
            Text(text, style = MaterialTheme.typography.labelSmall, maxLines = 2, overflow = TextOverflow.Ellipsis,
                color = MaterialTheme.colorScheme.onSurface)
        }
    }
}

private fun LazyListScope.overviewContent(data: Snapshot, verified: Boolean, navigate: (Page) -> Unit) {
    val overview = engineeringOverview(data, verified)
    item {
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            SectionTitle("Engineering overview")
            Text(if (data.demo) "Fictional demo · ${overview.projects.value} selected projects"
                else "Selected projects: ${overview.projects.value}",
                style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            listOf(Page.Workspaces to "Workspace dashboard", Page.Digest to "Daily digest", Page.Projects to "Project dashboard", Page.Preferences to "Saved views & alerts", Page.Feedback to "Send feedback").forEach { (target, title) ->
                Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).clip(RoundedCornerShape(10.dp))
                    .background(MaterialTheme.colorScheme.surface).clickable(role = Role.Button) { navigate(target) }
                    .padding(horizontal = 12.dp, vertical = 7.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(title, Modifier.weight(1f), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                    Glyph(R.drawable.ic_nav_chevron, null, Modifier.size(18.dp).rotate(-90f))
                }
            }
            Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).clip(RoundedCornerShape(10.dp))
                .background(MaterialTheme.colorScheme.primaryContainer)
                .clickable(role = Role.Button) { navigate(Page.Activity) }.padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Text("Recent activity", Modifier.weight(1f), style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onPrimaryContainer)
                Glyph(R.drawable.ic_nav_chevron, null, Modifier.size(18.dp).rotate(-90f))
            }
        }
    }
    overview.sections.forEachIndexed { index, section ->
        val destination = listOf(Page.Attention, Page.Agents, Page.Board, Page.PRs)[index]
        item {
            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(horizontal = 12.dp, vertical = 6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp)
                        .clickable(role = Role.Button) { navigate(destination) },
                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(section.title, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                        Glyph(R.drawable.ic_nav_chevron, "Open ${destination.title}", Modifier.size(18.dp).rotate(-90f))
                    }
                    Text(section.source, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    section.metrics.forEach { metric ->
                        // At increased font sizes, stack the value rather than truncating labels or numbers.
                        if (LocalDensity.current.fontScale > 1.3f) {
                            Column {
                                Text(metric.label, style = MaterialTheme.typography.bodySmall)
                                Text(metric.value, fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.bodyMedium)
                            }
                        } else {
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically) {
                                Text(metric.label, Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
                                Text(metric.value, fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.bodyMedium)
                            }
                        }
                    }
                    Spacer(Modifier.height(3.dp))
                }
            }
        }
    }
}

private fun LazyListScope.reportingContent(data: Snapshot, timeline: ActivityTimeline, verified: Boolean,
    digest: Boolean, project: String, selectProject: (String) -> Unit, week: Boolean, selectWeek: (Boolean) -> Unit,
    navigate: (Page, String) -> Unit) {
    val events = if (data.activityScope != null && timeline.scope == data.activityScope) displayedActivity(timeline, data) else emptyList()
    val report = engineeringReport(data, verified, events, project, week)
    val period = if (week) "Last 7 days" else "Today"
    fun metric(label: String, value: Int?, health: String, accent: String = "working") = ReportMetric(label, value, health, accent)
    fun datesHealth(source: String) = if (source in setOf("Current", "Demo")) {
        if (data.reportingVersion != 1) "Bridge update needed" else "Unavailable"
    } else source
    fun current(r: ProjectReport) = listOf(
        metric("Open PRs", r.open, r.github), metric("Failing CI now", r.failed, r.github, "blocked"),
        metric("Actionable open PRs", r.actionable, r.github, "In Review"),
        metric("Linked agents working", r.working, r.core), metric("Linked agents needing attention", r.attention, r.core, "blocked"))
    val m = report.summary
    item {
        Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
            SectionTitle(if (digest) "Daily digest" else "Project dashboard")
            if (data.demo) Text("Fictional demo", style = MaterialTheme.typography.labelMedium)
            Text("Current scoped snapshots. Local time; gaps may be missed.", style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
            ProjectFilter(data.projects, project, selectProject)
            Row(horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                FilterChip(selected = !week, onClick = { selectWeek(false) }, label = { Text("Today") }, colors = reportFilterColors())
                FilterChip(selected = week, onClick = { selectWeek(true) }, label = { Text("Last 7 days") }, colors = reportFilterColors())
            }
            if (data.reportingVersion != 1 && !data.demo)
                Text("Update the bridge for dated delivery totals and per-project GitHub coverage.", style = MaterialTheme.typography.labelSmall)
            if (report.projects.isEmpty()) Text("No configured projects available.", style = MaterialTheme.typography.bodyMedium)
        }
    }
    if (report.projects.isEmpty()) return
    if (digest) {
        item {
            ReportCard("Delivery · $period", listOf(metric("Tickets completed", m.completed, datesHealth(m.linear), "done"),
                metric("PRs merged", m.merged, datesHealth(m.github), "done"))) {
                HorizontalDivider(color = MaterialTheme.colorScheme.surfaceVariant)
                ReportObservation(report.observed)
            }
        }
        item { ReportCard("Current attention", current(m)) }
        item {
            ReportCard("Recently completed tickets", emptyList(), note = if (m.completed == null) datesHealth(m.linear)
                else if (m.completed == 0) "No completed tickets in this period" else "Showing ${m.completedRows.size} of ${m.completed}") {
                m.completedRows.forEachIndexed { i, row -> ReportRecentRow(row.id, row.title, i > 0) }
            }
        }
        item {
            ReportCard("Recently merged PRs", emptyList(), note = if (m.merged == null) datesHealth(m.github)
                else if (m.merged == 0) "No merged PRs in this period" else "Showing ${m.mergedRows.size} of ${m.merged}") {
                m.mergedRows.forEachIndexed { i, row -> ReportRecentRow("#${row.number}", row.title, i > 0) }
            }
        }
    } else {
        report.projects.forEach { r ->
            item(key = "report-${r.name}") {
                ReportCard(r.name, emptyList()) {
                    ReportSubheading("Ticket flow · Now")
                    ReportTicketFlow(r.lanes, r.linear)
                    HorizontalDivider(color = MaterialTheme.colorScheme.surfaceVariant)
                    ReportSubheading("Delivery · $period")
                    ReportMetrics(listOf(metric("Tickets completed", r.completed, datesHealth(r.linear), "done"),
                        metric("PRs merged", r.merged, datesHealth(r.github), "done")))
                    HorizontalDivider(color = MaterialTheme.colorScheme.surfaceVariant)
                    ReportSubheading("Current attention and activity")
                    ReportMetrics(current(r))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        TextButton(onClick = { navigate(Page.Board, r.name) }) { Text("Open board") }
                        if (r.github !in setOf("Not configured", "Bridge update needed"))
                            TextButton(onClick = { navigate(Page.PRs, r.name) }) { Text("Open PRs") }
                    }
                }
            }
        }
        report.unassigned?.let { unassigned -> item {
            Text("$unassigned roster agents without an exact current ticket in selected projects; excluded from project counts.",
                style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        } }
    }
}

private data class ReportMetric(val label: String, val value: Int?, val health: String, val accent: String)

@Composable private fun reportFilterColors() = FilterChipDefaults.filterChipColors(
    selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
    selectedLabelColor = MaterialTheme.colorScheme.onPrimaryContainer)

@Composable private fun ReportSubheading(label: String) {
    Text(label, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold,
        color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable private fun ReportMetrics(metrics: List<ReportMetric>) {
    if (metrics.isEmpty()) return
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val columns = if (maxWidth >= 260.dp && LocalDensity.current.fontScale <= 1.3f) 2 else 1
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            metrics.chunked(columns).forEach { group ->
                Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    group.forEach { metric ->
                        val accent = tone(metric.accent)
                        val highlighted = metric.value != null && metric.value > 0
                        Column(Modifier.weight(1f).fillMaxHeight().clip(RoundedCornerShape(9.dp))
                            .background(if (highlighted) accent.copy(alpha = .09f) else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = .45f))
                            .padding(horizontal = 10.dp, vertical = 8.dp),
                            verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                                if (highlighted) Box(Modifier.size(7.dp).clip(RoundedCornerShape(4.dp)).background(accent))
                                Text(metric.value?.toString() ?: metric.health, Modifier.weight(1f, fill = false),
                                    style = if (metric.value == null) MaterialTheme.typography.bodyMedium else MaterialTheme.typography.headlineSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    color = if (metric.value == null) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface)
                            }
                            Text(metric.label, style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
        }
    }
}

@Composable private fun ReportObservation(value: Int) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text("Observed agent status changes", style = MaterialTheme.typography.bodySmall)
            Text("Session only; not completed tickets.", style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Text(value.toString(), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
    }
}

@Composable private fun ReportTicketFlow(lanes: Map<String, Int?>, health: String) {
    val fractions = ticketFlowFractions(lanes)
    Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
        lanes.forEach { (lane, value) ->
            val fraction = fractions[lane]
            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Dot(lane, 7)
                    Text(laneLabel(lane), Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
                    Text(value?.toString() ?: health, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold)
                }
                if (fraction != null) {
                    Box(Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(3.dp))
                        .background(MaterialTheme.colorScheme.surfaceVariant)) {
                        if (fraction > 0f) Box(Modifier.fillMaxWidth(fraction).fillMaxHeight()
                            .clip(RoundedCornerShape(3.dp)).background(tone(lane)))
                    }
                }
            }
        }
    }
}

@Composable private fun ReportRecentRow(id: String, title: String, divider: Boolean) {
    if (divider) HorizontalDivider(color = MaterialTheme.colorScheme.surfaceVariant)
    Column(Modifier.padding(vertical = 2.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(id, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.primary)
        Text(title, style = MaterialTheme.typography.bodySmall)
    }
}

@Composable private fun ReportCard(title: String, metrics: List<ReportMetric>, note: String? = null,
    content: @Composable ColumnScope.() -> Unit = {}) {
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface), modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            ReportMetrics(metrics)
            note?.let { Text(it, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
            content()
        }
    }
}

@Composable private fun SectionTitle(title: String, trailing: String? = null) {
    Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(title, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
        if (trailing != null) Text(trailing, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable private fun ProjectFilter(projects: List<String>, project: String, onChange: (String) -> Unit) {
    if (projects.size <= 1) return
    var open by remember { mutableStateOf(false) }
    Box {
        OutlinedButton(onClick = { open = true }, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(10.dp)) {
            Text(if (project == "All") "All projects" else project, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
            Glyph(R.drawable.ic_nav_chevron, "Choose project", Modifier.size(18.dp))
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            (listOf("All") + projects).forEach { p -> DropdownMenuItem(text = { Text(if (p == "All") "All projects" else p) }, onClick = { onChange(p); open = false }) }
        }
    }
}

@Composable private fun LanePicker(rows: List<Issue>, lane: String, onLane: (String) -> Unit) {
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        if (maxWidth < 330.dp || LocalDensity.current.fontScale > 1.3f) {
            var expanded by remember { mutableStateOf(false) }
            OutlinedButton(onClick = { expanded = true }, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(10.dp)) {
                Dot(lane); Spacer(Modifier.width(6.dp))
                Text("${laneLabel(lane)} ${rows.count { it.lane == lane }}", Modifier.weight(1f))
                Glyph(R.drawable.ic_nav_chevron, "Choose board lane", Modifier.size(18.dp))
            }
            DropdownMenu(expanded, { expanded = false }) {
                boardLanes.forEach { l -> DropdownMenuItem(text = { Text("${laneLabel(l)} (${rows.count { it.lane == l }})") },
                    onClick = { expanded = false; onLane(l) }) }
            }
        } else {
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                boardLanes.forEach { l -> FilterChip(selected = lane == l, onClick = { onLane(l) }, label = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Dot(l, 7); Spacer(Modifier.width(5.dp)); Text("${laneLabel(l)} ${rows.count { it.lane == l }}", maxLines = 1)
                    }
                }, colors = FilterChipDefaults.filterChipColors(selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                    selectedLabelColor = MaterialTheme.colorScheme.onPrimaryContainer)) }
            }
        }
    }
}

@Composable private fun DataFilter(title: String, choices: List<Pair<String, String>>, selected: String, choose: (String) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }
    Box {
        OutlinedButton(onClick = { expanded = true }, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(10.dp)) {
            Text("$title: " + (choices.firstOrNull { it.first == selected }?.second ?: "Unavailable"), Modifier.weight(1f))
            Glyph(R.drawable.ic_nav_chevron, "Choose filter", Modifier.size(18.dp))
        }
        DropdownMenu(expanded, { expanded = false; query = "" }, modifier = Modifier.heightIn(max = 380.dp)) {
            if (choices.size > 12) OutlinedTextField(query, { query = it.take(120) }, label = { Text("Find option") },
                singleLine = true, modifier = Modifier.padding(horizontal = 12.dp).width(240.dp))
            val shown = choices.filter { it.first == "all" || it.second.contains(query, ignoreCase = true) }
            shown.take(100).forEach { (key, name) ->
                DropdownMenuItem(text = { Text(if (key == selected) "✓ $name" else name) },
                    onClick = { expanded = false; query = ""; choose(key) })
            }
            if (shown.size > 100) DropdownMenuItem(text = { Text("Search to narrow options") }, onClick = {}, enabled = false)
        }
    }
}

@Composable private fun LabelFilter(choices: List<Pair<String, String>>, selected: LabelSelection, apply: (LabelSelection) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    var draft by remember { mutableStateOf(LabelSelection()) }
    var query by remember { mutableStateOf("") }
    val summary = when (selected.keys.size) {
        0 -> "All labels"
        1 -> choices.firstOrNull { it.first in selected.keys }?.second ?: "Unavailable label"
        else -> "${selected.keys.size} labels (${if (selected.matchAll) "all" else "any"})"
    }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
        OutlinedButton(onClick = { draft = selected; query = ""; expanded = true }, modifier = Modifier.weight(1f),
            shape = RoundedCornerShape(10.dp)) {
            Text("Labels: $summary", Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
            Glyph(R.drawable.ic_nav_chevron, "Choose labels", Modifier.size(18.dp))
        }
        if (selected.keys.isNotEmpty()) TextButton(onClick = { apply(LabelSelection()) }) { Text("Clear") }
    }
    if (expanded) {
        val missing = draft.keys.filter { key -> choices.none { it.first == key } }
            .map { key -> key to "Unavailable label (${key.takeLast(8)})" }
        val filtered = (choices + missing).filter { it.first == "all" || it.second.contains(query, ignoreCase = true) }
        AlertDialog(
            onDismissRequest = { expanded = false },
            title = { Text("Filter by labels") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    OutlinedTextField(query, { query = it.take(120) }, label = { Text("Find a label") },
                        singleLine = true, modifier = Modifier.fillMaxWidth())
                    Text(if (draft.keys.isEmpty()) "All labels" else "${draft.keys.size} selected", style = MaterialTheme.typography.labelMedium)
                    if (draft.keys.none { it == "none" || it == "unknown" }) {
                        Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                            FilterChip(selected = !draft.matchAll, onClick = { draft = draft.copy(matchAll = false) }, label = { Text("Match any") })
                            FilterChip(selected = draft.matchAll, onClick = { draft = draft.copy(matchAll = true) }, label = { Text("Match all") })
                        }
                    }
                    TextButton(onClick = { draft = LabelSelection() }) { Text("Clear selection") }
                    LazyColumn(Modifier.fillMaxWidth().heightIn(max = 240.dp)) {
                        items(filtered, key = { it.first }) { (id, name) ->
                            val checked = if (id == "all") draft.keys.isEmpty() else id in draft.keys
                            Row(Modifier.fillMaxWidth().clickable { draft = toggleLabel(draft, id) }.padding(vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically) {
                                Checkbox(checked = checked, onCheckedChange = null)
                                Spacer(Modifier.width(8.dp))
                                Text(name, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                            }
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { expanded = false; apply(draft) }) { Text("Apply") } },
            dismissButton = { TextButton(onClick = { expanded = false }) { Text("Cancel") } }
        )
    }
}

private fun LazyListScope.boardContent(data: Snapshot, project: String, onProject: (String) -> Unit,
    lane: String, onLane: (String) -> Unit, search: String, open: (String?) -> Unit, checking: Boolean,
    labelFilter: LabelSelection, onLabel: (LabelSelection) -> Unit) {
    val rows = boardIssues(data, project, search, labelFilter)
    val choices = labelOptions(data.issues.filter { project == "All" || it.project == project })
    val acrossLanes = search.isNotBlank() || labelFilter.keys.isNotEmpty()
    item { SectionTitle("Board", "${rows.size} tickets") }
    if (data.projects.size > 1) item { ProjectFilter(data.projects, project, onProject) }
    if (!checking && data.linear == "Unavailable") item { Empty("Linear snapshot unavailable. Check desktop configuration.") }
    else if (!checking && data.linear == "Cached") item { Empty("Linear is cached. Ticket data may be stale.") }
    item { LabelFilter(choices, labelFilter, onLabel) }
    if (!acrossLanes) item { LanePicker(rows, lane, onLane) }
    else item { Empty("Filtered results across all lanes") }
    for (l in if (acrossLanes) boardLanes else visibleLanes(lane, search)) {
        val inLane = rows.filter { it.lane == l }
        if (!acrossLanes || inLane.isNotEmpty()) {
            item { SectionTitle(l, inLane.size.toString()) }
            if (inLane.isEmpty()) item { Empty("No tickets in this lane") }
            items(inLane, key = { "ticket-${it.id}" }) { issue -> IssueCard(issue, data, open) }
        }
    }
    if (acrossLanes && rows.isEmpty()) item { Empty("No matching tickets") }
}

private fun LazyListScope.agentsContent(data: Snapshot, search: String, open: (String?) -> Unit, openHerdr: () -> Unit, checking: Boolean, preview: (Agent) -> Unit,
    workspace: String, onWorkspace: (String) -> Unit, grouping: String, onGrouping: (String) -> Unit, review: (Approval) -> Unit) {
    val choices = agentWorkspaceOptions(data.agents)
    val visible = workspaceAgents(searchableAgents(data, search), workspace)
    item { SectionTitle("Agents", "${visible.size}/${data.agents.size}") }
    item { DataFilter("Workspace", choices, workspace, onWorkspace) }
    item { DataFilter("Group by", listOf("workspace" to "Workspace", "attention" to "Attention"), grouping, onGrouping) }
    approvalCapabilityMessage(data)?.let { message -> item { Empty(message) } }
    approvalItems(data, search, review)
    if (!checking && data.core == "Unavailable") item { Empty("Herdr Core unavailable. Agent status unknown.") }
    else if (!checking && data.core == "Cached") item { Empty("Showing last known agent status.") }
    if (data.core != "Unavailable" && visible.isEmpty()) item { Empty("No matching agents") }
    (if (grouping == "workspace") workspaceAgentGroups(visible, choices) else agentGroups(visible)).forEach { (label, agents) ->
        item(key = "agent-group-$label") { SectionTitle(label, agents.size.toString()) }
        items(agents, key = { "agent-${it.id}" }) { AgentCard(it, data, open, openHerdr, preview) }
    }
}

private fun LazyListScope.prsContent(data: Snapshot, project: String, onProject: (String) -> Unit, search: String, open: (String?) -> Unit, checking: Boolean, filter: String, onFilter: (String) -> Unit) {
    val visible = data.prs.filter { (project == "All" || project == it.project) && matchesPullSearch(it, search) && matchesPullFilter(it, filter, githubCurrent(data)) }
    item { SectionTitle("Pull requests", "${visible.count { it.state == "OPEN" }} open") }
    if (data.projects.size > 1) item { ProjectFilter(data.projects, project, onProject) }
    item { DataFilter("Status", prFilters, filter, onFilter) }
    if (!checking && !githubCurrent(data)) item { Empty("GitHub: ${data.github}. Cached checks are not current.") }
    if (!githubCurrent(data) && prFilterNeedsCurrent(filter)) item { Empty("Refresh GitHub to use this filter.") }
    if (visible.isEmpty()) item { Empty("No matching pull requests") }
    items(visible, key = { "pr-${it.number}" }) { PRCard(it, githubCurrent(data), open) }
}

private fun LazyListScope.attentionContent(data: Snapshot, search: String, open: (String?) -> Unit,
    openHerdr: () -> Unit, checking: Boolean, focus: AttentionTarget?, noticeMessage: String?,
    select: (AttentionTarget?) -> Unit, preview: (Agent) -> Unit, review: (Approval) -> Unit) {
    val focused = focus?.let { findAttention(data, it) }
    if (focus != null && (focused != null || checking)) {
        item {
            TextButton(onClick = { select(null) }) { Text("Back to all alerts") }
            SectionTitle("Attention details", null)
        }
        if (focused == null) item { Empty("Verifying current request…") }
        else item { AttentionCard(focused, data, open, openHerdr, preview, review, null) }
        if (focused is AttentionEntry.Person) {
            val pulls = relatedPulls(data, focused.agent)
            if (pulls.isNotEmpty()) {
                item { SectionTitle("Related pull requests", pulls.size.toString()) }
                items(pulls) { PRCard(it, true, open) }
            }
        }
        return
    }
    val all = attentionEntries(data)
    val targetCounts = all.groupingBy { it.target }.eachCount()
    val entries = all.filter { attentionMatches(it, data, search) }
    item { SectionTitle("Attention Center", if (checking || attentionPartial(data)) null else entries.size.toString()) }
    if (noticeMessage != null) item { Empty(noticeMessage) }
    approvalCapabilityMessage(data)?.let { message -> item { Empty(message) } }
    if (checking) item { Empty("Checking for current requests…") }
    else if (attentionPartial(data)) item { Empty("Some sources are unavailable. There may be other requests.") }
    if (!checking && entries.isEmpty() && !attentionPartial(data)) item {
        Empty(if (search.isBlank()) "No reported requests need attention" else "No matching requests")
    }
    for ((label, group) in entries.groupBy { when (it) {
        is AttentionEntry.Request -> "Command approvals"
        is AttentionEntry.Person -> "Agents needing attention"
        is AttentionEntry.Review -> "Pull requests"
    } }) {
        item { SectionTitle(label, group.size.toString()) }
        items(group) { entry ->
            val details: (() -> Unit)? = if (targetCounts[entry.target] == 1) ({ select(entry.target) }) else null
            AttentionCard(entry, data, open, openHerdr, preview, review, details)
        }
    }
}

@Composable private fun AttentionCard(entry: AttentionEntry, data: Snapshot, open: (String?) -> Unit,
    openHerdr: () -> Unit, preview: (Agent) -> Unit, review: (Approval) -> Unit, details: (() -> Unit)?) {
    when (entry) {
        is AttentionEntry.Request -> ApprovalRequestCard(entry.request, review)
        is AttentionEntry.Person -> AgentCard(entry.agent, data, open, openHerdr, preview, details)
        is AttentionEntry.Review -> PRCard(entry.pr, true, open, details)
    }
}

private fun LazyListScope.approvalItems(data: Snapshot, search: String, review: (Approval) -> Unit) {
    val requests = data.approvals.filter { matches(search, it.app, it.name) }
    if (requests.isNotEmpty()) item { SectionTitle("Command approvals", requests.size.toString()) }
    items(requests, key = { "approval-${it.id}" }) { request -> ApprovalRequestCard(request, review) }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable private fun ApprovalRequestCard(request: Approval, review: (Approval) -> Unit) = Panel {
    Text(request.name, fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.titleSmall)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(7.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Text(request.app + " · Bash", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        StatusTag("Approval requested", "In Review")
    }
    // Command review remains a prominent separate action, never a tap-to-approve card.
    Button(onClick = { review(request) }, enabled = request.reviewable,
        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text("Review request") }
}

@Composable private fun ApprovalReview(request: Approval, busy: Boolean, close: () -> Unit, respond: (String) -> Unit) {
    var reviewed by remember(request.id) { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = { if (!busy) close() },
        properties = DialogProperties(securePolicy = SecureFlagPolicy.SecureOn),
        title = { Text("Review command") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(request.name + " · " + request.app, fontWeight = FontWeight.SemiBold)
                Text("Working directory: " + request.cwd, style = MaterialTheme.typography.bodySmall)
                Text("Session: " + request.session, style = MaterialTheme.typography.bodySmall)
                Text("Exact tool request", style = MaterialTheme.typography.labelLarge)
                Surface(color = MaterialTheme.colorScheme.surfaceVariant, shape = RoundedCornerShape(8.dp)) {
                    Text(request.details, Modifier.fillMaxWidth().padding(10.dp),
                        fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall)
                }
                Text("Approve only if you understand this command. Approval applies to this request once.", style = MaterialTheme.typography.bodySmall)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(reviewed, { reviewed = it }, enabled = !busy)
                    Text("I reviewed the full request", Modifier.weight(1f))
                }
            }
        },
        confirmButton = {
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Button(onClick = { respond("allow") }, enabled = reviewed && !busy,
                    modifier = Modifier.fillMaxWidth()) { Text("Approve once") }
                OutlinedButton(onClick = { respond("deny") }, enabled = !busy,
                    modifier = Modifier.fillMaxWidth()) { Text("Deny") }
                TextButton(onClick = close, enabled = !busy, modifier = Modifier.fillMaxWidth()) { Text("Cancel") }
            }
        })
}

@Composable private fun Panel(onOpen: (() -> Unit)? = null, content: @Composable ColumnScope.() -> Unit) {
    val colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
    val shape = RoundedCornerShape(10.dp)
    val body: @Composable ColumnScope.() -> Unit = {
        Column(Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(3.dp), content = content)
    }
    // A ticket or PR with a validated URL can use the entire card as its read-only link.
    // Cards with independent actions remain non-clickable containers.
    if (onOpen != null) Card(onClick = onOpen, colors = colors, shape = shape,
        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp), content = body)
    else Card(colors = colors, shape = shape, modifier = Modifier.fillMaxWidth(), content = body)
}

@Composable private fun LinkLabel(text: String, linked: Boolean) {
    Text(text + if (linked) " ↗" else "", color = if (linked) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
        fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.labelLarge)
}

@Composable private fun Empty(message: String) {
    Text(message, Modifier.padding(vertical = 5.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@OptIn(ExperimentalLayoutApi::class)
@Composable private fun IssueCard(issue: Issue, data: Snapshot, open: (String?) -> Unit) =
    Panel(onOpen = issue.url?.let { url -> { open(url) } }) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            LinkLabel(issue.id, issue.url != null)
            val priority = listOf("None", "Urgent", "High", "Medium", "Low").getOrElse(issue.priority) { "Unknown" }
            StatusTag(priority, when (issue.priority) { 1 -> "error"; 2 -> "In Review"; 3 -> "In Progress"; else -> "idle" })
        }
        Text(issue.title, fontWeight = FontWeight.Medium, style = MaterialTheme.typography.bodyMedium)
        Text(issue.project + " · " + issue.status, style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (issue.labels.isNotEmpty()) FlowRow(horizontalArrangement = Arrangement.spacedBy(5.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            issue.labels.forEach { StatusTag(it.name, "idle") }
        }
        if (!issue.labelsComplete && issue.labels.isNotEmpty()) Empty("Label data incomplete")
        val assigned = data.agents.filter { it.ticket == issue.id }
        if (assigned.isNotEmpty()) Text(assigned.joinToString { agentDisplayName(it.name) + " · " + humanState(it.state) },
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
    }

@OptIn(ExperimentalLayoutApi::class)
@Composable private fun AgentCard(agent: Agent, data: Snapshot, open: (String?) -> Unit, openHerdr: () -> Unit,
    preview: (Agent) -> Unit, details: (() -> Unit)? = null) = Panel {
    val live = coreCurrent(data)
    val issue = data.issues.singleOrNull { it.id == agent.ticket && !agent.unmatched }
    val terminal = canPreviewTerminal(data, agent)
    val guidance = agentReviewGuidance(agent)?.takeIf { live }
    val assignmentGuidance = agentAssignmentGuidance(agent)
    val canOpenHerdr = guidance != null && !data.demo && data.core == "Current"
    FlowRow(horizontalArrangement = Arrangement.spacedBy(7.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
            if (animateAgent(data, agent)) CircularProgressIndicator(
                modifier = Modifier.size(14.dp), color = tone("working"), strokeWidth = 2.dp)
            Text(agentDisplayName(agent.name), fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.titleSmall)
        }
        StatusTag(if (live) humanState(agent.state) else "Last seen: ${humanState(agent.state)}",
            if (live) agent.state else "Cached")
    }
    val structured = agent.structuredReports.takeIf { live && data.linear == "Current" } ?: emptyList()
    var expanded by remember(agent.id, agent.ticket, structured) { mutableStateOf(false) }
    val meta = agent.app + " · " + (issue?.id ?: agentTicketSummary(agent))
    val actions: @Composable () -> Unit = {
        if (issue?.url != null) ActivityAction("Ticket") { open(issue.url) }
        if (terminal) ActivityAction("Terminal") { preview(agent) }
        if (canOpenHerdr) ActivityAction("Open Herdr") { openHerdr() }
        details?.let { callback -> ActivityAction("Details") { callback() } }
    }
    if (issue == null && guidance == null && assignmentGuidance == null && agent.attention == null && !agent.decision && structured.isEmpty()) {
        // Idle/finished agents can fit their context and terminal action on a single compact row.
        FlowRow(horizontalArrangement = Arrangement.spacedBy(5.dp), verticalArrangement = Arrangement.spacedBy(0.dp)) {
            Text(meta, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            actions()
        }
    } else {
        Text(meta, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (issue != null) Text(issue.title + " · " + issue.status + if (data.linear == "Cached") " (cached)" else "",
            style = MaterialTheme.typography.bodySmall)
        assignmentGuidance?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        if (live && agent.state == "working" && issue?.lane == "Done") Text("Active agent on completed ticket",
            style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (agent.attention != null && agent.attention != "Needs you" || agent.decision) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(5.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                if (agent.attention != null && agent.attention != "Needs you") StatusTag(agent.attention, agent.state)
                if (agent.decision) StatusTag("Decision needed", "In Review")
            }
        }
        if (structured.isNotEmpty()) {
            val types = structured.joinToString(" / ") { when (it.kind) {
                "decision" -> "Decision"; "progress" -> "Progress"; else -> "Handoff"
            } }
            ActivityAction(if (expanded) "Hide agent reports" else "Agent reports: $types") { expanded = !expanded }
            if (expanded) {
                Text("Agent-reported, read-only. Review decisions in the agent terminal.",
                    style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                structured.forEach { r ->
                    Text(when (r.kind) { "decision" -> "Decision request"; "progress" -> "Progress report"; else -> "Handoff" },
                        fontWeight = FontWeight.SemiBold)
                    r.fields.forEach { (label, value) ->
                        Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text(value, style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        }
        guidance?.let { Text(if (data.demo) "Demo request. No action available." else it,
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        if (issue?.url != null || terminal || canOpenHerdr || details != null) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(5.dp), verticalArrangement = Arrangement.spacedBy(0.dp)) {
                actions()
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable private fun PRCard(pr: Pull, current: Boolean, open: (String?) -> Unit, details: (() -> Unit)? = null) =
    Panel(onOpen = if (details == null) pr.url?.let { url -> { open(url) } } else null) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            LinkLabel("#${pr.number}", pr.url != null && details == null)
            StatusTag(prStateLabel(pr, current), if (current) pr.state else "Cached")
            StatusTag(prCiLabel(pr, current), if (current) pr.checks else "Cached")
        }
        Text(pr.title, fontWeight = FontWeight.Medium, style = MaterialTheme.typography.bodyMedium)
        Text(prCardMetadata(pr), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        for (reason in pullAttention(pr, current)) Text(reason, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.labelMedium)
        if (details != null) FlowRow(horizontalArrangement = Arrangement.spacedBy(5.dp), verticalArrangement = Arrangement.spacedBy(0.dp)) {
            if (pr.url != null) ActivityAction("Open PR") { open(pr.url) }
            ActivityAction("Details") { details() }
        }
    }

@OptIn(ExperimentalLayoutApi::class)
private fun LazyListScope.activityContent(data: Snapshot, timeline: ActivityTimeline, verified: Boolean,
    source: ActivitySource?, selectSource: (ActivitySource?) -> Unit, project: String, selectProject: (String) -> Unit,
    search: String, openLink: (String?) -> Unit, preview: (Agent) -> Unit, navigate: (ActivityEvent) -> Unit) {
    item {
        SectionTitle("Recent activity")
        val note = when {
            data.demo -> "Demo data"
            !verified -> "Offline or refreshing · history only"
            timeline.scope == null -> "Update bridge for activity"
            data.coreActivity?.status == "Current" -> "Bridge events · session only"
            data.coreActivity != null -> "Snapshot fallback · Core stream unavailable"
            else -> "Snapshot activity · session only"
        }
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(note, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (verified && data.coreActivity?.status == "Unavailable") data.coreActivity.reason?.let { reason ->
                Text(reason, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (verified && !data.demo && (data.core != "Current" || data.linear != "Current" || data.github !in setOf("Current", "Not configured")))
                Text("Some provider context unavailable", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (!data.demo) Text(when {
                !verified -> "Saved desktop history is hidden until the connection is verified."
                data.savedHistory == null -> "Update the bridge to view saved desktop activity."
                data.savedHistory.status == "Saved" -> "Desktop history: ${data.savedHistory.days} days, read-only"
                data.savedHistory.status == "Off" -> "Desktop history is off. Enable retention in Desktop Activity."
                else -> "Saved desktop history unavailable. Check desktop retention and scope."
            }, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text("Observed times; gaps may be missed.", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        ProjectFilter(data.projects, project, selectProject)
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            FilterChip(selected = source == null, onClick = { selectSource(null) }, label = { Text("All") },
                colors = FilterChipDefaults.filterChipColors(selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                    selectedLabelColor = MaterialTheme.colorScheme.onPrimaryContainer))
            ActivitySource.entries.forEach { type ->
                FilterChip(selected = source == type, onClick = { selectSource(type) }, label = { Text(type.label) },
                    colors = FilterChipDefaults.filterChipColors(selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                        selectedLabelColor = MaterialTheme.colorScheme.onPrimaryContainer))
            }
        }
    }
    val sessionEvents = displayedActivity(timeline, data)
    val events = sessionEvents.filter { (source == null || it.source == source) &&
        (project == "All" || it.project == project) && matches(search, it.label, it.ticket, it.project, it.field, it.after, activityContext(it, data, verified).issue?.title) }
    if (events.isEmpty()) item { Empty("No session observations in this view yet.") }
    items(events) { event ->
        val linked = activityContext(event, data, verified)
        val destination = activityDestination(event, data, verified)
        val terminal = if (destination && event.source == ActivitySource.Core) data.agents.singleOrNull {
            activityAgentKey(it.id, it.app, it.name) == event.key && canPreviewTerminal(data, it)
        } else null
        val related = linked.pulls.filter { it.number != linked.currentPull?.number }
        Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
            Column(Modifier.padding(horizontal = 12.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text(activityCardHeadline(event), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                    val context = listOfNotNull(event.project, event.ticket?.takeIf { it != event.label }).joinToString(" · ")
                    if (context.isNotBlank()) Text(context, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        activityTransition(event)?.let {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                                if (event.field == "Status" || event.field == "State" || event.field == "CI") Dot(event.after, 7)
                                Text(it, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                            }
                        }
                        Text("${if (event.streamSerial != null) "Core" else "Observed"} · ${activityTime(event.observedAt)}",
                            style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    if (event.source == ActivitySource.Core && (event.field == "Turn" || (event.field == "Status" && event.after == "done")))
                        Text("Agent-reported status; task outcome not verified.", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                if (linked.issue != null || linked.currentPull != null || related.isNotEmpty()) {
                    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        linked.issue?.let { issue ->
                            Text(issue.title, style = MaterialTheme.typography.bodyMedium)
                            Text("Current ticket" + (activityCurrentIssueStatus(event, issue)?.let { " · " + issue.status } ?: ""),
                                style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        linked.currentPull?.let { pr -> Text("PR now: ${pr.title}", style = MaterialTheme.typography.bodyMedium) }
                        related.forEach { pr ->
                            Text("Related PR #${pr.number} · ${pr.state} · CI ${pr.checks} · Review ${pr.review}", style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
                // Keep full-size tap targets and naturally wrap at larger font sizes.
                if (linked.issue?.url != null || linked.currentPull?.url != null || related.any { it.url != null } || destination) {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalArrangement = Arrangement.spacedBy(0.dp)) {
                        linked.issue?.url?.let { url -> ActivityAction("Ticket") { openLink(url) } }
                        linked.currentPull?.let { pr -> if (pr.url != null) ActivityAction("PR #${pr.number}") { openLink(pr.url) } }
                        related.forEach { pr -> if (pr.url != null) ActivityAction("PR #${pr.number}") { openLink(pr.url) } }
                        if (destination) {
                            val label = when (event.source) {
                                ActivitySource.Linear -> "Board"
                                ActivitySource.GitHub -> "PRs"
                                ActivitySource.Core -> "Agents"
                                ActivitySource.Requests -> "Alerts"
                            }
                            ActivityAction(label) { navigate(event) }
                            terminal?.let { agent -> ActivityAction("Terminal") { preview(agent) } }
                        }
                    }
                }
            }
        }
    }
    // Saved observations are never live action targets. They carry no Core terminal
    // identity and do not participate in attention, metrics, or session baselines.
    if (verified && !data.demo && data.savedHistory?.status == "Saved") {
        val saved = savedActivity(data.savedHistory, sessionEvents).filter { event ->
            (source == null || event.source == source) && (project == "All" || event.project == project) &&
                matches(search, event.label, event.ticket, event.project, event.field, event.before, event.after)
        }
        item {
            SectionTitle("Saved on desktop (${saved.size})")
            Text("Read-only observations. Agent events can overlap with this session; task outcomes are not verified.",
                style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (saved.isEmpty()) item { Empty("No saved observations match this view.") }
        items(saved) { event ->
            Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
                Column(Modifier.padding(horizontal = 12.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(event.label, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                    val context = listOfNotNull(event.source.label, event.project, event.ticket?.takeIf { it != event.label }).joinToString(" · ")
                    Text(context, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text("${event.field}: ${event.before} → ${event.after}", style = MaterialTheme.typography.bodyMedium)
                    Text("Saved · ${activityTime(event.observedAt)}", style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
}

@Composable
private fun ActivityAction(label: String, action: () -> Unit) {
    TextButton(onClick = action, modifier = Modifier.heightIn(min = 48.dp),
        contentPadding = PaddingValues(horizontal = 6.dp, vertical = 4.dp)) {
        Text(label)
    }
}

private fun LazyListScope.workspaceContent(data: Snapshot, open: (String) -> Unit) {
    val rows = workspaceDashboard(data)
    item {
        SectionTitle("Workspace dashboard")
        Text("Reported agents only. Linked tickets and open PRs use current explicit assignments, not inferred project ownership.", style = MaterialTheme.typography.bodySmall)
        if (!coreCurrent(data)) Empty("Core is cached or unavailable. Counts are unverified.")
        if (rows.isEmpty()) Empty("No workspace agents reported.")
    }
    items(rows, key = { "workspace-" + it.id }) { row ->
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(row.name, style = MaterialTheme.typography.titleMedium)
                Text("Reported agents: ${row.agents.size} · Working: ${row.working ?: "Unknown"}", style = MaterialTheme.typography.bodyMedium)
                Text("Need you: ${row.attention ?: "Unknown"} · Linked tickets: ${row.linkedTickets ?: "Unknown"}", style = MaterialTheme.typography.bodySmall)
                Text("Open linked PRs: ${row.linkedOpenPRs ?: "Unknown"}", style = MaterialTheme.typography.bodySmall)
                TextButton(onClick = { open(row.id) }) { Text("View agents") }
            }
        }
    }
}

private fun LazyListScope.feedbackContent(open: (String?) -> Unit) {
    item {
        SectionTitle("Send feedback")
        Text("Report bugs or suggest features for Engineering Ops ${BuildConfig.VERSION_NAME}. Links open public GitHub pages. Nothing from your workspace is attached. Remove private ticket data, terminal output, paths and credentials from reports and screenshots.", style = MaterialTheme.typography.bodyMedium)
        feedbackLinks.forEach { (label, url) ->
            OutlinedButton(onClick = { open(url) }, modifier = Modifier.fillMaxWidth()) { Text(label) }
        }
    }
}

@Composable private fun NotificationChoices(prefs: NotificationPreferences, change: (NotificationPreferences) -> Unit) {
    Text("Notification categories", fontWeight = FontWeight.SemiBold)
    Text("Controls background notifications only. All approval and agent attention signals except optional decision reminders remain enabled. Alerts tab is unchanged.", style = MaterialTheme.typography.bodySmall)
    listOf(Triple("CI failures", prefs.ci, prefs.copy(ci = !prefs.ci)),
        Triple("PR review, changes and conflicts", prefs.pr, prefs.copy(pr = !prefs.pr)),
        Triple("Agent decision reminders", prefs.decisions, prefs.copy(decisions = !prefs.decisions))).forEach { (label, enabled, next) ->
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
            Switch(checked = enabled, onCheckedChange = { change(next) })
        }
    }
}
private fun LazyListScope.savedViewsContent(available: Boolean, current: SavedView, slots: List<SavedView?>, notice: String?, prefs: NotificationPreferences,
    save: (Int) -> Unit, apply: (Int) -> Unit, clear: (Int) -> Unit, onAlerts: (NotificationPreferences) -> Unit) {
    item {
        SectionTitle("Saved views")
        Text("Save up to three project, lane, label and PR filter combinations. Search text is not saved. Trusted connection required; apply opens Board and restores PR filters.", style = MaterialTheme.typography.bodySmall)
        Text("Current: ${current.project} · ${current.labels.keys.size} labels · PR ${current.prFilter}", style = MaterialTheme.typography.bodyMedium)
        if (!available) Empty("Connect a trusted phone to save or apply views.")
        notice?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
    }
    items(3) { i ->
        val value = slots[i]
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(12.dp)) {
                Text("View ${i + 1}", style = MaterialTheme.typography.titleMedium)
                Text(value?.let { "${it.project} · ${it.labels.keys.size} labels · PR ${it.prFilter}" } ?: "Empty or different scope", style = MaterialTheme.typography.bodySmall)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                    TextButton(enabled = available, onClick = { save(i) }) { Text(if (value == null) "Save" else "Replace") }
                    TextButton(enabled = available && value != null, onClick = { apply(i) }) { Text("Apply") }
                    TextButton(enabled = available && value != null, onClick = { clear(i) }) { Text("Clear") }
                }
            }
        }
    }
    item { NotificationChoices(prefs, onAlerts) }
}
