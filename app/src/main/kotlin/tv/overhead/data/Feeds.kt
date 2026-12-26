package tv.overhead.data

import org.json.JSONArray
import org.json.JSONObject
import tv.overhead.model.Aircraft
import tv.overhead.model.LatLon
import java.util.Locale
import kotlin.math.ceil

/** Free community ADS-B feeds. Both answer in the same readsb format, so either can stand in for the other. */
class Feeds(private val fetch: (String) -> String = Http::text) {
    private class Feed(val name: String, val url: (String, String, Int) -> String)

    private val feeds = listOf(
        Feed("adsb.lol") { lat, lon, nm -> "https://api.adsb.lol/v2/point/$lat/$lon/$nm" },
        Feed("adsb.fi") { lat, lon, nm -> "https://opendata.adsb.fi/api/v3/lat/$lat/lon/$lon/dist/$nm" },
    )
    private var current = 0

    data class Result(val source: String, val aircraft: List<Aircraft>, val grounded: List<String>)

    /** Tries the feed that last worked, then the other. Throws the last error if both fail. */
    fun near(home: LatLon, radiusMetres: Double, clock: () -> Long): Result {
        // Two decimals is about 1 km: enough for a radius search without giving away the address.
        val lat = String.format(Locale.US, "%.2f", home.lat)
        val lon = String.format(Locale.US, "%.2f", home.lon)
        val nm = ceil(radiusMetres / 1852).toInt().coerceIn(5, 250)
        var error: Exception? = null
        repeat(feeds.size) {
            val feed = feeds[current]
            try {
                val json = fetch(feed.url(lat, lon, nm))
                return Result(feed.name, parse(json, clock()), grounded(json))
            } catch (e: Exception) {
                error = e
                current = (current + 1) % feeds.size
            }
        }
        throw error!!
    }

    companion object {
        fun parse(json: String, now: Long): List<Aircraft> = entries(json).mapNotNull { one(it, now) }

        /** Addresses of aircraft that are on the ground. They are not shown, but they end a flight. */
        fun grounded(json: String): List<String> = entries(json).filter { it.opt("alt_baro") == "ground" }.mapNotNull { it.str("hex") }

        private fun entries(json: String): List<JSONObject> {
            val root = JSONObject(json)
            val list: JSONArray = root.optJSONArray("ac") ?: root.optJSONArray("aircraft") ?: throw IllegalStateException("No aircraft list")
            return (0 until list.length()).mapNotNull { list.optJSONObject(it) }
        }

        private fun one(o: JSONObject, now: Long): Aircraft? {
            val lat = o.num("lat") ?: return null
            val lon = o.num("lon") ?: return null
            if (o.opt("alt_baro") == "ground") return null
            val baro = o.num("alt_baro")?.toInt()
            val geom = o.num("alt_geom")?.toInt()
            return Aircraft(
                hex = o.str("hex") ?: return null,
                callsign = o.str("flight")?.uppercase(),
                registration = o.str("r"),
                type = o.str("t"),
                description = o.str("desc")?.let(::tidy),
                category = o.str("category"),
                position = LatLon(lat, lon),
                altitudeFt = baro ?: geom,
                geometricAltFt = geom,
                speedKt = o.num("gs"),
                track = o.num("track"),
                climbFpm = (o.num("baro_rate") ?: o.num("geom_rate"))?.toInt(),
                squawk = o.str("squawk"),
                military = o.optInt("dbFlags") and 1 == 1,
                positionAt = now - ((o.num("seen_pos") ?: 0.0) * 1000).toLong(),
                selectedAltFt = o.num("nav_altitude_mcp")?.toInt(),
            )
        }

        private fun JSONObject.str(k: String) = if (isNull(k)) null else optString(k).trim().ifEmpty { null }
        private fun JSONObject.num(k: String): Double? = (opt(k) as? Number)?.toDouble()?.takeIf { it.isFinite() }

        /** "BOEING 737-800" -> "Boeing 737-800". Words with digits, and short ones like ATR, are left alone. */
        private fun tidy(s: String) = s.split(' ').joinToString(" ") { w ->
            if (w.length > 3 && w.all { it.isLetter() && it.isUpperCase() }) w[0] + w.drop(1).lowercase() else w
        }
    }
}
