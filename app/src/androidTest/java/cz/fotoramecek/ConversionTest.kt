package cz.fotoramecek

import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import androidx.exifinterface.media.ExifInterface
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import cz.fotoramecek.data.DiagnosticsLog
import cz.fotoramecek.data.HeifAdapter
import cz.fotoramecek.data.ImageConverter
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * Převod fotek na skutečném Androidu. Testovací soubory generuje CI (ImageMagick, heif-enc, exiftool)
 * do src/androidTest/assets před spuštěním testů.
 */
@RunWith(AndroidJUnit4::class)
class ConversionTest {
    private val target = InstrumentationRegistry.getInstrumentation().targetContext
    private val testContext = InstrumentationRegistry.getInstrumentation().context
    private val converter = ImageConverter(target.contentResolver, DiagnosticsLog(target))

    private fun hasAsset(name: String) = testContext.assets.list("")?.contains(name) == true

    private fun asset(name: String): Uri {
        val file = File(target.cacheDir, "in_$name")
        testContext.assets.open(name).use { input -> file.outputStream().use { input.copyTo(it) } }
        return Uri.fromFile(file)
    }

    private fun out(name: String) = File(target.cacheDir, name).apply { delete() }

    @Test
    fun jpegIsRotatedByExifAndLosesGps() {
        assumeTrue(hasAsset("rotated_gps.jpg"))
        val result = converter.convert(asset("rotated_gps.jpg"), "image/jpeg", 2560, out("o1.jpg"))
        assertTrue("výsledek: $result", result is ImageConverter.Result.Ok)
        result as ImageConverter.Result.Ok
        // Zdroj 400 × 300 s orientací 6 (otočit o 90°) -> 300 × 400.
        assertEquals(300, result.width)
        assertEquals(400, result.height)
        val exif = ExifInterface(result.file)
        assertNull(exif.getAttribute(ExifInterface.TAG_GPS_LATITUDE))
        assertEquals("2024:05:01 10:00:00", exif.getAttribute(ExifInterface.TAG_DATETIME_ORIGINAL))
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(result.file.path, bounds)
        assertEquals("image/jpeg", bounds.outMimeType)
    }

    @Test
    fun largeJpegIsDownscaled() {
        assumeTrue(hasAsset("large.jpg"))
        val result = converter.convert(asset("large.jpg"), "image/jpeg", 2560, out("o2.jpg")) as ImageConverter.Result.Ok
        assertEquals(2560, maxOf(result.width, result.height))
    }

    @Test
    fun pngIsConvertedToJpeg() {
        assumeTrue(hasAsset("transparent.png"))
        val result = converter.convert(asset("transparent.png"), "image/png", 2560, out("o3.jpg"))
        assertTrue("výsledek: $result", result is ImageConverter.Result.Ok)
    }

    @Test
    fun heicIsConvertedOnEveryVersion() {
        assumeTrue(hasAsset("photo.heic"))
        // Na Androidu 8 musí převod zvládnout knihovna avif-coder.
        if (Build.VERSION.SDK_INT < 28) assertTrue("dekodér HEIC chybí", HeifAdapter.isAvailable)
        assertTrue(converter.canConvert("image/heic"))
        val result = converter.convert(asset("photo.heic"), "image/heic", 2560, out("o4.jpg"))
        assertTrue("výsledek: $result", result is ImageConverter.Result.Ok)
        result as ImageConverter.Result.Ok
        assertEquals(640, result.width)
        assertEquals(480, result.height)
    }

    @Test
    fun garbageIsReportedNotCrashing() {
        val bad = File(target.cacheDir, "bad.jpg").apply { writeText("tohle není obrázek") }
        val result = converter.convert(Uri.fromFile(bad), "image/jpeg", 2560, out("o5.jpg"))
        assertTrue("výsledek: $result", result !is ImageConverter.Result.Ok)
    }

    @Test
    fun importToLibraryAddsPhotosToSlideshowIndex() = runBlocking {
        assumeTrue(hasAsset("rotated_gps.jpg"))
        val app = target.applicationContext as FrameApp
        val before = app.photos.state.value.photos.count { it.isLibrary }
        val uris = buildList {
            add(asset("rotated_gps.jpg"))
            if (hasAsset("photo.heic")) add(asset("photo.heic"))
        }
        val result = app.photos.importToLibrary(uris)
        assertEquals(uris.size, result.imported)
        val library = app.photos.state.value.photos.filter { it.isLibrary }
        assertEquals(before + uris.size, library.size)
        assertTrue(library.all { it.displayable })
        app.photos.deleteFromLibrary(library.map { it.id }.toSet())
    }
}
