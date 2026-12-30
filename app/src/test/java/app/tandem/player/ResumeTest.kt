package app.tandem.player

import app.tandem.player.addons.AddonStream
import app.tandem.player.data.AppState
import app.tandem.player.data.Progress
import app.tandem.player.data.StreamRef
import app.tandem.player.data.pickedAudio
import app.tandem.player.ui.find
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ResumeTest {
    private fun s(name: String, description: String, url: String? = "http://x") = AddonStream("A", name, description, url, emptyMap(), emptyList())

    @Test
    fun `finds the same stream, or one of the same kind`() {
        val ref = StreamRef("A", "1080p", "second file")
        val list = listOf(s("4K", "big"), s("1080p", "first file"), s("1080p", "second file"))
        assertEquals(list[2], ref.find(list))
        assertEquals(list[1], ref.find(list.take(2)))
        assertNull(ref.find(list.take(1)))
    }

    @Test
    fun `audio carries over within a show`() {
        val s = AppState(progress = listOf(Progress("tt1:1:1", "Show", metaId = "tt1", audio = "Japanese")))
        assertEquals("Japanese", s.pickedAudio("tt1:1:2", "tt1"))
        assertNull(s.pickedAudio("tt2:1:1", "tt2"))
    }
}
