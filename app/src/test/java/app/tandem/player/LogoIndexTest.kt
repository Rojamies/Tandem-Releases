package app.tandem.player

import app.tandem.player.iptv.LogoIndex
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LogoIndexTest {
    private val index = LogoIndex(
        listOf("espn-us", "espn-2-us", "acc-network-us", "fox-news-us", "a-and-e-us", "obsolete/tnt-us", "sky-one-hz-uk")
            .map { "countries/x/$it.png" },
    )
    private fun find(name: String) = index.find(listOf(name), "", "us")?.substringAfterLast('/')

    @Test fun matchesWholeNamesOnly() {
        assertEquals("espn-us.png", find("US: ESPN FHD"))
        assertEquals("espn-2-us.png", find("USA | ESPN2 (backup)"))
        assertEquals("acc-network-us.png", find("ACC Network ᴿᴬᵂ"))
        assertEquals("a-and-e-us.png", find("A&E HD"))
        assertEquals("sky-one-hz-uk.png", find("UK: Sky One"))
        assertNull(find("ESPN 7"))
        assertNull(find("TNT"))
        assertNull(find("UK: ESPN"))
    }

    @Test fun searchPutsTheExactNameFirst() {
        assertEquals("countries/x/espn-us.png", index.search("ESPN HD", "us").first())
        assertEquals(2, index.search("espn", "us").size)
    }
}
