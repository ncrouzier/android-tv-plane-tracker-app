package tv.overhead

import android.annotation.SuppressLint
import android.app.Application
import android.content.Context
import android.location.Location
import android.location.LocationManager
import android.os.SystemClock
import androidx.core.location.LocationManagerCompat
import android.os.CancellationSignal
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import tv.overhead.data.*
import tv.overhead.model.*
import kotlin.coroutines.resume

data class SkyState(
    val tracks: Map<String, Track> = emptyMap(),
    val routes: Map<String, Route?> = emptyMap(),
    val source: String? = null,
    /** elapsedRealtime of the last good update, or null before the first. */
    val updatedAt: Long? = null,
    val failing: Boolean = false,
    /** How many separate flights each aircraft has made past this TV. */
    val seen: Map<String, Int> = emptyMap(),
    /** The flight so far of the selected aircraft. */
    val history: History? = null,
    /** The selected aircraft, if it was last heard on the ground. */
    val landed: String? = null,
    /** Everything else on the map of a whole flight, however far away. Only for drawing: these are not listed or counted. */
    val crowd: List<Aircraft> = emptyList(),
) {
    /** Keeps the record of [hex], and of nothing else, up to date. */
    fun recording(hex: String?, now: Long, wall: Long): SkyState {
        if (hex == null) return if (history == null && landed == null) this else copy(history = null, landed = null)
        val h = history?.takeIf { it.hex == hex } ?: History(hex)
        val a = tracks[hex]?.aircraft
        return copy(history = if (a == null) h else h + Fix(a.position, a.altitudeFt, wall - (now - a.positionAt)), landed = landed.takeIf { it == hex })
    }

    /** False while the route is still to be looked up. */
    fun routeSettled(a: Aircraft) = a.callsign in routes || !Types.isAirlineCallsign(a.callsign ?: "")

    /** What is known of this aircraft's movements. Where it took off is known only for the selected one. */
    fun flying(s: Sighting) = Flying(
        s.position, s.aircraft.track, s.aircraft.climbFpm, s.aircraft.altitudeFt,
        history?.takeIf { it.hex == s.aircraft.hex && it.fromTheGround }?.fixes?.first()?.position,
    )

    fun routeFor(s: Sighting): Route? {
        val r = routes[s.aircraft.callsign] ?: return null
        return r.takeIf { source == DEMO_SOURCE || it.plausibleFor(s.position) }
    }

    companion object { const val DEMO_SOURCE = "Demo" }
}

sealed interface SearchState {
    data object Idle : SearchState
    data object Busy : SearchState
    data class Message(val text: String) : SearchState
    data class Found(val places: List<Place>) : SearchState
}

sealed interface FindState {
    data object Idle : FindState
    data object Busy : FindState
    /** Looking for where a chosen flight is now. */
    data class Locating(val name: String) : FindState
    /** [kept] is what was listed before, to choose another from. */
    data class Message(val text: String, val kept: Found? = null) : FindState
    /** [routes] by address, where known. [total] can be more than are listed. [note] stands in for the usual heading. */
    data class Found(
        val aircraft: List<Aircraft>, val routes: Map<String, String> = emptyMap(), val total: Int = aircraft.size,
        val query: String = "", val note: String? = null, val at: Long = SystemClock.elapsedRealtime(),
    ) : FindState
    /** A chosen flight has been found, and the map can go to it. */
    data class Open(val aircraft: Aircraft) : FindState

    companion object {
        const val MOST = 40
        const val KEEP_MS = 30 * 60_000L
    }
}

/** One entry of the logbook in detail. [looking] while its route is being looked up. */
class SightState(val sight: Logbook.Sight, val route: Route?, val looking: Boolean)

/** The aircraft picked with the remote, and whether the map stays centred on it. */
data class Watch(val hex: String, val follow: Boolean)

