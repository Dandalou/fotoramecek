package cz.fotoramecek.ui.settings

import android.Manifest
import android.app.TimePickerDialog
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.text.format.Formatter
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Warning
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.TextButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.lifecycle.compose.LifecycleResumeEffect
import cz.fotoramecek.BuildConfig
import cz.fotoramecek.FrameApp
import cz.fotoramecek.R
import cz.fotoramecek.core.DateStyle
import cz.fotoramecek.core.FitMode
import cz.fotoramecek.core.IntervalUnit
import cz.fotoramecek.core.SlideInterval
import cz.fotoramecek.core.PinHasher
import cz.fotoramecek.core.SortOrder
import cz.fotoramecek.core.TimeFormat
import cz.fotoramecek.data.Caption
import cz.fotoramecek.data.ClockColor
import cz.fotoramecek.data.ClockPosition
import cz.fotoramecek.data.ClockSize
import cz.fotoramecek.data.FrameSettings
import cz.fotoramecek.data.NightClock
import cz.fotoramecek.data.NightMode
import cz.fotoramecek.data.OrientationPref
import cz.fotoramecek.data.Transition
import cz.fotoramecek.system.HomeMode
import cz.fotoramecek.ui.common.ChoiceDialog
import cz.fotoramecek.ui.common.SetPinDialog
import cz.fotoramecek.ui.common.rememberSourcePickers
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.DateFormat
import java.util.Date

/** Dialog, který je právě otevřený (jeden najednou). */
private sealed interface Dialog {
    data class Choice<T>(
        val title: Int,
        val options: List<T>,
        val selected: T,
        val label: @Composable (T) -> String,
        val apply: (FrameSettings, T) -> FrameSettings,
    ) : Dialog
    data object SetPin : Dialog
    data object Interval : Dialog
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    app: FrameApp,
    onBack: () -> Unit,
    onOpenLibrary: () -> Unit,
    onPinScreen: () -> Unit,
    onExit: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val settings by app.settings.settings.collectAsState(initial = null)
    val library by app.photos.state.collectAsState()
    val pinHash by app.settings.pinHash.collectAsState(initial = null)
    var dialog by remember { mutableStateOf<Dialog?>(null) }
    var resumeTick by remember { mutableIntStateOf(0) }
    val pickers = rememberSourcePickers(app)
    val s = settings ?: return

