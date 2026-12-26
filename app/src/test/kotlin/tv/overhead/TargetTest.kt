package tv.overhead

import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import tv.overhead.data.Feeds

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class TargetTest {
    private fun target(alt: Int, rate: Int?, set: Int?) = Feeds.parse(
        """{"ac":[{"hex":"407959","lat":51.5,"lon":-0.1,"alt_baro":$alt,"seen_pos":1${rate?.let { ""","baro_rate":$it""" } ?: ""}${set?.let { ""","nav_altitude_mcp":$it""" } ?: ""}}]}""", 0,
    ).single().targetFt

    @Test fun showsOnlyATargetThatLiesAhead() {
        assertEquals(37_000, target(35_125, 704, 36_992)); assertEquals(13_000, target(18_275, -1344, 12_992))
        assertNull(target(2_400, -1088, 3_008)) // set for a missed approach
        assertNull(target(9_000, 1500, 5_008)); assertNull(target(9_000, 64, 12_000)); assertNull(target(9_000, null, 12_000)); assertNull(target(4_600, 512, null))
        assertNull(target(36_980, 500, 36_992))
    }
}
