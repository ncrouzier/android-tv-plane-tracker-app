package tv.overhead.ui

import android.text.format.DateFormat
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import tv.overhead.SightState
import tv.overhead.data.Logbook
import tv.overhead.data.Prefs
import tv.overhead.model.Aircraft
import tv.overhead.model.Geo
import tv.overhead.model.LatLon
import tv.overhead.model.Types
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

enum class BookPage(val title: String) { SUMMARY("Logbook"), TYPES("Aircraft types"), LATEST("Latest flights") }

const val LATEST_ROWS = 13
private const val TYPE_ROWS = 14

private fun day(at: Long): String = SimpleDateFormat(DateFormat.getBestDateTimePattern(Locale.getDefault(), "MMMd"), Locale.getDefault()).format(Date(at))
private fun number(n: Int) = String.format(Locale.getDefault(), "%,d", n)

/** What the app has seen from here. [row] is the first line shown of the latest flights, or the type chosen in the list that [right] tells. */
@Composable
fun LogbookScreen(page: BookPage, log: Logbook?, row: Int, right: Boolean, prefs: Prefs, modifier: Modifier = Modifier) {
    Box(Modifier.fillMaxSize().background(Ink.black)) {
        Column(modifier.fillMaxSize().padding(horizontal = SafeX, vertical = SafeY)) {
            Label(page.title, Type.title, Modifier.padding(bottom = 14.dp))
            Box(Modifier.weight(1f)) {
                when {
                    log == null -> Label("Opening the logbook…", Type.body, color = Ink.dim)
                    log.flights == 0 -> Label(
                        if (prefs.demo) "Nothing yet. Demo traffic is not written down." else "Nothing yet. Flights are written down as they come into your range.",
                        Type.body, color = Ink.dim, maxLines = 2,
                    )
                    page == BookPage.SUMMARY -> Summary(log, prefs)
                    page == BookPage.TYPES -> Row(horizontalArrangement = Arrangement.spacedBy(48.dp)) {
                        Kinds("Most common", log.commonest, row.takeIf { !right }, Modifier.weight(1f))
                        Kinds("Rarest", log.rarest, row.takeIf { right }, Modifier.weight(1f))
                    }
                    else -> Latest(log, row, prefs)
                }
            }
            val end = minOf(row + LATEST_ROWS, log?.latest?.size ?: 0)
            Label(
                if (page == BookPage.TYPES && log != null && log.commonest.isNotEmpty()) "Up and down: choose, ${row + 1} of ${log.commonest.size}. OK: the last one seen. Left and right: other list, then other pages."
                else "Left and right: change page (${page.ordinal + 1} of ${BookPage.entries.size}). " + when {
                    page != BookPage.LATEST -> "OK: close. Counted while Overhead is on screen."
                    end > 0 -> "Up and down: scroll, ${row + 1} to $end of ${log!!.latest.size}. OK: close."
                    else -> "OK: close."
                },
                Type.small, Modifier.padding(top = 10.dp),
            )
        }
    }
}

@Composable
private fun Summary(log: Logbook, prefs: Prefs) {
    Column {
        Row(Modifier.fillMaxWidth().padding(bottom = 20.dp)) {
            Figure("Flights", number(log.flights))
            Figure("Aircraft", number(log.aircraft))
            Figure("Types", number(log.types))
            Figure("Today", number(log.today))
            log.busiest?.let { (at, n) -> Figure("Busiest day, ${day(at)}", number(n)) }
        }
        Row(Modifier.fillMaxWidth().height(216.dp), horizontalArrangement = Arrangement.spacedBy(48.dp)) {
            Ranking("Most frequent visitors", "No aircraft has come by twice yet", log.visitors.map { Triple(it.name, Logbook.typeName(it.type), "${number(it.count)}×") }, Modifier.weight(1f))
            Ranking("Most frequent airlines", "Airlines appear here as they are seen", log.airlines.map { Triple(it.name ?: it.code, "Last ${day(it.lastAt)}", "${number(it.count)}×") }, Modifier.weight(1f))
        }
        Label("Flights by time of day, last 30 days", Type.small, Modifier.padding(top = 10.dp, bottom = 4.dp))
        Hours(log.hours, prefs, Modifier.fillMaxWidth().weight(1f))
    }
}