    // Stav systémových oprávnění se po návratu ze systémového nastavení přečte znovu.
    LifecycleResumeEffect(Unit) {
        resumeTick++
        onPauseOrDispose { }
    }
    val canOverlay = remember(resumeTick) { Settings.canDrawOverlays(context) }
    val homeEnabled = remember(resumeTick) { HomeMode.isEnabled(context) }
    val notificationLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { resumeTick++ }
    val notificationsGranted = remember(resumeTick) {
        Build.VERSION.SDK_INT < 33 || context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) ==
            android.content.pm.PackageManager.PERMISSION_GRANTED
    }

    fun update(transform: (FrameSettings) -> FrameSettings) {
        scope.launch { app.settings.update(transform) }
    }

    fun <T> choice(
        title: Int, options: List<T>, selected: T, label: @Composable (T) -> String, apply: (FrameSettings, T) -> FrameSettings,
    ) {
        dialog = Dialog.Choice(title, options, selected, label, apply)
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.settings_title)) },
                navigationIcon = {
                    IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.action_back)) }
                },
            )
        },
    ) { padding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(bottom = 32.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            // --- Zdroje fotek ---
            item { Header(R.string.group_sources) }
            s.folders.forEach { folder ->
                item(key = folder.treeUri) {
                    val lost = folder.treeUri in library.lostFolders
                    Column(Modifier.widthIn(max = MAX_WIDTH).fillMaxWidth()) {
                        ListItem(
                            headlineContent = { Text(folder.name.ifBlank { folder.treeUri }) },
                            supportingContent = {
                                if (lost) {
                                    Text(stringResource(R.string.folder_lost), color = MaterialTheme.colorScheme.error)
                                } else {
                                    val count = library.photos.count { it.sourceKey == folder.treeUri && it.displayable }
                                    Text(stringResource(R.string.folder_count, count))
                                }
                            },
                            leadingContent = if (lost) {
                                { Icon(Icons.Filled.Warning, null, tint = MaterialTheme.colorScheme.error) }
                            } else {
                                null
                            },
                            trailingContent = {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Switch(checked = folder.enabled, onCheckedChange = { on ->
                                        update { st -> st.copy(folders = st.folders.map { if (it.treeUri == folder.treeUri) it.copy(enabled = on) else it }) }
                                        scope.launch { app.photos.scan() }
                                    })
                                    IconButton(onClick = {
                                        update { st -> st.copy(folders = st.folders.filterNot { it.treeUri == folder.treeUri }) }
                                        runCatching {
                                            context.contentResolver.releasePersistableUriPermission(
                                                Uri.parse(folder.treeUri), Intent.FLAG_GRANT_READ_URI_PERMISSION,
                                            )
                                        }
                                        scope.launch { app.photos.scan() }
                                    }) { Icon(Icons.Filled.Delete, stringResource(R.string.action_remove)) }
                                }
                            },
                        )
                        SwitchRow(R.string.folder_subfolders, null, folder.includeSubfolders, indent = true) { on ->
                            update { st -> st.copy(folders = st.folders.map { if (it.treeUri == folder.treeUri) it.copy(includeSubfolders = on) else it }) }
                            scope.launch { app.photos.scan() }
                        }
                        if (lost) ActionRow(R.string.folder_pick_again, null, indent = true) { pickers.pickFolder() }
                    }
                }
            }
            item { ActionRow(R.string.folder_add, stringResource(R.string.folder_add_hint)) { pickers.pickFolder() } }
            item {
                val count = library.photos.count { it.isLibrary }
                ActionRow(R.string.library_title, stringResource(R.string.library_count, count)) { onOpenLibrary() }
            }
            item {
                ActionRow(R.string.scan_interval, minutesLabel(s.scanIntervalMin)) {
                    choice(R.string.scan_interval, FrameSettings.SCAN_OPTIONS_MIN, s.scanIntervalMin, { minutesLabel(it) }) { st, v -> st.copy(scanIntervalMin = v) }
                }
            }
            item {
                val last = if (library.lastScanMillis > 0) DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(library.lastScanMillis)) else "–"
                val summary = stringResource(R.string.scan_summary, library.displayable.size, library.unsupportedCount, last)
                ActionRow(if (library.scanning) R.string.scan_running else R.string.scan_now, summary) {
                    scope.launch { app.photos.scan() }
                }
            }

            // --- Prezentace ---
            item { Header(R.string.group_slideshow) }
            item {
                ActionRow(R.string.interval, intervalLabel(s.intervalSec)) { dialog = Dialog.Interval }
            }
            item {
                ActionRow(R.string.order, sortLabel(s.sortOrder)) {
                    choice(R.string.order, SortOrder.entries, s.sortOrder, { sortLabel(it) }) { st, v -> st.copy(sortOrder = v) }
                }
            }
            item {
                ActionRow(R.string.transition, transitionLabel(s.transition)) {
                    choice(R.string.transition, Transition.entries, s.transition, { transitionLabel(it) }) { st, v -> st.copy(transition = v) }
                }
            }
            item {
                ActionRow(R.string.transition_length, secondsLabel(s.transitionMs)) {
                    choice(R.string.transition_length, FrameSettings.TRANSITION_OPTIONS_MS, s.transitionMs, { secondsLabel(it) }) { st, v -> st.copy(transitionMs = v) }
                }
            }
            item {
                ActionRow(R.string.fit, fitLabel(s.fitMode)) {
                    choice(R.string.fit, FitMode.entries, s.fitMode, { fitLabel(it) }) { st, v -> st.copy(fitMode = v) }
                }
            }
            item { SwitchRow(R.string.blurred_background, stringResource(R.string.blurred_background_hint), s.blurredBackground) { v -> update { it.copy(blurredBackground = v) } } }
            item {
                ActionRow(R.string.caption, captionLabel(s.caption)) {
                    choice(R.string.caption, Caption.entries, s.caption, { captionLabel(it) }) { st, v -> st.copy(caption = v) }
                }
            }
            item { SwitchRow(R.string.new_first, stringResource(R.string.new_first_hint), s.newPhotosFirst) { v -> update { it.copy(newPhotosFirst = v) } } }

            // --- Čas a datum ---
            item { Header(R.string.group_clock) }
            item { SwitchRow(R.string.show_time, null, s.showTime) { v -> update { it.copy(showTime = v) } } }
            item {
                ActionRow(R.string.time_format, timeFormatLabel(s.timeFormat)) {
                    choice(R.string.time_format, TimeFormat.entries, s.timeFormat, { timeFormatLabel(it) }) { st, v -> st.copy(timeFormat = v) }
                }
            }
            item { SwitchRow(R.string.show_seconds, null, s.showSeconds) { v -> update { it.copy(showSeconds = v) } } }
            item {
                ActionRow(R.string.date_style, dateStyleLabel(s.dateStyle)) {
                    choice(R.string.date_style, DateStyle.entries, s.dateStyle, { dateStyleLabel(it) }) { st, v -> st.copy(dateStyle = v) }
                }
            }
            item {
                ActionRow(R.string.clock_position, positionLabel(s.clockPosition)) {
                    choice(R.string.clock_position, ClockPosition.entries, s.clockPosition, { positionLabel(it) }) { st, v -> st.copy(clockPosition = v) }
                }
            }
            item {
                ActionRow(R.string.clock_size, sizeLabel(s.clockSize)) {
                    choice(R.string.clock_size, ClockSize.entries, s.clockSize, { sizeLabel(it) }) { st, v -> st.copy(clockSize = v) }
                }
            }
            item {
                ActionRow(R.string.clock_color, colorLabel(s.clockColor)) {
                    choice(R.string.clock_color, ClockColor.entries, s.clockColor, { colorLabel(it) }) { st, v -> st.copy(clockColor = v) }
                }
            }

            // --- Displej a noc ---
            item { Header(R.string.group_display) }
            item { SwitchRow(R.string.brightness_system, null, s.brightness < 0) { v -> update { it.copy(brightness = if (v) -1f else 0.8f) } } }
            if (s.brightness >= 0) {
                item {
                    var value by remember(s.brightness) { mutableStateOf(s.brightness) }
                    Column(Modifier.widthIn(max = MAX_WIDTH).fillMaxWidth().padding(horizontal = 16.dp)) {
                        Text(stringResource(R.string.brightness_value, (value * 100).toInt()), style = MaterialTheme.typography.bodyMedium)
                        Slider(
                            value = value,
                            onValueChange = { value = it },
                            onValueChangeFinished = { update { it.copy(brightness = value) } },
                            valueRange = 0.05f..1f,
                        )
                    }
                }
            }
            item {
                ActionRow(R.string.night_mode, nightLabel(s.nightMode)) {
                    choice(R.string.night_mode, NightMode.entries, s.nightMode, { nightLabel(it) }) { st, v -> st.copy(nightMode = v) }
                }
            }
            if (s.nightMode != NightMode.OFF) {
                item {
                    ActionRow(R.string.night_from, timeLabel(s.nightStartMinutes)) {
                        TimePickerDialog(context, { _, h, m -> update { it.copy(nightStartMinutes = h * 60 + m) } },
                            s.nightStartMinutes / 60, s.nightStartMinutes % 60, android.text.format.DateFormat.is24HourFormat(context)).show()
                    }
                }
                item {
                    ActionRow(R.string.night_to, timeLabel(s.nightEndMinutes)) {
                        TimePickerDialog(context, { _, h, m -> update { it.copy(nightEndMinutes = h * 60 + m) } },
                            s.nightEndMinutes / 60, s.nightEndMinutes % 60, android.text.format.DateFormat.is24HourFormat(context)).show()
                    }
                }
                item {
                    ActionRow(R.string.night_clock, nightClockLabel(s.nightClock)) {
                        choice(R.string.night_clock, NightClock.entries, s.nightClock, { nightClockLabel(it) }) { st, v -> st.copy(nightClock = v) }
                    }
                }
                if (s.nightMode == NightMode.SCREEN_OFF && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && !canOverlay && !homeEnabled) {
                    item { Note(R.string.night_off_needs_permission) }
                }
            }
            item {
                ActionRow(R.string.orientation, orientationLabel(s.orientation)) {
                    choice(R.string.orientation, OrientationPref.entries, s.orientation, { orientationLabel(it) }) { st, v -> st.copy(orientation = v) }
                }
            }

            // --- Spouštění ---
            item { Header(R.string.group_start) }
            item { SwitchRow(R.string.autostart, stringResource(R.string.autostart_hint), s.autostartOnBoot) { v -> update { it.copy(autostartOnBoot = v) } } }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                item {
                    ActionRow(
                        R.string.overlay_permission,
                        stringResource(if (canOverlay) R.string.permission_granted else R.string.overlay_permission_hint),
                    ) {
                        context.startActivity(
                            Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:${context.packageName}")),
                        )
                    }
                }
            }
            if (Build.VERSION.SDK_INT >= 33 && !notificationsGranted) {
                item {
                    ActionRow(R.string.notification_permission, stringResource(R.string.notification_permission_hint)) {
                        notificationLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                    }
                }
            }
            item {
                SwitchRow(R.string.home_mode, stringResource(R.string.home_mode_hint), homeEnabled) { on ->
                    HomeMode.setEnabled(context, on)
                    resumeTick++
                    HomeMode.openHomeSettings(context)
                }
            }
            item {
                ActionRow(R.string.screensaver, stringResource(R.string.screensaver_hint)) {
                    runCatching { context.startActivity(Intent(Settings.ACTION_DREAM_SETTINGS)) }
                        .onFailure { context.startActivity(Intent(Settings.ACTION_DISPLAY_SETTINGS)) }
                }
            }

            // --- Zabezpečení ---
            item { Header(R.string.group_security) }
            item {
                if (pinHash == null) {
                    ActionRow(R.string.pin_enable, stringResource(R.string.pin_enable_hint)) { dialog = Dialog.SetPin }
                } else {
                    Column(Modifier.widthIn(max = MAX_WIDTH).fillMaxWidth()) {
                        ActionRow(R.string.pin_change, null) { dialog = Dialog.SetPin }
                        ActionRow(R.string.pin_disable, null) { scope.launch { app.settings.setPinHash(null) } }
                    }
                }
            }
            item { ActionRow(R.string.screen_pinning, stringResource(R.string.screen_pinning_hint)) { onPinScreen() } }

            // --- O aplikaci ---
            item { Header(R.string.group_about) }
            item { ActionRow(R.string.version, BuildConfig.VERSION_NAME) {} }
            item {
                val free = Formatter.formatShortFileSize(context, app.photos.freeBytes())
                Column(Modifier.widthIn(max = MAX_WIDTH).fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
                    Text(stringResource(R.string.diagnostics), style = MaterialTheme.typography.titleMedium)
                    Text(
                        stringResource(
                            R.string.diagnostics_body,
                            library.displayable.size, library.convertedCount, library.unsupportedCount, free,
                        ),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    val lines = remember(library.lastScanMillis) { app.log.recentLines().take(5) }
                    lines.forEach { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                    Spacer(Modifier.width(8.dp))
                    OutlinedButton(onClick = {
                        val uri = FileProvider.getUriForFile(context, "${context.packageName}.files", app.log.file)
                        val share = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_STREAM, uri)
                            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        context.startActivity(Intent.createChooser(share, context.getString(R.string.export_log)))
                    }) { Text(stringResource(R.string.export_log)) }
                }
            }
            item { ActionRow(R.string.licenses, stringResource(R.string.licenses_body)) {} }
            item { ActionRow(R.string.reset_defaults, null) { scope.launch { app.settings.resetToDefaults() } } }
            item { ActionRow(R.string.exit_app, stringResource(R.string.exit_app_hint)) { onExit() } }
        }
    }

    when (val d = dialog) {
        is Dialog.Choice<*> -> ChoiceDialogHost(d, onApply = { transform -> update(transform); dialog = null }, onDismiss = { dialog = null })
        Dialog.Interval -> IntervalDialog(
            currentSeconds = s.intervalSec,
            onSave = { sec -> update { it.copy(intervalSec = sec) }; dialog = null },
            onDismiss = { dialog = null },
        )
        Dialog.SetPin -> SetPinDialog(
            onSet = { pin ->
                dialog = null
                scope.launch {
                    val hash = withContext(Dispatchers.Default) { PinHasher.hash(pin) }
                    app.settings.setPinHash(hash)
                }
            },
            onDismiss = { dialog = null },
        )
        null -> Unit
    }
}

