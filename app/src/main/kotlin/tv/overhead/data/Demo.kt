package tv.overhead.data

import tv.overhead.model.*
import kotlin.math.abs

/** Invented traffic, so the app can be tried without a location or a connection. */
object Demo {
    val PLACE = Place("London", "Demo", LatLon(51.5, -0.12), 20.0)

    private class Flight(
        val callsign: String, val type: String, val from: String?, val to: String?,
        val track: Double, val pass: Double, val start: Double, val alt: Int, val kt: Double, val climb: Int, val category: String = "A3",
    )

    // pass: how far to the side of home it flies (km). start: how far along its line it is at time zero (km).
    private val flights = listOf(
        Flight("BAW178", "B77W", "JFK", "LHR", 95.0, 2.5, -9.0, 11_500, 290.0, -900, "A5"),
        Flight("KLM1023", "E190", "AMS", "LHR", 255.0, 9.0, -14.0, 14_200, 330.0, -1200),
        Flight("DLH4YA", "A20N", "FRA", "DUB", 300.0, -17.0, -20.0, 36_000, 445.0, 0),
        Flight("RYR82PK", "B738", "DUB", "STN", 110.0, 24.0, 5.0, 17_800, 350.0, -1500),
        Flight("VIR3N", "A35K", "LHR", "JFK", 285.0, -8.0, 22.0, 15_300, 340.0, 1800, "A5"),
        Flight("AFR66", "B789", "CDG", "LAX", 318.0, 31.0, -6.0, 32_000, 470.0, 300, "A5"),
        Flight("EZY45QX", "A319", "LGW", "EDI", 345.0, 13.0, -18.0, 21_600, 400.0, 1500),
        Flight("UAE8", "A388", "LHR", "DXB", 120.0, -36.0, 12.0, 27_000, 460.0, 1100, "A5"),
        Flight("SAS532", "A20N", "LHR", "ARN", 48.0, -22.0, 25.0, 25_400, 430.0, 1300),
        Flight("GHEMS", "EC35", null, null, 200.0, -5.0, -4.0, 1_300, 120.0, 0, "A7"),
        Flight("GBOXT", "C172", null, null, 75.0, 19.0, -12.0, 2_400, 95.0, 0, "A1"),
        Flight("IBE31VT", "A21N", "MAD", "LHR", 10.0, 28.0, -30.0, 19_500, 370.0, -1700),
        Flight("SWR8AB", "BCS3", "ZRH", "MAN", 322.0, -42.0, 8.0, 35_000, 440.0, 0),
        Flight("QTR15", "A359", "DOH", "MAN", 312.0, 46.0, -40.0, 34_000, 455.0, -400, "A5"),
    )

    private val airports = listOf(
        Airport("JFK", "New York", LatLon(40.64, -73.78)), Airport("LHR", "London", LatLon(51.47, -0.45)),
        Airport("AMS", "Amsterdam", LatLon(52.31, 4.76)), Airport("FRA", "Frankfurt", LatLon(50.03, 8.57)),
        Airport("DUB", "Dublin", LatLon(53.42, -6.27)), Airport("STN", "London Stansted", LatLon(51.89, 0.24)),
        Airport("CDG", "Paris", LatLon(49.01, 2.55)), Airport("LAX", "Los Angeles", LatLon(33.94, -118.41)),
        Airport("LGW", "London Gatwick", LatLon(51.15, -0.19)), Airport("EDI", "Edinburgh", LatLon(55.95, -3.37)),
        Airport("DXB", "Dubai", LatLon(25.25, 55.36)), Airport("ARN", "Stockholm", LatLon(59.65, 17.92)),
        Airport("MAD", "Madrid", LatLon(40.47, -3.56)), Airport("ZRH", "Zurich", LatLon(47.46, 8.55)),
        Airport("MAN", "Manchester", LatLon(53.35, -2.27)), Airport("DOH", "Doha", LatLon(25.27, 51.61)),
    ).associateBy { it.code }

    val routes: Map<String, Route> = flights.filter { it.from != null }.associate {
        it.callsign to Route(Types.airline(it.callsign), airports.getValue(it.from!!), airports.getValue(it.to!!), if (it.callsign == "BAW178") "BA178" else null)
    }

    private const val HALF_KM = 70.0

    /** An invented past for one of them, ending at [until] (milliseconds since 1970). */
    fun past(a: Aircraft, until: Long): List<Fix> = (50 downTo 1).map { m ->
        val climb = a.climbFpm ?: 0
        val height = if (climb == 0) (a.altitudeFt ?: 0) - 1_800 * (m - 25).coerceAtLeast(0) else (a.altitudeFt ?: 0) - climb * m
        Fix(Geo.move(a.position, (a.track ?: 0.0) + 180 + m * 0.8, (a.speedKt ?: 0.0) * KT_TO_MS * 60 * m), height.coerceIn(0, 37_000), until - m * 60_000L)
    }

    fun aircraft(home: LatLon, now: Long): List<Aircraft> = flights.mapIndexed { i, f ->
        val travelled = f.start + f.kt * KT_TO_MS * (now / 1000.0) / 1000 + HALF_KM
        val lap = Math.floorDiv(travelled.toLong(), (2 * HALF_KM).toLong())
        val along = travelled - lap * 2 * HALF_KM - HALF_KM
        val abeam = Geo.move(home, f.track + if (f.pass >= 0) 90 else -90, abs(f.pass) * 1000)
        Aircraft(
            // A new id each lap, so a flight leaving one side does not streak back across the screen.
            hex = "demo$i-$lap", callsign = f.callsign, registration = null, type = f.type, description = null, category = f.category,
            position = Geo.move(abeam, if (along >= 0) f.track else f.track + 180, abs(along) * 1000),
            altitudeFt = f.alt, geometricAltFt = f.alt, speedKt = f.kt, track = f.track, climbFpm = f.climb,
            selectedAltFt = if (f.climb > 0) 37_008 else if (f.climb < 0) 7_008 else null,
            squawk = null, military = false, positionAt = now,
        )
    }
}
