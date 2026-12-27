package tv.overhead.ui

import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import android.os.SystemClock
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalContext
import tv.overhead.data.Drawing
import tv.overhead.data.Drawings
import tv.overhead.data.Pictures
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.min
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import tv.overhead.data.Photo
import tv.overhead.data.Photos
import tv.overhead.data.seenPhrase
import tv.overhead.SkyState
import tv.overhead.data.Prefs
import tv.overhead.data.Traffic
import tv.overhead.model.*

/** Everything a display needs to draw itself. */
class Scene(
    val sky: SkyState, val prefs: Prefs,
    /** The aircraft picked with the remote, if any, and whether the map stays centred on it. */
    val selected: String? = null, val following: Boolean = false,
    /** The map shows all of the selected aircraft's flight, not just what is around it. */
    val wholeFlight: Boolean = false,
    /** The order of the list, held still while someone is scrolling through it. */
    val order: List<String> = emptyList(),
) {
    val home get() = prefs.home

    /** Aircraft within range and above the horizon, nearest first. */
    fun near(now: Long) = all(now).filter { it.distance <= prefs.rangeMetres }
    fun all(now: Long) = sightings(if (prefs.filtered) sky.tracks.values.filter { wanted(it.aircraft) } else sky.tracks.values, home.position, home.elevation, now)

    /** Everything known of but the selected one, at its likely position by now, for the map of a whole flight. */
    fun crowd(now: Long): List<Pair<Aircraft, LatLon>> {
        if (!prefs.others) return emptyList()
        val near = sky.tracks.values.filter { it.aircraft.hex != selected && wanted(it.aircraft) }.map { it.aircraft to it.positionAt(now) }
        return near + sky.crowd.filter { it.hex !in sky.tracks && it.hex != selected && wanted(it) }.map { a ->
            val seconds = (now - a.positionAt).coerceIn(0, 600_000) / 1000.0
            a to if (a.speedKt == null || a.track == null) a.position else Geo.move(a.position, a.track, a.speedKt * 0.514444 * seconds)
        }
    }

    /** The same aircraft as [near], in the order that up and down step through. */
    fun listed(now: Long): List<Sighting> {
        val place = order.withIndex().associate { it.value to it.index }
        return near(now).sortedBy { place[it.aircraft.hex] ?: Int.MAX_VALUE }
    }

    /** The aircraft to tell about: the selected one, even when it has left the range, or else the nearest. */
    fun focus(nearest: Nearest, list: List<Sighting>, now: Long): Sighting? {
        val auto = nearest.of(list)
        if (selected == null) return auto
        return list.firstOrNull { it.aircraft.hex == selected } ?: all(now).firstOrNull { it.aircraft.hex == selected } ?: auto
    }

    private fun wanted(a: Aircraft): Boolean {
        if (a.hex == selected) return true
        val airline = Types.isAirlineCallsign(a.callsign ?: "") && !a.military
        return (a.altitudeFt ?: Int.MAX_VALUE) >= prefs.minAltitudeFt && when (prefs.traffic) {
            Traffic.ALL -> true
            Traffic.AIRLINES -> airline
            Traffic.OTHER -> !airline
            Traffic.MILITARY -> a.military
        }
    }
}

/** Remembers which aircraft is nearest, so it does not flicker between two at similar distances. */
class Nearest {
    private var hex: String? = null
    fun of(list: List<Sighting>): Sighting? = pickNearest(hex, list).also { hex = it?.aircraft?.hex }
}

fun lookPhrase(s: Sighting, facing: Int?): String {
    val up = s.elevation
    if (up < -0.5) return "Below the horizon, to the ${Geo.compassName(s.bearing)}"
    if (up >= 75) return "Look straight up"
    val where = if (facing == null) Geo.compassName(s.bearing) else when (Math.floorMod(Math.round(Geo.angleDiff(s.bearing, facing.toDouble()) / 45).toInt(), 8)) {
        0 -> "ahead, past the TV"
        1 -> "ahead and to the right"
        2 -> "right"
        3 -> "behind you, to the right"
        4 -> "behind you"
        5 -> "behind you, to the left"
        6 -> "left"
        else -> "ahead and to the left"
    }
    return if (up < 5) "Look $where, low on the horizon" else "Look $where, ${up.toInt()}° up"
}

