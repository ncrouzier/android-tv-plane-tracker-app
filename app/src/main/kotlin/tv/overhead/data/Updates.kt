package tv.overhead.data

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.os.Build
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import org.json.JSONObject
import tv.overhead.BuildConfig
import java.security.MessageDigest

/** A published build. [number] is the version code, taken from the end of a tag like v1.0.42. */
data class Release(val number: Int, val name: String, val url: String, val sha256: String?)

sealed interface UpdateState {
    data object Unknown : UpdateState
    data object Checking : UpdateState
    data object Current : UpdateState
    data class Available(val release: Release) : UpdateState
    data class Installing(val release: Release) : UpdateState
    data class Failed(val message: String, val release: Release?) : UpdateState
}

/**
 * Finds newer releases on GitHub and hands them to Android's installer, which asks the user to
 * confirm and refuses anything not signed with the same key as this app.
 */
object Updates {
    private const val LATEST = "https://api.github.com/repos/ncrouzier/android-tv-plane-tracker-app/releases/latest"
    private val state = MutableStateFlow<UpdateState>(UpdateState.Unknown)
    val current: StateFlow<UpdateState> = state

    /** Builds made by hand have a different signature, so a release could not replace them. */
    val supported get() = BuildConfig.VERSION_CODE > 1

    suspend fun check(installed: Int = BuildConfig.VERSION_CODE, fetch: (String) -> String = Http::text) {
        if (state.value is UpdateState.Installing || state.value == UpdateState.Checking) return
        state.value = UpdateState.Checking
        state.value = try {
            val latest = withContext(Dispatchers.IO) { parse(fetch(LATEST)) }
            if (latest != null && latest.number > installed) UpdateState.Available(latest) else UpdateState.Current
        } catch (e: CancellationException) {
            state.value = UpdateState.Unknown
            throw e
        } catch (e: Exception) {
            UpdateState.Failed("Couldn’t check for updates", null)
        }
    }

    fun parse(json: String): Release? {
        val o = JSONObject(json)
        val tag = o.getString("tag_name")
        val number = tag.substringAfterLast('.').toIntOrNull() ?: return null
        val assets = o.getJSONArray("assets")
        val apk = (0 until assets.length()).map { assets.getJSONObject(it) }.firstOrNull { it.getString("name").endsWith(".apk") } ?: return null
        val digest = if (apk.isNull("digest")) null else apk.optString("digest").takeIf { it.startsWith("sha256:") }
        return Release(number, tag.removePrefix("v"), apk.getString("browser_download_url"), digest?.removePrefix("sha256:"))
    }

    suspend fun install(context: Context, release: Release, fetch: (String) -> ByteArray = Http::get) {
        if (state.value is UpdateState.Installing) return
        state.value = UpdateState.Installing(release)
        try {
            withContext(Dispatchers.IO) {
                val apk = fetch(release.url)
                val sum = MessageDigest.getInstance("SHA-256").digest(apk).joinToString("") { "%02x".format(it) }
                check(release.sha256 == null || release.sha256.equals(sum, ignoreCase = true)) { "Damaged download" }
                handOver(context, apk)
            }
        } catch (e: CancellationException) {
            state.value = UpdateState.Available(release)
            throw e
        } catch (e: Exception) {
            state.value = UpdateState.Failed("Download failed", release)
        }
    }

    private fun handOver(context: Context, apk: ByteArray) {
        val installer = context.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL)
        params.setAppPackageName(context.packageName)
        val id = installer.createSession(params)
        try {
            installer.openSession(id).use { session ->
                session.openWrite("overhead.apk", 0, apk.size.toLong()).use { it.write(apk); session.fsync(it) }
                // The installer fills in this intent, so it has to be mutable. It names our own receiver only.
                val flags = PendingIntent.FLAG_UPDATE_CURRENT or if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0
                session.commit(PendingIntent.getBroadcast(context, id, Intent(context, InstallReceiver::class.java), flags).intentSender)
            }
        } catch (e: Exception) {
            runCatching { installer.abandonSession(id) }
            throw e
        }
    }

    fun finished(status: Int) {
        val release = (state.value as? UpdateState.Installing)?.release ?: return
        state.value = when (status) {
            PackageInstaller.STATUS_SUCCESS -> UpdateState.Current
            PackageInstaller.STATUS_FAILURE_ABORTED -> UpdateState.Available(release) // the user said no
            PackageInstaller.STATUS_FAILURE_BLOCKED -> UpdateState.Failed("This TV blocked the install", release)
            PackageInstaller.STATUS_FAILURE_CONFLICT, PackageInstaller.STATUS_FAILURE_INCOMPATIBLE ->
                UpdateState.Failed("The update doesn’t match this app. Reinstall it from GitHub", release)
            PackageInstaller.STATUS_FAILURE_STORAGE -> UpdateState.Failed("Not enough storage on this TV", release)
            else -> UpdateState.Failed("Install failed", release)
        }
    }

    fun reset() { state.value = UpdateState.Unknown }
}

/** Hears from Android's installer: first that the user must confirm, then how it went. */
class InstallReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
        if (status != PackageInstaller.STATUS_PENDING_USER_ACTION) return Updates.finished(status)
        @Suppress("DEPRECATION")
        val confirm = intent.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)
        runCatching { context.startActivity(confirm!!.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
            .onFailure { Updates.finished(PackageInstaller.STATUS_FAILURE) }
    }
}
