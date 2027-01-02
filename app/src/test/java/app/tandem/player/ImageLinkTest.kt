package app.tandem.player

import app.tandem.player.iptv.pastedLink
import app.tandem.player.iptv.sharedImage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ImageLinkTest {
    @Test fun findsThePictureInAGoogleLink() {
        assertEquals("https://a.test/espn.png", pastedLink("https://www.google.com/imgres?imgurl=https%3A%2F%2Fa.test%2Fespn.png&imgrefurl=x"))
        assertEquals("https://a.test/x.png", pastedLink("ESPN logo https://a.test/x.png"))
        assertNull(pastedLink("espn"))
    }

    @Test fun readsAPagesSharedPicture() {
        assertEquals("/a.png?x=1&y=2", sharedImage("""<head><meta content="/a.png?x=1&amp;y=2" property="og:image"></head>"""))
        assertNull(sharedImage("<p>nothing</p>"))
    }
}