val LocalPhotos = staticCompositionLocalOf<suspend (Aircraft) -> Photo?> { Photos::of }

/** A picture of this very aircraft, once it has loaded, or null if there is none. */
@Composable
private fun rememberPhoto(a: Aircraft?): Photo? {
    val load = LocalPhotos.current
    var photo by remember(a?.hex) { mutableStateOf<Photo?>(null) }
    LaunchedEffect(a?.hex, a?.registration) {
        if (a?.registration == null) return@LaunchedEffect
        delay(1200) // not worth asking about an aircraft that is only passed by
        while (photo == null) {
            try {
                photo = load(a)
                break
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                delay(300_000)
            }
        }
    }
    return photo
}

/** What to show of an aircraft: a photo of that very one, or else a drawing of its type. */
class Picture(val photo: Photo?, val drawing: Drawing?, val caption: String, val shape: Shape)

/** Null when pictures are switched off or there is no aircraft. The drawing stands in while a photo loads. */
@Composable
fun rememberPicture(a: Aircraft?, wanted: Pictures): Picture? {
    val photo = rememberPhoto(a.takeIf { wanted == Pictures.ALL || wanted == Pictures.PHOTOS })
    val context = LocalContext.current
    if (a == null || wanted == Pictures.NONE) return null
    if (photo != null) return Picture(photo, null, photo.credit, a.shape)
    if (wanted == Pictures.PHOTOS) return null
    return remember(a.type, a.shape, a.typeName) {
        val drawing = Drawings.of(context, a.type)
        val caption = when {
            drawing == null -> "Drawing: general shape only"
            drawing.type == a.type -> "Drawing: ${a.typeName}"
            else -> "Drawing: similar to ${Types.name(drawing.type) ?: drawing.type}"
        }
        Picture(null, drawing, caption, a.shape)
    }
}

@Composable
fun PictureFrame(p: Picture, maxWidth: Dp, maxHeight: Dp, modifier: Modifier = Modifier) {
    if (p.photo != null) return PhotoFrame(p.photo, maxWidth, maxHeight, modifier)
    Column(modifier) {
        val fill = lerp(Ink.black, Ink.text, 0.16f)
        Canvas(Modifier.size(min(maxWidth, maxHeight * 1.2f), maxHeight)) {
            val d = p.drawing
            if (d == null) aircraft(p.shape, center, 0f, size.height * 0.95f, lerp(Ink.black, Ink.text, 0.4f))
            else {
                val line = 1.5.dp.toPx()
                val k = minOf((size.width - 2 * line) / d.bounds.width, (size.height - 2 * line) / d.bounds.height)
                // Against the left edge, in line with the text around it.
                withTransform({
                    translate(line - d.bounds.left * k, center.y - d.bounds.center.y * k)
                    scale(k, k, Offset.Zero)
                }) {
                    for (part in d.parts) {
                        if (part.filled) drawPath(part.path, fill)
                        drawPath(part.path, Ink.text, style = Stroke(line / k, join = StrokeJoin.Round))
                    }
                }
            }
        }
        Label(p.caption, Type.small.copy(fontSize = Type.small.fontSize * 0.8f), Modifier.widthIn(max = maxWidth).padding(top = 3.dp))
    }
}

/** The whole picture at its own shape, with its credit. Small pictures stay small, so as not to blur. */
@Composable
private fun PhotoFrame(photo: Photo, maxWidth: Dp, maxHeight: Dp, modifier: Modifier = Modifier) {
    val ratio = photo.image.width.toFloat() / photo.image.height
    val width = min(min(maxWidth, maxHeight * ratio), (photo.image.width * 1.25f).dp)
    Column(modifier) {
        Image(photo.image, null, Modifier.size(width, width / ratio).clip(RoundedCornerShape(6.dp)))
        Label(photo.credit, Type.small.copy(fontSize = Type.small.fontSize * 0.8f), Modifier.widthIn(max = maxWidth).padding(top = 3.dp))
    }
}

