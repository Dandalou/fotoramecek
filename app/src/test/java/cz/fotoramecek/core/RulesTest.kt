package cz.fotoramecek.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime
import java.util.Locale

class NightScheduleTest {
    private val t = { s: String -> LocalTime.parse(s) }
    private val prague = ZoneId.of("Europe/Prague")

    @Test
    fun acrossMidnight() {
        assertTrue(NightSchedule.isNight(t("22:00"), t("22:00"), t("07:00")))
        assertTrue(NightSchedule.isNight(t("03:15"), t("22:00"), t("07:00")))
        assertFalse(NightSchedule.isNight(t("07:00"), t("22:00"), t("07:00")))
        assertFalse(NightSchedule.isNight(t("12:00"), t("22:00"), t("07:00")))
        assertFalse(NightSchedule.isNight(t("21:59"), t("22:00"), t("07:00")))
    }

    @Test
    fun sameDayWindowAndDisabled() {
        assertTrue(NightSchedule.isNight(t("13:30"), t("13:00"), t("15:00")))
        assertFalse(NightSchedule.isNight(t("15:00"), t("13:00"), t("15:00")))
        assertFalse(NightSchedule.isNight(t("13:30"), t("10:00"), t("10:00")))
        assertNull(NightSchedule.nextChange(ZonedDateTime.now(prague), t("10:00"), t("10:00")))
    }

    @Test
    fun nextChangeDuringDayIsTonight() {
        val now = ZonedDateTime.of(LocalDate.of(2026, 12, 9), t("12:00"), prague)
        assertEquals(ZonedDateTime.of(LocalDate.of(2026, 12, 9), t("22:00"), prague), NightSchedule.nextChange(now, t("22:00"), t("07:00")))
    }

    @Test
    fun nextChangeAtNightIsMorning() {
        val now = ZonedDateTime.of(LocalDate.of(2026, 12, 9), t("23:00"), prague)
        assertEquals(ZonedDateTime.of(LocalDate.of(2026, 12, 10), t("07:00"), prague), NightSchedule.nextChange(now, t("22:00"), t("07:00")))
    }

    @Test
    fun springForwardNightIsOneHourShorter() {
        // 29. 3. 2026: v Praze 2:00 -> 3:00.
        val evening = ZonedDateTime.of(LocalDate.of(2026, 3, 28), t("23:00"), prague)
        val morning = NightSchedule.nextChange(evening, t("22:00"), t("07:00"))!!
        assertEquals(LocalDateTime.of(2026, 3, 29, 7, 0), morning.toLocalDateTime())
        assertEquals(7L, java.time.Duration.between(evening, morning).toHours())
    }

    @Test
    fun startInsideSpringGapShiftsForward() {
        val evening = ZonedDateTime.of(LocalDate.of(2026, 3, 29), t("01:00"), prague)
        val start = NightSchedule.nextChange(evening, t("02:30"), t("06:00"))!!
        assertEquals(LocalDateTime.of(2026, 3, 29, 3, 30), start.toLocalDateTime())
    }

    @Test
    fun fallBackNightIsOneHourLonger() {
        // 25. 10. 2026: v Praze 3:00 -> 2:00.
        val evening = ZonedDateTime.of(LocalDate.of(2026, 10, 24), t("23:00"), prague)
        val morning = NightSchedule.nextChange(evening, t("22:00"), t("07:00"))!!
        assertEquals(9L, java.time.Duration.between(evening, morning).toHours())
    }
}

class SmartFitTest {
    @Test
    fun smartFillsSimilarRatios() {
        // 16:9 na displeji 16:10 se liší o 11 % -> vyplnit.
        assertTrue(SmartFit.shouldFill(FitMode.SMART, 1920, 1080, 1280, 800))
        // 4:3 na 16:10 se liší o 16,7 % -> celá fotka.
        assertFalse(SmartFit.shouldFill(FitMode.SMART, 4000, 3000, 1280, 800))
        // Fotka na výšku na displeji na šířku se nikdy neořízne.
        assertFalse(SmartFit.shouldFill(FitMode.SMART, 3000, 4000, 1280, 800))
        // Na výšku na výšku -> vyplnit.
        assertTrue(SmartFit.shouldFill(FitMode.SMART, 3000, 4000, 800, 1066))
    }

    @Test
    fun fixedModes() {
        assertFalse(SmartFit.shouldFill(FitMode.FIT, 1280, 800, 1280, 800))
        assertTrue(SmartFit.shouldFill(FitMode.FILL, 3000, 4000, 1280, 800))
        assertFalse(SmartFit.shouldFill(FitMode.SMART, 0, 0, 1280, 800))
    }
}

