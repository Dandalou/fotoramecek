package cz.fotoramecek.ui

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.core.content.IntentCompat
import androidx.lifecycle.lifecycleScope
import cz.fotoramecek.R
import cz.fotoramecek.frameApp
import cz.fotoramecek.ui.common.importMessage
import kotlinx.coroutines.launch

/** „Sdílet do Fotorámečku“: přijme obrázky z galerie nebo jiné aplikace a uloží je do knihovny. */
class ShareReceiverActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val uris = when (intent?.action) {
            Intent.ACTION_SEND -> listOfNotNull(IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java))
            Intent.ACTION_SEND_MULTIPLE -> IntentCompat.getParcelableArrayListExtra(intent, Intent.EXTRA_STREAM, Uri::class.java).orEmpty()
            else -> emptyList()
        }.filter { it.scheme == "content" } // Jen obsah poskytnutý jinou aplikací, žádné cesty k souborům.

        if (uris.isEmpty()) {
            finish()
            return
        }
        val app = applicationContext
        Toast.makeText(app, getString(R.string.import_running, uris.size), Toast.LENGTH_SHORT).show()
        // Oprávnění ke sdíleným URI platí jen po dobu života této aktivity, proto se zavře až po importu.
        lifecycleScope.launch {
            val result = frameApp.photos.importToLibrary(uris)
            Toast.makeText(app, importMessage(app, result), Toast.LENGTH_LONG).show()
            finish()
        }
    }
}