/** Where else to ask about when following an aircraft whose surroundings reach past what was fetched around the TV. */
fun chase(home: LatLon, fetched: Double, view: Double, followed: LatLon?): LatLon? =
    followed?.takeIf { Geo.distance(home, it) + view > fetched }

private const val UNREACHABLE = "Couldn’t reach the flight-data services. Try again in a minute."

/** The last search results, and whether they were demo traffic. Here so that they outlive the screen. */
internal var lastFound: Pair<Boolean, FindState.Found>? = null

/** Asks for a chosen flight again: first the flight, then the aircraft that flew it. [known] is where it was last. */
internal fun locate(p: Pick, known: Aircraft?, kept: FindState.Found?, ask: (Feeds.By, String) -> Feeds.Result): FindState {
    if (p.callsign != null) {
        val r = ask(Feeds.By.CALLSIGN, p.callsign)
        (r.aircraft.find { it.hex == p.hex } ?: r.aircraft.firstOrNull())?.let { return FindState.Open(it) }
    }
    val r = ask(Feeds.By.HEX, p.hex)
    r.aircraft.firstOrNull()?.let { a ->
        // Some aircraft leave out their callsign now and then.
        return if (p.callsign == null || a.callsign == null) FindState.Open(a)
        else FindState.Found(listOf(a), note = "${p.label} is not in the air now. The same aircraft is flying as:")
    }
    // Silent but high up, probably over an ocean: go where it should be, and keep listening.
    if (r.grounded.isEmpty() && known != null && (known.altitudeFt ?: 0) > Track.COAST_ABOVE_FT) return FindState.Open(known)
    return FindState.Message(if (r.grounded.isNotEmpty()) "${p.label} is on the ground now." else "${p.label} can’t be heard now. It may have landed, or be out of reach of any receiver.", kept)
}

class SkyViewModel(app: Application) : AndroidViewModel(app) {
    val settings = Settings(app.getSharedPreferences("overhead", Context.MODE_PRIVATE))
    private val feeds = Feeds()
    private val seenLog = SeenLog.of(app)
    private val _sky = MutableStateFlow(SkyState())
    val sky: StateFlow<SkyState> = _sky
    private val _search = MutableStateFlow<SearchState>(SearchState.Idle)
    val search: StateFlow<SearchState> = _search
    private val watch = MutableStateFlow<Watch?>(null)
    private var searchJob: Job? = null
    private val _find = MutableStateFlow<FindState>(FindState.Idle)
    val find: StateFlow<FindState> = _find
    private var findJob: Job? = null
    private val picked = Picks(app.getSharedPreferences("overhead", Context.MODE_PRIVATE))
    val picks: StateFlow<List<Pick>> = picked.list
    private val flightSearch by lazy { FlightSearch(feeds, app.assets.open("towns.txt").bufferedReader().useLines(Town::read)) }
    private val pasts = HashMap<String, Pair<Long, List<Fix>>>()
    private var updatesCheckedAt: Long? = null
    private val _logbook = MutableStateFlow<Logbook?>(null)
    val logbook: StateFlow<Logbook?> = _logbook
    private val _sight = MutableStateFlow<SightState?>(null)
    val sight: StateFlow<SightState?> = _sight
    private var sightJob: Job? = null

    private val area = MutableStateFlow<Area?>(null)

    /** The map shows a whole flight in this area, or no longer does. */
    fun lookOver(a: Area?) { area.value = a }

    private suspend fun gatherCrowd() {
        val crowd = Crowd()
        delay(1_200) // in case it is only passed by
        while (true) {
            val cell = area.value?.let { crowd.next(it, SystemClock.elapsedRealtime()) }
            if (cell == null) { delay(2_000); continue }
            val heard = withContext(Dispatchers.IO) { runCatching { feeds.wide(cell.centre, SystemClock::elapsedRealtime) }.getOrNull() }
            crowd.put(cell, heard, SystemClock.elapsedRealtime())
            val all = crowd.all()
            _sky.update { it.copy(crowd = all) }
            delay(if (heard == null) 10_000 else 1_500)
        }
    }