@Suppress("UNCHECKED_CAST")
@Composable
private fun ChoiceDialogHost(d: Dialog.Choice<*>, onApply: ((FrameSettings) -> FrameSettings) -> Unit, onDismiss: () -> Unit) {
    val choice = d as Dialog.Choice<Any?>
    ChoiceDialog(
        title = stringResource(choice.title),
        options = choice.options,
        selected = choice.selected,
        label = choice.label,
        onSelect = { value -> onApply { s -> choice.apply(s, value) } },
        onDismiss = onDismiss,
    )
}

private val MAX_WIDTH = 720.dp

@Composable
private fun Header(title: Int) {
    Column(Modifier.widthIn(max = MAX_WIDTH).fillMaxWidth().padding(top = 24.dp)) {
        HorizontalDivider()
        Text(
            stringResource(title),
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.padding(start = 16.dp, top = 16.dp, bottom = 4.dp),
        )
    }
}

@Composable
private fun ActionRow(title: Int, summary: String?, indent: Boolean = false, onClick: () -> Unit) {
    ListItem(
        headlineContent = { Text(stringResource(title)) },
        supportingContent = summary?.let { { Text(it) } },
        modifier = Modifier
            .widthIn(max = MAX_WIDTH)
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(start = if (indent) 24.dp else 0.dp),
    )
}

