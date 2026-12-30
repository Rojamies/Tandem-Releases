package app.tandem.player

import app.tandem.player.addons.Episode
import app.tandem.player.addons.Meta
import app.tandem.player.data.AppState
import app.tandem.player.data.Progress
import app.tandem.player.data.withProgress
import app.tandem.player.data.withWatched
import app.tandem.player.ui.continueCandidates
import app.tandem.player.ui.nextToWatch
import app.tandem.player.ui.withShowTick
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ContinueTest {
    private fun ep(e: Int, out: String = "2020-01-01") = Episode("tt1:1:$e", "T", 1, e, out, null, null)
    private val show = Meta("tt1", "series", "Show", null, null, null, null, null, null, emptyList(), listOf(ep(1), ep(2), ep(3, "2030-01-01")))
    private val today = "2026-12-30"

    private fun played(key: String, at: Long, position: Long, type: String = "series", metaId: String = "tt1") =
        Progress(key, "Show", type = type, metaId = metaId, positionMs = position, durationMs = 100_000, updatedAt = at)

    @Test
    fun `a finished episode stays to lead on to the next, a finished movie goes`() {
        val s = AppState().withProgress(played("tt9", 1, 99_000, "movie", "tt9")).withProgress(played("tt1:1:1", 2, 99_000))
        assertEquals(listOf("tt1:1:1"), continueCandidates(s).map { it.key })
        assertEquals("tt1:1:2", nextToWatch(show, "tt1:1:1", s, today)?.id)
    }

    @Test
    fun `skips watched episodes and stops at unreleased ones`() {
        val s = AppState().withProgress(played("tt1:1:1", 1, 99_000)).withWatched(listOf("tt1:1:2"), true, 2)
        assertNull(nextToWatch(show, "tt1:1:1", s, today))
    }

    @Test
    fun `a show is ticked while every released episode is watched`() {
        val all = AppState().withWatched(listOf("tt1:1:1", "tt1:1:2"), true, 1).withShowTick(show, today, 2)
        assertEquals(true, all.marks["tt1"]?.watched)
        assertEquals(false, all.withShowTick(show, "2030-01-02", 3).marks["tt1"]?.watched)
        assertNull(AppState().withShowTick(show, today, 2).marks["tt1"])
    }
}
