package tv.overhead.data

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import tv.overhead.model.LatLon
import tv.overhead.model.Types
import java.util.TimeZone

/**
 * How often one airframe has come by. [lastAt] is when it was last heard in the air, [landed]
 * whether it has been heard on the ground since, and [counted] whether this flight is in [count] yet.
 */
data class Seen(val count: Int, val lastAt: Long, val callsign: String?, val landed: Boolean, val counted: Boolean) {
    companion object {
        private const val MINUTE = 60_000L
        /** Too short to land, turn round and leave, so always the same flight. */
        const val TURNAROUND = 20 * MINUTE
        /** Longer than a touch-and-go, when we heard it on the ground. */
        const val STOP = 10 * MINUTE
        /** Nothing stays in the area unheard for this long. Catches a daily flight with one callsign. */
        const val LONG = 240 * MINUTE

        /**
         * The record after hearing an aircraft in the air. Losing the signal and finding it again is the
         * same flight. It is a new one only if the aircraft was heard to land and stayed down a while,
         * came back after a turnaround's time under another callsign, or was gone for hours.
         */
        fun heard(old: Seen?, now: Long, callsign: String?, inRange: Boolean): Seen {
            val gap = if (old == null) 0 else now - old.lastAt
            // Callsigns often arrive a little after the position. Wait for it rather than guess.
            if (old != null && callsign == null && old.callsign != null && !old.landed && gap in TURNAROUND until LONG) return old
            val newFlight = old == null || gap >= LONG || (old.landed && gap >= STOP) ||
                (gap >= TURNAROUND && callsign != null && old.callsign != null && callsign != old.callsign)
            val counted = !newFlight && old!!.counted
            return Seen(
                count = (old?.count ?: 0) + if (inRange && !counted) 1 else 0,
                lastAt = now,
                callsign = callsign ?: if (newFlight) null else old!!.callsign,
                landed = false,
                counted = counted || inRange,
            )
        }
    }
}

/** What is known about an airframe besides its counts. */
private data class About(val registration: String?, val type: String?)

/**
 * Remembers every airframe by its transponder address, and each counted flight, across restarts.
 * The app and the screensaver share the one from [of], or each would count the same flight.
 */
class SeenLog(context: Context, name: String? = "seen.db") {
    private val helper = object : SQLiteOpenHelper(context, name, null, 3) {
        override fun onCreate(db: SQLiteDatabase) {
            db.execSQL("CREATE TABLE seen (hex TEXT PRIMARY KEY, count INTEGER, lastAt INTEGER, callsign TEXT, landed INTEGER, counted INTEGER) WITHOUT ROWID")
            onUpgrade(db, 1, 3)
        }
        override fun onUpgrade(db: SQLiteDatabase, from: Int, to: Int) {
            if (from < 2) {
                db.execSQL("ALTER TABLE seen ADD COLUMN registration TEXT")
                db.execSQL("ALTER TABLE seen ADD COLUMN type TEXT")
                db.execSQL("CREATE TABLE flights (id INTEGER PRIMARY KEY, at INTEGER, hex TEXT, callsign TEXT)")
                db.execSQL("CREATE INDEX flightsAt ON flights (at)")
            }
            // Where it was when it came closest.
            if (from < 3) for (c in listOf("distance REAL", "bearing REAL", "altitude INTEGER", "speed REAL", "track REAL", "lat REAL", "lon REAL")) db.execSQL("ALTER TABLE flights ADD COLUMN $c")
        }
    }
    private val all = HashMap<String, Seen>()
    private val about = HashMap<String, About>()
    private val saved = HashMap<String, Long>()
    /** Flights written down before their callsign was known. */
    private val unnamed = HashMap<String, Long>()
    /** The flight that each aircraft is on now: its line in the table, and how close it has come. */
    private class Current(var id: Long?, var pass: Pass?)
    private val current = HashMap<String, Current>()
    private val closer = LinkedHashSet<String>()
    private var closerSavedAt = 0L
    private var loaded = false

