package cz.fotoramecek.ui.slideshow

import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.blur
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import coil3.SingletonImageLoader
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import coil3.request.transformations
import cz.fotoramecek.ui.common.RotateTransformation
import cz.fotoramecek.R
import cz.fotoramecek.core.SmartFit
import cz.fotoramecek.data.Caption
import cz.fotoramecek.data.NightClock
import cz.fotoramecek.data.NightMode
import cz.fotoramecek.data.Photo
import cz.fotoramecek.data.Transition
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.text.DateFormat
import java.util.Date
import kotlin.math.abs

/** Celá obrazovka rámečku. Používá ji hlavní aktivita i spořič obrazovky. */
@Composable
fun SlideshowScreen(
    state: SlideshowState,
    onNext: () -> Unit,
    onPrevious: () -> Unit,
    onTogglePause: () -> Unit,
    onRefresh: () -> Unit,
    onOpenSettings: () -> Unit,
    onRotate: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var controlsNonce by remember { mutableIntStateOf(0) }
    var controlsVisible by remember { mutableStateOf(false) }
    var infoVisible by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    val swipeThreshold = with(density) { 80.dp.toPx() }

    fun showControls() {
        controlsVisible = true
        controlsNonce++
    }

    LaunchedEffect(controlsNonce) {
        if (controlsVisible) {
            delay(CONTROLS_TIMEOUT_MILLIS)
            controlsVisible = false
            infoVisible = false
        }
    }

    // Zpět aplikaci neukončí, jen ukáže ovládání.
    BackHandler { showControls() }

    PrefetchNext(state.upcoming)

    val nightDim = state.night && state.settings.nightMode != NightMode.OFF

    // Ovládání leží na černé/fotce: vždy tmavé barvy, nezávisle na motivu systému.
    MaterialTheme(colorScheme = darkColorScheme()) {
    Box(
        modifier = modifier
            .fillMaxSize()
            .background(Color.Black)
            .pointerInput(Unit) {
                var longPressFired = false
                detectTapGestures(
                    onPress = {
                        longPressFired = false
                        val job: Job = scope.launch {
                            delay(LONG_PRESS_MILLIS)
                            longPressFired = true
                            onOpenSettings()
                        }
                        tryAwaitRelease()
                        job.cancel()
                    },
                    onTap = {
                        if (!longPressFired) {
                            if (controlsVisible) {
                                controlsVisible = false
                                infoVisible = false
                            } else {
                                showControls()
                            }
                        }
                    },
                )
            }
            .pointerInput(Unit) {
                var total = 0f
                detectHorizontalDragGestures(
                    onDragStart = { total = 0f },
                    onDragEnd = {
                        if (abs(total) > swipeThreshold) {
                            if (total < 0) onNext() else onPrevious()
                        }
                    },
                    onHorizontalDrag = { change, amount ->
                        change.consume()
                        total += amount
                    },
                )
            },
    ) {
        when {
            nightDim -> Unit // Černá obrazovka, jen hodiny.
            state.empty -> EmptyState(onOpenSettings = onOpenSettings, onRefresh = onRefresh)
            state.current != null -> PhotoStage(state)
        }

        val nightClock = state.settings.nightClock
        val showClock = if (nightDim) nightClock != NightClock.NONE else state.settings.showTime
        if (showClock) {
            ClockOverlay(
                settings = state.settings,
                photoUri = if (nightDim) null else state.current?.uri,
                photoRotation = state.current?.rotation ?: 0,
                dimmed = nightDim && nightClock == NightClock.DIMMED,
                forceWhite = nightDim,
                modifier = Modifier.fillMaxSize(),
            )
        }

        if (!nightDim && state.settings.caption != Caption.NONE && state.current != null) {
            CaptionText(state.current, state.settings.caption, Modifier.align(Alignment.BottomStart))
        }

        AnimatedVisibility(
            visible = controlsVisible,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 24.dp),
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                if (infoVisible && state.current != null) {
                    PhotoInfo(state.current, state.unsupportedCount)
                    Spacer(Modifier.height(12.dp))
                }
                ControlBar(
                    paused = state.paused,
                    onPrevious = { onPrevious(); showControls() },
                    onTogglePause = { onTogglePause(); showControls() },
                    onNext = { onNext(); showControls() },
                    onRotate = { onRotate(); showControls() },
                    onInfo = { infoVisible = !infoVisible; showControls() },
                    onSettings = onOpenSettings,
                )
            }
        }
    }
    }
}

