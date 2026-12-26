package tv.overhead.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import tv.overhead.model.*
import kotlin.random.Random

private const val ROWS = 9
private const val FLAPS = " ABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789"

/** An airport-style board of what is overhead. Letters riffle into place when a row changes. */
@Composable
fun BoardScreen(scene: Scene) {
    val tick by rememberNow(5000) // a board that changes every second is tiring to read
    val all = remember(tick, scene.sky.source, scene.sky.updatedAt == null, scene.prefs, scene.home, scene.order) { scene.listed(tick) }
    // Turns a whole page at a time, so that the letters only riffle when they have to.
    val page = all.indexOfFirst { it.aircraft.hex == scene.selected }.coerceAtLeast(0) / ROWS
    val first = (page * ROWS).coerceAtMost((all.size - ROWS).coerceAtLeast(0)) // the last page is a full one
    val list = all.drop(first).take(ROWS)
    val u = scene.prefs.measures
    Column(Modifier.fillMaxSize().padding(horizontal = SafeX).padding(top = 70.dp)) {
        if (list.isEmpty()) {
            Spacer(Modifier.height(90.dp))
            EmptySky(scene)
            return@Column
        }
        Line(Modifier.padding(bottom = 6.dp)) { w, i -> Label(listOf("Flight", "From", "To", "Aircraft", "Altitude", "Distance", "Seen")[i], Type.small, w) }
        for (i in 0 until ROWS) {
            val s = list.getOrNull(i)
            val r = s?.let { scene.sky.routeFor(it) }
            val a = s?.aircraft
            val from = r?.from?.city ?: a?.let { airlineOf(it, null) } ?: if (a != null) "Not listed" else ""
            val cells = if (s == null || a == null) List(7) { "" } else listOf(
                a.label, from, r?.to?.city ?: "", a.type ?: "–", u.altitude(a.altitudeFt),
                "${u.distance(s.distance)} ${Geo.compassShort(s.bearing)}",
                scene.sky.seen[a.hex]?.toString() ?: "",
            )
            Line(Modifier.background(if (i % 2 == 0) Ink.panel else Color.Transparent).selection(a != null && a.hex == scene.selected).height(41.dp)) { w, c ->
                val color = when {
                    a?.emergency == true -> Ink.red
                    c == 1 && r == null -> Ink.dim
                    c == 4 -> Ink.altitude(a?.altitudeFt)
                    else -> if (c == 0) Ink.amber else Ink.text
                }
                Flap(cells[c].uppercase(), color, w)
            }
        }
        if (all.size > ROWS) Label("${first + 1} to ${first + list.size} of ${all.size}", Type.small, Modifier.padding(start = 12.dp, top = 8.dp))
    }
}

@Composable
private fun Line(modifier: Modifier, cell: @Composable (Modifier, Int) -> Unit) =
    Row(modifier.fillMaxWidth().padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        val widths = listOf(1.12f, 1.95f, 1.95f, 0.75f, 1.2f, 1.2f, 0.45f)
        widths.forEachIndexed { i, w -> cell(Modifier.weight(w).padding(end = 6.dp), i) }
    }

@Composable
private fun Flap(target: String, color: Color, modifier: Modifier) {
    var shown by remember { mutableStateOf(target) }
    LaunchedEffect(target) {
        val from = shown
        val length = maxOf(from.length, target.length)
        for (step in 1..STEPS) {
            if (from == target) break
            shown = String(CharArray(length) { i ->
                val now = target.getOrElse(i) { ' ' }
                // Left-hand letters settle first; letters that are already right stay still.
                if (from.getOrElse(i) { ' ' } == now || step > 2 + i * (STEPS - 3) / length) now else FLAPS[Random.nextInt(FLAPS.length)]
            })
            delay(45)
        }
        shown = target
    }
    Label(shown, Type.mono.copy(fontSize = Type.head.fontSize * 0.88f), modifier, color)
}

private const val STEPS = 14
