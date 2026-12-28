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
    private var watched: Watch? = null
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
        rule.setContent { Root(prefs, sky, search, { prefs = it(prefs) }, {}, { searched = it }, { picked = it }, onWatch = { watched = it }) }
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

    /** Holds a button for a second, on a remote that repeats it. */
    private fun hold(code: Int) {
        fun send(action: Int, repeat: Int) = rule.runOnUiThread { rule.activity.window.decorView.dispatchKeyEvent(KeyEvent(0, 0, action, code, repeat)) }
        for (i in 0..9) { send(KeyEvent.ACTION_DOWN, i); settle(100) }
        send(KeyEvent.ACTION_UP, 0); settle()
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
        rule.setContent { MapScreen(Scene(sky, prefs), {}) { asked += it; fakeTile(it) } }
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
        val routes = calls.associateWith { Thread.sleep(300); Routes.find(it, sightings(tracks.values, home.position, 20.0, now).first { s -> s.aircraft.callsign == it }.let { s -> Flying(s.position, s.aircraft.track, s.aircraft.climbFpm, s.aircraft.altitudeFt) }) }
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
        prefs = prefs.copy(zoomIndex = 5, mapStyle = MapStyle.COLOUR); repeat(8) { settle(100); shoot("live-map-zoom"); Thread.sleep(400) }
        prefs = prefs.copy(zoomIndex = 1, mapStyle = MapStyle.DARK, theme = Theme.AMBER); repeat(2) { settle(100); shoot("live-map-amber") }
        prefs = prefs.copy(theme = Theme.COCKPIT)
        for (m in listOf(Mode.RADAR, Mode.SPOTLIGHT, Mode.BOARD)) { prefs = prefs.copy(mode = m); settle(1500); settle(1500); shoot("live-" + m.name.lowercase()) }
    }

    @Test fun strip() { start(Prefs(demo = true)); shoot("strip"); rule.onNodeWithText("opens the menu", substring = true).assertExists(); settle(5500); rule.onNodeWithText("opens the menu", substring = true).assertDoesNotExist() }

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
        press(KeyEvent.KEYCODE_DPAD_UP); assertEquals(2, prefs.rangeIndex) // up and down no longer zoom
        back()
        press(KeyEvent.KEYCODE_DPAD_CENTER); rule.onNodeWithText("Menu").assertExists()
        shoot("menu")
        openPage(Page.MAP); press(KeyEvent.KEYCODE_DPAD_RIGHT); assertEquals(1.5, prefs.mapZoom, 0.0); assertEquals(Mode.MAP, prefs.mode)
        rule.onNodeWithText("Top of the radar").assertDoesNotExist()
        repeat(7) { press(KeyEvent.KEYCODE_DPAD_DOWN) }; press(KeyEvent.KEYCODE_DPAD_RIGHT); assertEquals(0, prefs.facing)
        rule.onNodeWithText("Top of the radar").assertIsDisplayed(); shoot("menu-map")
        rule.runOnUiThread { rule.activity.onBackPressedDispatcher.onBackPressed() }; settle()
        rule.onNodeWithText("Menu").assertExists() // back goes up a page first
        rule.runOnUiThread { rule.activity.onBackPressedDispatcher.onBackPressed() }; settle()
        rule.onNodeWithText("Menu").assertDoesNotExist()
        press(KeyEvent.KEYCODE_DPAD_RIGHT); assertEquals(Mode.SKY, prefs.mode) // keys still reach the display
    }

    private fun openPage(page: Page) {
        repeat(12) { press(KeyEvent.KEYCODE_DPAD_UP) }
        repeat(mainMenu(prefs, {}, go = {}).indexOfFirst { it.page == page }) { press(KeyEvent.KEYCODE_DPAD_DOWN) }
        press(KeyEvent.KEYCODE_DPAD_CENTER)
        rule.onNodeWithText("Back returns to the menu.").assertIsDisplayed()
    }
    private fun back() { rule.runOnUiThread { rule.activity.onBackPressedDispatcher.onBackPressed() }; settle() }

    @Test fun everyMenuPageWorks() {
        val right = KeyEvent.KEYCODE_DPAD_RIGHT; val down = KeyEvent.KEYCODE_DPAD_DOWN; val ok = KeyEvent.KEYCODE_DPAD_CENTER
        start(Prefs(place = Place("London", "", LatLon(51.5, -0.12), 20.0), demo = true))
        press(ok)
        openPage(Page.COLOURS); press(right, down, right); assertEquals(Theme.CONTRAST, prefs.theme); assertTrue(prefs.dimAfterDark); shoot("menu-colours"); back()
        openPage(Page.UNITS); press(right); assertEquals(prefs.with(Units.METRIC), prefs)
        press(down, right); assertEquals("1,000 ft", prefs.measures.altitude(1000)); assertEquals("185 km/h", prefs.measures.speed(100.0))
        rule.onNodeWithText("Your own mix").assertIsDisplayed(); shoot("menu-units"); back()
        openPage(Page.AIRCRAFT); press(right, down, right); assertEquals(Traffic.AIRLINES, prefs.traffic); assertEquals(1000, prefs.minAltitudeFt); shoot("menu-aircraft"); back()
        openPage(Page.ROTATION); press(right, down, down, right); assertEquals(Mode.entries.toSet() - Mode.MAP, prefs.rotateThrough); assertEquals(Mode.SKY, prefs.nextInRotation()); shoot("menu-rotation"); back()
        openPage(Page.GENERAL); press(right, down, down, down, down, down); assertEquals(Clock.H12, prefs.clock); shoot("menu-general")
        press(ok); assertEquals(Theme.CONTRAST, prefs.theme) // asks first
        press(ok); assertEquals(Prefs(place = prefs.place, demo = true).with(Settings.defaultUnits()), prefs)
    }

    @Test fun themes() {
        start(Prefs(demo = true))
        for (t in Theme.entries) for (m in listOf(Mode.RADAR, Mode.SKY)) { prefs = prefs.copy(theme = t, mode = m); settle(5000); settle(1000); shoot("theme-${t.name.lowercase()}-${m.name.lowercase()}") }
        prefs = prefs.copy(theme = Theme.RED, mode = Mode.SPOTLIGHT); settle(5000); shoot("theme-red-spotlight")
    }

    @Test fun mapOptions() {
        start(Prefs(demo = true, mode = Mode.MAP, zoomIndex = 3, labelSize = 2, mapStyle = MapStyle.NONE, trails = false)); settle(5000); shoot("map-zoomed")
        prefs = prefs.copy(zoomIndex = 0, labelSize = 0, labels = LabelStyle.NAME, mapBox = MapBox.NONE); settle(); shoot("map-wide")
        rule.onNodeWithText("Nearest").assertDoesNotExist()
    }

    @Test fun mapBoxMoves() {
        val right = KeyEvent.KEYCODE_DPAD_RIGHT
        start(Prefs(demo = true, mode = Mode.MAP)); sky = sky.copy(seen = sky.tracks.keys.associateWith { 3 })
        press(KeyEvent.KEYCODE_DPAD_CENTER); openPage(Page.MAP); press(KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_DPAD_DOWN, right)
        assertEquals(MapBox.TOP_LEFT, prefs.mapBox); back(); back(); settle(6000)
        for (b in MapBox.entries.filter { it != MapBox.NONE }) {
            prefs = prefs.copy(mapBox = b); settle(); shoot("box-${b.name.lowercase()}")
            val r = rule.onNodeWithText("Nearest").fetchSemanticsNode().boundsInRoot
            assertEquals("$b", b.right, r.left > 960); assertEquals("$b", b.top, r.top < 540)
            val clock = rule.onNodeWithText("Demo traffic, not real flights").fetchSemanticsNode().boundsInRoot
            assertFalse("$b covers the status", r.overlaps(clock) || (b == MapBox.TOP_RIGHT && r.top < clock.bottom))
        }
    }

    private val up = KeyEvent.KEYCODE_DPAD_UP; private val down = KeyEvent.KEYCODE_DPAD_DOWN; private val ok = KeyEvent.KEYCODE_DPAD_CENTER
    private fun listed() = Scene(sky, prefs).near(SystemClock.elapsedRealtime()).map { it.aircraft }

    @Test fun selectsAndFollows() {
        start(Prefs(demo = true)); val list = listed()
        press(down); assertEquals(Watch(list[0].hex, false), watched)
        press(down, down); assertEquals(list[2].hex, watched!!.hex); rule.onNodeWithText("Selected, 3 of ${list.size}").assertIsDisplayed(); shoot("select-radar")
        press(up, up, up); assertEquals(list.last().hex, watched!!.hex); shoot("select-radar-last") // goes round
        press(KeyEvent.KEYCODE_DPAD_LEFT); assertEquals(Mode.BOARD, prefs.mode); assertEquals(list.last().hex, watched!!.hex); settle(1500); shoot("select-board")
        press(ok); settle(); assertEquals(Mode.MAP, prefs.mode); assertEquals(Watch(list.last().hex, true), watched)
        rule.onNodeWithText("Following, ${list.size} of ${list.size}").assertIsDisplayed(); shoot("follow")
        press(down); assertEquals(Watch(list[0].hex, true), watched); shoot("follow-next")
        press(ok); assertEquals(Watch(list[0].hex, true), watched); rule.onNodeWithText("Whole flight", substring = true).assertExists()
        back(); back(); settle(); assertNull(watched); assertEquals(Mode.BOARD, prefs.mode); assertFalse(rule.activity.isFinishing)
    }

    @Test fun backReturnsToWhereFollowingStarted() {
        start(Prefs(demo = true, mode = Mode.SKY)); press(down); shoot("select-sky"); press(ok); assertEquals(Mode.MAP, prefs.mode)
        back(); assertEquals(Mode.SKY, prefs.mode); assertNull(watched)
    }

    @Test fun leavingTakesTwoPresses() {
        start(Prefs(demo = true)); press(down); back(); assertNull(watched)
        back(); rule.onNodeWithText("Press Back again to leave Overhead").assertIsDisplayed(); shoot("leaving"); assertFalse(rule.activity.isFinishing)
        settle(4000); back(); assertFalse(rule.activity.isFinishing) // too late, so it asks again
        press(down); back(); back(); assertFalse(rule.activity.isFinishing) // any other button starts over
        back(); assertTrue(rule.activity.isFinishing)
    }

    @Test fun menuButtonWorksWithAnAircraftSelected() {
        start(Prefs(demo = true)); press(down, KeyEvent.KEYCODE_MENU); rule.onNodeWithText("Menu").assertIsDisplayed()
        back(); rule.onNodeWithText("Menu").assertDoesNotExist(); assertNotNull(watched)
        back(); assertNull(watched); press(KeyEvent.KEYCODE_MENU); rule.onNodeWithText("Menu").assertIsDisplayed()
        press(KeyEvent.KEYCODE_MENU); rule.onNodeWithText("Menu").assertDoesNotExist()
    }

    @Test fun lostAircraftIsLetGo() {
        start(Prefs(demo = true)); val a = listed()[0]; press(down)
        sky = sky.copy(tracks = sky.tracks - a.hex); settle(1500); settle()
        rule.onNodeWithText("${a.label} is no longer here").assertIsDisplayed(); assertNull(watched)
    }

    /** A flight from New York to London that nobody heard for hours in the middle. */
    private fun ocean(quietMinutes: Long = 0): Pair<SkyState, String> {
        val s = demoSky(); val hex = listed0(s)
        val jfk = Demo.routes["BAW178"]!!.from.position; val a = s.tracks[hex]!!.aircraft
        val total = Geo.distance(jfk, a.position); val wall = System.currentTimeMillis() - 5_000
        var from = jfk; val fixes = ArrayList<Fix>()
        for (i in 0..200) {
            if (i > 0) from = Geo.move(from, Geo.bearing(from, a.position), total / 200)
            if (i in 60..150) continue
            fixes += Fix(from, minOf(i * 3_500, 37_000, 11_500 + (200 - i) * 1_800), wall - (200 - i) * 120_000L, gap = i == 151)
        }
        val quiet = s.tracks.mapValues { (h, t) -> if (h == hex && quietMinutes > 0) Track.merge(mapOf(h to t.copy(aircraft = a.copy(altitudeFt = 37_000, positionAt = a.positionAt - quietMinutes * 60_000))), emptyList(), a.positionAt, h)[h]!! else t }
        return s.copy(tracks = quiet, history = History(hex, History.thin(fixes), false)) to hex
    }
    private fun listed0(s: SkyState) = s.tracks.values.first { it.aircraft.callsign == "BAW178" }.aircraft.hex

    @Test fun showsTheFlightSoFar() {
        val (s, hex) = ocean()
        start(Prefs(demo = true), s); press(down); assertEquals(hex, watched!!.hex)
        rule.onNodeWithText("Altitude, last 6 h 40 min", substring = true).assertIsDisplayed(); shoot("flight-radar")
        for (m in listOf(Mode.SKY, Mode.SPOTLIGHT)) { prefs = prefs.copy(mode = m); settle(1500); settle(3500); rule.onNodeWithText("Altitude, last", substring = true).assertIsDisplayed(); shoot("flight-${m.name.lowercase()}") }
        press(ok); settle(); shoot("flight-map"); press(ok); settle(); rule.onNodeWithText("Whole flight, 1 of", substring = true).assertIsDisplayed(); shoot("flight-whole")
        for (b in listOf(MapBox.TOP_RIGHT, MapBox.NONE)) { prefs = prefs.copy(mapBox = b); settle(); shoot("flight-whole-${b.name.lowercase()}") }
        prefs = prefs.copy(mapBox = MapBox.BOTTOM_LEFT); settle()
        press(ok); assertEquals(Watch(hex, true), watched); rule.onNodeWithText("Following, 1 of", substring = true).assertIsDisplayed() // and close again
        press(ok); rule.onNodeWithText("Whole flight, 1 of", substring = true).assertIsDisplayed()
        back(); rule.onNodeWithText("Following, 1 of", substring = true).assertIsDisplayed(); assertEquals(Watch(hex, true), watched) // Back goes one step
        hold(ok); assertNull(watched); assertEquals(Mode.SPOTLIGHT, prefs.mode) // letting go, without Back
        rule.onNodeWithText("Menu").assertDoesNotExist(); press(ok); rule.onNodeWithText("Menu").assertIsDisplayed()
    }

    @Test fun keepsFollowingWithoutASignal() {
        start(Prefs(demo = true)); press(down, ok); assertTrue(watched!!.follow)
        val (s, hex) = ocean(quietMinutes = 95); sky = s; settle(); settle()
        rule.onNodeWithText("Lost the signal from BAW178. Still listening for it.").assertIsDisplayed()
        rule.onNodeWithText("No signal for 1 h 35 min. Estimated position.").assertIsDisplayed(); shoot("quiet-map")
        assertEquals(Watch(hex, true), watched)
        sky = ocean().first; settle(); settle(); rule.onNodeWithText("BAW178 is back").assertIsDisplayed(); assertEquals(Watch(hex, true), watched)
    }

    @Test fun findsAFlight() {
        var find by mutableStateOf<FindState>(FindState.Idle); var asked = ""; var found: Aircraft? = null; var chosen: Pick? = null; var picks by mutableStateOf(emptyList<Pick>())
        prefs = Prefs(demo = true); sky = demoSky()
        rule.setContent { Root(prefs, sky, search, { prefs = it(prefs) }, {}, {}, {}, onWatch = { watched = it }, find = find, onFind = { asked = it }, picks = picks, onChoose = { chosen = it }, onFound = { found = it; sky = sky.copy(tracks = sky.tracks + (it.hex to Track(it, listOf(it.position)))) }) }
        settle(); press(KeyEvent.KEYCODE_MENU); shoot("menu")
        repeat(mainMenu(prefs, {}, go = {}).indexOfFirst { it.name == "Find a flight" }) { press(down) }; press(ok)
        rule.onNode(hasSetTextAction()).assertIsFocused().performTextInput("ba178"); press(down, ok); assertEquals("ba178", asked)
        val a = Demo.aircraft(LatLon(35.0, -150.0), 0)[0].copy(hex = "777777", callsign = "BAW9", registration = "G-VIIH", positionAt = SystemClock.elapsedRealtime())
        find = FindState.Busy; settle()
        find = FindState.Found(List(40) { a.copy(hex = if (it == 0) a.hex else "$it", callsign = "BAW${9 + it}") }, (1..39).associate { "$it" to "New York (JFK) to London (LHR)" }, 63); settle(); shoot("find")
        repeat(20) { press(down) }; rule.onNodeWithText("BAW29", substring = true).assertIsDisplayed(); shoot("find-scrolled"); repeat(20) { press(up) }
        press(ok); assertEquals("BAW9", chosen!!.label); assertNull(found)
        find = FindState.Locating("BAW9"); settle(); rule.onNodeWithText("Looking for where BAW9", substring = true).assertIsDisplayed()
        find = FindState.Open(a); settle(); settle(); find = FindState.Idle; settle()
        assertEquals(a, found); assertEquals(Mode.MAP, prefs.mode); assertEquals(Watch("777777", true), watched); shoot("find-followed")
        rule.onNodeWithText("Below the horizon", substring = true).assertIsDisplayed()
        press(up); assertEquals(true, watched!!.follow) // the buttons work again
        back(); press(KeyEvent.KEYCODE_MENU); repeat(2) { press(down) }; press(ok); find = FindState.Message("Not found"); settle(); shoot("find-none"); back(); rule.onNodeWithText("Find a flight").assertDoesNotExist()
    }

    private fun someLog(): Logbook {
        val log = SeenLog(androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().targetContext, null)
        val types = "A320 B738 A20N A320 A388 C172 B77W A321 B744 E190 EC35 A359 A332 A333 A319 B789 B788 B763 E195 AT76 DH8D B752 PC12 BE20 A343 A139 GLF6 SR22 B748 C130".split(' ')
        val zone = java.util.TimeZone.getDefault(); val end = 1_800_000_000_000L; val r = java.util.Random(4)
        for (h in 24 * 12 downTo 0) {
            val at = end - h * 3_600_000L; val local = ((at + zone.getOffset(at)) / 3_600_000 % 24).toInt()
            repeat(if (local < 6) r.nextInt(2) else 2 + r.nextInt(if (local in 7..9 || local in 17..19) 7 else 4)) {
                val n = (r.nextDouble() * r.nextDouble() * 90).toInt()
                log.record(listOf(SeenLog.Heard("4%05x".format(n), "BAW${100 + r.nextInt(800)}", true, "G-%c%c%c%c".format('A' + n % 26, 'E' + n % 7, 'K' + n % 11, 'A' + n / 26), types[if (n % 3 == 0) n / 3 else n % 4], SeenLog.Pass(4_000.0 + n * 50, n * 4.0, 9_000 + n * 100, 300.0, 250.0, LatLon(51.5, -0.2)))), emptyList(), at + it)
            }
        }
        logged = log
        return log.logbook(end)
    }
    private lateinit var logged: SeenLog

    @Test fun logbook() {
        prefs = Prefs(demo = true); sky = demoSky(); var book by mutableStateOf<Logbook?>(null); var opened = 0; var sight by mutableStateOf<SightState?>(null); val looked = ArrayList<String>()
        rule.setContent { Root(prefs, sky, search, { prefs = it(prefs) }, {}, {}, {}, logbook = book, onLogbook = { opened++ }, sight = sight, onSight = { looked += it; sight = SightState(logged.lastSight(it)!!, Demo.routes.values.first(), false) }) }
        settle(); press(KeyEvent.KEYCODE_MENU); shoot("menu")
        val steps = mainMenu(prefs, {}, go = {}).indexOfFirst { it.name == "Logbook" }
        repeat(steps) { press(KeyEvent.KEYCODE_DPAD_DOWN) }; press(KeyEvent.KEYCODE_DPAD_CENTER); assertEquals(1, opened)
        book = SeenLog(rule.activity, null).logbook(); settle(); rule.onNodeWithText("Demo traffic is not written down", substring = true).assertIsDisplayed()
        book = someLog(); settle(); rule.onNodeWithText("Most frequent visitors").assertIsDisplayed(); shoot("logbook"); rule.onNodeWithText("Most frequent airlines").assertIsDisplayed(); rule.onNodeWithText("British Airways").assertIsDisplayed(); rule.onNodeWithText("Most common", substring = true).assertDoesNotExist()
        press(KeyEvent.KEYCODE_DPAD_RIGHT); rule.onNodeWithText("Rarest").assertIsDisplayed(); shoot("logbook-types")
        val b = book!!; assertEquals(20, b.commonest.size); assertEquals(20, b.rarest.size)
        repeat(25) { press(down) }; rule.onNodeWithText("choose, 20 of 20", substring = true).assertIsDisplayed(); shoot("logbook-types-end")
        press(ok); assertEquals(listOf(b.commonest[19].type), looked); rule.onNodeWithText("Closest to you").assertIsDisplayed(); settle(3000); shoot("logbook-sight")
        press(up); assertEquals(b.commonest[18].type, looked.last()); back(); rule.onNodeWithText("Closest to you").assertDoesNotExist(); rule.onNodeWithText("choose, 19 of 20", substring = true).assertIsDisplayed()
        press(KeyEvent.KEYCODE_DPAD_RIGHT); rule.onNodeWithText("choose, 1 of 20", substring = true).assertIsDisplayed(); press(ok); assertEquals(b.rarest[0].type, looked.last()); press(ok)
        press(KeyEvent.KEYCODE_DPAD_RIGHT); rule.onNodeWithText("Latest flights").assertIsDisplayed(); shoot("logbook-latest")
        press(KeyEvent.KEYCODE_DPAD_DOWN); rule.onNodeWithText("scroll, 13 to 25 of 200", substring = true).assertIsDisplayed()
        repeat(30) { press(KeyEvent.KEYCODE_DPAD_DOWN) }; rule.onNodeWithText("188 to 200 of 200", substring = true).assertIsDisplayed()
        assertEquals(Mode.RADAR, prefs.mode) // the displays behind it stay put
        press(KeyEvent.KEYCODE_DPAD_CENTER); rule.onNodeWithText("Latest flights").assertDoesNotExist()
        press(KeyEvent.KEYCODE_DPAD_RIGHT); assertEquals(Mode.MAP, prefs.mode)
    }

    @Test fun saysWhenTheTvHasNoScreensaverSettings() {
        start(Prefs(demo = true)); press(KeyEvent.KEYCODE_MENU)
        repeat(mainMenu(prefs, {}, go = {}).indexOfFirst { it.page == Page.GENERAL }) { press(KeyEvent.KEYCODE_DPAD_DOWN) }; press(KeyEvent.KEYCODE_DPAD_CENTER)
        val at = (pageItems(Page.GENERAL, prefs) {} + generalItems(prefs, {}, {}, false) {}).indexOfFirst { it.name.startsWith("Use Overhead") }
        repeat(at) { press(KeyEvent.KEYCODE_DPAD_DOWN) }; press(KeyEvent.KEYCODE_DPAD_CENTER)
        rule.onNodeWithText("This TV hides its screensaver settings", substring = true).assertIsDisplayed()
    }

    @Test fun earlierChoicesAndResultsStay() {
        val now = SystemClock.elapsedRealtime()
        val a = Demo.aircraft(LatLon(35.0, -150.0), 0)[0].copy(positionAt = now)
        val kept = FindState.Found(List(5) { a.copy(hex = "$it", callsign = "RYR${10 + it}") }, (0..4).associate { "$it" to "Dublin (DUB) to London (STN)" }, 30, "ryanair dublin", at = now - 12 * 60_000)
        val picks = List(8) { Pick("a$it", "BAW$it", "BAW$it", "New York (JFK) to London (LHR)") }
        var find by mutableStateOf<FindState>(kept); var chosen: Pick? = null; var asked: String? = null
        prefs = Prefs(demo = true); sky = demoSky()
        rule.setContent { Root(prefs, sky, search, { prefs = it(prefs) }, {}, {}, {}, find = find, onFind = { asked = it }, picks = picks, onChoose = { chosen = it }) }
        settle(); press(KeyEvent.KEYCODE_MENU); repeat(2) { press(KeyEvent.KEYCODE_DPAD_DOWN) }; press(KeyEvent.KEYCODE_DPAD_CENTER)
        rule.onNodeWithText("“ryanair dublin”: 30 found, the nearest 5, 12 min ago").assertIsDisplayed(); shoot("find-kept")
        rule.onNode(hasSetTextAction()).assertIsFocused() // ready for a new search
        press(KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_DPAD_CENTER); assertTrue("$chosen", chosen!!.label.startsWith("RYR"))
        press(KeyEvent.KEYCODE_DPAD_LEFT); repeat(12) { press(KeyEvent.KEYCODE_DPAD_UP) }; repeat(6) { press(KeyEvent.KEYCODE_DPAD_DOWN) }
        rule.onNodeWithText("BAW3").assertIsDisplayed(); shoot("find-kept-scrolled"); press(KeyEvent.KEYCODE_DPAD_CENTER); assertEquals(picks[3], chosen)
        find = FindState.Message("BAW3 is on the ground now.", kept); settle(); rule.onNodeWithText("BAW3 is on the ground now.").assertIsDisplayed(); rule.onNodeWithText("RYR10", substring = true).assertExists()
        asked = null; back(); assertEquals("", asked) // stops looking
    }

    @Test fun boxSizes() {
        start(Prefs(demo = true, mode = Mode.MAP)); settle(5000)
        val widths = BoxSize.entries.map { z ->
            prefs = prefs.copy(boxSize = z); settle(); shoot("boxsize-${z.name.lowercase()}")
            rule.onNodeWithText("Nearest").fetchSemanticsNode().size.height
        }
        assertEquals(widths.sorted().distinct(), widths); assertEquals(BoxSize.MEDIUM, Prefs().boxSize)
        prefs = prefs.copy(zoomIndex = 6); press(up, up); shoot("select-offscreen")
    }

    @Test fun drawings() {
        val context = org.robolectric.RuntimeEnvironment.getApplication()
        val types = Drawings.types(context)
        assertEquals(96, types.size)
        for (t in types) {
            val d = Drawings.of(context, t)!!
            assertTrue("$t ${d.bounds}", d.bounds.width in 8f..75f && d.bounds.height in 20f..75f)
            assertNotNull("no name for $t", Types.name(t))
        }
        for ((t, like) in Drawings.stands) assertTrue("$t to $like", like in types && t !in types)
        assertEquals("B738", Drawings.of(context, "B739")!!.type); assertNull(Drawings.of(context, "ZZZZ")); assertNull(Drawings.of(context, null))
    }

    @Test fun drawingStandsInForAPhoto() {
        fun type(t: String): SkyState { val s = demoSky(); return s.copy(tracks = s.tracks.mapValues { (_, k) -> k.copy(aircraft = k.aircraft.copy(type = t, registration = "G-TEST")) }) }
        var photo by mutableStateOf<Photo?>(null)
        prefs = Prefs(demo = true, mode = Mode.SPOTLIGHT); sky = type("A320")
        rule.setContent { CompositionLocalProvider(LocalPhotos provides { photo }) { Root(prefs, sky, search, { prefs = it(prefs) }, {}, {}, {}) } }
        settle(6000); settle(); rule.onNodeWithText("Drawing: Airbus A320").assertIsDisplayed(); shoot("drawing-a320")
        sky = type("CRJ9"); settle(); rule.onNodeWithText("Drawing: similar to Fokker 100").assertIsDisplayed()
        sky = type("ZZZZ"); settle(); rule.onNodeWithText("Drawing: general shape only").assertIsDisplayed(); shoot("drawing-general")
        sky = type("EC35"); prefs = prefs.copy(mode = Mode.SKY, theme = Theme.AMBER); settle(2500); settle(); rule.onNodeWithText("Drawing: similar to Airbus H145").assertIsDisplayed(); shoot("drawing-sky")
        sky = type("C172"); prefs = prefs.copy(mode = Mode.RADAR, theme = Theme.COCKPIT); settle(2500); settle(); rule.onNodeWithText("Drawing: Cessna 172").assertIsDisplayed(); shoot("drawing-radar")
        prefs = prefs.copy(pictures = Pictures.PHOTOS); settle(); rule.onNodeWithText("Drawing", substring = true).assertDoesNotExist()
    }

    @Test fun filtersAircraft() {
        fun shown(p: Prefs) = Scene(demoSky(), p).all(SystemClock.elapsedRealtime()).map { it.aircraft.label }.toSet()
        val all = shown(Prefs(demo = true)); val airlines = shown(Prefs(demo = true, traffic = Traffic.AIRLINES)); val other = shown(Prefs(demo = true, traffic = Traffic.OTHER))
        assertTrue("BAW178" in airlines && "GHEMS" !in airlines); assertTrue("GHEMS" in other)
        assertEquals(all, airlines + other); assertTrue(airlines.intersect(other).isEmpty())
        assertTrue("GBOXT" !in shown(Prefs(demo = true, minAltitudeFt = 5_000)))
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

    @Test fun wholeFlightShowsEveryone() {
        val (s, _) = ocean(); val areas = ArrayList<Area?>(); val now = SystemClock.elapsedRealtime(); val r = java.util.Random(3)
        fun crowd(n: Int) = List(n) { Demo.aircraft(LatLon(20 + r.nextDouble() * 45, -90 + r.nextDouble() * 110), 0)[0].copy(hex = "c$it", altitudeFt = r.nextInt(40_000), track = r.nextDouble() * 360, positionAt = now) }
        assertFalse(Prefs().others); prefs = Prefs(demo = true, mode = Mode.MAP, others = true); sky = s.copy(crowd = crowd(300))
        rule.setContent { Root(prefs, sky, search, { prefs = it(prefs) }, {}, {}, {}, onArea = { areas += it }) }
        settle(); press(down, ok); assertTrue(areas.all { it == null }); press(ok); settle(3500); shoot("whole-crowd")
        val a = areas.last()!!; assertTrue("$a", a.south < 40.6 && a.north > 51.5 && a.west < -73.7 && a.east > 0)
        sky = s.copy(crowd = crowd(4000)); settle(3500); shoot("whole-crowd-many")
        prefs = prefs.copy(others = false); settle(); assertNull(areas.last()); shoot("whole-crowd-off")
        prefs = prefs.copy(others = true); settle(); assertNotNull(areas.last()); press(ok); settle(); assertNull(areas.last())
    }
}
