package tv.overhead.data

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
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
    private val helper = object : SQLiteOpenHelper(context, name, null, 2) {
        override fun onCreate(db: SQLiteDatabase) {
            db.execSQL("CREATE TABLE seen (hex TEXT PRIMARY KEY, count INTEGER, lastAt INTEGER, callsign TEXT, landed INTEGER, counted INTEGER) WITHOUT ROWID")
            onUpgrade(db, 1, 2)
        }
        override fun onUpgrade(db: SQLiteDatabase, from: Int, to: Int) {
            db.execSQL("ALTER TABLE seen ADD COLUMN registration TEXT")
            db.execSQL("ALTER TABLE seen ADD COLUMN type TEXT")
            db.execSQL("CREATE TABLE flights (id INTEGER PRIMARY KEY, at INTEGER, hex TEXT, callsign TEXT)")
            db.execSQL("CREATE INDEX flightsAt ON flights (at)")
        }
    }
    private val all = HashMap<String, Seen>()
    private val about = HashMap<String, About>()
    private val saved = HashMap<String, Long>()
    /** Flights written down before their callsign was known. */
    private val unnamed = HashMap<String, Long>()
    private var loaded = false

    class Heard(val hex: String, val callsign: String?, val inRange: Boolean, val registration: String? = null, val type: String? = null)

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
            if (new.count > (old?.count ?: 0)) flights += a else if (a.callsign != null && a.hex in unnamed) named += a
            val was = about[a.hex]
            val known = About(a.registration ?: was?.registration, a.type ?: was?.type)
            if (known != was) { about[a.hex] = known; changed += a.hex }
            // Times alone are saved every couple of minutes, to spare the TV's storage.
            val stale = now - (saved[a.hex] ?: 0) > 120_000
            if (old == null || stale && new != old || new.copy(lastAt = old.lastAt) != old) changed += a.hex
        }
        if (changed.isNotEmpty() || named.isNotEmpty()) save(changed, flights, named, now)
        return counts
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
                val id = db.insert("flights", null, ContentValues().apply { put("at", now); put("hex", f.hex); put("callsign", f.callsign) })
                if (f.callsign == null) unnamed[f.hex] = id else unnamed.remove(f.hex)
            }
            for (f in named) db.update("flights", ContentValues().apply { put("callsign", f.callsign) }, "id = ?", arrayOf(unnamed.remove(f.hex).toString()))
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    /** Everything the logbook shows. Hours and days are those of [zone]. */
    @Synchronized
    fun logbook(now: Long = System.currentTimeMillis(), zone: TimeZone = TimeZone.getDefault()): Logbook {
        load(now)
        val counted = all.filterValues { it.count > 0 }
        fun line(hex: String, s: Seen) = Logbook.Airframe(about[hex]?.registration ?: s.callsign ?: hex.uppercase(), about[hex]?.type, s.count)
        val shift = zone.getOffset(now)
        val db = helper.readableDatabase
        fun <T> rows(sql: String, vararg args: Any, read: (android.database.Cursor) -> T) =
            db.rawQuery(sql, args.map { it.toString() }.toTypedArray()).use { c -> buildList { while (c.moveToNext()) add(read(c)) } }
        val hours = IntArray(24)
        rows("SELECT ((at + $shift) / 3600000) % 24, COUNT(*) FROM flights WHERE at > ? GROUP BY 1", now - 30 * DAY) { hours[it.getInt(0)] = it.getInt(1) }
        val kinds = counted.entries.filter { about[it.key]?.type != null }.groupBy { about[it.key]!!.type!! }
            .map { (type, planes) -> Logbook.Kind(type, planes.sumOf { it.value.count }, planes.maxOf { it.value.lastAt }) }
        val days = rows("SELECT (at + $shift) / $DAY, COUNT(*) FROM flights GROUP BY 1 ORDER BY 2 DESC, 1 DESC") { it.getLong(0) to it.getInt(1) }
        return Logbook(
            flights = counted.values.sumOf { it.count },
            aircraft = counted.size,
            types = kinds.size,
            today = days.firstOrNull { it.first == (now + shift) / DAY }?.second ?: 0,
            // Midday, so that a change of the clocks does not move it to another date.
            busiest = days.firstOrNull()?.let { (day, n) -> day * DAY - shift + DAY / 2 to n },
            hours = hours.toList(),
            visitors = counted.entries.filter { it.value.count > 1 }.sortedWith(compareBy({ -it.value.count }, { -it.value.lastAt })).take(6).map { line(it.key, it.value) },
            commonest = kinds.sortedWith(compareBy({ -it.count }, { -it.lastAt })).take(12),
            rarest = kinds.sortedWith(compareBy({ it.count }, { -it.lastAt })).take(12),
            latest = rows("SELECT at, hex, callsign FROM flights ORDER BY at DESC, id DESC LIMIT 200") {
                val hex = it.getString(1)
                Logbook.Flight(it.getLong(0), it.getString(2) ?: hex.uppercase(), about[hex]?.registration, about[hex]?.type, all[hex]?.count ?: 1)
            },
        )
    }

    companion object {
        private const val DAY = 86_400_000L
        @Volatile private var shared: SeenLog? = null
        fun of(context: Context) = shared ?: synchronized(this) { shared ?: SeenLog(context.applicationContext).also { shared = it } }

        private val address = Regex("[0-9a-f]{6}")
        /** Addresses starting with ~ are made up by receivers and do not belong to one airframe. */
        fun lasting(hex: String) = address.matches(hex)
    }
}

/** What the app has seen from here, summed up. [busiest] is a time on that day, and how many flights. */
class Logbook(
    val flights: Int, val aircraft: Int, val types: Int, val today: Int, val busiest: Pair<Long, Int>?, val hours: List<Int>,
    val visitors: List<Airframe>, val commonest: List<Kind>, val rarest: List<Kind>, val latest: List<Flight>,
) {
    class Airframe(val name: String, val type: String?, val count: Int)
    class Kind(val type: String, val count: Int, val lastAt: Long)
    /** [seen] is how often this airframe has been seen up to now. */
    class Flight(val at: Long, val name: String, val registration: String?, val type: String?, val seen: Int)

    companion object {
        fun typeName(type: String?) = if (type == null) "Type not known" else Types.name(type) ?: type
    }
}

fun seenPhrase(count: Int) = when (count) { 1 -> "First time"; 2 -> "Twice"; else -> "$count times" }
