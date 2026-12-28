package tv.overhead.model

import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.min

/** One aircraft as reported by a feed. [positionAt] is on the elapsedRealtime clock. */
data class Aircraft(
    val hex: String,
    val callsign: String?,
    val registration: String?,
    val type: String?,
    val description: String?,
    val category: String?,
    val position: LatLon,
    val altitudeFt: Int?,
    val geometricAltFt: Int?,
    val speedKt: Double?,
    val track: Double?,
    val climbFpm: Int?,
    val squawk: String?,
    val military: Boolean,
    val positionAt: Long,
    /** The altitude set in the autopilot, which many airliners send. */
    val selectedAltFt: Int? = null,
) {
    val label get() = callsign ?: registration ?: hex.uppercase()
    val emergency get() = squawk == "7500" || squawk == "7600" || squawk == "7700"
    val typeName get() = Types.name(type) ?: description ?: type
    val vertical
        get() = when {
            climbFpm == null -> null
            climbFpm > 400 -> Vertical.CLIMBING
            climbFpm < -400 -> Vertical.DESCENDING
            else -> Vertical.LEVEL
        }

    /**
     * Where the climb or descent will end. Sent in steps of 16 ft, so rounded. Pilots set the next altitude
     * early, or the one to climb to if they must abandon a landing, so it only counts if it lies ahead.
     */
    val targetFt: Int?
        get() {
            val to = selectedAltFt?.let { (it + 50) / 100 * 100 } ?: return null
            val left = to - (altitudeFt ?: return null)
            return to.takeIf { if (vertical == Vertical.CLIMBING) left >= 100 else vertical == Vertical.DESCENDING && left <= -100 }
        }
    val shape
        get() = when {
            category == "A7" || type in Types.HELICOPTERS -> Shape.HELICOPTER
            category == "A1" || category?.startsWith("B") == true -> Shape.LIGHT
            else -> Shape.JET
        }
}

enum class Vertical(val word: String) { CLIMBING("Climbing"), DESCENDING("Descending"), LEVEL("Level") }

enum class Shape { JET, LIGHT, HELICOPTER }

/**
 * An aircraft plus what is needed to draw it smoothly: between reports it is carried
 * forward along its track, and when a report disagrees with that guess the error is
 * eased away instead of making the aircraft jump.
 */
data class Track(
    val aircraft: Aircraft,
    val trail: List<LatLon>,
    private val offset: LatLon = LatLon(0.0, 0.0),
    private val offsetAt: Long = 0,
    /** Carry on along the last heading for hours without a signal, as over an ocean. */
    private val coast: Boolean = false,
) {
    fun positionAt(now: Long): LatLon {
        val p = reckon(now)
        val k = exp(-(now - offsetAt).coerceAtLeast(0) / EASE_MS)
        return LatLon(p.lat + offset.lat * k, p.lon + offset.lon * k)
    }

    private fun reckon(now: Long): LatLon {
        val a = aircraft
        if (a.speedKt == null || a.track == null) return a.position
        val seconds = min(now - a.positionAt, if (coast && (a.altitudeFt ?: 0) > COAST_ABOVE_FT) MAX_COAST_MS else MAX_RECKON_MS).coerceAtLeast(0) / 1000.0
        return Geo.move(a.position, a.track, a.speedKt * KT_TO_MS * seconds)
    }

    fun silentFor(now: Long) = (now - aircraft.positionAt).coerceAtLeast(0)
    /** True when the position is being worked out, not reported. */
    fun estimated(now: Long) = coast && silentFor(now) > SILENT_MS && (aircraft.altitudeFt ?: 0) > COAST_ABOVE_FT && aircraft.speedKt != null && aircraft.track != null

    companion object {
        const val SILENT_MS = 60_000L
        private const val MAX_COAST_MS = 10 * 3_600_000L
        // Lower than this it has probably landed.
        const val COAST_ABOVE_FT = 10_000
        private const val EASE_MS = 1500.0
        private const val MAX_RECKON_MS = 45_000L
        private const val DROP_MS = 60_000L
        private const val TRAIL_POINTS = 60

        /** [keep] is never dropped, however long it has been silent. */
        fun merge(old: Map<String, Track>, reports: List<Aircraft>, now: Long, keep: String? = null): Map<String, Track> {
            val out = LinkedHashMap<String, Track>()
            // Keep aircraft that were missed by one or two updates.
            old.values.filterTo(ArrayList()) { now - it.aircraft.positionAt < DROP_MS || it.aircraft.hex == keep }
                .forEach { out[it.aircraft.hex] = if (it.coast == (it.aircraft.hex == keep)) it else it.copy(coast = !it.coast) }
            for (a in reports) {
                if (now - a.positionAt >= DROP_MS) continue
                val prev = old[a.hex]
                if (prev == null) {
                    out[a.hex] = Track(a, listOf(a.position), coast = a.hex == keep)
                    continue
                }
                if (a.positionAt < prev.aircraft.positionAt) continue // an older report from another feed
                val shown = prev.positionAt(now)
                val fresh = Track(a, prev.trail).reckon(now)
                val jump = Geo.distance(shown, fresh)
                val moved = Geo.distance(prev.trail.last(), a.position) > 150
                out[a.hex] = Track(
                    aircraft = a,
                    trail = if (moved) (prev.trail + a.position).takeLast(TRAIL_POINTS) else prev.trail,
                    offset = if (jump < 20_000) LatLon(shown.lat - fresh.lat, shown.lon - fresh.lon) else LatLon(0.0, 0.0),
                    offsetAt = now,
                    coast = a.hex == keep,
                )
            }
            return out
        }
    }
}

