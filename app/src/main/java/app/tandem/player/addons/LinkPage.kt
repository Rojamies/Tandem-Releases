package app.tandem.player.addons

import app.tandem.player.data.friendly
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import java.io.IOException
import java.io.InputStream
import java.net.ServerSocket
import java.net.Socket
import java.net.URLDecoder

/**
 * A small web page that a TV serves on the home network, so an add-on link can be pasted from any
 * phone or computer. It answers only at an address holding [secret], which is shown on the TV, and
 * it never shows the add-ons already there, since their links can hold private settings.
 *
 * [add] takes what was pasted and returns the add-on's name.
 */
class LinkPage(private val secret: String, private val add: suspend (String) -> String) {
    /** Answers until [socket] is closed. */
    suspend fun serve(socket: ServerSocket) = coroutineScope {
        while (true) {
            val client = try {
                socket.accept()
            } catch (e: IOException) {
                break
            }
            launch(Dispatchers.IO) {
                try {
                    client.use { answer(it) }
                } catch (e: IOException) {
                    // The browser went away.
                }
            }
        }
    }

    private suspend fun answer(client: Socket) {
        client.soTimeout = 10_000
        val input = client.getInputStream().buffered()
        val request = line(input).split(' ')
        var length = 0
        for (i in 1..100) {
            val header = line(input)
            if (header.isEmpty()) break
            if (header.startsWith("Content-Length:", true)) length = header.substringAfter(':').trim().toIntOrNull() ?: 0
        }
        if (request.size < 2 || request[1].trimEnd('/') != "/$secret") return reply(client, "404 Not Found", "Use the address shown on your TV.", form = false)
        if (request[0] != "POST") return reply(client, "200 OK", "")
        if (length !in 1..MAX) return reply(client, "200 OK", "Paste an add-on link first.")
        val body = ByteArray(length)
        var read = 0
        while (read < length) {
            val n = input.read(body, read, length - read)
            if (n < 0) return
            read += n
        }
        val link = body.decodeToString().split('&').firstOrNull { it.startsWith("link=") }
            ?.let { runCatching { URLDecoder.decode(it.removePrefix("link="), "UTF-8") }.getOrNull() }?.trim()
        val message = if (link.isNullOrEmpty()) "Paste an add-on link first." else try {
            "Added " + add(link) + ". You can add another."
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            "That didn't work: " + e.friendly()
        }
        reply(client, "200 OK", message)
    }

    private fun line(input: InputStream): String {
        val out = StringBuilder()
        while (true) {
            val c = input.read()
            if (c < 0 || c == '\n'.code) return out.toString().trimEnd('\r')
            if (out.length >= MAX) throw IOException("Request too long")
            out.append(c.toChar())
        }
    }

    private fun reply(client: Socket, status: String, message: String, form: Boolean = true) {
        val safe = message.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
        val fields = if (!form) "" else
            "<form method=post><input name=link placeholder='Add-on link' autocomplete=off autocapitalize=off required><button>Add to TV</button></form>"
        val page = "<!doctype html><html><head><meta charset=utf-8><meta name=viewport content='width=device-width,initial-scale=1'>" +
            "<title>Tandem</title><style>body{font-family:sans-serif;background:#101418;color:#f2f5f7;max-width:32em;margin:auto;padding:1.5em}" +
            "input,button{width:100%;box-sizing:border-box;font-size:1.1em;padding:.8em;margin-top:.8em;border-radius:.6em;border:0}" +
            "button{background:#5cc8b5;color:#101418;font-weight:bold}</style></head><body><h2>Add an add-on to your TV</h2><p>$safe</p>$fields</body></html>"
        val bytes = page.encodeToByteArray()
        client.getOutputStream().run {
            write(("HTTP/1.1 $status\r\nContent-Type: text/html; charset=utf-8\r\nContent-Length: ${bytes.size}\r\n" +
                "Cache-Control: no-store\r\nReferrer-Policy: no-referrer\r\nConnection: close\r\n\r\n").encodeToByteArray())
            write(bytes)
            flush()
        }
    }

    private companion object {
        const val MAX = 8192
    }
}
