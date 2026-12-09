package cz.fotoramecek

import android.app.Application
import cz.fotoramecek.data.DiagnosticsLog
import cz.fotoramecek.data.PhotoRepository
import cz.fotoramecek.data.PlaybackStore
import cz.fotoramecek.data.SettingsRepository
import cz.fotoramecek.system.NightScheduler
import cz.fotoramecek.system.RescanWorker
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/** Ruční kontejner závislostí – aplikace je malá, Hilt by přidal jen složitost. */
class FrameApp : Application() {
    lateinit var log: DiagnosticsLog
        private set
    lateinit var settings: SettingsRepository
        private set
    lateinit var photos: PhotoRepository
        private set
    lateinit var playback: PlaybackStore
        private set

    val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    override fun onCreate() {
        super.onCreate()
        log = DiagnosticsLog(this)
        installCrashLogger()
        cz.fotoramecek.data.HeifAdapter.init(this)
        settings = SettingsRepository(this)
        photos = PhotoRepository(this, settings, log)
        playback = PlaybackStore(this)

        appScope.launch { photos.load() }
        // Plánování skenu a nočního budíčku sleduje nastavení.
        appScope.launch {
            settings.settings.map { it.scanIntervalMin }.distinctUntilChanged().collect {
                RescanWorker.schedule(this@FrameApp, it)
            }
        }
        appScope.launch {
            settings.settings.map { Triple(it.nightMode, it.nightStartMinutes, it.nightEndMinutes) }
                .distinctUntilChanged()
                .collect { NightScheduler.schedule(this@FrameApp, it.first, it.second, it.third) }
        }
    }

    private fun installCrashLogger() {
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            runCatching { log.log("PÁD aplikace ve vlákně ${thread.name}", error) }
            previous?.uncaughtException(thread, error)
        }
    }
}

val android.content.Context.frameApp: FrameApp get() = applicationContext as FrameApp
