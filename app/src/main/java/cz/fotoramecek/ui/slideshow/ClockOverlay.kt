package cz.fotoramecek.ui.slideshow

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import coil3.SingletonImageLoader
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.request.allowHardware
import coil3.toBitmap
import cz.fotoramecek.core.ClockFormat
import cz.fotoramecek.core.TimeFormat
import cz.fotoramecek.data.ClockColor
import cz.fotoramecek.data.ClockPosition
import cz.fotoramecek.data.ClockSize
import cz.fotoramecek.data.FrameSettings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId

/** Hodiny a datum nad fotkou; obnovují se přesně na začátku minuty (sekundy). */
@Composable
fun ClockOverlay(settings: FrameSettings, photoUri: String?, dimmed: Boolean, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val locale = LocalConfiguration.current.locales[0]
    var nowMillis by remember { mutableLongStateOf(System.currentTimeMillis()) }
    var zoneVersion by remember { mutableStateOf(0) }

    LaunchedEffect(settings.showSeconds) {
        while (true) {
            nowMillis = System.currentTimeMillis()
            delay(ClockFormat.millisToNextTick(System.currentTimeMillis(), settings.showSeconds))
        }
    }

    // Okamžitá reakce na změnu času, časového pásma a jazyka.
    DisposableEffect(Unit) {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(c: Context, intent: Intent) {
                nowMillis = System.currentTimeMillis()
                zoneVersion++
            }
        }
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_TIME_CHANGED)
            addAction(Intent.ACTION_TIMEZONE_CHANGED)
            addAction(Intent.ACTION_LOCALE_CHANGED)
        }
        ContextCompat.registerReceiver(context, receiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
        onDispose { context.unregisterReceiver(receiver) }
    }

    val now = remember(nowMillis, zoneVersion) {
        LocalDateTime.ofInstant(Instant.ofEpochMilli(nowMillis), ZoneId.systemDefault())
    }
    val use24h = when (settings.timeFormat) {
        TimeFormat.SYSTEM -> android.text.format.DateFormat.is24HourFormat(context)
        TimeFormat.H24 -> true
        TimeFormat.H12 -> false
    }
    val time = ClockFormat.time(now, use24h, settings.showSeconds, locale)
    val date = ClockFormat.date(now, settings.dateStyle, locale)

    val textColor = when {
        dimmed -> Color.White.copy(alpha = 0.35f)
        settings.clockColor == ClockColor.WHITE -> Color.White
        settings.clockColor == ClockColor.BLACK -> Color(0xFF111111)
        else -> autoColor(photoUri, settings.clockPosition)
    }

    val (dx, dy) = ClockFormat.burnInOffset(nowMillis)
    val alignment = when (settings.clockPosition) {
        ClockPosition.TOP_START -> Alignment.TopStart
        ClockPosition.TOP_END -> Alignment.TopEnd
        ClockPosition.BOTTOM_START -> Alignment.BottomStart
        ClockPosition.BOTTOM_END -> Alignment.BottomEnd
        ClockPosition.BOTTOM_CENTER -> Alignment.BottomCenter
    }
    val horizontal = when (settings.clockPosition) {
        ClockPosition.TOP_START, ClockPosition.BOTTOM_START -> Alignment.Start
        ClockPosition.BOTTOM_CENTER -> Alignment.CenterHorizontally
        else -> Alignment.End
    }
    val timeSize: TextUnit = when (settings.clockSize) {
        ClockSize.SMALL -> 40.sp
        ClockSize.MEDIUM -> 64.sp
        ClockSize.LARGE -> 104.sp
    }

    Box(modifier.padding(horizontal = 32.dp, vertical = 24.dp)) {
        Column(
            Modifier.align(alignment).offset { IntOffset(dx, dy) },
            horizontalAlignment = horizontal,
        ) {
            OutlinedText(
                time,
                TextStyle(fontSize = timeSize, fontWeight = FontWeight.Light, lineHeight = timeSize),
                textColor,
                shadow = !dimmed,
            )
            if (date != null) {
                OutlinedText(
                    date,
                    TextStyle(fontSize = timeSize * 0.34f, fontWeight = FontWeight.Normal),
                    textColor,
                    shadow = !dimmed,
                )
            }
        }
    }
}

/** Bílé písmo na tmavé fotce, tmavé na světlé: změří jas fotky v rohu s hodinami. */
@Composable
private fun autoColor(photoUri: String?, position: ClockPosition): Color {
    val context = LocalContext.current
    var dark by remember(photoUri, position) { mutableStateOf(false) }
    LaunchedEffect(photoUri, position) {
        if (photoUri == null) return@LaunchedEffect
        dark = withContext(Dispatchers.Default) {
            runCatching {
                val request = ImageRequest.Builder(context)
                    .data(photoUri)
                    .size(SAMPLE, SAMPLE)
                    .allowHardware(false)
                    .build()
                val result = SingletonImageLoader.get(context).execute(request) as? SuccessResult ?: return@runCatching false
                val bitmap = result.image.toBitmap()
                val w = bitmap.width
                val h = bitmap.height
                val xs = when (position) {
                    ClockPosition.TOP_START, ClockPosition.BOTTOM_START -> 0 until w / 2
                    ClockPosition.BOTTOM_CENTER -> w / 4 until w * 3 / 4
                    else -> w / 2 until w
                }
                val ys = if (position == ClockPosition.TOP_START || position == ClockPosition.TOP_END) 0 until h / 3 else h * 2 / 3 until h
                var sum = 0.0
                var n = 0
                for (y in ys) for (x in xs) {
                    val p = bitmap.getPixel(x, y)
                    sum += ClockFormat.luminance((p shr 16) and 0xFF, (p shr 8) and 0xFF, p and 0xFF)
                    n++
                }
                n > 0 && sum / n > ClockFormat.DARK_TEXT_THRESHOLD
            }.getOrDefault(false)
        }
    }
    return if (dark) Color(0xFF111111) else Color.White
}

@Composable
fun OutlinedText(text: String, style: TextStyle, color: Color, modifier: Modifier = Modifier, shadow: Boolean = true) {
    val shadowColor = if (color.red + color.green + color.blue > 1.5f) Color.Black.copy(alpha = 0.6f) else Color.White.copy(alpha = 0.5f)
    Text(
        text = text,
        color = color,
        style = if (shadow) style.copy(shadow = Shadow(shadowColor, Offset(0f, 2f), 8f)) else style,
        modifier = modifier,
    )
}

/** Ikona pauzy (v základní sadě Material ikon chybí). */
val PauseIcon: ImageVector by lazy {
    ImageVector.Builder(name = "Pause", defaultWidth = 24.dp, defaultHeight = 24.dp, viewportWidth = 24f, viewportHeight = 24f)
        .apply {
            path(fill = SolidColor(Color.Black)) {
                moveTo(6f, 5f); lineTo(10f, 5f); lineTo(10f, 19f); lineTo(6f, 19f); close()
                moveTo(14f, 5f); lineTo(18f, 5f); lineTo(18f, 19f); lineTo(14f, 19f); close()
            }
        }
        .build()
}

private const val SAMPLE = 24
