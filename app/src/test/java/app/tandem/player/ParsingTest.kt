package app.tandem.player

import app.tandem.player.addons.AddonClient
import app.tandem.player.addons.AddonRepository
import app.tandem.player.data.ALL_GROUP
import app.tandem.player.data.FAVOURITES_GROUP
import app.tandem.player.data.YOUTUBE_GROUP
import app.tandem.player.data.GroupSort
import app.tandem.player.data.IptvConfig
import app.tandem.player.data.IptvPlaylist
import app.tandem.player.data.IptvType
import app.tandem.player.data.json
import app.tandem.player.data.noting
import app.tandem.player.data.withDismissed
import app.tandem.player.data.obj
import app.tandem.player.iptv.Channel
import app.tandem.player.iptv.LiveState
import app.tandem.player.iptv.M3uParser
import app.tandem.player.iptv.XmltvParser
import app.tandem.player.iptv.XtreamSource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ParsingTest {
    @Test
    fun `m3u reads channels, headers and guide link, and skips films`() {
        val p = M3uParser.parse(
            """
            #EXTM3U url-tvg="http://x/guide.xml.gz"
            #EXTINF:-1 tvg-id="one.uk" tvg-logo="http://x/1.png" group-title="News, World",One, the channel
            #EXTVLCOPT:http-user-agent=Foo/1
            http://x/live/1.ts
            #EXTINF:-1 tvg-id="",Two
            #EXTGRP:Sport
            http://x/2.m3u8|User-Agent=Bar&Referer=http://y
            #EXTINF:-1 group-title="VOD",A film
            http://x/movie/u/p/9.mkv
            #EXTINF:-1,Two
            http://x/3.ts
            """.trimIndent().reader().buffered()
        )
        assertEquals("http://x/guide.xml.gz", p.epgUrl)
        assertEquals(3, p.channels.size)
        val (one, two, three) = p.channels
        assertEquals("One, the channel", one.name)
        assertEquals("News, World", one.group)
        assertEquals("Foo/1", one.headers["User-Agent"])
        assertEquals("http://x/2.m3u8", two.url)
        assertEquals("Sport", two.group)
        assertEquals("http://y", two.headers["Referer"])
        assertTrue(three.headers.isEmpty())
        assertEquals(3, p.channels.map { it.id }.toSet().size)
    }

    @Test
    fun `xmltv times honour the offset`() {
        val utc = XmltvParser.parseTime("20261228180000 +0000")!!
        assertEquals(utc, XmltvParser.parseTime("20261228120000 -0600"))
        assertEquals(utc, XmltvParser.parseTime("20261228180000"))
        assertEquals(utc, XmltvParser.parseTime("202612281930 +0130"))
        assertNull(XmltvParser.parseTime("soon"))
    }

    @Test
    fun `server addresses are tidied`() {
        assertEquals("http://tv.example.com:8080/", XtreamSource.normaliseServer("tv.example.com:8080/").toString())
        assertEquals("https://a.b/", XtreamSource.normaliseServer("https://a.b/get.php?username=u&password=p").toString())
    }

    @Test
    fun `groups follow the service's own order`() {
        fun c(id: String, group: String) = Channel(id, id, group, "http://x")
        val live = LiveState.Ready(listOf(c("1", "News"), c("2", "Other"), c("3", "Sport"), c("4", "News")), listOf("Sport", "Empty", "News"))
        assertEquals(listOf("Sport", "News", "Other"), live.groups)
        val p = IptvPlaylist("a", "A", IptvConfig(IptvType.M3U))
        assertEquals(live.groups, p.visible(live.groups))
        assertEquals(listOf("News", "Other", "Sport"), p.copy(sort = GroupSort.NAME).arrange(live.groups))
        val manual = p.copy(sort = GroupSort.MANUAL, manual = listOf("Other", "Gone", "Sport"), hidden = setOf("Sport"))
        assertEquals("new groups go last", listOf("Other", "Sport", "News"), manual.arrange(live.groups))
        assertEquals(listOf("Other", "News"), manual.visible(live.groups))
    }

    @Test
    fun `home rows leave out catalogues that need a choice`() {
        val a = AddonClient.parseManifest(
            "https://a.b/manifest.json",
            json.parseToJsonElement(
                """{"id":"x","name":"X","catalogs":[{"type":"movie","id":"trending"},
                {"type":"movie","id":"find","extra":[{"name":"search","isRequired":true}]},
                {"type":"movie","id":"off","extra":[{"name":"genre","isRequired":true,"options":["None"]}]},
                {"type":"series","id":"genre","extra":[{"name":"genre","options":["Drama"]},{"name":"skip"}]}]}"""
            ).obj!!
        )
        assertEquals(listOf("trending", "genre"), a.homeCatalogs.map { it.id })
        fun shown(off: Set<String>) = a.shownOnHome(off).map { it.id }
        val (first, second) = a.homeCatalogs
        val one = a.toggleOnHome(setOf("other"), first)
        assertEquals(listOf("genre"), shown(one))
        assertEquals(setOf("other"), a.toggleOnHome(one, first))
        // 0.4.0 could only hide a whole add-on, by its link.
        assertEquals(emptyList<String>(), shown(setOf(a.url)))
        assertEquals("only the chosen row comes back", listOf("genre"), shown(a.toggleOnHome(setOf(a.url), second)))
        assertEquals(setOf("other"), a.showAllOnHome(one + a.url))
        assertEquals(emptyList<String>(), shown(a.hideAllOnHome(one)))
        assertEquals(listOf(AddonRepository.CINEMETA, "b"), AddonRepository.ordered(listOf("b")))
        assertEquals(listOf("b", AddonRepository.CINEMETA), AddonRepository.ordered(listOf("b", AddonRepository.CINEMETA, "b")))
    }

    @Test
    fun `add-on manifests accept both resource forms`() {
        val a = AddonClient.parseManifest(
            "https://a.b/cfg/manifest.json",
            json.parseToJsonElement(
                """{"id":"x","name":"X","types":["movie"],"idPrefixes":["tt"],
                "resources":["catalog",{"name":"stream","types":["series"],"idPrefixes":["kitsu"]}],
                "catalogs":[{"type":"movie","id":"c","extra":[{"name":"search","isRequired":true}]}]}"""
            ).obj!!
        )
        assertEquals("https://a.b/cfg", a.base)
        assertTrue(a.supports("stream", "series", "kitsu:1"))
        assertFalse(a.supports("stream", "movie", "tt1"))
        assertTrue(a.catalogs[0].searchOnly)
        assertEquals("https://a.b/cfg/manifest.json", AddonClient.normaliseUrl("stremio://a.b/cfg/manifest.json"))
        assertEquals("https://a.b/manifest.json", AddonClient.normaliseUrl("a.b/configure"))
    }

    @Test
    fun `streams keep links and note torrents`() {
        val s = AddonClient.parseStreams(
            "X", json.parseToJsonElement(
                """{"streams":[{"url":"https://v/1.mp4","behaviorHints":{"proxyHeaders":{"request":{"Referer":"r"}}}},
                {"infoHash":"ABC","fileIdx":2,"sources":["tracker:udp://t:1","dht:ABC"]},{"ytId":"zzz"}]}"""
            ).obj
        )
        assertEquals(2, s.size)
        assertEquals("r", s[0].headers["Referer"])
        assertNull("a torrent has nothing to play", s[1].url)
    }

    @Test
    fun recentSearches() {
        assertEquals(listOf("News", "sport"), listOf("sport", "news").noting(" News "))
        assertEquals(listOf("a"), listOf("a").noting("  "))
        assertEquals(10, (1..10).map { "$it" }.noting("new").size)
    }
}

