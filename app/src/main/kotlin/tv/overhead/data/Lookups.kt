package tv.overhead.data

import org.json.JSONObject
import tv.overhead.model.Airport
import tv.overhead.model.Flying
import tv.overhead.model.Geo
import tv.overhead.model.LatLon
import tv.overhead.model.Route
import java.net.URLEncoder

object Routes {
    /**
     * Origin and destination for an airline callsign, or null if nobody knows. Published routes go out of date, so
     * one that does not pass near the aircraft loses to one that does, and one that it cannot be on is left out.
     */
    fun find(callsign: String, now: Flying? = null, fetch: (String) -> String = Http::text): Route? = look(callsign, now, fetch).route

    /** [doubted] is a route that was found, but that the aircraft does not look to be on just now. */
    class Answer(val route: Route?, val doubted: Route? = null)

    fun look(callsign: String, now: Flying? = null, fetch: (String) -> String = Http::text): Answer {
        fun possible(r: Route?) = r != null && (now == null || !r.contradictedBy(now))
        fun good(r: Route?) = r != null && possible(r) && (now == null || r.plausibleFor(now.position))
        val plain = normal(callsign)
        var second: Route? = null // possible, but not near its line
        var doubted: Route? = null
        var error: Exception? = null
        fun ask(look: () -> Route?): Route? {
            val r = try { missing(null, look) } catch (e: Exception) { error = e; null }
            if (good(r)) return r
            if (possible(r)) second = second ?: r else doubted = doubted ?: r
            return null
        }
        // The first list is right about twice as often as the other, going by where aircraft are really heading.
        ask { Standing.route(plain, now, fetch) }?.let { return Answer(it) }
        for (name in setOf(callsign, plain)) ask { parse(fetch("https://api.adsbdb.com/v0/callsign/$name")) }?.let { return Answer(it) }
        // Without an answer from both it is too soon to say that nobody knows.
        if (second == null) error?.let { throw it }
        return Answer(second, doubted)
    }

    /** Crews type in leading zeros that published flights do not have: QFA042 is QFA42. */
    fun normal(callsign: String): String {
        val number = callsign.drop(3).trimStart('0')
        return callsign.take(3) + if (number.firstOrNull()?.isDigit() == true) number else "0$number"
    }

    internal fun <T> missing(otherwise: T, look: () -> T): T = try { look() } catch (e: HttpException) { if (e.code == 404 || e.code == 400) otherwise else throw e }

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

/**
 * Routes and airports collected by Virtual Radar Server's users, in the public domain. They come as one file per
 * airline and one per airport region, which are kept in memory because the next flight often needs the same one.
 */
object Standing {
    private const val BASE = "https://raw.githubusercontent.com/vradarserver/standing-data/main"
    private val files = object : LinkedHashMap<String, String>(16, 0.75f, true) {
        override fun removeEldestEntry(e: MutableMap.MutableEntry<String, String>) = size > 90
    }

    private fun file(path: String, fetch: (String) -> String): String = synchronized(files) { files[path] }
        ?: Routes.missing("") { fetch("$BASE/$path") }.also { synchronized(files) { files[path] = it } }

    private fun row(file: String, key: String): List<String>? {
        val at = file.indexOf("\n$key,").takeIf { it >= 0 } ?: return null
        return cells(file.substring(at + 1, file.indexOf('\n', at + 1).let { if (it < 0) file.length else it }).trim())
    }

    /** Splits a line at its commas, except those inside quotes. */
    fun cells(line: String): List<String> {
        val out = ArrayList<String>()
        val cell = StringBuilder()
        var quoted = false
        for (c in line) when {
            c == '"' -> quoted = !quoted
            c == ',' && !quoted -> { out += cell.toString(); cell.clear() }
            else -> cell.append(c)
        }
        return out + cell.toString()
    }

    private var airlines: List<FlightSearch.Airline>? = null

    /** For tests, which each bring their own files. */
    internal fun forget() { airlines = null; synchronized(files) { files.clear() } }

    /** Every airline that has a code used on the radio. */
    fun airlines(fetch: (String) -> String): List<FlightSearch.Airline> = airlines
        ?: file("airlines/schema-01/airlines.csv", fetch).lineSequence().drop(1).map { cells(it.trim()) }
            .filter { it.size > 3 && it[2].length == 3 }.map { FlightSearch.Airline(it[2], it[3], it[1]) }.toList()
            .also { if (it.isNotEmpty()) airlines = it }

