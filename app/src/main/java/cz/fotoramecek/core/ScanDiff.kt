package cz.fotoramecek.core

/** Soubor nalezený při skenu zdroje (bez obsahu). */
data class ScannedFile(
    val id: String,
    val name: String,
    val size: Long,
    val lastModified: Long,
    val mime: String?,
)

data class ScanResult(
    /** Nové nebo změněné soubory – u nich je potřeba načíst metadata (EXIF). */
    val changed: List<ScannedFile>,
    /** Soubory beze změny – metadata se převezmou z indexu. */
    val unchanged: List<String>,
    /** Soubory, které z disku zmizely. */
    val removed: Set<String>,
    /** Soubory zapsané v posledních sekundách – asi se ještě kopírují, zkusí se příště. */
    val postponed: List<ScannedFile>,
)

object ScanDiff {
    const val FRESH_FILE_MILLIS = 10_000L

    /**
     * Inkrementální porovnání skenu s indexem podle názvu, velikosti a data změny.
     * [previous] = id -> (velikost, datum změny) z minulého skenu.
     */
    fun diff(
        previous: Map<String, Pair<Long, Long>>,
        scanned: List<ScannedFile>,
        nowMillis: Long,
        freshMillis: Long = FRESH_FILE_MILLIS,
    ): ScanResult {
        val changed = ArrayList<ScannedFile>()
        val unchanged = ArrayList<String>()
        val postponed = ArrayList<ScannedFile>()
        val seen = HashSet<String>(scanned.size * 2)
        for (file in scanned) {
            seen += file.id
            val old = previous[file.id]
            if (old != null && old.first == file.size && old.second == file.lastModified) {
                unchanged += file.id
            } else if (nowMillis - file.lastModified in 0 until freshMillis || file.size == 0L) {
                postponed += file
            } else {
                changed += file
            }
        }
        // Odložený soubor, který už v indexu byl, zatím ponecháme (nemazat během přepisu).
        val removed = previous.keys.filterTo(HashSet()) { it !in seen }
        return ScanResult(changed, unchanged, removed, postponed)
    }
}
