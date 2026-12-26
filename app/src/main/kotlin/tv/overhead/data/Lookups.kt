package tv.overhead.data

import org.json.JSONObject
import tv.overhead.model.Airport
import tv.overhead.model.LatLon
import tv.overhead.model.Route
import java.net.URLEncoder

object Routes {
    /** Origin and destination for an airline callsign, or null if the database does not know it. */
    fun find(callsign: String): Route? = try {
        parse(Http.text("https://api.adsbdb.com/v0/callsign/$callsign"))
    } catch (e: HttpException) {
        if (e.code == 404 || e.code == 400) null else throw e
    }

    fun parse(json: String): Route? {
        val r = JSONObject(json).optJSONObject("response")?.optJSONObject("flightroute") ?: return null
        return Route(
            airline = r.optJSONObject("airline")?.optString("name")?.ifEmpty { null },
            from = airport(r.optJSONObject("origin")) ?: return null,
            to = airport(r.optJSONObject("destination")) ?: return null,
            flightNumber = if (r.isNull("callsign_iata")) null else r.optString("callsign_iata").ifEmpty { null },
        )
    }

    private fun airport(o: JSONObject?): Airport? {
        if (o == null || !o.has("latitude") || !o.has("longitude")) return null
        val code = o.optString("iata_code").ifEmpty { o.optString("icao_code") }
        return Airport(code, o.optString("municipality").ifEmpty { o.optString("name") }, LatLon(o.getDouble("latitude"), o.getDouble("longitude")))
    }
}

data class Place(val name: String, val detail: String, val position: LatLon, val elevation: Double)

object Places {
    private val coords = Regex("""\s*(-?\d{1,2}(?:\.\d+)?)\s*[, ]\s*(-?\d{1,3}(?:\.\d+)?)\s*""")

    /** Accepts "51.47, -0.45" directly; anything else is looked up as a town or postcode. */
    fun search(query: String): List<Place> {
        parseCoordinates(query)?.let { return listOf(it) }
        val q = URLEncoder.encode(query.trim(), "UTF-8")
        return parse(Http.text("https://geocoding-api.open-meteo.com/v1/search?name=$q&count=5&language=en&format=json"))
    }

    fun parseCoordinates(s: String): Place? {
        val m = coords.matchEntire(s) ?: return null
        val lat = m.groupValues[1].toDouble()
        val lon = m.groupValues[2].toDouble()
        if (lat !in -90.0..90.0 || lon !in -180.0..180.0) return null
        return Place("$lat, $lon", "Exact coordinates", LatLon(lat, lon), 0.0)
    }

    fun parse(json: String): List<Place> {
        val a = JSONObject(json).optJSONArray("results") ?: return emptyList()
        return (0 until a.length()).map { a.getJSONObject(it) }.map { o ->
            Place(
                name = o.getString("name"),
                detail = listOf(o.optString("admin1"), o.optString("country")).filter { it.isNotEmpty() }.joinToString(", "),
                position = LatLon(o.getDouble("latitude"), o.getDouble("longitude")),
                elevation = o.optDouble("elevation", 0.0).takeIf { it.isFinite() } ?: 0.0,
            )
        }
    }
}
