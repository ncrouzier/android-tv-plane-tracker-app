package tv.overhead.data

import android.graphics.BitmapFactory
import androidx.collection.LruCache
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import tv.overhead.model.Aircraft
import java.net.URLEncoder

class Photo(val image: ImageBitmap, val credit: String)

/** Freely licensed pictures of one particular airframe, found on Wikimedia Commons by its registration. */
object Photos {
    data class Found(val url: String, val credit: String)

    private val recent = LruCache<String, Photo>(12)
    private val none = HashSet<String>()
    private val registration = Regex("[A-Z0-9]+(-[A-Z0-9]+)?")
    private val notOutside = Regex("cockpit|cabin|interior|seat|engine|winglet|wing view|flight deck|galley|lavatory|logo|wreck", RegexOption.IGNORE_CASE)

    /** Null when there is no picture. Throws when it could not find out, so that it can be asked again. */
    suspend fun of(a: Aircraft): Photo? {
        val reg = a.registration?.uppercase()?.takeIf { it.length in 4..10 && registration.matches(it) } ?: return null
        recent[reg]?.let { return it }
        if (reg in none) return null
        val photo = withContext(Dispatchers.IO) {
            parse(Http.text(url(reg)), reg, a.typeName)?.let { f ->
                val bytes = Http.get(f.url)
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.let { Photo(it.asImageBitmap(), f.credit) }
            }
        }
        if (photo == null) none += reg else recent.put(reg, photo)
        return photo
    }

    private fun url(reg: String): String {
        val search = URLEncoder.encode("intitle:\"$reg\" OR incategory:\"$reg (aircraft)\"", "UTF-8")
        return "https://commons.wikimedia.org/w/api.php?action=query&format=json&formatversion=2&generator=search&gsrnamespace=6&gsrlimit=20" +
            "&gsrsearch=$search&prop=imageinfo&iiprop=url%7Cextmetadata%7Csize%7Cmime&iiurlwidth=640" +
            "&iiextmetadatafilter=Artist%7CLicenseShortName%7CDateTimeOriginal%7CCategories"
    }

    private val makers = Regex("airbus|boeing|embraer|bombardier|canadair|cessna|piper|cirrus|mcdonnell|douglas|lockheed|fokker|beech|gulfstream|dassault|pilatus|learjet|diamond|robinson|sikorsky|bell|saab|antonov|tupolev|ilyushin", RegexOption.IGNORE_CASE)
    private val models = Regex("(?<![0-9A-Z])(7[0-9]7|A3[0-9]0|A318|A319|A321|A220)(?![0-9])", RegexOption.IGNORE_CASE)

    /** Registrations are reissued, so a picture may show an earlier aircraft that carried the same one. */
    fun otherAircraft(type: String, text: String): Boolean {
        fun differs(r: Regex): Boolean {
            val ours = r.find(type)?.value?.lowercase() ?: return false
            val theirs = r.findAll(text).map { it.value.lowercase() }.toSet()
            return theirs.isNotEmpty() && ours !in theirs
        }
        return differs(makers) || differs(models)
    }

    /** Picks the newest landscape picture of the outside, as an older one may show a previous airline's colours. */
    fun parse(json: String, reg: String, type: String?): Found? {
        val pages = JSONObject(json).optJSONObject("query")?.optJSONArray("pages") ?: return null
        // The search ignores punctuation, so make sure that the registration really is there.
        val exact = Regex("(?<![A-Z0-9])" + Regex.escape(reg) + "(?![A-Z0-9])", RegexOption.IGNORE_CASE)
        return (0 until pages.length()).map { pages.getJSONObject(it) }.mapNotNull { p ->
            val title = p.getString("title")
            val info = p.optJSONArray("imageinfo")?.optJSONObject(0) ?: return@mapNotNull null
            val meta = info.optJSONObject("extmetadata")
            fun field(k: String) = meta?.optJSONObject(k)?.optString("value").orEmpty()
            val ratio = info.optDouble("width") / info.optDouble("height")
            val thumb = info.optString("thumburl")
            if (!exact.containsMatchIn(title) && !exact.containsMatchIn(field("Categories"))) return@mapNotNull null
            if (type != null && otherAircraft(type, title + " " + field("Categories"))) return@mapNotNull null
            if (info.optString("mime") != "image/jpeg" || thumb.isEmpty() || notOutside.containsMatchIn(title) || !(ratio in 1.2..2.4)) return@mapNotNull null
            val author = field("Artist").replace(Regex("<[^>]*>"), "").replace("&amp;", "&").replace("&#039;", "'").replace(Regex("\\s+"), " ").trim().take(40)
            val credit = listOf(author.ifEmpty { "unknown" }, field("LicenseShortName"), "Wikimedia Commons").filter { it.isNotEmpty() }.joinToString(", ")
            Regex("(19|20)\\d\\d-\\d\\d-\\d\\d").find(field("DateTimeOriginal"))?.value.orEmpty() to Found(thumb, "Photo: $credit")
        }.maxByOrNull { it.first }?.second
    }
}
