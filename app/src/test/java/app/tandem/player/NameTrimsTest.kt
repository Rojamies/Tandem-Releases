package app.tandem.player

import app.tandem.player.iptv.NameTrims
import org.junit.Assert.assertEquals
import org.junit.Test

class NameTrimsTest {
    private val trims = NameTrims("US:, UK", "FHD, HD")

    @Test fun takesOffBothEnds() {
        assertEquals("ESPN 2", trims.clean("US: ESPN 2 FHD"))
        assertEquals("Sky One", trims.clean("UK | Sky One hd"))
    }

    @Test fun wholeWordsOnly() {
        assertEquals("UKTV Gold UHD", trims.clean("UKTV Gold UHD"))
    }

    @Test fun neverLeavesNothing() {
        assertEquals("HD", trims.clean("HD"))
        assertEquals("ESPN", NameTrims().clean("ESPN"))
    }
}
