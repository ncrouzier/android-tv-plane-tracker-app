package tv.overhead.model

import kotlin.math.abs

/** Where an aircraft was at a moment, in milliseconds since 1970. [gap]: nobody heard it between the last one and this. */
data class Fix(val position: LatLon, val altitudeFt: Int?, val at: Long, val gap: Boolean = false)

/** The flight so far of the selected aircraft. [loading] until its past has been asked for. */
data class History(val hex: String, val fixes: List<Fix> = emptyList(), val loading: Boolean = true) {
    /** Adds what was just heard, unless it is old news. */
    operator fun plus(f: Fix): History {
        val last = fixes.lastOrNull() ?: return copy(fixes = listOf(f))
        if (f.at < last.at + 4_000) return this
        return copy(fixes = fixes + f.copy(gap = f.at - last.at > GAP_MS))
    }

    /** Puts the recorded past in front of what has been heard since. */
    fun after(past: List<Fix>): History {
        val now = fixes.dropWhile { it.at <= (past.lastOrNull()?.at ?: Long.MIN_VALUE) }
        val join = now.take(1).map { it.copy(gap = past.isNotEmpty() && it.at - past.last().at > GAP_MS) }
        return copy(fixes = past + join + now.drop(1), loading = false)
    }

    /** True when it was followed from take-off, near enough. */
    val fromTheGround get() = (fixes.firstOrNull()?.altitudeFt ?: Int.MAX_VALUE) < 5_000 && fixes.size > 2

    companion object {
        const val GAP_MS = 300_000L

        /**
         * Leaves out the fixes that a straight line at a steady speed and climb would give anyway, so that a
         * whole day's flight is quick to draw.
         */
        fun thin(all: List<Fix>): List<Fix> {
            if (all.size < 3) return all
            val keep = BooleanArray(all.size)
            keep[0] = true
            keep[all.lastIndex] = true
            val todo = ArrayDeque<Pair<Int, Int>>()
            // Gaps are kept as they are, both ends.
            var start = 0
            for (i in 1..all.lastIndex) if (all[i].gap) { keep[i - 1] = true; keep[i] = true; todo += start to i - 1; start = i }
            todo += start to all.lastIndex
            while (todo.isNotEmpty()) {
                val (a, b) = todo.removeLast()
                if (b - a < 2) continue
                val from = all[a]; val to = all[b]
                var worst = 1.0
                var at = -1
                val path = Geo.distance(from.position, to.position)
                val way = Geo.bearing(from.position, to.position)
                for (i in a + 1 until b) {
                    val f = all[i]
                    val k = (f.at - from.at).toDouble() / (to.at - from.at).coerceAtLeast(1)
                    val aside = Geo.distance(f.position, Geo.move(from.position, way, path * k)) / 400
                    val high = if (f.altitudeFt == null || from.altitudeFt == null || to.altitudeFt == null) 0.0
                    else abs(f.altitudeFt - (from.altitudeFt + (to.altitudeFt - from.altitudeFt) * k)) / 200
                    if (maxOf(aside, high) > worst) { worst = maxOf(aside, high); at = i }
                }
                if (at < 0) continue
                keep[at] = true
                todo += a to at
                todo += at to b
            }
            return all.filterIndexed { i, _ -> keep[i] }
        }
    }
}
