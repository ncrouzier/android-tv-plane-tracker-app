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
    val focus = nearest.of(list)
    val measurer = rememberTextMeasurer(64)
    val labels = remember { Labeller() }
    val prefs = scene.prefs
    val home = scene.home.position
    val box = prefs.mapBox

    Box(Modifier.fillMaxSize()) {
        // The map only redraws when a tile arrives, not on every frame.
        fun worldPx(height: Float) = Mercator.worldMetres(home.lat) / prefs.rangeMetres * height * 0.46 * prefs.mapZoom
        val filter = remember(prefs.mapStyle, Ink.tint) { mapFilter(prefs.mapStyle, Ink.tint) }
        if (prefs.mapStyle != MapStyle.NONE) Canvas(Modifier.fillMaxSize()) {
            tiles.version
            val world = worldPx(size.height)
            val z = floor(log2(world / 256) - 0.35).toInt().coerceIn(2, 18)
            val n = 1 shl z
            val tile = world / n
            val left = Mercator.x(home.lon) * world - size.width / 2
            val top = Mercator.y(home.lat) * world - size.height / 2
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
            val world = worldPx(size.height)
            fun at(p: LatLon): Offset {
                var dx = Mercator.x(p.lon) - Mercator.x(home.lon)
                dx -= Math.round(dx) // across the date line
                return center + Offset((dx * world).toFloat(), ((Mercator.y(p.lat) - Mercator.y(home.lat)) * world).toFloat())
            }
            val r = size.height * 0.46f * prefs.mapZoom.toFloat()
            drawCircle(Ink.dim.copy(alpha = 0.6f), r, center, style = Stroke(1.dp.toPx()))
            drawCircle(Ink.dim.copy(alpha = 0.4f), r / 2, center, style = Stroke(1.dp.toPx()))
            val rangeText = textAt(measurer, prefs.rangeLabel, Type.small.copy(color = Ink.text), center + Offset(0f, r - 2.dp.toPx()), anchorY = 1f)
            drawCircle(Ink.black, 6.dp.toPx(), center)
            drawCircle(Ink.text, 4.dp.toPx(), center)

            val shown = scene.all(now.value)
            labels.begin(shown)
            if (box != MapBox.NONE) {
                val w = 390.dp.toPx(); val h = (if (box == MapBox.TOP_RIGHT) 256.dp + UnderStatus else 256.dp).toPx()
                labels.reserve(Rect(Offset(if (box.right) size.width - w else 0f, if (box.top) 0f else size.height - h), Size(w, h)))
            }
            val bounds = Rect(Offset(SafeX.toPx() / 2, 56.dp.toPx()), Offset(size.width - SafeX.toPx() / 2, size.height - 30.dp.toPx()))
            labels.reserve(Rect(center, 8.dp.toPx()))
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
            aircraftWithLabels(marks, focus?.aircraft?.hex, measurer, labels, bounds, prefs, backdrop = true)
        }
        if (box != MapBox.NONE) NearestSummary(
            scene, focus,
            Modifier.align(if (box.top) (if (box.right) Alignment.TopEnd else Alignment.TopStart) else if (box.right) Alignment.BottomEnd else Alignment.BottomStart)
                .padding(horizontal = SafeX - 16.dp, vertical = SafeY).padding(top = if (box == MapBox.TOP_RIGHT) UnderStatus else 0.dp).width(330.dp)
                .background(Ink.black.copy(alpha = 0.82f), RoundedCornerShape(6.dp)).padding(horizontal = 16.dp, vertical = 12.dp),
        )
        if (prefs.mapStyle != MapStyle.NONE) Label(
            "© OpenStreetMap contributors", Type.small,
            Modifier.align(if (box == MapBox.BOTTOM_RIGHT) Alignment.BottomStart else Alignment.BottomEnd).padding(horizontal = SafeX - 16.dp, vertical = SafeY)
                .background(Ink.black.copy(alpha = 0.7f)).padding(horizontal = 6.dp, vertical = 2.dp),
        )
    }
}
