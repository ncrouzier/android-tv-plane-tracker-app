package tv.overhead

import android.app.Application
import android.content.Intent
import android.content.pm.PackageInstaller
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import tv.overhead.data.*
import java.io.IOException
import java.security.MessageDigest

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [23, 34], application = Application::class)
class UpdatesTest {
    private val app: Application get() = RuntimeEnvironment.getApplication()
    private val apk = ByteArray(5000) { it.toByte() }
    private val sum = MessageDigest.getInstance("SHA-256").digest(apk).joinToString("") { "%02x".format(it) }
    private val release = Release(42, "1.0.42", "https://x/overhead-tv.apk", sum)
    private fun json(tag: String) = """{"tag_name":"$tag","assets":[{"name":"notes.txt","browser_download_url":"https://x/n"},
        {"name":"overhead-tv.apk","browser_download_url":"https://x/overhead-tv.apk","digest":"sha256:$sum"}]}"""

    @Before fun reset() = Updates.reset()

    @Test fun offersOnlyNewerReleases() = runBlocking {
        Updates.check(41) { json("v1.0.42") }; assertEquals(UpdateState.Available(release), Updates.current.value)
        Updates.check(42) { json("v1.0.42") }; assertEquals(UpdateState.Current, Updates.current.value)
        Updates.check(43) { json("v1.0.42") }; assertEquals(UpdateState.Current, Updates.current.value)
        Updates.check(1) { throw IOException() }; assertTrue(Updates.current.value is UpdateState.Failed)
        assertNull(Updates.parse(json("nightly")))
    }

    @Test fun handsTheApkToTheInstaller() = runBlocking {
        Updates.install(app, release) { apk }
        assertEquals(UpdateState.Installing(release), Updates.current.value)
        assertEquals("tv.overhead", app.packageManager.packageInstaller.mySessions.single().appPackageName)
        // Android asks the user to confirm, and the user says no.
        InstallReceiver().onReceive(app, Intent().putExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_PENDING_USER_ACTION).putExtra(Intent.EXTRA_INTENT, Intent("confirm")))
        assertEquals("confirm", shadowOf(app).nextStartedActivity.action)
        InstallReceiver().onReceive(app, Intent().putExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE_ABORTED))
        assertEquals(UpdateState.Available(release), Updates.current.value)
    }

    @Test fun refusesADamagedDownload() = runBlocking {
        Updates.install(app, release) { ByteArray(10) }
        assertEquals(release, (Updates.current.value as UpdateState.Failed).release)
        assertTrue(app.packageManager.packageInstaller.mySessions.isEmpty())
    }
}
