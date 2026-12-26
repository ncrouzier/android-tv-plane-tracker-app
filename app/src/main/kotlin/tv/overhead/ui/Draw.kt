package tv.overhead.ui

import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.unit.dp
import tv.overhead.data.LabelStyle
import tv.overhead.data.Prefs
import tv.overhead.model.Shape
import tv.overhead.model.Sighting

/** Silhouettes seen from below, nose up, in a box from -10 to 10. */
private object Silhouettes {
    private fun poly(vararg p: Float) = Path().apply {
        moveTo(p[0], p[1])
        for (i in 2 until p.size step 2) lineTo(p[i], p[i + 1])
        // Mirror back up the other side.
        for (i in p.size - 2 downTo 0 step 2) lineTo(-p[i], p[i + 1])
        close()
    }

    val jet = poly(0f, -10f, 0.9f, -8.8f, 1.2f, -7f, 1.2f, -2.6f, 9.6f, 3.4f, 9.6f, 5f, 1.2f, 2.4f, 0.9f, 6.6f, 3.9f, 8.8f, 3.9f, 10f, 0f, 9f)
    val light = poly(0f, -7f, 0.9f, -6f, 1.1f, -3.6f, 9.4f, -3.2f, 9.4f, -0.6f, 1.1f, -0.2f, 0.5f, 5.2f, 3.4f, 5.6f, 3.4f, 7.2f, 0f, 7.4f)
    val heliBody = poly(0f, -6.5f, 1.8f, -4.8f, 2f, -0.5f, 0.6f, 2.2f, 0.45f, 7.4f, 2f, 7.6f, 2f, 8.8f, 0f, 9f)
}

fun DrawScope.aircraft(shape: Shape, at: Offset, heading: Float, size: Float, color: Color) = withTransform({
    translate(at.x, at.y)
    rotate(heading, Offset.Zero)
    scale(size / 20f, size / 20f, Offset.Zero)
}) {
    when (shape) {
        Shape.JET -> drawPath(Silhouettes.jet, color)
        Shape.LIGHT -> drawPath(Silhouettes.light, color)
        Shape.HELICOPTER -> {
            drawPath(Silhouettes.heliBody, color)
            drawLine(color, Offset(-7f, -9f), Offset(7f, 5f), 1.1f)
            drawLine(color, Offset(7f, -9f), Offset(-7f, 5f), 1.1f)
        }
    }
}

fun DrawScope.textAt(m: TextMeasurer, s: String, style: TextStyle, at: Offset, anchorX: Float = 0.5f, anchorY: Float = 0.5f): Rect {
    val r = m.measure(s, style)
    val topLeft = Offset(at.x - r.size.width * anchorX, at.y - r.size.height * anchorY)
    drawText(r, topLeft = topLeft)
    return Rect(topLeft, Size(r.size.width.toFloat(), r.size.height.toFloat()))
}

/**
 * Places aircraft labels so they do not cover each other. Remembers which side each label
 * was on so that labels do not hop about as aircraft move.
 */
class Labeller {
    private val sides = HashMap<String, Int>()
    private val taken = ArrayList<Rect>()

    fun begin(live: Collection<Sighting>) {
        taken.clear()
        if (sides.size > 300) sides.keys.retainAll(live.mapTo(HashSet()) { it.aircraft.hex })
    }

    fun reserve(r: Rect) { taken += r }
    fun free(r: Rect) = taken.none { it.overlaps(r) }

    /** Returns the top left corner for a label of [size], or null if there is no room. */
    fun place(hex: String, at: Offset, gap: Float, size: Size, bounds: Rect, must: Boolean): Offset? {
        val last = sides[hex] ?: 0
        for (i in 0 until 4) {
            val side = (last + i) % 4
            val x = if (side < 2) at.x + gap else at.x - gap - size.width
            val y = if (side % 2 == 0) at.y - size.height * 0.5f else at.y + gap * 0.6f
            val r = Rect(Offset(x, y), size)
            val fits = r.left >= bounds.left && r.right <= bounds.right && r.top >= bounds.top && r.bottom <= bounds.bottom
            if (fits && taken.none { it.overlaps(r) }) {
                sides[hex] = side
                taken += r
                return r.topLeft
            }
        }
        if (!must) return null
        val r = Rect(Offset(at.x + gap, at.y - size.height / 2), size)
        taken += r
        return r.topLeft
    }
}

