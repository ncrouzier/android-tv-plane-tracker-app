package tv.overhead.data

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper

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

/** Remembers every airframe by its transponder address, across restarts. Use from one thread at a time. */
class SeenLog(context: Context, name: String? = "seen.db") {
    private val helper = object : SQLiteOpenHelper(context, name, null, 1) {
        override fun onCreate(db: SQLiteDatabase) = db.execSQL(
            "CREATE TABLE seen (hex TEXT PRIMARY KEY, count INTEGER, lastAt INTEGER, callsign TEXT, landed INTEGER, counted INTEGER) WITHOUT ROWID",
        )
        override fun onUpgrade(db: SQLiteDatabase, from: Int, to: Int) = Unit
    }
    private val all = HashMap<String, Seen>()
    private val saved = HashMap<String, Long>()
    private var loaded = false

    class Heard(val hex: String, val callsign: String?, val inRange: Boolean)

    /** Takes in one update and returns the counts for the aircraft in it. */
    fun record(airborne: List<Heard>, grounded: Collection<String>, now: Long): Map<String, Int> {
        load()
        val changed = ArrayList<String>()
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
            // Times alone are saved every couple of minutes, to spare the TV's storage.
            val stale = now - (saved[a.hex] ?: 0) > 120_000
            if (old == null || stale && new != old || new.copy(lastAt = old.lastAt) != old) changed += a.hex
        }
        if (changed.isNotEmpty()) save(changed)
        return counts
    }

    private fun load() {
        if (loaded) return
        helper.readableDatabase.rawQuery("SELECT hex, count, lastAt, callsign, landed, counted FROM seen", null).use {
            while (it.moveToNext()) {
                all[it.getString(0)] = Seen(it.getInt(1), it.getLong(2), it.getString(3), it.getInt(4) == 1, it.getInt(5) == 1)
                saved[it.getString(0)] = it.getLong(2)
            }
        }
        loaded = true
    }

    private fun save(changed: List<String>) {
        val db = helper.writableDatabase
        db.beginTransaction()
        try {
            for (hex in changed) {
                val s = all.getValue(hex)
                db.insertWithOnConflict("seen", null, ContentValues().apply {
                    put("hex", hex); put("count", s.count); put("lastAt", s.lastAt); put("callsign", s.callsign)
                    put("landed", s.landed); put("counted", s.counted)
                }, SQLiteDatabase.CONFLICT_REPLACE)
                saved[hex] = s.lastAt
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    fun close() = helper.close()

    companion object {
        private val address = Regex("[0-9a-f]{6}")
        /** Addresses starting with ~ are made up by receivers and do not belong to one airframe. */
        fun lasting(hex: String) = address.matches(hex)
    }
}

fun seenPhrase(count: Int) = when (count) { 1 -> "First time"; 2 -> "Twice"; else -> "$count times" }
