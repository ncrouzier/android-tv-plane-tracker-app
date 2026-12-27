package tv.overhead

import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import tv.overhead.data.*

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [23, 34], application = android.app.Application::class)
class SeenTest {
    private val hex = "407959"
    private val log = SeenLog(RuntimeEnvironment.getApplication())
    private var now = 1_800_000_000_000L
    private var count = 0

    /** Waits, then hears the aircraft. */
    private fun air(minutes: Int, callsign: String?, inRange: Boolean = true, log: SeenLog = this.log): Int {
        now += minutes * 60_000L
        count = log.record(listOf(SeenLog.Heard(hex, callsign, inRange)), emptyList(), now)[hex] ?: 0
        return count
    }
    private fun ground(minutes: Int) { now += minutes * 60_000L; log.record(emptyList(), listOf(hex), now) }

    @Test fun lostSignalIsTheSameFlight() {
        assertEquals(1, air(0, "BAW1")); assertEquals(1, air(1, "BAW1"))
        assertEquals(1, air(15, "BAW1")); assertEquals(1, air(19, null)); assertEquals(1, air(90, "BAW1"))
    }
    @Test fun turnaroundUnderANewCallsignIsAnotherFlight() {
        assertEquals(1, air(0, "BAW1")); assertEquals(2, air(50, "BAW2")); assertEquals(2, air(1, "BAW2"))
    }
    @Test fun callsignChangedInTheAirIsTheSameFlight() { air(0, "BAW1"); assertEquals(1, air(1, "BAW9")) }
    @Test fun callsignArrivingLateIsStillANewFlight() {
        air(0, "BAW1"); assertEquals(1, air(60, null)); assertEquals(1, air(1, null)); assertEquals(2, air(1, "BAW2"))
    }
    @Test fun callsignArrivingLateAfterAGapIsTheSameFlight() { air(0, "BAW1"); air(60, null); assertEquals(1, air(1, "BAW1")) }
    @Test fun sameCallsignNextDayIsAnotherFlight() { air(0, "BAW1"); assertEquals(2, air(24 * 60, "BAW1")) }
    @Test fun landingEndsAFlightButTouchAndGoDoesNot() {
        air(0, "GABCD"); ground(1); assertEquals(1, air(1, "GABCD"))
        ground(1); ground(30); assertEquals(2, air(1, "GABCD"))
    }
    @Test fun countsOnlyWithinRangeAndOncePerFlight() {
        assertEquals(0, air(0, "BAW1", false)); assertEquals(1, air(1, "BAW1")); assertEquals(1, air(5, "BAW1", false)); assertEquals(1, air(5, "BAW1"))
    }
    @Test fun survivesARestart() {
        air(0, "BAW1"); air(60, "BAW2")
        val again = SeenLog(RuntimeEnvironment.getApplication())
        assertEquals(2, air(5, "BAW2", log = again)); assertEquals(3, air(60, "BAW3", log = again))
    }
    private fun hear(h: String, callsign: String?, reg: String? = null, type: String? = null, inRange: Boolean = true) = log.record(listOf(SeenLog.Heard(h, callsign, inRange, reg, type)), emptyList(), now)

    @Test fun logbookAddsUp() {
        val utc = java.util.TimeZone.getTimeZone("UTC"); val hour = 3_600_000L
        now = 1_800_000_000_000L / (24 * hour) * (24 * hour) + 9 * hour + 1 // just after nine
        hear("000001", null); now += 8_000; hear("000001", "BAW1", "G-AAAA", "A320") // callsign and type come late
        hear("000002", "BAW2", "G-BBBB", "A388"); hear("000003", "FAR1", "G-CCCC", "C172", inRange = false)
        now += 24 * hour; hear("000001", "BAW1")
        now += 6 * hour; hear("000001", "BAW7"); hear("000004", "EZY4", "G-DDDD", "A320")
        val b = log.logbook(now, utc)
        assertEquals(listOf(5, 3, 2, 3), listOf(b.flights, b.aircraft, b.types, b.today)); assertEquals(3, b.busiest!!.second)
        assertEquals(now / (24 * hour), b.busiest!!.first / (24 * hour))
        assertEquals(3, b.hours[9]); assertEquals(2, b.hours[15]); assertEquals(5, b.hours.sum())
        assertEquals(listOf("G-AAAA" to 3), b.visitors.map { it.name to it.count })
        assertEquals(listOf("A388" to 1, "A320" to 4), b.rarest.map { it.type to it.count }); assertEquals(b.rarest.reversed().map { it.type }, b.commonest.map { it.type })
        assertEquals(listOf("EZY4", "BAW7", "BAW1", "BAW2", "BAW1"), b.latest.map { it.name })
        // West of Greenwich the same moment is another hour, and here the day before.
        assertEquals(3, log.logbook(now, java.util.TimeZone.getTimeZone("GMT-10:00")).hours[23])
        // Another run reads the same, and forgets single flights after a year but not the counts.
        val again = SeenLog(RuntimeEnvironment.getApplication())
        assertEquals(5, again.logbook(now, utc).latest.size)
        SeenLog(RuntimeEnvironment.getApplication()).logbook(now + 400 * 24 * hour, utc).let { assertEquals(0, it.latest.size); assertEquals(5, it.flights); assertEquals("G-AAAA", it.visitors[0].name) }
    }