/** The corners of a square around something, like a camera's viewfinder. */
private fun DrawScope.corners(at: Offset, half: Float, backdrop: Boolean) {
    val arm = half * 0.55f
    val path = Path().apply {
        for (x in listOf(-1, 1)) for (y in listOf(-1, 1)) {
            moveTo(at.x + x * half, at.y + y * (half - arm))
            lineTo(at.x + x * half, at.y + y * half)
            lineTo(at.x + x * (half - arm), at.y + y * half)
        }
    }
    if (backdrop) drawPath(path, Ink.black.copy(alpha = 0.75f), style = Stroke(5.dp.toPx()))
    drawPath(path, Ink.text, style = Stroke(2.5.dp.toPx()))
}

/** One aircraft ready to draw: where it is on screen, which way it points and how strongly to show it. */
class Mark(val s: Sighting, val at: Offset, val heading: Float, val alpha: Float = 1f, val withLabel: Boolean = true)

/**
 * Draws all the aircraft, then a two-line label for each: who it is, then how high. The focused
 * aircraft is drawn on top and gets first choice of label position. The [selected] one has a frame around it.
 */
fun DrawScope.aircraftWithLabels(
    marks: List<Mark>, focus: String?, m: TextMeasurer, labels: Labeller, bounds: Rect, prefs: Prefs, backdrop: Boolean = false, selected: String? = null,
) {
    val order = marks.sortedByDescending { it.s.aircraft.hex == focus }
    fun sizeOf(k: Mark) = (if (k.s.aircraft.hex == focus) 30.dp else if (k.s.aircraft.shape == Shape.JET) 22.dp else 18.dp).toPx() * (1 + (prefs.labelScale - 1) * 0.7f)
    fun colorOf(k: Mark) = when {
        k.s.aircraft.emergency -> Ink.red
        k.s.aircraft.hex == focus -> Ink.magenta
        else -> Ink.altitude(k.s.aircraft.altitudeFt)
    }
    for (k in order.asReversed()) {
        val shape = k.s.aircraft.shape
        if (backdrop) aircraft(shape, k.at, k.heading, sizeOf(k) + 5.dp.toPx(), Ink.black.copy(alpha = 0.75f))
        aircraft(shape, k.at, k.heading, sizeOf(k), colorOf(k).copy(alpha = k.alpha))
        labels.reserve(Rect(k.at, sizeOf(k) * 0.4f))
    }
    val frame = 5.dp.toPx()
    marks.firstOrNull { it.s.aircraft.hex == selected }?.let {
        val half = sizeOf(it) / 2 + frame
        corners(it.at, half, backdrop)
        labels.reserve(Rect(it.at, half + 3.dp.toPx()))
    }
    val style = Type.small.let { it.copy(fontSize = it.fontSize * prefs.labelScale) }
    for (k in order) {
        if (!k.withLabel) continue
        val a = k.s.aircraft
        val focused = a.hex == focus
        if (prefs.labels == LabelStyle.NONE && !focused) continue
        val name = m.measure(a.label, style.copy(color = if (focused) Ink.magenta else Ink.text))
        val climb = a.climbFpm ?: 0
        val arrow = if (climb > 400) " ↑" else if (climb < -400) " ↓" else ""
        val alt = if (prefs.labels == LabelStyle.NAME) null else m.measure(prefs.measures.altitude(a.altitudeFt) + arrow, style.copy(color = if (focused) Ink.text else colorOf(k)))
        val box = Size(maxOf(name.size.width, alt?.size?.width ?: 0).toFloat(), (name.size.height + (alt?.size?.height ?: 0)).toFloat())
        val p = labels.place(a.hex, k.at, if (a.hex == selected) sizeOf(k) / 2 + frame + 6.dp.toPx() else sizeOf(k) * 0.62f, box, bounds, must = focused) ?: continue
        if (backdrop) {
            val pad = 4.dp.toPx()
            drawRoundRect(Ink.black.copy(alpha = 0.72f), Offset(p.x - pad, p.y - pad / 2), Size(box.width + 2 * pad, box.height + pad), CornerRadius(pad))
        }
        val alpha = k.alpha.coerceAtLeast(0.8f)
        drawText(name, topLeft = p, alpha = alpha)
        if (alt != null) drawText(alt, topLeft = Offset(p.x, p.y + name.size.height), alpha = alpha)
    }
}
