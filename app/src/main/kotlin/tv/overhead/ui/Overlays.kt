package tv.overhead.ui

import android.os.SystemClock
import android.text.format.DateFormat
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.*
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import tv.overhead.BuildConfig
import tv.overhead.FindState
import tv.overhead.SearchState
import tv.overhead.data.*
import tv.overhead.model.Aircraft
import tv.overhead.model.Types
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

internal fun clockText(context: android.content.Context, clock: Clock, at: Long = System.currentTimeMillis()): String = when (clock) {
    Clock.AUTO -> DateFormat.getTimeFormat(context)
    Clock.H12 -> SimpleDateFormat("h:mm a", Locale.getDefault())
    Clock.H24 -> SimpleDateFormat("HH:mm", Locale.getDefault())
}.format(Date(at))

/** Place, live status and clock along the top of every display. */
@Composable
fun StatusBar(scene: Scene, modifier: Modifier = Modifier) {
    val now by rememberNow(1000)
    val context = LocalContext.current
    val sky = scene.sky
    val age = sky.updatedAt?.let { (now - it) / 1000 }
    val count = scene.near(now).size
    val (status, color) = when {
        scene.prefs.demo -> "Demo traffic, not real flights" to Ink.amber
        age == null && sky.failing -> "No flight data" to Ink.red
        age == null -> "Connecting" to Ink.dim
        age > 30 -> "Last update ${if (age < 90) "$age seconds" else "${age / 60} minutes"} ago" to Ink.amber
        else -> "$count within ${scene.prefs.rangeLabel}" to Ink.green
    }
    Row(modifier.fillMaxWidth().padding(horizontal = SafeX, vertical = SafeY), horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) {
        val plate = Modifier.background(Ink.black.copy(alpha = 0.6f), RoundedCornerShape(4.dp)).padding(horizontal = 8.dp, vertical = 4.dp)
        Row(plate, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            Label(status, Type.small, color = color)
            Label(scene.home.name, Type.small, Modifier.widthIn(max = 200.dp), Ink.text)
            Label(clockText(context, scene.prefs.clock), Type.small, color = Ink.text)
        }
    }
}

/** Shown for a few seconds after a button press, then gets out of the way. */
@Composable
fun ModeStrip(mode: Mode, selected: Boolean, update: Release?, modifier: Modifier = Modifier) {
    Column(
        modifier.background(Ink.black.copy(alpha = 0.92f), RoundedCornerShape(8.dp)).border(1.dp, Ink.line, RoundedCornerShape(8.dp)).padding(horizontal = 22.dp, vertical = 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(26.dp)) {
            for (m in Mode.entries) Label(m.title, Type.head, color = if (m == mode) Ink.cyan else Ink.dim)
        }
        Label("Left and right change display. Up and down choose an aircraft. " + if (selected) "OK follows it on the map." else "OK or Menu opens the menu.", Type.small, Modifier.padding(top = 6.dp))
        if (update != null) Label("Version ${update.name} is ready. Install it from the menu.", Type.small, Modifier.padding(top = 4.dp), Ink.green)
    }
}

/** One line at the bottom that says what the buttons do now. */
@Composable
fun Hint(text: String) = Label(
    text, Type.small,
    Modifier.background(Ink.black.copy(alpha = 0.92f), RoundedCornerShape(8.dp)).border(1.dp, Ink.line, RoundedCornerShape(8.dp)).padding(horizontal = 18.dp, vertical = 7.dp), Ink.text,
)

/** The last line of the menu: which version this is, and any newer one. */
fun versionItem(state: UpdateState, open: () -> Unit) = MenuItem(
    "App version ${BuildConfig.VERSION_NAME}",
    when (state) {
        UpdateState.Unknown -> "Check for updates"
        UpdateState.Checking -> "Checking…"
        UpdateState.Current -> "Up to date"
        is UpdateState.Available -> "Install version ${state.release.name}"
        is UpdateState.Installing -> "Installing. Confirm when asked, then reopen the app"
        is UpdateState.Failed -> "${state.message}. OK to retry"
    },
    null, open = open,
)

