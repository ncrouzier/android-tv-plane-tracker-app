package tv.overhead

import android.graphics.Bitmap
import android.os.SystemClock
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.compose.runtime.*
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import tv.overhead.data.*
import tv.overhead.model.*
import tv.overhead.ui.*
import kotlinx.coroutines.runBlocking
import java.io.File

/** Drives the real UI with remote-control keys. Pictures go to app/build/screens. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w960dp-h540dp-land-television-xhdpi", application = android.app.Application::class)
class ScreenTest {
    /** A TV has no touchscreen. This has to be set before the activity starts, or buttons refuse focus. */
    @get:Rule(order = 0) val noTouch = object : org.junit.rules.ExternalResource() {
        override fun before() = androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().setInTouchMode(false)
    }
    @get:Rule(order = 1) val rule = createAndroidComposeRule<ComponentActivity>()
    private var prefs by mutableStateOf(Prefs(demo = true))
    private var sky by mutableStateOf(SkyState())
    private var search by mutableStateOf<SearchState>(SearchState.Idle)
    private var picked: Place? = null
    private var searched: String? = null

    @Before fun setUp() { 
        rule.mainClock.autoAdvance = false
    }

    private fun demoSky(): SkyState {
        val now = SystemClock.elapsedRealtime()
        var tracks = emptyMap<String, Track>()
        for (t in 18 downTo 0) {
            val at = now - t * 5000
            // Demo time runs from zero; report it on the test clock.
            tracks = Track.merge(tracks, Demo.aircraft(Demo.PLACE.position, 90_000L - t * 5000).map { it.copy(positionAt = at) }, at)
        }
        return SkyState(tracks, Demo.routes, source = SkyState.DEMO_SOURCE, updatedAt = now)
    }

    private fun start(p: Prefs, s: SkyState? = null) {
        prefs = p; sky = s ?: demoSky()
        rule.setContent { Root(prefs, sky, search, { prefs = it(prefs) }, {}, { searched = it }, { picked = it }) }
        settle()
    }

    private fun settle(ms: Long = 600) {
        rule.runOnUiThread { androidx.compose.runtime.snapshots.Snapshot.sendApplyNotifications() }
        rule.mainClock.advanceTimeBy(ms)
        rule.waitForIdle()
    }

    private fun press(vararg codes: Int) = codes.forEach { code ->
        rule.runOnUiThread {
            rule.activity.window.decorView.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, code))
            rule.activity.window.decorView.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_UP, code))
        }
        settle()
    }

    private fun shoot(name: String): Bitmap {
        val v = rule.activity.window.decorView
        val b = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888)
        rule.runOnUiThread { v.draw(android.graphics.Canvas(b)) }
        File("build/screens").mkdirs()
        File("build/screens/$name.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
        return b
    }

    @Test fun radar() { start(Prefs(demo = true)); settle(5000); shoot("radar") }
    @Test fun sky() { start(Prefs(demo = true, mode = Mode.SKY, facing = 225)); settle(5000); shoot("sky") }
    @Test fun board() { start(Prefs(demo = true, mode = Mode.BOARD, units = Units.METRIC)); settle(5000); shoot("board") }
    @Test fun spotlight() { start(Prefs(demo = true, mode = Mode.SPOTLIGHT, facing = 225)); settle(5000); shoot("spotlight") }
    @Test fun map() { start(Prefs(demo = true, mode = Mode.MAP)); settle(5000); shoot("map") }
    /** Stand-in tiles in OpenStreetMap's own colours, numbered so that a misplaced tile is obvious. */
    private fun fakeTile(k: TileKey): ByteArray {
        val b = Bitmap.createBitmap(256, 256, Bitmap.Config.ARGB_8888)
        val c = android.graphics.Canvas(b); val p = android.graphics.Paint(1)
        c.drawColor(0xFFF2EFE9.toInt())
        p.color = 0xFFAAD3DF.toInt(); c.drawRect(0f, 150f, 256f, 190f, p)
        p.color = 0xFFADD19E.toInt(); c.drawRect(150f, 20f, 240f, 100f, p)
        p.color = 0xFFE892A2.toInt(); c.drawRect(60f, 0f, 68f, 256f, p)
        p.color = 0xFF333333.toInt(); p.textSize = 22f; c.drawText("${k.z}/${k.x}/${k.y}", 80f, 130f, p)
        p.style = android.graphics.Paint.Style.STROKE; c.drawRect(0f, 0f, 255f, 255f, p)
        return java.io.ByteArrayOutputStream().also { b.compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()
    }

    @Test fun mapTiles() {
        val asked = java.util.concurrent.ConcurrentHashMap.newKeySet<TileKey>()
        prefs = Prefs(demo = true); sky = demoSky()
        rule.setContent { MapScreen(Scene(sky, prefs)) { asked += it; fakeTile(it) } }
        // Tiles arrive on real background threads, so wait until the far corner has been painted.
        var corner = 0
        for (i in 1..200) {
            settle(50); Thread.sleep(25)
            corner = shoot("maptiles").getPixel(1900, 300)
            if (corner != 0 && android.graphics.Color.red(corner) < 100) break
        }
        assertTrue("map not painted", android.graphics.Color.red(corner) < 100)
        val z = asked.first().z
        val home = TileKey(z, (Mercator.x(-0.12) * (1 shl z)).toInt(), (Mercator.y(51.5) * (1 shl z)).toInt())
        assertTrue("$home not in $asked", home in asked)
        assertTrue("${asked.size} tiles", asked.size in 8..60)
    }

    /** Off unless OVERHEAD_LIVE is set, so that ordinary test runs do not lean on free services. */
    @Test fun live() {
        org.junit.Assume.assumeTrue(System.getenv("OVERHEAD_LIVE") != null)
        val home = Places.search("Leeds").first().let { assertEquals("United Kingdom", it.detail.substringAfter(", ")); Place("London", "", LatLon(51.5, -0.12), 20.0) }
        val got = Feeds().near(home.position, 90_000.0, SystemClock::elapsedRealtime)
        assertTrue("only ${got.aircraft.size} aircraft", got.aircraft.isNotEmpty())
        val now = SystemClock.elapsedRealtime()
        val tracks = Track.merge(emptyMap(), got.aircraft, now)
        val calls = sightings(tracks.values, home.position, 20.0, now).mapNotNull { it.aircraft.callsign }.filter { Types.isAirlineCallsign(it) }.take(12)
        val routes = calls.associateWith { Thread.sleep(300); Routes.find(it) }
        println("LIVE ${got.source} ${got.aircraft.size} aircraft, ${routes.values.count { it != null }}/${calls.size} routes")
        start(Prefs(place = home, mode = Mode.MAP, units = Units.IMPERIAL), SkyState(tracks, routes, got.source, now, seen = tracks.keys.associateWith { 1 }))
        runBlocking {
            for (a in sightings(tracks.values, home.position, 20.0, now).map { it.aircraft }.filter { it.registration != null }.take(6)) {
                val p = runCatching { Photos.of(a) }
                println("LIVE found ${a.registration} ${a.typeName}: ${runCatching { Photos.find(a, Http::text) }}")
                println("LIVE photo ${a.registration} ${a.type}: ${p.fold({ it?.let { "${it.image.width}x${it.image.height} ${it.credit}" } ?: "none" }, { "$it" })}")
                kotlinx.coroutines.delay(1500)
            }
        }
        // Tiles are requested as the map is drawn, and here it is only drawn when photographed.
        repeat(12) { settle(100); shoot("live-map"); Thread.sleep(400) }
        for (m in listOf(Mode.RADAR, Mode.SPOTLIGHT, Mode.BOARD)) { prefs = prefs.copy(mode = m); settle(1500); settle(1500); shoot("live-" + m.name.lowercase()) }
    }

    @Test fun strip() { start(Prefs(demo = true)); shoot("strip"); rule.onNodeWithText("OK opens the menu", substring = true).assertExists(); settle(5500); rule.onNodeWithText("OK opens the menu", substring = true).assertDoesNotExist() }

    @Test fun quietSky() {
        start(Prefs(place = Place("Leeds", "", LatLon(53.8, -1.55), 0.0)), SkyState(source = "x", updatedAt = SystemClock.elapsedRealtime()))
        rule.onNodeWithText("Quiet sky").assertExists()
        sky = SkyState(failing = true); settle()
        rule.onAllNodesWithText("No flight data").assertCountEquals(2)
        settle(5000); shoot("offline")
    }

    @Test fun remoteChangesDisplayRangeAndMenu() {
        start(Prefs(demo = true))
        press(KeyEvent.KEYCODE_DPAD_RIGHT); assertEquals(Mode.MAP, prefs.mode)
        press(KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_LEFT); assertEquals(Mode.BOARD, prefs.mode)
        press(KeyEvent.KEYCODE_DPAD_UP); assertEquals(3, prefs.rangeIndex)
        press(KeyEvent.KEYCODE_DPAD_CENTER); rule.onNodeWithText("Menu").assertExists()
        press(KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_DPAD_RIGHT); assertEquals(Units.METRIC, prefs.units)
        press(KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_DPAD_RIGHT); assertEquals(0, prefs.facing)
        rule.onNodeWithText("Top of the radar").assertExists()
        shoot("menu")
        rule.runOnUiThread { rule.activity.onBackPressedDispatcher.onBackPressed() }; settle()
        rule.onNodeWithText("Menu").assertDoesNotExist()
        press(KeyEvent.KEYCODE_DPAD_RIGHT); assertEquals(Mode.RADAR, prefs.mode) // keys still reach the display
    }

    @Test fun updateIsOfferedAndInstalledFromTheMenu() {
        var asked = 0
        var updates by mutableStateOf<UpdateState>(UpdateState.Unknown)
        prefs = Prefs(place = Place("London", "", LatLon(51.5, -0.12), 20.0), facing = 0); sky = demoSky()
        rule.setContent { Root(prefs, sky, search, { prefs = it(prefs) }, {}, {}, {}, updates, { asked++ }) }
        settle()
        updates = UpdateState.Available(Release(42, "1.0.42", "", null)); settle()
        rule.onNodeWithText("Version 1.0.42 is ready", substring = true).assertExists()
        press(KeyEvent.KEYCODE_DPAD_CENTER); repeat(12) { press(KeyEvent.KEYCODE_DPAD_DOWN) }
        rule.onNodeWithText("Install version 1.0.42").assertIsDisplayed(); shoot("update")
        press(KeyEvent.KEYCODE_DPAD_CENTER); assertEquals(1, asked)
        updates = UpdateState.Installing(Release(42, "1.0.42", "", null)); settle(); shoot("installing")
    }

    @Test fun photoAndCount() {
        val base = demoSky()
        val tracks = base.tracks.mapValues { (_, t) -> t.copy(aircraft = t.aircraft.copy(registration = "G-TEST")) }
        sky = base.copy(tracks = tracks, seen = tracks.keys.withIndex().associate { (i, h) -> h to if (i == 0) 14 else i })
        val b = Bitmap.createBitmap(200, 133, Bitmap.Config.ARGB_8888); b.eraseColor(0xFF7FA8C9.toInt())
        val photo = Photo(b.asImageBitmap(), "Photo: A. Photographer, airport-data.com")
        prefs = Prefs(demo = true, mode = Mode.SPOTLIGHT)
        rule.setContent { CompositionLocalProvider(LocalPhotos provides { photo }) { Root(prefs, sky, search, { prefs = it(prefs) }, {}, {}, {}) } }
        settle(6000); settle()
        rule.onNodeWithText("14 times").assertIsDisplayed(); rule.onNodeWithText("Photo: A.", substring = true).assertIsDisplayed(); shoot("photo-spotlight")
        for (m in listOf(Mode.RADAR, Mode.SKY, Mode.MAP, Mode.BOARD)) {
            prefs = prefs.copy(mode = m); settle(2500); settle(2500)
            if (m == Mode.BOARD) rule.onNodeWithText("14").assertIsDisplayed() else rule.onNodeWithText("Seen here 14 times").assertIsDisplayed()
            shoot("photo-" + m.name.lowercase())
        }
    }

    @Test fun spotlightSteps() {
        start(Prefs(demo = true, mode = Mode.SPOTLIGHT))
        rule.onNodeWithText("Nearest to you").assertExists()
        press(KeyEvent.KEYCODE_DPAD_DOWN); rule.onNodeWithText("Number 2 of", substring = true).assertExists()
        press(KeyEvent.KEYCODE_DPAD_UP); rule.onNodeWithText("Nearest to you").assertExists()
    }

    @Test fun rotatesByItself() {
        start(Prefs(demo = true, rotateMinutes = 1)); settle(61_000)
        assertEquals(Mode.MAP, prefs.mode)
    }

    @Test fun setupWithRemote() {
        start(Prefs())
        press(KeyEvent.KEYCODE_DPAD_DOWN)
        rule.onNode(hasSetTextAction()).assertIsFocused().performTextInput("Leeds")
        rule.onNode(hasSetTextAction()).performImeAction(); settle()
        assertEquals("Leeds", searched)
        search = SearchState.Found(listOf(Place("Leeds", "England, United Kingdom", LatLon(53.8, -1.55), 47.0), Place("Leeds", "Alabama, United States", LatLon(33.5, -86.5), 190.0)))
        settle(); shoot("setup")
        rule.onNodeWithText("England, United Kingdom", useUnmergedTree = true).onParent().assertIsFocused()
        press(KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_DPAD_CENTER)
        assertEquals(33.5, picked!!.position.lat, 0.0)
    }

    @Test fun setupMovesPastTheTextField() {
        start(Prefs())
        press(KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_DPAD_CENTER)
        assertTrue(prefs.demo);
        rule.onNodeWithText("Nearest").assertExists()
    }
}
