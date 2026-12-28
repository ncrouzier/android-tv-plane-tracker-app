package tv.overhead

import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.flow.first
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import tv.overhead.data.Pick
import tv.overhead.data.Place
import tv.overhead.model.LatLon

/** Runs the app's own update loop against the real services. Off unless OVERHEAD_LIVE is set. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class LiveLoopTest {
    @Test fun fillsTheSkyAndSwitchesToDemo() = runBlocking {
        assumeTrue(System.getenv("OVERHEAD_LIVE") != null)
        val model = SkyViewModel(RuntimeEnvironment.getApplication())
        model.setHome(Place("Washington", "", LatLon(38.95, -77.3), 100.0))
        val loop = launch { model.run() }
        val live = withTimeoutOrNull(25_000) { model.sky.first { s -> s.routes.values.count { it != null } >= 2 } }
        assertNotNull("no live data: ${model.sky.value}", live)
        assertTrue(live!!.tracks.isNotEmpty()); assertFalse(live.failing)
        println("LIVE loop ${live.source} ${live.tracks.size} aircraft, ${live.routes.size} routes looked up")
        for ((c, r) in live.routes) println("LIVE loop $c ${live.tracks.values.first { it.aircraft.callsign == c }.aircraft.let { "${it.altitudeFt} ft, ${it.climbFpm} fpm, track ${it.track?.toInt()}" }}: ${r?.let { "${it.airline} ${it.flightNumber}, ${it.from.city} to ${it.to.city}" }}")
        // Follow the furthest one: aircraft beyond the usual circle should turn up around it.
        val home = LatLon(38.95, -77.3)
        fun far(s: SkyState) = s.tracks.values.maxOf { tv.overhead.model.Geo.distance(home, it.aircraft.position) }
        val before = far(live)
        model.watch(Watch(live.tracks.values.maxBy { tv.overhead.model.Geo.distance(home, it.aircraft.position) }.aircraft.hex, follow = true))
        val chased = withTimeoutOrNull(25_000) { model.sky.first { far(it) > before + 5_000 } }
        println("LIVE loop furthest ${before.toInt() / 1000} km, following ${far(model.sky.value).toInt() / 1000} km")
        assertNotNull("nothing beyond the usual circle", chased)
        model.watch(null)
        // Find a real flight by its registration, from a search that starts in an empty sky.
        val known = model.sky.value.tracks.values.map { it.aircraft }.last { it.registration != null && it.callsign != null }
        model.setHome(Place("Mid-ocean", "", LatLon(-40.0, -100.0), 0.0))
        withTimeoutOrNull(3_000) { model.sky.first { it.tracks.isEmpty() } }
        model.findFlight(known.registration!!)
        val found = withTimeoutOrNull(12_000) { 
            // The search runs on the main thread's queue, which only moves here when told to.
            while (model.find.value is FindState.Busy || model.find.value is FindState.Idle) { org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle(); kotlinx.coroutines.delay(100) }
            model.find.value
        }
        println("LIVE find ${known.registration}: ${(found as? FindState.Found)?.aircraft?.map { it.label } ?: found}")
        assertTrue(found is FindState.Found)
        for (q in listOf("delta atlanta", "deltaa to atlanta", "zzyzzx")) {
            model.findFlight(q)
            withTimeoutOrNull(25_000) { while (model.find.value is FindState.Busy) { org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle(); kotlinx.coroutines.delay(100) } }
            val f = model.find.value
            println("LIVE typed $q: ${(f as? FindState.Found)?.let { "${it.total}, ${it.routes.values.firstOrNull()}" } ?: f}")
            assertTrue(q, if (q == "zzyzzx") f is FindState.Message else f is FindState.Found && f.routes.values.all { "(ATL)" in it })
        }
        // The last results are still there, and choosing one leads to it, wherever it is by now.
        model.findFlight(""); assertNull((model.find.value as FindState.Found).note); assertEquals("deltaa to atlanta", (model.find.value as FindState.Found).query)
        for (p in listOf(Pick((model.find.value as FindState.Found).aircraft.last()), Pick(known.hex, null, "x", ""))) {
            model.pick(p)
            withTimeoutOrNull(12_000) { while (model.find.value is FindState.Locating) { org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle(); kotlinx.coroutines.delay(100) } }
            println("LIVE pick ${p.label}: ${(model.find.value as? FindState.Open)?.aircraft?.label ?: model.find.value}"); assertTrue(model.find.value is FindState.Open)
        }
        // The map of a whole flight fills up with everyone else.
        model.lookOver(tv.overhead.data.Area(38.0, -10.0, 60.0, 25.0, tv.overhead.model.LatLon(51.0, 0.0)))
        withTimeoutOrNull(9_000) { while (true) { org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle(); kotlinx.coroutines.delay(100) } }
        println("LIVE crowd: ${model.sky.value.crowd.size}"); assertTrue(model.sky.value.crowd.size > 20)
        model.lookOver(null); withTimeoutOrNull(500) { while (true) { org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle(); kotlinx.coroutines.delay(50) } }
        assertTrue(model.sky.value.crowd.isEmpty())
        model.adopt((found as FindState.Found).aircraft[0])
        assertEquals(known.hex, model.picks.value.first().hex); assertTrue(model.find.value is FindState.Found)
        assertTrue(known.hex in model.sky.value.tracks)
        val moved = withTimeoutOrNull(30_000) { model.sky.first { (it.history?.fixes?.size ?: 0) >= 3 } }
        println("LIVE history ${model.sky.value.history?.fixes?.size} fixes, loading ${model.sky.value.history?.loading}")
        assertNotNull("not kept up to date from far away", moved)
        model.watch(null)
        model.setHome(Place("London", "", home, 20.0))
        model.update { it.copy(demo = true) }
        val demo = withTimeoutOrNull(5_000) { model.sky.first { it.source == SkyState.DEMO_SOURCE } }!!
        assertTrue(demo.tracks.keys.all { it.startsWith("demo") })
        model.update { it.copy(demo = false) }
        assertNotNull(withTimeoutOrNull(15_000) { model.sky.first { s -> s.source != null && s.tracks.keys.none { it.startsWith("demo") } && s.tracks.isNotEmpty() } })
        loop.cancel()
    }
}
