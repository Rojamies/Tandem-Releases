package app.tandem.player

import app.tandem.player.data.AppState
import app.tandem.player.data.Progress
import app.tandem.player.data.json
import app.tandem.player.data.merge
import app.tandem.player.data.migrate
import app.tandem.player.data.obj
import app.tandem.player.data.shared
import app.tandem.player.data.stamp
import app.tandem.player.data.SyncState
import app.tandem.player.sync.PairCode
import app.tandem.player.sync.Wire
import app.tandem.player.update.parseRelease
import app.tandem.player.data.watch
import app.tandem.player.data.withProgress
import app.tandem.player.data.withWatched
import kotlinx.serialization.encodeToString
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream

class SyncTest {
    private fun AppState.at(time: Long, change: (AppState) -> AppState) = stamp(this, change(this), time)

    @Test
    fun `each part keeps its newest version`() {
        val phone = AppState().at(10) { it.copy(addons = listOf("a")) }.at(30) { it.copy(githubToken = "new") }
        val tv = AppState().at(20) { it.copy(addons = listOf("b"), githubToken = "old", channels = listOf("one")) }
        val both = merge(tv, phone, true)
        assertEquals(listOf("b"), both.addons)
        assertEquals("new", both.githubToken)
        assertEquals(listOf("one"), both.channels)
        assertEquals("both sides agree", both.shared(), merge(phone, both, false).shared())
    }

    @Test
    fun `watched marks follow playing, marking and syncing`() {
        fun at(position: Long, time: Long) = Progress("tt1", "Film", positionMs = position, durationMs = 1_000_000, updatedAt = time)
        val half = AppState().withProgress(at(500_000, 10))
        assertEquals(500_000L, half.watch("tt1").resume?.positionMs)
        assertFalse(half.watch("tt1").watched)

        val done = half.withProgress(at(990_000, 20))
        assertTrue(done.watch("tt1").watched)
        assertNull(done.watch("tt1").resume)
        // Watching again keeps the mark and can be resumed.
        val again = done.withProgress(at(100_000, 30))
        assertTrue(again.watch("tt1").watched)
        assertEquals(100_000L, again.watch("tt1").resume?.positionMs)

        // Unwatching wins over the other device's older progress.
        val cleared = merge(again.withWatched(listOf("tt1"), false, 40), again, false)
        assertFalse(cleared.watch("tt1").watched)
        assertNull(cleared.watch("tt1").resume)
        assertFalse(merge(again, cleared, false).watch("tt1").watched)
        assertEquals(200_000L, cleared.withProgress(at(200_000, 50)).watch("tt1").resume?.positionMs)
    }

    @Test
    fun `an empty device never wipes a full one`() {
        val full = AppState().at(5) { it.copy(githubToken = "k", addons = listOf("a")) }
        assertEquals(full, merge(full, AppState(), true))
        assertEquals("k", merge(AppState(), full, false).githubToken)
        // Signing out is a change like any other, and does carry over.
        assertNull(merge(full, full.at(9) { it.copy(githubToken = null) }, false).githubToken)
    }

    @Test
    fun `watch history combines`() {
        fun p(key: String, at: Long) = Progress(key, "T", positionMs = at, updatedAt = at)
        val m = merge(AppState(progress = listOf(p("a", 5), p("b", 1))), AppState(progress = listOf(p("b", 9), p("c", 2))), false)
        assertEquals(listOf("b" to 9L, "a" to 5L, "c" to 2L), m.progress.map { it.key to it.positionMs })
    }

    @Test
    fun `device details are not sent, and old saves still open`() {
        val s = AppState(githubToken = "k", sync = SyncState(id = "me", key = "secret"))
        assertFalse("secret" in json.encodeToString(s.shared()))
        assertEquals("k", json.decodeFromString<AppState>("""{"githubToken":"k","autoplayNext":false}""").githubToken)
    }

    @Test
    fun `a 0,3 save keeps its live TV and favourites`() {
        val old = json.decodeFromString<AppState>(
            """{"iptv":{"type":"XTREAM","server":"http://tv.example.com:80","username":"u","password":"p"},"torboxKey":"k","favourites":["xc:5","xc:2"],
            "lastChannel":"xc:5","progress":[{"key":"tt1","title":"T"},{"key":"library:a","title":"F","type":"library"}],"changed":{"IPTV":7,"FAVOURITES":9,"TORBOX":3}}"""
        )
        val s = migrate(old)
        assertEquals("tv.example.com", s.playlists.single().name)
        assertEquals("p", s.playlists.single().config.password)
        assertEquals(listOf("main/xc:5", "main/xc:2"), s.channels)
        assertEquals(mapOf("PLAYLISTS" to 7L, "CHANNELS" to 9L), s.changed)
        assertEquals(listOf("tt1"), s.progress.map { it.key })
        assertEquals("doing it twice changes nothing", s, migrate(s))
        // A device that hasn't updated yet doesn't undo it, or get told it was signed out.
        assertEquals(s.playlists, merge(s, old, true).playlists)
        assertFalse("IPTV" in s.shared().changed)
    }

    @Test
    fun `pairing codes survive typing`() {
        val code = PairCode("192.168.1.254", 47180, PairCode.newKey())
        assertEquals(26, code.text().length)
        assertEquals(code, PairCode.parse(code.text()))
        assertEquals(code, PairCode.parse(PairCode.PREFIX + code.text()))
        assertEquals(code, PairCode.parse(" " + code.text().lowercase().chunked(4).joinToString(" ").replace('0', 'o')))
        assertNull(PairCode.parse("hello"))
        assertNull(PairCode.parse("https://example.com"))
    }

    @Test
    fun `messages need the right secret and direction`() {
        val out = ByteArrayOutputStream().also { Wire.send(it, "s3cret", "phone", "hello") }.toByteArray()
        assertEquals("hello", Wire.receive(out.inputStream(), "s3cret", "phone"))
        assertFalse("hello" in out.decodeToString())
        assertThrows(Exception::class.java) { Wire.receive(out.inputStream(), "wrong", "phone") }
        assertThrows(Exception::class.java) { Wire.receive(out.inputStream(), "s3cret", "tv") }
        assertThrows(Exception::class.java) { Wire.receive(byteArrayOf(0x7f, 0, 0, 0).inputStream(), "s3cret", "tv") }
    }

    @Test
    fun `reads releases`() {
        fun release(tag: String, name: String = "") = parseRelease(json.parseToJsonElement(
            """{"tag_name":"$tag","name":"$name","body":"Notes","assets":[{"name":"x.txt","url":"no"},{"name":"tandem.apk","url":"https://api/1","size":5,"digest":"sha256:ab"}]}"""
        ).obj!!)
        val r = release("v0.3.12")!!
        assertEquals(12, r.build)
        assertEquals("https://api/1", r.url)
        assertEquals("ab", r.sha256)
        assertEquals("0.3.12", r.version)
        assertEquals("0.4.0", release("v0.4.4", "Tandem 0.4.0")!!.version)
        assertNull(release("nightly"))
        assertTrue(release("v1.0.13")!!.build > r.build)
        val test = parseRelease(json.parseToJsonElement(
            """{"tag_name":"test","name":"Test build 8","assets":[{"name":"tandem-test-0.4.1-8.apk","url":"https://api/2"}]}"""
        ).obj!!)!!
        assertEquals(8, test.build)
        assertEquals("0.4.1 build 8", test.version)
        assertNull(release("test", "Something else"))
    }
}