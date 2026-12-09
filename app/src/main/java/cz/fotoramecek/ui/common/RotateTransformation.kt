package cz.fotoramecek.ui.common

import android.graphics.Bitmap
import android.graphics.Matrix
import coil3.size.Size
import coil3.transform.Transformation

/** Otočí načtený obrázek o 90/180/270° (ruční otočení fotky uživatelem). */
class RotateTransformation(private val degrees: Int) : Transformation() {
    override val cacheKey: String = "rotate-$degrees"

    override suspend fun transform(input: Bitmap, size: Size): Bitmap = rotate(input, degrees)

    companion object {
        fun rotate(input: Bitmap, degrees: Int): Bitmap {
            if (degrees % 360 == 0) return input
            val matrix = Matrix().apply { postRotate(degrees.toFloat()) }
            return Bitmap.createBitmap(input, 0, 0, input.width, input.height, matrix, true)
        }
    }
}
