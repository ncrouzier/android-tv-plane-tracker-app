package tv.overhead.ui

import android.text.format.DateFormat
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.*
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
import tv.overhead.SearchState
import tv.overhead.data.*
import tv.overhead.model.Geo
import java.util.Date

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
            Label(DateFormat.getTimeFormat(context).format(Date()), Type.small, color = Ink.text)
        }
    }
}

/** Shown for a few seconds after a button press, then gets out of the way. */
@Composable
fun ModeStrip(mode: Mode, update: Release?, modifier: Modifier = Modifier) {
    Column(
        modifier.background(Ink.black.copy(alpha = 0.92f), RoundedCornerShape(8.dp)).border(1.dp, Ink.line, RoundedCornerShape(8.dp)).padding(horizontal = 22.dp, vertical = 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(26.dp)) {
            for (m in Mode.entries) Label(m.title, Type.head, color = if (m == mode) Ink.cyan else Ink.dim)
        }
        Label(
            if (mode == Mode.SPOTLIGHT) "Left and right change display. Up and down step through aircraft. OK opens the menu."
            else "Left and right change display. Up and down change range. OK opens the menu.",
            Type.small, Modifier.padding(top = 6.dp),
        )
        if (update != null) Label("Version ${update.name} is ready. Install it from the menu.", Type.small, Modifier.padding(top = 4.dp), Ink.green)
    }
}

class MenuItem(val name: String, val value: String, val change: ((Int) -> Unit)?, val open: (() -> Unit)? = null)

private fun <T> cycle(list: List<T>, current: T, by: Int) = list[Math.floorMod(list.indexOf(current) + by, list.size)]

fun menuItems(p: Prefs, update: ((Prefs) -> Prefs) -> Unit, changePlace: () -> Unit): List<MenuItem> {
    val facings = listOf<Int?>(null) + (0 until 360 step 45)
    return listOfNotNull(
        MenuItem("Display", p.mode.title, { d -> update { it.copy(mode = cycle(Mode.entries, it.mode, d)) } }),
        MenuItem("Range", p.rangeLabel, { d -> update { it.copy(rangeIndex = (it.rangeIndex + d).coerceIn(0, 4)) } }),
        MenuItem("Units", p.units.title, { d -> update { it.copy(units = cycle(Units.entries, it.units, d)) } }),
        MenuItem(
            "Direction you face when watching", p.facing?.let { Geo.compassName(it.toDouble()).replaceFirstChar(Char::uppercase) } ?: "Not set",
            { d -> update { it.copy(facing = cycle(facings, it.facing, d)) } },
        ),
        if (p.facing == null) null else MenuItem("Top of the radar", if (p.radarFacingUp) "The way you face" else "North", { update { it.copy(radarFacingUp = !it.radarFacingUp) } }),
        MenuItem(
            "Change display automatically", if (p.rotateMinutes == 0) "Off" else if (p.rotateMinutes == 1) "Every minute" else "Every ${p.rotateMinutes} minutes",
            { d -> update { it.copy(rotateMinutes = cycle(listOf(0, 1, 5, 15), it.rotateMinutes, d)) } },
        ),
        if (p.place == null) null else MenuItem("Demo traffic", if (p.demo) "On" else "Off", { update { it.copy(demo = !it.demo) } }),
        MenuItem("Location", p.place?.name ?: "Not set", null, changePlace),
    )
}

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
    null, open,
)

@Composable
fun Menu(items: List<MenuItem>, selected: Int, modifier: Modifier = Modifier) {
    Column(modifier.fillMaxHeight().width(400.dp).background(Ink.black).padding(start = 20.dp, end = SafeX - 8.dp, top = SafeY)) {
        Label("Menu", Type.title, Modifier.padding(start = 12.dp, bottom = 10.dp))
        items.forEachIndexed { i, item ->
            val on = i == selected
            Row(
                Modifier.fillMaxWidth().background(if (on) Ink.cyan else Ink.black, RoundedCornerShape(6.dp)).padding(horizontal = 12.dp, vertical = 3.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Label(item.name, Type.small, color = if (on) Ink.black else Ink.dim)
                    Label(item.value, Type.body, maxLines = 2, color = if (on) Ink.black else Ink.text)
                }
                if (on) Label(if (item.change != null) "◀ ▶" else "OK", Type.small, color = Ink.black)
            }
        }
        Spacer(Modifier.weight(1f))
        Label("Flight data: adsb.lol, adsb.fi. Routes: adsbdb. Place search: Open-Meteo. Photos: Wikimedia Commons.", Type.small, Modifier.padding(start = 12.dp, bottom = SafeY), maxLines = 3)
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
            SearchField(query, { query = it }) { keyboard?.hide(); onSearch(query) }
            Choice("Try it with demo traffic", null, Modifier, onDemo)
            Spacer(Modifier.weight(1f))
            Label("Your position is rounded to about 1 km before it is sent to the flight-data services. Nothing else leaves this device except place searches, map requests, photo look-ups and update checks.", Type.small, maxLines = 3)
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
private fun SearchField(value: String, onChange: (String) -> Unit, onSearch: () -> Unit) {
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
            val dir = when (it.key) { Key.DirectionUp -> FocusDirection.Up; Key.DirectionDown -> FocusDirection.Down; else -> null }
            if (dir != null && it.type == KeyEventType.KeyDown) focus.moveFocus(dir) else dir != null
        },
        textStyle = Type.body, singleLine = true, cursorBrush = SolidColor(Ink.cyan), interactionSource = source,
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search, showKeyboardOnFocus = false),
        keyboardActions = KeyboardActions(onSearch = { onSearch() }, onDone = { onSearch() }),
        decorationBox = { inner ->
            Box(Modifier.background(Ink.panel, RoundedCornerShape(6.dp)).border(2.dp, if (on) Ink.cyan else Ink.panel, RoundedCornerShape(6.dp)).padding(horizontal = 16.dp, vertical = 11.dp)) {
                if (value.isEmpty()) Label("Town, postcode, or coordinates", Type.body, color = Ink.dim)
                inner()
            }
        },
    )
}
