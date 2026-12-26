package tv.overhead

import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import tv.overhead.data.*
import tv.overhead.model.*
import tv.overhead.ui.Scene
import tv.overhead.ui.Nearest
import tv.overhead.ui.domePoint
import java.io.IOException
import java.time.Instant

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class LogicTest {
    private val london = LatLon(51.5, -0.12)

    private fun plane(hex: String = "abc123", p: LatLon = london, at: Long = 0, kt: Double? = 400.0, track: Double? = 90.0, alt: Int? = 30_000) =
        Aircraft(hex, "BAW1", null, "A320", null, "A3", p, alt, null, kt, track, 0, null, false, at)

    @Test fun distanceAndBearing() {
        val jfk = LatLon(40.64, -73.78); val lhr = LatLon(51.47, -0.45)
        assertEquals(5_540_000.0, Geo.distance(jfk, lhr), 20_000.0)
        assertEquals(51.4, Geo.bearing(jfk, lhr), 0.5)
        val p = Geo.move(london, 37.0, 25_000.0)
        assertEquals(25_000.0, Geo.distance(london, p), 1.0)
        assertEquals(37.0, Geo.bearing(london, p), 0.01)
        assertEquals(-170.0, Geo.angleDiff(10.0, 180.0), 1e-9)
        assertTrue(Geo.move(LatLon(0.0, 179.9), 90.0, 50_000.0).lon < 0)
    }

    @Test fun elevationAngle() {
        assertEquals(45.0, Geo.elevation(10_000.0, 10_000.0), 0.1)
        assertEquals(90.0, Geo.elevation(0.0, 10_000.0), 0.1)
        assertTrue(Geo.elevation(400_000.0, 10_000.0) < 0) // over the horizon
    }

    @Test fun sunHeight() {
        // London noon at the June and December solstices: 90 - 51.5 ± 23.4
        assertEquals(61.9, Geo.sunElevation(london, Instant.parse("2025-06-21T12:02:00Z").toEpochMilli()), 0.5)
        assertEquals(15.1, Geo.sunElevation(london, Instant.parse("2025-12-21T12:00:00Z").toEpochMilli()), 0.5)
        assertTrue(Geo.sunElevation(london, Instant.parse("2025-06-21T00:00:00Z").toEpochMilli()) < -10)
    }

    @Test fun domeIsMirroredLikeTheRealSky() {
        // Facing south: south at the bottom, west on the right hand, east on the left.
        assertTrue(domePoint(180.0, 0.0, 180).y > 0.99f)
        assertTrue(domePoint(270.0, 0.0, 180).x > 0.99f)
        assertTrue(domePoint(90.0, 0.0, 180).x < -0.99f)
        assertEquals(0f, domePoint(123.0, 90.0, 180).getDistance(), 1e-6f)
    }

    @Test fun movesBetweenReportsWithoutJumping() {
        val t1 = Track.merge(emptyMap(), listOf(plane(at = 0)), 0)
        assertEquals(400 * KT_TO_MS * 10, Geo.distance(london, t1["abc123"]!!.positionAt(10_000)), 1.0)
        // The next report disagrees by 500 m: no jump now, but settled a few seconds later.
        val reported = Geo.move(Geo.move(london, 90.0, 400 * KT_TO_MS * 10), 0.0, 500.0)
        val before = t1["abc123"]!!.positionAt(10_000)
        val t2 = Track.merge(t1, listOf(plane(p = reported, at = 10_000)), 10_000)["abc123"]!!
        assertEquals(0.0, Geo.distance(before, t2.positionAt(10_000)), 1.0)
        assertEquals(0.0, Geo.distance(Geo.move(reported, 90.0, 400 * KT_TO_MS * 10), t2.positionAt(20_000)), 5.0)
        assertEquals(2, t2.trail.size)
    }

    @Test fun dropsAircraftThatGoQuiet() {
        val t = Track.merge(emptyMap(), listOf(plane(at = 0)), 0)
        assertEquals(1, Track.merge(t, emptyList(), 30_000).size)
        assertEquals(0, Track.merge(t, emptyList(), 61_000).size)
    }

    @Test fun nearestDoesNotFlicker() {
        fun s(hex: String, d: Double) = Sighting(Track(plane(hex), listOf(london)), london, d, 0.0, 0.0)
        assertEquals("b", pickNearest("b", listOf(s("a", 9_500.0), s("b", 10_000.0)))!!.aircraft.hex)
        assertEquals("a", pickNearest("b", listOf(s("a", 5_000.0), s("b", 10_000.0)))!!.aircraft.hex)
        assertNull(pickNearest("b", emptyList()))
    }

    @Test fun parsesFeed() {
        val json = """{"ac":[
          {"hex":"4ca123","flight":"RYR82PK ","r":"EI-DWL","t":"B738","desc":"BOEING 737-800","alt_baro":17800,"alt_geom":18100,"gs":350.2,"track":110.4,"baro_rate":-1500,"squawk":"7700","category":"A3","lat":51.6,"lon":-0.2,"seen_pos":2.5,"dbFlags":0},
          {"hex":"400001","alt_baro":"ground","lat":51.4,"lon":-0.4},
          {"hex":"400002","alt_baro":3000},
          {"hex":"400003","lat":51.7,"lon":-0.1,"dbFlags":1}],"msg":"No error"}"""
        val list = Feeds.parse(json, 100_000)
        assertEquals(listOf("4ca123", "400003"), list.map { it.hex })
        assertEquals(listOf("400001"), Feeds.grounded(json))
        val a = list[0]
        assertEquals("RYR82PK", a.callsign); assertEquals("Boeing 737-800", a.typeName)
        assertEquals(97_500, a.positionAt); assertTrue(a.emergency)
        assertEquals("400003", list[1].label); assertTrue(list[1].military); assertNull(list[1].altitudeFt)
    }

    @Test fun fallsBackToAnotherFeedAndSendsRoundedPosition() {
        val asked = ArrayList<String>()
        val feeds = Feeds(0) { url -> asked += url; if ("adsb.fi" in url) throw IOException("down"); """{"ac":[]}""" }
        assertEquals("adsb.lol", feeds.near(LatLon(51.47712, -0.45999), 46_300.0) { 0 }.source)
        assertTrue(asked[0].endsWith("/lat/51.48/lon/-0.46/dist/25"))
        feeds.near(london, 46_300.0) { 0 }
        assertEquals(3, asked.size) // stays with the one that worked
    }

    @Test fun parsesRoute() {
        val json = """{"response":{"flightroute":{"callsign":"BAW178","callsign_iata":"BA178","airline":{"name":"British Airways"},
          "origin":{"iata_code":"JFK","municipality":"New York","latitude":40.64,"longitude":-73.78},
          "destination":{"iata_code":"LHR","municipality":"London","latitude":51.47,"longitude":-0.45}}}}"""
        val r = Routes.parse(json)!!
        assertEquals("New York", r.from.city); assertEquals("British Airways", r.airline)
        assertTrue(r.plausibleFor(LatLon(51.0, -3.0)))
        assertFalse(r.plausibleFor(LatLon(35.0, 139.0)))
        assertTrue(r.progress(LatLon(51.4, -1.0)) > 0.95f)
        assertNull(Routes.parse("""{"response":"unknown callsign"}"""))
    }

    @Test fun parsesPlaces() {
        assertEquals(LatLon(51.47, -0.45), Places.parseCoordinates("51.47, -0.45")!!.position)
        assertNull(Places.parseCoordinates("90210")); assertNull(Places.parseCoordinates("95, 10"))
        val p = Places.parse("""{"results":[{"name":"Leeds","latitude":53.8,"longitude":-1.55,"elevation":47.0,"admin1":"England","country":"United Kingdom"}]}""")
        assertEquals("England, United Kingdom", p.single().detail)
        assertTrue(Places.parse("{}").isEmpty())
    }

    @Test fun formatsUnits() {
        assertEquals("30,000 ft", Units.AVIATION.altitude(30_000))
        assertEquals("9,140 m", Units.METRIC.altitude(30_000))
        assertEquals("741 km/h", Units.METRIC.speed(400.0))
        assertEquals("1.0 nm", Units.AVIATION.distance(1852.0))
        assertEquals("British Airways", Types.airline("BAW178")); assertNull(Types.airline("GBOXT"))
    }

    @Test fun settingsSurviveRestart() {
        val store = org.robolectric.RuntimeEnvironment.getApplication().getSharedPreferences("t", 0)
        Settings(store).update { it.copy(mode = Mode.SKY, facing = 0, place = Place("Leeds", "UK", LatLon(53.8, -1.55), 47.0), units = Units.METRIC, rangeIndex = 4) }
        org.robolectric.RuntimeEnvironment.getApplication().getSharedPreferences("older", 0).let { o ->
            o.edit().putBoolean("mapDetails", false).commit(); assertEquals(MapBox.NONE, Settings(o).prefs.value.mapBox)
        }
        val all = Prefs(theme = Theme.RED, units = Units.METRIC, altitudeUnits = Units.AVIATION, speedUnits = Units.IMPERIAL, rotateThrough = setOf(Mode.MAP), dimAfterDark = true, clock = Clock.H24,
            zoomIndex = 5, mapStyle = MapStyle.COLOUR, mapBox = MapBox.TOP_RIGHT, boxSize = BoxSize.EXTRA, sweep = false, airports = false, trails = false, labels = LabelStyle.NAME, labelSize = 2, traffic = Traffic.OTHER, minAltitudeFt = 5_000, pictures = Pictures.DRAWINGS)
        org.robolectric.RuntimeEnvironment.getApplication().getSharedPreferences("options", 0).let { o -> Settings(o).update { all }; assertEquals(all, Settings(o).prefs.value) }
        val p = Settings(store).prefs.value
        assertEquals(Mode.SKY, p.mode); assertEquals(0, p.facing); assertEquals("Leeds", p.place!!.name); assertEquals(200_000.0, p.rangeMetres, 0.0)
    }

    @Test fun followedAircraftIsChasedOnlyPastTheEdge() {
        val home = LatLon(51.5, -0.12)
        assertNull(chase(home, 100_000.0, 40_000.0, null))
        assertNull(chase(home, 100_000.0, 40_000.0, Geo.move(home, 90.0, 50_000.0)))
        assertNotNull(chase(home, 100_000.0, 40_000.0, Geo.move(home, 90.0, 70_000.0)))
    }

    @Test fun listOrderHoldsStillAndKeepsTheSelected() {
        fun at(hex: String, km: Double, alt: Int = 9_000) = hex to Track(Demo.aircraft(Demo.PLACE.position, 0)[0].copy(hex = hex, callsign = hex, position = Geo.move(Demo.PLACE.position, 0.0, km * 1000), positionAt = 0, altitudeFt = alt), listOf(Demo.PLACE.position))
        val sky = SkyState(mapOf(at("a", 5.0), at("b", 3.0), at("c", 8.0), at("far", 80.0), at("low", 2.0, 500)))
        val s = Scene(sky, Prefs(demo = true, minAltitudeFt = 1_000), order = listOf("a", "b"))
        assertEquals(listOf("a", "b", "c"), s.listed(0).map { it.aircraft.hex })
        assertEquals("b", s.focus(Nearest(), s.near(0), 0)!!.aircraft.hex)
        val far = Scene(sky, Prefs(demo = true, minAltitudeFt = 1_000), selected = "far")
        assertEquals("far", far.focus(Nearest(), far.near(0), 0)!!.aircraft.hex) // out of range, still told about
        assertTrue(Scene(sky, Prefs(demo = true, minAltitudeFt = 1_000), selected = "low").near(0).any { it.aircraft.hex == "low" })
    }
}