@Composable
private fun PhotoStage(state: SlideshowState) {
    val settings = state.settings
    val duration = settings.transitionMs
    AnimatedContent(
        targetState = state.current,
        contentKey = { it?.id },
        transitionSpec = {
            when (settings.transition) {
                Transition.NONE -> EnterTransition.None togetherWith ExitTransition.None
                Transition.CROSSFADE -> fadeIn(tween(duration)) togetherWith fadeOut(tween(duration))
                Transition.SLIDE -> {
                    val dir = state.direction
                    (slideInHorizontally(tween(duration)) { dir * it } + fadeIn(tween(duration))) togetherWith
                        (slideOutHorizontally(tween(duration)) { -dir * it } + fadeOut(tween(duration)))
                }
            }
        },
        label = "photo",
        modifier = Modifier.fillMaxSize(),
    ) { photo ->
        if (photo != null) PhotoView(photo, state)
    }
}

@Composable
private fun PhotoView(photo: Photo, state: SlideshowState) {
    val settings = state.settings
    val context = LocalContext.current
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val viewW = constraints.maxWidth
        val viewH = constraints.maxHeight
        var fill by remember(photo.id, photo.rotation) { mutableStateOf<Boolean?>(null) }
        val full = remember(photo.uri, photo.rotation) { photoRequest(context, photo) }

        if (settings.blurredBackground && fill != true) {
            // Rozmazané pozadí: na Androidu 12+ efekt blur, na starších levně zvětšená zmenšenina.
            val small = remember(photo.uri, photo.rotation) {
                photoRequest(context, photo) { size(BACKGROUND_SIZE_PX, BACKGROUND_SIZE_PX) }
            }
            AsyncImage(
                model = small,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .fillMaxSize()
                    .then(if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) Modifier.blur(24.dp) else Modifier),
            )
            Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.35f)))
        }

        AsyncImage(
            model = full,
            contentDescription = photo.name,
            contentScale = if (fill == true) ContentScale.Crop else ContentScale.Fit,
            onSuccess = { success ->
                val size = success.painter.intrinsicSize
                fill = SmartFit.shouldFill(settings.fitMode, size.width.toInt(), size.height.toInt(), viewW, viewH)
            },
            modifier = Modifier.fillMaxSize().alpha(if (fill == null) 0f else 1f),
        )
    }
}

/** Načte další fotku dopředu, aby přechod nikdy neukázal prázdnou obrazovku. */
@Composable
private fun PrefetchNext(upcoming: Photo?) {
    val context = LocalContext.current
    val metrics = context.resources.displayMetrics
    LaunchedEffect(upcoming?.uri, upcoming?.rotation) {
        val photo = upcoming ?: return@LaunchedEffect
        val request = photoRequest(context, photo) { size(metrics.widthPixels, metrics.heightPixels) }
        SingletonImageLoader.get(context).enqueue(request)
    }
}

