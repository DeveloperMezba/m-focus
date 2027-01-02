package com.focusguard.phone

import android.app.Activity
import android.content.ComponentName
import android.graphics.BitmapFactory
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.net.VpnService
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.core.graphics.drawable.toBitmap
import kotlinx.coroutines.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.net.URL
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.roundToInt
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties

/** Choices on the Focus tab; kept outside the screen so switching tabs doesn't reset them. */
class HomeState(ctx: Context) {
    var minutes by mutableIntStateOf(10)
    var breakOn by mutableStateOf(Session.prefBreakOn(ctx))
    var breakEvery by mutableIntStateOf(Session.prefBreakEvery(ctx))
    var breakLen by mutableIntStateOf(Session.prefBreakLen(ctx))
}

class MainActivity : ComponentActivity() {
    private var refresh by mutableIntStateOf(0)
    private var pendingFocusStart: (() -> Unit)? = null

    private val vpnPermissionLauncher =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            val start = pendingFocusStart
            pendingFocusStart = null
            if (result.resultCode == Activity.RESULT_OK) {
                start?.invoke()
            } else {
                Toast.makeText(this, "VPN permission is required to start M Focus.", Toast.LENGTH_LONG).show()
            }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Let the system keep the app clear of the status and navigation bars (classic behaviour on every Android version).
        WindowCompat.setDecorFitsSystemWindows(window, true)
        TickSound.init(applicationContext)
        setContent {
            var theme by remember { mutableIntStateOf(AppSettings.theme(this)) }
            val home = remember { HomeState(this) }
            var tab by remember { mutableIntStateOf(0) }
            var showSettings by remember { mutableStateOf(false) }
            var showAbout by remember { mutableStateOf(false) }
            var showApps by remember { mutableStateOf(false) }
            BackHandler(enabled = showSettings || showAbout || showApps) {
                if (showApps) {
                    showApps = false
                    refresh++
                } else if (showAbout) {
                    showAbout = false
                } else {
                    showSettings = false
                    refresh++
                }
            }
            // Read the installed apps in the background before they are needed.
            LaunchedEffect(refresh) { AppCatalog.load(applicationContext) }
            FocusTheme(theme) {
                Surface(Modifier.fillMaxSize(), color = Color.Transparent, contentColor = Color.White) {
                    Box(Modifier.fillMaxSize()) {
                        val botanicalPage = theme == FROSTED_GREEN_INDEX
                        if (botanicalPage) {
                            FrostedBackdrop(Modifier.fillMaxSize())
                        } else {
                            Box(Modifier.fillMaxSize().background(gradientFor(theme)))
                        }

                        if (showAbout) {
                            AboutScreen(onBack = { Feedback.selection(this@MainActivity); showAbout = false })
                        } else {
                            Box(Modifier.fillMaxSize()) {
                                Column(Modifier.fillMaxSize().statusBarsPadding()) {
                                    val pager = rememberPagerState(initialPage = tab) { 2 }
                                    LaunchedEffect(tab) { pager.animateScrollToPage(tab, animationSpec = tween(380)) }
                                    Box(Modifier.fillMaxSize()) {
                                        HorizontalPager(
                                            state = pager,
                                            modifier = Modifier.fillMaxSize(),
                                            userScrollEnabled = false,   // a swipe would fight with turning the dial
                                            beyondViewportPageCount = 1,
                                        ) { page ->
                                            if (page == 0) {
                                                Home(
                                                    home,
                                                    refresh,
                                                    { Feedback.selection(this@MainActivity); showSettings = true },
                                                    onChooseApps = { showApps = true },
                                                    onRequestStart = { startSession ->
                                                        if (!Apps.needsSiteFiltering(this@MainActivity)) {
                                                            startSession()
                                                        } else {
                                                            val consentIntent = VpnService.prepare(this@MainActivity)
                                                            if (consentIntent == null) {
                                                                startSession()
                                                            } else {
                                                                pendingFocusStart = startSession
                                                                vpnPermissionLauncher.launch(consentIntent)
                                                            }
                                                        }
                                                    },
                                                ) {
                                                    runCatching {
                                                        ContextCompat.startForegroundService(this@MainActivity, Intent(this@MainActivity, KeepAliveService::class.java))
                                                    }
                                                    GuardService.instance?.onSessionStarted()
                                                    finishAndRemoveTask()
                                                }
                                            } else {
                                                ReportScreen(refresh) {
                                                    Feedback.selection(this@MainActivity)
                                                    showSettings = true
                                                }
                                            }
                                        }
                                    BottomTabs(tab, Modifier.align(Alignment.BottomCenter)) {
                                        Feedback.selection(this@MainActivity)
                                        tab = it
                                    }
                                    }
                                }
                                AnimatedVisibility(
                                    visible = showApps,
                                    enter = slideInHorizontally(tween(180)) { it },
                                    exit = slideOutHorizontally(tween(160)) { it },
                                ) {
                                    Box(Modifier.fillMaxSize().pointerInput(Unit) {}) {
                                        if (theme == FROSTED_GREEN_INDEX) {
                                            FrostedBackdrop(Modifier.fillMaxSize())
                                        } else {
                                            Box(Modifier.fillMaxSize().background(gradientFor(theme)))
                                        }
                                        AllowedAppsScreen {
                                            showApps = false
                                            refresh++
                                        }
                                    }
                                }
                                AnimatedVisibility(
                                    visible = showSettings,
                                    enter = slideInVertically(tween(260)) { it },
                                    exit = slideOutVertically(tween(220)) { it },
                                ) {
                                    // The empty pointerInput stops taps from reaching the page underneath.
                                    Box(Modifier.fillMaxSize().pointerInput(Unit) {}) {
                                        if (theme == FROSTED_GREEN_INDEX) {
                                            FrostedBackdrop(Modifier.fillMaxSize())
                                        } else {
                                            Box(Modifier.fillMaxSize().background(gradientFor(theme)))
                                        }
                                        SettingsScreen(
                                            theme,
                                            { theme = it; AppSettings.setTheme(this@MainActivity, it) },
                                            onAbout = { Feedback.selection(this@MainActivity); showAbout = true },
                                        ) {
                                            Feedback.selection(this@MainActivity)
                                            showSettings = false
                                            refresh++
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        if (Session.isActive(this)) {
            // Opening this app during a session must not break out of it; GuardService already
            // covers it via handleEvent(). Just make sure the keep-alive notification exists.
            runCatching {
                ContextCompat.startForegroundService(this, Intent(this, KeepAliveService::class.java))
            }
            finishAndRemoveTask()
        }
        refresh++
    }
}

fun a11yEnabled(c: Context): Boolean {
    val enabled = Settings.Secure.getString(c.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES)
        ?: return false
    val me = ComponentName(c, GuardService::class.java)
    return enabled.split(':').any {
        it.equals(me.flattenToString(), true) || it.equals(me.flattenToShortString(), true)
    }
}

fun batteryOk(c: Context): Boolean =
    c.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(c.packageName)

fun fmtHM(min: Int): String = if (min < 60) "$min min" else "${min / 60} h ${min % 60} min"

fun hhmm(t: Long): String = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(t))

fun versionName(ctx: Context): String =
    runCatching { ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName }.getOrNull() ?: ""

// ---------------------------------------------------------------- shared pieces

@Composable
fun GlassCard(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    val frosted = isFrosted()
    val shape = RoundedCornerShape(24.dp)
    Column(
        modifier.fillMaxWidth()
            .then(if (frosted) Modifier.glassTint(shape) else Modifier.clip(shape).background(MaterialTheme.colorScheme.surface))
            .padding(if (LocalConfiguration.current.screenWidthDp >= 600) 12.dp else 18.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
        content = content,
    )
}

@Composable
fun isFrosted(): Boolean = MaterialTheme.colorScheme.primary == accentColorFor(FROSTED_GREEN_INDEX)

@Composable
fun BackArrow(onClick: () -> Unit) {
    Canvas(Modifier.size(44.dp).clip(RoundedCornerShape(50)).clickable(onClickLabel = "Back") { onClick() }.padding(12.dp)) {
        val mid = size.height / 2
        val head = size.width * 0.42f
        drawLine(Color.White, Offset(0f, mid), Offset(size.width, mid), 5f, StrokeCap.Round)
        drawLine(Color.White, Offset(0f, mid), Offset(head, mid - head), 5f, StrokeCap.Round)
        drawLine(Color.White, Offset(0f, mid), Offset(head, mid + head), 5f, StrokeCap.Round)
    }
}

/** Back arrow on the left, title in the true centre. */
@Composable
fun PageHeader(title: String, onBack: () -> Unit) {
    Box(Modifier.fillMaxWidth().height(44.dp)) {
        BackArrow(onBack)
        Text(title, Modifier.align(Alignment.Center), fontSize = 22.sp, fontWeight = FontWeight.SemiBold)
    }
}

/** Equal-width choice, so a row of them always lines up and never wraps. */
@Composable
private fun RowScope.Choice(label: String, selected: Boolean, onClick: () -> Unit) {
    val shape = RoundedCornerShape(12.dp)
    Box(
        Modifier.weight(1f).height(38.dp).clip(shape)
            .background(if (selected) MaterialTheme.colorScheme.primary else Color(0x14FFFFFF))
            .border(1.dp, if (selected) Color.Transparent else Color(0x40FFFFFF), shape)
            .clickable { onClick() },
        contentAlignment = Alignment.Center,
    ) {
        Text(
            label, fontSize = 13.sp, maxLines = 1,
            color = if (selected) MaterialTheme.colorScheme.onPrimary else Color.White,
        )
    }
}

/** A row of tabs where the highlight slides to the tapped one. */
@Composable
private fun SlidingSelector(
    labels: List<String>,
    selected: Int,
    highlight: Color,
    selectedText: Color,
    onSelect: (Int) -> Unit,
) {
    val shape = RoundedCornerShape(50)
    BoxWithConstraints(Modifier.fillMaxWidth().clip(shape).background(Color(0x40000000)).padding(4.dp)) {
        val itemWidth = maxWidth / labels.size
        val offset by animateDpAsState(itemWidth * selected, tween(300), label = "selector")
        Box(Modifier.offset { IntOffset(offset.roundToPx(), 0) }.size(itemWidth, 40.dp).clip(shape).background(highlight))
        Row {
            labels.forEachIndexed { index, label ->
                Box(
                    Modifier.size(itemWidth, 40.dp).clip(shape).clickable { onSelect(index) },
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        label, maxLines = 1, fontSize = 13.sp,
                        color = if (index == selected) selectedText else Color.White,
                        fontWeight = if (index == selected) FontWeight.SemiBold else FontWeight.Normal,
                    )
                }
            }
        }
    }
}

@Composable
fun GearIcon(onClick: () -> Unit) {
    val c = Color(0xCCFFFFFF)
    Canvas(Modifier.size(40.dp).clip(RoundedCornerShape(20.dp)).clickable { onClick() }.padding(8.dp)) {
        val r = size.minDimension / 2
        drawCircle(c, r * 0.55f, style = Stroke(4f))
        for (i in 0 until 8) {
            val a = Math.toRadians(i * 45.0)
            drawLine(
                c,
                Offset(center.x + (r * 0.72f) * cos(a).toFloat(), center.y + (r * 0.72f) * sin(a).toFloat()),
                Offset(center.x + r * cos(a).toFloat(), center.y + r * sin(a).toFloat()),
                strokeWidth = 5f, cap = StrokeCap.Round,
            )
        }
    }
}

/** Room left at the bottom of a page so the floating bar never hides the last item. */
private val BarSpace = 88.dp

/** Small floating pill with the two pages; the highlight slides between them. */
@Composable
fun BottomTabs(selected: Int, modifier: Modifier = Modifier, onSelect: (Int) -> Unit) {
    val shape = RoundedCornerShape(50)
    val itemWidth = 104.dp
    val offset by animateDpAsState(if (selected == 0) 0.dp else itemWidth, tween(380), label = "tab-highlight")
    Box(
        modifier.navigationBarsPadding().padding(bottom = 14.dp)
            .then(
                if (isFrosted()) Modifier.frostedGlass(shape)
                else Modifier.clip(shape).background(MaterialTheme.colorScheme.surfaceContainerHigh)
            )
            .padding(5.dp),
    ) {
        Box(Modifier.offset(x = offset).size(itemWidth, 42.dp).clip(shape).background(Color(0x38FFFFFF)))
        Row {
            TabItem("Focus", 0, selected == 0, onSelect, Modifier.size(itemWidth, 42.dp))
            TabItem("Report", 1, selected == 1, onSelect, Modifier.size(itemWidth, 42.dp))
        }
    }
}

@Composable
fun TabItem(
    label: String,
    index: Int,
    selected: Boolean,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val c = if (selected) Color.White else Color(0x99FFFFFF)
    Row(
        modifier.clip(RoundedCornerShape(50)).clickable { onSelect(index) },
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Canvas(Modifier.size(17.dp)) {
            if (index == 0) {
                drawCircle(c, size.minDimension / 2 - 2f, style = Stroke(3.5f))
                drawCircle(c, 3f)
            } else {
                val bw = size.width * 0.22f
                listOf(0.45f, 0.75f, 1f).forEachIndexed { i, f ->
                    drawRoundRect(
                        c, Offset(i * (bw + size.width * 0.12f), size.height * (1 - f)),
                        Size(bw, size.height * f), CornerRadius(3f),
                    )
                }
            }
        }
        Spacer(Modifier.width(7.dp))
        Text(label, color = c, fontSize = 13.sp)
    }
}

/** Phone in the middle, chosen apps on both sides, empty slots as a box with a plus. */
@Composable
fun DockRow(slots: List<AppItem?>, onEdit: () -> Unit) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
        slots.forEachIndexed { i, app ->
            val shape = RoundedCornerShape(16.dp)
            Box(
                Modifier.size(56.dp).clip(shape)
                    .background(if (app != null) Color(0x26FFFFFF) else Color(0x14FFFFFF))
                    .then(if (app == null) Modifier.border(1.dp, Color(0x40FFFFFF), shape) else Modifier)
                    .then(if (i != 2) Modifier.clickable { onEdit() } else Modifier),
                contentAlignment = Alignment.Center,
            ) {
                if (app != null) {
                    val bmp = remember(app.pkg) { app.icon?.let { runCatching { it.toBitmap(96, 96).asImageBitmap() }.getOrNull() } }
                    if (bmp != null) Image(bmp, app.label, Modifier.fillMaxSize().padding(8.dp))
                    else Text(app.label.take(1), fontSize = 20.sp)
                } else {
                    Text("+", fontSize = 22.sp, color = Color(0x80FFFFFF))
                }
            }
        }
    }
}

// ---------------------------------------------------------------- Focus tab

@Composable
fun Home(
    state: HomeState,
    refresh: Int,
    onSettings: () -> Unit,
    onChooseApps: () -> Unit,
    onRequestStart: (startSession: () -> Unit) -> Unit,
    onStarted: () -> Unit,
) {
    val ctx = LocalContext.current
    var confirm by remember { mutableStateOf(false) }
    var stopSeen by remember { mutableIntStateOf(0) }

    // Permission settings are opened externally. MainActivity increments refresh in onResume(),
    // so polling every second here only caused avoidable recompositions while Home was visible.
    val a11yServiceEnabled = remember(refresh) { a11yEnabled(ctx) }
    val a11y = remember(refresh) { a11yServiceEnabled && GuardService.instance != null }
    val battery = remember(refresh) { batteryOk(ctx) }
    val notif = remember(refresh) {
        NotificationManagerCompat.getEnabledListenerPackages(ctx).contains(ctx.packageName)
    }
    // Package-manager lookups and history parsing must not run while switching tabs.
    val homeAppState by produceState(
        initialValue = emptyList<AppItem?>() to 0,
        ctx,
        refresh,
    ) {
        value = withContext(Dispatchers.IO) {
            Apps.dockSlots(ctx) to Apps.effectiveExtras(ctx).size
        }
    }
    val slots = homeAppState.first
    val extras = homeAppState.second
    val today by produceState(initialValue = 0, ctx, refresh) {
        value = withContext(Dispatchers.Default) { Session.todayMinutes(ctx) }
    }
    val stop = remember(refresh, stopSeen) { Diag.unseenStop(ctx) }
    val ready = a11y && notif && battery
    val breakWorks = state.breakOn && Session.hasBreak(state.minutes, state.breakEvery, state.breakLen)

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val tabletLayout = maxWidth >= 600.dp

        if (tabletLayout) {
            // Tablets keep the same vertical reading order as phones, but use the full
            // available page height. No side-by-side columns and no nested scrolling.
            Column(
                Modifier.fillMaxSize().padding(start = 28.dp, end = 28.dp, top = 12.dp, bottom = BarSpace),
                verticalArrangement = Arrangement.spacedBy(8.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                HomeHeader(today, onSettings)
                BoxWithConstraints(
                    Modifier.weight(1f).fillMaxWidth(),
                    contentAlignment = Alignment.Center,
                ) {
                    val dialSize = minOf(maxWidth * 0.58f, maxHeight * 0.92f, 340.dp)
                    Dial(
                        state.minutes,
                        { state.minutes = it },
                        Modifier.size(dialSize),
                    )
                }
                HomeQuickTimePresets(state)
                HomeSetupCards(ctx, stop, { Diag.markSeen(ctx); stopSeen++ }, a11y, a11yServiceEnabled, notif, battery)
                BreakSettingsCard(ctx, state, breakWorks)
                AllowedAppsCard(extras, slots) { Feedback.selection(ctx); onChooseApps() }
                HomeStartButton(ready) { confirm = true }
            }
        } else {
            // Phone layout remains vertically scrollable, with a maximum dial size for
            // larger phones and foldables. Small screens keep their familiar interaction.
            Column(
                Modifier.fillMaxSize().verticalScroll(rememberScrollState())
                    .padding(start = 20.dp, end = 20.dp, top = 20.dp, bottom = BarSpace),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                HomeHeader(today, onSettings)
                HomeSetupCards(ctx, stop, { Diag.markSeen(ctx); stopSeen++ }, a11y, a11yServiceEnabled, notif, battery)
                Dial(
                    state.minutes,
                    { state.minutes = it },
                    Modifier.fillMaxWidth(0.8f).widthIn(max = 360.dp).align(Alignment.CenterHorizontally),
                )
                HomeQuickTimePresets(state)
                BreakSettingsCard(ctx, state, breakWorks)
                AllowedAppsCard(extras, slots) { Feedback.selection(ctx); onChooseApps() }
                HomeStartButton(ready) { confirm = true }
            }
        }
    }

    if (confirm) AlertDialog(
        onDismissRequest = { confirm = false },
        title = { Text("Start ${state.minutes} minutes?") },
        text = {
            Text(
                if (breakWorks) "Break every ${state.breakEvery} min for ${state.breakLen} min. You can't stop it early."
                else "You can't stop it early."
            )
        },
        confirmButton = {
            TextButton({
                confirm = false
                onRequestStart {
                    Session.start(ctx, state.minutes, if (breakWorks) state.breakEvery else 0, state.breakLen)
                    NotificationBlocker.instance?.sweep()
                    onStarted()
                }
            }) { Text("Start") }
        },
        dismissButton = { TextButton({ confirm = false }) { Text("Cancel") } },
    )
}

@Composable
private fun HomeHeader(today: Int, onSettings: () -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text("M Focus", fontSize = 26.sp, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f))
        Text("${today / 60} h ${today % 60} min today", color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.width(6.dp))
        GearIcon(onSettings)
    }
}

@Composable
private fun HomeSetupCards(
    ctx: Context,
    stop: Pair<Long, String>?,
    onStopSeen: () -> Unit,
    a11y: Boolean,
    a11yServiceEnabled: Boolean,
    notif: Boolean,
    battery: Boolean,
) {
    if (stop != null) GlassCard {
        Text("Protection stopped", fontWeight = FontWeight.Medium)
        Text(
            "At ${hhmm(stop.first)}: ${stop.second}. Check battery and autostart settings for M Focus.",
            color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 12.sp,
        )
        TextButton(onStopSeen) { Text("OK") }
    }
    if (!a11y) SetupRow(
        "1. Turn on accessibility",
        if (a11yServiceEnabled) "It stopped. Turn it off and on again." else "Needed to close blocked apps.",
        "Open settings",
    ) { ctx.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
    if (!notif) SetupRow(
        "2. Allow notification access",
        "Needed to hide social notifications.",
        "Open settings",
    ) { ctx.startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)) }
    if (!battery) SetupRow(
        "3. Disable battery optimization",
        "Keeps M Focus running.",
        "Allow",
    ) {
        runCatching {
            ctx.startActivity(
                Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:${ctx.packageName}"))
            )
        }.onFailure {
            runCatching { ctx.startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)) }
        }
    }
}

