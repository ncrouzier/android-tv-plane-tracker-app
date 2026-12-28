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
    @org.junit.Before fun forget() = Standing.forget()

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

    @Test fun theRecentRecordFillsInWhatTheFullOneMisses() {
        val full = trace(point(0, 50.0, 0.0, "\"ground\""), point(60, 50.1, 0.0, 2000), point(600, 51.0, 0.0, 20000))
        val recent = trace(point(500, 50.8, 0.0, 17000), point(600, 51.0, 0.0, 20000), point(700, 51.2, 0.0, 23000), point(1200, 52.0, 0.0, 30000))
        fun get(f: String?, r: String?) = Traces.flight("4005C0") { u -> assertTrue(u.endsWith("/4005c0")); (if ("/full/" in u) f else r) ?: throw HttpException(404) }
        val both = get(full, recent)
        assertEquals(0, both.first().altitudeFt); assertEquals(30000, both.last().altitudeFt); assertEquals(1730001200500L, both.last().at)
        assertEquals(both.map { it.at }.sorted().distinct(), both.map { it.at })
        assertEquals(20000, get(full, null).last().altitudeFt); assertEquals(17000, get(null, recent).first().altitudeFt); assertTrue(get(null, null).isEmpty())
        // Out of requests: say so for the full record, so that it is tried again, but keep the full one without the other.
        assertEquals(20000, Traces.flight("a") { u -> if ("/full/" in u) full else throw HttpException(429) }.last().altitudeFt)
        assertThrows(HttpException::class.java) { Traces.flight("a") { throw HttpException(429) } }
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
        "airlines/schema-01/airlines.csv" to "Code,Name,ICAO,IATA,PositioningFlightPattern,CharterFlightPattern\nQFA,Qantas,QFA,QF,,\n",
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
        val r = Routes.find("QFA042", Flying(LatLon(-20.0, 130.0), 140.0), ::fetch)!!
        assertEquals("CGK" to "SYD", r.from.code to r.to.code); assertEquals("Jakarta", r.from.city)
        assertEquals("Qantas" to "QF42", r.airline to r.flightNumber); assertTrue(asked.none { "adsbdb" in it }) // the other list was not needed
        // Several legs: the one it is on.
        assertEquals("SIN" to "LHR", Routes.find("QFA1", Flying(LatLon(20.0, 75.0), 315.0), ::fetch)!!.let { it.from.code to it.to.code })
        assertEquals("SYD" to "SIN", Routes.find("QFA1", Flying(LatLon(-20.0, 130.0), 315.0), ::fetch)!!.let { it.from.code to it.to.code })
        assertEquals("LHR", Routes.find("RYR82", null, ::fetch)!!.from.code)
        assertNull(Routes.find("QFA9", null, ::fetch))
    }

    @Test fun anOutdatedRouteLosesToOneThatFits() {
        val old = """{"response":{"flightroute":{"callsign_iata":"QF42","airline":{"name":"Qantas"},"origin":{"iata_code":"JFK","municipality":"New York","latitude":40.6,"longitude":-73.8},"destination":{"iata_code":"LAX","municipality":"Los Angeles","latitude":33.9,"longitude":-118.4}}}}"""
        val both = { u: String -> if ("adsbdb" in u) old else fetch(u) }
        assertEquals("CGK", Routes.find("QFA42", Flying(LatLon(-20.0, 130.0), 140.0), both)!!.from.code)
        assertEquals("JFK", Routes.find("QFA42", Flying(LatLon(39.0, -95.0), 250.0), both)!!.from.code)
    }

    private val dca = Airport("DCA", "Washington", LatLon(38.852, -77.038)); private val jan = Airport("JAN", "Jackson", LatLon(32.311, -90.076)); private val dsm = Airport("DSM", "Des Moines", LatLon(41.534, -93.663))

    @Test fun aRouteMustGoTheWayTheAircraftGoes() {
        val wrong = Route(null, jan, dca); val right = Route(null, dca, dsm)
        // JIA5359, climbing out of Washington to the west.
        val out = Flying(LatLon(38.96, -77.60), 264.0, 2432, 15_325)
        assertTrue(wrong.contradictedBy(out)); assertFalse(right.contradictedBy(out))
        assertTrue(wrong.contradictedBy(out.copy(climbFpm = 0, altitudeFt = 33_000, position = LatLon(39.5, -82.0)))) // and still, in the cruise
        assertTrue(wrong.contradictedBy(Flying(LatLon(38.9, -77.1), start = dca.position))); assertFalse(right.contradictedBy(Flying(LatLon(38.9, -77.1), start = dca.position)))
        // Arriving there: on the way in, downwind, going around, holding.
        for (f in listOf(Flying(LatLon(38.0, -79.0), 60.0, -1500, 12_000), Flying(LatLon(38.95, -77.2), 330.0, -800, 5_000), Flying(LatLon(38.9, -77.05), 330.0, 2_000, 2_500), Flying(LatLon(38.6, -77.8), 240.0, 0, 11_000)))
            assertFalse("$f", wrong.contradictedBy(f))
        assertTrue(right.contradictedBy(Flying(LatLon(38.95, -77.15), 330.0, -800, 2_700))) // landing where it should be leaving from
        // Leaving Jackson the opposite way round, as the runway requires, and descending back towards it.
        assertFalse(wrong.contradictedBy(Flying(LatLon(32.3, -90.3), 230.0, 2_500, 6_000)))
        assertTrue(wrong.contradictedBy(Flying(LatLon(32.7, -89.6), 225.0, -1_200, 8_000)))
    }

    /** A plane checked every ten seconds. Returns what the last check said, or the first that was not to keep going. */
    private fun RouteKeeper.watch(route: Route?, from: Int, to: Int, f: (Int) -> Flying): Pair<Int, RouteKeeper.Step> {
        for (t in from..to step 10) check("X", true, route, f(t), t * 1000L).let { if (it != RouteKeeper.Step.Keep) return t to it }
        return to to RouteKeeper.Step.Keep
    }

    @Test fun turnsDoNotCostAnAircraftItsRoute() {
        val r = Route(null, jan, dca); val far = LatLon(38.0, -78.4) // 150 km short of Washington
        val towards = Flying(far, 55.0, 0, 20_000); val back = towards.copy(track = 235.0)
        assertTrue(back.let(r::contradictedBy)); assertFalse(towards.let(r::contradictedBy))
        fun shown() = RouteKeeper().also { assertEquals(RouteKeeper.Step.Ask, it.check("X", false, null, towards, 0)); it.answered("X", Routes.Answer(r), emptySet(), 0) }
        // An hour in a holding pattern, two minutes each way.
        assertEquals(RouteKeeper.Step.Keep, shown().watch(r, 10, 3600) { t -> if (t / 120 % 2 == 0) back else towards }.second)
        // Really going the other way: looked up again after three minutes.
        assertEquals(310 to RouteKeeper.Step.Ask, shown().watch(r, 10, 3600) { t -> if (t < 130) towards else back })
        // Not heard for a while in between does not count as going the wrong way all along.
        shown().let { k -> k.check("X", true, r, back, 10_000); assertEquals(RouteKeeper.Step.Keep, k.check("X", true, r, back, 400_000)) }
        // Another airport to start from settles it at once.
        assertEquals(RouteKeeper.Step.Ask, shown().check("X", true, r, towards.copy(start = dsm.position), 10_000))
    }

    @Test fun aRouteThatWasLeftOutCanComeBack() {
        val r = Route(null, jan, dca); val towards = Flying(LatLon(38.0, -78.4), 55.0, 0, 20_000); val back = towards.copy(track = 235.0)
        fun hidden() = RouteKeeper().also { it.answered("X", Routes.Answer(null, r), emptySet(), 0) }
        assertEquals(240 to RouteKeeper.Step.Restore(r), hidden().watch(null, 10, 3600) { t -> if (t < 60) back else towards })
        assertEquals(600 to RouteKeeper.Step.Ask, hidden().watch(null, 10, 3600) { back }) // it may be on its next leg
        assertEquals(RouteKeeper.Step.Keep, RouteKeeper().also { it.answered("X", Routes.Answer(null), emptySet(), 0) }.watch(null, 10, 7200) { back }.second) // not listed: not asked about again
        val kept = Routes.look("QFA42", Flying(LatLon(-20.0, 125.0), 300.0, 0, 36_000), ::fetch); assertNull(kept.route); assertEquals("CGK", kept.doubted!!.from.code)
    }

    @Test fun aRouteThatIsTheWrongWayRoundIsLeftOut() {
        fun side(name: String, a: Airport) = """"$name":{"iata_code":"${a.code}","municipality":"${a.city}","latitude":${a.position.lat},"longitude":${a.position.lon}}"""
        val old = """{"response":{"flightroute":{"callsign_iata":"US5359",${side("origin", jan)},${side("destination", dca)}}}}"""
        val out = Flying(LatLon(38.96, -77.60), 264.0, 2432, 15_325)
        fun look(second: String?) = Routes.find("JIA5359", out) { u -> Standing.forget(); when { "adsbdb" in u -> old
            "routes" in u && second != null -> "Callsign,Code,Number,AirlineCode,AirportCodes\nJIA5359,JIA,5359,JIA,$second\n"
            "airports" in u -> "Code,Name,ICAO,IATA,Location,CountryISO2,Latitude,Longitude,AltitudeFeet\nKDCA,Reagan,KDCA,DCA,Washington,US,38.852,-77.038,15\nKDSM,Des Moines,KDSM,DSM,Des Moines,US,41.534,-93.663,958\nKJAN,Jackson,KJAN,JAN,Jackson,US,32.311,-90.076,346\n"
            else -> throw HttpException(404) } }
        assertEquals("DCA" to "DSM", look("KDCA-KDSM")!!.let { it.from.code to it.to.code })
        assertEquals("DCA" to "JAN", look("KJAN-KDCA-KJAN")!!.let { it.from.code to it.to.code }) // the leg back
        assertNull(look(null)); assertThrows(java.io.IOException::class.java) { Routes.find("JIA5359", out) { throw java.io.IOException() } }; assertNull(look("KJAN-KDCA")); Standing.forget()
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

    private val towns by lazy { java.io.File("src/main/assets/towns.txt").useLines(block = Town::read) }
    private val published = mapOf(
        "airlines/schema-01/airlines.csv" to "Code,Name,ICAO,IATA,P,C\nBAW,British Airways,BAW,BA,,\nSHT,British Airways Shuttle,SHT,BA,,\nEZY,easyJet,EZY,U2,,\nEJU,easyJet Europe,EJU,EC,,\nDAL,Delta Air Lines,DAL,DL,,\nAFR,Air France,AFR,AF,,\nACA,Air Canada,ACA,AC,,\nSIA,Singapore Airlines,SIA,SQ,,\nKLM,KLM Royal Dutch Airlines,KLM,KL,,\nDLH,Lufthansa,DLH,LH,,\nRYR,Ryanair,RYR,FR,,\n1B,Abacus,,1B,,\n",
        "routes/schema-01/B/BAW-all.csv" to "h\nBAW178,BAW,178,BAW,KJFK-EGLL\nBAW177,BAW,177,BAW,EGLL-KJFK\nBAW185,BAW,185,BAW,EGLL-KEWR\nBAW15,BAW,15,BAW,EGLL-WSSS-YSSY\nBAW308,BAW,308,BAW,EGLL-LFPG",
        "routes/schema-01/R/RYR-0.csv" to "h\nRYR01,RYR,01,RYR,EGSS-EIDW", "routes/schema-01/R/RYR-1.csv" to "h\nRYR1,RYR,1,RYR,EIDW-EGSS",
    )
    private val asks = ArrayList<String>()
    private fun finder() = FlightSearch(Feeds(0) { u -> asks += u.substringAfterLast('/'); """{"ac":[${u.substringAfterLast('/').split(',').mapIndexed { i, c -> """{"hex":"40000$i","flight":"$c","lat":5${i % 9},"lon":0,"alt_baro":${if (c == "BAW308") "\"ground\"" else "9000"}}""" }.joinToString(",")}]}""" }, towns) { u ->
        published.entries.firstOrNull { u.endsWith(it.key) }?.value ?: throw HttpException(404)
    }
    private fun List<Town>.name() = listOf("JFK", "LHR", "CDG").find { c -> any { it.iata == c } } ?: first().iata
    private fun ask(q: String) = finder().understand(q)?.let { a -> a.airlines.joinToString("+") { it.code } + listOf("number" to a.number, "from" to a.from?.name(), "to" to a.to?.name(), "either" to a.either?.name()).filter { it.second != null }.joinToString("") { " ${it.first} ${it.second}" } }

    @Test fun understandsAirlinesAndCities() {
        for ((typed, meant) in listOf(
            "British Airways" to "BAW+SHT", "british airways new york" to "BAW+SHT either JFK", "New York British Airways" to "BAW+SHT either JFK",
            "flights to New York British Airways" to "BAW+SHT to JFK", "British Airways to New York" to "BAW+SHT to JFK", "british airways flight from london to new york" to "BAW+SHT from LHR to JFK",
            "British Airways London to New York" to "BAW+SHT from LHR to JFK", "easy jet" to "EZY+EJU", "easyjet paris" to "EZY+EJU either CDG",
            "delta" to "DAL", "Delta Airlines Atlanta" to "DAL either ATL", "Air France Nice" to "AFR either NCE", "air canada" to "ACA", "klm" to "KLM", "singapore airlines" to "SIA",
            "lufthansa Zürich" to "DLH either ZRH", "lufthanza" to "DLH", "ryan air dublin" to "RYR either DUB", "Brittish Airways" to "BAW+SHT",
            "british airways 178" to "BAW+SHT number 178", "ba 178" to "BAW+SHT number 178", "ba jfk" to "BAW+SHT either JFK", "klm heathrow" to "KLM either LHR",
            "airlines" to null, "GVIIH" to null, "paris" to null, "" to null,
        )) assertEquals(typed, meant, ask(typed))
        assertTrue(finder().understand("lufthanza")!!.fuzzy); assertFalse(finder().understand("lufthansa")!!.fuzzy)
        assertTrue(finder().understand("ba new york")!!.either!!.map { it.iata }.containsAll(listOf("JFK", "LGA", "EWR")))
        assertEquals(listOf("LHR"), finder().understand("ba heathrow")!!.either!!.map { it.iata })
    }

    @Test fun asksForTheFlightsOnThoseRoutes() {
        fun run(q: String): FlightSearch.Found { asks.clear(); val f = finder(); return f.run(f.understand(q)!!, LatLon(51.0, 0.0), { 0 }) }
        assertEquals(setOf("BAW178", "BAW177", "BAW185"), run("british airways new york").aircraft.map { it.callsign }.toSet())
        assertEquals(listOf("BAW177,BAW185"), run("ba to new york").run { asks.toList() })
        assertEquals(listOf("BAW15"), run("ba singapore to sydney").run { asks.toList() }); assertEquals(listOf("BAW15"), run("ba london to sydney").run { asks.toList() })
        assertTrue(run("ba to london").routes.values.single() == "New York (JFK) to London (LHR)")
        run("ba paris").let { assertTrue(it.aircraft.isEmpty()); assertEquals(1, it.grounded) }
        assertEquals(listOf("BAW178,SHT178"), run("british airways 178").run { asks.toList() })
        assertEquals(listOf("RYR01,RYR1"), run("ryanair").run { asks.toList() }); assertTrue(run("klm").aircraft.isEmpty())
    }

    @Test fun findsTrafficOnScreenByAnyWord() {
        val a = plane(0).copy(callsign = "BAW178", type = "B77W"); val r = Demo.routes["BAW178"]
        for (q in listOf("british", "boeing 777", "new york", "to london", "b77", "ba178", "British Airways New York")) assertTrue(q, FlightSearch.mentions(q, a, "British Airways", r))
        for (q in listOf("airbus", "paris", "", "to")) assertFalse(q, FlightSearch.mentions(q, a, "British Airways", r))
        assertTrue(FlightSearch.close("lufthnasa", "lufthansa")); assertFalse(FlightSearch.close("klm", "kln")); assertFalse(FlightSearch.close("delta", "volta"))
    }

    @Test fun liveSearch() {
        org.junit.Assume.assumeTrue(System.getenv("OVERHEAD_LIVE") == "1")
        Standing.forget(); val f = FlightSearch(Feeds(), towns)
        for (q in listOf("ryanair dublin", "united newark", "delta to atlanta", "british airways", "air france new york")) {
            val t = System.nanoTime(); val ask = f.understand(q); val r = f.run(ask!!, LatLon(51.5, -0.1), { 0 })
            println("LIVE search $q: ${ask.airlines.map { it.code }}, ${r.aircraft.size} flying, ${r.grounded} on the ground, ${(System.nanoTime() - t) / 1_000_000} ms, ${r.aircraft.take(2).map { it.label + " " + r.routes[it.hex] }}")
        }
        Standing.forget()
    }

    @Test fun liveTraces() {
        org.junit.Assume.assumeTrue(System.getenv("OVERHEAD_LIVE") == "1")
        val feeds = Feeds()
        // One near London and one long flight, cruising. Only two, as the service allows 500 requests a day.
        val near = feeds.near(LatLon(51.5, -0.1), 250 * 1852.0) { 0 }.aircraft.first { Types.isAirlineCallsign(it.callsign) && (it.altitudeFt ?: 0) > 30_000 }
        val far = FlightSearch(feeds, towns).let { f -> f.run(f.understand("british airways new york")!!, LatLon(40.0, -73.0), { 0 }) }.aircraft.firstOrNull()
        for (a in listOfNotNull(near, far)) {
            val f = Traces.flight(a.hex)
            println("LIVE trace ${a.label} ${a.type} now ${a.altitudeFt} ft: ${f.size} points, ${f.firstOrNull()?.altitudeFt}..${f.maxOfOrNull { it.altitudeFt ?: 0 }}..${f.lastOrNull()?.altitudeFt} ft, " +
                "${f.count { it.gap }} gaps, ${(f.last().at - f.first().at) / 60_000} min, started ${f.first().position}, ended ${(System.currentTimeMillis() - f.last().at) / 1000} s ago, " +
                "${(Geo.distance(f.last().position, a.position) / 1000).toInt()} km from it, longest step ${f.zipWithNext().maxOf { (p, q) -> Geo.distance(p.position, q.position) / 1000 }.toInt()} km")
            assertTrue("behind", System.currentTimeMillis() - f.last().at < 180_000)
            println("LIVE heights ${f.filterIndexed { i, _ -> i % maxOf(1, f.size / 14) == 0 }.map { it.altitudeFt }}")
        }
    }

    @Test fun aChosenFlightIsFoundAgain() {
        val p = Pick("abc", "BAW178", "BAW178", "x"); val a = plane(0).copy(callsign = "BAW178")
        fun look(call: List<Aircraft> = emptyList(), hex: List<Aircraft> = emptyList(), ground: Boolean = false, known: Aircraft? = null) =
            locate(p, known, null) { by, _ -> if (by == Feeds.By.CALLSIGN) Feeds.Result("", call, emptyList()) else Feeds.Result("", hex, if (ground) listOf("abc") else emptyList()) }
        assertEquals(FindState.Open(a), look(call = listOf(a.copy(hex = "def"), a)))
        assertEquals("def", (look(call = listOf(a.copy(hex = "def"))) as FindState.Open).aircraft.hex) // the same flight on another day
        assertTrue((look(hex = listOf(a.copy(callsign = "BAW9"))) as FindState.Found).note!!.startsWith("BAW178 is not in the air"))
        assertTrue(look(hex = listOf(a.copy(callsign = null))) is FindState.Open)
        assertEquals("BAW178 is on the ground now.", (look(ground = true, known = a) as FindState.Message).text)
        assertEquals(FindState.Open(a), look(known = a)); assertTrue(look(known = a.copy(altitudeFt = 2_000)) is FindState.Message); assertTrue(look() is FindState.Message)
    }

    @Test fun choicesAreKeptBetweenRuns() {
        val store = org.robolectric.RuntimeEnvironment.getApplication().getSharedPreferences("p", 0)
        val picks = Picks(store); repeat(10) { picks.add(Pick("$it", if (it == 9) null else "BAW$it", "BAW$it", "to $it")) }
        picks.add(Pick("5b", "BAW5", "BAW5", "")) // again, on another aircraft, its route not known this time
        val again = Picks(store).list.value
        assertEquals(listOf("BAW5", "BAW9", "BAW8", "BAW7", "BAW6", "BAW4", "BAW3", "BAW2"), again.map { it.label }); assertEquals(Pick("5b", "BAW5", "BAW5", "to 5"), again[0]); assertNull(again[1].callsign)
        store.edit().putString("picks", "nonsense").commit(); assertTrue(Picks(store).list.value.isEmpty())
    }

    @Test fun cellsCoverAnArea() {
        val r = java.util.Random(1)
        for (a in listOf(Area(35.0, -90.0, 65.0, 20.0, LatLon(51.5, 0.0)), Area(-45.0, 150.0, 40.0, 250.0, LatLon(0.0, 180.0)), Area(51.0, -1.0, 52.0, 1.0, LatLon(51.5, 0.0)))) {
            val cells = Cell.covering(a, 1000)
            repeat(500) {
                val lon = a.west + r.nextDouble() * (a.east - a.west); val p = LatLon(a.south + r.nextDouble() * (a.north - a.south), if (lon > 180) lon - 360 else lon)
                assertTrue("$p in $a", cells.any { Geo.distance(it.centre, p) <= 250 * 1852.0 })
            }
            println("cells ${cells.size}")
        }
    }

    @Test fun theCrowdIsGatheredNearestFirst() {
        val area = Area(35.0, -90.0, 65.0, 20.0, LatLon(51.5, 0.0)); val c = Crowd(); val cells = Cell.covering(area)
        for ((i, x) in cells.withIndex()) { assertEquals(x, c.next(area, 0)); c.put(x, if (i == 3) listOf(plane(0)) else if (i == 4) listOf(plane(1)) else emptyList(), 0) }
        assertNull(c.next(area, 1_000)); assertEquals(1, c.all().size); assertEquals(cells[3], c.next(area, 61_000))
        c.put(cells[3], null, 61_000); assertEquals(1, c.all().size) // a failure keeps what was there
        assertEquals(cells[4], c.next(area, 61_000)); c.put(cells[4], emptyList(), 61_000); assertNull(c.next(area, 62_000))
        assertEquals(cells[0], c.next(area, 601_000))
    }

    @Test fun theCrowdNeverUsesTheBackupsAllowance() {
        val urls = ArrayList<String>()
        val feeds = Feeds(0) { u -> urls += u; if ("adsb.fi" in u) throw java.io.IOException(); """{"ac":[]}""" }
        repeat(2) { runCatching { feeds.wide(LatLon(51.0, 0.0)) { 0 } } }; feeds.find(Feeds.By.HEX, "1") { 0 }; urls.clear()
        assertTrue(runCatching { feeds.wide(LatLon(51.0, 0.0)) { 0 } }.isFailure); assertTrue(urls.isEmpty())
        assertTrue(Feeds(0) { "{\"ac\":[\n]}" }.wide(LatLon(51.0, 0.0)) { 0 }.isEmpty())
    }

    @Test fun liveRoutesGoTheRightWay() {
        org.junit.Assume.assumeTrue(System.getenv("OVERHEAD_LIVE") == "1")
        val feeds = Feeds(); var none = 0; var same = 0; var changed = 0; var dropped = 0
        fun kind(r: Route?, f: Flying) = if (r == null) "missing" else if (r.contradictedBy(f)) "wrong way" else if (!r.plausibleFor(f.position)) "off its line" else "fits"
        val scores = java.util.TreeMap<String, Int>(); var differ = 0
        for (c in listOf(LatLon(38.95, -77.45), LatLon(33.64, -84.43), LatLon(41.98, -87.9), LatLon(51.4, -0.4), LatLon(34.0, -118.2))) for (a in feeds.near(c, 90_000.0) { 0 }.aircraft.filter { Types.isAirlineCallsign(it.callsign) }.take(18)) {
            val f = Flying(a.position, a.track, a.climbFpm, a.altitudeFt)
            val listed = runCatching { Routes.missing(null) { Routes.parse(Http.text("https://api.adsbdb.com/v0/callsign/${a.callsign}")) } }.getOrNull()
            val second = runCatching { Standing.route(Routes.normal(a.callsign!!), f, Http::text) }.getOrNull()
            for ((n, r) in listOf("first" to listed, "second" to second)) scores.merge(n + " " + kind(r, f), 1, Int::plus)
            if (listed != null && second != null && kind(listed, f) == "fits" && kind(second, f) == "fits" && Geo.distance(listed.from.position, second.from.position) + Geo.distance(listed.to.position, second.to.position) > 100_000) differ++
            if (listed == null) { none++; continue }
            if (!listed.contradictedBy(f)) { same++; continue }
            val now = runCatching { Routes.find(a.callsign!!, f) }.getOrNull(); if (now == null) dropped++ else changed++
            println("LIVE route ${a.callsign} ${a.altitudeFt} ft ${a.climbFpm} fpm track ${a.track?.toInt()}, ${(Geo.distance(a.position, listed.from.position) / 1000).toInt()} km from ${listed.from.code}, ${(Geo.distance(a.position, listed.to.position) / 1000).toInt()} km to ${listed.to.code}: now ${now?.let { it.from.code + "-" + it.to.code }}")
        }
        println("LIVE route sources $scores, both fit but differ $differ")
        println("LIVE route kept $same, replaced $changed, dropped $dropped, not listed $none")
    }
}
