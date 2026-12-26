package tv.overhead.ui

import android.graphics.BitmapFactory
import android.os.SystemClock
import androidx.collection.LruCache
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import tv.overhead.data.Http
import tv.overhead.data.MapBox
import tv.overhead.data.MapStyle
import tv.overhead.model.*
import kotlin.math.*

/** Web Mercator, in units of the whole world being 1 wide. */
object Mercator {
    fun x(lon: Double) = (lon + 180) / 360
    fun y(lat: Double): Double {
        val s = sin(Math.toRadians(lat.coerceIn(-85.0, 85.0)))
        return 0.5 - ln((1 + s) / (1 - s)) / (4 * PI)
    }
    fun worldMetres(lat: Double) = 2 * PI * 6_378_137.0 * cos(Math.toRadians(lat))
}

data class TileKey(val z: Int, val x: Int, val y: Int)

class Tiles(private val scope: CoroutineScope, private val fetch: (TileKey) -> ByteArray) {
    private val cache = LruCache<TileKey, ImageBitmap>(90)
    private val pending = HashSet<TileKey>()
    private val retryAt = HashMap<TileKey, Long>()
    private val two = Semaphore(2) // OpenStreetMap asks for no more than two connections
    var version by mutableIntStateOf(0)
        private set

    fun get(k: TileKey): ImageBitmap? {
        cache[k]?.let { return it }
        if (k !in pending && (retryAt[k] ?: 0) <= SystemClock.elapsedRealtime()) {
            pending += k
            scope.launch {
                val image = withContext(Dispatchers.IO) {
                    two.withPermit { runCatching { fetch(k).let { BitmapFactory.decodeByteArray(it, 0, it.size) }.asImageBitmap() }.getOrNull() }
                }
                pending -= k
                if (image != null) cache.put(k, image) else retryAt[k] = SystemClock.elapsedRealtime() + 30_000
                version++
            }
        }
        return null
    }
}

/** Room for the clock and status in the top right corner. */
private val UnderStatus = 34.dp

/** Turns OpenStreetMap's daylight colours into a dim shade of the theme that suits a dark room, or only dims them. */
private fun mapFilter(style: MapStyle, tint: Color?): ColorFilter {
    if (style == MapStyle.COLOUR) return ColorFilter.colorMatrix(ColorMatrix().apply { setToScale(0.72f, 0.72f, 0.72f, 1f) })
    val t = tint ?: Color.White
    fun row(r: Float, g: Float, b: Float, base: Float, k: Float) = floatArrayOf(r * k, g * k, b * k, 0f, base * k)
    return ColorFilter.colorMatrix(ColorMatrix(
        row(-0.20f, -0.46f, -0.08f, 200f, t.red) + row(-0.20f, -0.48f, -0.08f, 212f, t.green) +
            row(-0.20f, -0.48f, -0.08f, 224f, t.blue) + floatArrayOf(0f, 0f, 0f, 1f, 0f),
    ))
}