@Composable
private fun Kinds(title: String, kinds: List<Logbook.Kind>, chosen: Int?, modifier: Modifier) = Ranking(
    title, "Types appear here as they are seen",
    kinds.map { Triple(Logbook.typeName(it.type), if (it.count == 1) "Seen ${day(it.lastAt)}" else "Last ${day(it.lastAt)}", "${number(it.count)}×") }, modifier, chosen, TYPE_ROWS,
)

@Composable
private fun RowScope.Figure(name: String, value: String) = Column(Modifier.weight(1f)) {
    Label(name, Type.small)
    Label(value, Type.title)
}

@Composable
private fun Ranking(title: String, empty: String, lines: List<Triple<String, String, String>>, modifier: Modifier, chosen: Int? = null, most: Int = lines.size) = Column(modifier) {
    // Moves only as far as it must to keep the choice in view.
    val held = remember { intArrayOf(0) }
    val top = (chosen ?: 0).let { held[0].coerceIn(maxOf(0, it - most + 1), it) }
    held[0] = top
    Label(title, Type.head, Modifier.padding(bottom = 8.dp))
    if (lines.isEmpty()) Label(empty, Type.body, color = Ink.dim, maxLines = 2)
    for (i in top until minOf(top + most, lines.size)) Row(
        // The colour reaches a little past the text, which stays in line with the heading.
        Modifier.fillMaxWidth().drawBehind { if (i == chosen) drawRoundRect(Ink.cyan, Offset(-8.dp.toPx(), 0f), Size(size.width + 16.dp.toPx(), size.height), CornerRadius(5.dp.toPx())) }.padding(vertical = 3.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically,
    ) {
        val (name, detail, count) = lines[i]
        Label(name, Type.body, Modifier.weight(1.1f), if (i == chosen) Ink.black else Ink.text)
        Label(detail, Type.small, Modifier.weight(1f), if (i == chosen) Ink.black else Ink.dim)
        Label(count, Type.mono.copy(textAlign = TextAlign.End), Modifier.width(64.dp), if (i == chosen) Ink.black else Ink.text)
    }
}

/** The last flight by an aircraft of one type. */
@Composable
fun SightScreen(state: SightState?, prefs: Prefs, modifier: Modifier = Modifier) {
    Box(Modifier.fillMaxSize().background(Ink.black)) {
        val s = state?.sight ?: return@Box
        val context = LocalContext.current
        val u = prefs.measures
        val picture = rememberPicture(remember(s) { stand(s) }, prefs.pictures)
        Column(modifier.fillMaxSize().padding(horizontal = SafeX, vertical = SafeY)) {
            Label(Logbook.typeName(s.type), Type.title)
            Label(
                if (s.count == 1) "Seen once" else "Seen ${number(s.count)} times, by ${if (s.planes == 1) "one aircraft" else "${number(s.planes)} different aircraft"}",
                Type.body, Modifier.padding(top = 2.dp, bottom = 20.dp), Ink.dim,
            )
            Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(36.dp)) {
                Column(Modifier.weight(1.25f), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Fact(if (s.count == 1) "Seen" else "Last seen", "${day(s.at)}, ${clockText(context, prefs.clock, s.at)}")
                    Fact("Flight", listOfNotNull(s.callsign ?: "Not sent", Types.airline(s.callsign)).joinToString(", "))
                    Fact(
                        "Route",
                        when {
                            state.route != null -> "${state.route.from.city} (${state.route.from.code}) to ${state.route.to.city} (${state.route.to.code})"
                            state.looking -> "Looking it up…"
                            else -> "Not listed"
                        },
                    )
                    Fact("Aircraft", (s.registration ?: s.hex.uppercase()) + if (s.seen == 1) ", its only visit" else ", seen ${number(s.seen)} times")
                    val p = s.pass
                    if (p == null) Label("Its closest pass was not written down by the version you had then.", Type.small, maxLines = 2)
                    else {
                        Fact("Closest to you", "${u.distance(p.distance)} to the ${Geo.compassName(p.bearing)}")
                        Fact("At that moment", listOfNotNull(p.altitudeFt?.let(u::altitude), p.speedKt?.let(u::speed), p.track?.let { "heading ${Geo.compassName(it)}" }).joinToString(", ").ifEmpty { "Not sent" })
                    }
                }
                Box(Modifier.weight(1f)) { picture?.let { PictureFrame(it, 370.dp, 260.dp) } }
            }
            Label("Up and down: other types. OK: back to the list.", Type.small, Modifier.padding(top = 10.dp))
        }
    }
}

