package app.tandem.player

import app.tandem.player.playback.AudioLanguage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AudioLanguageTest {
    @Test
    fun `picks the chosen language only when there is a choice`() {
        val names = listOf("Track 1 - [Spanish]", "Commentary - [English]", "Track 3 - [English]")
        assertEquals(2, AudioLanguage.ENGLISH.pick(names))
        assertEquals(0, AudioLanguage.SPANISH.pick(names))
        assertNull(AudioLanguage.FRENCH.pick(names))
        assertNull(AudioLanguage.ANY.pick(names))
        assertNull(AudioLanguage.ENGLISH.pick(listOf("Track 1 - [English]")))
    }
}
