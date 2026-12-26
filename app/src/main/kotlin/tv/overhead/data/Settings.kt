package tv.overhead.data

import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import tv.overhead.model.LatLon
import java.util.Locale
import kotlin.math.roundToInt

enum class Mode(val title: String) { RADAR("Radar"), MAP("Map"), SKY("Sky"), SPOTLIGHT("Spotlight"), BOARD("Board") }

enum class Units(val title: String, val unit: String, val metres: Double, val ranges: List<Int>) {
    AVIATION("Feet, knots, nautical miles", "nm", 1852.0, listOf(5, 10, 25, 50, 100)),
    METRIC("Metres, km/h, kilometres", "km", 1000.0, listOf(10, 20, 50, 100, 200)),
    IMPERIAL("Feet, mph, miles", "mi", 1609.344, listOf(5, 10, 25, 50, 100));

    fun distance(m: Double): String {
        val v = m / metres
        return if (v < 9.95) String.format(Locale.US, "%.1f %s", v, unit) else "${v.roundToInt()} $unit"
    }

    fun altitude(ft: Int?): String = when {
        ft == null -> "–"
        this == METRIC -> group((ft * 0.3048 / 10).roundToInt() * 10) + " m"
        else -> group(ft) + " ft"
    }

    fun speed(kt: Double?): String = when {
        kt == null -> "–"
        this == METRIC -> "${(kt * 1.852).roundToInt()} km/h"
        this == IMPERIAL -> "${(kt * 1.150779).roundToInt()} mph"
        else -> "${kt.roundToInt()} kt"
    }

    private fun group(n: Int) = String.format(Locale.US, "%,d", n)
}

data class Prefs(
    val mode: Mode = Mode.RADAR,
    val place: Place? = null,
    val demo: Boolean = false,
    val units: Units = Units.AVIATION,
    val rangeIndex: Int = 2,
    /** Compass direction the viewer faces when watching the TV, or null if not given. */
    val facing: Int? = null,
    val radarFacingUp: Boolean = false,
    val rotateMinutes: Int = 0,
) {
    val home: Place get() = place ?: Demo.PLACE
    val ready get() = place != null || demo
    val rangeMetres get() = units.ranges[rangeIndex] * units.metres
    val rangeLabel get() = "${units.ranges[rangeIndex]} ${units.unit}"
    val radarUp get() = if (radarFacingUp) (facing ?: 0) else 0
}

class Settings(private val store: SharedPreferences) {
    private val state = MutableStateFlow(load())
    val prefs: StateFlow<Prefs> = state

    fun update(change: (Prefs) -> Prefs) {
        val p = change(state.value)
        state.value = p
        store.edit().apply {
            putString("mode", p.mode.name)
            putString("units", p.units.name)
            putBoolean("demo", p.demo)
            putInt("range", p.rangeIndex)
            putInt("facing", p.facing ?: -1)
            putBoolean("facingUp", p.radarFacingUp)
            putInt("rotate", p.rotateMinutes)
            p.place?.let {
                putString("place", it.name)
                putString("placeDetail", it.detail)
                putString("lat", it.position.lat.toString())
                putString("lon", it.position.lon.toString())
                putString("elevation", it.elevation.toString())
            }
        }.apply()
    }

    private fun load(): Prefs {
        val d = Prefs()
        val lat = store.getString("lat", null)?.toDoubleOrNull()
        val lon = store.getString("lon", null)?.toDoubleOrNull()
        return Prefs(
            mode = Mode.entries.find { it.name == store.getString("mode", null) } ?: d.mode,
            units = Units.entries.find { it.name == store.getString("units", null) } ?: defaultUnits(),
            demo = store.getBoolean("demo", false),
            rangeIndex = store.getInt("range", d.rangeIndex).coerceIn(0, 4),
            facing = store.getInt("facing", -1).takeIf { it in 0..359 },
            radarFacingUp = store.getBoolean("facingUp", false),
            rotateMinutes = store.getInt("rotate", 0),
            place = if (lat == null || lon == null) null else Place(
                store.getString("place", null) ?: "Home",
                store.getString("placeDetail", null) ?: "",
                LatLon(lat, lon),
                store.getString("elevation", null)?.toDoubleOrNull() ?: 0.0,
            ),
        )
    }

    private fun defaultUnits() = when (Locale.getDefault().country) {
        "US", "GB", "LR", "MM" -> Units.IMPERIAL
        else -> Units.METRIC
    }
}
