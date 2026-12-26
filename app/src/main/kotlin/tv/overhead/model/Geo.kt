package tv.overhead.model

import kotlin.math.*

const val EARTH_M = 6_371_000.0
const val FT_TO_M = 0.3048
const val KT_TO_MS = 0.514444

data class LatLon(val lat: Double, val lon: Double)

object Geo {
    private fun rad(d: Double) = Math.toRadians(d)
    fun norm360(d: Double) = ((d % 360) + 360) % 360

    /** Signed difference a - b in the range -180..180. */
    fun angleDiff(a: Double, b: Double) = norm360(a - b + 180) - 180

    fun distance(a: LatLon, b: LatLon): Double {
        val dLat = rad(b.lat - a.lat)
        val dLon = rad(b.lon - a.lon)
        val h = sin(dLat / 2).pow(2) + cos(rad(a.lat)) * cos(rad(b.lat)) * sin(dLon / 2).pow(2)
        return 2 * EARTH_M * asin(min(1.0, sqrt(h)))
    }

    fun bearing(from: LatLon, to: LatLon): Double {
        val dLon = rad(to.lon - from.lon)
        val y = sin(dLon) * cos(rad(to.lat))
        val x = cos(rad(from.lat)) * sin(rad(to.lat)) - sin(rad(from.lat)) * cos(rad(to.lat)) * cos(dLon)
        return norm360(Math.toDegrees(atan2(y, x)))
    }

    /** Points along the shortest way from [a] to [b], which is a curve on a map. Ends with [b], and leaves out [a]. */
    fun arc(a: LatLon, b: LatLon, step: Double = 100_000.0): List<LatLon> {
        val d = distance(a, b)
        val n = ceil(d / step).toInt().coerceIn(1, 200)
        val way = bearing(a, b)
        return (1 until n).map { move(a, way, d * it / n) } + b
    }

    fun move(from: LatLon, bearing: Double, metres: Double): LatLon {
        val d = metres / EARTH_M
        val b = rad(bearing)
        val lat1 = rad(from.lat)
        val lat2 = asin(sin(lat1) * cos(d) + cos(lat1) * sin(d) * cos(b))
        val lon2 = rad(from.lon) + atan2(sin(b) * sin(d) * cos(lat1), cos(d) - sin(lat1) * sin(lat2))
        return LatLon(Math.toDegrees(lat2), norm360(Math.toDegrees(lon2) + 180) - 180)
    }

    /** Angle above the horizon, allowing for the curve of the Earth. */
    fun elevation(groundMetres: Double, heightMetres: Double): Double {
        val drop = groundMetres * groundMetres / (2 * EARTH_M)
        return Math.toDegrees(atan2(heightMetres - drop, max(groundMetres, 1.0)))
    }

    /** Height of the sun above the horizon in degrees. Accurate to well under a degree. */
    fun sunElevation(at: LatLon, epochMs: Long): Double {
        val n = epochMs / 86_400_000.0 - 10957.5 // days since J2000
        val g = rad(357.529 + 0.98560028 * n)
        val q = 280.459 + 0.98564736 * n
        val l = rad(q + 1.915 * sin(g) + 0.020 * sin(2 * g))
        val e = rad(23.439)
        val ra = atan2(cos(e) * sin(l), cos(l))
        val dec = asin(sin(e) * sin(l))
        val gmst = norm360(280.46061837 + 360.98564736629 * n)
        val hourAngle = rad(gmst + at.lon) - ra
        return Math.toDegrees(asin(sin(rad(at.lat)) * sin(dec) + cos(rad(at.lat)) * cos(dec) * cos(hourAngle)))
    }

    private val NAMES = listOf("north", "north-east", "east", "south-east", "south", "south-west", "west", "north-west")
    private val SHORT = listOf("N", "NE", "E", "SE", "S", "SW", "W", "NW")
    fun compassName(deg: Double) = NAMES[(norm360(deg) / 45).roundToInt() % 8]
    fun compassShort(deg: Double) = SHORT[(norm360(deg) / 45).roundToInt() % 8]
}
