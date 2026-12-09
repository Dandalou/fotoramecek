package cz.fotoramecek.data

import android.content.Context
import android.util.Log
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Lokální log (žádná data neopouštějí zařízení). Rotuje při 256 kB. */
class DiagnosticsLog(context: Context) {
    private val dir = File(context.filesDir, "logs").apply { mkdirs() }
    val file = File(dir, "fotoramecek.log")
    private val previous = File(dir, "fotoramecek.1.log")
    private val recent = ArrayDeque<String>()
    private val format = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US)

    @Synchronized
    fun log(message: String, error: Throwable? = null) {
        val line = buildString {
            append(format.format(Date())).append("  ").append(message)
            if (error != null) append(" | ").append(error.javaClass.simpleName).append(": ").append(error.message)
        }
        Log.i(TAG, line, error)
        recent.addLast(line)
        while (recent.size > MAX_RECENT) recent.removeFirst()
        runCatching {
            if (file.length() > MAX_BYTES) {
                previous.delete()
                file.renameTo(previous)
            }
            file.appendText(line + "\n")
            if (error != null) file.appendText(Log.getStackTraceString(error) + "\n")
        }
    }

    @Synchronized
    fun recentLines(): List<String> = recent.toList().asReversed()

    companion object {
        private const val TAG = "Fotoramecek"
        private const val MAX_BYTES = 256 * 1024L
        private const val MAX_RECENT = 50
    }
}
