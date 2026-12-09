package cz.fotoramecek.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class PlaylistEngineTest {

    private fun photos(n: Int, offset: Int = 0) =
        (offset until offset + n).map { PhotoKey("p$it", dateTaken = it.toLong() * 1000, name = "IMG_%04d.jpg".format(it)) }

    @Test
    fun emptyLibraryReturnsNull() {
        val engine = PlaylistEngine(Random(1))
        engine.updatePhotos(emptyList())
        assertNull(engine.next())
        assertNull(engine.previous())
    }

    @Test
    fun randomRoundShowsEveryPhotoExactlyOnce() {
        val engine = PlaylistEngine(Random(42))
        engine.updatePhotos(photos(50))
        repeat(5) {
            val round = List(50) { engine.next()!! }
            assertEquals(50, round.toSet().size)
        }
    }

    @Test
    fun newRoundNeverStartsWithLastPhotoOfPreviousRound() {
        for (seed in 0 until 300) {
            val engine = PlaylistEngine(Random(seed))
            engine.updatePhotos(photos(3))
            var last = ""
            repeat(3 * 20) { i ->
                val id = engine.next()!!
                if (i > 0 && i % 3 == 0) assertNotEquals("seed $seed", last, id)
                last = id
            }
        }
    }

    @Test
    fun singlePhotoRepeats() {
        val engine = PlaylistEngine(Random(1))
        engine.updatePhotos(photos(1))
        assertEquals("p0", engine.next())
        assertEquals("p0", engine.next())
    }

    @Test
    fun sortedOrders() {
        val engine = PlaylistEngine(Random(1))
        engine.configure(SortOrder.DATE_NEWEST, newPhotosFirst = true)
        engine.updatePhotos(photos(4))
        assertEquals(listOf("p3", "p2", "p1", "p0", "p3"), List(5) { engine.next() })

        engine.configure(SortOrder.DATE_OLDEST, newPhotosFirst = true)
        // Aktuální p3 je v novém řazení poslední, další kolo začne od nejstarší.
        assertEquals("p3", engine.current())
        assertEquals("p0", engine.next())
    }

    @Test
    fun switchingOrderKeepsCurrentPhoto() {
        val engine = PlaylistEngine(Random(1))
        engine.configure(SortOrder.NAME, newPhotosFirst = true)
        engine.updatePhotos(photos(5))
        engine.next(); engine.next() // p1
        assertEquals("p1", engine.current())
        engine.configure(SortOrder.DATE_NEWEST, newPhotosFirst = true)
        assertEquals("p1", engine.current())
        assertEquals("p0", engine.next())
    }

    @Test
    fun newPhotosAreShownNextWhenPreferred() {
        val engine = PlaylistEngine(Random(7))
        engine.updatePhotos(photos(10))
        repeat(3) { engine.next() }
        engine.updatePhotos(photos(10) + photos(2, offset = 100))
        assertEquals(setOf("p100", "p101"), setOf(engine.next(), engine.next()))
    }

    @Test
    fun newPhotosRandomlyInsertedStillAppearInRound() {
        val engine = PlaylistEngine(Random(7))
        engine.configure(SortOrder.RANDOM, newPhotosFirst = false)
        engine.updatePhotos(photos(10))
        val seen = mutableSetOf<String>()
        repeat(3) { seen += engine.next()!! }
        engine.updatePhotos(photos(10) + photos(2, offset = 100))
        repeat(9) { seen += engine.next()!! }
        assertEquals(12, seen.size)
    }

    @Test
    fun removedCurrentPhotoContinuesWithFollowingOne() {
        val engine = PlaylistEngine(Random(3))
        engine.configure(SortOrder.NAME, newPhotosFirst = true)
        engine.updatePhotos(photos(5))
        engine.next(); engine.next(); engine.next() // p2
        engine.updatePhotos(photos(5).filter { it.id != "p2" })
        assertEquals("p3", engine.next())
    }

    @Test
    fun previousGoesBack() {
        val engine = PlaylistEngine(Random(3))
        engine.configure(SortOrder.NAME, newPhotosFirst = true)
        engine.updatePhotos(photos(5))
        engine.next(); engine.next(); engine.next()
        assertEquals("p1", engine.previous())
        assertEquals("p0", engine.previous())
        assertEquals("p0", engine.previous())
        assertEquals("p1", engine.next())
    }

    @Test
    fun stateSurvivesRestore() {
        val a = PlaylistEngine(Random(9))
        a.updatePhotos(photos(20))
        repeat(7) { a.next() }
        val saved = a.state

        val b = PlaylistEngine(Random(10))
        b.restore(saved)
        b.updatePhotos(photos(20))
        assertEquals(a.current(), b.current())
        assertEquals(a.next(), b.next())
        assertEquals(a.state.round, b.state.round)
        assertTrue(b.state.position == 7)
    }
}
