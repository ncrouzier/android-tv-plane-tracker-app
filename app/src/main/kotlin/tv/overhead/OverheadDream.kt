package tv.overhead

import android.app.Application
import android.service.dreams.DreamService
import android.view.View
import androidx.compose.runtime.*
import androidx.compose.ui.platform.ComposeView
import androidx.lifecycle.*
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.savedstate.SavedStateRegistryController
import androidx.savedstate.SavedStateRegistryOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import kotlinx.coroutines.launch
import tv.overhead.ui.Root

/**
 * Overhead as the TV's screensaver. Any key ends it, which Android sees to. It only looks: nothing it does is saved
 * to the settings, though the flights it sees count in the logbook.
 */
class OverheadDream : DreamService() {
    private var screen: Screen? = null

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        isInteractive = false
        isFullscreen = true
        screen = Screen(application).also { setContentView(it.view(this)) }
    }

    override fun onDreamingStarted() { super.onDreamingStarted(); screen?.start() }
    override fun onDreamingStopped() { screen?.stop(); super.onDreamingStopped() }
    override fun onDetachedFromWindow() { screen?.end(); screen = null; super.onDetachedFromWindow() }

    /** Stands in for the activity, which screensavers do not have and Compose needs. */
    class Screen(app: Application) : LifecycleOwner, ViewModelStoreOwner, SavedStateRegistryOwner {
        private val registry = LifecycleRegistry(this)
        private val saved = SavedStateRegistryController.create(this)
        override val lifecycle: Lifecycle get() = registry
        override val viewModelStore = ViewModelStore()
        override val savedStateRegistry get() = saved.savedStateRegistry
        private val model = ViewModelProvider(this, ViewModelProvider.AndroidViewModelFactory(app))[SkyViewModel::class.java]

        init {
            saved.performRestore(null)
            registry.currentState = Lifecycle.State.CREATED
        }

        fun view(context: android.content.Context): View = ComposeView(context).apply {
            setViewTreeLifecycleOwner(this@Screen)
            setViewTreeViewModelStoreOwner(this@Screen)
            setViewTreeSavedStateRegistryOwner(this@Screen)
            setContent {
                var prefs by remember { mutableStateOf(model.settings.prefs.value.asScreensaver()) }
                val sky by model.sky.collectAsStateWithLifecycle()
                Root(prefs, sky, SearchState.Idle, { prefs = it(prefs) }, {}, {}, {}, idle = true)
            }
        }

        fun start() {
            registry.currentState = Lifecycle.State.RESUMED
            lifecycleScope.launch { repeatOnLifecycle(Lifecycle.State.STARTED) { model.run(updates = false) } }
        }
        fun stop() { if (registry.currentState != Lifecycle.State.DESTROYED) registry.currentState = Lifecycle.State.CREATED }
        fun end() { registry.currentState = Lifecycle.State.DESTROYED; viewModelStore.clear() }
    }
}
