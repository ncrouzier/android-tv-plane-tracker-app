package tv.overhead.data

import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

class HttpException(val code: Int) : IOException("HTTP $code")

object Http {
    // OpenStreetMap and the volunteer-run feeds ask apps to identify themselves.
    const val USER_AGENT = "Overhead/1.0 (Android TV)"

    fun get(url: String): ByteArray {
        val c = URL(url).openConnection() as HttpURLConnection
        try {
            c.connectTimeout = 8_000
            c.readTimeout = 10_000
            c.setRequestProperty("User-Agent", USER_AGENT)
            if (c.responseCode != 200) throw HttpException(c.responseCode)
            return c.inputStream.use { it.readBytes() }.let(::unzip)
        } finally {
            c.disconnect()
        }
    }

    /** Some services compress whether asked to or not. */
    fun unzip(b: ByteArray): ByteArray =
        if (b.size > 2 && b[0] == 0x1f.toByte() && b[1] == 0x8b.toByte()) java.util.zip.GZIPInputStream(b.inputStream()).use { it.readBytes() } else b

    fun text(url: String) = String(get(url), Charsets.UTF_8)
}