@Composable
private fun HomeQuickTimePresets(state: HomeState) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        listOf(60 to "1 h", 180 to "3 h", 360 to "6 h", 420 to "7 h").forEach { (minutes, label) ->
            Choice(label, state.minutes == minutes) { state.minutes = minutes }
        }
    }
}

@Composable
private fun BreakSettingsCard(ctx: Context, state: HomeState, breakWorks: Boolean) {
    GlassCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Breaks", fontWeight = FontWeight.Medium)
                Text(
                    if (state.breakOn) "Every ${state.breakEvery} min, ${state.breakLen} min break" else "Off",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Switch(checked = state.breakOn, onCheckedChange = {
                state.breakOn = it
                Session.savePrefBreak(ctx, state.breakOn, state.breakEvery, state.breakLen)
            })
        }
        if (state.breakOn) {
            Text("Break every (min)", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 12.sp)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(30, 45, 60, 90, 120).forEach { value ->
                    Choice("$value", state.breakEvery == value) {
                            state.breakEvery = value
                            Session.savePrefBreak(ctx, state.breakOn, state.breakEvery, state.breakLen)
                        }
                }
            }
            Text("Break length (min)", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 12.sp)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(5, 10, 15, 20).forEach { value ->
                    Choice("$value", state.breakLen == value) {
                            state.breakLen = value
                            Session.savePrefBreak(ctx, state.breakOn, state.breakEvery, state.breakLen)
                        }
                }
            }
            if (!breakWorks) Text(
                "This session is too short for a break.",
                color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 12.sp,
            )
        }
    }
}

