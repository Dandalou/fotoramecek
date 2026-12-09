package cz.fotoramecek.data

import android.content.Context
import cz.fotoramecek.core.PlaylistState
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** Uloží pozici v kole, aby prezentace po restartu pokračovala, kde skončila. */
class PlaybackStore(context: Context) {
    private val file = File(context.applicationContext.filesDir, "playback.json")

    fun read(): PlaylistState? = runCatching {
        if (!file.exists()) return null
        val o = JSONObject(file.readText())
        val order = o.getJSONArray("order")
        PlaylistState(
            round = o.optInt("round"),
            order = List(order.length()) { order.getString(it) },
            position = o.optInt("position", -1),
            lastShownId = if (o.has("last")) o.getString("last") else null,
        )
    }.getOrNull()

    fun write(state: PlaylistState) {
        runCatching {
            val o = JSONObject()
                .put("round", state.round)
                .put("order", JSONArray(state.order))
                .put("position", state.position)
            state.lastShownId?.let { o.put("last", it) }
            val tmp = File(file.parentFile, "playback.json.tmp")
            tmp.writeText(o.toString())
            if (!tmp.renameTo(file)) {
                file.delete()
                tmp.renameTo(file)
            }
        }
    }
}