class ImageSizingTest {
    @Test
    fun scaledSizeKeepsAspectAndNeverUpscales() {
        assertEquals(Size(2560, 1920), ImageSizing.scaledSize(4000, 3000, 2560))
        assertEquals(Size(1440, 2560), ImageSizing.scaledSize(3024, 5376, 2560))
        assertEquals(Size(800, 600), ImageSizing.scaledSize(800, 600, 2560))
        assertEquals(Size(2560, 1), ImageSizing.scaledSize(20000, 2, 2560))
    }

    @Test
    fun inSampleSizeStaysAboveTarget() {
        assertEquals(2, ImageSizing.inSampleSize(8160, 6120, 2560)) // 50 Mpx -> 4080
        assertEquals(1, ImageSizing.inSampleSize(4000, 3000, 2560))
        assertEquals(4, ImageSizing.inSampleSize(12000, 9000, 2560))
    }

    @Test
    fun importLongSideUsesBiggerOfDefaultAndScreen() {
        assertEquals(2560, ImageSizing.importLongSide(1280, 800))
        assertEquals(2960, ImageSizing.importLongSide(1848, 2960))
    }

    @Test
    fun orientedSizeSwapsOnQuarterTurns() {
        assertEquals(Size(3000, 4000), ImageSizing.orientedSize(4000, 3000, 90))
        assertEquals(Size(4000, 3000), ImageSizing.orientedSize(4000, 3000, 180))
    }
}

class SlideIntervalTest {
    @Test
    fun freeIntervalWithinRange() {
        assertEquals(5, SlideInterval.toSeconds(5, IntervalUnit.SECONDS))
        assertEquals(90 * 60, SlideInterval.toSeconds(90, IntervalUnit.MINUTES))
        assertEquals(3 * 3600, SlideInterval.toSeconds(3, IntervalUnit.HOURS))
        assertEquals(7 * 86_400, SlideInterval.toSeconds(7, IntervalUnit.DAYS))
        assertNull(SlideInterval.toSeconds(4, IntervalUnit.SECONDS))
        assertNull(SlideInterval.toSeconds(8, IntervalUnit.DAYS))
        assertNull(SlideInterval.toSeconds(0, IntervalUnit.MINUTES))
        assertNull(SlideInterval.toSeconds(Long.MAX_VALUE / 2, IntervalUnit.DAYS))
    }

    @Test
    fun splitPicksLargestWholeUnit() {
        assertEquals(Pair(90, IntervalUnit.MINUTES), SlideInterval.split(5400))
        assertEquals(Pair(2, IntervalUnit.HOURS), SlideInterval.split(7200))
        assertEquals(Pair(1, IntervalUnit.DAYS), SlideInterval.split(86_400))
        assertEquals(Pair(45, IntervalUnit.SECONDS), SlideInterval.split(45))
    }
}

class RotationTest {
    @Test
    fun rotationWrapsAndSnapsToQuarterTurns() {
        assertEquals(90, Rotation.add(0, 90))
        assertEquals(0, Rotation.add(270, 90))
        assertEquals(270, Rotation.add(0, -90))
        assertEquals(180, Rotation.add(450, 90))
        assertEquals(90, Rotation.add(100, 0))
    }
}

class SupportedFormatsTest {
    @Test
    fun heicNeedsAndroid9AvifNeeds12() {
        assertFalse(SupportedFormats.isSupported("image/heic", 26))
        assertFalse(SupportedFormats.isSupported("image/heif", 27))
        assertTrue(SupportedFormats.isSupported("image/heic", 28))
        assertFalse(SupportedFormats.isSupported("image/avif", 30))
        assertTrue(SupportedFormats.isSupported("image/avif", 31))
        assertTrue(SupportedFormats.isSupported("image/jpeg", 26))
        assertTrue(SupportedFormats.isSupported("IMAGE/PNG", 26))
        assertFalse(SupportedFormats.isSupported("image/svg+xml", 36))
    }

    @Test
    fun mimeFromExtensionWhenUnknown() {
        assertEquals("image/heic", SupportedFormats.mimeFor("IMG_0001.HEIC", "application/octet-stream"))
        assertEquals("image/jpeg", SupportedFormats.mimeFor("dovolená.jpg", null))
        assertNull(SupportedFormats.mimeFor("poznámky.txt", "text/plain"))
    }
}

class PinHasherTest {
    @Test
    fun hashAndVerify() {
        val stored = PinHasher.hash("1234", iterations = 1000)
        assertTrue(PinHasher.verify("1234", stored))
        assertFalse(PinHasher.verify("1235", stored))
        assertFalse(stored.contains("1234:"))
    }

    @Test
    fun saltMakesHashesDifferent() {
        assertTrue(PinHasher.hash("123456", iterations = 1000) != PinHasher.hash("123456", iterations = 1000))
    }

