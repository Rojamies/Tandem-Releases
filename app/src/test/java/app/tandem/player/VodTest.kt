package app.tandem.player

import app.tandem.player.iptv.M3uParser
import app.tandem.player.iptv.VideoQuality
import app.tandem.player.iptv.VodFilter
import app.tandem.player.iptv.VodItem
import app.tandem.player.iptv.VodLibrary
import app.tandem.player.iptv.VodNames
import app.tandem.player.iptv.Wanted
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VodTest {
    private fun item(id: String, name: String, tmdb: String? = null) = VodItem(id, name, "G", tmdb = tmdb)

    @Test
    fun `titles are read past the marks around them`() {
        assertTrue(("the matrix" to 1999) in VodNames.titles("EN - The Matrix (1999) 4K"))
        assertTrue(("the matrix" to 1999) in VodNames.titles("|FR| The Matrix [1999]"))
        assertTrue(("amelie" to 2001) in VodNames.titles("4K-FR - Amélie - 2001"))
        assertTrue(("it chapter two" to 2019) in VodNames.titles("IT: Chapter Two (2019)"))
        assertTrue(VodNames.titles("Blade Runner 2049 (2017)").any { it.first == "blade runner 2049" && it.second == 2017 })
    }

    @Test
    fun `languages come only from marks set apart`() {
        assertEquals(setOf("fr"), VodNames.languages("|FR| Film", "Movies"))
        assertEquals(setOf("es"), VodNames.languages("Film [ES]", "Movies"))
        assertEquals(setOf("it"), VodNames.languages("Film - IT", "Movies"))
        assertEquals(setOf("fr"), VodNames.languages("Film", "FRENCH MOVIES"))
        assertEquals(emptySet<String>(), VodNames.languages("It (2017)", "Horror"))
        assertEquals(emptySet<String>(), VodNames.languages("The French Connection", "Action"))
    }

    @Test
    fun `the filter keeps out quality, languages and words`() {
        val f = VodFilter(hiddenQualities = setOf(VideoQuality.UHD), blocked = listOf("cam"))
        assertFalse(f.allows("Film 4K", "Movies", "en"))
        assertFalse(f.allows("Film", "UHD Movies", "en"))
        assertFalse(f.allows("FR - Film", "Movies", "en"))
        assertFalse(f.allows("Film CAM", "Movies", "en"))
        assertTrue(f.allows("Film", "Movies", "en"))
        assertTrue(f.allows("EN - Camp 1080p", "Movies", "en"))
        assertTrue(f.allows("Film [MULTI]", "FR Movies", "en"))
        assertTrue(f.copy(languages = emptySet()).allows("FR - Film", "Movies", "en"))
    }

    @Test
    fun `doubtful matches are left out`() {
        val library = VodLibrary(
            movies = listOf(item("1", "EN - The Matrix (1999)"), item("2", "The Matrix (2021)"), item("3", "The Matrix"), item("4", "Other", "603"), item("5", "The Matrix (1999)", "9")),
            shows = listOf(item("6", "EN - Dark"), item("7", "Dark (1990)")),
        )
        assertEquals(listOf("4", "1"), library.find(Wanted("The Matrix", 1999, "603"), movie = true).map { it.id })
        assertEquals(listOf("6"), library.find(Wanted("Dark", 2017, null), movie = false).map { it.id })
    }

    @Test
    fun `m3u films and episodes are kept apart from channels`() {
        val p = M3uParser.parse(
            """
            #EXTM3U
            #EXTINF:-1 group-title="Films",A film (2020)
            http://x/movie/u/p/1.mkv
            #EXTINF:-1 group-title="Series",A show S01 E02
            http://x/series/u/p/2.mkv
            #EXTINF:-1,News
            http://x/3.ts
            """.trimIndent().reader().buffered()
        )
        assertEquals(1, p.channels.size)
        val (film, episode) = p.vod
        assertEquals("A film (2020)", film.name)
        assertEquals("A show", episode.name)
        assertEquals(1, episode.season)
        assertEquals(2, episode.episode)
    }
}
