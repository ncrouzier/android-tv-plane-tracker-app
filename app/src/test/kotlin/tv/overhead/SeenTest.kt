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


}