    /** Keeps the sky up to date until cancelled. Runs only while the app or the screensaver is on screen. */
    suspend fun run(updates: Boolean = true) = coroutineScope {
        launch { lookUpRoutes() }
        launch { area.map { it != null }.combine(settings.prefs.map { it.demo }) { on, demo -> on && !demo }.distinctUntilChanged().collectLatest { if (it) gatherCrowd() else _sky.update { s -> if (s.crowd.isEmpty()) s else s.copy(crowd = emptyList()) } } }
        launch { watch.map { it?.hex }.distinctUntilChanged().collectLatest { if (it != null) loadPast(it) } }
        if (updates && Updates.supported) launch { watchForUpdates() }
        settings.prefs
            .map { Triple(it.demo, it.home, it.rangeMetres to minOf(1.0, it.mapZoom)).takeIf { _ -> it.ready } }
            .distinctUntilChanged()
            .collectLatest { key ->
                if (key == null) return@collectLatest
                val (demo, home, area) = key
                delay(400) // lets the range settle while a button is held
                if (demo) runDemo(home) else runLive(home, area.first, area.second)
            }
    }

    private suspend fun runDemo(home: Place) {
        while (true) {
            val now = SystemClock.elapsedRealtime()
            _sky.update {
                val old = if (it.source == SkyState.DEMO_SOURCE) it.tracks else emptyMap()
                val keep = watch.value?.hex
                SkyState(Track.merge(old, Demo.aircraft(home.position, now), now, keep), Demo.routes, SkyState.DEMO_SOURCE, now, history = it.history).recording(keep, now, System.currentTimeMillis())
            }
            delay(5_000)
        }
    }

    private suspend fun runLive(home: Place, range: Double, zoom: Double) {
        if (_sky.value.source == SkyState.DEMO_SOURCE) _sky.value = SkyState()
        var failures = 0
        while (true) {
            try {
                // The map is wider than the range circle, so fetch out to its corners.
                val radius = (range * 2.1 / zoom).coerceAtLeast(40_000.0)
                val r = withContext(Dispatchers.IO) { feeds.near(home.position, radius, SystemClock::elapsedRealtime) }
                val around = chaseAround(home, radius, (range / zoom).coerceAtLeast(20_000.0))
                val kept = watch.value?.hex
                // Not heard in either circle: ask for it by name, wherever it is.
                val alone = if (kept == null || (r.aircraft + around).any { it.hex == kept }) null else findKept(kept)
                val also = around + alone?.aircraft.orEmpty()
                val now = SystemClock.elapsedRealtime()
                val heard = r.aircraft.map { SeenLog.Heard(it.hex, it.callsign, Geo.distance(home.position, it.position) <= range, it.registration, it.type,
                    SeenLog.Pass(Geo.distance(home.position, it.position), Geo.bearing(home.position, it.position), it.altitudeFt, it.speedKt, it.track, it.position)) }
                val seen = withContext(Dispatchers.IO) { runCatching { seenLog.record(heard, r.grounded, System.currentTimeMillis()) }.getOrDefault(emptyMap()) }
                _sky.update { it.copy(tracks = Track.merge(it.tracks, (r.aircraft + also).sortedBy(Aircraft::positionAt).associateBy(Aircraft::hex).values.toList(), now, watch.value?.hex), seen = it.seen.filterKeys(it.tracks::containsKey) + seen, source = r.source, updatedAt = now, failing = false,
                    landed = if (kept != null && (kept in r.grounded || alone?.grounded?.contains(kept) == true)) kept else null)
                    .recording(watch.value?.hex, now, System.currentTimeMillis()) }
                failures = 0
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                failures++
                val now = SystemClock.elapsedRealtime()
                _sky.update { it.copy(tracks = Track.merge(it.tracks, emptyList(), now, watch.value?.hex), failing = true) }
            }
            // These services are run by volunteers: poll gently, and back off when something is wrong.
            delay(if (failures == 0) 8_000L else minOf(10_000L * failures, 60_000L))
        }
    }