    @Test fun countsFromTheOldVersionAreKept() {
        val app = RuntimeEnvironment.getApplication()
        app.openOrCreateDatabase("old.db", 0, null).use {
            it.execSQL("CREATE TABLE seen (hex TEXT PRIMARY KEY, count INTEGER, lastAt INTEGER, callsign TEXT, landed INTEGER, counted INTEGER) WITHOUT ROWID")
            it.execSQL("INSERT INTO seen VALUES ('407959', 14, ${now - 60_000}, 'BAW1', 0, 1)"); it.version = 1
        }
        val old = SeenLog(app, "old.db")
        assertEquals(14, old.logbook(now).flights); assertEquals("BAW1", old.logbook(now).visitors[0].name)
        assertEquals(14, air(0, "BAW1", log = old)); assertEquals(15, air(24 * 60, "BAW1", log = old)); assertEquals(1, old.logbook(now).latest.size)
    }

    @Test fun ignoresMadeUpAddresses() = assertTrue(log.record(listOf(SeenLog.Heard("~2a4f11", "X", true)), emptyList(), now).isEmpty())

    private fun plane(hex: String, reg: String?, type: String) = Feeds.parse(
        """{"ac":[{"hex":"$hex","t":"$type","lat":51.5,"lon":-0.1,"alt_baro":9000,"seen_pos":1${if (reg == null) "" else ""","r":"$reg""""}}]}""", 0).single()

    /** A stand-in for the site. [filed] maps an address to its registration and model there. */
    private fun find(a: tv.overhead.model.Aircraft, filed: Map<String, Pair<String, String>> = emptyMap(), regs: Set<String> = emptySet()) = Photos.find(a) { url ->
        val key = url.substringAfterLast('=')
        when {
            "ac_info" in url -> filed[key]?.let { """{"reg":"${it.first}","model":"${it.second}","status":200}""" }
            key in filed || key in regs -> """{"status":200,"count":1,"data":[{"image":"https://i/$key.jpg","link":"https://l","photographer":"Ann"}]}"""
            else -> null
        } ?: throw HttpException(404)
    }

    @Test fun findsPhotosByAddressThenRegistration() {
        val filed = mapOf("407959" to ("G-UZLK" to "2020 Airbus A320-251N"))
        assertEquals(Photos.Found("https://i/407959.jpg", "Photo: Ann, airport-data.com"), find(plane("407959", "G-UZLK", "A20N"), filed))
        assertEquals("https://i/G-TTNW.jpg", find(plane("4080e0", "G-TTNW", "A20N"), regs = setOf("G-TTNW"))!!.url)
        assertNull(find(plane("4080e0", "G-TTNW", "A20N"))); assertNull(find(plane("407959", null, "A20N"), filed))
    }

