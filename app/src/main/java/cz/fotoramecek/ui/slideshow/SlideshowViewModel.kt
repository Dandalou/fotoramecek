package cz.fotoramecek.ui.slideshow

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import cz.fotoramecek.core.NightSchedule
import cz.fotoramecek.core.PhotoKey
import cz.fotoramecek.core.PlaylistEngine
import cz.fotoramecek.data.FrameSettings
import cz.fotoramecek.data.NightMode
import cz.fotoramecek.data.Photo
import cz.fotoramecek.frameApp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.time.LocalTime
import java.time.ZonedDateTime

data class SlideshowState(
    val current: Photo? = null,
    val upcoming: Photo? = null,
    /** +1 = vpřed, -1 = zpět (směr animace posunu). */
    val direction: Int = 1,
    val paused: Boolean = false,
    val night: Boolean = false,
    val loaded: Boolean = false,
    val photoCount: Int = 0,
    val unsupportedCount: Int = 0,
    val settings: FrameSettings = FrameSettings(),
) {
    val empty: Boolean get() = loaded && photoCount == 0
}

class SlideshowViewModel(application: Application) : AndroidViewModel(application) {
    private val app = application.frameApp
    private val engine = PlaylistEngine()
    private var photosById: Map<String, Photo> = emptyMap()
    private var tickerJob: Job? = null
    private var nightJob: Job? = null
    private var pausedUntil = 0L

    private val _state = MutableStateFlow(SlideshowState())
    val state: StateFlow<SlideshowState> = _state.asStateFlow()

    init {
        viewModelScope.launch(Dispatchers.IO) {
            app.playback.read()?.let { engine.restore(it) }
            app.photos.load()
            launch {
                combine(app.photos.state, app.settings.settings) { library, settings -> library to settings }
                    .collect { (library, settings) -> onData(library.displayable, library.unsupportedCount, library.loaded, settings) }
            }
            // Sken při spuštění, pokud je index starší než minuta.
            if (System.currentTimeMillis() - app.photos.state.value.lastScanMillis > 60_000) app.photos.scan()
        }
    }

    private var lastSettings: FrameSettings? = null

    @Synchronized
    private fun onData(photos: List<Photo>, unsupported: Int, loaded: Boolean, settings: FrameSettings) {
        val previous = lastSettings
        lastSettings = settings
        photosById = photos.associateBy { it.id }
        engine.configure(settings.sortOrder, settings.newPhotosFirst)
        engine.updatePhotos(photos.map { PhotoKey(it.id, it.dateTaken, it.name) })
        if (engine.current() == null && photos.isNotEmpty()) engine.next()
        publish(loaded = loaded, unsupported = unsupported, settings = settings)

        if (previous == null || previous.intervalSec != settings.intervalSec) restartTicker()
        if (previous == null || previous.nightMode != settings.nightMode ||
            previous.nightStartMinutes != settings.nightStartMinutes || previous.nightEndMinutes != settings.nightEndMinutes
        ) restartNightWatch()
    }

    private fun publish(
        direction: Int = _state.value.direction,
        loaded: Boolean = _state.value.loaded,
        unsupported: Int = _state.value.unsupportedCount,
        settings: FrameSettings = _state.value.settings,
    ) {
        val currentId = engine.current()
        val upcomingId = engine.state.order.getOrNull(engine.state.position + 1)
        _state.update {
            it.copy(
                current = currentId?.let(photosById::get),
                upcoming = upcomingId?.let(photosById::get),
                direction = direction,
                loaded = loaded,
                photoCount = photosById.size,
                unsupportedCount = unsupported,
                settings = settings,
            )
        }
        val snapshot = engine.state
        viewModelScope.launch(Dispatchers.IO) { app.playback.write(snapshot) }
    }

    @Synchronized
    fun next() {
        engine.next()
        publish(direction = 1)
        restartTicker()
    }

    @Synchronized
    fun previous() {
        engine.previous()
        publish(direction = -1)
        restartTicker()
    }

    /** Pauza trvá do dalšího klepnutí, nejdéle hodinu. */
    fun togglePause() {
        val paused = !_state.value.paused
        pausedUntil = if (paused) System.currentTimeMillis() + MAX_PAUSE_MILLIS else 0L
        _state.update { it.copy(paused = paused) }
        if (!paused) restartTicker()
    }

    /** Otočí aktuální fotku o 90° po směru hodinových ručiček a prodlouží čas jejího zobrazení. */
    fun rotateCurrent() {
        val id = _state.value.current?.id ?: return
        viewModelScope.launch { app.photos.rotate(setOf(id), 90) }
        restartTicker()
    }

    fun refresh() {
        viewModelScope.launch { app.photos.scan() }
    }

    private fun restartTicker() {
        tickerJob?.cancel()
        tickerJob = viewModelScope.launch {
            while (isActive) {
                delay(_state.value.settings.intervalSec * 1000L)
                val s = _state.value
                if (s.paused && System.currentTimeMillis() >= pausedUntil) {
                    _state.update { it.copy(paused = false) }
                }
                if (!_state.value.paused && !s.night) {
                    synchronized(this@SlideshowViewModel) {
                        engine.next()
                        publish(direction = 1)
                    }
                }
            }
        }
    }

    private fun restartNightWatch() {
        nightJob?.cancel()
        nightJob = viewModelScope.launch {
            while (isActive) {
                val s = _state.value.settings
                val night = s.nightMode != NightMode.OFF && NightSchedule.isNight(
                    ZonedDateTime.now(),
                    LocalTime.of(s.nightStartMinutes / 60, s.nightStartMinutes % 60),
                    LocalTime.of(s.nightEndMinutes / 60, s.nightEndMinutes % 60),
                )
                if (night != _state.value.night) {
                    app.log.log(if (night) "Začíná noční režim" else "Končí noční režim")
                    _state.update { it.copy(night = night) }
                    if (night) {
                        // Jednou denně uvolnit mezipaměti obrázků, ať se paměť dlouhodobě neplní.
                        runCatching { coil3.SingletonImageLoader.get(getApplication()).memoryCache?.clear() }
                    }
                }
                val now = System.currentTimeMillis()
                delay(60_000L - now % 60_000L)
            }
        }
    }

    companion object {
        private const val MAX_PAUSE_MILLIS = 60 * 60 * 1000L
    }
}
