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
import androidx.compose.ui.input.key.*
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import android.os.SystemClock
import kotlinx.coroutines.delay
import tv.overhead.SearchState
import tv.overhead.SkyState
import tv.overhead.data.*

@Composable
fun Root(
    prefs: Prefs, sky: SkyState, search: SearchState, update: ((Prefs) -> Prefs) -> Unit,
    onDevice: () -> Unit, onSearch: (String) -> Unit, onPick: (Place) -> Unit,
    updates: UpdateState = UpdateState.Unknown, onUpdate: () -> Unit = {},
) {
    var settingUp by remember { mutableStateOf(!prefs.ready) }
    if (settingUp) {
        BackHandler(enabled = prefs.ready) { settingUp = false }
        Setup(search, onDevice, onSearch, { onPick(it); settingUp = false }, { update { it.copy(demo = true) }; settingUp = false })
    } else {
        Displays(prefs, sky, update, { settingUp = true }, updates, onUpdate)
    }
}

@Composable
private fun Displays(prefs: Prefs, sky: SkyState, update: ((Prefs) -> Prefs) -> Unit, changePlace: () -> Unit, updates: UpdateState, onUpdate: () -> Unit) {
    val scene = Scene(sky, prefs)
    val focus = remember { FocusRequester() }
    var menu by remember { mutableStateOf(false) }
    var selected by remember { mutableIntStateOf(0) }
    var pinned by remember { mutableStateOf<String?>(null) }
    var presses by remember { mutableIntStateOf(0) }
    var strip by remember { mutableStateOf(true) }
    val items = menuItems(prefs, update, changePlace) + versionItem(updates, onUpdate)

    LaunchedEffect(Unit) { focus.requestFocus() }
    LaunchedEffect(presses) { strip = true; delay(4500); strip = false }
    LaunchedEffect(prefs.mode) { pinned = null }
    LaunchedEffect(prefs.rotateMinutes, presses, menu) {
        while (prefs.rotateMinutes > 0 && !menu) {
            delay(prefs.rotateMinutes * 60_000L)
            update { it.copy(mode = Mode.entries[(it.mode.ordinal + 1) % Mode.entries.size]) }
        }
    }
    BackHandler(enabled = menu) { menu = false }

    fun step(by: Int) {
        val list = scene.near(SystemClock.elapsedRealtime())
        if (list.isEmpty()) return
        val i = (list.indexOfFirst { it.aircraft.hex == pinned }.coerceAtLeast(0) + by).coerceIn(0, list.lastIndex)
        pinned = if (i == 0) null else list[i].aircraft.hex
    }

    fun onKey(e: KeyEvent): Boolean {
        val dx = when (e.key) { Key.DirectionLeft -> -1; Key.DirectionRight -> 1; else -> 0 }
        val dy = when (e.key) { Key.DirectionUp -> -1; Key.DirectionDown -> 1; else -> 0 }
        val ok = e.key == Key.DirectionCenter || e.key == Key.Enter || e.key == Key.NumPadEnter || e.key == Key.ButtonA
        val open = e.key == Key.Menu
        if (dx == 0 && dy == 0 && !ok && !open) return false
        if (e.type != KeyEventType.KeyDown) return true
        if ((ok || open) && e.nativeKeyEvent.repeatCount > 0) return true
        if (menu) {
            val item = items[selected.coerceAtMost(items.lastIndex)]
            when {
                open -> menu = false
                dy != 0 -> selected = (selected + dy).coerceIn(0, items.lastIndex)
                dx != 0 -> item.change?.invoke(dx)
                item.open != null -> item.open.invoke()
                else -> item.change?.invoke(1)
            }
            return true
        }
        presses++
        when {
            ok || open -> { menu = true; selected = 0 }
            dx != 0 -> update { it.copy(mode = Mode.entries[Math.floorMod(it.mode.ordinal + dx, Mode.entries.size)]) }
            prefs.mode == Mode.SPOTLIGHT -> step(dy)
            else -> update { it.copy(rangeIndex = (it.rangeIndex - dy).coerceIn(0, 4)) }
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
                    Mode.MAP -> MapScreen(scene)
                    Mode.SKY -> SkyScreen(scene)
                    Mode.SPOTLIGHT -> SpotlightScreen(scene, pinned)
                    Mode.BOARD -> BoardScreen(scene)
                }
            }
            StatusBar(scene, Modifier.align(Alignment.TopCenter))
        }
        AnimatedVisibility(strip && !menu, Modifier.align(Alignment.BottomCenter).padding(bottom = SafeY), enter = fadeIn(), exit = fadeOut()) { ModeStrip(prefs.mode, (updates as? UpdateState.Available)?.release) }
        AnimatedVisibility(menu, Modifier.align(Alignment.CenterEnd), enter = slideInHorizontally(tween(220)) { it }, exit = slideOutHorizontally(tween(180)) { it }) {
            Menu(items, selected.coerceAtMost(items.lastIndex))
        }
    }
}