    @Test fun refusesPhotosOfAnotherAircraft() {
        assertNull(find(plane("a8f5ba", "N677AA", "C172"), mapOf("A8F5BA" to ("N677AA" to "1985 Boeing 737-3A4")), setOf("N677AA")))
        assertNull(find(plane("407959", "G-UZLK", "A20N"), mapOf("407959" to ("G-OLDY" to "Airbus A320")), setOf("G-UZLK")))
        assertNull(find(plane("000001", "G-ABCD", "C172"), mapOf("000001" to ("F-JUZM" to "Aveko VL-3"))))
        assertTrue(Photos.otherType("Boeing 787-8", "2001 Boeing 737-800"))
        for ((ours, theirs) in listOf("Airbus A321neo" to "2019 Airbus A321-251NX", "Airbus A220-300" to "Bombardier CSeries CS300", "Learjet 35" to "1977 Learjet 35A",
            "Embraer 175" to "2015 Embraer 175LR (ERJ-170-200LR)", "Boeing 717" to "McDonnell Douglas 717-200")) assertFalse("$ours / $theirs", Photos.otherType(ours, theirs))
    }

    @Test fun aRefusalIsNotTakenAsNoPhoto() {
        val a = Feeds.parse("""{"ac":[{"hex":"407959","r":"G-UZLK","lat":51.5,"lon":-0.1,"alt_baro":9000,"seen_pos":1}]}""", 0).single()
        assertThrows(HttpException::class.java) { Photos.find(a) { throw HttpException(403) } }
    }

    private fun pass(km: Double) = SeenLog.Pass(km * 1000, 90.0, 10_000, 300.0, 180.0, tv.overhead.model.LatLon(51.0, 0.0))
    private fun fly(hex: String, call: String, km: Double, minutes: Long, inRange: Boolean = true, l: SeenLog = log) { now += minutes * 60_000; l.record(listOf(SeenLog.Heard(hex, call, inRange, "G-$hex", "A388", pass(km))), emptyList(), now) }

    @Test fun remembersTheClosestPassOfTheLastFlight() {
        assertNull(log.lastSight("A388", now))
        fly("000001", "UAE1", 30.0, 0); val began = now
        for (km in listOf(12.0, 4.0, 9.0)) fly("000001", "UAE1", km, 1)
        fly("000001", "UAE1", 1.0, 1, inRange = false)
        log.lastSight("A388", now)!!.let { assertEquals(4_000.0, it.pass!!.distance, 0.1); assertEquals(began, it.at); assertEquals("UAE1", it.callsign); assertEquals(1, it.count) }
        // After a restart the same flight can still come closer.
        val again = SeenLog(RuntimeEnvironment.getApplication()); fly("000001", "UAE1", 3.0, 1, l = again); fly("000001", "UAE1", 8.0, 1, l = again)
        assertEquals(3_000.0, again.lastSight("A388", now)!!.pass!!.distance, 0.1)
        fly("000002", "BAW5", 20.0, 60, l = again)
        again.lastSight("A388", now)!!.let { assertEquals("000002", it.hex); assertEquals("G-000002", it.registration); assertEquals(2, it.count); assertEquals(2, it.planes); assertEquals(20_000.0, it.pass!!.distance, 0.1) }
        val b = again.logbook(now); assertEquals(listOf("BAW" to "British Airways", "UAE" to "Emirates"), b.airlines.map { it.code to it.name })
    }

    @Test fun takesOverALogbookFromTheLastVersion() {
        val app = RuntimeEnvironment.getApplication()
        app.openOrCreateDatabase("two.db", 0, null).use {
            it.execSQL("CREATE TABLE seen (hex TEXT PRIMARY KEY, count INTEGER, lastAt INTEGER, callsign TEXT, landed INTEGER, counted INTEGER, registration TEXT, type TEXT) WITHOUT ROWID")
            it.execSQL("CREATE TABLE flights (id INTEGER PRIMARY KEY, at INTEGER, hex TEXT, callsign TEXT)"); it.execSQL("CREATE INDEX flightsAt ON flights (at)")
            it.execSQL("INSERT INTO seen VALUES ('407959', 3, ${now - 60_000}, 'BAW1', 0, 1, 'G-XLEA', 'A388')"); it.execSQL("INSERT INTO flights VALUES (1, ${now - 90_000}, '407959', 'BAW1')"); it.version = 2
        }
        val old = SeenLog(app, "two.db"); old.lastSight("A388", now)!!.let { assertEquals("BAW1", it.callsign); assertNull(it.pass); assertEquals(3, it.seen) }
        old.record(listOf(SeenLog.Heard("407959", "BAW1", true, "G-XLEA", "A388", pass(5.0))), emptyList(), now)
        assertEquals(5_000.0, old.lastSight("A388", now)!!.pass!!.distance, 0.1); assertEquals(1, old.logbook(now).latest.size)
    }
}
