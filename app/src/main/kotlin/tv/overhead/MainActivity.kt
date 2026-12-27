package tv.overhead

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.provider.Settings
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.runtime.getValue
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.launch
import tv.overhead.data.Updates
import tv.overhead.ui.Root

class MainActivity : ComponentActivity() {
    private val model: SkyViewModel by viewModels()
    private val askLocation = registerForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        if (ok) model.useDeviceLocation() else model.locationDenied()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        lifecycleScope.launch { repeatOnLifecycle(Lifecycle.State.STARTED) { model.run() } }
        setContent {
            val prefs by model.settings.prefs.collectAsStateWithLifecycle()
            val sky by model.sky.collectAsStateWithLifecycle()
            val search by model.search.collectAsStateWithLifecycle()
            val updates by Updates.current.collectAsStateWithLifecycle()
            val find by model.find.collectAsStateWithLifecycle()
            val logbook by model.logbook.collectAsStateWithLifecycle()
            val picks by model.picks.collectAsStateWithLifecycle()
            val sight by model.sight.collectAsStateWithLifecycle()
            Root(prefs, sky, search, model::update, ::deviceLocation, model::findPlace, model::setHome, updates, model::updateApp, model::watch, find, model::findFlight, model::adopt, logbook, model::openLogbook, ::chooseScreensaver, picks = picks, onChoose = model::pick, sight = sight, onSight = model::openSight, onArea = model::lookOver)
        }
    }

    /** Opens Android's list of screensavers, and says whether this TV has one. */
    private fun chooseScreensaver() = runCatching { startActivity(Intent(Settings.ACTION_DREAM_SETTINGS)) }.isSuccess

    private fun deviceLocation() {
        val p = Manifest.permission.ACCESS_COARSE_LOCATION
        if (checkSelfPermission(p) == PackageManager.PERMISSION_GRANTED) model.useDeviceLocation() else askLocation.launch(p)
    }
}