    @Test
    fun rejectsInvalidPinsAndGarbage() {
        assertFalse(PinHasher.isValidPin("123"))
        assertFalse(PinHasher.isValidPin("1234567"))
        assertFalse(PinHasher.isValidPin("12a4"))
        assertFalse(PinHasher.verify("1234", "nesmysl"))
        assertFalse(PinHasher.verify("1234", "v1:x:y:z"))
        assertFalse(PinHasher.verify("1234", "v2:PBKDF2WithHmacSHA256:10:zz:00"))
        assertFalse(PinHasher.verify("1234", "v2:MD5:10:00:00"))
    }

    @Test
    fun sha1FallbackForAndroid7Works() {
        val stored = PinHasher.hash("4321", iterations = 1000, algorithm = "PBKDF2WithHmacSHA1")
        assertTrue(stored.startsWith("v2:PBKDF2WithHmacSHA1:"))
        assertTrue(PinHasher.verify("4321", stored))
        assertFalse(PinHasher.verify("4322", stored))
    }

    @Test
    fun limiterLocksAfterFiveFailures() {
        val limiter = PinAttemptLimiter()
        repeat(4) { limiter.onFailure(0) }
        assertFalse(limiter.isLocked(0))
        limiter.onFailure(0)
        assertTrue(limiter.isLocked(59_999))
        assertFalse(limiter.isLocked(60_000))
        assertEquals(30_000, limiter.remainingLockMillis(30_000))
    }
}

class ScanDiffTest {
    @Test
    fun classifiesFiles() {
        val now = 1_000_000_000L
        val previous = mapOf("a" to (10L to 100L), "b" to (20L to 200L), "gone" to (5L to 5L))
        val scanned = listOf(
            ScannedFile("a", "a.jpg", 10, 100, "image/jpeg"),
            ScannedFile("b", "b.jpg", 25, 300, "image/jpeg"),
            ScannedFile("c", "c.jpg", 30, 400, "image/jpeg"),
            ScannedFile("copying", "d.jpg", 40, now - 2_000, "image/jpeg"),
            ScannedFile("empty", "e.jpg", 0, 500, "image/jpeg"),
        )
        val r = ScanDiff.diff(previous, scanned, now)
        assertEquals(listOf("a"), r.unchanged)
        assertEquals(listOf("b", "c"), r.changed.map { it.id })
        assertEquals(listOf("copying", "empty"), r.postponed.map { it.id })
        assertEquals(setOf("gone"), r.removed)
    }

    @Test
    fun ownFilesAreNeverPostponedForFreshness() {
        val now = 1_000_000L
        val r = ScanDiff.diff(emptyMap(), listOf(ScannedFile("new", "n.jpg", 10, now - 100, "image/jpeg")), now, freshMillis = 0)
        assertEquals(listOf("new"), r.changed.map { it.id })
    }
}

class ClockFormatTest {
    private val at = LocalDateTime.of(2026, 12, 9, 7, 5, 9)
    private val cs = Locale("cs", "CZ")

    @Test
    fun czechFormats() {
        assertEquals("7:05", ClockFormat.time(at, use24h = true, seconds = false, locale = cs))
        assertEquals("7:05:09", ClockFormat.time(at, use24h = true, seconds = true, locale = cs))
        assertEquals("středa 9. prosince", ClockFormat.date(at, DateStyle.LONG, cs))
        assertEquals("9. 12. 2026", ClockFormat.date(at, DateStyle.SHORT, cs))
        assertNull(ClockFormat.date(at, DateStyle.NONE, cs))
    }

    @Test
    fun englishFormats() {
        assertEquals("7:05 AM", ClockFormat.time(at, use24h = false, seconds = false, locale = Locale.US))
        assertEquals("Wednesday, December 9", ClockFormat.date(at, DateStyle.LONG, Locale.US))
    }

    @Test
    fun tickAlignsToMinute() {
        assertEquals(60_000L, ClockFormat.millisToNextTick(120_000L, seconds = false))
        assertEquals(1L, ClockFormat.millisToNextTick(179_999L, seconds = false))
        assertEquals(500L, ClockFormat.millisToNextTick(1_500L, seconds = true))
    }

    @Test
    fun burnInOffsetStaysSmallAndMoves() {
        val offsets = (0 until 9).map { ClockFormat.burnInOffset(it * 600_000L) }
        assertEquals(9, offsets.toSet().size)
        assertTrue(offsets.all { (x, y) -> x in -3..3 && y in -3..3 })
    }

    @Test
    fun luminanceExtremes() {
        assertEquals(0.0, ClockFormat.luminance(0, 0, 0), 1e-9)
        assertEquals(1.0, ClockFormat.luminance(255, 255, 255), 1e-9)
        assertTrue(ClockFormat.luminance(240, 240, 230) > ClockFormat.DARK_TEXT_THRESHOLD)
    }
}
