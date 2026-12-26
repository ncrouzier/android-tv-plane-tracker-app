package tv.overhead.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import tv.overhead.data.Prefs
import tv.overhead.model.*
import kotlin.math.*

/** Zenith and horizon colours for the real height of the sun, kept dark enough for white text. */
fun skyColours(sun: Double): Pair<Color, Color> {
    val night = Color(0xFF050A18) to Color(0xFF12203A)
    val dusk = Color(0xFF10244A) to Color(0xFF7A4650)
    val day = Color(0xFF0F4A86) to Color(0xFF3C80AE)
    fun mix(a: Pair<Color, Color>, b: Pair<Color, Color>, t: Double) =
        lerp(a.first, b.first, t.toFloat()) to lerp(a.second, b.second, t.toFloat())
    return when {
        sun < -14 -> night
        sun < -2 -> mix(night, dusk, (sun + 14) / 12)
        sun < 8 -> mix(dusk, day, (sun + 2) / 10)
        else -> day
    }
}

@Composable
fun rememberSky(scene: Scene): Pair<Color, Color> {
    val minute by rememberNow(60_000)
    return remember(scene.home, minute) { skyColours(Geo.sunElevation(scene.home.position, System.currentTimeMillis())) }
        .let { (zenith, horizon) -> Ink.tinted(zenith) to Ink.tinted(horizon) }
}

/**
 * What you would see lying on your back with your feet towards the TV: straight up is the middle and the
 * horizon is the rim. Directions run the opposite way round from a map, because you are looking up.
 */
@Composable
fun SkyScreen(scene: Scene) {
    val second by rememberNow(1000)
    val nearest = remember { Nearest() }
    val list = scene.near(second).filter { it.elevation > 0 }
    val focus = scene.focus(nearest, list, second)
    val picture = rememberPicture(focus?.aircraft, scene.prefs.pictures)
    Row(Modifier.fillMaxSize().padding(horizontal = SafeX)) {
        Dome(scene, focus?.aircraft?.hex, Modifier.fillMaxHeight().padding(vertical = 10.dp).aspectRatio(1f))
        Column(Modifier.weight(1f).padding(start = 28.dp, top = 74.dp, bottom = 40.dp).fillMaxHeight()) {
            NearestSummary(scene, focus)
            AltitudeGraph(scene, Modifier.padding(top = 10.dp).fillMaxWidth().height(80.dp))
            if (picture != null) PictureFrame(picture, 320.dp, if (scene.selected == null) 165.dp else 120.dp, Modifier.padding(top = 12.dp))
            Spacer(Modifier.weight(1f))
            if (scene.selected == null) Label(
                if (scene.prefs.facing == null) "Looking straight up, with south at the bottom. Set the direction you face in the menu to line this up with your room."
                else "Looking straight up. The bottom edge is the direction of the TV.",
                Type.small, maxLines = 4,
            )
        }
    }
}

/** Unit-circle position on the dome for a direction in the sky. */
fun domePoint(bearing: Double, elevation: Double, facing: Int): Offset {
    val d = ((90 - elevation) / 90).coerceIn(0.0, 1.0)
    val a = Math.toRadians(bearing - facing)
    return Offset((d * sin(a)).toFloat(), (d * cos(a)).toFloat())
}

fun domeFacing(p: Prefs) = p.facing ?: 180

@Composable
private fun Dome(scene: Scene, focus: String?, modifier: Modifier) {
    val now = rememberNow(40)
    val measurer = rememberTextMeasurer(64)
    val labels = remember { Labeller() }
    val (zenith, horizon) = rememberSky(scene)
    val home = scene.home
    val facing = domeFacing(scene.prefs)
    Canvas(modifier) {
        val c = center
        val r = size.minDimension / 2 - 24.dp.toPx()
        fun at(p: LatLon, heightMetres: Double): Offset {
            val u = domePoint(Geo.bearing(home.position, p), Geo.elevation(Geo.distance(home.position, p), heightMetres), facing)
            return Offset(c.x + u.x * r, c.y + u.y * r)
        }
        drawCircle(Brush.radialGradient(0f to zenith, 0.6f to lerp(zenith, horizon, 0.35f), 1f to horizon, center = c, radius = r), r, c)
        val faint = Ink.text.copy(alpha = 0.22f)
        drawCircle(faint, r / 3, c, style = Stroke(1.dp.toPx()))
        drawCircle(faint, r * 2 / 3, c, style = Stroke(1.dp.toPx()))
        drawCircle(Ink.dim, r, c, style = Stroke(1.5.dp.toPx()))
        drawLine(faint, c - Offset(6.dp.toPx(), 0f), c + Offset(6.dp.toPx(), 0f), 1.dp.toPx())
        drawLine(faint, c - Offset(0f, 6.dp.toPx()), c + Offset(0f, 6.dp.toPx()), 1.dp.toPx())
        val ringText = Type.small.copy(color = Ink.text.copy(alpha = 0.6f))
        val shown = scene.near(now.value).filter { it.elevation > 0 }
        labels.begin(shown)
        labels.reserve(textAt(measurer, "60°", ringText, Offset(c.x, c.y - r / 3), anchorY = 0f))
        labels.reserve(textAt(measurer, "30°", ringText, Offset(c.x, c.y - r * 2 / 3), anchorY = 0f))
        for (deg in 0 until 360 step 45) {
            val u = domePoint(deg.toDouble(), 0.0, facing)
            val style = if (deg % 90 == 0) Type.body.copy(color = Ink.text) else Type.small
            textAt(measurer, Geo.compassShort(deg.toDouble()), style, Offset(c.x + u.x * (r + 13.dp.toPx()), c.y + u.y * (r + 13.dp.toPx())))
        }

        val marks = shown.map { s ->
            val height = (s.aircraft.geometricAltFt ?: s.aircraft.altitudeFt ?: 0) * FT_TO_M - home.elevation
            val p = at(s.position, height)
            val pts = s.track.trail.map { at(it, height) } + p
            if (scene.prefs.trails) for (i in 1 until pts.size) drawLine(Ink.text.copy(alpha = 0.6f * i / pts.size), pts[i - 1], pts[i], 1.5.dp.toPx())
            // Point the nose where it will be shortly, as seen on the dome.
            val a = s.aircraft
            val heading = if (a.track == null) 0f else {
                val q = at(Geo.move(s.position, a.track, 500.0), height) - p
                Math.toDegrees(atan2(q.x, -q.y).toDouble()).toFloat()
            }
            Mark(s, p, heading, withLabel = s.aircraft.hex == focus || s.elevation > 6)
        }
        aircraftWithLabels(marks, focus, measurer, labels, Rect(Offset.Zero, size), scene.prefs, selected = scene.selected)
    }
}
