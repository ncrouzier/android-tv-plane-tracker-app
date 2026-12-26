package tv.overhead.data

import android.graphics.BitmapFactory
import androidx.collection.LruCache
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import tv.overhead.model.Aircraft

class Photo(val image: ImageBitmap, val credit: String)

/** Pictures of one particular airframe, from airport-data.com. */
object Photos {
    data class Found(val url: String, val credit: String)

    private const val SITE = "https://airport-data.com/api"
    private val recent = LruCache<String, Photo>(12)
    private val none = HashSet<String>()
    private val registration = Regex("[A-Z0-9]+(-[A-Z0-9]+)?")

    /** Null when there is no picture. Throws when it could not find out, so that it can be asked again. */
    suspend fun of(a: Aircraft): Photo? {
        recent[a.hex]?.let { return it }
        if (a.hex in none) return null
        val photo = withContext(Dispatchers.IO) {
            find(a, Http::text)?.let { f ->
                val bytes = Http.get(f.url)
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.let { Photo(it.asImageBitmap(), f.credit) }
            }
        }
        if (photo == null) none += a.hex else recent.put(a.hex, photo)
        return photo
    }

    /**
     * Asks by transponder address, and checks that the site means the same aircraft, as registrations are
     * reissued and its records can be out of date. Newer aircraft are often filed under their registration
     * only, so that is tried when the address is not known there.
     */
    fun find(a: Aircraft, fetch: (String) -> String): Found? {
        val reg = a.registration?.uppercase()?.takeIf { it.length in 4..10 && registration.matches(it) } ?: return null
        fun ask(url: String): String? = try {
            fetch(url)
        } catch (e: HttpException) {
            if (e.code == 404) null else throw e
        }
        // An unset transponder sends an address like 000001, which belongs to no one.
        if (SeenLog.lasting(a.hex) && !a.hex.startsWith("0000")) {
            val hex = a.hex.uppercase()
            val info = ask("$SITE/ac_info.json?m=$hex")?.let(::JSONObject)
            if (info != null && info.optString("reg").isNotEmpty()) {
                val same = plain(info.optString("reg")) == plain(reg) && !(a.typeName?.let { otherType(it, info.optString("model")) } ?: false)
                return if (same) ask("$SITE/ac_thumb.json?n=1&m=$hex")?.let(::parse) else null
            }
        }
        return ask("$SITE/ac_thumb.json?n=1&r=$reg")?.let(::parse)
    }

    private fun plain(reg: String) = reg.uppercase().filter(Char::isLetterOrDigit)

    // Makers that took over one another share a line, as either name may be used.
    private val makers = listOf(
        "airbus", "boeing|mcdonnell|douglas", "embraer", "bombardier|canadair|learjet|gates|de havilland|dash 8", "cessna|beech|textron|raytheon|hawker",
        "piper", "cirrus", "lockheed", "fokker", "gulfstream", "dassault", "pilatus", "diamond", "robinson", "sikorsky", "saab",
    ).map { Regex("\\b($it)", RegexOption.IGNORE_CASE) }
    private val models = Regex("(?<![0-9A-Z])(7[0-9]7|A3[0-9]0|A318|A319|A321)(?![0-9])", RegexOption.IGNORE_CASE)

    /** True only when both descriptions name a maker or a model, and they disagree. */
    fun otherType(ours: String, theirs: String): Boolean {
        // The A220 was the Bombardier CSeries.
        val a = makers.indexOfFirst { it.containsMatchIn(ours) }.takeIf { it >= 0 && "A220" !in ours }
        val b = makers.indexOfFirst { it.containsMatchIn(theirs) }.takeIf { it >= 0 }
        if (a != null && b != null && a != b) return true
        val m = models.find(ours)?.value?.uppercase()
        val n = models.find(theirs)?.value?.uppercase()
        return m != null && n != null && m != n
    }

    private fun parse(json: String): Found? {
        val p = JSONObject(json).optJSONArray("data")?.optJSONObject(0) ?: return null
        val image = p.optString("image").takeIf { it.startsWith("https://") } ?: return null
        val who = p.optString("photographer").trim().take(40)
        return Found(image, if (who.isEmpty()) "Photo: airport-data.com" else "Photo: $who, airport-data.com")
    }
}
