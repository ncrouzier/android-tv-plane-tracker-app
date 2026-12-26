package tv.overhead

import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import tv.overhead.data.*
import tv.overhead.model.*

/** Traces, routes and finding flights, on made-up answers in the services' formats. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class FlightTest {
    private fun point(t: Int, lat: Double, lon: Double, alt: Any, flags: Int = 0) = "[$t,$lat,$lon,$alt,400,90,$flags,0,null,\"adsb_icao\",null,null,null,null]"
    private fun trace(vararg p: String) = """{"icao":"4005c0","timestamp":1730000000.5,"trace":[${p.joinToString(",")}]}"""

    @Test fun keepsOnlyTheFlightItIsOn() {
        val g = "\"ground\""
        val f = Traces.parse(trace(point(0, 40.0, -3.0, 30000), point(600, 51.0, -0.5, g), point(5000, 51.0, -0.5, g), point(5060, 51.05, -0.4, 2000), point(5400, 51.5, 0.5, "null"), point(9000, 52.0, 9.0, 36000, 1)))
        assertEquals(0, f.first().altitudeFt); assertEquals(1730005000500L, f.first().at)
        assertEquals(51.0, f.first().position.lat, 0.0); assertEquals(36000, f.last().altitudeFt)
        assertTrue(f.last().gap); assertNull(f.first { it.at == 1730005400500L }.altitudeFt)
        // A new leg without having been heard on the ground.
        assertEquals(2, Traces.parse(trace(point(0, 1.0, 1.0, 30000), point(60, 2.0, 1.0, 30000), point(90, 3.0, 1.0, 5000, 2), point(120, 3.1, 1.0, 6000))).size)
        // Landed: the flight that has just ended is still worth showing.
        assertEquals(listOf(3000, 0), Traces.parse(trace(point(0, 1.0, 1.0, 3000), point(60, 1.01, 1.0, g), point(90, 1.01, 1.0, g))).map { it.altitudeFt })
        assertTrue(Traces.parse(trace()).isEmpty())
    }

    @Test fun compressedAnswersAreRead() {
        val z = java.io.ByteArrayOutputStream().also { o -> java.util.zip.GZIPOutputStream(o).use { it.write("hello".toByteArray()) } }.toByteArray()
        assertEquals("hello", String(Http.unzip(z))); assertEquals("hello", String(Http.unzip("hello".toByteArray())))
    }

    @Test fun thinningKeepsTheShape() {
        val start = LatLon(51.0, 0.0)
        // An hour at one point a second: climb, cruise, turn, descend.
        val all = (0..3600).map { t ->
            val p = if (t < 1800) Geo.move(start, 90.0, t * 220.0) else Geo.move(Geo.move(start, 90.0, 1800 * 220.0), 180.0, (t - 1800) * 220.0)
            Fix(p, minOf(t * 30, 36_000, (3600 - t) * 30), t * 1000L)
        }
        val few = History.thin(all)
        assertTrue("${few.size}", few.size in 4..60)
        assertTrue(few.any { it.altitudeFt!! > 35_500 }); assertTrue(few.any { kotlin.math.abs(it.at - 1_800_000) < 30_000 })
        val gap = History.thin(all.take(100) + all.drop(1500).mapIndexed { i, f -> f.copy(gap = i == 0) })
        assertEquals(1, gap.count { it.gap }); assertTrue(gap.any { it.at == 99_000L })
    }

    @Test fun historyJoinsThePastToTheLiveReports() {
        fun fix(at: Long) = Fix(LatLon(0.0, at / 1e6), 1000, at)
        var h = History("a") + fix(1_000_000) + fix(1_002_000) + fix(1_010_000)
        assertEquals(2, h.fixes.size); assertTrue(h.loading)
        h = h.after(listOf(fix(0), fix(500_000), fix(1_005_000)))
        assertEquals(listOf(0L, 500_000L, 1_005_000L, 1_010_000L), h.fixes.map { it.at }); assertFalse(h.loading)
        assertTrue((h + fix(2_000_000)).fixes.last().gap)
        assertEquals(1, (History("a") + fix(5)).after(emptyList()).fixes.size)
    }

    private fun plane(at: Long, alt: Int = 36_000, hex: String = "abc") = Demo.aircraft(LatLon(50.0, -20.0), 0)[0].copy(hex = hex, position = LatLon(50.0, -20.0), positionAt = at, altitudeFt = alt, speedKt = 480.0, track = 270.0)

    @Test fun aFollowedAircraftIsNotDroppedOverTheOcean() {
        var t = Track.merge(emptyMap(), listOf(plane(0), plane(0, hex = "other")), 0, "abc")
        for (m in 1..120) t = Track.merge(t, emptyList(), m * 60_000L, "abc")
        assertEquals(setOf("abc"), t.keys)
        val two = 120 * 60_000L
        assertEquals(960 * 1852.0, Geo.distance(LatLon(50.0, -20.0), t["abc"]!!.positionAt(two)), 5_000.0) // two hours at 480 kt
        assertTrue(t["abc"]!!.estimated(two)); assertFalse(t["abc"]!!.estimated(30_000))
        // Heard again somewhere a little different: goes straight there.
        val back = LatLon(51.0, -44.0)
        t = Track.merge(t, listOf(plane(two).copy(position = back)), two, "abc")
        assertTrue(Geo.distance(back, t["abc"]!!.positionAt(two + 100)) < 1_000)
        // Once let go, it is dropped like any other.
        assertTrue(Track.merge(t, emptyList(), two + 90_000, null).isEmpty())
    }

    @Test fun aLowOneThatGoesQuietStaysWhereItWas() {
        val t = Track.merge(Track.merge(emptyMap(), listOf(plane(0, 1_500)), 0, "abc"), emptyList(), 3_600_000, "abc")["abc"]!!
        assertTrue(Geo.distance(LatLon(50.0, -20.0), t.positionAt(3_600_000)) < 15_000); assertFalse(t.estimated(3_600_000))
    }

    private val files = mapOf(
        "routes/schema-01/Q/QFA-all.csv" to "\uFEFFCallsign,Code,Number,AirlineCode,AirportCodes\r\nQFA4,QFA,4,QFA,KJFK-YSSY\r\nQFA42,QFA,42,QFA,WIII-YSSY\r\nQFA1,QFA,1,QFA,YSSY-WSSS-EGLL\r\n",
        "routes/schema-01/R/RYR-8.csv" to "Callsign,Code,Number,AirlineCode,AirportCodes\nRYR82,RYR,82,RYR,EGLL-WSSS",
        "airports/schema-01/W/WI.csv" to "Code,Name,ICAO,IATA,Location,CountryISO2,Latitude,Longitude,AltitudeFeet\nWIII,\"Soekarno, Hatta\",WIII,CGK,Jakarta,ID,-6.1256,106.6559,34\n",
        "airports/schema-01/Y/YS.csv" to "Code\nYSSY,Sydney Airport,YSSY,SYD,Sydney,AU,-33.946,151.177,21\n",
        "airports/schema-01/W/WS.csv" to "Code\nWSSS,Changi,WSSS,SIN,Singapore,SG,1.35,103.99,22\n",
        "airports/schema-01/E/EG.csv" to "Code\nEGLL,Heathrow,EGLL,LHR,London,GB,51.47,-0.45,83\n",
    )
    private val asked = ArrayList<String>()
    private fun fetch(url: String): String {
        asked += url
        return files.entries.firstOrNull { url.endsWith(it.key) }?.value ?: throw HttpException(404)
    }

    @Test fun secondSourceFillsInRoutes() {
        val r = Routes.find("QFA042", LatLon(-20.0, 130.0), 140.0, ::fetch)!!
        assertEquals("CGK" to "SYD", r.from.code to r.to.code); assertEquals("Jakarta", r.from.city)
        assertTrue(asked.any { it.endsWith("callsign/QFA42") })
        // Several legs: the one it is on.
        assertEquals("SIN" to "LHR", Routes.find("QFA1", LatLon(20.0, 75.0), 315.0, ::fetch)!!.let { it.from.code to it.to.code })
        assertEquals("SYD" to "SIN", Routes.find("QFA1", LatLon(-20.0, 130.0), 315.0, ::fetch)!!.let { it.from.code to it.to.code })
        assertEquals("LHR", Routes.find("RYR82", null, null, ::fetch)!!.from.code)
        assertNull(Routes.find("QFA9", null, null, ::fetch))
    }

    @Test fun anOutdatedRouteLosesToOneThatFits() {
        val old = """{"response":{"flightroute":{"callsign_iata":"QF42","airline":{"name":"Qantas"},"origin":{"iata_code":"JFK","municipality":"New York","latitude":40.6,"longitude":-73.8},"destination":{"iata_code":"LAX","municipality":"Los Angeles","latitude":33.9,"longitude":-118.4}}}}"""
        val both = { u: String -> if ("adsbdb" in u) old else fetch(u) }
        assertEquals("CGK", Routes.find("QFA42", LatLon(-20.0, 130.0), 140.0, both)!!.from.code)
        assertEquals("JFK", Routes.find("QFA42", LatLon(39.0, -95.0), 250.0, both)!!.from.code)
    }

    @Test fun understandsWhatPeopleTypeIn() {
        val ops = { c: String -> if (c == "BA") listOf("BAW", "SHT") else emptyList() }
        fun ask(q: String) = Flights.asks(q, ops).map { (by, v) -> "${by.path}/$v" }
        assertEquals(listOf("callsign/BAW178", "callsign/SHT178"), ask("ba 178").take(2))
        assertEquals("callsign/QFA042", ask("QFA042")[0]); assertEquals("callsign/QFA42", ask("QFA042")[1])
        assertEquals("registration/G-VIIH", ask("g-viih")[0]); assertTrue("callsign/GVIIH" in ask("g-viih"))
        assertTrue("hex/4005c0" in ask("4005C0")); assertTrue(ask("?").isEmpty())
    }

    @Test fun usesTheFeedWithoutADailyLimitFirst() {
        val urls = ArrayList<String>()
        var down = true
        val feeds = Feeds(0) { u -> urls += u; if (down && "adsb.fi" in u) throw java.io.IOException(); """{"ac":[]}""" }
        assertEquals("adsb.lol", feeds.find(Feeds.By.HEX, "4005c0") { 0 }.source); assertEquals("https://opendata.adsb.fi/api/v2/hex/4005c0", urls[0])
        down = false
        var busy = 1
        assertEquals("adsb.fi", Feeds(0) { u -> if ("adsb.fi" in u && busy-- > 0) throw HttpException(429); """{"ac":[]}""" }.find(Feeds.By.HEX, "1") { 0 }.source)
        assertEquals("adsb.fi", (1..25).map { feeds.near(LatLon(0.0, 0.0), 1000.0) { 0 }.source }.last()) // and goes back to it
    }

    @Test fun longLinesFollowTheGlobe() {
        val a = LatLon(40.6, -73.8); val b = LatLon(51.5, -0.5)
        val arc = Geo.arc(a, b)
        assertEquals(b, arc.last()); assertTrue(arc.maxOf { it.lat } > 52.0) // it passes north of both ends
        assertEquals(Geo.distance(a, b), (listOf(a) + arc).zipWithNext().sumOf { (p, q) -> Geo.distance(p, q) }, 100.0)
        assertEquals(listOf(b), Geo.arc(LatLon(51.4, -0.5), b))
    }
}