@Composable
private fun Fact(name: String, value: String) = Column {
    Label(name, Type.small)
    Label(value, Type.head, maxLines = 2)
}

/** What finding its picture needs. */
private fun stand(s: Logbook.Sight) = Aircraft(
    s.hex, s.callsign, s.registration, s.type, null, null, s.pass?.position ?: LatLon(0.0, 0.0), s.pass?.altitudeFt, null, null, null, null, null, false, 0,
)

@Composable
private fun Hours(hours: List<Int>, prefs: Prefs, modifier: Modifier) {
    val measurer = rememberTextMeasurer()
    val context = LocalContext.current
    val names = remember(prefs.clock) {
        val midnight = java.util.Calendar.getInstance().apply { set(2026, 0, 1, 0, 0, 0) }.timeInMillis
        listOf(0, 6, 12, 18).associateWith { clockText(context, prefs.clock, midnight + it * 3_600_000L) }
    }
    val style = Type.small
    val peakStyle = Type.small.copy(color = Ink.text)
    Canvas(modifier) {
        val top = hours.max()
        if (top == 0) return@Canvas
        val above = 17.dp.toPx()
        val base = size.height - 18.dp.toPx()
        val slot = size.width / 24
        val wide = minOf(slot - 2.dp.toPx(), 24.dp.toPx())
        val peak = hours.indexOf(top)
        hours.forEachIndexed { h, n ->
            val x = slot * h + (slot - wide) / 2
            if (n > 0) {
                val tall = maxOf((base - above) * n / top, 2.dp.toPx())
                val r = CornerRadius(minOf(4.dp.toPx(), tall))
                drawPath(Path().apply { addRoundRect(RoundRect(Rect(Offset(x, base - tall), Size(wide, tall)), topLeft = r, topRight = r)) }, Ink.cyan)
            }
            if (h == peak) measurer.measure(number(n), peakStyle).let { drawText(it, topLeft = Offset(x + (wide - it.size.width) / 2, base - (base - above) - it.size.height)) }
        }
        drawLine(Ink.line, Offset(0f, base), Offset(size.width, base), 1.dp.toPx())
        for ((h, name) in names) drawText(measurer.measure(name, style), topLeft = Offset(slot * h + (slot - wide) / 2, base + 2.dp.toPx()))
    }
}

@Composable
private fun Latest(log: Logbook, row: Int, prefs: Prefs) {
    val context = LocalContext.current
    if (log.latest.isEmpty()) Label("Single flights are written down from this version on.", Type.body, color = Ink.dim)
    Column {
        for (f in log.latest.drop(row).take(LATEST_ROWS)) Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Label("${day(f.at)}, ${clockText(context, prefs.clock, f.at)}", Type.small, Modifier.weight(1.3f))
            Label(f.name, Type.mono, Modifier.weight(1f))
            Label(Logbook.typeName(f.type), Type.body, Modifier.weight(2f))
            Label(f.registration.orEmpty(), Type.small, Modifier.weight(0.9f))
            Label(if (f.seen == 1) "First time" else "Seen ${number(f.seen)} times", Type.small, Modifier.weight(1.1f), if (f.seen == 1) Ink.green else Ink.dim)
        }
    }
}
