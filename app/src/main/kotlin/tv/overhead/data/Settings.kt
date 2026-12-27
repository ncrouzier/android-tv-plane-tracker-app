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
    METRIC("Meters, km/h, kilometers", "km", 1000.0, listOf(10, 20, 50, 100, 200)),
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

/** The three kinds of figure can each have their own units. */
class Measures(private val distance: Units, private val altitude: Units, private val speed: Units) {
    fun distance(m: Double) = distance.distance(m)
    fun altitude(ft: Int?) = altitude.altitude(ft)
    fun speed(kt: Double?) = speed.speed(kt)
}

enum class Theme(val title: String) {
    COCKPIT("Cockpit"), CONTRAST("High contrast"), BLUE("Blueprint"), AMBER("Amber"), GREEN("Radar green"), RED("Night red")
}

enum class MapStyle(val title: String) { DARK("Dark"), COLOUR("Color"), NONE("No map, aircraft only") }

/** Where the box about the highlighted aircraft goes on the map. */
enum class MapBox(val title: String) {
    BOTTOM_LEFT("Bottom left"), TOP_LEFT("Top left"), TOP_RIGHT("Top right"), BOTTOM_RIGHT("Bottom right"), NONE("Hidden");

    val top get() = this == TOP_LEFT || this == TOP_RIGHT
    val right get() = this == TOP_RIGHT || this == BOTTOM_RIGHT
}

/** [scale] is relative to how big the box was before it could be changed. */
enum class BoxSize(val title: String, val scale: Float) { SMALL("Small", 0.72f), MEDIUM("Medium", 0.86f), LARGE("Large", 1f), EXTRA("Extra large", 1.2f) }

enum class LabelStyle(val title: String) { FULL("Flight and altitude"), NAME("Flight only"), NONE("Highlighted aircraft only") }

enum class Traffic(val title: String) { ALL("Everything"), AIRLINES("Airlines only"), OTHER("Everything except airlines"), MILITARY("Military only") }

enum class Pictures(val title: String) { ALL("Photos, or drawings if none"), PHOTOS("Photos only"), DRAWINGS("Drawings only"), NONE("Off") }

/** What the screensaver shows: always one display, or [mode] null for the ones that depend. */
enum class Saver(val title: String, val mode: Mode?) {
    LAST("The display you used last", null), CHANGING("A different display every few minutes", null),
    RADAR("Radar", Mode.RADAR), MAP("Map", Mode.MAP), SKY("Sky", Mode.SKY), SPOTLIGHT("Spotlight", Mode.SPOTLIGHT), BOARD("Board", Mode.BOARD)
}