    /** Aircraft around the one being followed. Failing to get them does not matter: the next round tries again. */
    private suspend fun chaseAround(home: Place, fetched: Double, view: Double): List<Aircraft> {
        val track = watch.value?.takeIf { it.follow }?.let { _sky.value.tracks[it.hex] }
        val there = chase(home.position, fetched, view, track?.positionAt(SystemClock.elapsedRealtime())) ?: return emptyList()
        return withContext(Dispatchers.IO) { runCatching { feeds.near(there, view * 2.1, SystemClock::elapsedRealtime).aircraft }.getOrDefault(emptyList()) }
    }

    private suspend fun findKept(hex: String): Feeds.Result? =
        withContext(Dispatchers.IO) { runCatching { feeds.find(Feeds.By.HEX, hex, SystemClock::elapsedRealtime) }.getOrNull() }

    fun watch(w: Watch?) {
        if (watch.value?.hex != w?.hex) _sky.update { it.recording(w?.hex, SystemClock.elapsedRealtime(), System.currentTimeMillis()) }
        watch.value = w
    }

    /** Fetches where [hex] has been, once it has stayed selected for a moment. */
    private suspend fun loadPast(hex: String) {
        fun show(past: List<Fix>) = _sky.update { s -> s.history?.takeIf { it.hex == hex }?.let { s.copy(history = it.after(past)) } ?: s }
        val now = SystemClock.elapsedRealtime()
        if (_sky.value.source == SkyState.DEMO_SOURCE) {
            _sky.value.tracks[hex]?.let { t -> show(Demo.past(t.aircraft, System.currentTimeMillis() - (now - t.aircraft.positionAt))) }
            return
        }
        pasts[hex]?.takeIf { now - it.first < 300_000 }?.let { show(it.second); return }
        delay(1_200)
        while (true) {
            try {
                val past = withContext(Dispatchers.IO) { Traces.flight(hex) }
                if (pasts.size > 12) pasts.clear()
                pasts[hex] = SystemClock.elapsedRealtime() to past
                show(past)
                return
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                show(emptyList())
                delay(180_000)
            }
        }
    }

    /** Looks among the aircraft on screen, then asks the feeds about the whole world. */
    fun findFlight(query: String) {
        findJob?.cancel()
        val q = Flights.tidy(query)
        if (q.isEmpty()) { _find.value = kept() ?: FindState.Idle; return }
        val home = settings.prefs.value.home.position
        val coded = q.any { it.isDigit() } || '-' in q
        if (coded) shown { it.callsign.holds(q) || it.registration.holds(q) || _sky.value.routes[it.callsign]?.flightNumber.holds(q) }?.let { show(it, query); return }
        if (settings.prefs.value.demo) {
            show(mentioned(query) ?: FindState.Message("Only the demo traffic can be searched now. Turn demo traffic off to search real flights."), query)
            return
        }
        _find.value = FindState.Busy
        findJob = viewModelScope.launch {
            val answer = try {
                withContext(Dispatchers.IO) { search(query, q, home) { ensureActive() } }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                FindState.Message(UNREACHABLE)
            }
            show(answer, query)
        }
    }

    private fun show(s: FindState, query: String) {
        val demo = settings.prefs.value.demo
        val state = if (s is FindState.Found) s.copy(query = query.trim()).also { lastFound = demo to it } else s
        _find.value = state
    }

    /** The last results, for half an hour. */
    private fun kept(): FindState.Found? =
        lastFound?.takeIf { (demo, f) -> demo == settings.prefs.value.demo && SystemClock.elapsedRealtime() - f.at < FindState.KEEP_MS }?.second

