package tv.overhead.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.*
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.*
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import android.os.SystemClock
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import tv.overhead.FindState
import tv.overhead.SearchState
import tv.overhead.SightState
import tv.overhead.SkyState
import tv.overhead.Watch
import tv.overhead.data.Area
import tv.overhead.data.*
import tv.overhead.model.Aircraft
import tv.overhead.model.Geo
import tv.overhead.model.Track

@Composable
fun Root(
    prefs: Prefs, sky: SkyState, search: SearchState, update: ((Prefs) -> Prefs) -> Unit,
    onDevice: () -> Unit, onSearch: (String) -> Unit, onPick: (Place) -> Unit,
    updates: UpdateState = UpdateState.Unknown, onUpdate: () -> Unit = {}, onWatch: (Watch?) -> Unit = {},
    find: FindState = FindState.Idle, onFind: (String) -> Unit = {}, onFound: (Aircraft) -> Unit = {},
    logbook: Logbook? = null, onLogbook: () -> Unit = {}, onScreensaver: () -> Boolean = { false }, idle: Boolean = false,
    picks: List<Pick> = emptyList(), onChoose: (Pick) -> Unit = {},
    sight: SightState? = null, onSight: (String) -> Unit = {}, onArea: (Area?) -> Unit = {},
) {
    if (Ink.theme != prefs.theme) Ink.theme = prefs.theme
    var settingUp by remember { mutableStateOf(!prefs.ready) }
    if (idle && !prefs.ready) {
        Box(Modifier.fillMaxSize().background(Ink.black), Alignment.Center) { Label("Open Overhead and choose a location first", Type.body, color = Ink.dim) }
    } else if (settingUp) {
        BackHandler(enabled = prefs.ready) { settingUp = false }
        Setup(search, onDevice, onSearch, { onPick(it); settingUp = false }, { update { it.copy(demo = true) }; settingUp = false })
    } else {
        Displays(prefs, sky, update, { settingUp = true }, updates, onUpdate, onWatch, find, onFind, onFound, logbook, onLogbook, onScreensaver, idle, picks, onChoose, sight, onSight, onArea)
    }
}

private const val HOLD_MS = 700L

