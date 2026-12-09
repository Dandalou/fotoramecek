package cz.fotoramecek.data

import android.content.Context
import android.net.Uri
import android.os.StatFs
import android.provider.DocumentsContract
import cz.fotoramecek.core.ImageSizing
import cz.fotoramecek.core.ScanDiff
import cz.fotoramecek.core.ScannedFile
import cz.fotoramecek.core.SupportedFormats
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

enum class PhotoStatus { OK, CONVERTED, UNSUPPORTED, FAILED }

data class Photo(
    val id: String,
    val sourceKey: String,
    /** Adresa, ze které se fotka zobrazuje (u převedených soubor JPEG v aplikaci). */
    val uri: String,
    val name: String,
    val folderName: String,
    val size: Long,
    val lastModified: Long,
    val dateTaken: Long,
    val mime: String,
    val status: PhotoStatus,
    val hidden: Boolean = false,
    /** Ruční otočení ve stupních po směru hodinových ručiček (0, 90, 180, 270). */
    val rotation: Int = 0,
) {
    val isLibrary: Boolean get() = sourceKey == LIBRARY_KEY
    val displayable: Boolean get() = !hidden && (status == PhotoStatus.OK || status == PhotoStatus.CONVERTED)

    companion object {
        const val LIBRARY_KEY = "library"
    }
}

data class LibraryState(
    val photos: List<Photo> = emptyList(),
    val lastScanMillis: Long = 0,
    val scanning: Boolean = false,
    /** Složky, ke kterým aplikace ztratila přístup (treeUri). */
    val lostFolders: Set<String> = emptySet(),
    val loaded: Boolean = false,
) {
    val displayable: List<Photo> get() = photos.filter { it.displayable }
    val unsupportedCount: Int get() = photos.count { it.status == PhotoStatus.UNSUPPORTED || it.status == PhotoStatus.FAILED }
    val convertedCount: Int get() = photos.count { it.status == PhotoStatus.CONVERTED }
}

data class ImportResult(val imported: Int, val unsupported: Int, val failed: Int, val noSpace: Boolean)

/**
 * Spojuje všechny zdroje fotek (složky přes SAF a knihovnu v aplikaci), drží index
 * a ten ukládá do souboru, aby pořadí a metadata přežila restart.
 */
