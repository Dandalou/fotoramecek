package cz.fotoramecek.data

import android.content.ContentResolver
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.graphics.Matrix
import android.net.Uri
import android.os.Build
import androidx.exifinterface.media.ExifInterface
import cz.fotoramecek.core.ImageSizing
import cz.fotoramecek.core.SupportedFormats
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Převod fotky do JPEG zmenšeného na danou delší stranu, se správnou orientací
 * a bez metadat kromě data pořízení (GPS a další EXIF se nepřenáší).
 */
class ImageConverter(
    private val resolver: ContentResolver,
    private val log: DiagnosticsLog,
) {
    sealed interface Result {
        data class Ok(val file: File, val width: Int, val height: Int, val dateTaken: Long?) : Result
        data object Unsupported : Result
        data class Failed(val reason: String) : Result
    }

    /** Umí platforma tento typ dekódovat sama? */
    fun platformDecodes(mime: String): Boolean = SupportedFormats.isSupported(mime, Build.VERSION.SDK_INT)

    /** Lze typ zobrazit, ať už přímo, nebo po převodu? */
    fun canConvert(mime: String): Boolean =
        platformDecodes(mime) || (isHeifOrAvif(mime) && HeifAdapter.isAvailable)

    fun isHeifOrAvif(mime: String): Boolean {
        val m = mime.lowercase()
        return m.startsWith("image/hei") || m == "image/avif"
    }

    fun convert(source: Uri, mime: String, maxLongSide: Int, target: File): Result {
        val dateTaken = readExifDate(source)
        val decoded: Bitmap? = try {
            when {
                isHeifOrAvif(mime) && Build.VERSION.SDK_INT >= Build.VERSION_CODES.P && platformDecodes(mime) ->
                    decodeWithImageDecoder(source, maxLongSide)
                isHeifOrAvif(mime) -> decodeWithHeifAdapter(source, maxLongSide)
                platformDecodes(mime) -> decodeWithBitmapFactory(source, maxLongSide)
                else -> return Result.Unsupported
            }
        } catch (oom: OutOfMemoryError) {
            log.log("Nedostatek paměti při převodu $source")
            return Result.Failed("out of memory")
        } catch (e: Exception) {
            log.log("Převod selhal: $source", e)
            return Result.Failed(e.message ?: e.javaClass.simpleName)
        }
        val bitmap = decoded ?: return Result.Unsupported

        return try {
            target.parentFile?.mkdirs()
            val tmp = File(target.parentFile, target.name + ".tmp")
            FileOutputStream(tmp).use { out ->
                if (!bitmap.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, out)) {
                    return Result.Failed("compress")
                }
            }
            if (dateTaken != null) {
                runCatching {
                    val exif = ExifInterface(tmp)
                    val text = EXIF_DATE.get()!!.format(Date(dateTaken))
                    exif.setAttribute(ExifInterface.TAG_DATETIME_ORIGINAL, text)
                    exif.setAttribute(ExifInterface.TAG_DATETIME, text)
                    exif.saveAttributes()
                }
            }
            if (!tmp.renameTo(target)) {
                tmp.copyTo(target, overwrite = true)
                tmp.delete()
            }
            Result.Ok(target, bitmap.width, bitmap.height, dateTaken)
        } catch (e: Exception) {
            log.log("Uložení převedené fotky selhalo", e)
            Result.Failed(e.message ?: "write")
        } finally {
            bitmap.recycle()
        }
    }

    /** Datum pořízení z EXIF; null, když chybí nebo soubor EXIF nemá. */
    fun readExifDate(uri: Uri): Long? = runCatching {
        resolver.openInputStream(uri)?.use { stream ->
            val exif = ExifInterface(stream)
            val raw = exif.getAttribute(ExifInterface.TAG_DATETIME_ORIGINAL)
                ?: exif.getAttribute(ExifInterface.TAG_DATETIME)
            raw?.let { EXIF_DATE.get()!!.parse(it)?.time }
        }
    }.getOrNull()

    private fun readRotation(uri: Uri): Pair<Int, Boolean> = runCatching {
        resolver.openInputStream(uri)?.use { stream ->
            val exif = ExifInterface(stream)
            Pair(exif.rotationDegrees, exif.isFlipped)
        }
    }.getOrNull() ?: Pair(0, false)

    private fun decodeWithBitmapFactory(uri: Uri, maxLongSide: Int): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        val options = BitmapFactory.Options().apply {
            inSampleSize = ImageSizing.inSampleSize(bounds.outWidth, bounds.outHeight, maxLongSide)
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        val decoded = resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, options) } ?: return null
        val (rotation, flipped) = readRotation(uri)
        return transform(decoded, rotation, flipped, maxLongSide)
    }

    @androidx.annotation.RequiresApi(Build.VERSION_CODES.P)
    private fun decodeWithImageDecoder(uri: Uri, maxLongSide: Int): Bitmap {
        // ImageDecoder sám použije orientaci uloženou v souboru.
        val source = ImageDecoder.createSource(resolver, uri)
        return ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
            val size = ImageSizing.scaledSize(info.size.width, info.size.height, maxLongSide)
            decoder.setTargetSize(size.width, size.height)
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
        }
    }

    private fun decodeWithHeifAdapter(uri: Uri, maxLongSide: Int): Bitmap? {
        if (!HeifAdapter.isAvailable) return null
        val bytes = resolver.openInputStream(uri)?.use { it.readBytes() } ?: return null
        val size = HeifAdapter.size(bytes)
        val target = if (size != null) ImageSizing.scaledSize(size.first, size.second, maxLongSide) else null
        return HeifAdapter.decode(bytes, target?.width ?: maxLongSide, target?.height ?: maxLongSide)
    }

    private fun transform(src: Bitmap, rotation: Int, flipped: Boolean, maxLongSide: Int): Bitmap {
        val size = ImageSizing.scaledSize(src.width, src.height, maxLongSide)
        val scale = size.width.toFloat() / src.width
        if (rotation == 0 && !flipped && scale == 1f) return src
        val matrix = Matrix().apply {
            postScale(if (flipped) -scale else scale, scale)
            postRotate(rotation.toFloat())
        }
        val out = Bitmap.createBitmap(src, 0, 0, src.width, src.height, matrix, true)
        if (out !== src) src.recycle()
        return out
    }

    companion object {
        const val JPEG_QUALITY = 90
        private val EXIF_DATE = ThreadLocal.withInitial { SimpleDateFormat("yyyy:MM:dd HH:mm:ss", Locale.US) }
    }
}