@Composable
fun Menu(page: Page, items: List<MenuItem>, selected: Int, modifier: Modifier = Modifier) {
    Column(modifier.fillMaxHeight().width(400.dp).background(Ink.black).padding(start = 20.dp, end = SafeX - 8.dp, top = SafeY)) {
        Label(page.title, Type.title, Modifier.padding(start = 12.dp, bottom = 10.dp))
        items.forEachIndexed { i, item ->
            val on = i == selected
            Row(
                Modifier.fillMaxWidth().background(if (on) Ink.cyan else Ink.black, RoundedCornerShape(6.dp)).padding(horizontal = 12.dp, vertical = if (items.size > 10) 1.dp else 3.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Label(item.name, Type.small, color = if (on) Ink.black else Ink.dim)
                    Label(item.value, Type.body, maxLines = 2, color = if (on) Ink.black else Ink.text)
                }
                if (on) Label(if (item.change != null) "◀ ▶" else if (item.page != null) "▶" else "OK", Type.small, color = Ink.black)
            }
        }
        Spacer(Modifier.weight(1f))
        if (page == Page.GENERAL) Label(
            "Flight data: adsb.fi and adsb.lol (ODbL). Routes: adsbdb, Virtual Radar Server. Place search: Open-Meteo. Map: OpenStreetMap. Photos: airport-data.com. Drawings: Plane Watch, adapted, CC BY-NC-SA 4.0.",
            Type.small, Modifier.padding(start = 12.dp, bottom = 10.dp), maxLines = 5,
        )
        if (page != Page.MAIN) Label("Back returns to the menu.", Type.small, Modifier.padding(start = 12.dp, bottom = SafeY))
    }
}

/** First-run screen, also reached from the menu. */
@Composable
fun Setup(
    state: SearchState, onDevice: () -> Unit, onSearch: (String) -> Unit, onPick: (Place) -> Unit, onDemo: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var query by remember { mutableStateOf("") }
    val first = remember { FocusRequester() }
    val results = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    LaunchedEffect(Unit) { first.requestFocus() }
    LaunchedEffect(state) { if (state is SearchState.Found) results.requestFocus() }
    Row(modifier.fillMaxSize().background(Ink.black).padding(horizontal = SafeX, vertical = 48.dp), horizontalArrangement = Arrangement.spacedBy(44.dp)) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Label("Where is this TV?", Type.title.copy(fontSize = Type.title.fontSize * 1.2f))
            Label("Overhead shows the aircraft flying above it.", Type.body, Modifier.padding(bottom = 12.dp), Ink.dim, maxLines = 2)
            Choice("Use this device’s location", null, Modifier.focusRequester(first), onDevice)
            SearchField(query, "Town, postcode, or coordinates", { query = it }) { keyboard?.hide(); onSearch(query) }
            Choice("Try it with demo traffic", null, Modifier, onDemo)
            Spacer(Modifier.weight(1f))
            Label("Your position is rounded to about 1 km before it is sent to the flight-data services. Nothing else leaves this device except place and flight searches, map requests, look-ups of aircraft and update checks.", Type.small, maxLines = 3)
        }
        Column(Modifier.weight(1f).padding(top = 92.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            when (state) {
                SearchState.Idle -> {}
                SearchState.Busy -> Label("Searching…", Type.body, color = Ink.dim)
                is SearchState.Message -> Label(state.text, Type.body, color = Ink.amber, maxLines = 4)
                is SearchState.Found -> state.places.forEachIndexed { i, p ->
                    Choice(p.name, p.detail, if (i == 0) Modifier.focusRequester(results) else Modifier) { onPick(p) }
                }
            }
        }
    }
}

