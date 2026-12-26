package tv.overhead

import android.app.Activity
import android.content.ComponentName
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.os.Looper
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import tv.overhead.data.*
import java.io.File
import java.time.Duration

/** The screensaver, in a window that offers Compose nothing, as a real one does. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w960dp-h540dp-land-television-xhdpi", application = android.app.Application::class)
class DreamTest {
    private val app = RuntimeEnvironment.getApplication()
    private fun settings() = Settings(app.getSharedPreferences("overhead", 0))

    private fun show(name: String, seconds: Long = 4): Int {
        val activity = Robolectric.buildActivity(Activity::class.java).setup().get()
        val screen = OverheadDream.Screen(app)
        activity.setContentView(screen.view(activity)); screen.start()
        repeat((seconds * 10).toInt()) { shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(100)) }
        val v = activity.window.decorView; val b = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888)
        v.draw(android.graphics.Canvas(b)); File("build/screens").mkdirs()
        File("build/screens/$name.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
        screen.stop(); screen.end(); shadowOf(Looper.getMainLooper()).idle()
        val back = b.getPixel(2, 2)
        return (0 until b.width step 5).sumOf { x -> (0 until b.height step 5).count { y -> b.getPixel(x, y) != back } }
    }

    @Test fun showsTheChosenDisplayAndSavesNothing() {
        settings().update { it.copy(demo = true, saver = Saver.BOARD) }
        assertTrue(show("saver-board") > 500); assertEquals(Mode.RADAR, settings().prefs.value.mode)
    }
    @Test fun asksForALocationWhenThereIsNone() = assertTrue(show("saver-empty") in 20..3000)

    @Test fun picksItsSettings() {
        val p = Prefs(mode = Mode.SKY)
        assertEquals(Mode.SKY to 0, p.asScreensaver().let { it.mode to it.rotateMinutes })
        assertEquals(5, p.copy(saver = Saver.CHANGING).asScreensaver().rotateMinutes); assertEquals(10, p.copy(saver = Saver.CHANGING, rotateMinutes = 10).asScreensaver().rotateMinutes)
        assertEquals(Mode.MAP to 0, p.copy(saver = Saver.MAP, rotateMinutes = 10).asScreensaver().let { it.mode to it.rotateMinutes })
    }

    @Test fun isOfferedToAndroidOnly() {
        val s = app.packageManager.getServiceInfo(ComponentName(app, OverheadDream::class.java), PackageManager.GET_META_DATA)
        assertTrue(s.exported); assertEquals("android.permission.BIND_DREAM_SERVICE", s.permission)
    }
}