/**
 * Adaptér na knihovnu avif-coder (HEIC/AVIF na Androidu 8). Knihovna mezi verzemi měnila
 * název třídy, proto se hledá za běhu; když chybí, převod se přeskočí a fotka se počítá
 * mezi nepodporované.
 */
object HeifAdapter {
    private val candidates = listOf(
        "com.radzivon.bartoshyk.avif.coder.HeifCoder",
        "com.radzivon.bartoshyk.avif.coder.Coder",
        "io.github.awxkee.avif.coder.HeifCoder",
    )

    private val coder: Any? by lazy {
        candidates.firstNotNullOfOrNull { name ->
            runCatching { Class.forName(name).getDeclaredConstructor().newInstance() }.getOrNull()
        }
    }

    val isAvailable: Boolean get() = coder != null

    /** (šířka, výška), nebo null. */
    fun size(bytes: ByteArray): Pair<Int, Int>? = runCatching {
        val c = coder ?: return null
        val result = c.javaClass.methods.first { it.name == "getSize" && it.parameterTypes.size == 1 }.invoke(c, bytes)
        when (result) {
            is android.util.Size -> Pair(result.width, result.height)
            else -> null
        }
    }.getOrNull()

    fun decode(bytes: ByteArray, width: Int, height: Int): Bitmap? = runCatching {
        val c = coder ?: return null
        val methods = c.javaClass.methods
        val sampled = methods.firstOrNull {
            it.name == "decodeSampled" && it.parameterTypes.size >= 3 &&
                it.parameterTypes[0] == ByteArray::class.java &&
                it.parameterTypes[1] == Int::class.javaPrimitiveType &&
                it.parameterTypes[2] == Int::class.javaPrimitiveType
        }
        if (sampled != null) {
            val args = arrayOfNulls<Any>(sampled.parameterTypes.size)
            args[0] = bytes; args[1] = width; args[2] = height
            // Volitelné parametry (barevný formát, režim škálování) – první hodnota výčtu.
            for (i in 3 until args.size) {
                args[i] = sampled.parameterTypes[i].enumConstants?.firstOrNull()
            }
            sampled.invoke(c, *args) as? Bitmap
        } else {
            val plain = methods.first { it.name == "decode" && it.parameterTypes.size == 1 && it.parameterTypes[0] == ByteArray::class.java }
            plain.invoke(c, bytes) as? Bitmap
        }
    }.getOrNull()
}
