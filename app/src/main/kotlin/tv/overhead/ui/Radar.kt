package tv.overhead.ui

import android.content.Context
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.*
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import tv.overhead.model.*
import java.util.Locale
import kotlin.math.*

/** Larger airports, so there is something familiar on the scope. */
object Airports {
    private var all: List<Airport>? = null
    fun near(c: Context, home: LatLon, metres: Double): List<Airport> {
        val list = all ?: c.assets.open("airports.csv").bufferedReader().useLines { lines ->
            lines.map { it.split(',') }.filter { it.size == 3 }.map { Airport(it[0], it[0], LatLon(it[1].toDouble(), it[2].toDouble())) }.toList()
        }.also { all = it }
        return list.filter { abs(it.position.lat - home.lat) < 4 && Geo.distance(home, it.position) < metres }
    }
}

private const val SWEEP_MS = 6000L

@Composable
fun RadarScreen(scene: Scene) {
    val second by rememberNow(1000)
    val nearest = remember { Nearest() }
    val list = scene.listed(second)
    val focus = scene.focus(nearest, scene.near(second), second)
    val picture = rememberPicture(focus?.aircraft, scene.prefs.pictures)
    Row(Modifier.fillMaxSize().padding(horizontal = SafeX)) {
        Scope(scene, focus?.aircraft?.hex, Modifier.fillMaxHeight().padding(vertical = 10.dp).aspectRatio(1f))
        Column(Modifier.padding(start = 28.dp, top = 74.dp, bottom = 30.dp).fillMaxHeight()) {
            NearestSummary(scene, focus)
            AltitudeGraph(scene, Modifier.padding(top = 6.dp).fillMaxWidth().height(50.dp))
            if (picture != null) PictureFrame(picture, 320.dp, if (scene.selected == null) 112.dp else 54.dp, Modifier.padding(top = 8.dp))
            Spacer(Modifier.height(if (picture != null) 10.dp else 22.dp))
            TrafficList(scene, list, if (picture != null) 3 else 6, Modifier.weight(1f).clipToBounds())
        }
    }
}

@Composable
private fun Scope(scene: Scene, focus: String?, modifier: Modifier) {
    val now = rememberNow(40)
    val measurer = rememberTextMeasurer(64)
    val labels = remember { Labeller() }
    val prefs = scene.prefs
    val context = LocalContext.current
    val home = scene.home.position
    val airports = remember(home, prefs.rangeMetres, prefs.airports) { if (!prefs.airports) emptyList() else Airports.near(context, home, prefs.rangeMetres) }
    Canvas(modifier) {
        val t = now.value
        val c = center
        val r = size.minDimension / 2 - 16.dp.toPx()
        val up = prefs.radarUp.toDouble()
        fun at(bearing: Double, metres: Double): Offset {
            val a = Math.toRadians(bearing - up)
            val d = (metres / prefs.rangeMetres * r).toFloat()
            return Offset(c.x + d * sin(a).toFloat(), c.y - d * cos(a).toFloat())
        }
        fun at(p: LatLon) = at(Geo.bearing(home, p), Geo.distance(home, p))

        drawCircle(Ink.panel, r, c)
        val sweep = (t % SWEEP_MS) * 360f / SWEEP_MS
        if (prefs.sweep) rotate(sweep - 90, c) {
            drawCircle(Brush.sweepGradient(0f to Color.Transparent, 0.78f to Color.Transparent, 1f to Ink.green.copy(alpha = 0.20f), center = c), r, c)
        }
        val dash = PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 6.dp.toPx()))
        for (i in 1..3) drawCircle(Ink.line, r * i / 4, c, style = Stroke(1.dp.toPx(), pathEffect = dash))
        drawCircle(Ink.dim, r, c, style = Stroke(1.5.dp.toPx()))
        val shown = scene.near(t)
        labels.begin(shown)
        for (deg in 0 until 360 step 10) {
            val a = Math.toRadians(deg - up)
            val dir = Offset(sin(a).toFloat(), -cos(a).toFloat())
            val len = (if (deg % 30 == 0) 9 else 5).dp.toPx()
            drawLine(Ink.dim, c + dir * r, c + dir * (r - len), 1.dp.toPx())
            if (deg % 90 == 0) labels.reserve(textAt(measurer, "NESW"[deg / 90].toString(), Type.body.copy(color = Ink.text), c + dir * (r - 22.dp.toPx())))
        }

        val half = prefs.units.ranges[prefs.rangeIndex] / 2.0
        val halfText = String.format(Locale.US, if (half % 1.0 == 0.0) "%.0f %s" else "%.1f %s", half, prefs.units.unit)
        labels.reserve(textAt(measurer, halfText, Type.small, Offset(c.x, c.y + r / 2), anchorY = 1f))
        labels.reserve(Rect(c, 8.dp.toPx()))

        clipPath(Path().apply { addOval(Rect(c, r)) }) {
            for (a in airports) {
                val p = at(a.position)
                val e = 3.dp.toPx()
                drawRect(Ink.dim, p - Offset(e, e), Size(2 * e, 2 * e), style = Stroke(1.dp.toPx()))
            }
        }
        // The TV itself.
        drawCircle(Ink.text, 3.dp.toPx(), c)
        drawCircle(Ink.text, 7.dp.toPx(), c, style = Stroke(1.dp.toPx()))

        if (prefs.trails) for (s in shown) {
            val pts = s.track.trail.map(::at) + at(s.bearing, s.distance)
            val color = if (s.aircraft.hex == focus) Ink.magenta else Ink.altitude(s.aircraft.altitudeFt)
            for (i in 1 until pts.size) if (inside(pts[i - 1], c, r)) {
                drawLine(color.copy(alpha = 0.5f * i / pts.size), pts[i - 1], pts[i], 1.5.dp.toPx())
            }
        }
        val marks = shown.map { s ->
            // Brighten as the sweep passes, then fade a little until it comes round again.
            val behind = Geo.norm360(sweep - (s.bearing - up)) / 360
            val alpha = if (s.aircraft.hex == focus || !prefs.sweep) 1f else (1 - 0.4 * behind).toFloat()
            Mark(s, at(s.bearing, s.distance), ((s.aircraft.track ?: 0.0) - up).toFloat(), alpha)
        }
        aircraftWithLabels(marks, focus, measurer, labels, Rect(Offset.Zero, size), prefs, selected = scene.selected)
        // Airport names give way to aircraft.
        if (airports.size <= 14) for (a in airports) {
            val p = at(a.position) + Offset(0f, 5.dp.toPx())
            val w = 30.dp.toPx()
            val room = Rect(p.x - w / 2, p.y, p.x + w / 2, p.y + 18.dp.toPx())
            if (labels.free(room) && inside(room.bottomCenter, c, r - 10.dp.toPx())) {
                textAt(measurer, a.code, Type.small.copy(color = Ink.dim.copy(alpha = 0.75f)), p, anchorY = 0f)
            }
        }
    }
}

private fun inside(p: Offset, c: Offset, r: Float) = (p - c).getDistance() <= r