    /** Finds where a flight chosen from the results, or an earlier choice, is by now. */
    fun pick(p: Pick) {
        findJob?.cancel()
        val now = SystemClock.elapsedRealtime()
        val listed = kept()?.aircraft?.find { it.hex == p.hex && it.callsign == p.callsign }
        val shown = _sky.value.tracks[p.hex]?.aircraft?.takeIf { p.callsign == null || it.callsign == p.callsign }
        val known = listOfNotNull(shown, listed).maxByOrNull { it.positionAt }
        if (known != null && (settings.prefs.value.demo || now - known.positionAt < Track.SILENT_MS)) { _find.value = FindState.Open(known); return }
        if (settings.prefs.value.demo) { _find.value = FindState.Message("Turn demo traffic off to follow ${p.label}.", kept()); return }
        _find.value = FindState.Locating(p.label)
        findJob = viewModelScope.launch {
            _find.value = try {
                withContext(Dispatchers.IO) { locate(p, known, kept()) { by, v -> feeds.find(by, v, SystemClock::elapsedRealtime) } }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                FindState.Message(UNREACHABLE, kept())
            }
        }
    }

    private fun String?.holds(q: String) = this != null && q.replace("-", "") in replace("-", "").uppercase()

    /** Aircraft already on screen that fit. */
    private fun shown(fits: (Aircraft) -> Boolean): FindState.Found? {
        val s = _sky.value
        val list = s.tracks.values.map { it.aircraft }.filter(fits).ifEmpty { return null }
        val home = settings.prefs.value.home.position
        return FindState.Found(
            list.sortedBy { Geo.distance(home, it.position) }.take(FindState.MOST),
            list.mapNotNull { a -> s.routes[a.callsign]?.let { a.hex to "${it.from.city} (${it.from.code}) to ${it.to.city} (${it.to.code})" } }.toMap(),
            list.size,
        )
    }

    private fun mentioned(query: String) = shown { FlightSearch.mentions(query, it, Types.airline(it.callsign), _sky.value.routes[it.callsign]) }

    /** From the most certain reading of what was typed to the least. */
    private fun search(query: String, q: String, home: LatLon, check: () -> Unit): FindState {
        val finder = flightSearch
        val ask = finder.understand(query)
        var grounded = 0
        fun byName(): FindState? {
            val r = finder.run(ask!!, home, SystemClock::elapsedRealtime, check)
            grounded += r.grounded
            // Those on screen include any that are missing from the published routes.
            val codes = ask.airlines.map { it.code }
            val open = ask.number == null && ask.from == null && ask.to == null && ask.either == null
            val also = if (open) _sky.value.tracks.values.map { it.aircraft }.filter { a -> Types.isAirlineCallsign(a.callsign) && a.callsign!!.take(3) in codes && r.aircraft.none { it.hex == a.hex } } else emptyList()
            val all = (r.aircraft + also).sortedBy { Geo.distance(home, it.position) }
            return if (all.isEmpty()) null else FindState.Found(all.take(FindState.MOST), r.routes, all.size)
        }
        fun byCode(): FindState? {
            for ((by, value) in Flights.asks(q, Flights::operators)) {
                val r = feeds.find(by, value, SystemClock::elapsedRealtime)
                if (r.aircraft.isNotEmpty()) return FindState.Found(r.aircraft.take(FindState.MOST))
                grounded += r.grounded.size
                check()
            }
            return null
        }
        val oneWord = !query.trim().contains(' ')
        // "BA 178" is a flight number, whatever else it could mean. "British Airways 178" is not.
        val code = oneWord || Flights.looksLikeOne(q)
        val steps = when {
            code && q.any { it.isDigit() } -> listOf(::byCode)
            ask == null -> if (code) listOf(::byCode) else emptyList()
            ask.fuzzy && code -> listOf(::byCode, ::byName)
            else -> listOf(::byName)
        }
        for (step in steps) step()?.let { return it }
        mentioned(query)?.let { return it }
        val name = query.trim()
        val airline = ask?.airlines?.firstOrNull()?.name
        return FindState.Message(
            when {
                grounded == 1 -> "$name is on the ground at the moment."
                grounded > 1 -> "None in the air at the moment. $grounded are on the ground."
                airline != null && ask.number == null -> "No $airline flight like that can be heard at the moment. There may be none in the air, or the route may not be in the published lists."
                q.none { it.isDigit() } -> "No airline or aircraft was found for “$name”. For a city, add an airline: British Airways New York."
                else -> "$name was not found. It may not be in the air, or no receiver can hear it. Some flights use a different code on the radio from the one on the ticket: try the airline and the city instead."
            },
        )
    }

