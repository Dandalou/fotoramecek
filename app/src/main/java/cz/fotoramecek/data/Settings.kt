package cz.fotoramecek.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import cz.fotoramecek.core.DateStyle
import cz.fotoramecek.core.FitMode
import cz.fotoramecek.core.SortOrder
import cz.fotoramecek.core.TimeFormat
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import org.json.JSONArray
import org.json.JSONObject

enum class Transition { CROSSFADE, SLIDE, NONE }
enum class Caption { NONE, DATE, FOLDER, BOTH }
enum class ClockPosition { TOP_START, TOP_END, BOTTOM_START, BOTTOM_END, BOTTOM_CENTER }
enum class ClockSize { SMALL, MEDIUM, LARGE }
enum class ClockColor { AUTO, WHITE, BLACK }
enum class NightMode { OFF, DIM, SCREEN_OFF }

/** Hodiny v nočním režimu: nezobrazovat, tlumené, nebo normální jas (zbytek obrazovky černý). */
enum class NightClock { NONE, DIMMED, BRIGHT }
enum class OrientationPref { AUTO, LANDSCAPE, PORTRAIT }

/** Složka vybraná přes SAF. */
data class FolderConfig(
    val treeUri: String,
    val name: String,
    val enabled: Boolean = true,
    val includeSubfolders: Boolean = false,
)

/** Všechna nastavení aplikace s výchozími hodnotami podle zadání. */
data class FrameSettings(
    // Prezentace
    val intervalSec: Int = 30,
    val sortOrder: SortOrder = SortOrder.RANDOM,
    val transition: Transition = Transition.CROSSFADE,
    val transitionMs: Int = 1000,
    val fitMode: FitMode = FitMode.SMART,
    val blurredBackground: Boolean = true,
    val caption: Caption = Caption.NONE,
    val newPhotosFirst: Boolean = true,
    // Čas a datum
    val showTime: Boolean = true,
    val timeFormat: TimeFormat = TimeFormat.SYSTEM,
    val showSeconds: Boolean = false,
    val dateStyle: DateStyle = DateStyle.LONG,
    val clockPosition: ClockPosition = ClockPosition.BOTTOM_END,
    val clockSize: ClockSize = ClockSize.MEDIUM,
    val clockColor: ClockColor = ClockColor.AUTO,
    // Displej a noc
    /** Záporná hodnota = jas podle systému. */
    val brightness: Float = -1f,
    val nightMode: NightMode = NightMode.DIM,
    val nightStartMinutes: Int = 22 * 60,
    val nightEndMinutes: Int = 7 * 60,
    val nightClock: NightClock = NightClock.DIMMED,
    val orientation: OrientationPref = OrientationPref.AUTO,
    // Spouštění a zdroje
    val autostartOnBoot: Boolean = true,
    val scanIntervalMin: Int = 15,
    val folders: List<FolderConfig> = emptyList(),
    val onboardingDone: Boolean = false,
) {
    companion object {
        /** Rychlé předvolby; libovolná hodnota jde zadat ručně. */
        val INTERVAL_PRESETS_SEC = listOf(10, 30, 60, 300, 900, 3600, 6 * 3600, 86_400)
        val TRANSITION_OPTIONS_MS = listOf(500, 1000, 1500, 2000, 3000)
        val SCAN_OPTIONS_MIN = listOf(15, 30, 60, 180)
        const val MIN_INTERVAL_SEC = cz.fotoramecek.core.SlideInterval.MIN_SECONDS
        const val MAX_INTERVAL_SEC = cz.fotoramecek.core.SlideInterval.MAX_SECONDS
    }
}

private val Context.settingsStore: DataStore<Preferences> by preferencesDataStore(name = "settings")

/** Úložiště PINu je oddělené, aby se nezálohovalo spolu s nastavením. */
private val Context.securityStore: DataStore<Preferences> by preferencesDataStore(name = "security")

class SettingsRepository(context: Context) {
    private val store = context.applicationContext.settingsStore
    private val security = context.applicationContext.securityStore