@Composable
fun MapScreen(scene: Scene, fetch: (TileKey) -> ByteArray = { Http.get("https://tile.openstreetmap.org/${it.z}/${it.x}/${it.y}.png") }) {
    val scope = rememberCoroutineScope()
    val tiles = remember { Tiles(scope, fetch) }
    val now = rememberNow(66)
    val second by rememberNow(1000)
    val nearest = remember { Nearest() }
    val list = scene.near(second)
    val focus = scene.focus(nearest, list, second)
    val measurer = rememberTextMeasurer(64)
    val labels = remember { Labeller() }
    val prefs = scene.prefs
    val home = scene.home.position
    val box = prefs.mapBox

    var height by remember { mutableFloatStateOf(1080f) }
    val world = Mercator.worldMetres(home.lat) / prefs.rangeMetres * height * 0.46 * prefs.mapZoom
    // The middle of the screen, as a pixel of the whole world: the TV, or the aircraft being followed.
    val followed = if (scene.following) scene.sky.tracks[scene.selected] else null
    val middle by remember(followed, home, world) {
        derivedStateOf {
            val p = followed?.positionAt(now.value) ?: home
            Pair(Math.round(Mercator.x(p.lon) * world), Math.round(Mercator.y(p.lat) * world))
        }
    }

    Box(Modifier.fillMaxSize().onSizeChanged { height = it.height.toFloat() }) {
        // The map only redraws when a tile arrives or the middle moves by a pixel, not on every frame.
        val filter = remember(prefs.mapStyle, Ink.tint) { mapFilter(prefs.mapStyle, Ink.tint) }
        if (prefs.mapStyle != MapStyle.NONE) Canvas(Modifier.fillMaxSize()) {
            tiles.version
            val z = floor(log2(world / 256) - 0.35).toInt().coerceIn(2, 18)
            val n = 1 shl z
            val tile = world / n
            val left = middle.first - size.width / 2.0
            val top = middle.second - size.height / 2.0
            for (ty in floor(top / tile).toInt()..floor((top + size.height) / tile).toInt()) {
                if (ty !in 0 until n) continue
                for (tx in floor(left / tile).toInt()..floor((left + size.width) / tile).toInt()) {
                    val image = tiles.get(TileKey(z, Math.floorMod(tx, n), ty)) ?: continue
                    val x0 = (tx * tile - left).roundToInt(); val x1 = ((tx + 1) * tile - left).roundToInt()
                    val y0 = (ty * tile - top).roundToInt(); val y1 = ((ty + 1) * tile - top).roundToInt()
                    drawImage(image, dstOffset = IntOffset(x0, y0), dstSize = IntSize(x1 - x0, y1 - y0), colorFilter = filter)
                }
            }
        }
        Canvas(Modifier.fillMaxSize()) {
            val (mx, my) = middle
            fun at(p: LatLon): Offset {
                var dx = Mercator.x(p.lon) - mx / world
                dx -= Math.round(dx) // across the date line
                return center + Offset((dx * world).toFloat(), (Mercator.y(p.lat) * world - my).toFloat())
            }
            val tv = at(home)
            val r = size.height * 0.46f * prefs.mapZoom.toFloat()
            drawCircle(Ink.dim.copy(alpha = 0.6f), r, tv, style = Stroke(1.dp.toPx()))
            drawCircle(Ink.dim.copy(alpha = 0.4f), r / 2, tv, style = Stroke(1.dp.toPx()))
            val rangeText = textAt(measurer, prefs.rangeLabel, Type.small.copy(color = Ink.text), tv + Offset(0f, r - 2.dp.toPx()), anchorY = 1f)
            drawCircle(Ink.black, 6.dp.toPx(), tv)
            drawCircle(Ink.text, 4.dp.toPx(), tv)

            val shown = scene.all(now.value)
            labels.begin(shown)
            if (box != MapBox.NONE) {
                val k = prefs.boxSize.scale
                val w = (SafeX + 330.dp * k).toPx(); val h = (SafeY + 230.dp * k + if (box == MapBox.TOP_RIGHT) UnderStatus else 0.dp).toPx()
                labels.reserve(Rect(Offset(if (box.right) size.width - w else 0f, if (box.top) 0f else size.height - h), Size(w, h)))
            }
            val bounds = Rect(Offset(SafeX.toPx() / 2, 56.dp.toPx()), Offset(size.width - SafeX.toPx() / 2, size.height - 30.dp.toPx()))
            labels.reserve(Rect(tv, 8.dp.toPx()))
            labels.reserve(rangeText)
            val marks = shown.mapNotNull { s ->
                val p = at(s.position)
                if (p.x < -40 || p.y < -40 || p.x > size.width + 40 || p.y > size.height + 40) return@mapNotNull null
                val focused = s.aircraft.hex == focus?.aircraft?.hex
                val color = if (focused) Ink.magenta else Ink.altitude(s.aircraft.altitudeFt)
                val pts = s.track.trail.map(::at) + p
                if (prefs.trails) for (i in 1 until pts.size) drawLine(color.copy(alpha = 0.7f * i / pts.size), pts[i - 1], pts[i], 2.dp.toPx())
                Mark(s, p, (s.aircraft.track ?: 0.0).toFloat(), withLabel = bounds.contains(p))
            }
            aircraftWithLabels(marks, focus?.aircraft?.hex, measurer, labels, bounds, prefs, backdrop = true, selected = scene.selected)
            // Zoomed in, the selected aircraft may be off the screen: point to it.
            if (scene.selected != null && focus != null) {
                val p = at((shown.firstOrNull { it.aircraft.hex == scene.selected } ?: focus).position)
                if (!Rect(Offset.Zero, size).contains(p)) {
                    val edge = 34.dp.toPx()
                    val d = p - center
                    val k = minOf((size.width / 2 - edge) / abs(d.x).coerceAtLeast(1f), (size.height / 2 - edge) / abs(d.y).coerceAtLeast(1f))
                    withTransform({ translate(center.x + d.x * k, center.y + d.y * k); rotate(Math.toDegrees(atan2(d.x, -d.y).toDouble()).toFloat(), Offset.Zero) }) {
                        val e = 12.dp.toPx()
                        val arrow = Path().apply { moveTo(0f, -e); lineTo(e, e); lineTo(0f, e * 0.45f); lineTo(-e, e); close() }
                        drawPath(arrow, Ink.black, style = Stroke(6.dp.toPx()))
                        drawPath(arrow, Ink.magenta)
                    }
                }
            }
        }
        if (box != MapBox.NONE) Box(
            Modifier.align(if (box.top) (if (box.right) Alignment.TopEnd else Alignment.TopStart) else if (box.right) Alignment.BottomEnd else Alignment.BottomStart)
                .padding(horizontal = SafeX - 16.dp, vertical = SafeY).padding(top = if (box == MapBox.TOP_RIGHT) UnderStatus else 0.dp),
        ) {
            val d = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(d.density * prefs.boxSize.scale, d.fontScale)) {
                NearestSummary(
                    scene, focus,
                    Modifier.width(330.dp).background(Ink.black.copy(alpha = 0.82f), RoundedCornerShape(6.dp)).padding(horizontal = 16.dp, vertical = 12.dp),
                )
            }
        }
        if (prefs.mapStyle != MapStyle.NONE) Label(
            "© OpenStreetMap contributors", Type.small,
            Modifier.align(if (box == MapBox.BOTTOM_RIGHT) Alignment.BottomStart else Alignment.BottomEnd).padding(horizontal = SafeX - 16.dp, vertical = SafeY)
                .background(Ink.black.copy(alpha = 0.7f)).padding(horizontal = 6.dp, vertical = 2.dp),
        )
    }
}
