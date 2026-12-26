package tv.overhead.data

import tv.overhead.model.Aircraft
import tv.overhead.model.Geo
import tv.overhead.model.LatLon
import tv.overhead.model.Route
import java.text.Normalizer

/** An airport, with the names that people may call it or its town by. */
class Town(val icao: String, val iata: String, val town: String, airport: String, others: List<String>, val position: LatLon) {
    internal val townPlain = plain(town)
    internal val airportWords = plain(airport).split(' ')
    internal val others = others.map(::plain)
    val label get() = if (iata.isEmpty()) town else "$town ($iata)"

    companion object {
        fun read(lines: Sequence<String>): List<Town> = lines.map { it.split('|') }.filter { it.size == 7 }
            .map { Town(it[0], it[1], it[2], it[3], it[4].split(','), LatLon(it[5].toDouble(), it[6].toDouble())) }.toList()
    }
}

/** Lower case, no accents or punctuation, single spaces. */
fun plain(s: String) = Normalizer.normalize(s, Normalizer.Form.NFD).lowercase()
    .replace(Regex("\\p{M}+"), "").replace(Regex("[^a-z0-9]+"), " ").trim()

/**
 * Finds flights from what people remember: an airline, with a town or two or a flight number. The feeds only know exact
 * callsigns, but take many at once, so the published routes of the airline turn the names into callsigns to ask for.
 */
class FlightSearch(private val feeds: Feeds, private val towns: List<Town>, private val fetch: (String) -> String = Http::text) {
    class Airline(val code: String, val iata: String, val name: String) {
        // Worked out once, as every search goes through thousands of these.
        internal val plain = plain(name)
        private val words = plain.split(' ')
        internal val wordList get() = words
        internal val joined = words.joinToString("")
        internal val short = words.dropLastWhile { it in SUFFIXES }.ifEmpty { words }.joinToString("")
    }

    /** [fuzzy] if it only fits when allowing for typing mistakes. */
    class Ask(val airlines: List<Airline>, val number: String?, val from: List<Town>?, val to: List<Town>?, val either: List<Town>?, val fuzzy: Boolean)

    class Found(val aircraft: List<Aircraft>, val routes: Map<String, String>, val grounded: Int)

    private class Match<T>(val score: Int, val items: List<T>)

    /** Works out what was meant, or null if no airline is in it. */
    fun understand(query: String): Ask? {
        val words = plain(query).split(' ').filter { it.isNotEmpty() && it !in FILLERS }
        if (words.isEmpty()) return null
        val airlines = airlines()
        words.singleOrNull { NUMBER.matches(it) }?.let { number ->
            val m = airline((words - number).joinToString(" "), airlines) ?: return@let
            return Ask(m.items, number.uppercase(), null, null, null, m.score >= FUZZY)
        }
        var best: Ask? = null
        var least = Int.MAX_VALUE
        // The airline can come first or last, and may be more than one word. Longer names win a draw.
        for (n in words.size downTo 1) for (first in listOf(true, false)) {
            if (n == words.size && !first) continue
            val name = if (first) words.take(n) else words.takeLast(n)
            if (name.any { it in LINKS }) continue
            val m = airline(name.joinToString(" "), airlines) ?: continue
            val parts = places(if (first) words.drop(n) else words.dropLast(n)) ?: continue
            val found = parts.map { p -> if (p.isEmpty()) null else town(p.joinToString(" ")) }
            if (parts.indices.any { parts[it].isNotEmpty() && found[it] == null }) continue
            val score = m.score + found.sumOf { it?.score ?: 0 }
            if (score < least) {
                least = score
                best = Ask(m.items, null, found[0]?.items, found[1]?.items, found[2]?.items, maxOf(m.score, found.maxOf { it?.score ?: 0 }) >= FUZZY)
            }
        }
        return best
    }

    /** The words after "from", those after "to", and those that could be either. */
    private fun places(words: List<String>): List<List<String>>? {
        val parts = List(3) { ArrayList<String>() }
        var into = 2
        for (w in words) when (w) { "from" -> into = 0; "to" -> into = 1; else -> parts[into] += w }
        if (words.isNotEmpty() && parts.all { it.isEmpty() }) return null
        // "London to New York"
        return if (parts[2].isNotEmpty() && parts[1].isNotEmpty() && parts[0].isEmpty()) listOf(parts[2], parts[1], emptyList()) else parts
    }

    /** Asks for every flight that fits. [stop] is called between requests, to give up when nobody waits any more. */
    fun run(ask: Ask, home: LatLon, clock: () -> Long, stop: () -> Unit = {}): Found {
        val stops = LinkedHashMap<String, List<String>>()
        for (a in ask.airlines) {
            stop()
            if (ask.number != null) stops[Routes.normal(a.code + ask.number)] = emptyList()
            else for ((callsign, codes) in Standing.routes(a.code, fetch)) if (fits(codes, ask)) stops[callsign] = codes
        }
        val seen = LinkedHashMap<String, Aircraft>()
        val grounded = HashSet<String>()
        for (some in stops.keys.chunked(BATCH).take(MOST_BATCHES)) {
            stop()
            val r = feeds.find(Feeds.By.CALLSIGN, some.joinToString(","), clock)
            for (a in r.aircraft) seen[a.hex] = a
            grounded += r.grounded
        }
        val names by lazy { towns.associateBy { it.icao } }
        fun name(code: String) = names[code]?.label ?: code
        val list = seen.values.sortedBy { Geo.distance(home, it.position) }
        return Found(list, list.mapNotNull { a -> stops[a.callsign]?.takeIf { it.size > 1 }?.let { a.hex to it.joinToString(" to ", transform = ::name) } }.toMap(), grounded.size)
    }