    private object Keys {
        val interval = intPreferencesKey("interval_sec")
        val sortOrder = stringPreferencesKey("sort_order")
        val transition = stringPreferencesKey("transition")
        val transitionMs = intPreferencesKey("transition_ms")
        val fitMode = stringPreferencesKey("fit_mode")
        val blurred = booleanPreferencesKey("blurred_background")
        val caption = stringPreferencesKey("caption")
        val newFirst = booleanPreferencesKey("new_photos_first")
        val showTime = booleanPreferencesKey("show_time")
        val timeFormat = stringPreferencesKey("time_format")
        val seconds = booleanPreferencesKey("show_seconds")
        val dateStyle = stringPreferencesKey("date_style")
        val clockPosition = stringPreferencesKey("clock_position")
        val clockSize = stringPreferencesKey("clock_size")
        val clockColor = stringPreferencesKey("clock_color")
        val brightness = floatPreferencesKey("brightness")
        val nightMode = stringPreferencesKey("night_mode")
        val nightStart = intPreferencesKey("night_start")
        val nightEnd = intPreferencesKey("night_end")
        /** Původní ano/ne z verze 1.0 – čte se jen kvůli převodu. */
        val nightClockLegacy = booleanPreferencesKey("night_clock")
        val nightClock = stringPreferencesKey("night_clock_mode")
        val orientation = stringPreferencesKey("orientation")
        val autostart = booleanPreferencesKey("autostart_boot")
        val scanInterval = intPreferencesKey("scan_interval_min")
        val folders = stringPreferencesKey("folders_json")
        val onboarding = booleanPreferencesKey("onboarding_done")
        val schemaVersion = intPreferencesKey("schema_version")
        val pinHash = stringPreferencesKey("pin_hash")
    }

    val settings: Flow<FrameSettings> = store.data.map { it.toSettings() }.distinctUntilChanged()

    val pinHash: Flow<String?> = security.data.map { it[Keys.pinHash] }.distinctUntilChanged()

    suspend fun current(): FrameSettings = settings.first()

    suspend fun currentPinHash(): String? = pinHash.first()

    suspend fun update(transform: (FrameSettings) -> FrameSettings) {
        store.edit { prefs ->
            val updated = transform(prefs.toSettings())
            prefs.write(updated)
        }
    }

    suspend fun setPinHash(hash: String?) {
        security.edit { prefs -> if (hash == null) prefs.remove(Keys.pinHash) else prefs[Keys.pinHash] = hash }
    }

    suspend fun resetToDefaults() {
        val keep = current()
        store.edit { prefs ->
            prefs.clear()
            // Výběr složek a průvodce se při obnovení výchozích hodnot zachovají.
            prefs.write(FrameSettings(folders = keep.folders, onboardingDone = keep.onboardingDone))
        }
    }

    private fun Preferences.toSettings(): FrameSettings {
        val d = FrameSettings()
        return FrameSettings(
            intervalSec = (this[Keys.interval] ?: d.intervalSec)
                .coerceIn(FrameSettings.MIN_INTERVAL_SEC, FrameSettings.MAX_INTERVAL_SEC),
            sortOrder = enumOr(this[Keys.sortOrder], d.sortOrder),
            transition = enumOr(this[Keys.transition], d.transition),
            transitionMs = (this[Keys.transitionMs] ?: d.transitionMs).coerceIn(0, 3000),
            fitMode = enumOr(this[Keys.fitMode], d.fitMode),
            blurredBackground = this[Keys.blurred] ?: d.blurredBackground,
            caption = enumOr(this[Keys.caption], d.caption),
            newPhotosFirst = this[Keys.newFirst] ?: d.newPhotosFirst,
            showTime = this[Keys.showTime] ?: d.showTime,
            timeFormat = enumOr(this[Keys.timeFormat], d.timeFormat),
            showSeconds = this[Keys.seconds] ?: d.showSeconds,
            dateStyle = enumOr(this[Keys.dateStyle], d.dateStyle),
            clockPosition = enumOr(this[Keys.clockPosition], d.clockPosition),
            clockSize = enumOr(this[Keys.clockSize], d.clockSize),
            clockColor = enumOr(this[Keys.clockColor], d.clockColor),
            brightness = this[Keys.brightness] ?: d.brightness,
            nightMode = enumOr(this[Keys.nightMode], d.nightMode),
            nightStartMinutes = (this[Keys.nightStart] ?: d.nightStartMinutes).coerceIn(0, 1439),
            nightEndMinutes = (this[Keys.nightEnd] ?: d.nightEndMinutes).coerceIn(0, 1439),
            nightClock = this[Keys.nightClock]?.let { enumOr(it, d.nightClock) }
                ?: when (this[Keys.nightClockLegacy]) { false -> NightClock.NONE; else -> d.nightClock },
            orientation = enumOr(this[Keys.orientation], d.orientation),
            autostartOnBoot = this[Keys.autostart] ?: d.autostartOnBoot,
            scanIntervalMin = (this[Keys.scanInterval] ?: d.scanIntervalMin).coerceAtLeast(15),
            folders = parseFolders(this[Keys.folders]),
            onboardingDone = this[Keys.onboarding] ?: d.onboardingDone,
        )
    }

