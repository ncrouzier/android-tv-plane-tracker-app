package tv.overhead.data

import tv.overhead.model.Geo
import tv.overhead.model.LatLon
import tv.overhead.model.Aircraft
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.max

/** The part of the world that the map shows. [east] is more than 180 across the date line. [around] is what matters most in it. */
data class Area(val south: Double, val west: Double, val north: Double, val east: Double, val around: LatLon)

/** Part of a fixed grid over the world. The largest circle that can be asked for covers one. */
data class Cell(val row: Int, val column: Int) {
    val centre get() = LatLon((row + 0.5) * HEIGHT, (column + 0.5) * 360 / columns(row) - 180)

    companion object {
        const val HEIGHT = 5.625
        private fun columns(row: Int): Int {
            val widest = max(cos(Math.toRadians(row * HEIGHT)), cos(Math.toRadians((row + 1) * HEIGHT)))
            return Math.ceil(360 / HEIGHT * widest).toInt().coerceAtLeast(1)
        }

        /** The cells in [a], the ones closest to what matters first. */
        fun covering(a: Area, most: Int = 100): List<Cell> {
            val rows = floor(a.south.coerceIn(-80.0, 80.0) / HEIGHT).toInt()..floor(a.north.coerceIn(-80.0, 80.0) / HEIGHT).toInt()
            return rows.flatMap { r ->
                val n = columns(r)
                (floor((a.west + 180) / 360 * n).toInt()..floor((a.east + 180) / 360 * n).toInt()).map { Cell(r, Math.floorMod(it, n)) }
            }.distinct().sortedBy { Geo.distance(a.around, it.centre) }.take(most)
        }
    }
}

/** All the aircraft in an area, gathered a cell at a time. The feed allows one request a second, and this is not its most important use. */
class Crowd {
    private class Part(val at: Long, val aircraft: List<Aircraft>, val heardAt: Long)
    private val parts = HashMap<Cell, Part>()

    /** Which cell to ask for, or null if all are recent. Those without any aircraft, as over oceans, are asked for less often. */
    fun next(area: Area, now: Long): Cell? {
        val cells = Cell.covering(area)
        parts.keys.retainAll(cells.toSet())
        return cells.firstOrNull { it !in parts }
            ?: cells.filter { now - parts.getValue(it).at > if (parts.getValue(it).aircraft.isEmpty()) QUIET_MS else BUSY_MS }.minByOrNull { parts.getValue(it).at }
    }

    /** [heard] is null if asking failed. What was there before then stays for a while. */
    fun put(cell: Cell, heard: List<Aircraft>?, now: Long) {
        val old = parts[cell]
        parts[cell] = if (heard != null) Part(now, heard, now) else Part(now, old?.aircraft?.takeIf { now - old.heardAt < STALE_MS }.orEmpty(), old?.heardAt ?: now)
    }

    /** Circles overlap, so the latest word on each aircraft counts. */
    fun all(): List<Aircraft> {
        val best = HashMap<String, Aircraft>()
        for (p in parts.values) for (a in p.aircraft) if (a.positionAt > (best[a.hex]?.positionAt ?: Long.MIN_VALUE)) best[a.hex] = a
        return best.values.toList()
    }

    companion object {
        private const val BUSY_MS = 60_000L
        private const val QUIET_MS = 600_000L
        private const val STALE_MS = 600_000L
    }
}
