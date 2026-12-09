package cz.fotoramecek.core

import java.time.LocalTime
import java.time.ZonedDateTime

/** Časový plán nočního režimu; funguje přes půlnoc i přes přechod letního času. */
object NightSchedule {

    fun isNight(time: LocalTime, start: LocalTime, end: LocalTime): Boolean = when {
        start == end -> false
        start < end -> time >= start && time < end
        else -> time >= start || time < end
    }

    fun isNight(now: ZonedDateTime, start: LocalTime, end: LocalTime): Boolean =
        isNight(now.toLocalTime(), start, end)

    /**
     * Nejbližší okamžik po [now], kdy se noční režim zapne nebo vypne.
     * Čas, který v den přechodu na letní čas neexistuje, se posune o hodinu dopředu
     * (chování [ZonedDateTime.of]).
     */
    fun nextChange(now: ZonedDateTime, start: LocalTime, end: LocalTime): ZonedDateTime? {
        if (start == end) return null
        val zone = now.zone
        val date = now.toLocalDate()
        return (0L..2L).asSequence()
            .flatMap { d -> sequenceOf(start, end).map { t -> ZonedDateTime.of(date.plusDays(d), t, zone) } }
            .filter { it.isAfter(now) }
            .minOrNull()
    }
}