/** Finds one aircraft by name, wherever in the world it is. */
@Composable
fun FindFlight(state: FindState, picks: List<Pick>, onFind: (String) -> Unit, onClose: () -> Unit, onPick: (Pick) -> Unit, modifier: Modifier = Modifier) {
    var query by remember { mutableStateOf("") }
    val first = remember { FocusRequester() }
    val results = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    LaunchedEffect(Unit) { first.requestFocus() }
    // Results from before stay beside the search field. Only new ones take the focus.
    LaunchedEffect(state) { if (state is FindState.Found && SystemClock.elapsedRealtime() - state.at < 3_000) results.requestFocus() }
    Row(modifier.fillMaxSize().background(Ink.black).padding(horizontal = SafeX, vertical = 48.dp), horizontalArrangement = Arrangement.spacedBy(44.dp)) {
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Label("Find a flight", Type.title.copy(fontSize = Type.title.fontSize * 1.2f))
            if (picks.isEmpty()) Label("Anywhere in the world. The map goes to the one you choose and follows it.", Type.body, Modifier.padding(bottom = 12.dp), Ink.dim, maxLines = 2)
            Box(Modifier.focusRequester(first)) { SearchField(query, "Flight, airline, city", { query = it }) { keyboard?.hide(); onFind(query) } }
            Choice("Search", null, Modifier) { onFind(query) }
            Choice("Close", null, Modifier, onClose)
            if (picks.isNotEmpty()) Label("Chosen before", Type.small, Modifier.padding(top = 4.dp))
            for (p in picks) Choice(p.label, p.detail, Modifier) { onPick(p) }
            if (picks.isEmpty()) Label("For example:", Type.small, Modifier.padding(top = 4.dp))
            if (picks.isEmpty()) for (e in listOf("British Airways New York", "easyJet from Paris to Nice", "Delta 178, or DL178", "G-VIIH (a registration)")) Label(e, Type.small, color = Ink.text)
        }
        val list = rememberScrollState()
        LaunchedEffect(state) { list.scrollTo(0) }
        Column(Modifier.weight(1f).verticalScroll(list), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            when (state) {
                FindState.Idle -> {}
                FindState.Busy -> Label("Searching… A big airline can take up to 20 seconds.", Type.body, color = Ink.dim, maxLines = 2)
                is FindState.Locating -> Label("Looking for where ${state.name} is now…", Type.body, color = Ink.dim, maxLines = 2)
                is FindState.Message -> Label(state.text, Type.body, color = Ink.amber, maxLines = 7)
                is FindState.Found, is FindState.Open -> {}
            }
            val found = state as? FindState.Found ?: (state as? FindState.Message)?.kept
            if (found != null) {
                Label(found.note ?: heading(found), Type.small, maxLines = 2)
                found.aircraft.forEachIndexed { i, a ->
                    val what = listOfNotNull(a.typeName, a.registration).joinToString(", ")
                    val route = found.routes[a.hex]
                    Choice(if (route == null) a.label else "${a.label}, ${a.typeName ?: "type not known"}", route ?: listOfNotNull(Types.airline(a.callsign), what.ifEmpty { null }).joinToString(", "), if (i == 0) Modifier.focusRequester(results) else Modifier) { onPick(Pick(a)) }
                }
            }
        }
    }
}

private fun heading(f: FindState.Found): String {
    val minutes = (SystemClock.elapsedRealtime() - f.at) / 60_000
    val count = when { f.total == 1 -> "1 found"; f.total > f.aircraft.size -> "${f.total} found, the nearest ${f.aircraft.size}"; else -> "${f.total} found, nearest first" }
    return (if (f.query.isEmpty()) "" else "“${f.query}”: ") + count + if (minutes < 1) "" else ", $minutes min ago"
}

@Composable
private fun Choice(title: String, detail: String?, modifier: Modifier, onClick: () -> Unit) {
    val source = remember { MutableInteractionSource() }
    val on by source.collectIsFocusedAsState()
    Column(
        modifier.fillMaxWidth().background(if (on) Ink.cyan else Ink.panel, RoundedCornerShape(6.dp))
            // Some Android boxes claim to have a touchscreen, and then buttons would refuse focus.
            .focusProperties { canFocus = true }
            .clickable(source, indication = null, onClick = onClick).padding(horizontal = 16.dp, vertical = 11.dp),
    ) {
        Label(title, Type.body, color = if (on) Ink.black else Ink.text)
        if (!detail.isNullOrEmpty()) Label(detail, Type.small, color = if (on) Ink.black else Ink.dim)
    }
}

@Composable
private fun SearchField(value: String, hint: String, onChange: (String) -> Unit, onSearch: () -> Unit) {
    val source = remember { MutableInteractionSource() }
    val on by source.collectIsFocusedAsState()
    val focus = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    BasicTextField(
        value, onChange,
        // Text fields normally keep up and down for the cursor, which would trap a remote here.
        // The keyboard waits for OK, so it does not pop up while moving past this field.
        Modifier.fillMaxWidth().onPreviewKeyEvent {
            if (it.key == Key.DirectionCenter) {
                if (it.type == KeyEventType.KeyUp) keyboard?.show()
                return@onPreviewKeyEvent true
            }
            val dir = when (it.key) { Key.DirectionUp -> FocusDirection.Up; Key.DirectionDown -> FocusDirection.Down; Key.DirectionRight -> FocusDirection.Right; else -> null }
            if (dir != null && it.type == KeyEventType.KeyDown) focus.moveFocus(dir) else dir != null
        },
        textStyle = Type.body, singleLine = true, cursorBrush = SolidColor(Ink.cyan), interactionSource = source,
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search, showKeyboardOnFocus = false),
        keyboardActions = KeyboardActions(onSearch = { onSearch() }, onDone = { onSearch() }),
        decorationBox = { inner ->
            Box(Modifier.background(Ink.panel, RoundedCornerShape(6.dp)).border(2.dp, if (on) Ink.cyan else Ink.panel, RoundedCornerShape(6.dp)).padding(horizontal = 16.dp, vertical = 11.dp)) {
                if (value.isEmpty()) Label(hint, Type.body, color = Ink.dim)
                inner()
            }
        },
    )
}