    private fun fits(codes: List<String>, ask: Ask): Boolean {
        fun List<Town>.has(code: String) = any { it.icao == code }
        if (ask.either != null && codes.none { ask.either.has(it) }) return false
        val leaves = if (ask.from == null) 0 else codes.dropLast(1).indexOfFirst { ask.from.has(it) }
        if (leaves < 0) return false
        return ask.to == null || codes.drop(leaves + 1).any { ask.to.has(it) }
    }

    private fun airlines(): List<Airline> = Standing.airlines(fetch)

    private fun airline(part: String, all: List<Airline>): Match<Airline>? {
        val joined = part.replace(" ", "")
        if (part.split(' ').all { it in SUFFIXES }) return null
        val scored = all.mapNotNull { a -> score(part, joined, a)?.let { it to a } }
        val least = scored.minOfOrNull { it.first } ?: return null
        val fit = scored.filter { it.first == least }.map { it.second }.sortedBy { it.name.length }.take(MOST_AIRLINES)
        // Sister companies fly under the same name: British Airways Shuttle, easyJet Europe.
        val sisters = if (least > 1 && least != FUZZY) emptyList() else fit.flatMap { f -> val n = f.plain + " "; all.filter { it.plain.startsWith(n) } }
        return Match(least, (fit + sisters).distinctBy { it.code }.take(MOST_AIRLINES))
    }

    /** How well a name fits what was typed: 0 is exactly, null not at all. */
    private fun score(part: String, joined: String, a: Airline): Int? {
        if (a.plain.isEmpty()) return null
        if (part == a.plain) return 0
        val typed = part.split(' ').dropLastWhile { it in SUFFIXES }.joinToString("")
        if (joined == a.joined || typed == a.short || a.code.equals(joined, true) || a.iata.equals(joined, true)) return 1
        if (joined.length < 3) return null
        if (a.plain.startsWith("$part ")) return 2
        if (part.split(' ').all { p -> p.length > 2 && a.wordList.any { it.startsWith(p) } }) return 3
        return FUZZY.takeIf { close(typed, a.short) }
    }

    private fun town(part: String): Match<Town>? {
        val joined = part.replace(" ", "")
        val scored = towns.mapNotNull { t ->
            val s = when {
                t.townPlain == part || t.iata.equals(joined, true) || t.icao.equals(joined, true) -> 0
                joined.length < 3 -> null
                t.townPlain.replace(" ", "") == joined || part in t.others -> 1
                t.townPlain.startsWith("$part ") || part.split(' ').all { it in t.airportWords } -> 2
                joined.length > 3 && t.townPlain.startsWith(part) -> 3
                close(joined, t.townPlain.replace(" ", "")) -> FUZZY
                else -> null
            }
            s?.let { it to t }
        }
        val least = scored.minOfOrNull { it.first } ?: return null
        val fit = scored.filter { it.first == least }.map { it.second }
        // A town's name also means the airports around it, such as Newark for New York. A code or an airport's name does not.
        val byTown = fit.filter { it.townPlain.replace(" ", "").let { t -> t == joined || least == FUZZY || t.startsWith(joined) } }
        return Match(least, (fit + towns.filter { t -> byTown.any { Geo.distance(it.position, t.position) < AROUND_TOWN } }).distinct())
    }

    companion object {
        private const val FUZZY = 6
        private const val AROUND_TOWN = 60_000.0
        private const val MOST_AIRLINES = 8
        private const val BATCH = 700
        private const val MOST_BATCHES = 12
        private val NUMBER = Regex("[0-9][0-9a-z]{0,4}")
        private val LINKS = setOf("to", "from")
        private val FILLERS = setOf("flight", "flights", "the", "and", "plane", "planes", "in", "at")
        private val SUFFIXES = setOf("airlines", "airline", "airways", "airway", "air", "lines", "line", "aviation", "international", "limited", "ltd", "inc")

        /** One wrong, missing, extra or swapped letter, or two in long words. */
        fun close(a: String, b: String): Boolean {
            val allowed = when { minOf(a.length, b.length) < 5 -> return false; minOf(a.length, b.length) < 9 -> 1; else -> 2 }
            if (kotlin.math.abs(a.length - b.length) > allowed) return false
            var before = IntArray(0)
            var last = IntArray(b.length + 1) { it }
            for (i in 1..a.length) {
                val row = IntArray(b.length + 1)
                row[0] = i
                for (j in 1..b.length) {
                    row[j] = minOf(last[j] + 1, row[j - 1] + 1, last[j - 1] + if (a[i - 1] == b[j - 1]) 0 else 1)
                    if (i > 1 && j > 1 && a[i - 1] == b[j - 2] && a[i - 2] == b[j - 1]) row[j] = minOf(row[j], before[j - 2] + 1)
                }
                before = last
                last = row
            }
            return last[b.length] <= allowed
        }

        /** Whether every word typed begins a word of what is known about this aircraft. For the traffic already on screen. */
        fun mentions(query: String, a: Aircraft, airline: String?, route: Route?): Boolean {
            val known = plain(listOfNotNull(a.callsign, a.registration, a.type, a.typeName, airline, route?.airline, route?.flightNumber,
                route?.from?.city, route?.from?.code, route?.to?.city, route?.to?.code).joinToString(" ")).split(' ')
            val words = plain(query).split(' ').filter { it.isNotEmpty() && it !in FILLERS && it !in LINKS }
            return words.isNotEmpty() && words.all { w -> known.any { it.startsWith(w) } }
        }
    }
}
