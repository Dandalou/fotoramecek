package cz.fotoramecek.dream

import android.content.Intent
import android.service.dreams.DreamService
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.ComposeView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.lifecycle.setViewTreeViewModelStoreOwner
import androidx.savedstate.SavedStateRegistry
import androidx.savedstate.SavedStateRegistryController
import androidx.savedstate.SavedStateRegistryOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import cz.fotoramecek.frameApp
import cz.fotoramecek.ui.MainActivity
import cz.fotoramecek.ui.applyWindowState
import cz.fotoramecek.ui.common.FrameTheme
import cz.fotoramecek.ui.slideshow.SlideshowScreen
import cz.fotoramecek.ui.slideshow.SlideshowViewModel

/**
 * Systémový spořič obrazovky: Android ho spustí sám při nabíjení a nečinnosti.
 * Vykresluje stejnou obrazovku prezentace jako hlavní aktivita.
 */
class FrameDreamService : DreamService(), LifecycleOwner, ViewModelStoreOwner, SavedStateRegistryOwner {
    private val lifecycleRegistry = LifecycleRegistry(this)
    private val savedStateController = SavedStateRegistryController.create(this)
    private val store = ViewModelStore()

    override val lifecycle: Lifecycle get() = lifecycleRegistry
    override val viewModelStore: ViewModelStore get() = store
    override val savedStateRegistry: SavedStateRegistry get() = savedStateController.savedStateRegistry

    override fun onCreate() {
        super.onCreate()
        savedStateController.performAttach()
        savedStateController.performRestore(null)
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_CREATE)
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        isInteractive = true
        isFullscreen = true
        frameApp.log.log("Spořič obrazovky spuštěn")

        val viewModel = ViewModelProvider(
            this,
            ViewModelProvider.AndroidViewModelFactory.getInstance(application),
        )[SlideshowViewModel::class.java]

        window.decorView.setViewTreeLifecycleOwner(this)
        window.decorView.setViewTreeViewModelStoreOwner(this)
        window.decorView.setViewTreeSavedStateRegistryOwner(this)

        val view = ComposeView(this).apply {
            setViewTreeLifecycleOwner(this@FrameDreamService)
            setViewTreeViewModelStoreOwner(this@FrameDreamService)
            setViewTreeSavedStateRegistryOwner(this@FrameDreamService)
            setContent {
                FrameTheme {
                    val state by viewModel.state.collectAsStateWithLifecycle()
                    SideEffect { applyWindowState(window, slideshowVisible = true, night = state.night, settings = state.settings) }
                    SlideshowScreen(
                        state = state,
                        onNext = viewModel::next,
                        onPrevious = viewModel::previous,
                        onTogglePause = viewModel::togglePause,
                        onRefresh = viewModel::refresh,
                        onRotate = viewModel::rotateCurrent,
                        onOpenSettings = { openSettings() },
                    )
                }
            }
        }
        setContentView(view)
    }

    override fun onDreamingStarted() {
        super.onDreamingStarted()
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_START)
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_RESUME)
    }

    override fun onDreamingStopped() {
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_PAUSE)
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_STOP)
        super.onDreamingStopped()
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        if (lifecycleRegistry.currentState.isAtLeast(Lifecycle.State.CREATED)) {
            lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_DESTROY)
        }
        store.clear()
    }

    /** Nastavení ve spořiči: ukončí spořič a otevře aplikaci (s PINem, je-li zapnutý). */
    private fun openSettings() {
        startActivity(
            Intent(this, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                .putExtra(MainActivity.EXTRA_OPEN_SETTINGS, true),
        )
        finish()
    }
}
