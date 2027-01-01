package app.tandem.player

import app.tandem.player.iptv.Sport
import org.junit.Assert.assertEquals
import org.junit.Test

class SportTest {
    @Test fun readsTheSportFromAListing() {
        assertEquals("College football", Sport.of("CFP Quarterfinal at the Peach Bowl : BYU vs. Georgia", "", "US: ESPN FHD", "USA | Sports"))
        assertEquals("Basketball", Sport.of("NBA Basketball : Brooklyn Nets at Sacramento Kings", "", "US: YES Network", "USA | Sports"))
        assertEquals("College football", Sport.of("GameDay", "A look at the college football playoff.", "ESPN", "News"))
    }

    @Test fun staysQuietWhenUnsure() {
        assertEquals(null, Sport.of("The Basketball Diaries", "A film.", "HBO", "Movies"))
        assertEquals(null, Sport.of("Breaking Par", "", "YES", "Sports"))
    }

    @Test fun matchOnAnyChannel() {
        assertEquals("NFL football", Sport.of("NFL : Saints at Falcons", "", "ABC", "Locals"))
    }
}
