package tv.overhead.data

import org.json.JSONArray
import org.json.JSONObject
import tv.overhead.model.Fix
import tv.overhead.model.History
import tv.overhead.model.LatLon

/** Where an aircraft has been today, as recorded by adsb.lol. */
object Traces {
    /** The flight it is on now, or nothing if none is recorded. */
    fun flight(hex: String, fetch: (String) -> String = Http::text): List<Fix> {
        fun get(which: String) = try {
            fetch("https://api.adsb.lol/1/trace/$which/${hex.lowercase()}")
        } catch (e: HttpException) {
            if (e.code == 404 || e.code == 422) null else throw e
        }
        val full = get("full")
        // The full record runs about ten minutes late. The recent one covers that, and is only worth a gap if it fails.
        val recent = if (full == null) get("recent") else runCatching { get("recent") }.getOrNull()
        return parse(listOfNotNull(full, recent))
    }

    private class Point(val at: Long, val cells: JSONArray)

    private fun points(json: String): List<Point> {
        val root = JSONObject(json)
        val start = (root.optDouble("timestamp", 0.0) * 1000).toLong()
        val points = root.optJSONArray("trace") ?: return emptyList()
        return (0 until points.length()).mapNotNull { points.optJSONArray(it) }.filter { it.length() > 6 }.map { Point(start + (it.optDouble(0) * 1000).toLong(), it) }
    }

    /** Each point is a list: seconds, latitude, longitude, feet or "ground", speed, track, flags, ... */
    fun parse(json: String) = parse(listOf(json))

    /** Several records of one aircraft, each going on where the one before ends. */
    fun parse(records: List<String>): List<Fix> {
        val list = ArrayList<Point>()
        for (r in records) { val end = list.lastOrNull()?.at; points(r).filterTo(list) { end == null || it.at > end } }
        fun ground(p: Point) = p.cells.opt(3) == "ground"
        // A day can hold several flights. Keep from the last take-off, or the last break that the recorder noticed.
        val airborne = list.indexOfLast { !ground(it) }
        val rolling = list.take(airborne + 1).indexOfLast(::ground).coerceAtLeast(0)
        val leg = list.take(airborne + 1).indexOfLast { it.cells.optInt(6) and 2 != 0 }.coerceAtLeast(0)
        var last: Long? = null
        val fixes = list.take(airborne + 2).drop(maxOf(rolling, leg)).mapNotNull { p ->
            val lat = p.cells.optDouble(1)
            val lon = p.cells.optDouble(2)
            if (lat.isNaN() || lon.isNaN()) return@mapNotNull null
            val at = p.at
            val gap = last.let { it != null && at - it > History.GAP_MS }
            last = at
            Fix(LatLon(lat, lon), if (ground(p)) 0 else (p.cells.opt(3) as? Number)?.toInt(), at, gap)
        }
        return History.thin(fixes)
    }
}
