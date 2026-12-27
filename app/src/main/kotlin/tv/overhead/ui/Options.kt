package tv.overhead.ui

import tv.overhead.data.*
import tv.overhead.model.Geo

enum class Page(val title: String) {
    MAIN("Menu"), COLOURS("Colors"), MAP("Map and radar"), AIRCRAFT("Aircraft"), UNITS("Units"), ROTATION("Automatic display"), GENERAL("General")
}

/** One line of the menu. Left and right [change] it; OK does [open], which for a [page] goes there. */
class MenuItem(val name: String, val value: String, val change: ((Int) -> Unit)?, val page: Page? = null, val open: (() -> Unit)? = null)

private typealias Update = ((Prefs) -> Prefs) -> Unit

private fun <T> cycle(list: List<T>, current: T, by: Int) = list[Math.floorMod(list.indexOf(current) + by, list.size)]
private fun onOff(on: Boolean) = if (on) "On" else "Off"
private fun toggle(name: String, on: Boolean, update: Update, flip: (Prefs) -> Prefs) = MenuItem(name, onOff(on), { update(flip) })

private fun zoomText(z: Double) = when {
    z < 1 -> "Wider than your range"
    z == 1.0 -> "Fits your range"
    else -> (if (z % 1 == 0.0) "${z.toInt()}" else "$z") + "× closer"
}

private fun setText(u: Units?) = u?.title ?: "Your own mix"

fun mainMenu(p: Prefs, update: Update, find: () -> Unit = {}, logbook: () -> Unit = {}, go: (Page) -> Unit): List<MenuItem> {
    fun link(page: Page, value: String) = MenuItem(page.title, value, null, page) { go(page) }
    return listOf(
        MenuItem("Display", p.mode.title, { d -> update { it.copy(mode = cycle(Mode.entries, it.mode, d)) } }),
        MenuItem("Range", p.rangeLabel, { d -> update { it.copy(rangeIndex = (it.rangeIndex + d).coerceIn(0, 4)) } }),
        MenuItem("Find a flight", "Anywhere in the world", null, open = find),
        MenuItem("Logbook", "What has flown over here", null, open = logbook),
        link(Page.COLOURS, p.theme.title),
        link(Page.MAP, "Zoom, map style, info box, radar"),
        link(Page.AIRCRAFT, if (p.filtered) "Showing some aircraft only" else "Pictures, labels, trails, which to show"),
        link(Page.UNITS, setText(p.unitSet)),
        link(Page.ROTATION, if (p.rotateMinutes == 0) "Off" else rotateText(p.rotateMinutes)),
        link(Page.GENERAL, "Location, clock, screensaver, reset"),
    )
}

private fun rotateText(m: Int) = when (m) { 0 -> "Off"; 1 -> "Every minute"; else -> "Every $m minutes" }