    /** Starts watching an aircraft that a search found, which may be far outside the usual circle. */
    fun adopt(a: Aircraft) {
        if (!settings.prefs.value.demo) {
            val route = kept()?.routes?.get(a.hex) ?: _sky.value.routes[a.callsign]?.let { "${it.from.city} (${it.from.code}) to ${it.to.city} (${it.to.code})" }
            picked.add(Pick(a, route.orEmpty().ifEmpty { if (picks.value.any { it.label == a.label }) "" else listOfNotNull(Types.airline(a.callsign), a.typeName).joinToString(", ") }))
        }
        _find.value = kept() ?: FindState.Idle
        val now = SystemClock.elapsedRealtime()
        _sky.update { it.copy(tracks = Track.merge(it.tracks, if (a.hex in it.tracks) emptyList() else listOf(a), now, a.hex)) }
        watch(Watch(a.hex, true))
    }

    private suspend fun lookUpRoutes() {
        val keeper = RouteKeeper()
        while (true) {
            val s = _sky.value
            val home = settings.prefs.value.home
            val clock = SystemClock.elapsedRealtime()
            var next: Sighting? = null
            if (s.source != null && s.source != SkyState.DEMO_SOURCE) {
                val all = sightings(s.tracks.values, home.position, home.elevation, clock)
                // Every one is checked each time, to know for how long a route has looked wrong.
                for (x in (all.filter { it.aircraft.hex == watch.value?.hex } + all.take(60)).distinctBy { it.aircraft.hex }) {
                    val call = x.aircraft.callsign?.takeIf(Types::isAirlineCallsign) ?: continue
                    if (call in s.routes && x.track.silentFor(clock) > Track.SILENT_MS) continue // its heading is old news
                    when (val step = keeper.check(call, call in s.routes, s.routes[call], s.flying(x), clock)) {
                        RouteKeeper.Step.Keep -> {}
                        RouteKeeper.Step.Ask -> next = next ?: x
                        is RouteKeeper.Step.Restore -> {
                            keeper.restored(call, clock)
                            _sky.update { if (it.source == SkyState.DEMO_SOURCE) it else it.copy(routes = it.routes + (call to step.route)) }
                        }
                    }
                }
            }
            if (next == null) {
                delay(2_000)
                continue
            }
            try {
                val call = next.aircraft.callsign!!
                val answer = withContext(Dispatchers.IO) { Routes.look(call, s.flying(next)) }
                keeper.answered(call, answer, s.routes.keys, SystemClock.elapsedRealtime())
                _sky.update { if (it.source == SkyState.DEMO_SOURCE) it else it.copy(routes = trim(it.routes) + (call to answer.route)) }
                delay(500)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                delay(30_000)
            }
        }
    }

    private fun trim(m: Map<String, Route?>) = if (m.size < 400) m else m.entries.drop(200).associate { it.key to it.value }

    private suspend fun watchForUpdates() {
        while (true) {
            val now = SystemClock.elapsedRealtime()
            // Coming back to the app is not a reason to ask again.
            if (updatesCheckedAt.let { it == null || now - it > 3_600_000 }) {
                updatesCheckedAt = now
                Updates.check()
            }
            delay(12 * 3_600_000L)
        }
    }

    /** What pressing OK on the version in the menu does: install what was found, or look again. */
    fun updateApp() {
        val release = when (val s = Updates.current.value) {
            is UpdateState.Available -> s.release
            is UpdateState.Failed -> s.release
            else -> null
        }
        viewModelScope.launch { if (release != null) Updates.install(getApplication(), release) else Updates.check() }
    }

