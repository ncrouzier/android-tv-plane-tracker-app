package tv.overhead.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import tv.overhead.data.seenPhrase
import tv.overhead.model.*
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

/** One aircraft, big enough to read from the far side of the room: the selected one, or the nearest. */
@Composable
fun SpotlightScreen(scene: Scene) {
    val second by rememberNow(1000)
    val nearest = remember { Nearest() }
    val list = scene.listed(second)
    val near = scene.near(second)
    val auto = nearest.of(near)
    val s = scene.focus(nearest, near, second)
    val (zenith, horizon) = rememberSky(scene)
    Box(
        Modifier.fillMaxSize()
            .background(Brush.verticalGradient(listOf(lerp(zenith, Ink.black, 0.35f), lerp(horizon, Ink.black, 0.45f))))
            .padding(horizontal = SafeX),
    ) {
        if (s == null) {
            Column(Modifier.align(Alignment.CenterStart).width(480.dp)) { EmptySky(scene) }
            return@Box
        }
        val a = s.aircraft
        val u = scene.prefs.measures
        val route = scene.sky.routeFor(s)
        val picture = rememberPicture(a, scene.prefs.pictures)
        val soft = Ink.text.copy(alpha = 0.78f)
        Row(Modifier.fillMaxSize().padding(top = 80.dp, bottom = 78.dp)) {
            Column(Modifier.weight(1f).fillMaxHeight()) {
                val lead = when {
                    a.emergency -> "Emergency code ${a.squawk}"
                    s.aircraft.hex == auto?.aircraft?.hex -> "Nearest to you"
                    list.none { it.aircraft.hex == a.hex } -> "Out of range"
                    else -> "Number ${list.indexOfFirst { it.aircraft.hex == a.hex } + 1} of ${list.size} nearby"
                }
                val quiet = signalText(scene, s, second)
                if (quiet != null) Label(quiet, Type.body, color = Ink.amber)
                else Label(lead, Type.body, color = if (a.emergency) Ink.red else if (s.aircraft.hex == auto?.aircraft?.hex) Ink.magenta else soft)
                Label(a.label, Type.huge)
                Label(listOfNotNull(airlineOf(a, route), a.typeName).joinToString(", ").ifEmpty { "Unidentified aircraft" }, Type.head, maxLines = 2)
                Spacer(Modifier.weight(1f))
                if (route != null) RouteLine(route, s) else if (scene.sky.routeSettled(a)) Label(tookOff(scene, a) ?: "Departure and arrival airports not listed", Type.body, color = soft)
                if (scene.selected == null) Spacer(Modifier.weight(1f))
                else AltitudeGraph(scene, Modifier.weight(2f).padding(top = 14.dp, bottom = 12.dp, end = 40.dp).fillMaxWidth().heightIn(max = 110.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(26.dp)) {
                    Fact("Altitude", u.altitude(a.altitudeFt))
                    Fact("Speed", u.speed(a.speedKt))
                    a.vertical?.let { v -> a.targetFt.let { if (it != null) Fact("${v.word} to", u.altitude(it)) else Fact("Now", v.word) } }
                    Fact("Distance", u.distance(s.distance))
                    scene.sky.seen[a.hex]?.let { Fact("Seen here", seenPhrase(it)) }
                }
            }
            if (picture != null) Column(Modifier.width(300.dp).fillMaxHeight(), verticalArrangement = Arrangement.SpaceBetween) {
                PictureFrame(picture, 300.dp, 215.dp)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    WhereToLook(scene, s, Modifier.size(140.dp))
                    Label(lookPhrase(s, scene.prefs.facing), Type.head, Modifier.padding(start = 14.dp), maxLines = 4)
                }
            } else Column(Modifier.width(250.dp).fillMaxHeight(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                WhereToLook(scene, s, Modifier.size(210.dp))
                Label(lookPhrase(s, scene.prefs.facing), Type.head.copy(textAlign = TextAlign.Center), Modifier.padding(top = 14.dp), maxLines = 3)
            }
        }
    }
}

@Composable
private fun Fact(name: String, value: String) = Column {
    Label(name, Type.small, color = Ink.text.copy(alpha = 0.78f))
    Label(value, Type.head)
}

@Composable
private fun RouteLine(route: Route, s: Sighting) = Column(Modifier.fillMaxWidth().padding(end = 40.dp)) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Label(route.from.code, Type.title)
        val progress = route.progress(s.position)
        Canvas(Modifier.weight(1f).height(26.dp).padding(horizontal = 16.dp)) {
            val x = size.width * progress
            val y = center.y
            val gap = 15.dp.toPx()
            if (x > gap) drawLine(Ink.text, Offset(0f, y), Offset(x - gap, y), 2.dp.toPx())
            if (x < size.width - gap) drawLine(Ink.text.copy(alpha = 0.35f), Offset(x + gap, y), Offset(size.width, y), 2.dp.toPx())
            aircraft(Shape.JET, Offset(x, y), 90f, 24.dp.toPx(), Ink.text)
        }
        Label(route.to.code, Type.title)
    }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Label(route.from.city, Type.body, Modifier.weight(1f, fill = false))
        Label(route.to.city, Type.body.copy(textAlign = TextAlign.End), Modifier.weight(1f, fill = false))
    }
}

/** A small floor plan: you in the middle, the TV on the edge, and an arrow to the aircraft. */
@Composable
private fun WhereToLook(scene: Scene, s: Sighting, modifier: Modifier) {
    val measurer = rememberTextMeasurer()
    val facing = scene.prefs.facing
    val up = facing ?: 0
    Canvas(modifier) {
        val r = size.minDimension / 2 - 14.dp.toPx()
        fun dir(deg: Double): Offset {
            val a = Math.toRadians(deg - up)
            return Offset(sin(a).toFloat(), -cos(a).toFloat())
        }
        drawCircle(Color.Black.copy(alpha = 0.28f), r)
        drawCircle(Ink.text.copy(alpha = 0.5f), r, style = Stroke(1.dp.toPx()))
        for (d in 0 until 360 step 90) textAt(measurer, "NESW"[d / 90].toString(), Type.body.copy(color = Ink.text), center + dir(d.toDouble()) * (r - 14.dp.toPx()))
        if (facing != null) {
            val w = 30.dp.toPx()
            val y = center.y - r - 6.dp.toPx()
            drawLine(Ink.text, Offset(center.x - w, y), Offset(center.x + w, y), 4.dp.toPx())
        }
        // Nearer the middle means higher in the sky, as on the Sky display.
        val d = ((90 - s.elevation.coerceIn(0.0, 90.0)) / 90).toFloat()
        val p = center + dir(s.bearing) * (d * (r - 34.dp.toPx()))
        drawLine(Ink.magenta.copy(alpha = 0.6f), center, p, 2.dp.toPx())
        drawCircle(Ink.text, 4.dp.toPx())
        aircraft(s.aircraft.shape, p, ((s.aircraft.track ?: 0.0) - up).toFloat(), 34.dp.toPx(), Ink.magenta)
    }
}
