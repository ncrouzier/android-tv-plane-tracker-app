package tv.overhead.ui

import android.text.format.DateFormat
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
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
import tv.overhead.data.Logbook
import tv.overhead.data.Prefs
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

enum class BookPage(val title: String) { SUMMARY("Logbook"), TYPES("Aircraft types"), LATEST("Latest flights") }

const val LATEST_ROWS = 13

private fun day(at: Long): String = SimpleDateFormat(DateFormat.getBestDateTimePattern(Locale.getDefault(), "MMMd"), Locale.getDefault()).format(Date(at))
private fun number(n: Int) = String.format(Locale.getDefault(), "%,d", n)

/** What the app has seen from here. [row] is the first line shown of the latest flights. */
@Composable
fun LogbookScreen(page: BookPage, log: Logbook?, row: Int, prefs: Prefs, modifier: Modifier = Modifier) {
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
                        Kinds("Most common", log.commonest, Modifier.weight(1f))
                        Kinds("Rarest", log.rarest, Modifier.weight(1f))
                    }
                    else -> Latest(log, row, prefs)
                }
            }
            val end = minOf(row + LATEST_ROWS, log?.latest?.size ?: 0)
            Label(
                "Left and right: change page (${page.ordinal + 1} of ${BookPage.entries.size}). " + when {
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
            Kinds("Most common types", log.commonest.take(6), Modifier.weight(1f))
        }
        Label("Flights by time of day, last 30 days", Type.small, Modifier.padding(top = 10.dp, bottom = 4.dp))
        Hours(log.hours, prefs, Modifier.fillMaxWidth().weight(1f))
    }
}

@Composable
private fun Kinds(title: String, kinds: List<Logbook.Kind>, modifier: Modifier) = Ranking(
    title, "Types appear here as they are seen",
    kinds.map { Triple(Logbook.typeName(it.type), if (it.count == 1) "Seen ${day(it.lastAt)}" else "Last ${day(it.lastAt)}", "${number(it.count)}×") }, modifier,
)

@Composable
private fun RowScope.Figure(name: String, value: String) = Column(Modifier.weight(1f)) {
    Label(name, Type.small)
    Label(value, Type.title)
}

@Composable
private fun Ranking(title: String, empty: String, lines: List<Triple<String, String, String>>, modifier: Modifier) = Column(modifier) {
    Label(title, Type.head, Modifier.padding(bottom = 8.dp))
    if (lines.isEmpty()) Label(empty, Type.body, color = Ink.dim, maxLines = 2)
    for ((name, detail, count) in lines) Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
        Label(name, Type.body, Modifier.weight(1.1f))
        Label(detail, Type.small, Modifier.weight(1f))
        Label(count, Type.mono.copy(textAlign = TextAlign.End), Modifier.width(64.dp))
    }
}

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