/** The operator, with the ticket number passengers know (BA178) when it can be told from the callsign. */
fun airlineOf(a: Aircraft, r: Route?): String? {
    val name = r?.airline ?: Types.airline(a.callsign) ?: return if (a.military) "Military" else null
    // Callsigns with letters in the number, like EZY45QX, do not match the ticket.
    val number = r?.flightNumber?.takeIf { a.callsign?.drop(3)?.all(Char::isDigit) == true }
    return if (number == null) name else "$name $number"
}

/** The summary used beside the radar, sky and map: the nearest aircraft in full. */
@Composable
fun NearestSummary(scene: Scene, s: Sighting?, modifier: Modifier = Modifier) {
    val u = scene.prefs.measures
    Column(modifier) {
        if (s == null) {
            EmptySky(scene)
            return@Column
        }
        val a = s.aircraft
        val route = scene.sky.routeFor(s)
        val lead = when {
            a.hex != scene.selected -> "Nearest"
            scene.wholeFlight -> "Whole flight"
            scene.following -> "Following"
            else -> "Selected"
        }
        Label(lead + position(scene, a.hex), Type.small, color = Ink.magenta)
        Label(a.label, Type.title)
        val who = listOfNotNull(airlineOf(a, route), a.typeName).joinToString(", ")
        if (who.isNotEmpty()) Label(who, Type.body, maxLines = 2)
        if (route != null) Label("${route.from.city} (${route.from.code}) to ${route.to.city} (${route.to.code})", Type.body, Modifier.padding(top = 2.dp), Ink.cyan, maxLines = 2)
        else if (scene.sky.routeSettled(a)) Label(tookOff(scene, a) ?: "Airports not listed", Type.body, Modifier.padding(top = 2.dp), Ink.dim)
        Spacer(Modifier.height(6.dp))
        Label("${u.altitude(a.altitudeFt)}   ${u.speed(a.speedKt)}", Type.body)
        a.vertical?.let { v -> Label(v.word + (a.targetFt?.let { " to ${u.altitude(it)}" } ?: ""), Type.body) }
        signalText(scene, s, SystemClock.elapsedRealtime())?.let { Label(it, Type.body, color = Ink.amber, maxLines = 2) }
        Label("${u.distance(s.distance)} away. ${lookPhrase(s, scene.prefs.facing)}.", Type.body, color = Ink.dim, maxLines = 2)
        scene.sky.seen[a.hex]?.let { Label(if (it == 1) "First time seen here" else "Seen here ${seenPhrase(it).lowercase()}", Type.body, color = Ink.amber) }
    }
}

private fun duration(ms: Long) = (ms / 60_000).let { m -> if (m < 60) "$m min" else "${m / 60} h ${m % 60} min" }

/** Says so when the selected aircraft has gone quiet. The app keeps listening for it. */
fun signalText(scene: Scene, s: Sighting, now: Long): String? {
    val a = s.aircraft
    if (a.hex != scene.selected) return null
    if (scene.sky.landed == a.hex) return "On the ground"
    val quiet = s.track.silentFor(now)
    if (quiet < Track.SILENT_MS) return null
    return "No signal for ${duration(quiet)}. " + if (s.track.estimated(now)) "Estimated position." else "Last known position."
}

/** Where a flight without a published route began, if its record goes back to take-off. */
@Composable
fun tookOff(scene: Scene, a: Aircraft): String? {
    val h = scene.sky.history?.takeIf { it.hex == a.hex && it.fromTheGround } ?: return null
    val context = LocalContext.current
    val start = h.fixes.first().position
    val code = remember(start) { Airports.near(context, start, 8_000.0).minByOrNull { Geo.distance(it.position, start) }?.code } ?: return null
    return "Took off from $code. Destination not listed"
}