@Composable
private fun ControlBar(
    paused: Boolean,
    onPrevious: () -> Unit,
    onTogglePause: () -> Unit,
    onNext: () -> Unit,
    onRotate: () -> Unit,
    onInfo: () -> Unit,
    onSettings: () -> Unit,
) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        contentColor = MaterialTheme.colorScheme.onSurface,
        shape = RoundedCornerShape(28.dp),
        tonalElevation = 3.dp,
    ) {
        Row(Modifier.padding(horizontal = 8.dp, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            IconButton(onClick = onPrevious) {
                Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, stringResource(R.string.action_previous))
            }
            IconButton(onClick = onTogglePause) {
                if (paused) {
                    Icon(Icons.Filled.PlayArrow, stringResource(R.string.action_play))
                } else {
                    Icon(PauseIcon, stringResource(R.string.action_pause))
                }
            }
            IconButton(onClick = onNext) {
                Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, stringResource(R.string.action_next))
            }
            IconButton(onClick = onRotate) {
                Icon(RotateIcon, stringResource(R.string.action_rotate))
            }
            IconButton(onClick = onInfo) {
                Icon(Icons.Filled.Info, stringResource(R.string.action_info))
            }
            IconButton(onClick = onSettings) {
                Icon(Icons.Filled.Settings, stringResource(R.string.action_settings))
            }
        }
    }
}

@Composable
private fun PhotoInfo(photo: Photo, unsupported: Int) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        contentColor = MaterialTheme.colorScheme.onSurface,
        shape = RoundedCornerShape(16.dp),
    ) {
        Column(Modifier.padding(16.dp).widthIn(max = 420.dp)) {
            Text(photo.name, style = MaterialTheme.typography.titleSmall)
            val date = DateFormat.getDateTimeInstance(DateFormat.LONG, DateFormat.SHORT).format(Date(photo.dateTaken))
            Text(date, style = MaterialTheme.typography.bodyMedium)
            val source = if (photo.isLibrary) stringResource(R.string.source_library) else photo.folderName
            Text(source, style = MaterialTheme.typography.bodyMedium)
            if (unsupported > 0) {
                Text(
                    stringResource(R.string.info_unsupported, unsupported),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }
        }
    }
}

@Composable
private fun CaptionText(photo: Photo, caption: Caption, modifier: Modifier) {
    val date = DateFormat.getDateInstance(DateFormat.LONG).format(Date(photo.dateTaken))
    val folder = if (photo.isLibrary) stringResource(R.string.source_library) else photo.folderName
    val text = when (caption) {
        Caption.DATE -> date
        Caption.FOLDER -> folder
        Caption.BOTH -> "$date · $folder"
        Caption.NONE -> return
    }
    OutlinedText(text, MaterialTheme.typography.titleMedium, Color.White, modifier.padding(24.dp))
}

@Composable
private fun EmptyState(onOpenSettings: () -> Unit, onRefresh: () -> Unit) {
    Box(Modifier.fillMaxSize().padding(32.dp), contentAlignment = Alignment.Center) {
        Surface(
            color = MaterialTheme.colorScheme.surfaceContainer,
            contentColor = MaterialTheme.colorScheme.onSurface,
            shape = RoundedCornerShape(24.dp),
        ) {
            Column(
                Modifier.padding(32.dp).widthIn(max = 520.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(stringResource(R.string.empty_title), style = MaterialTheme.typography.headlineSmall, textAlign = TextAlign.Center)
                Text(stringResource(R.string.empty_body), style = MaterialTheme.typography.bodyLarge, textAlign = TextAlign.Center)
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Button(onClick = onOpenSettings) { Text(stringResource(R.string.action_settings)) }
                    IconButton(onClick = onRefresh) { Icon(Icons.Filled.Refresh, stringResource(R.string.action_refresh)) }
                }
            }
        }
    }
}

/** Požadavek na načtení fotky včetně ručního otočení (stejný klíč mezipaměti pro předčtení i zobrazení). */
internal fun photoRequest(
    context: android.content.Context,
    photo: Photo,
    configure: ImageRequest.Builder.() -> Unit = {},
): ImageRequest = ImageRequest.Builder(context)
    .data(photo.uri)
    .apply { if (photo.rotation != 0) transformations(RotateTransformation(photo.rotation)) }
    .apply(configure)
    .build()

private const val CONTROLS_TIMEOUT_MILLIS = 5_000L
private const val LONG_PRESS_MILLIS = 2_000L
private const val BACKGROUND_SIZE_PX = 48
