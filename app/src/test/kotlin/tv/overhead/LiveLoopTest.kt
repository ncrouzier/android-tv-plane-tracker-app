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
import tv.overhead.data.Place
import tv.overhead.model.LatLon

/** Runs the app's own update loop against the real services. Off unless OVERHEAD_LIVE is set. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class LiveLoopTest {
    @Test fun fillsTheSkyAndSwitchesToDemo() = runBlocking {
        assumeTrue(System.getenv("OVERHEAD_LIVE") != null)
        val model = SkyViewModel(RuntimeEnvironment.getApplication())
        model.setHome(Place("London", "", LatLon(51.5, -0.12), 20.0))
        val loop = launch { model.run() }
        val live = withTimeoutOrNull(25_000) { model.sky.first { s -> s.routes.values.count { it != null } >= 2 } }
        assertNotNull("no live data: ${model.sky.value}", live)
        assertTrue(live!!.tracks.isNotEmpty()); assertFalse(live.failing)
        println("LIVE loop ${live.source} ${live.tracks.size} aircraft, ${live.routes.size} routes looked up")
        // Follow the furthest one: aircraft beyond the usual circle should turn up around it.
        val home = LatLon(51.5, -0.12)
        fun far(s: SkyState) = s.tracks.values.maxOf { tv.overhead.model.Geo.distance(home, it.aircraft.position) }
        val before = far(live)
        model.watch(Watch(live.tracks.values.maxBy { tv.overhead.model.Geo.distance(home, it.aircraft.position) }.aircraft.hex, follow = true))
        val chased = withTimeoutOrNull(25_000) { model.sky.first { far(it) > before + 5_000 } }
        println("LIVE loop furthest ${before.toInt() / 1000} km, following ${far(model.sky.value).toInt() / 1000} km")
        assertNotNull("nothing beyond the usual circle", chased)
        model.watch(null)
        model.update { it.copy(demo = true) }
        val demo = withTimeoutOrNull(5_000) { model.sky.first { it.source == SkyState.DEMO_SOURCE } }!!
        assertTrue(demo.tracks.keys.all { it.startsWith("demo") })
        model.update { it.copy(demo = false) }
        assertNotNull(withTimeoutOrNull(15_000) { model.sky.first { s -> s.source != null && s.tracks.keys.none { it.startsWith("demo") } && s.tracks.isNotEmpty() } })
        loop.cancel()
    }
}