@Composable
private fun SwitchRow(title: Int, summary: String?, checked: Boolean, indent: Boolean = false, onChange: (Boolean) -> Unit) {
    ListItem(
        headlineContent = { Text(stringResource(title)) },
        supportingContent = summary?.let { { Text(it) } },
        trailingContent = { Switch(checked = checked, onCheckedChange = null) },
        modifier = Modifier
            .widthIn(max = MAX_WIDTH)
            .fillMaxWidth()
            .clickable { onChange(!checked) }
            .padding(start = if (indent) 24.dp else 0.dp),
    )
}

@Composable
private fun Note(text: Int) {
    Row(
        Modifier.widthIn(max = MAX_WIDTH).fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Icon(Icons.Filled.Warning, null, tint = MaterialTheme.colorScheme.error)
        Text(stringResource(text), style = MaterialTheme.typography.bodyMedium)
    }
}

// --- Popisky hodnot ---

@Composable
fun intervalLabel(sec: Int): String {
    val (value, unit) = SlideInterval.split(sec)
    return when (unit) {
        IntervalUnit.SECONDS -> stringResource(R.string.unit_seconds, value)
        IntervalUnit.MINUTES -> stringResource(R.string.unit_minutes, value)
        IntervalUnit.HOURS -> stringResource(R.string.unit_hours, value)
        IntervalUnit.DAYS -> stringResource(R.string.unit_days, value)
    }
}

