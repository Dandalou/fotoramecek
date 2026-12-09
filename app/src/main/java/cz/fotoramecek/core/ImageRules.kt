package cz.fotoramecek.core

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt

enum class FitMode { FIT, FILL, SMART }

object SmartFit {
    /** Tolerance rozdílu poměru stran, do které režim Chytré fotku ořízne. */
    const val TOLERANCE = 0.15

    /** true = vyplnit obrazovku (oříznout), false = zobrazit celou fotku s pozadím. */
    fun shouldFill(mode: FitMode, imageW: Int, imageH: Int, viewW: Int, viewH: Int): Boolean {
        if (imageW <= 0 || imageH <= 0 || viewW <= 0 || viewH <= 0) return mode == FitMode.FILL
        return when (mode) {
            FitMode.FIT -> false
            FitMode.FILL -> true
            FitMode.SMART -> {
                val imageRatio = imageW.toDouble() / imageH
                val viewRatio = viewW.toDouble() / viewH
                abs(imageRatio - viewRatio) / viewRatio <= TOLERANCE
            }
        }
    }
}

data class Size(val width: Int, val height: Int)

object ImageSizing {
    const val IMPORT_MAX_LONG_SIDE = 2560

    /** Delší strana importované fotky: 2560 px, nebo rozlišení displeje, je-li větší. */
    fun importLongSide(screenW: Int, screenH: Int): Int = max(IMPORT_MAX_LONG_SIDE, max(screenW, screenH))

    /** Rozměry po zmenšení tak, aby delší strana nepřesáhla [maxLongSide]; nikdy nezvětšuje. */
    fun scaledSize(srcW: Int, srcH: Int, maxLongSide: Int): Size {
        require(srcW > 0 && srcH > 0 && maxLongSide > 0)
        val longSide = max(srcW, srcH)
        if (longSide <= maxLongSide) return Size(srcW, srcH)
        val scale = maxLongSide.toDouble() / longSide
        return Size(
            (srcW * scale).roundToInt().coerceAtLeast(1),
            (srcH * scale).roundToInt().coerceAtLeast(1),
        )
    }

    /** Největší mocnina dvou pro BitmapFactory.inSampleSize, po které je delší strana stále >= cíl. */
    fun inSampleSize(srcW: Int, srcH: Int, maxLongSide: Int): Int {
        val longSide = max(srcW, srcH)
        var sample = 1
        while (longSide / (sample * 2) >= maxLongSide) sample *= 2
        return sample
    }

    /** Rozměry po otočení podle EXIF (90 a 270 stupňů prohodí strany). */
    fun orientedSize(w: Int, h: Int, rotationDegrees: Int): Size =
        if (rotationDegrees % 180 != 0) Size(h, w) else Size(w, h)
}

/** Které formáty umí daná verze Androidu dekódovat. */
object SupportedFormats {
    private val always = setOf("image/jpeg", "image/jpg", "image/png", "image/webp", "image/bmp", "image/x-ms-bmp", "image/gif")
    private val heif = setOf("image/heic", "image/heif", "image/heic-sequence", "image/heif-sequence")
    private const val AVIF = "image/avif"

    private val extensionToMime = mapOf(
        "jpg" to "image/jpeg", "jpeg" to "image/jpeg", "png" to "image/png", "webp" to "image/webp",
        "bmp" to "image/bmp", "gif" to "image/gif", "heic" to "image/heic", "heif" to "image/heif",
        "avif" to AVIF,
    )

    fun mimeFor(name: String, declaredMime: String?): String? {
        val mime = declaredMime?.lowercase()
        if (mime != null && mime.startsWith("image/")) return mime
        val ext = name.substringAfterLast('.', "").lowercase()
        return extensionToMime[ext]
    }

    fun isImage(name: String, declaredMime: String?): Boolean = mimeFor(name, declaredMime) != null

    fun isSupported(mime: String, sdkInt: Int): Boolean {
        val m = mime.lowercase()
        return when {
            m in always -> true
            m in heif -> sdkInt >= 28
            m == AVIF -> sdkInt >= 31
            else -> false
        }
    }
}

/** Ruční otočení fotky uživatelem (nemění originál, ukládá se do indexu). */
object Rotation {
    /** Přičte otočení a vrátí hodnotu 0, 90, 180 nebo 270. */
    fun add(current: Int, delta: Int): Int {
        val r = ((current + delta) % 360 + 360) % 360
        return (r / 90) * 90
    }
}

/** Volně nastavitelný interval prezentace: číslo + jednotka. */
enum class IntervalUnit(val seconds: Int) { SECONDS(1), MINUTES(60), HOURS(3600), DAYS(86_400) }

object SlideInterval {
    const val MIN_SECONDS = 5
    const val MAX_SECONDS = 7 * 86_400

    /** Převede hodnotu a jednotku na sekundy; null, když je mimo povolený rozsah. */
    fun toSeconds(value: Long, unit: IntervalUnit): Int? {
        if (value <= 0) return null
        val total = value * unit.seconds
        return if (total in MIN_SECONDS..MAX_SECONDS) total.toInt() else null
    }

    /** Největší jednotka, kterou jde interval vyjádřit celým číslem (pro zobrazení a úpravy). */
    fun split(seconds: Int): Pair<Int, IntervalUnit> {
        val unit = IntervalUnit.entries.reversed().first { seconds % it.seconds == 0 }
        return Pair(seconds / unit.seconds, unit)
    }
}
