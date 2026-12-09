package cz.fotoramecek.core

import kotlin.random.Random

/** Pořadí prezentace. */
enum class SortOrder { RANDOM, DATE_NEWEST, DATE_OLDEST, NAME }

/** Minimum, které pořadí potřebuje vědět o fotce. */
data class PhotoKey(val id: String, val dateTaken: Long, val name: String)

/** Uložitelný stav přehrávání (přežije restart). */
data class PlaylistState(
    val round: Int = 0,
    val order: List<String> = emptyList(),
    val position: Int = -1,
    val lastShownId: String? = null,
)

/**
 * Logika pořadí fotek bez závislosti na Androidu.
 *
 * Náhodné pořadí funguje jako zamíchaný balíček: v jednom kole se každá fotka ukáže
 * právě jednou a nové kolo nezačíná fotkou, která skončila to předchozí.
 */
class PlaylistEngine(private val random: Random = Random.Default) {

    var state: PlaylistState = PlaylistState()
        private set

    private var photos: Map<String, PhotoKey> = emptyMap()
    private var sortOrder: SortOrder = SortOrder.RANDOM
    private var newPhotosFirst: Boolean = true

    val size: Int get() = photos.size

    fun restore(saved: PlaylistState) {
        state = saved
    }

    fun configure(sortOrder: SortOrder, newPhotosFirst: Boolean) {
        val changed = sortOrder != this.sortOrder
        this.sortOrder = sortOrder
        this.newPhotosFirst = newPhotosFirst
        if (changed && photos.isNotEmpty()) {
            val currentId = current()
            val order = buildOrder(exclude = null)
            val pos = if (currentId != null) order.indexOf(currentId) else -1
            state = state.copy(order = order, position = pos)
        }
    }

    /** Aktualizuje seznam fotek: odebrané vypustí, nové zařadí podle nastavení. */
    fun updatePhotos(list: List<PhotoKey>) {
        val newMap = list.associateBy { it.id }
        val previous = photos
        photos = newMap
        if (newMap.isEmpty()) {
            state = state.copy(order = emptyList(), position = -1)
            return
        }

        var order = state.order.toMutableList()
        var position = state.position

        // Odebrané fotky.
        val iterator = order.listIterator()
        while (iterator.hasNext()) {
            val index = iterator.nextIndex()
            val id = iterator.next()
            if (id !in newMap) {
                iterator.remove()
                if (index <= position) position--
            }
        }
        // Pozice ukazovala na smazanou fotku -> další next() ukáže tu, která byla za ní.
        position = position.coerceIn(-1, order.size - 1)

        val known = order.toHashSet()
        val added = list.filter { it.id !in known }
        if (added.isNotEmpty()) {
            val isFirstLoad = previous.isEmpty() && state.order.isEmpty()
            if (sortOrder != SortOrder.RANDOM) {
                val currentId = order.getOrNull(position)
                order = sorted(newMap.values).map { it.id }.toMutableList()
                position = if (currentId != null) order.indexOf(currentId) else -1
            } else if (isFirstLoad) {
                order = list.map { it.id }.shuffled(random).toMutableList()
                position = -1
            } else if (newPhotosFirst) {
                // Nejnovější přidané se ukážou hned po aktuální fotce.
                val addedSorted = added.sortedByDescending { it.dateTaken }.map { it.id }
                order.addAll(position + 1, addedSorted)
            } else {
                for (photo in added) {
                    val insertAt = random.nextInt(position + 1, order.size + 1)
                    order.add(insertAt, photo.id)
                }
            }
        }
        state = state.copy(order = order, position = position)
    }

    fun current(): String? = state.order.getOrNull(state.position)

    /** Posune se na další fotku; na konci kola začne nové. */
    fun next(): String? {
        if (photos.isEmpty()) return null
        var order = state.order
        var position = state.position + 1
        var round = state.round
        if (order.isEmpty() || position >= order.size) {
            val last = order.getOrNull(order.size - 1) ?: state.lastShownId
            order = buildOrder(exclude = last)
            position = 0
            round++
        }
        val id = order[position]
        state = PlaylistState(round = round, order = order, position = position, lastShownId = id)
        return id
    }

    /** Vrátí se o jednu fotku zpět v rámci kola. */
    fun previous(): String? {
        if (photos.isEmpty()) return null
        if (state.position > 0) {
            val position = state.position - 1
            val id = state.order[position]
            state = state.copy(position = position, lastShownId = id)
            return id
        }
        return current() ?: next()
    }

    private fun buildOrder(exclude: String?): List<String> {
        if (sortOrder != SortOrder.RANDOM) return sorted(photos.values).map { it.id }
        val ids = photos.keys.shuffled(random).toMutableList()
        if (ids.size > 1 && exclude != null && ids[0] == exclude) {
            val swapWith = random.nextInt(1, ids.size)
            ids[0] = ids[swapWith]
            ids[swapWith] = exclude
        }
        return ids
    }

    private fun sorted(values: Collection<PhotoKey>): List<PhotoKey> = when (sortOrder) {
        SortOrder.DATE_NEWEST -> values.sortedWith(compareByDescending<PhotoKey> { it.dateTaken }.thenBy { it.name })
        SortOrder.DATE_OLDEST -> values.sortedWith(compareBy<PhotoKey> { it.dateTaken }.thenBy { it.name })
        SortOrder.NAME -> values.sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.name })
        SortOrder.RANDOM -> values.toList()
    }
}
