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
        air(0, "BAW1"); air(60, "BAW2"); log.close()
        val again = SeenLog(RuntimeEnvironment.getApplication())
        assertEquals(2, air(5, "BAW2", log = again)); assertEquals(3, air(60, "BAW3", log = again))
    }
    @Test fun ignoresMadeUpAddresses() = assertTrue(log.record(listOf(SeenLog.Heard("~2a4f11", "X", true)), emptyList(), now).isEmpty())

    @Test fun picksTheNewestOutsidePhotoOfTheExactAircraft() {
        fun page(title: String, date: String, w: Int = 3000) = """{"title":"File:$title","imageinfo":[{"width":$w,"height":2000,"mime":"image/jpeg","thumburl":"https://t/$date",
            "extmetadata":{"Artist":{"value":"<a href='x'>Ann &amp; Bo</a>"},"LicenseShortName":{"value":"CC BY 2.0"},"DateTimeOriginal":{"value":"$date 10:00"}}}]}"""
        val json = """{"query":{"pages":[${listOf(page("BA G-EUYF old.jpg", "2012-01-01"), page("G-EUYF new.jpg", "2022-01-01"), page("G-EUYF cockpit.jpg", "2024-01-01"),
            page("G-EUYFX.jpg", "2025-01-01"), page("G-EUYF tall.jpg", "2025-02-02", 1000)).joinToString()}]}}"""
        val f = Photos.parse(json, "G-EUYF", "Airbus A320")!!
        assertEquals("https://t/2022-01-01", f.url); assertEquals("Photo: Ann & Bo, CC BY 2.0, Wikimedia Commons", f.credit)
        assertNull(Photos.parse("""{"batchcomplete":true}""", "G-EUYF", null))
        assertTrue(Photos.otherAircraft("Cessna 172", "Morris Air Boeing 737-3A4; N677AA"))
        assertTrue(Photos.otherAircraft("Boeing 787-8", "Boeing 737 N1"))
        assertFalse(Photos.otherAircraft("Airbus A321neo", "Airbus A321-251NX, G-NEOS"))
        assertFalse(Photos.otherAircraft("Airbus A350-900", "B-18901 (30008404506).jpg"))
    }
}