/** How high the selected aircraft has been, from take-off or as far back as is known, until now. */
@Composable
fun AltitudeGraph(scene: Scene, modifier: Modifier = Modifier) {
    val h = scene.sky.history?.takeIf { it.hex == scene.selected } ?: return
    val fixes = remember(h) { h.fixes.filter { it.altitudeFt != null } }
    val u = scene.prefs.measures
    Column(modifier) {
        if (fixes.size < 2 || fixes.last().at - fixes.first().at < 60_000) {
            Label(if (h.loading) "Loading its altitude so far…" else "Its earlier altitude is not known", Type.small)
            return@Column
        }
        val top = fixes.maxOf { it.altitudeFt!! }
        Label("Altitude, last ${duration(fixes.last().at - fixes.first().at)}. Highest ${u.altitude(top)}", Type.small)
        Canvas(Modifier.fillMaxWidth().weight(1f).padding(top = 4.dp)) {
            val from = fixes.first().at
            val span = (fixes.last().at - from).toFloat()
            val high = maxOf(top, 1_000) * 1.06f
            fun at(f: Fix) = Offset((f.at - from) / span * size.width, size.height * (1 - f.altitudeFt!!.coerceAtLeast(0) / high))
            val area = Path().apply {
                moveTo(0f, size.height)
                for (f in fixes) at(f).let { lineTo(it.x, it.y) }
                lineTo(size.width, size.height)
                close()
            }
            drawPath(area, Ink.cyan.copy(alpha = 0.16f))
            drawLine(Ink.line, Offset(0f, size.height), Offset(size.width, size.height), 1.dp.toPx())
            val dash = PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 5.dp.toPx()))
            for (i in 1 until fixes.size) {
                val gap = fixes[i].gap
                drawLine(Ink.cyan.copy(alpha = if (gap) 0.5f else 1f), at(fixes[i - 1]), at(fixes[i]), 2.dp.toPx(), StrokeCap.Round, if (gap) dash else null)
            }
            drawCircle(Ink.magenta, 3.5.dp.toPx(), at(fixes.last()))
        }
    }
}

/** ", 3 of 14" for a selected aircraft. */
private fun position(scene: Scene, hex: String): String {
    if (hex != scene.selected) return ""
    val list = scene.listed(SystemClock.elapsedRealtime())
    val i = list.indexOfFirst { it.aircraft.hex == hex }
    return if (i < 0) ", out of range" else ", ${i + 1} of ${list.size}"
}

@Composable
fun EmptySky(scene: Scene) {
    val waiting = scene.sky.updatedAt == null
    Label(
        when {
            waiting && scene.sky.failing -> "No flight data"
            waiting -> "Listening…"
            else -> "Quiet sky"
        }, Type.title,
    )
    Label(
        when {
            waiting && scene.sky.failing -> "Can’t reach the flight-data services. Trying again."
            waiting -> "Looking for aircraft near ${scene.home.name}."
            scene.prefs.filtered -> "None of the aircraft you chose to show are within ${scene.prefs.rangeLabel}. Change that under Aircraft in the menu."
            else -> "Nothing within ${scene.prefs.rangeLabel} right now. Choose a wider range in the menu."
        }, Type.body, Modifier.padding(top = 6.dp), Ink.dim, maxLines = 3,
    )
}

/** How the selected row of a list looks. */
fun Modifier.selection(on: Boolean) =
    if (!on) this else background(lerp(Ink.black, Ink.magenta, 0.28f), RoundedCornerShape(4.dp)).border(1.5.dp, Ink.magenta, RoundedCornerShape(4.dp))

@Composable
fun TrafficList(scene: Scene, all: List<Sighting>, rows: Int, modifier: Modifier = Modifier) {
    // Scrolls to keep the selected aircraft in the middle.
    val at = all.indexOfFirst { it.aircraft.hex == scene.selected }
    val list = all.drop((at - rows / 2).coerceIn(0, (all.size - rows).coerceAtLeast(0))).take(rows)
    val u = scene.prefs.measures
    Column(modifier, verticalArrangement = Arrangement.spacedBy(3.dp)) {
        for (s in list) Row(Modifier.selection(s.aircraft.hex == scene.selected).padding(horizontal = 6.dp, vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
            Label(s.aircraft.label, Type.mono, Modifier.width(96.dp))
            val r = scene.sky.routeFor(s)
            Label(if (r != null) "${r.from.code}–${r.to.code}" else s.aircraft.type ?: "", Type.mono, Modifier.weight(1f), Ink.dim)
            Label("${u.distance(s.distance)} ${Geo.compassShort(s.bearing)}", Type.mono, color = Ink.altitude(s.aircraft.altitudeFt))
        }
    }
}
