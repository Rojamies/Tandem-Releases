package app.tandem.player

import app.tandem.player.addons.LinkPage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import okhttp3.FormBody
import okhttp3.OkHttpClient
import okhttp3.Request
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.ServerSocket

class LinkPageTest {
    @Test
    fun `takes a link only at the secret address`() = runBlocking {
        val got = ArrayList<String>()
        val socket = ServerSocket(0)
        val job = launch(Dispatchers.IO) { LinkPage("abc123") { got += it; "<Name>" }.serve(socket) }
        val client = OkHttpClient()
        fun send(path: String, link: String?) = client.newCall(
            Request.Builder().url("http://127.0.0.1:${socket.localPort}/$path")
                .apply { link?.let { post(FormBody.Builder().add("link", it).build()) } }.build(),
        ).execute().use { it.code to it.body!!.string() }
        try {
            assertEquals(404, send("wrong", "https://a/manifest.json").first)
            assertTrue(send("abc123", null).second.contains("<form"))
            val added = send("abc123", "https://a/x=1&y=2/manifest.json")
            assertTrue(added.second.contains("Added &lt;Name&gt;"))
            assertEquals(listOf("https://a/x=1&y=2/manifest.json"), got)
        } finally {
            socket.close()
            job.join()
        }
    }
}