/** An aircraft as seen from the TV at one moment. */
data class Sighting(
    val track: Track,
    val position: LatLon,
    val distance: Double,
    val bearing: Double,
    val elevation: Double,
) {
    val aircraft get() = track.aircraft
}

fun sightings(tracks: Collection<Track>, home: LatLon, homeElevation: Double, now: Long): List<Sighting> =
    tracks.map { t ->
        val p = t.positionAt(now)
        val d = Geo.distance(home, p)
        val alt = (t.aircraft.geometricAltFt ?: t.aircraft.altitudeFt ?: 0) * FT_TO_M
        Sighting(t, p, d, Geo.bearing(home, p), Geo.elevation(d, alt - homeElevation))
    }.sortedBy { it.distance }

/** The nearest aircraft, sticking with [previous] until another is clearly closer. */
fun pickNearest(previous: String?, list: List<Sighting>): Sighting? {
    val first = list.firstOrNull() ?: return null
    val held = list.firstOrNull { it.aircraft.hex == previous } ?: return first
    return if (first.distance < held.distance * 0.85) first else held
}

data class Airport(val code: String, val city: String, val position: LatLon)

/** What an aircraft is doing, to check a published route against. [start] is where it took off, if that is known. */
data class Flying(val position: LatLon, val track: Double? = null, val climbFpm: Int? = null, val altitudeFt: Int? = null, val start: LatLon? = null)

data class Route(val airline: String?, val from: Airport, val to: Airport, val flightNumber: String? = null) {
    /** Published routes are sometimes out of date. Only trust one the aircraft could plausibly be flying. */
    fun plausibleFor(p: LatLon): Boolean {
        val direct = Geo.distance(from.position, to.position)
        val via = Geo.distance(from.position, p) + Geo.distance(p, to.position)
        return via < direct * 1.25 + 150_000
    }

    /** True if the aircraft is known to have taken off from another airport. */
    fun startsElsewhere(f: Flying) = f.start != null && Geo.distance(f.start, from.position) > 60_000

    /**
     * True if the aircraft is plainly on another flight: it took off somewhere else, or is leaving the airport that
     * it should be arriving at. Allows for the turns that are usual around airports and in holding patterns.
     */
    fun contradictedBy(f: Flying): Boolean {
        if (startsElsewhere(f)) return true
        if (f.track == null) return false
        val done = Geo.distance(from.position, f.position)
        val left = Geo.distance(f.position, to.position)
        val away = abs(Geo.angleDiff(f.track, Geo.bearing(f.position, to.position)))
        val climb = f.climbFpm ?: 0
        val height = f.altitudeFt ?: 0
        if (climb > 500 && height > 5_000 && left < done && away > 90) return true
        if (climb < -500 && height < 15_000 && done < left && done > 15_000 && away > 90 && abs(Geo.angleDiff(f.track, Geo.bearing(f.position, from.position))) < 60) return true
        // Low, coming down, and still where it should have started: it is landing there.
        if (climb < -500 && height < 5_000 && done < 40_000 && left > 120_000) return true
        return away > 110 && left > 80_000 && done > 60_000
    }

    fun progress(p: LatLon): Float {
        val a = Geo.distance(from.position, p)
        val b = Geo.distance(p, to.position)
        return if (a + b < 1) 0f else (a / (a + b)).toFloat()
    }
}