    /** An aircraft as seen from here: metres away along the ground, the direction to look, and how it was flying. */
    class Pass(val distance: Double, val bearing: Double, val altitudeFt: Int?, val speedKt: Double?, val track: Double?, val position: LatLon)

    class Heard(val hex: String, val callsign: String?, val inRange: Boolean, val registration: String? = null, val type: String? = null, val pass: Pass? = null)

    /** Takes in one update and returns the counts for the aircraft in it. */
    @Synchronized
    fun record(airborne: List<Heard>, grounded: Collection<String>, now: Long): Map<String, Int> {
        load(now)
        val changed = LinkedHashSet<String>()
        val flights = ArrayList<Heard>()
        val named = ArrayList<Heard>()
        val counts = HashMap<String, Int>()
        for (hex in grounded) {
            val old = all[hex] ?: continue
            if (!old.landed) { all[hex] = old.copy(landed = true); changed += hex }
        }
        for (a in airborne) {
            if (!lasting(a.hex)) continue
            val old = all[a.hex]
            val new = Seen.heard(old, now, a.callsign, a.inRange)
            all[a.hex] = new
            if (new.count > 0) counts[a.hex] = new.count
            if (new.count > (old?.count ?: 0)) flights += a else {
                if (a.callsign != null && a.hex in unnamed) named += a
                if (new.counted && a.inRange && a.pass != null) {
                    val c = current.getOrPut(a.hex) { under(a.hex, now) }
                    if (c.id != null && a.pass.distance < (c.pass?.distance ?: Double.MAX_VALUE)) { c.pass = a.pass; closer += a.hex }
                }
            }
            val was = about[a.hex]
            val known = About(a.registration ?: was?.registration, a.type ?: was?.type)
            if (known != was) { about[a.hex] = known; changed += a.hex }
            // Times alone are saved every couple of minutes, to spare the TV's storage.
            val stale = now - (saved[a.hex] ?: 0) > 120_000
            if (old == null || stale && new != old || new.copy(lastAt = old.lastAt) != old) changed += a.hex
        }
        if (changed.isNotEmpty() || named.isNotEmpty() || closer.isNotEmpty() && now - closerSavedAt > 60_000) save(changed, flights, named, now)
        return counts
    }

    /** The flight an aircraft was on when the app last ran. */
    private fun under(hex: String, now: Long): Current =
        helper.readableDatabase.rawQuery("SELECT id, $PASS FROM flights WHERE at > ? AND hex = ? ORDER BY at DESC LIMIT 1", arrayOf((now - DAY).toString(), hex)).use {
            if (it.moveToNext()) Current(it.getLong(0), pass(it, 1)) else Current(null, null)
        }

    private fun pass(c: Cursor, at: Int): Pass? = if (c.isNull(at)) null else Pass(
        c.getDouble(at), c.getDouble(at + 1), if (c.isNull(at + 2)) null else c.getInt(at + 2), if (c.isNull(at + 3)) null else c.getDouble(at + 3),
        if (c.isNull(at + 4)) null else c.getDouble(at + 4), LatLon(c.getDouble(at + 5), c.getDouble(at + 6)),
    )

    private fun ContentValues.put(p: Pass) {
        put("distance", p.distance); put("bearing", p.bearing); put("altitude", p.altitudeFt); put("speed", p.speedKt)
        put("track", p.track); put("lat", p.position.lat); put("lon", p.position.lon)
    }

    private fun load(now: Long) {
        if (loaded) return
        helper.readableDatabase.rawQuery("SELECT hex, count, lastAt, callsign, landed, counted, registration, type FROM seen", null).use {
            while (it.moveToNext()) {
                all[it.getString(0)] = Seen(it.getInt(1), it.getLong(2), it.getString(3), it.getInt(4) == 1, it.getInt(5) == 1)
                about[it.getString(0)] = About(it.getString(6), it.getString(7))
                saved[it.getString(0)] = it.getLong(2)
            }
        }
        // Single flights are kept for a year, which is plenty for the logbook. Counts are kept for good.
        helper.writableDatabase.delete("flights", "at < ?", arrayOf((now - 366 * DAY).toString()))
        loaded = true
    }

