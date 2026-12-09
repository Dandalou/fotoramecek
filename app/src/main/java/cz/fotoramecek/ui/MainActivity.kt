package cz.fotoramecek.ui

import android.content.Intent
import android.content.pm.ActivityInfo
import android.os.Build
import android.os.Bundle
import android.view.Window
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.viewModels
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import cz.fotoramecek.BuildConfig
import kotlinx.coroutines.launch
import cz.fotoramecek.data.FrameSettings
import cz.fotoramecek.data.NightClock
import cz.fotoramecek.data.NightMode
import cz.fotoramecek.data.OrientationPref
import cz.fotoramecek.frameApp
import cz.fotoramecek.ui.common.FrameTheme
import cz.fotoramecek.ui.common.PinDialog
import cz.fotoramecek.ui.library.LibraryScreen
import cz.fotoramecek.ui.onboarding.OnboardingScreen
import cz.fotoramecek.ui.settings.SettingsScreen
import cz.fotoramecek.ui.slideshow.SlideshowScreen
import cz.fotoramecek.ui.slideshow.SlideshowViewModel

private enum class Screen { SLIDESHOW, SETTINGS, LIBRARY, ONBOARDING }

class MainActivity : ComponentActivity() {
    private val slideshow: SlideshowViewModel by viewModels()
    private var openSettingsRequest by mutableStateOf(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        showOverLockScreen()
        WindowCompat.setDecorFitsSystemWindows(window, false)
        handleIntent(intent)
        val app = frameApp

        setContent {
            FrameTheme {
                val settings by app.settings.settings.collectAsState(initial = null)
                val pinHash by app.settings.pinHash.collectAsState(initial = null)
                val state by slideshow.state.collectAsStateWithLifecycle()
                var screen by rememberSaveable { mutableStateOf(Screen.SLIDESHOW) }
                var askPin by rememberSaveable { mutableStateOf(false) }
                val s = settings ?: return@FrameTheme

                val current = if (!s.onboardingDone && screen == Screen.SLIDESHOW) Screen.ONBOARDING else screen

                fun openSettings() {
                    if (pinHash != null) askPin = true else screen = Screen.SETTINGS
                }

                LaunchedEffect(openSettingsRequest) {
                    if (openSettingsRequest) {
                        openSettingsRequest = false
                        openSettings()
                    }
                }

                WindowEffects(
                    immersive = current == Screen.SLIDESHOW,
                    night = state.night,
                    settings = s,
                )

                when (current) {
                    Screen.ONBOARDING -> OnboardingScreen(app, onFinish = { screen = Screen.SLIDESHOW })
                    Screen.SLIDESHOW -> SlideshowScreen(
                        state = state,
                        onNext = slideshow::next,
                        onPrevious = slideshow::previous,
                        onTogglePause = slideshow::togglePause,
                        onRefresh = slideshow::refresh,
                        onRotate = slideshow::rotateCurrent,
                        onOpenSettings = ::openSettings,
                    )
                    Screen.SETTINGS -> {
                        BackHandler { screen = Screen.SLIDESHOW }
                        SettingsScreen(
                            app = app,
                            onBack = { screen = Screen.SLIDESHOW },
                            onOpenLibrary = { screen = Screen.LIBRARY },
                            onPinScreen = { runCatching { startLockTask() } },
                            onExit = {
                                runCatching { stopLockTask() }
                                finishAffinity()
                            },
                        )
                    }
                    Screen.LIBRARY -> {
                        BackHandler { screen = Screen.SETTINGS }
                        LibraryScreen(app, onBack = { screen = Screen.SETTINGS })
                    }
                }

                val hash = pinHash
                if (askPin && hash != null) {
                    PinDialog(
                        storedHash = hash,
                        onSuccess = { askPin = false; screen = Screen.SETTINGS },
                        onDismiss = { askPin = false },
                    )
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIntent(intent)
    }

    private fun handleIntent(intent: Intent?) {
        if (intent?.getBooleanExtra(EXTRA_OPEN_SETTINGS, false) == true) openSettingsRequest = true
        // Jen v ladicí verzi: automatický test na emulátoru přeskočí průvodce.
        if (BuildConfig.DEBUG && intent?.getBooleanExtra(EXTRA_DEBUG_SKIP_ONBOARDING, false) == true) {
            lifecycleScope.launch { frameApp.settings.update { it.copy(onboardingDone = true) } }
        }
    }

    /** Rámeček se zobrazí i přes zamykací obrazovku a umí rozsvítit displej (ranní probuzení). */
    private fun showOverLockScreen() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            setShowWhenLocked(true)
            setTurnScreenOn(true)
        } else {
            @Suppress("DEPRECATION")
            window.addFlags(WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON)
        }
    }

    companion object {
        const val EXTRA_OPEN_SETTINGS = "open_settings"
        const val EXTRA_DEBUG_SKIP_ONBOARDING = "debug_skip_onboarding"
    }
}

/** Celoobrazovkový režim, držení displeje, jas a orientace podle stavu prezentace. */
@Composable
private fun ComponentActivity.WindowEffects(immersive: Boolean, night: Boolean, settings: FrameSettings) {
    val activity = this
    DisposableEffect(immersive) {
        val controller = WindowInsetsControllerCompat(activity.window, activity.window.decorView)
        if (immersive) {
            controller.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            controller.hide(WindowInsetsCompat.Type.systemBars())
        } else {
            controller.show(WindowInsetsCompat.Type.systemBars())
        }
        onDispose { }
    }
    DisposableEffect(immersive, night, settings.nightMode, settings.nightClock, settings.brightness) {
        applyWindowState(activity.window, immersive, night, settings)
        onDispose { }
    }
    DisposableEffect(settings.orientation) {
        activity.requestedOrientation = when (settings.orientation) {
            OrientationPref.AUTO -> ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
            OrientationPref.LANDSCAPE -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
            OrientationPref.PORTRAIT -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
        }
        onDispose { }
    }
}

fun applyWindowState(window: Window, slideshowVisible: Boolean, night: Boolean, settings: FrameSettings) {
    val screenOffNight = night && settings.nightMode == NightMode.SCREEN_OFF
    // V noci s volbou „Vypnout displej“ pustí aplikace displej a systém ho po svém limitu zhasne.
    if (slideshowVisible && !screenOffNight) {
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    } else {
        window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    }
    val attrs = window.attributes
    attrs.screenBrightness = when {
        // Noc s hodinami v normálním jasu: obrazovka je černá, svítí jen hodiny, jas se nesnižuje.
        night && settings.nightMode != NightMode.OFF && slideshowVisible && settings.nightClock != NightClock.BRIGHT -> 0.01f
        slideshowVisible && settings.brightness >= 0 -> settings.brightness
        else -> WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
    }
    window.attributes = attrs
}
