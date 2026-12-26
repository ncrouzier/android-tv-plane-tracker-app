package tv.overhead.data

import android.content.Context
import android.graphics.RectF
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asAndroidPath
import androidx.compose.ui.graphics.vector.PathParser

/** An aircraft type seen from above, nose up. [type] is the type it shows, which may only resemble the one asked for. */
class Drawing(val type: String, val parts: List<Part>, val bounds: Rect) {
    class Part(val path: Path, val filled: Boolean)
}

/** Outlines by Plane Watch, bundled with the app. See scripts/import-drawings.py. */
object Drawings {
    private var lines: Map<String, String>? = null
    private val parsed = HashMap<String, Drawing>()

    /** Types without a drawing of their own, by the drawing they look most like. */
    private val alike: Map<String, String> = """
        B38M B37M B39M B3XM|B738 B739 B734|B737 B733 B735 B736|B752 B753|B772 B77L B762 B763 B764|B77W B773 B778 B779|B789 B788 B78X
        A306 A30B|A343 B744 B748 B742 B743|A319 BCS1 BCS3|E190 E195 E170 E75L E75S|E290 E295|F70 CRJ1 CRJ2 CRJ7 E135 E145 E45X|F100 CRJ9 CRJX MD80 MD81 MD82 MD83 MD87 MD88 MD90 B712
        GLEX GL5T GL6T GL7T GLF4 GLF5 GLF6 GA5C GA6C GA7C GA8C G280 CL30 CL35 CL60 E545 E550 F2TH
        C560 C500 C501 C510 C525 C25A C25B C25C C25M C550 C551 C55B C56X C680 C68A C700 E50P E55P LJ31 LJ35 LJ40 LJ45 LJ55 LJ60 LJ75 PC24 BE40|H25A H25B H25C
        AT45 AT43 AT44 AT46|AT75 AT72 AT73 AT76|DH8B DH8A DH8C|B350 BE20 BE30 B300 BE10 BE9L BE9T BE99|B190 B190C B190D|PC12 TBM7 TBM8 TBM9 P46T M600|AN12 C130 C30J|A124 C17 C5M
        C172 C150 C152 C162 C170 C175 C177 C72R|C182 C82R C82S C82T C180 C185|C206 C205 C207|C210 C77R P210
        P28A P28B P28R P28S P28T P28U PA24 PA32 P32R AA5|SR22 SR20 S22T DA40|BE36 BE33 BE35 M20P M20T|PA31 PA34|C402 BE55 BE58 C303 C310 C340 C414 C421|PA44 BE76|RV9 RV4 RV6 RV7 RV8 RV10 RV14
        B06 B407 B505|B412 B429 B212 UH1|EC45 EC35|AS50 EC20 EC30|A139 A189 S76|R44 R22 R66
    """.split('|', '\n').map { it.trim().split(' ') }.filter { it.size > 1 }.flatMap { g -> g.drop(1).map { it to g[0] } }.toMap()

    /** Every type that has some drawing, with the one it gets. */
    val stands: Map<String, String> get() = alike

    fun typeFor(type: String?, known: Set<String>): String? = type?.takeIf { it in known } ?: alike[type]?.takeIf { it in known }

    fun of(context: Context, type: String?): Drawing? {
        val all = lines ?: context.assets.open("drawings.txt").bufferedReader().useLines { file ->
            file.filter { '|' in it }.associate { it.substringBefore('|') to it.substringAfter('|') }
        }.also { lines = it }
        val found = typeFor(type, all.keys) ?: return null
        return parsed.getOrPut(found) { parse(found, all.getValue(found)) }
    }

    fun types(context: Context): Set<String> { of(context, null); return lines!!.keys }

    private fun parse(type: String, line: String): Drawing {
        val parts = line.split('|').map { Drawing.Part(PathParser().parsePathString(it.drop(1)).toPath(), it[0] == 'F') }
        val box = RectF()
        parts.forEachIndexed { i, p ->
            val b = RectF()
            @Suppress("DEPRECATION") p.path.asAndroidPath().computeBounds(b, true)
            if (i == 0) box.set(b) else box.union(b)
        }
        return Drawing(type, parts, Rect(box.left, box.top, box.right, box.bottom))
    }
}