    /** Reads the logbook afresh, each time it is opened. */
    fun openLogbook() {
        viewModelScope.launch { runCatching { withContext(Dispatchers.IO) { seenLog.logbook() } }.onSuccess { _logbook.value = it }
            // Smaller airlines are not among the names in the app.
            if (_logbook.value?.airlines?.any { it.name == null } == true) runCatching {
                val names = withContext(Dispatchers.IO) { Standing.airlines(Http::text).associate { it.code to it.name } }
                _logbook.update { b -> b?.copy(airlines = b.airlines.map { it.copy(name = it.name ?: names[it.code]) }) }
            }
        }
    }

    /** Looks up the last flight by an aircraft of this type, and then where it was going. */
    fun openSight(type: String) {
        sightJob?.cancel()
        _sight.value = null
        sightJob = viewModelScope.launch {
            val s = withContext(Dispatchers.IO) { runCatching { seenLog.lastSight(type) }.getOrNull() } ?: return@launch
            val asked = Types.isAirlineCallsign(s.callsign)
            _sight.value = SightState(s, null, asked)
            if (asked) {
                val r = withContext(Dispatchers.IO) { runCatching { Routes.find(s.callsign!!, s.pass?.let { Flying(it.position, it.track, null, it.altitudeFt) }) }.getOrNull() }
                _sight.value = SightState(s, r?.takeIf { s.pass == null || it.plausibleFor(s.pass.position) }, false)
            }
        }
    }

    fun update(change: (Prefs) -> Prefs) = settings.update(change)

    fun setHome(place: Place) {
        searchJob?.cancel()
        _search.value = SearchState.Idle
        if (settings.prefs.value.place?.position != place.position) _sky.value = SkyState()
        settings.update { it.copy(place = place, demo = false) }
    }

    fun findPlace(query: String) {
        if (query.isBlank()) return
        startSearch {
            val found = withContext(Dispatchers.IO) { Places.search(query) }
            if (found.isEmpty()) SearchState.Message("Nothing found for “${query.trim()}”. Try a nearby town, or coordinates like 51.47, -0.45.")
            else SearchState.Found(found)
        }
    }

    fun locationDenied() {
        searchJob?.cancel()
        _search.value = SearchState.Message("Location permission is off. Search for your town instead.")
    }

    @SuppressLint("MissingPermission") // only called once the permission has been granted
    fun useDeviceLocation() = startSearch {
        val lm = getApplication<Application>().getSystemService(Context.LOCATION_SERVICE) as LocationManager
        val providers = lm.getProviders(true)
        val fix = providers.firstNotNullOfOrNull { p -> lm.getLastKnownLocation(p) }
            ?: providers.filter { it != LocationManager.PASSIVE_PROVIDER }.firstNotNullOfOrNull { current(lm, it) }
        if (fix == null) SearchState.Message("This device can’t tell where it is. Search for your town instead.")
        else SearchState.Found(listOf(Place("This TV", "Location from the device", LatLon(fix.latitude, fix.longitude), if (fix.hasAltitude()) fix.altitude else 0.0)))
    }

    @SuppressLint("MissingPermission")
    private suspend fun current(lm: LocationManager, provider: String): Location? = withTimeoutOrNull(15_000) {
        suspendCancellableCoroutine { c ->
            val cancel = CancellationSignal()
            c.invokeOnCancellation { cancel.cancel() }
            LocationManagerCompat.getCurrentLocation(lm, provider, cancel, { it.run() }) { if (c.isActive) c.resume(it) }
        }
    }

    private fun startSearch(work: suspend () -> SearchState) {
        searchJob?.cancel()
        _search.value = SearchState.Busy
        searchJob = viewModelScope.launch {
            _search.value = try {
                work()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                SearchState.Message("Couldn’t reach the search service. Check the TV’s internet connection and try again.")
            }
        }
    }
}