@Composable
private fun unitName(unit: IntervalUnit) = stringResource(
    when (unit) {
        IntervalUnit.SECONDS -> R.string.unit_name_seconds
        IntervalUnit.MINUTES -> R.string.unit_name_minutes
        IntervalUnit.HOURS -> R.string.unit_name_hours
        IntervalUnit.DAYS -> R.string.unit_name_days
    },
)

/** Volně nastavitelný interval: rychlé předvolby nebo libovolné číslo a jednotka (5 s až 7 dní). */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun IntervalDialog(currentSeconds: Int, onSave: (Int) -> Unit, onDismiss: () -> Unit) {
    val (initValue, initUnit) = remember(currentSeconds) { SlideInterval.split(currentSeconds) }
    var text by remember { mutableStateOf(initValue.toString()) }
    var unit by remember { mutableStateOf(initUnit) }
    val seconds = text.toLongOrNull()?.let { SlideInterval.toSeconds(it, unit) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.interval)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FrameSettings.INTERVAL_PRESETS_SEC.forEach { preset ->
                        val (v, u) = SlideInterval.split(preset)
                        FilterChip(
                            selected = seconds == preset,
                            onClick = { text = v.toString(); unit = u },
                            label = { Text(intervalLabel(preset)) },
                        )
                    }
                }
                OutlinedTextField(
                    value = text,
                    onValueChange = { v -> text = v.filter { it.isDigit() }.take(6) },
                    singleLine = true,
                    isError = seconds == null,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    label = { Text(stringResource(R.string.interval_value)) },
                    supportingText = { Text(stringResource(R.string.interval_range)) },
                    modifier = Modifier.fillMaxWidth(),
                )
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    IntervalUnit.entries.forEach { u ->
                        FilterChip(selected = unit == u, onClick = { unit = u }, label = { Text(unitName(u)) })
                    }
                }
            }
        },
        confirmButton = {
            TextButton(enabled = seconds != null, onClick = { seconds?.let(onSave) }) { Text(stringResource(R.string.action_save)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) } },
    )
}