    private fun save(changed: Collection<String>, flights: List<Heard>, named: List<Heard>, now: Long) {
        val db = helper.writableDatabase
        db.beginTransaction()
        try {
            for (hex in changed) {
                val s = all.getValue(hex)
                db.insertWithOnConflict("seen", null, ContentValues().apply {
                    put("hex", hex); put("count", s.count); put("lastAt", s.lastAt); put("callsign", s.callsign)
                    put("landed", s.landed); put("counted", s.counted)
                    put("registration", about[hex]?.registration); put("type", about[hex]?.type)
                }, SQLiteDatabase.CONFLICT_REPLACE)
                saved[hex] = s.lastAt
            }
            for (f in flights) {
                val id = db.insert("flights", null, ContentValues().apply { put("at", now); put("hex", f.hex); put("callsign", f.callsign); f.pass?.let { put(it) } })
                current[f.hex] = Current(id, f.pass)
                closer -= f.hex
                if (f.callsign == null) unnamed[f.hex] = id else unnamed.remove(f.hex)
            }
            for (f in named) db.update("flights", ContentValues().apply { put("callsign", f.callsign) }, "id = ?", arrayOf(unnamed.remove(f.hex).toString()))
            for (hex in closer) current[hex]?.let { c -> db.update("flights", ContentValues().apply { put(c.pass!!) }, "id = ?", arrayOf(c.id.toString())) }
            closer.clear()
            closerSavedAt = now
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    /** Everything the logbook shows. Hours and days are those of [zone]. */
    @Synchronized
    fun logbook(now: Long = System.currentTimeMillis(), zone: TimeZone = TimeZone.getDefault()): Logbook {
        load(now)
        if (closer.isNotEmpty()) save(emptyList(), emptyList(), emptyList(), now)
        val counted = all.filterValues { it.count > 0 }
        fun line(hex: String, s: Seen) = Logbook.Airframe(about[hex]?.registration ?: s.callsign ?: hex.uppercase(), about[hex]?.type, s.count)
        val shift = zone.getOffset(now)
        val db = helper.readableDatabase
        val last = db.rows("SELECT s.type, MAX(f.at) FROM flights f JOIN seen s ON s.hex = f.hex WHERE s.type IS NOT NULL GROUP BY 1") { it.getString(0) to it.getLong(1) }.toMap()
        val hours = IntArray(24)
        db.rows("SELECT ((at + $shift) / 3600000) % 24, COUNT(*) FROM flights WHERE at > ? GROUP BY 1", now - 30 * DAY) { hours[it.getInt(0)] = it.getInt(1) }
        val kinds = counted.entries.filter { about[it.key]?.type != null }.groupBy { about[it.key]!!.type!! }
            .map { (type, planes) -> Logbook.Kind(type, planes.sumOf { it.value.count }, last[type] ?: planes.maxOf { it.value.lastAt }) }
        val days = db.rows("SELECT (at + $shift) / $DAY, COUNT(*) FROM flights GROUP BY 1 ORDER BY 2 DESC, 1 DESC") { it.getLong(0) to it.getInt(1) }
        return Logbook(
            flights = counted.values.sumOf { it.count },
            aircraft = counted.size,
            types = kinds.size,
            today = days.firstOrNull { it.first == (now + shift) / DAY }?.second ?: 0,
            // Midday, so that a change of the clocks does not move it to another date.
            busiest = days.firstOrNull()?.let { (day, n) -> day * DAY - shift + DAY / 2 to n },
            hours = hours.toList(),
            visitors = counted.entries.filter { it.value.count > 1 }.sortedWith(compareBy({ -it.value.count }, { -it.value.lastAt })).take(6).map { line(it.key, it.value) },
            commonest = kinds.sortedWith(compareBy({ -it.count }, { -it.lastAt })).take(TYPES),
            rarest = kinds.sortedWith(compareBy({ it.count }, { -it.lastAt })).take(TYPES),
            airlines = db.rows("SELECT substr(callsign, 1, 3), COUNT(*), MAX(at) FROM flights WHERE callsign GLOB '[A-Z][A-Z][A-Z][0-9]*' GROUP BY 1 ORDER BY 2 DESC, 3 DESC LIMIT 6") {
                Logbook.Carrier(it.getString(0), Types.airline(it.getString(0) + "1"), it.getInt(1), it.getLong(2))
            },
            latest = db.rows("SELECT at, hex, callsign FROM flights ORDER BY at DESC, id DESC LIMIT 200") {
                val hex = it.getString(1)
                Logbook.Flight(it.getLong(0), it.getString(2) ?: hex.uppercase(), about[hex]?.registration, about[hex]?.type, all[hex]?.count ?: 1)
            },
        )
    }

    /** The last time an aircraft of a type came by, or null if none has. */
    @Synchronized
    fun lastSight(type: String, now: Long = System.currentTimeMillis()): Logbook.Sight? {
        load(now)
        if (closer.isNotEmpty()) save(emptyList(), emptyList(), emptyList(), now)
        val planes = all.filter { it.value.count > 0 && about[it.key]?.type == type }.ifEmpty { return null }
        fun sight(hex: String, at: Long, callsign: String?, pass: Pass?) =
            Logbook.Sight(type, planes.values.sumOf { it.count }, planes.size, hex, about[hex]?.registration, all[hex]?.count ?: 1, at, callsign, pass)
        return helper.readableDatabase.rows("SELECT f.hex, f.at, f.callsign, ${PASS.split(", ").joinToString { "f.$it" }} FROM flights f JOIN seen s ON s.hex = f.hex WHERE s.type = ? ORDER BY f.at DESC, f.id DESC LIMIT 1", type) {
            sight(it.getString(0), it.getLong(1), it.getString(2), pass(it, 3))
        }.firstOrNull() ?: planes.maxBy { it.value.lastAt }.let { (hex, s) -> sight(hex, s.lastAt, s.callsign, null) }
    }

    private fun <T> SQLiteDatabase.rows(sql: String, vararg args: Any, read: (Cursor) -> T) =
        rawQuery(sql, args.map { it.toString() }.toTypedArray()).use { c -> buildList { while (c.moveToNext()) add(read(c)) } }

    companion object {
        private const val PASS = "distance, bearing, altitude, speed, track, lat, lon"
        /** How many of the most common and of the rarest types the logbook lists. */
        const val TYPES = 20
        private const val DAY = 86_400_000L
        @Volatile private var shared: SeenLog? = null
        fun of(context: Context) = shared ?: synchronized(this) { shared ?: SeenLog(context.applicationContext).also { shared = it } }

        private val address = Regex("[0-9a-f]{6}")
        /** Addresses starting with ~ are made up by receivers and do not belong to one airframe. */
        fun lasting(hex: String) = address.matches(hex)
    }
}

/** What the app has seen from here, summed up. [busiest] is a time on that day, and how many flights. */
data class Logbook(
    val flights: Int, val aircraft: Int, val types: Int, val today: Int, val busiest: Pair<Long, Int>?, val hours: List<Int>,
    val visitors: List<Airframe>, val commonest: List<Kind>, val rarest: List<Kind>, val airlines: List<Carrier>, val latest: List<Flight>,
) {
    class Airframe(val name: String, val type: String?, val count: Int)
    class Kind(val type: String, val count: Int, val lastAt: Long)
    /** An airline by its radio code. [name] is null until it is looked up. */
    data class Carrier(val code: String, val name: String?, val count: Int, val lastAt: Long)
    /** The last flight by an aircraft of a type: how often the type came, by how many aircraft, and this one. */
    class Sight(val type: String, val count: Int, val planes: Int, val hex: String, val registration: String?, val seen: Int, val at: Long, val callsign: String?, val pass: SeenLog.Pass?)
    /** [seen] is how often this airframe has been seen up to now. */
    class Flight(val at: Long, val name: String, val registration: String?, val type: String?, val seen: Int)

    companion object {
        fun typeName(type: String?) = if (type == null) "Type not known" else Types.name(type) ?: type
    }
}

fun seenPhrase(count: Int) = when (count) { 1 -> "First time"; 2 -> "Twice"; else -> "$count times" }
