package cz.fotoramecek.core

import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale

enum class TimeFormat { SYSTEM, H24, H12 }
enum class DateStyle { NONE, SHORT, LONG }

/** Formátování hodin a data podle nastavení a jazyka zařízení. */
object ClockFormat {

    fun time(now: LocalDateTime, use24h: Boolean, seconds: Boolean, locale: Locale): String {
        val pattern = when {
            use24h && seconds -> "H:mm:ss"
            use24h -> "H:mm"
            seconds -> "h:mm:ss a"
            else -> "h:mm a"
        }
        return now.format(DateTimeFormatter.ofPattern(pattern, locale))
    }

    fun date(now: LocalDateTime, style: DateStyle, locale: Locale): String? {
        val czech = locale.language == "cs" || locale.language == "sk"
        val formatter = when (style) {
            DateStyle.NONE -> return null
            DateStyle.LONG -> DateTimeFormatter.ofPattern(if (czech) "EEEE d. MMMM" else "EEEE, MMMM d", locale)
            DateStyle.SHORT -> if (czech) {
                DateTimeFormatter.ofPattern("d. M. yyyy", locale)
            } else {
                DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).withLocale(locale)
            }
        }
        return now.format(formatter)
    }

    /** Milisekundy do začátku další minuty (nebo sekundy), aby hodiny nikdy neujížděly. */
    fun millisToNextTick(nowMillis: Long, seconds: Boolean): Long {
        val unit = if (seconds) 1_000L else 60_000L
        return unit - (nowMillis % unit)
    }

    /** Posun proti vypálení: každých 10 minut jiná pozice v mřížce 3 × 3 px. */
    fun burnInOffset(nowMillis: Long, stepPx: Int = 3): Pair<Int, Int> {
        val slot = ((nowMillis / 600_000L) % 9).toInt()
        return Pair((slot % 3 - 1) * stepPx, (slot / 3 - 1) * stepPx)
    }

    /** Relativní jas sRGB (0–1); nad 0,6 se použije tmavé písmo. */
    fun luminance(r: Int, g: Int, b: Int): Double {
        fun ch(c: Int): Double {
            val v = c / 255.0
            return if (v <= 0.03928) v / 12.92 else Math.pow((v + 0.055) / 1.055, 2.4)
        }
        return 0.2126 * ch(r) + 0.7152 * ch(g) + 0.0722 * ch(b)
    }

    const val DARK_TEXT_THRESHOLD = 0.6
}