class YouTubeTest {
    @Test
    fun `video ids are read from the ways YouTube links are shared`() {
        val id = "abc_DEF-123"
        listOf(
            "https://www.youtube.com/watch?v=$id",
            "https://m.youtube.com/watch?app=desktop&v=$id&t=5",
            "https://youtu.be/$id?si=xyz",
            "https://www.youtube.com/live/$id?feature=share",
            "Watch this https://youtube.com/shorts/$id now",
        ).forEach { assertEquals(it, id, app.tandem.player.iptv.youtubeId(it)) }
        assertNull(app.tandem.player.iptv.youtubeId("https://www.youtube.com/@SomeChannel/live"))
        assertNull(app.tandem.player.iptv.youtubeId("https://youtu.be/${id}extra"))
    }
}

class YouTubeLiveTest {
    @Test
    fun `channels are read from handles and links`() {
        fun ref(s: String) = app.tandem.player.iptv.youtubeChannelRef(s)
        assertEquals("forHandle" to "@some.name", ref("@some.name"))
        assertEquals("forHandle" to "@SomeName", ref("https://youtube.com/@SomeName?si=abc"))
        assertEquals("id" to "UCabcdefghijklmnopqrstuv", ref("https://www.youtube.com/channel/UCabcdefghijklmnopqrstuv/live"))
        assertNull(ref("some words"))
    }

