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
    data class Message(val text: String) : FindState
    data class Found(val aircraft: List<Aircraft>) : FindState
}

/** The aircraft picked with the remote, and whether the map stays centred on it. */
data class Watch(val hex: String, val follow: Boolean)

/** Where else to ask about when following an aircraft whose surroundings reach past what was fetched around the TV. */
fun chase(home: LatLon, fetched: Double, view: Double, followed: LatLon?): LatLon? =
    followed?.takeIf { Geo.distance(home, it) + view > fetched }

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
    private val pasts = HashMap<String, Pair<Long, List<Fix>>>()
    private var updatesCheckedAt: Long? = null
    private val _logbook = MutableStateFlow<Logbook?>(null)
    val logbook: StateFlow<Logbook?> = _logbook

    /** Keeps the sky up to date until cancelled. Runs only while the app or the screensaver is on screen. */
    suspend fun run(updates: Boolean = true) = coroutineScope {
        launch { lookUpRoutes() }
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
                val heard = r.aircraft.map { SeenLog.Heard(it.hex, it.callsign, Geo.distance(home.position, it.position) <= range, it.registration, it.type) }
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
        if (q.isEmpty()) { _find.value = FindState.Idle; return }
        val plain = q.replace("-", "")
        fun String?.has() = this != null && plain in replace("-", "").uppercase()
        val here = _sky.value.let { s -> s.tracks.values.map { it.aircraft }.filter { it.callsign.has() || it.registration.has() || s.routes[it.callsign]?.flightNumber.has() } }
        if (here.isNotEmpty()) { _find.value = FindState.Found(here.sortedBy { it.label.length }.take(6)); return }
        if (settings.prefs.value.demo) { _find.value = FindState.Message("Only the demo traffic can be searched now. Turn demo traffic off to search real flights."); return }
        _find.value = FindState.Busy
        findJob = viewModelScope.launch {
            _find.value = try {
                withContext(Dispatchers.IO) {
                    var onGround = false
                    for ((by, value) in Flights.asks(q, Flights::operators)) {
                        val r = feeds.find(by, value, SystemClock::elapsedRealtime)
                        if (r.aircraft.isNotEmpty()) return@withContext FindState.Found(r.aircraft.take(6))
                        onGround = onGround || r.grounded.isNotEmpty()
                        ensureActive()
                    }
                    FindState.Message(
                        if (onGround) "$q is on the ground at the moment."
                        else "$q was not found. It may not be in the air, or no receiver can hear it. Some flights also use a different code on the radio from the one on the ticket: the registration, if you know it, always works.",
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                FindState.Message("Couldn’t reach the flight-data services. Try again in a minute.")
            }
        }
    }

    /** Starts watching an aircraft that a search found, which may be far outside the usual circle. */
    fun adopt(a: Aircraft) {
        _find.value = FindState.Idle
        val now = SystemClock.elapsedRealtime()
        _sky.update { it.copy(tracks = Track.merge(it.tracks, if (a.hex in it.tracks) emptyList() else listOf(a), now, a.hex)) }
        watch(Watch(a.hex, true))
    }

    private suspend fun lookUpRoutes() {
        while (true) {
            val s = _sky.value
            val home = settings.prefs.value.home
            val next = if (s.source == null || s.source == SkyState.DEMO_SOURCE) null else
                sightings(s.tracks.values, home.position, home.elevation, SystemClock.elapsedRealtime())
                    .let { all -> all.filter { it.aircraft.hex == watch.value?.hex } + all.take(60) }
                    .firstOrNull { Types.isAirlineCallsign(it.aircraft.callsign ?: "") && it.aircraft.callsign !in s.routes }
            if (next == null) {
                delay(2_000)
                continue
            }
            try {
                val call = next.aircraft.callsign!!
                val route = withContext(Dispatchers.IO) { Routes.find(call, next.position, next.aircraft.track) }
                _sky.update { if (it.source == SkyState.DEMO_SOURCE) it else it.copy(routes = trim(it.routes) + (call to route)) }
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
        viewModelScope.launch { runCatching { withContext(Dispatchers.IO) { seenLog.logbook() } }.onSuccess { _logbook.value = it } }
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