@Composable
private fun Displays(
    prefs: Prefs, sky: SkyState, update: ((Prefs) -> Prefs) -> Unit, changePlace: () -> Unit, updates: UpdateState, onUpdate: () -> Unit,
    onWatch: (Watch?) -> Unit, find: FindState, onFind: (String) -> Unit, onFound: (Aircraft) -> Unit,
    logbook: Logbook?, onLogbook: () -> Unit, onScreensaver: () -> Boolean, idle: Boolean, picks: List<Pick>, onChoose: (Pick) -> Unit,
    sight: SightState?, onSight: (String) -> Unit, onArea: (Area?) -> Unit,
) {
    // The aircraft chosen with up and down, and whether the map is following it.
    var chosen by remember { mutableStateOf<String?>(null) }
    var chosenName by remember { mutableStateOf("") }
    var follow by remember { mutableStateOf(false) }
    var whole by remember { mutableStateOf(false) }
    var book by remember { mutableStateOf<BookPage?>(null) }
    var bookRow by remember { mutableIntStateOf(0) }
    /** On the page of types: whether the choice is in the right-hand list, and whether it is opened. */
    var bookRight by remember { mutableStateOf(false) }
    var bookOpen by remember { mutableStateOf(false) }
    var finding by remember { mutableStateOf(false) }
    var cameFrom by remember { mutableStateOf<Mode?>(null) }
    var order by remember { mutableStateOf(emptyList<String>()) }
    var steppedAt by remember { mutableLongStateOf(Long.MIN_VALUE / 2) }
    val following = follow && chosen != null && prefs.mode == Mode.MAP
    val scene = Scene(sky, prefs, chosen, following, following && whole, order)
    val focus = remember { FocusRequester() }
    var menu by remember { mutableStateOf(false) }
    var page by remember { mutableStateOf(Page.MAIN) }
    var selected by remember { mutableIntStateOf(0) }
    var resetting by remember { mutableStateOf(false) }
    var presses by remember { mutableIntStateOf(0) }
    var strip by remember { mutableStateOf(!idle) }
    /** What the strip says instead of the list of displays. */
    var hint by remember { mutableStateOf<String?>(null) }
    var leaving by remember { mutableStateOf(false) }
    fun say(text: String?) { hint = text; leaving = false; presses++ }
    fun go(to: Page) {
        // Going back lands on the line that led here.
        selected = if (to == Page.MAIN && page != Page.MAIN) mainMenu(prefs, update, go = {}).indexOfFirst { it.page == page } else 0
        page = to
        resetting = false
    }
    val items = when (page) {
        Page.MAIN -> mainMenu(prefs, update, { menu = false; finding = true; onFind("") }, { menu = false; book = BookPage.SUMMARY; bookRow = 0; onLogbook() }, ::go) + versionItem(updates, onUpdate)
        Page.GENERAL -> pageItems(page, prefs, update) + generalItems(prefs, update, changePlace, resetting, {
            if (!onScreensaver()) { menu = false; say("This TV hides its screensaver settings. The README explains another way.") }
        }) {
            if (resetting) update { it.reset(Settings.defaultUnits()) }
            resetting = !resetting
        }
        else -> pageItems(page, prefs, update)
    }

    LaunchedEffect(finding) { if (!finding) focus.requestFocus() }
    LaunchedEffect(presses) { if (idle && presses == 0) return@LaunchedEffect; strip = true; delay(if (leaving) 3000 else 4500); strip = false; leaving = false }
    LaunchedEffect(prefs.mode) { if (prefs.mode != Mode.MAP) follow = false }
    LaunchedEffect(chosen, following) { onWatch(chosen?.let { Watch(it, following) }) }
    val latest by rememberUpdatedState(scene)
    LaunchedEffect(Unit) {
        while (true) {
            val now = SystemClock.elapsedRealtime()
            if (now - steppedAt > 5_000) order = latest.near(now).map { it.aircraft.hex }
            delay(5_000)
        }
    }
    LaunchedEffect(sky.tracks, chosen) {
        // It is kept while it is quiet, so this only happens when the place or the kind of traffic changes.
        if (chosen != null && chosen !in sky.tracks) {
            delay(1000)
            chosen = null
            follow = false
            say("$chosenName is no longer here")
        }
    }
    var quiet by remember(chosen) { mutableStateOf(false) }
    val heardAt = sky.tracks[chosen]?.aircraft?.positionAt
    LaunchedEffect(chosen, heardAt) {
        if (heardAt == null) return@LaunchedEffect
        val left = heardAt + Track.SILENT_MS - SystemClock.elapsedRealtime()
        if (left > 0) {
            if (quiet) say("$chosenName is back")
            quiet = false
            delay(left)
        }
        if (!quiet) say(if (sky.landed == chosen) "$chosenName is on the ground" else "Lost the signal from $chosenName. Still listening for it.")
        quiet = true
    }
    LaunchedEffect(prefs.rotateMinutes, presses, menu, following, book) {
        while (prefs.rotateMinutes > 0 && !menu && !following && book == null) {
            delay(prefs.rotateMinutes * 60_000L)
            update { it.copy(mode = it.nextInRotation() ?: it.mode) }
        }
    }
    fun release() {
        val back = cameFrom
        if (following && back != null) update { it.copy(mode = back) }
        chosen = null
        follow = false
        say(null)
        strip = false
    }
    /** Also gives up on anything still being looked for. */
    fun closeFind() { finding = false; onFind("") }

    fun sayWhat() = say(
        when {
            !follow -> "OK follows $chosenName on the map. Back, or holding OK, clears the selection."
            !whole -> "OK: whole flight. Hold OK: stop following."
            else -> "OK: closer view. Hold OK: stop following."
        },
    )

    // Once leaving, the next press goes to Android, which closes the app.
    if (!idle) BackHandler(enabled = book != null || menu || finding || chosen != null || !leaving) {
        when {
            bookOpen -> bookOpen = false
            book != null -> book = null
            finding -> closeFind()
            menu -> if (page == Page.MAIN) menu = false else go(Page.MAIN)
            following && whole -> { whole = false; sayWhat() }
            chosen != null -> release()
            else -> { say("Press Back again to leave Overhead"); leaving = true }
        }
    }

    val scope = rememberCoroutineScope()
    // While OK is down on a selection. Holding it lets go, for remotes without Back, and not all of them repeat the key.
    var holding by remember { mutableStateOf<Job?>(null) }

    fun okOnSelection() {
        when {
            !following -> { cameFrom = prefs.mode.takeIf { it != Mode.MAP }; follow = true; whole = false; update { it.copy(mode = Mode.MAP) } }
            else -> whole = !whole
        }
        sayWhat()
    }

    fun step(by: Int) {
        val now = SystemClock.elapsedRealtime()
        val list = scene.listed(now).filter { prefs.mode != Mode.SKY || it.elevation > 0 }
        if (list.isEmpty()) return
        // The first press picks the nearest, whichever way it was, except where that one is already shown on its
        // own. After that the list goes round.
        val at = list.indexOfFirst { it.aircraft.hex == chosen }.let { if (it < 0 && prefs.mode == Mode.SPOTLIGHT) 0 else it }
        val a = list[if (at < 0) 0 else Math.floorMod(at + by, list.size)].aircraft
        chosen = a.hex
        chosenName = a.label
        order = list.map { it.aircraft.hex }
        steppedAt = now
        sayWhat()
    }

    fun onKey(e: KeyEvent): Boolean {
        val dx = when (e.key) { Key.DirectionLeft -> -1; Key.DirectionRight -> 1; else -> 0 }
        val dy = when (e.key) { Key.DirectionUp -> -1; Key.DirectionDown -> 1; else -> 0 }
        val ok = e.key == Key.DirectionCenter || e.key == Key.Enter || e.key == Key.NumPadEnter || e.key == Key.ButtonA
        val open = e.key == Key.Menu
        if (finding) return false
        if (dx == 0 && dy == 0 && !ok && !open) return false
        if (ok && e.type == KeyEventType.KeyUp) {
            val short = holding?.isActive == true
            holding?.cancel()
            holding = null
            if (short && chosen != null) okOnSelection()
        }
        if (e.type != KeyEventType.KeyDown) return true
        if ((ok || open) && e.nativeKeyEvent.repeatCount > 0) return true
        if (book == BookPage.TYPES && !open) {
            val list = (if (bookRight) logbook?.rarest else logbook?.commonest).orEmpty()
            when {
                ok -> if (bookOpen) bookOpen = false else list.getOrNull(bookRow)?.let { bookOpen = true; onSight(it.type) } ?: run { book = null }
                dy != 0 -> {
                    val to = (bookRow + dy).coerceIn(0, maxOf(0, list.lastIndex))
                    if (to != bookRow && bookOpen) onSight(list[to].type)
                    bookRow = to
                }
                bookOpen -> {}
                bookRight != dx > 0 -> { bookRight = dx > 0; bookRow = 0 }
                else -> { book = if (dx > 0) BookPage.LATEST else BookPage.SUMMARY; bookRow = 0 }
            }
            return true
        }
        book?.let {
            // OK closes it too, for remotes without Back.
            if (ok || open) { book = null; bookOpen = false; return true }
            if (dx != 0) { book = BookPage.entries[Math.floorMod(it.ordinal + dx, BookPage.entries.size)]; bookRow = 0; bookRight = dx < 0 }
            if (it == BookPage.LATEST) bookRow = (bookRow + dy * (LATEST_ROWS - 1)).coerceIn(0, maxOf(0, (logbook?.latest?.size ?: 0) - LATEST_ROWS))
            return true
        }
        if (menu) {
            val item = items[selected.coerceAtMost(items.lastIndex)]
            when {
                open -> menu = false
                dy != 0 -> { selected = (selected + dy).coerceIn(0, items.lastIndex); resetting = false }
                dx > 0 && item.page != null -> item.open?.invoke()
                dx != 0 -> item.change?.invoke(dx)
                item.open != null -> item.open.invoke()
                else -> item.change?.invoke(1)
            }
            return true
        }
        when {
            ok && chosen != null -> { holding?.cancel(); holding = scope.launch { delay(HOLD_MS); release() } }
            ok || open -> { say(null); menu = true; page = Page.MAIN; selected = 0; resetting = false }
            dx != 0 -> { say(null); update { it.copy(mode = Mode.entries[Math.floorMod(it.mode.ordinal + dx, Mode.entries.size)]) } }
            else -> step(dy)
        }
        return true
    }

    // Move everything by a few pixels each minute so a TV left on all day does not burn in.
    val minute by rememberNow(60_000)
    val k = (minute / 60_000).toInt()
    val shift = IntOffset(listOf(0, 3, 6, 3, 0, -3, -6, -3)[k % 8], listOf(0, 3, 0, -3)[k % 4])

    Box(Modifier.fillMaxSize().background(Ink.black).focusRequester(focus).focusable().onKeyEvent(::onKey)) {
        Box(Modifier.fillMaxSize().offset { shift }) {
            AnimatedContent(prefs.mode, transitionSpec = { fadeIn(tween(350)) togetherWith fadeOut(tween(200)) }, label = "display") { mode ->
                when (mode) {
                    Mode.RADAR -> RadarScreen(scene)
                    Mode.MAP -> MapScreen(scene, onArea)
                    Mode.SKY -> SkyScreen(scene)
                    Mode.SPOTLIGHT -> SpotlightScreen(scene)
                    Mode.BOARD -> BoardScreen(scene)
                }
            }
            StatusBar(scene, Modifier.align(Alignment.TopCenter))
        }
        if (prefs.dimAfterDark) {
            val dark = remember(scene.home, minute) { Geo.sunElevation(scene.home.position, System.currentTimeMillis()) < -4 }
            if (dark) Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.5f)))
        }
        AnimatedVisibility(strip && !menu, Modifier.align(Alignment.BottomCenter).padding(bottom = SafeY), enter = fadeIn(), exit = fadeOut()) {
            hint?.let { Hint(it) } ?: ModeStrip(prefs.mode, chosen != null, (updates as? UpdateState.Available)?.release)
        }
        AnimatedVisibility(menu, Modifier.align(Alignment.CenterEnd), enter = slideInHorizontally(tween(220)) { it }, exit = slideOutHorizontally(tween(180)) { it }) {
            Menu(page, items, selected.coerceAtMost(items.lastIndex))
        }
        book?.let { LogbookScreen(it, logbook, bookRow, bookRight, prefs, Modifier.offset { shift })
            if (bookOpen) SightScreen(sight, prefs, Modifier.offset { shift })  }
        if (finding) FindFlight(find, picks, onFind, ::closeFind, onChoose)
        LaunchedEffect(finding, find) {
            val a = (find as? FindState.Open)?.aircraft
            if (!finding || a == null) return@LaunchedEffect
            onFound(a)
            cameFrom = prefs.mode.takeIf { it != Mode.MAP }
            chosen = a.hex
            chosenName = a.label
            follow = true
            whole = false
            finding = false
            update { it.copy(mode = Mode.MAP) }
            sayWhat()
        }
    }
}
