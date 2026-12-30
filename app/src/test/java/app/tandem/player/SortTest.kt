package app.tandem.player

import app.tandem.player.data.AppState
import app.tandem.player.data.Progress
import app.tandem.player.data.SavedTitle
import app.tandem.player.data.TitleSort
import app.tandem.player.data.sorted
import org.junit.Assert.assertEquals
import org.junit.Test

class SortTest {
    private val saved = listOf(
        SavedTitle("c", "movie", "charlie", year = null),
        SavedTitle("a", "movie", "Alpha", year = "1999"),
        SavedTitle("b", "movie", "Bravo", year = "2020"),
    )
    private val state = AppState(progress = listOf(Progress("b", "Bravo", metaId = "b", updatedAt = 5)))

    private fun order(sort: TitleSort) = state.sorted(saved, sort).joinToString("") { it.id }

    @Test
    fun `sorts favourites each way, with unknowns last`() {
        assertEquals("cab", order(TitleSort.ADDED))
        assertEquals("bac", order(TitleSort.OLDEST))
        assertEquals("abc", order(TitleSort.NAME))
        assertEquals("cba", order(TitleSort.NAME_REVERSE))
        assertEquals("bac", order(TitleSort.NEWEST))
        assertEquals("abc", order(TitleSort.EARLIEST))
        assertEquals("bca", order(TitleSort.WATCHED))
    }
}