    /** The callsigns that an airline publishes, each with the airports it calls at. */
    fun routes(airline: String, fetch: (String) -> String): List<Pair<String, List<String>>> {
        val folder = "routes/schema-01/${airline[0]}"
        val whole = file("$folder/$airline-all.csv", fetch)
        // The biggest are too long to be worth remembering.
        val parts = if (whole.isNotEmpty()) sequenceOf(whole) else ('0'..'9').asSequence().map { d -> Routes.missing("") { fetch("$BASE/$folder/$airline-$d.csv") } }.takeWhileFound()
        return parts.flatMap { it.lineSequence().drop(1) }.map { it.trim().split(',') }.filter { it.size > 4 }.map { it[0] to it[4].split('-') }.toList()
    }

    /** An airline without a file for 1 has none for the other digits either. */
    private fun Sequence<String>.takeWhileFound() = sequence {
        for ((i, s) in this@takeWhileFound.withIndex()) {
            if (i == 1 && s.isEmpty()) break
            yield(s)
        }
    }

    fun route(callsign: String, now: Flying?, fetch: (String) -> String): Route? {
        val at = now?.position
        val track = now?.track
        val airline = callsign.take(3)
        val folder = "routes/schema-01/${airline[0]}"
        // The largest airlines are split by the first digit of the flight number.
        val codes = (row(file("$folder/$airline-all.csv", fetch), callsign) ?: row(file("$folder/$airline-${callsign[3]}.csv", fetch), callsign))?.getOrNull(4) ?: return null
        val stops = codes.split('-').map { airport(it, fetch) ?: return null }
        // Some flights have several legs. Take the one it is on: near the line, and heading the right way.
        val leg = stops.zipWithNext().filter { (a, b) -> a.code != b.code }
            .let { legs -> legs.filter { (a, b) -> now == null || !Route(null, a, b).contradictedBy(now) }.ifEmpty { legs } }.minByOrNull { (a, b) ->
            if (at == null) return@minByOrNull 0.0
            val detour = (Geo.distance(a.position, at) + Geo.distance(at, b.position)) / Geo.distance(a.position, b.position).coerceAtLeast(1.0)
            detour + if (track == null) 0.0 else kotlin.math.abs(Geo.angleDiff(track, Geo.bearing(at, b.position))) / 600
        } ?: return null
        val company = Routes.missing(emptyList()) { airlines(fetch) }.find { it.code == airline }
        val number = callsign.drop(3)
        return Route(company?.name, leg.first, leg.second, if (company == null || company.iata.length != 2 || !number.all(Char::isDigit)) null else company.iata + number)
    }

    private fun airport(code: String, fetch: (String) -> String): Airport? {
        if (code.length < 2) return null
        val c = row(file("airports/schema-01/${code[0]}/${code.take(2)}.csv", fetch), code) ?: return null
        return Airport(c[3].ifEmpty { code }, c[4].ifEmpty { c[1] }, LatLon(c[6].toDoubleOrNull() ?: return null, c[7].toDoubleOrNull() ?: return null))
    }
}

/** What to ask the feeds for when someone types in a flight, a registration or an address. */
object Flights {
    private val icao = Regex("[A-Z]{3}[0-9][0-9A-Z]{0,4}")
    private val iata = Regex("([A-Z][A-Z0-9]|[0-9][A-Z])([0-9]{1,4}[A-Z]?)")
    private val hex = Regex("[0-9A-F]{6}")

    fun tidy(query: String) = query.uppercase().filter { it.isLetterOrDigit() || it == '-' }

    fun looksLikeOne(tidied: String) = tidied.replace("-", "").let { icao.matches(it) || iata.matches(it) }

    /** [operators] turns a two-letter airline code into the three-letter ones used on the radio. */
    fun asks(query: String, operators: (String) -> List<String>): List<Pair<Feeds.By, String>> {
        val q = tidy(query)
        val plain = q.replace("-", "")
        if (plain.length < 2) return emptyList()
        return buildList {
            if (icao.matches(plain)) { add(Feeds.By.CALLSIGN to plain); add(Feeds.By.CALLSIGN to Routes.normal(plain)) }
            else iata.matchEntire(plain)?.let { m -> for (o in operators(m.groupValues[1]).take(3)) add(Feeds.By.CALLSIGN to Routes.normal(o + m.groupValues[2])) }
            add(Feeds.By.REGISTRATION to q)
            if (hex.matches(plain)) add(Feeds.By.HEX to plain.lowercase())
            add(Feeds.By.CALLSIGN to plain) // private flights use their registration, without the dash
        }.distinct()
    }

    fun operators(iata: String): List<String> = Routes.missing(emptyList()) {
        val list = JSONObject(Http.text("https://api.adsbdb.com/v0/airline/$iata")).optJSONArray("response") ?: return@missing emptyList()
        (0 until list.length()).mapNotNull { list.optJSONObject(it)?.optString("icao")?.takeIf { c -> c.length == 3 } }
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