    private fun androidx.datastore.preferences.core.MutablePreferences.write(s: FrameSettings) {
        this[Keys.schemaVersion] = SCHEMA_VERSION
        this[Keys.interval] = s.intervalSec
        this[Keys.sortOrder] = s.sortOrder.name
        this[Keys.transition] = s.transition.name
        this[Keys.transitionMs] = s.transitionMs
        this[Keys.fitMode] = s.fitMode.name
        this[Keys.blurred] = s.blurredBackground
        this[Keys.caption] = s.caption.name
        this[Keys.newFirst] = s.newPhotosFirst
        this[Keys.showTime] = s.showTime
        this[Keys.timeFormat] = s.timeFormat.name
        this[Keys.seconds] = s.showSeconds
        this[Keys.dateStyle] = s.dateStyle.name
        this[Keys.clockPosition] = s.clockPosition.name
        this[Keys.clockSize] = s.clockSize.name
        this[Keys.clockColor] = s.clockColor.name
        this[Keys.brightness] = s.brightness
        this[Keys.nightMode] = s.nightMode.name
        this[Keys.nightStart] = s.nightStartMinutes
        this[Keys.nightEnd] = s.nightEndMinutes
        this[Keys.nightClock] = s.nightClock.name
        remove(Keys.nightClockLegacy)
        this[Keys.orientation] = s.orientation.name
        this[Keys.autostart] = s.autostartOnBoot
        this[Keys.scanInterval] = s.scanIntervalMin
        this[Keys.folders] = foldersToJson(s.folders)
        this[Keys.onboarding] = s.onboardingDone
    }

    companion object {
        /** Zvýšit při změně významu klíčů; migrace se pak řeší v toSettings(). */
        const val SCHEMA_VERSION = 1

        private inline fun <reified E : Enum<E>> enumOr(value: String?, default: E): E =
            value?.let { v -> enumValues<E>().firstOrNull { it.name == v } } ?: default

        fun foldersToJson(folders: List<FolderConfig>): String {
            val array = JSONArray()
            folders.forEach {
                array.put(
                    JSONObject()
                        .put("uri", it.treeUri)
                        .put("name", it.name)
                        .put("enabled", it.enabled)
                        .put("sub", it.includeSubfolders),
                )
            }
            return array.toString()
        }

        fun parseFolders(json: String?): List<FolderConfig> {
            if (json.isNullOrBlank()) return emptyList()
            return runCatching {
                val array = JSONArray(json)
                List(array.length()) { i ->
                    val o = array.getJSONObject(i)
                    FolderConfig(
                        treeUri = o.getString("uri"),
                        name = o.optString("name"),
                        enabled = o.optBoolean("enabled", true),
                        includeSubfolders = o.optBoolean("sub", false),
                    )
                }
            }.getOrDefault(emptyList())
        }
    }
}