    @Test
    fun `the list of livestreams is named after the channel`() {
        assertEquals("UULVabc", app.tandem.player.iptv.liveList("UCabc"))
    }

    @Test
    fun `only streams that are on now count`() {
        val answer = json.parseToJsonElement(
            """{"items":[
                {"id":"a","snippet":{"channelId":"c","title":"On","liveBroadcastContent":"live"}},
                {"id":"b","snippet":{"channelId":"c","title":"Later","liveBroadcastContent":"upcoming"}},
                {"id":"d","snippet":{"channelId":"c","title":"Video","liveBroadcastContent":"none"}}
            ]}""",
        )
        assertEquals(listOf(app.tandem.player.iptv.LiveVideo("c", "a", "On")), app.tandem.player.iptv.liveVideos(answer))
    }
}

class DismissTest {
    private val episode = app.tandem.player.data.Progress(
        key = "tt1:1:2", title = "Show", type = "series", metaId = "tt1", positionMs = 60_000, durationMs = 600_000, updatedAt = 100,
    )
    private val earlier = episode.copy(key = "tt1:1:1", updatedAt = 50)
    private val watching = app.tandem.player.data.AppState(progress = listOf(episode, earlier))

    private fun keys(s: app.tandem.player.data.AppState) = app.tandem.player.ui.continueCandidates(s).map { it.key }

    @Test
    fun `a removed show stays off until it is played again`() {
        val removed = watching.withDismissed(episode, 200)
        assertEquals(emptyList<String>(), keys(removed))
        assertEquals("the place is kept", 2, removed.progress.size)
        assertEquals(listOf(episode.key), keys(removed.copy(progress = listOf(episode.copy(updatedAt = 300), earlier))))
    }

    @Test
    fun `syncing with a device that still lists it does not bring it back`() {
        val removed = watching.withDismissed(episode, 200)
        assertEquals(emptyList<String>(), keys(app.tandem.player.data.merge(removed, watching, true)))
        assertEquals(emptyList<String>(), keys(app.tandem.player.data.merge(watching, removed, false)))
    }
}

class GroupListTest {
    private val service = listOf("News", "Sports")
    private val playlist = IptvPlaylist("p", "P", IptvConfig(IptvType.M3U, playlistUrl = "http://a.example/list.m3u"))

    @Test
    fun youtubeStartsAboveTheServiceGroupsAndMoves() {
        assertEquals(listOf(FAVOURITES_GROUP, ALL_GROUP, YOUTUBE_GROUP, "News", "Sports"), playlist.groupList(service, true))
        assertEquals(listOf(FAVOURITES_GROUP, YOUTUBE_GROUP, ALL_GROUP, "News", "Sports"), playlist.moveYouTube(service, -1).groupList(service, true))
        val bottom = playlist.moveYouTube(service, 1).moveYouTube(service, 1)
        assertEquals(listOf(FAVOURITES_GROUP, ALL_GROUP, "News", "Sports", "Kids", YOUTUBE_GROUP), bottom.groupList(service + "Kids", true))
    }

    @Test
    fun favouritesAndAllCanBeHidden() {
        assertEquals(service, playlist.copy(showFavourites = false, showAll = false).groupList(service, false))
    }
}
