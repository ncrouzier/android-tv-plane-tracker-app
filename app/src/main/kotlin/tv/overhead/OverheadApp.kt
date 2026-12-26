package tv.overhead

import android.app.Application
import android.net.http.HttpResponseCache
import java.io.File

class OverheadApp : Application() {
    override fun onCreate() {
        super.onCreate()
        // Keeps map tiles between runs, as OpenStreetMap asks. Losing it only costs bandwidth.
        runCatching { HttpResponseCache.install(File(cacheDir, "http"), 50L * 1024 * 1024) }
    }
}