fun pageItems(page: Page, p: Prefs, update: Update): List<MenuItem> = when (page) {
    Page.COLOURS -> listOf(
        MenuItem("Color theme", p.theme.title, { d -> update { it.copy(theme = cycle(Theme.entries, it.theme, d)) } }),
        toggle("Dim the screen after dark", p.dimAfterDark, update) { it.copy(dimAfterDark = !it.dimAfterDark) },
    )
    // Map settings bring up the map, so that you can see what they do.
    Page.MAP -> listOfNotNull(
        MenuItem("Map zoom", zoomText(p.mapZoom), { d -> update { it.copy(mode = Mode.MAP, zoomIndex = (it.zoomIndex + d).coerceIn(Prefs.ZOOMS.indices)) } }),
        MenuItem("Map style", p.mapStyle.title, { d -> update { it.copy(mode = Mode.MAP, mapStyle = cycle(MapStyle.entries, it.mapStyle, d)) } }),
        MenuItem("Info box on the map", p.mapBox.title, { d -> update { it.copy(mode = Mode.MAP, mapBox = cycle(MapBox.entries, it.mapBox, d)) } }),
        if (p.mapBox == MapBox.NONE) null
        else MenuItem("Size of the info box", p.boxSize.title, { d -> update { it.copy(mode = Mode.MAP, boxSize = BoxSize.entries[(it.boxSize.ordinal + d).coerceIn(BoxSize.entries.indices)]) } }),
        toggle("Radar sweep", p.sweep, update) { it.copy(sweep = !it.sweep) },
        toggle("Airports on the radar", p.airports, update) { it.copy(airports = !it.airports) },
        toggle("Other aircraft around a whole flight", p.others, update) { it.copy(others = !it.others) },
        MenuItem(
            "Direction you face when watching", p.facing?.let { Geo.compassName(it.toDouble()).replaceFirstChar(Char::uppercase) } ?: "Not set",
            { d -> update { it.copy(facing = cycle(listOf<Int?>(null) + (0 until 360 step 45), it.facing, d)) } },
        ),
        if (p.facing == null) null else MenuItem("Top of the radar", if (p.radarFacingUp) "The way you face" else "North", { update { it.copy(radarFacingUp = !it.radarFacingUp) } }),
    )
    Page.AIRCRAFT -> listOf(
        MenuItem("Show", p.traffic.title, { d -> update { it.copy(traffic = cycle(Traffic.entries, it.traffic, d)) } }),
        MenuItem(
            "Hide aircraft below", if (p.minAltitudeFt == 0) "Off" else p.measures.altitude(p.minAltitudeFt),
            { d -> update { it.copy(minAltitudeFt = cycle(Prefs.MIN_ALTITUDES, it.minAltitudeFt, d)) } },
        ),
        MenuItem("Labels", p.labels.title, { d -> update { it.copy(labels = cycle(LabelStyle.entries, it.labels, d)) } }),
        MenuItem(
            "Size of aircraft and labels", listOf("Normal", "Large", "Extra large")[p.labelSize],
            { d -> update { it.copy(labelSize = cycle(Prefs.LABEL_SCALES.indices.toList(), it.labelSize, d)) } },
        ),
        MenuItem("Pictures", p.pictures.title, { d -> update { it.copy(pictures = cycle(Pictures.entries, it.pictures, d)) } }),
        toggle("Trails", p.trails, update) { it.copy(trails = !it.trails) },
    )
    Page.UNITS -> listOf(
        MenuItem("All units", setText(p.unitSet), { d -> update { it.with(it.unitSet?.let { s -> cycle(Units.entries, s, d) } ?: it.units) } }),
        MenuItem("Altitude", if (p.altitudeUnits == Units.METRIC) "Meters" else "Feet", { update { it.copy(altitudeUnits = if (it.altitudeUnits == Units.METRIC) Units.AVIATION else Units.METRIC) } }),
        MenuItem("Speed", when (p.speedUnits) { Units.AVIATION -> "Knots"; Units.METRIC -> "km/h"; Units.IMPERIAL -> "mph" }, { d -> update { it.copy(speedUnits = cycle(Units.entries, it.speedUnits, d)) } }),
        MenuItem("Distance and range", when (p.units) { Units.AVIATION -> "Nautical miles"; Units.METRIC -> "Kilometers"; Units.IMPERIAL -> "Miles" }, { d -> update { it.copy(units = cycle(Units.entries, it.units, d)) } }),
    )
    Page.ROTATION -> listOf(
        MenuItem("Change display automatically", rotateText(p.rotateMinutes), { d -> update { it.copy(rotateMinutes = cycle(listOf(0, 1, 5, 15), it.rotateMinutes, d)) } }),
    ) + Mode.entries.map { m ->
        toggle("Include ${m.title}", m in p.rotateThrough, update) { it.copy(rotateThrough = if (m in it.rotateThrough) it.rotateThrough - m else it.rotateThrough + m) }
    }
    Page.GENERAL -> listOf(
        MenuItem("Clock", p.clock.title, { d -> update { it.copy(clock = cycle(Clock.entries, it.clock, d)) } }),
    )
    Page.MAIN -> emptyList()
}

fun generalItems(p: Prefs, update: Update, changePlace: () -> Unit, resetting: Boolean, screensaver: () -> Unit = {}, reset: () -> Unit) = listOfNotNull(
    MenuItem("Location", p.place?.name ?: "Not set", null, open = changePlace),
    MenuItem("Screensaver shows", p.saver.title, { d -> update { it.copy(saver = cycle(Saver.entries, it.saver, d)) } }),
    MenuItem("Use Overhead as the screensaver", "Opens this TV’s screensaver settings", null, open = screensaver),
    if (p.place == null) null else toggle("Demo traffic", p.demo, update) { it.copy(demo = !it.demo) },
    MenuItem("Reset all options", if (resetting) "Press OK again to reset" else "Keeps your location and flight counts", null, open = reset),
)