enum class Clock(val title: String) { AUTO("Same as this TV"), H12("12-hour"), H24("24-hour") }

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
    val rotateThrough: Set<Mode> = Mode.entries.toSet(),
    val altitudeUnits: Units = units,
    val speedUnits: Units = units,
    val theme: Theme = Theme.COCKPIT,
    val dimAfterDark: Boolean = false,
    val clock: Clock = Clock.AUTO,
    val zoomIndex: Int = 1,
    val mapStyle: MapStyle = MapStyle.DARK,
    val mapBox: MapBox = MapBox.BOTTOM_LEFT,
    val boxSize: BoxSize = BoxSize.MEDIUM,
    val sweep: Boolean = true,
    val airports: Boolean = true,
    /** All the other aircraft on the map of a whole flight. */
    val others: Boolean = false,
    val trails: Boolean = true,
    val labels: LabelStyle = LabelStyle.FULL,
    val labelSize: Int = 0,
    val traffic: Traffic = Traffic.ALL,
    val minAltitudeFt: Int = 0,
    val pictures: Pictures = Pictures.ALL,
    val saver: Saver = Saver.LAST,
) {
    val measures get() = Measures(units, altitudeUnits, speedUnits)
    /** The ready-made set that these units match, or null for a mixture. */
    val unitSet get() = units.takeIf { it == speedUnits && (it == Units.METRIC) == (altitudeUnits == Units.METRIC) }
    /** How much closer the map is than one that just fits the range. */
    val mapZoom get() = ZOOMS[zoomIndex]
    val labelScale get() = LABEL_SCALES[labelSize]
    val filtered get() = traffic != Traffic.ALL || minAltitudeFt > 0

    fun with(set: Units) = copy(units = set, altitudeUnits = set, speedUnits = set)

    /** The display to change to by itself, or null to stay. */
    fun nextInRotation(): Mode? = (1 until Mode.entries.size)
        .map { Mode.entries[(mode.ordinal + it) % Mode.entries.size] }.firstOrNull { it in rotateThrough }

    /** The settings to run the screensaver with. */
    fun asScreensaver() = copy(
        mode = saver.mode ?: mode,
        rotateMinutes = when (saver) { Saver.LAST -> rotateMinutes; Saver.CHANGING -> if (rotateMinutes > 0) rotateMinutes else 5; else -> 0 },
    )

    /** Back to how the app came, without forgetting where the TV is. */
    fun reset(units: Units) = Prefs(mode = mode, place = place, demo = demo).with(units)

    val home: Place get() = place ?: Demo.PLACE
    val ready get() = place != null || demo
    val rangeMetres get() = units.ranges[rangeIndex] * units.metres
    val rangeLabel get() = "${units.ranges[rangeIndex]} ${units.unit}"
    val radarUp get() = if (radarFacingUp) (facing ?: 0) else 0

    companion object {
        val ZOOMS = listOf(0.5, 1.0, 1.5, 2.0, 3.0, 4.0, 8.0)
        val LABEL_SCALES = listOf(1f, 1.3f, 1.6f)
        val MIN_ALTITUDES = listOf(0, 1_000, 5_000, 10_000, 20_000)
    }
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
            putString("rotateThrough", p.rotateThrough.joinToString(",") { it.name })
            putString("altitudeUnits", p.altitudeUnits.name)
            putString("speedUnits", p.speedUnits.name)
            putString("theme", p.theme.name)
            putBoolean("dim", p.dimAfterDark)
            putString("clock", p.clock.name)
            putInt("zoom", p.zoomIndex)
            putString("mapStyle", p.mapStyle.name)
            putString("mapBox", p.mapBox.name)
            putString("boxSize", p.boxSize.name)
            putBoolean("sweep", p.sweep)
            putBoolean("airports", p.airports)
            putBoolean("aroundFlight", p.others)
            putBoolean("trails", p.trails)
            putString("labels", p.labels.name)
            putInt("labelSize", p.labelSize)
            putString("traffic", p.traffic.name)
            putInt("minAltitude", p.minAltitudeFt)
            putString("pictures", p.pictures.name)
            putString("saver", p.saver.name)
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
        val units = named("units", defaultUnits())
        return Prefs(
            mode = named("mode", d.mode),
            units = units,
            altitudeUnits = named("altitudeUnits", units),
            speedUnits = named("speedUnits", units),
            rotateThrough = store.getString("rotateThrough", null)?.split(',')?.mapNotNull { n -> Mode.entries.find { it.name == n } }?.toSet() ?: d.rotateThrough,
            theme = named("theme", d.theme),
            dimAfterDark = store.getBoolean("dim", d.dimAfterDark),
            clock = named("clock", d.clock),
            zoomIndex = store.getInt("zoom", d.zoomIndex).coerceIn(Prefs.ZOOMS.indices),
            mapStyle = named("mapStyle", d.mapStyle),
            // Up to version 1.0.9 it could only be switched off.
            mapBox = named("mapBox", if (store.getBoolean("mapDetails", true)) d.mapBox else MapBox.NONE),
            boxSize = named("boxSize", d.boxSize),
            sweep = store.getBoolean("sweep", d.sweep),
            airports = store.getBoolean("airports", d.airports),
            // Not "others", which 1.0.18 saved as on without being asked.
            others = store.getBoolean("aroundFlight", d.others),
            trails = store.getBoolean("trails", d.trails),
            labels = named("labels", d.labels),
            labelSize = store.getInt("labelSize", d.labelSize).coerceIn(Prefs.LABEL_SCALES.indices),
            traffic = named("traffic", d.traffic),
            pictures = named("pictures", d.pictures),
            saver = named("saver", d.saver),
            minAltitudeFt = store.getInt("minAltitude", d.minAltitudeFt),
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

    private inline fun <reified T : Enum<T>> named(key: String, otherwise: T): T =
        store.getString(key, null)?.let { n -> enumValues<T>().find { it.name == n } } ?: otherwise

    companion object {
        /** What people in this TV's country are used to. */
        fun defaultUnits() = when (Locale.getDefault().country) {
            "US", "GB", "LR", "MM" -> Units.IMPERIAL
            else -> Units.METRIC
        }
    }
}