class PhotoRepository(
    context: Context,
    private val settings: SettingsRepository,
    private val log: DiagnosticsLog,
) {
    private val app = context.applicationContext
    private val resolver = app.contentResolver
    private val converter = ImageConverter(resolver, log)
    private val indexFile = File(app.filesDir, "index.json")
    val libraryDir = File(app.filesDir, "library").apply { mkdirs() }
    private val convertedDir = File(app.filesDir, "converted").apply { mkdirs() }
    private val mutex = Mutex()

    private val _state = MutableStateFlow(LibraryState())
    val state: StateFlow<LibraryState> = _state.asStateFlow()

    private val displayLongSide: Int
        get() {
            val m = app.resources.displayMetrics
            return ImageSizing.importLongSide(m.widthPixels, m.heightPixels)
        }

    suspend fun load() = withContext(Dispatchers.IO) {
        mutex.withLock {
            if (_state.value.loaded) return@withLock
            val (photos, lastScan) = readIndex()
            _state.value = LibraryState(photos = photos, lastScanMillis = lastScan, loaded = true)
        }
    }

    /** Přeskenuje všechny zdroje. Bezpečné volat souběžně – druhé volání počká. */
    suspend fun scan() = withContext(Dispatchers.IO) {
        load()
        mutex.withLock {
            _state.update { it.copy(scanning = true) }
            try {
                val config = settings.current()
                val previous = _state.value.photos
                val byKey = previous.groupBy { it.sourceKey }
                val result = ArrayList<Photo>(previous.size)
                val lost = HashSet<String>()
                val persisted = resolver.persistedUriPermissions.filter { it.isReadPermission }.map { it.uri.toString() }.toSet()

                for (folder in config.folders.filter { it.enabled }) {
                    val old = byKey[folder.treeUri].orEmpty()
                    if (folder.treeUri !in persisted) {
                        lost += folder.treeUri
                        continue
                    }
                    val scanned = runCatching { listTree(Uri.parse(folder.treeUri), folder.includeSubfolders) }
                        .onFailure { log.log("Sken složky ${folder.name} selhal", it) }
                        .getOrNull()
                    if (scanned == null) {
                        lost += folder.treeUri
                        continue
                    }
                    result += merge(folder.treeUri, folder.name, old, scanned)
                }

                val libraryFiles = libraryDir.listFiles { f -> f.isFile && !f.name.endsWith(".tmp") }.orEmpty().map { f ->
                    TreeFile(
                        ScannedFile("l:${f.name}", f.name, f.length(), f.lastModified(), "image/jpeg"),
                        Uri.fromFile(f).toString(),
                    )
                }
                // Soubory knihovny zapisuje aplikace sama atomicky, nemusí čekat na dokopírování.
                result += merge(Photo.LIBRARY_KEY, "", byKey[Photo.LIBRARY_KEY].orEmpty(), libraryFiles, freshMillis = 0)

                // Převedené soubory, které už nepatří žádné fotce.
                val keep = result.filter { it.status == PhotoStatus.CONVERTED }.map { File(Uri.parse(it.uri).path ?: "").name }.toSet()
                convertedDir.listFiles()?.filter { it.name !in keep }?.forEach { it.delete() }

                val now = System.currentTimeMillis()
                _state.value = LibraryState(photos = result, lastScanMillis = now, lostFolders = lost, loaded = true)
                writeIndex(result, now)
                log.log("Sken: ${result.size} souborů, ${_state.value.displayable.size} k zobrazení, ${_state.value.unsupportedCount} nepodporovaných")
            } finally {
                _state.update { it.copy(scanning = false) }
            }
        }
    }

    private data class TreeFile(val file: ScannedFile, val uri: String)

    private fun merge(
        sourceKey: String, folderName: String, old: List<Photo>, scanned: List<TreeFile>,
        freshMillis: Long = ScanDiff.FRESH_FILE_MILLIS,
    ): List<Photo> {
        val oldById = old.associateBy { it.id }
        val previous = old.associate { it.id to Pair(it.size, it.lastModified) }
        val diff = ScanDiff.diff(previous, scanned.map { it.file }, System.currentTimeMillis(), freshMillis)
        val uriById = scanned.associate { it.file.id to it.uri }
        val out = ArrayList<Photo>(scanned.size)

        for (id in diff.unchanged) oldById[id]?.let { out += it }
        for (file in diff.postponed) oldById[file.id]?.let { out += it }
        for (file in diff.changed) {
            val mime = SupportedFormats.mimeFor(file.name, file.mime) ?: continue
            val sourceUri = Uri.parse(uriById.getValue(file.id))
            val hidden = oldById[file.id]?.hidden ?: false
            out += when {
                // HEIC a AVIF se vždy převedou do JPEG (spolehlivé zobrazení na všech zařízeních).
                converter.platformDecodes(mime) && !converter.isHeifOrAvif(mime) -> Photo(
                    id = file.id, sourceKey = sourceKey, uri = sourceUri.toString(), name = file.name,
                    folderName = folderName, size = file.size, lastModified = file.lastModified,
                    dateTaken = converter.readExifDate(sourceUri) ?: file.lastModified,
                    mime = mime, status = PhotoStatus.OK, hidden = hidden,
                )
                converter.canConvert(mime) -> convertForDisplay(file, sourceUri, mime, sourceKey, folderName, hidden)
                else -> Photo(
                    id = file.id, sourceKey = sourceKey, uri = sourceUri.toString(), name = file.name,
                    folderName = folderName, size = file.size, lastModified = file.lastModified,
                    dateTaken = file.lastModified, mime = mime, status = PhotoStatus.UNSUPPORTED, hidden = hidden,
                )
            }
        }
        // Ruční otočení se přenáší i na změněné soubory (stejné id).
        return out.map { p ->
            val r = oldById[p.id]?.rotation ?: 0
            if (p.rotation != r) p.copy(rotation = r) else p
        }
    }

    private fun convertForDisplay(
        file: ScannedFile, sourceUri: Uri, mime: String, sourceKey: String, folderName: String, hidden: Boolean,
    ): Photo {
        val target = File(convertedDir, sha1(file.id) + ".jpg")
        val base = Photo(
            id = file.id, sourceKey = sourceKey, uri = sourceUri.toString(), name = file.name,
            folderName = folderName, size = file.size, lastModified = file.lastModified,
            dateTaken = file.lastModified, mime = mime, status = PhotoStatus.FAILED, hidden = hidden,
        )
        return when (val r = converter.convert(sourceUri, mime, displayLongSide, target)) {
            is ImageConverter.Result.Ok -> base.copy(
                uri = Uri.fromFile(r.file).toString(),
                dateTaken = r.dateTaken ?: file.lastModified,
                status = PhotoStatus.CONVERTED,
            )
            ImageConverter.Result.Unsupported -> base.copy(status = PhotoStatus.UNSUPPORTED)
            is ImageConverter.Result.Failed -> base
        }
    }

    /** Projde strom složky (podsložky nejvýš do hloubky 3). */
    private fun listTree(treeUri: Uri, includeSubfolders: Boolean): List<TreeFile> {
        val out = ArrayList<TreeFile>()
        val columns = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE,
            DocumentsContract.Document.COLUMN_SIZE,
            DocumentsContract.Document.COLUMN_LAST_MODIFIED,
        )
        fun walk(docId: String, depth: Int) {
            val children = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, docId)
            resolver.query(children, columns, null, null, null)?.use { c ->
                while (c.moveToNext()) {
                    val id = c.getString(0) ?: continue
                    val name = c.getString(1) ?: ""
                    val mime = c.getString(2)
                    if (mime == DocumentsContract.Document.MIME_TYPE_DIR) {
                        if (includeSubfolders && depth < MAX_DEPTH && !name.startsWith(".")) walk(id, depth + 1)
                        continue
                    }
                    if (name.startsWith(".") || !SupportedFormats.isImage(name, mime)) continue
                    val size = if (c.isNull(3)) 0L else c.getLong(3)
                    val modified = if (c.isNull(4)) 0L else c.getLong(4)
                    out += TreeFile(
                        ScannedFile("f:$treeUri#$id", name, size, modified, mime),
                        DocumentsContract.buildDocumentUriUsingTree(treeUri, id).toString(),
                    )
                }
            }
        }
        walk(DocumentsContract.getTreeDocumentId(treeUri), 0)
        return out
    }

    // --- Knihovna v aplikaci ---

    suspend fun importToLibrary(uris: List<Uri>): ImportResult = withContext(Dispatchers.IO) {
        var imported = 0
        var unsupported = 0
        var failed = 0
        var noSpace = false
        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        uris.forEachIndexed { index, uri ->
            if (StatFs(libraryDir.path).availableBytes < MIN_FREE_BYTES) {
                noSpace = true
                return@forEachIndexed
            }
            val name = queryName(uri)
            val mime = SupportedFormats.mimeFor(name, resolver.getType(uri))
            if (mime == null || !converter.canConvert(mime)) {
                unsupported++
                return@forEachIndexed
            }
            val target = uniqueFile("IMG_${stamp}_${index + 1}.jpg")
            when (converter.convert(uri, mime, displayLongSide, target)) {
                is ImageConverter.Result.Ok -> imported++
                ImageConverter.Result.Unsupported -> unsupported++
                is ImageConverter.Result.Failed -> failed++
            }
        }
        log.log("Import: $imported přidáno, $unsupported nepodporováno, $failed selhalo${if (noSpace) ", málo místa" else ""}")
        if (imported > 0) scan()
        ImportResult(imported, unsupported, failed, noSpace)
    }

    suspend fun deleteFromLibrary(ids: Set<String>) = withContext(Dispatchers.IO) {
        _state.value.photos.filter { it.id in ids && it.isLibrary }.forEach { photo ->
            Uri.parse(photo.uri).path?.let { File(it).delete() }
        }
        scan()
    }

    suspend fun setHidden(ids: Set<String>, hidden: Boolean) = withContext(Dispatchers.IO) {
        mutex.withLock {
            val updated = _state.value.photos.map { if (it.id in ids) it.copy(hidden = hidden) else it }
            _state.update { it.copy(photos = updated) }
            writeIndex(updated, _state.value.lastScanMillis)
        }
    }

    /** Otočí fotky o [delta] stupňů (násobek 90). Originál zůstává beze změny. */
    suspend fun rotate(ids: Set<String>, delta: Int) = withContext(Dispatchers.IO) {
        mutex.withLock {
            val updated = _state.value.photos.map {
                if (it.id in ids) it.copy(rotation = cz.fotoramecek.core.Rotation.add(it.rotation, delta)) else it
            }
            _state.update { it.copy(photos = updated) }
            writeIndex(updated, _state.value.lastScanMillis)
        }
    }

    fun freeBytes(): Long = runCatching { StatFs(app.filesDir.path).availableBytes }.getOrDefault(0L)

    private fun queryName(uri: Uri): String = runCatching {
        resolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0) else null
        }
    }.getOrNull() ?: uri.lastPathSegment.orEmpty()

    private fun uniqueFile(name: String): File {
        var file = File(libraryDir, name)
        var n = 1
        while (file.exists()) file = File(libraryDir, name.removeSuffix(".jpg") + "_${n++}.jpg")
        return file
    }

    // --- Index na disku ---

    private fun readIndex(): Pair<List<Photo>, Long> = runCatching {
        if (!indexFile.exists()) return Pair(emptyList(), 0L)
        val root = JSONObject(indexFile.readText())
        val array = root.getJSONArray("photos")
        val photos = List(array.length()) { i ->
            val o = array.getJSONObject(i)
            Photo(
                id = o.getString("id"), sourceKey = o.getString("src"), uri = o.getString("uri"),
                name = o.optString("name"), folderName = o.optString("folder"), size = o.optLong("size"),
                lastModified = o.optLong("mod"), dateTaken = o.optLong("date"), mime = o.optString("mime"),
                status = runCatching { PhotoStatus.valueOf(o.optString("status")) }.getOrDefault(PhotoStatus.OK),
                hidden = o.optBoolean("hidden"),
                rotation = cz.fotoramecek.core.Rotation.add(o.optInt("rot"), 0),
            )
        }
        Pair(photos, root.optLong("lastScan"))
    }.getOrElse {
        log.log("Index fotek nešel načíst, vytvoří se znovu", it)
        Pair(emptyList(), 0L)
    }

    private fun writeIndex(photos: List<Photo>, lastScan: Long) {
        runCatching {
            val array = JSONArray()
            photos.forEach {
                array.put(
                    JSONObject().put("id", it.id).put("src", it.sourceKey).put("uri", it.uri).put("name", it.name)
                        .put("folder", it.folderName).put("size", it.size).put("mod", it.lastModified)
                        .put("date", it.dateTaken).put("mime", it.mime).put("status", it.status.name)
                        .put("hidden", it.hidden).put("rot", it.rotation),
                )
            }
            val tmp = File(indexFile.parentFile, "index.json.tmp")
            tmp.writeText(JSONObject().put("version", 1).put("lastScan", lastScan).put("photos", array).toString())
            if (!tmp.renameTo(indexFile)) {
                indexFile.delete()
                tmp.renameTo(indexFile)
            }
        }.onFailure { log.log("Index fotek nešel uložit", it) }
    }

    companion object {
        private const val MAX_DEPTH = 3
        private const val MIN_FREE_BYTES = 50L * 1024 * 1024

        private fun sha1(text: String): String =
            MessageDigest.getInstance("SHA-1").digest(text.toByteArray()).joinToString("") { "%02x".format(it) }
    }
}