@Composable
private fun AllowedAppsCard(extras: Int, slots: List<AppItem?>, onChoose: () -> Unit) {
    GlassCard {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Always allowed", fontWeight = FontWeight.Medium)
                Text("$extras / ${Apps.MAX_EXTRAS} chosen", color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Button(onChoose) { Text("Choose apps") }
        }
        Spacer(Modifier.height(4.dp))
        DockRow(slots, onChoose)
    }
}

@Composable
private fun HomeStartButton(ready: Boolean, onStart: () -> Unit) {
    Button(
        onClick = onStart,
        enabled = ready,
        modifier = Modifier.fillMaxWidth().height(56.dp),
    ) { Text(if (ready) "Start focus session" else "Finish setup first", fontSize = 16.sp) }
}

@Composable
fun SetupRow(title: String, desc: String, button: String, onClick: () -> Unit) {
    GlassCard {
        Text(title, fontWeight = FontWeight.Medium)
        Text(desc, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Button(onClick) { Text(button) }
    }
}

const val MAX_MIN = 480 // 8 hours

/** Clock-style dial: turn it like a minute hand. One full turn = 60 minutes, every minute is selectable.
 *  Every minute gives feedback (vibration and/or a soft click, see Settings). */
@Composable
fun Dial(minutes: Int, onChange: (Int) -> Unit, modifier: Modifier = Modifier) {
    val primary = MaterialTheme.colorScheme.primary
    val track = MaterialTheme.colorScheme.surfaceVariant
    val tickMajor = MaterialTheme.colorScheme.onSurfaceVariant
    val tickMinor = MaterialTheme.colorScheme.outline
    val current by rememberUpdatedState(minutes)
    val ctx = LocalContext.current
    BoxWithConstraints(modifier.aspectRatio(1f), contentAlignment = Alignment.Center) {
        val valueFontSize = (maxWidth.value * 0.19f).coerceIn(32f, 60f).sp
        val unitFontSize = (maxWidth.value * 0.055f).coerceIn(10f, 14f).sp
        Canvas(
            Modifier.fillMaxSize().pointerInput(Unit) {
                var last = 0.0
                var acc = 0.0
                fun angle(p: Offset): Double {
                    val d = p - Offset(size.width / 2f, size.height / 2f)
                    var a = Math.toDegrees(atan2(d.x.toDouble(), -d.y.toDouble()))
                    if (a < 0) a += 360.0
                    return a
                }
                detectDragGestures(onDragStart = { last = angle(it); acc = current.toDouble() }) { change, _ ->
                    val a = angle(change.position)
                    val delta = (a - last + 540.0) % 360.0 - 180.0   // shortest signed turn
                    last = a
                    acc = (acc + delta / 6.0).coerceIn(1.0, MAX_MIN.toDouble())  // 6 degrees = 1 minute
                    val m = Math.round(acc).toInt()
                    if (m != current) {
                        Feedback.tick(ctx)
                        onChange(m)
                    }
                }
            }
        ) {
            val w = size.minDimension * 0.09f
            val r = size.minDimension / 2 - w * 1.8f
            val c = center
            for (i in 0 until 60) {
                val t = Math.toRadians(i * 6.0 - 90)
                val major = i % 5 == 0
                val r1 = r + w * 0.9f
                val r2 = r + w * (if (major) 1.7f else 1.4f)
                drawLine(
                    if (major) tickMajor else tickMinor,
                    Offset(c.x + r1 * cos(t).toFloat(), c.y + r1 * sin(t).toFloat()),
                    Offset(c.x + r2 * cos(t).toFloat(), c.y + r2 * sin(t).toFloat()),
                    strokeWidth = if (major) 4f else 2f,
                    cap = StrokeCap.Round,
                )
            }
            drawCircle(track, r, c, style = Stroke(w))
            val sweep = if (minutes > 0 && minutes % 60 == 0) 360f else (minutes % 60) / 60f * 360f
            drawArc(primary, -90f, sweep, false, Offset(c.x - r, c.y - r), Size(2 * r, 2 * r),
                style = Stroke(w, cap = StrokeCap.Round))
            val ang = Math.toRadians((sweep - 90f).toDouble())
            drawCircle(primary, w * 0.9f,
                Offset(c.x + r * cos(ang).toFloat(), c.y + r * sin(ang).toFloat()))
        }
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(
                if (minutes < 60) "$minutes" else "%d:%02d".format(minutes / 60, minutes % 60),
                fontSize = valueFontSize, fontWeight = FontWeight.Light,
            )
            Text(
                if (minutes < 60) "minutes" else "hours : minutes",
                fontSize = unitFontSize,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

private data class PickerApp(val pkg: String, val label: String, val icon: android.graphics.Bitmap?)

private object AppCatalog {
    @Volatile var cached: List<PickerApp> = emptyList()
    @Volatile var loaded = false

    suspend fun load(ctx: Context): List<PickerApp> = withContext(Dispatchers.IO) {
            val pm = ctx.packageManager
            val launchable = linkedMapOf<String, PickerApp>()
            pm.queryIntentActivities(
                Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0
            ).forEach { resolved ->
                val pkg = resolved.activityInfo.packageName
                if (pkg == ctx.packageName || pkg in Apps.BLOCKED || launchable.containsKey(pkg)) return@forEach
                val label = runCatching { resolved.loadLabel(pm).toString() }.getOrDefault(pkg)
                val icon = runCatching {
                    resolved.loadIcon(pm).toBitmap(80, 80, android.graphics.Bitmap.Config.ARGB_8888)
                }.getOrNull()
                launchable[pkg] = PickerApp(pkg, label, icon)
            }
            Apps.EXTRA_APP_PACKAGE_HINTS.forEach { pkg ->
                if (pkg == ctx.packageName || pkg in Apps.BLOCKED || launchable.containsKey(pkg)) return@forEach
                val appInfo = runCatching { pm.getApplicationInfo(pkg, 0) }.getOrNull() ?: return@forEach
                val label = runCatching { pm.getApplicationLabel(appInfo).toString() }.getOrDefault(pkg)
                val icon = runCatching {
                    pm.getApplicationIcon(pkg).toBitmap(80, 80, android.graphics.Bitmap.Config.ARGB_8888)
                }.getOrNull()
                launchable[pkg] = PickerApp(pkg, label, icon)
            }
            launchable.values.sortedBy { it.label.lowercase(Locale.ROOT) }
            .also { cached = it; loaded = true }
    }
}

/** Full page for picking the apps that stay usable during a session. */
@Composable
fun AllowedAppsScreen(onClose: () -> Unit) {
    val ctx = LocalContext.current
    val apps by produceState(AppCatalog.cached, ctx) { value = AppCatalog.load(ctx) }
    val loading = apps.isEmpty() && !AppCatalog.loaded
    var sel by remember { mutableStateOf(Apps.effectiveExtras(ctx)) }
    var query by remember { mutableStateOf("") }
    var searching by remember { mutableStateOf(false) }
    // Apps that were already chosen come first; the order does not jump while ticking.
    val ordered = remember(apps) { val chosen = Apps.effectiveExtras(ctx); apps.sortedByDescending { it.pkg in chosen } }
    val filtered = remember(ordered, query) {
        if (query.isBlank()) ordered else ordered.filter { it.label.contains(query.trim(), ignoreCase = true) }
    }
    val frosted = isFrosted()
    val cardShape = RoundedCornerShape(26.dp)
    val accent = if (frosted) Color(0xFF6EEBA4) else MaterialTheme.colorScheme.primary
    val ink = Color(0xFF06170F)

    Column(
        Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()
            .padding(horizontal = 20.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            BackArrow(onClose)
            Text(
                "Allowed Apps", Modifier.weight(1f),
                fontSize = 22.sp, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center,
            )
            Canvas(
                Modifier.size(44.dp).clip(RoundedCornerShape(50))
                    .clickable(onClickLabel = "Search") { searching = !searching; if (!searching) query = "" }
                    .padding(11.dp)
            ) {
                val r = size.width * 0.34f
                drawCircle(Color.White, r, Offset(r + 2f, r + 2f), style = Stroke(5f))
                drawLine(Color.White, Offset(r * 1.75f + 2f, r * 1.75f + 2f), Offset(size.width, size.height), 5f, StrokeCap.Round)
            }
        }
        Text(
            "Select apps you want to allow\nwhile Focus Mode is active.",
            Modifier.fillMaxWidth(), textAlign = TextAlign.Center, fontSize = 14.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (searching) OutlinedTextField(
            value = query, onValueChange = { query = it }, singleLine = true,
            modifier = Modifier.fillMaxWidth(), placeholder = { Text("Search apps") },
            shape = RoundedCornerShape(50),
        )

        Box(
            Modifier.weight(1f).fillMaxWidth()
                .then(if (frosted) Modifier.frostedGlass(cardShape) else Modifier.clip(cardShape).background(MaterialTheme.colorScheme.surface)),
        ) {
            if (loading) {
                CircularProgressIndicator(Modifier.align(Alignment.Center))
            } else if (filtered.isEmpty()) {
                Text("No apps found.", Modifier.align(Alignment.Center), color = MaterialTheme.colorScheme.onSurfaceVariant)
            } else {
                LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(horizontal = 16.dp, vertical = 6.dp)) {
                    itemsIndexed(filtered, key = { _, app -> app.pkg }) { index, app ->
                        val checked = app.pkg in sel
                        val usable = checked || sel.size < Apps.MAX_EXTRAS
                        if (index > 0) Box(Modifier.fillMaxWidth().padding(start = 60.dp).height(1.dp).background(Color(0x26FFFFFF)))
                        Row(
                            Modifier.fillMaxWidth()
                                .toggleable(value = checked, enabled = usable, role = Role.Checkbox) {
                                    Feedback.selection(ctx)
                                    sel = if (it) sel + app.pkg else sel - app.pkg
                                }
                                .alpha(if (usable) 1f else 0.45f)
                                .padding(vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Box(
                                Modifier.size(44.dp).clip(RoundedCornerShape(12.dp)).background(Color.White),
                                contentAlignment = Alignment.Center,
                            ) {
                                val bitmap = remember(app.pkg) { app.icon?.asImageBitmap() }
                                if (bitmap != null) Image(bitmap, null, Modifier.fillMaxSize().padding(5.dp))
                                else Text(app.label.take(1).uppercase(), color = ink, fontWeight = FontWeight.SemiBold)
                            }
                            Spacer(Modifier.width(16.dp))
                            Text(app.label, Modifier.weight(1f), fontSize = 16.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Spacer(Modifier.width(8.dp))
                            Canvas(Modifier.size(28.dp)) {
                                val s = size.width
                                if (checked) {
                                    drawCircle(accent)
                                    drawLine(ink, Offset(s * 0.28f, s * 0.52f), Offset(s * 0.44f, s * 0.67f), s * 0.09f, StrokeCap.Round)
                                    drawLine(ink, Offset(s * 0.44f, s * 0.67f), Offset(s * 0.73f, s * 0.36f), s * 0.09f, StrokeCap.Round)
                                } else {
                                    drawCircle(Color(0x99FFFFFF), s / 2 - 2f, style = Stroke(3.5f))
                                }
                            }
                        }
                    }
                }
            }
        }

        Text(
            "${sel.size} / ${Apps.MAX_EXTRAS} selected",
            Modifier.fillMaxWidth(), textAlign = TextAlign.Center, fontSize = 12.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Button(
            onClick = {
                Feedback.selection(ctx)
                Apps.setExtras(ctx, sel)
                onClose()
            },
            modifier = Modifier.fillMaxWidth().height(56.dp),
            shape = RoundedCornerShape(50),
            colors = ButtonDefaults.buttonColors(containerColor = accent, contentColor = ink),
        ) {
            Text("\u2713  Save", fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
        }
    }
}

// ---------------------------------------------------------------- Settings

@Composable
fun SettingsScreen(themeIdx: Int, onTheme: (Int) -> Unit, onAbout: () -> Unit, onBack: () -> Unit) {
    val ctx = LocalContext.current
    val tabletLayout = LocalConfiguration.current.screenWidthDp >= 600
    var haptic by remember { mutableStateOf(AppSettings.haptic(ctx)) }
    var click by remember { mutableStateOf(AppSettings.click(ctx)) }
    var dailyGoal by remember { mutableIntStateOf(AppSettings.dailyGoal(ctx)) }
    val stop = remember { Diag.lastStop(ctx) }
    val crash = remember { Diag.lastCrash(ctx) }
    Column(
        Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()
            .then(if (tabletLayout) Modifier.padding(horizontal = 28.dp, vertical = 12.dp) else Modifier.verticalScroll(rememberScrollState()).padding(20.dp)),
        verticalArrangement = Arrangement.spacedBy(if (tabletLayout) 8.dp else 16.dp),
    ) {
        PageHeader("Settings", onBack)

        GlassCard {
            Text("Appearance", fontWeight = FontWeight.Medium)
            Text("Choose from your original themes and the new appearances.", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 12.sp)
            Palettes.chunked(2).forEach { pair ->
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    pair.forEach { p ->
                        val i = Palettes.indexOf(p)
                        val selected = themeIdx == i
                        Column(
                            Modifier.weight(1f)
                                .clip(RoundedCornerShape(16.dp))
                                .border(
                                    if (selected) 2.dp else 1.dp,
                                    if (selected) MaterialTheme.colorScheme.primary else Color.White.copy(alpha = 0.18f),
                                    RoundedCornerShape(16.dp),
                                )
                                .clickable { Feedback.selection(ctx); onTheme(i) }
                                .padding(7.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Box(
                                Modifier.fillMaxWidth().height(58.dp).clip(RoundedCornerShape(11.dp))
                                    .background(
                                        androidx.compose.ui.graphics.Brush.verticalGradient(
                                            listOf(Color(p.top), Color(p.mid), Color(p.bottom)),
                                        ),
                                    ),
                            ) {
                                if (i == FROSTED_GREEN_INDEX) {
                                    FrostedPreview(Modifier.matchParentSize())
                                }
                                if (selected) {
                                    Text(
                                        "✓",
                                        Modifier.align(Alignment.TopEnd).padding(5.dp)
                                            .clip(RoundedCornerShape(50)).background(MaterialTheme.colorScheme.primary)
                                            .padding(horizontal = 6.dp, vertical = 2.dp),
                                        color = Color(0xFF052015),
                                        fontWeight = FontWeight.Bold,
                                    )
                                }
                            }
                            Text(
                                p.name,
                                fontSize = 11.sp,
                                textAlign = TextAlign.Center,
                                maxLines = 1,
                            )
                        }
                    }
                    if (pair.size == 1) Spacer(Modifier.weight(1f))
                }
            }
        }

        GlassCard {
            Text("Daily focus goal", fontWeight = FontWeight.Medium)
            Text(
                "Used to calculate progress in Day, Week and Month reports.",
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                fontSize = 12.sp,
            )
            Text(fmtHM(dailyGoal), fontSize = 22.sp, fontWeight = FontWeight.Medium)
            Slider(
                value = dailyGoal.toFloat(),
                onValueChange = {
                    val next = ((it / 30f).roundToInt() * 30).coerceIn(30, 480)
                    if (next != dailyGoal) {
                        Feedback.selection(ctx)
                        dailyGoal = next
                    }
                },
                valueRange = 30f..480f,
                steps = 14,
                onValueChangeFinished = { AppSettings.setDailyGoal(ctx, dailyGoal) },
            )
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("30 min", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 11.sp)
                Text("8 hours", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 11.sp)
            }
        }

        GlassCard {
            Text("Feedback", fontWeight = FontWeight.Medium)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Haptic feedback")
                    Text("Light vibration on every minute. The click gets softer.", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 12.sp)
                }
                Switch(checked = haptic, onCheckedChange = { haptic = it; AppSettings.setHaptic(ctx, it) })
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Click sound")
                    Text("Soft click while turning the dial.", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 12.sp)
                }
                Switch(checked = click, onCheckedChange = { click = it; AppSettings.setClick(ctx, it) })
            }
            Text(remember { Feedback.status(ctx) }, color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 11.sp)
            Button({ Feedback.test(ctx) }) { Text("Test vibration and click") }
        }

        if (stop != null || crash != null) GlassCard {
            Text("Diagnostics", fontWeight = FontWeight.Medium)
            if (stop != null) Text("Last protection stop: ${hhmm(stop.first)} (${stop.second})", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 12.sp)
            if (crash != null) SelectionContainer {   // long-press to copy
                Text("Last error: " + crash.lines().take(7).joinToString("\n"), color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 11.sp)
            }
        }

        GlassCard(Modifier.clip(RoundedCornerShape(24.dp)).clickable(onClick = onAbout)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text("About", fontWeight = FontWeight.Medium)
                    Text("App information, author and updates", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 12.sp)
                }
                Text("\u203a", fontSize = 26.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

/** Downloads the public GitHub avatar once and reuses the cached image on later visits. */
private suspend fun loadAuthorAvatar(ctx: Context): android.graphics.Bitmap? = withContext(Dispatchers.IO) {
    val cached = java.io.File(ctx.cacheDir, "author-github-avatar.png")
    runCatching {
        if (!cached.isFile || cached.length() == 0L) {
            val connection = URL("https://avatars.githubusercontent.com/u/143860563?v=4").openConnection().apply {
                connectTimeout = 5000
                readTimeout = 7000
                setRequestProperty("User-Agent", "M-Focus-Android")
            }
            connection.getInputStream().use { input ->
                cached.outputStream().use { output -> input.copyTo(output) }
            }
        }
        BitmapFactory.decodeFile(cached.absolutePath)
    }.getOrNull()
}

@Composable
fun AboutScreen(onBack: () -> Unit) {
    val ctx = LocalContext.current
    val tabletLayout = LocalConfiguration.current.screenWidthDp >= 600
    val appIcon = remember {
        runCatching {
            ctx.packageManager.getApplicationIcon(ctx.packageName).toBitmap(144, 144).asImageBitmap()
        }.getOrNull()
    }
    val authorAvatar by produceState<android.graphics.Bitmap?>(initialValue = null) {
        value = loadAuthorAvatar(ctx)
    }
    var showUpdate by remember { mutableStateOf(false) }

    Column(
        Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()
            .then(if (tabletLayout) Modifier.padding(horizontal = 28.dp, vertical = 12.dp) else Modifier.verticalScroll(rememberScrollState()).padding(20.dp)),
        verticalArrangement = Arrangement.spacedBy(if (tabletLayout) 8.dp else 16.dp),
    ) {
        PageHeader("About", onBack)

        GlassCard {
            if (appIcon != null) {
                Image(appIcon, contentDescription = "M Focus app icon", modifier = Modifier.size(76.dp).align(Alignment.CenterHorizontally))
            }
            Text("M Focus", modifier = Modifier.fillMaxWidth(), textAlign = TextAlign.Center, fontSize = 23.sp, fontWeight = FontWeight.SemiBold)
            Text("Focus with purpose.", modifier = Modifier.fillMaxWidth(), textAlign = TextAlign.Center, color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 13.sp)
        }

        GlassCard {
            Text("App information", fontWeight = FontWeight.Medium)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("App version", color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(versionName(ctx), fontWeight = FontWeight.Medium)
            }
        }

        GlassCard(Modifier.clip(RoundedCornerShape(24.dp)).clickable {
            runCatching { ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://github.com/DeveloperMezba"))) }
        }) {
            Text("Author", fontWeight = FontWeight.Medium)
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                if (authorAvatar != null) {
                    Image(authorAvatar!!.asImageBitmap(), contentDescription = "Author GitHub profile photo", modifier = Modifier.size(58.dp).clip(RoundedCornerShape(29.dp)))
                } else {
                    Box(Modifier.size(58.dp).clip(RoundedCornerShape(29.dp)).background(MaterialTheme.colorScheme.surfaceVariant), contentAlignment = Alignment.Center) {
                        Text("M", fontSize = 23.sp, fontWeight = FontWeight.Medium)
                    }
                }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text("MD Mezba Ul Hoque", fontWeight = FontWeight.Medium)
                    Text("Author & Lead Developer", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 12.sp)
                    Text("@DeveloperMezba · GitHub", color = MaterialTheme.colorScheme.primary, fontSize = 12.sp)
                }
                Text("\u2197", color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }

        GlassCard(Modifier.clip(RoundedCornerShape(24.dp)).clickable { showUpdate = true }) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text("App updates", fontWeight = FontWeight.Medium)
                    Text("Check for the latest version", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 12.sp)
                }
                Text("Version ${versionName(ctx)}", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 12.sp)
            }
        }
    }
    if (showUpdate) UpdateDialog { showUpdate = false }
}

// ---------------------------------------------------------------- Report tab

fun appLabel(ctx: Context, pkg: String): String =
    runCatching { ctx.packageManager.getApplicationLabel(ctx.packageManager.getApplicationInfo(pkg, 0)).toString() }
        .getOrDefault(pkg)

@Composable
fun ReportScreen(refresh: Int, onSettings: () -> Unit) {
    val ctx = LocalContext.current
    val tabletLayout = LocalConfiguration.current.screenWidthDp >= 600
    var reportPage by remember { mutableIntStateOf(0) }
    var period by remember { mutableStateOf("Day") }
    var selectedDate by remember { mutableStateOf(java.time.LocalDate.now()) }

    val start = when (period) {
        "Day" -> selectedDate
        "Week" -> selectedDate.with(java.time.temporal.TemporalAdjusters.previousOrSame(java.time.DayOfWeek.SATURDAY))
        else -> selectedDate.withDayOfMonth(1)
    }
    val end = when (period) {
        "Day" -> start
        "Week" -> start.plusDays(6)
        else -> start.plusMonths(1).minusDays(1)
    }

    // Keep the Strike summary and full Day / Week / Month report as separate calculations.
    val strikeState by produceState<Report?>(initialValue = Session.cachedReport(ctx), refresh) {
        value = withContext(Dispatchers.Default) { Session.buildReport(ctx) }
    }
    // Day, Week and Month are prepared together, so switching between them is instant.
    val periodState by produceState<Map<String, PeriodReport>?>(initialValue = null, refresh, selectedDate) {
        value = withContext(Dispatchers.Default) {
            val weekStart = selectedDate.with(java.time.temporal.TemporalAdjusters.previousOrSame(java.time.DayOfWeek.SATURDAY))
            val monthStart = selectedDate.withDayOfMonth(1)
            mapOf(
                "Day" to Session.buildPeriodReport(ctx, selectedDate, selectedDate),
                "Week" to Session.buildPeriodReport(ctx, weekStart, weekStart.plusDays(6)),
                "Month" to Session.buildPeriodReport(ctx, monthStart, monthStart.plusMonths(1).minusDays(1)),
            )
        }
    }

    val strike = strikeState
    val reports = periodState
    if (strike == null || reports == null) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            CircularProgressIndicator(strokeWidth = 2.dp)
        }
        return
    }

    val goal = AppSettings.dailyGoal(ctx)
    val periodLabel = when (period) {
        "Day" -> selectedDate.format(java.time.format.DateTimeFormatter.ofPattern("EEE, d MMM yyyy", Locale.ENGLISH))
        "Week" -> "${start.format(java.time.format.DateTimeFormatter.ofPattern("d MMM", Locale.ENGLISH))} – ${end.format(java.time.format.DateTimeFormatter.ofPattern("d MMM yyyy", Locale.ENGLISH))}"
        else -> start.format(java.time.format.DateTimeFormatter.ofPattern("MMMM yyyy", Locale.ENGLISH))
    }
    val previous = {
        selectedDate = when (period) {
            "Day" -> selectedDate.minusDays(1)
            "Week" -> selectedDate.minusWeeks(1)
            else -> selectedDate.minusMonths(1)
        }
    }
    val next = {
        selectedDate = when (period) {
            "Day" -> selectedDate.plusDays(1)
            "Week" -> selectedDate.plusWeeks(1)
            else -> selectedDate.plusMonths(1)
        }
    }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(
            start = if (tabletLayout) 28.dp else 20.dp,
            end = if (tabletLayout) 28.dp else 20.dp,
            top = if (tabletLayout) 12.dp else 20.dp,
            bottom = BarSpace,
        ),
        verticalArrangement = Arrangement.spacedBy(if (tabletLayout) 10.dp else 14.dp),
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("Reports", fontSize = 26.sp, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f))
            GearIcon(onSettings)
        }

        SlidingSelector(
            listOf("Strike", "Daily Progress"), reportPage,
            MaterialTheme.colorScheme.primary, MaterialTheme.colorScheme.onPrimary,
        ) { Feedback.selection(ctx); reportPage = it }

        // Strike <-> Daily Progress: the new page glides in from its side.
        PageEnter(reportPage, fromSide = true, gap = if (tabletLayout) 10.dp else 14.dp) { page ->
        if (page == 0) {
            val data = strike
            val strikeColor = MaterialTheme.colorScheme.primary
            val goalFraction = (data.todayFocus.toFloat() / goal.coerceAtLeast(1)).coerceIn(0f, 1f)
            val strikeProgress = remember { Animatable(0f) }
            LaunchedEffect(goalFraction) { strikeProgress.animateTo(goalFraction, tween(700)) }
            GlassCard {
                Column(
                    Modifier.fillMaxWidth().padding(vertical = 4.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(5.dp),
                ) {
                    Box(Modifier.size(if (tabletLayout) 190.dp else 208.dp), contentAlignment = Alignment.Center) {
                        Canvas(Modifier.fillMaxSize()) {
                            val strokeWidth = size.minDimension * 0.075f
                            val inset = strokeWidth / 2f
                            val arcSize = Size(size.width - strokeWidth, size.height - strokeWidth)
                            drawArc(
                                Color.White.copy(alpha = 0.15f),
                                -90f, 360f, false,
                                Offset(inset, inset), arcSize,
                                style = Stroke(strokeWidth, cap = StrokeCap.Round),
                            )
                            // A round cap would leave a dot at 0%, so draw nothing then.
                            if (strikeProgress.value > 0f) drawArc(
                                strikeColor,
                                -90f, 360f * strikeProgress.value, false,
                                Offset(inset, inset), arcSize,
                                style = Stroke(strokeWidth, cap = StrokeCap.Round),
                            )
                        }
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Text("🏆", fontSize = 27.sp)
                            Text("${data.streak}", fontSize = 42.sp, fontWeight = FontWeight.Medium)
                            Text("Strikes", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 13.sp)
                        }
                    }
                    Text(
                        if (data.todayFocus >= goal) "Today's goal completed"
                        else "${(goalFraction * 100).toInt()}% of today's ${fmtHM(goal)} goal",
                        color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 13.sp,
                    )
                }
            }

            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                StatCard("Today", fmtHM(data.todayFocus), Modifier.weight(1f))
                StatCard("Last 7 days", fmtHM(data.weekFocus), Modifier.weight(1f))
            }
            GlassCard {
                Text("Last 7 days", fontWeight = FontWeight.Medium)
                WeekChart(data.days)
            }
        } else {
            // Full historical report controls remain available within Daily Progress.
            val periods = listOf("Day", "Week", "Month")
            SlidingSelector(
                periods, periods.indexOf(period),
                MaterialTheme.colorScheme.primary, MaterialTheme.colorScheme.onPrimary,
            ) { Feedback.selection(ctx); period = periods[it] }

            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = previous, contentPadding = PaddingValues(horizontal = 6.dp)) {
                    Text("‹", fontSize = 24.sp)
                }
                Text(
                    periodLabel,
                    Modifier.weight(1f),
                    textAlign = TextAlign.Center,
                    maxLines = 1,
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                TextButton(onClick = next, contentPadding = PaddingValues(horizontal = 6.dp)) {
                    Text("›", fontSize = 24.sp)
                }
            }

            // Day / Week / Month: a short rise and fade.
            PageEnter(period, fromSide = false, gap = if (tabletLayout) 10.dp else 14.dp) { shownPeriod ->
            val report = reports.getValue(shownPeriod)
            when (shownPeriod) {
                "Day" -> {
                    val focus = report.days.firstOrNull()?.focusMin ?: 0
                    GlassCard {
                        Text("Daily progress", color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text(fmtHM(focus), fontSize = 34.sp, fontWeight = FontWeight.Light)
                        Text("of ${fmtHM(goal)} goal", color = MaterialTheme.colorScheme.onSurfaceVariant)
                        LinearProgressIndicator(
                            progress = { (focus.toFloat() / goal).coerceIn(0f, 1f) },
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Text(
                            if (focus >= goal) "Daily goal completed ✓"
                            else "${fmtHM((goal - focus).coerceAtLeast(0))} left to reach your goal",
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            fontSize = 12.sp,
                        )
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        StatCard("Sessions", "${report.sessions}", Modifier.weight(1f))
                        StatCard("Attempts", "${report.attemptsTotal}", Modifier.weight(1f))
                    }
                    AttemptedAppsCard(ctx, report.attempts, report.attemptsTotal)
                }
                "Week" -> {
                    val weeklyGoal = goal * report.days.size
                    GlassCard {
                        Text("Weekly focus", color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text(fmtHM(report.totalFocus), fontSize = 34.sp, fontWeight = FontWeight.Light)
                        Text("Goal: ${fmtHM(weeklyGoal)}", color = MaterialTheme.colorScheme.onSurfaceVariant)
                        LinearProgressIndicator(
                            progress = { if (weeklyGoal == 0) 0f else (report.totalFocus.toFloat() / weeklyGoal).coerceIn(0f, 1f) },
                            modifier = Modifier.fillMaxWidth(),
                        )
                        WeekChart(report.days)
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        StatCard("Sessions", "${report.sessions}", Modifier.weight(1f))
                        StatCard("Attempts", "${report.attemptsTotal}", Modifier.weight(1f))
                    }
                    AttemptedAppsCard(ctx, report.attempts, report.attemptsTotal)
                }
                else -> {
                    val completedDays = report.days.count { it.focusMin >= goal }
                    val bestDay = report.days.maxByOrNull { it.focusMin }
                    val monthlyGoal = goal * report.days.size
                    var longestStreak = 0
                    var runningStreak = 0
                    report.days.forEach { day ->
                        if (day.focusMin >= goal) {
                            runningStreak++
                            longestStreak = maxOf(longestStreak, runningStreak)
                        } else {
                            runningStreak = 0
                        }
                    }
                    GlassCard {
                        Text("Monthly focus", color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text(fmtHM(report.totalFocus), fontSize = 34.sp, fontWeight = FontWeight.Light)
                        Text("Goal: ${fmtHM(monthlyGoal)}", color = MaterialTheme.colorScheme.onSurfaceVariant)
                        LinearProgressIndicator(
                            progress = { if (monthlyGoal == 0) 0f else (report.totalFocus.toFloat() / monthlyGoal).coerceIn(0f, 1f) },
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        StatCard("Goal days", "$completedDays", Modifier.weight(1f))
                        StatCard("Best day", bestDay?.let { fmtHM(it.focusMin) } ?: "0 min", Modifier.weight(1f))
                        StatCard("Best streak", "$longestStreak", Modifier.weight(1f))
                    }
                    GlassCard {
                        Text("Monthly calendar", fontWeight = FontWeight.Medium)
                        MonthCalendar(report.days, goal)
                        Text(
                            "Filled with ✓ = daily goal reached · faint = partly done",
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            fontSize = 11.sp,
                        )
                    }
                    GlassCard {
                        Text("Weekly breakdown", fontWeight = FontWeight.Medium)
                        MonthWeekBars(report.days)
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        StatCard("Sessions", "${report.sessions}", Modifier.weight(1f))
                        StatCard("Attempts", "${report.attemptsTotal}", Modifier.weight(1f))
                    }
                    AttemptedAppsCard(ctx, report.attempts, report.attemptsTotal)
                }
            }
            }
        }
        }
    }
}

/**
 * Animates only the page that is coming in. The old page is dropped at once, so the two never
 * overlap or stretch the screen, and a quick second tap takes effect immediately.
 */
@Composable
private fun <T : Any> PageEnter(
    target: T,
    fromSide: Boolean,
    gap: androidx.compose.ui.unit.Dp,
    content: @Composable ColumnScope.(T) -> Unit,
) {
    var previous by remember { mutableStateOf(target) }
    var direction by remember { mutableIntStateOf(1) }
    val progress = remember { Animatable(1f) }
    LaunchedEffect(target) {
        if (target == previous) return@LaunchedEffect
        direction = if (target.toString() == "0") -1 else 1
        previous = target
        progress.snapTo(0f)
        progress.animateTo(1f, tween(200))
    }
    key(target) {
        Column(
            Modifier.fillMaxWidth().graphicsLayer {
                // On the very first frame the effect has not run yet: keep the new page hidden.
                val p = if (target == previous) progress.value else 0f
                alpha = p
                if (fromSide) translationX = (1f - p) * direction * 48.dp.toPx()
                else translationY = (1f - p) * 16.dp.toPx()
            },
            verticalArrangement = Arrangement.spacedBy(gap),
        ) { content(target) }
    }
}

@Composable
private fun AttemptedAppsCard(ctx: Context, attempts: List<Pair<String, Int>>, total: Int) {
    GlassCard {
        Text("Attempts", color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (total == 0) {
            Text("No app or website attempts recorded. Nice focus!", fontSize = 16.sp)
        } else {
            Text("$total attempts", fontSize = 18.sp)
            attempts.take(5).forEach { (key, count) ->
                val label = if (key.startsWith("website:")) key.removePrefix("website:") else appLabel(ctx, key)
                Row(Modifier.fillMaxWidth()) {
                    Text(
                        label,
                        Modifier.weight(1f),
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text("$count", color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
                }
            }
        }
    }
}

@Composable
private fun MonthCalendar(days: List<DayStat>, goal: Int) {
    if (days.isEmpty()) return
    val first = days.first().date
    val offset = (first.dayOfWeek.value + 1) % 7 // Saturday is the first day of the week.
    val cells: List<DayStat?> = List(offset) { null } + days.map { it }
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(Modifier.fillMaxWidth()) {
            listOf("Sat", "Sun", "Mon", "Tue", "Wed", "Thu", "Fri").forEach {
                Text(it, Modifier.weight(1f), textAlign = TextAlign.Center, fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        cells.chunked(7).forEach { week ->
            Row(Modifier.fillMaxWidth()) {
                week.forEach { day ->
                    val done = day != null && day.focusMin >= goal
                    val partial = if (day == null || goal <= 0) 0f else (day.focusMin.toFloat() / goal).coerceIn(0f, 1f)
                    // Finished day: solid theme colour with dark text. Otherwise: faint fill with white text.
                    val fill = when {
                        done -> MaterialTheme.colorScheme.primary
                        partial > 0f -> MaterialTheme.colorScheme.primary.copy(alpha = 0.14f + 0.16f * partial)
                        else -> Color.White.copy(alpha = 0.07f)
                    }
                    val ink = if (done) MaterialTheme.colorScheme.onPrimary else Color.White
                    Box(
                        Modifier.weight(1f).padding(2.dp).height(44.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(fill),
                        contentAlignment = Alignment.Center,
                    ) {
                        if (day != null) {
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                Text(
                                    "${day.date.dayOfMonth}", color = ink, fontSize = 13.sp, lineHeight = 15.sp,
                                    fontWeight = if (done) FontWeight.Bold else FontWeight.Normal,
                                )
                                if (done) Canvas(Modifier.padding(top = 3.dp).size(width = 13.dp, height = 9.dp)) {
                                    val stroke = 2.dp.toPx()
                                    val corner = Offset(size.width * 0.38f, size.height - stroke / 2)
                                    drawLine(ink, Offset(stroke / 2, size.height * 0.5f), corner, stroke, StrokeCap.Round)
                                    drawLine(ink, corner, Offset(size.width - stroke / 2, stroke / 2), stroke, StrokeCap.Round)
                                }
                            }
                        }
                    }
                }
                repeat(7 - week.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}

@Composable
private fun MonthWeekBars(days: List<DayStat>) {
    if (days.isEmpty()) return
    val first = days.first().date
    val offset = (first.dayOfWeek.value + 1) % 7
    val cells: List<DayStat?> = List(offset) { null } + days.map { it }
    val totals = cells.chunked(7).map { week -> week.filterNotNull().sumOf { it.focusMin } }
    val maxValue = maxOf(1, totals.maxOrNull() ?: 0)
    totals.forEachIndexed { index, total ->
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("W${index + 1}", modifier = Modifier.width(24.dp), fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            LinearProgressIndicator(
                progress = { total.toFloat() / maxValue },
                modifier = Modifier.weight(1f),
            )
            Text(fmtHM(total), fontSize = 11.sp)
        }
    }
}

@Composable
fun StatCard(title: String, value: String, modifier: Modifier = Modifier) {
    GlassCard(modifier) {
        Text(
            title,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            fontSize = 11.sp,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            value,
            fontSize = 16.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
fun WeekChart(days: List<DayStat>) {
    if (days.isEmpty()) return
    val maxMin = maxOf(60, days.maxOf { it.focusMin })
    val dim = Color(0x22FFFFFF)
    val barColor = MaterialTheme.colorScheme.primary
    Column {
        Canvas(Modifier.fillMaxWidth().height(if (LocalConfiguration.current.screenWidthDp >= 600) 72.dp else 110.dp)) {
            val slot = size.width / days.size
            val bw = slot * 0.5f
            days.forEachIndexed { i, d ->
                val x = i * slot + (slot - bw) / 2
                drawRoundRect(dim, Offset(x, 0f), Size(bw, size.height), CornerRadius(bw / 2))
                if (d.focusMin > 0) {
                    val h = maxOf(size.height * d.focusMin / maxMin, bw)
                    drawRoundRect(
                        if (i == days.lastIndex) barColor else barColor.copy(alpha = 0.72f),
                        Offset(x, size.height - h), Size(bw, h), CornerRadius(bw / 2),
                    )
                }
            }
        }
        Row(Modifier.fillMaxWidth()) {
            days.forEach {
                Text(
                    it.date.dayOfWeek.getDisplayName(java.time.format.TextStyle.SHORT, java.util.Locale.ENGLISH),
                    Modifier.weight(1f), textAlign = TextAlign.Center, fontSize = 11.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

// ---------------------------------------------------------------- App update

sealed class UpdateUi {
    object Checking : UpdateUi()
    object NoInternet : UpdateUi()
    data class UpToDate(val version: String) : UpdateUi()
    data class Available(val info: UpdateInfo) : UpdateUi()
    data class Downloading(val pct: Int) : UpdateUi()
    data class Ready(val file: java.io.File) : UpdateUi()
    data class Failed(val message: String) : UpdateUi()
}

/** Checks GitHub when opened. "Update" (bottom right) downloads, then "Install" opens the Android installer. */
@Composable
fun UpdateDialog(onClose: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var ui by remember { mutableStateOf<UpdateUi>(UpdateUi.Checking) }
    var job by remember { mutableStateOf<Job?>(null) }

    LaunchedEffect(Unit) {
        ui = withContext(Dispatchers.IO) {
            when (val r = Updater.check(ctx)) {
                is UpdateResult.NoInternet -> UpdateUi.NoInternet
                is UpdateResult.UpToDate -> UpdateUi.UpToDate(r.version)
                is UpdateResult.Available -> UpdateUi.Available(r.info)
                is UpdateResult.Failed -> UpdateUi.Failed(r.message)
            }
        }
    }

    val startDownload: (UpdateInfo) -> Unit = { info ->
        job = scope.launch {
            ui = UpdateUi.Downloading(0)
            val result = withContext(Dispatchers.IO) {
                runCatching { Updater.download(ctx, info, { p -> ui = UpdateUi.Downloading(p) }, { !isActive }) }
            }
            val file = result.getOrNull()
            ui = when {
                file != null -> UpdateUi.Ready(file)
                result.exceptionOrNull()?.message == "No internet connection" -> UpdateUi.NoInternet
                else -> UpdateUi.Failed(result.exceptionOrNull()?.message ?: "Download failed. Please try again.")
            }
        }
    }

    val doInstall: (java.io.File) -> Unit = { file ->
        if (!Updater.canInstall(ctx)) {
            Toast.makeText(ctx, "Allow \"Install unknown apps\" for M Focus, then tap Install again.", Toast.LENGTH_LONG).show()
            runCatching { Updater.openInstallPermission(ctx) }
        } else {
            runCatching { Updater.install(ctx, file) }
                .onFailure { ui = UpdateUi.Failed("Could not open the installer.") }
        }
    }

    AlertDialog(
        onDismissRequest = { job?.cancel(); onClose() },
        title = { Text("App update") },
        text = {
            when (val s = ui) {
                is UpdateUi.Checking -> Row(verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                    Spacer(Modifier.width(12.dp))
                    Text("Checking for update\u2026")
                }
                is UpdateUi.NoInternet -> Text("No internet connection")
                is UpdateUi.UpToDate -> Text("You have the latest version (v${s.version}).")
                is UpdateUi.Available -> Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Update is available", fontWeight = FontWeight.Medium)
                    Text("New version v${s.info.version}  (you have v${versionName(ctx)})")
                    if (s.info.size > 0) Text(
                        "Size: " + "%.1f".format(s.info.size / 1048576.0) + " MB",
                        color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 12.sp,
                    )
                    if (s.info.notes.isNotBlank()) Text(
                        s.info.notes.take(300),
                        color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 12.sp,
                    )
                }
                is UpdateUi.Downloading -> Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Downloading\u2026 ${s.pct}%")
                    LinearProgressIndicator(progress = { s.pct / 100f }, modifier = Modifier.fillMaxWidth())
                }
                is UpdateUi.Ready -> Text("Downloaded. Tap Install to update.")
                is UpdateUi.Failed -> Text(s.message)
            }
        },
        confirmButton = {
            when (val s = ui) {
                is UpdateUi.Available -> TextButton({ startDownload(s.info) }) { Text("Update") }
                is UpdateUi.Ready -> TextButton({ doInstall(s.file) }) { Text("Install") }
                is UpdateUi.Checking, is UpdateUi.Downloading -> {}
                else -> TextButton(onClose) { Text("OK") }
            }
        },
        dismissButton = {
            when (ui) {
                is UpdateUi.Available, is UpdateUi.Ready -> TextButton(onClose) { Text("Close") }
                is UpdateUi.Downloading -> TextButton({ job?.cancel(); onClose() }) { Text("Cancel") }
                else -> {}
            }
        },
    )
}
