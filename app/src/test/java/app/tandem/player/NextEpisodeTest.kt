package app.tandem.player

import app.tandem.player.addons.AddonClient
import app.tandem.player.addons.AddonStream
import app.tandem.player.addons.Episode
import app.tandem.player.addons.Meta
import app.tandem.player.data.json
import app.tandem.player.data.obj
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class NextEpisodeTest {
    private fun ep(s: Int, e: Int, out: String? = "2020-01-01") = Episode("tt1:$s:$e", "T", s, e, out, null, null)
    private val show = Meta(
        "tt1", "series", "Show", null, null, null, null, null, null, emptyList(),
        listOf(ep(0, 1), ep(0, 2), ep(1, 1), ep(1, 2), ep(2, 1), ep(2, 2, "2030-01-01"), ep(2, 3, null)),
    )

    private fun after(s: Int, e: Int) = show.after(ep(s, e), "2026-12-29")?.id

    @Test
    fun `next episode crosses seasons but not into unreleased ones`() {
        assertEquals("tt1:1:2", after(1, 1))
        assertEquals("tt1:2:1", after(1, 2))
        assertNull(after(2, 1))
        assertNull(after(2, 3))
        assertEquals("tt1:0:2", after(0, 1))
        assertNull(after(0, 2))
    }

    private fun s(name: String, url: String?, group: String? = null) = AddonStream("A", name, "", url, emptyMap(), emptyList(), group)

    @Test
    fun `carries on with the same kind of stream`() {
        val last = s("[TB+] 1080p", "http://x/1", "g1")
        val named = s("[TB+] 1080p", "http://x/2")
        val group = s("[TB+] 1080p", "http://x/3", "g1")
        assertEquals(group, last.follow(listOf(named, group)))
        assertEquals(named, last.follow(listOf(s("4K", "http://x/4"), named)))
        assertNull("a different name may mean it has to download first", last.follow(listOf(s("[TB download] 1080p", "http://x/5", "g1"))))
        assertNull("torrents can't be played", last.follow(listOf(s("[TB+] 1080p", null, "g1"))))
    }

    @Test
    fun `reads the binge group`() {
        val o = json.parseToJsonElement("""{"streams":[{"url":"http://x","behaviorHints":{"bingeGroup":"g"}}]}""").obj
        assertEquals("g", AddonClient.parseStreams("A", o).single().bingeGroup)
    }
}