@Composable
private fun nightClockLabel(v: NightClock) = stringResource(
    when (v) {
        NightClock.NONE -> R.string.night_clock_none
        NightClock.DIMMED -> R.string.night_clock_dimmed
        NightClock.BRIGHT -> R.string.night_clock_bright
    },
)

@Composable
private fun minutesLabel(min: Int): String =
    if (min < 60) stringResource(R.string.unit_minutes, min) else stringResource(R.string.unit_hours, min / 60)

@Composable
private fun secondsLabel(ms: Int): String = stringResource(R.string.unit_seconds_decimal, ms / 1000f)

@Composable
private fun timeLabel(minutes: Int): String = "%d:%02d".format(minutes / 60, minutes % 60)

@Composable
private fun sortLabel(v: SortOrder) = stringResource(
    when (v) {
        SortOrder.RANDOM -> R.string.order_random
        SortOrder.DATE_NEWEST -> R.string.order_newest
        SortOrder.DATE_OLDEST -> R.string.order_oldest
        SortOrder.NAME -> R.string.order_name
    },
)

@Composable
private fun transitionLabel(v: Transition) = stringResource(
    when (v) {
        Transition.CROSSFADE -> R.string.transition_crossfade
        Transition.SLIDE -> R.string.transition_slide
        Transition.NONE -> R.string.transition_none
    },
)

@Composable
private fun fitLabel(v: FitMode) = stringResource(
    when (v) {
        FitMode.FIT -> R.string.fit_fit
        FitMode.FILL -> R.string.fit_fill
        FitMode.SMART -> R.string.fit_smart
    },
)

@Composable
private fun captionLabel(v: Caption) = stringResource(
    when (v) {
        Caption.NONE -> R.string.caption_none
        Caption.DATE -> R.string.caption_date
        Caption.FOLDER -> R.string.caption_folder
        Caption.BOTH -> R.string.caption_both
    },
)

@Composable
private fun timeFormatLabel(v: TimeFormat) = stringResource(
    when (v) {
        TimeFormat.SYSTEM -> R.string.time_format_system
        TimeFormat.H24 -> R.string.time_format_24
        TimeFormat.H12 -> R.string.time_format_12
    },
)

@Composable
private fun dateStyleLabel(v: DateStyle) = stringResource(
    when (v) {
        DateStyle.NONE -> R.string.date_none
        DateStyle.SHORT -> R.string.date_short
        DateStyle.LONG -> R.string.date_long
    },
)

@Composable
private fun positionLabel(v: ClockPosition) = stringResource(
    when (v) {
        ClockPosition.TOP_START -> R.string.position_top_start
        ClockPosition.TOP_END -> R.string.position_top_end
        ClockPosition.BOTTOM_START -> R.string.position_bottom_start
        ClockPosition.BOTTOM_END -> R.string.position_bottom_end
        ClockPosition.BOTTOM_CENTER -> R.string.position_bottom_center
    },
)

@Composable
private fun sizeLabel(v: ClockSize) = stringResource(
    when (v) {
        ClockSize.SMALL -> R.string.size_small
        ClockSize.MEDIUM -> R.string.size_medium
        ClockSize.LARGE -> R.string.size_large
    },
)

@Composable
private fun colorLabel(v: ClockColor) = stringResource(
    when (v) {
        ClockColor.AUTO -> R.string.color_auto
        ClockColor.WHITE -> R.string.color_white
        ClockColor.BLACK -> R.string.color_black
    },
)

@Composable
private fun nightLabel(v: NightMode) = stringResource(
    when (v) {
        NightMode.OFF -> R.string.night_off
        NightMode.DIM -> R.string.night_dim
        NightMode.SCREEN_OFF -> R.string.night_screen_off
    },
)

@Composable
private fun orientationLabel(v: OrientationPref) = stringResource(
    when (v) {
        OrientationPref.AUTO -> R.string.orientation_auto
        OrientationPref.LANDSCAPE -> R.string.orientation_landscape
        OrientationPref.PORTRAIT -> R.string.orientation_portrait
    },
)
