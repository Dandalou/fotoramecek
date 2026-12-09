package cz.fotoramecek

import android.graphics.Bitmap
import android.net.Uri
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import cz.fotoramecek.ui.common.RotateTransformation
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/** Ruční otočení fotky: mění zobrazení, ne originál, a přežije sken. */
@RunWith(AndroidJUnit4::class)
class RotationTest {
    private val target = InstrumentationRegistry.getInstrumentation().targetContext

    @Test
    fun transformationSwapsDimensions() {
        val src = Bitmap.createBitmap(40, 20, Bitmap.Config.ARGB_8888)
        val r90 = RotateTransformation.rotate(src, 90)
        assertEquals(20, r90.width)
        assertEquals(40, r90.height)
        val r180 = RotateTransformation.rotate(src, 180)
        assertEquals(40, r180.width)
        assertTrue(RotateTransformation.rotate(src, 0) === src)
    }

    @Test
    fun rotationIsStoredAndSurvivesRescan() = runBlocking {
        val app = target.applicationContext as FrameApp
        // Fotka v knihovně (JPEG vytvořený testem).
        val bmp = Bitmap.createBitmap(64, 32, Bitmap.Config.ARGB_8888)
        val input = File(target.cacheDir, "rot_src.jpg")
        input.outputStream().use { bmp.compress(Bitmap.CompressFormat.JPEG, 90, it) }
        val result = app.photos.importToLibrary(listOf(Uri.fromFile(input)))
        assertEquals(1, result.imported)

        val photo = app.photos.state.value.photos.filter { it.isLibrary }.maxBy { it.lastModified }
        val originalBytes = File(Uri.parse(photo.uri).path!!).readBytes()

        app.photos.rotate(setOf(photo.id), 90)
        app.photos.rotate(setOf(photo.id), 90)
        app.photos.rotate(setOf(photo.id), 90)
        assertEquals(270, app.photos.state.value.photos.first { it.id == photo.id }.rotation)

        app.photos.scan()
        assertEquals(270, app.photos.state.value.photos.first { it.id == photo.id }.rotation)

        // Originál zůstal beze změny.
        assertTrue(originalBytes.contentEquals(File(Uri.parse(photo.uri).path!!).readBytes()))

        app.photos.rotate(setOf(photo.id), 90)
        assertEquals(0, app.photos.state.value.photos.first { it.id == photo.id }.rotation)
        app.photos.deleteFromLibrary(setOf(photo.id))
    }
}
