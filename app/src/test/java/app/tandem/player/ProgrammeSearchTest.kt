package app.tandem.player

import app.tandem.player.iptv.Channel
import app.tandem.player.iptv.Program
import app.tandem.player.iptv.findShowings
import org.junit.Assert.assertEquals
import org.junit.Test

class ProgrammeSearchTest {
    private val h = 3_600_000L
    private fun channel(id: String) = Channel(id = id, name = id, group = "g", url = "u")
    private fun show(title: String, start: Long, stop: Long) = Program(title, "", start * h, stop * h)

    @Test fun onNowComesFirstAndEachChannelOnce() {
        val guide = mapOf(
            "later" to listOf(show("Football", 12, 13)),
            "now" to listOf(show("News", 9, 10), show("College FOOTBALL", 10, 12), show("Football replay", 12, 13)),
            "over" to listOf(show("Football", 8, 9)),
            "tomorrow" to listOf(show("Football", 30, 31)),
        )
        val found = findShowings(guide.keys.map(::channel), "football", 11 * h, { guide.getValue(it.id) })
        assertEquals(listOf("now", "later"), found.map { it.channel.id })
        assertEquals("College FOOTBALL", found[0].program.title)
    }
}
