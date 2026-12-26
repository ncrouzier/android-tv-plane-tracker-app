package tv.overhead.data

import org.json.JSONArray
import org.json.JSONObject
import tv.overhead.model.Fix
import tv.overhead.model.History
import tv.overhead.model.LatLon

/** Where an aircraft has been today, as recorded by adsb.lol. */
object Traces {
    /** The flight it is on now, or nothing if none is recorded. */
    fun flight(hex: String): List<Fix> = try {
        parse(Http.text("https://api.adsb.lol/1/trace/full/${hex.lowercase()}"))
    } catch (e: HttpException) {
        if (e.code == 404 || e.code == 422) emptyList() else throw e
    }

    /** Each point is a list: seconds, latitude, longitude, feet or "ground", speed, track, flags, ... */
    fun parse(json: String): List<Fix> {
        val root = JSONObject(json)
        val start = (root.optDouble("timestamp", 0.0) * 1000).toLong()
        val points = root.optJSONArray("trace") ?: return emptyList()
        val list = (0 until points.length()).mapNotNull { points.optJSONArray(it) }.filter { it.length() > 6 }
        fun ground(p: JSONArray) = p.opt(3) == "ground"
        // A day can hold several flights. Keep from the last take-off, or the last break that the recorder noticed.
        val airborne = list.indexOfLast { !ground(it) }
        val rolling = list.take(airborne + 1).indexOfLast(::ground).coerceAtLeast(0)
        val leg = list.take(airborne + 1).indexOfLast { it.optInt(6) and 2 != 0 }.coerceAtLeast(0)
        var last: Long? = null
        val fixes = list.take(airborne + 2).drop(maxOf(rolling, leg)).mapNotNull { p ->
            val lat = p.optDouble(1)
            val lon = p.optDouble(2)
            if (lat.isNaN() || lon.isNaN()) return@mapNotNull null
            val at = start + (p.optDouble(0) * 1000).toLong()
            val gap = last.let { it != null && at - it > History.GAP_MS }
            last = at
            Fix(LatLon(lat, lon), if (ground(p)) 0 else (p.opt(3) as? Number)?.toInt(), at, gap)
        }
        return History.thin(fixes)
    }
}
