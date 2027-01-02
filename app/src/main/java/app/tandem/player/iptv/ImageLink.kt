package app.tandem.player.iptv

import app.tandem.player.data.UserError
import app.tandem.player.data.fetch
import app.tandem.player.data.http
import kotlinx.coroutines.CancellationException
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Request

private val LINK = Regex("""https?://\S+""", RegexOption.IGNORE_CASE)
private val META = Regex("""<meta\s[^>]*>""", RegexOption.IGNORE_CASE)
private val CONTENT = Regex("""content\s*=\s*["']([^"']+)["']""", RegexOption.IGNORE_CASE)

/** The link in what was pasted, which may have words around it. Google's image pages name the picture in the address. */
fun pastedLink(text: String): String? {
    val link = LINK.find(text)?.value ?: return null
    return link.toHttpUrlOrNull()?.queryParameter("imgurl")?.takeIf { LINK.matches(it) } ?: link
}

/** The picture a web page offers for sharing. */
fun sharedImage(html: String): String? = META.findAll(html).map { it.value }
    .firstOrNull { "og:image\"" in it || "og:image'" in it }
    ?.let { CONTENT.find(it)?.groupValues?.get(1)?.replace("&amp;", "&") }

/** The address of the picture itself, behind whatever was pasted. */
suspend fun imageAddress(text: String): String {
    if (text.trim().startsWith("data:")) throw UserError("That's the picture itself rather than a link. Open it on its website and copy that address.")
    var link = pastedLink(text) ?: throw UserError("That isn't a web link.")
    // A page may lead to the picture, which then gets one look of its own.
    repeat(2) {
        val request = Request.Builder().url(link).header("User-Agent", "Mozilla/5.0 (Linux; Android 14) Tandem").build()
        val (found, next) = try {
            http.fetch(request) { r ->
                val final = r.request.url
                val type = r.body?.contentType()
                val inside = final.queryParameter("imgurl")?.takeIf { LINK.matches(it) }
                when {
                    inside != null -> null to inside
                    type?.type == "image" || final.encodedPath.endsWith(".svg", true) && type?.subtype != "html" -> final.toString() to null
                    type?.subtype == "html" -> null to sharedImage(r.peekBody(1_000_000).string())?.let { final.resolve(it)?.toString() }
                    else -> null to null
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            throw UserError("That link couldn't be opened.")
        }
        if (found != null) return found
        link = next ?: throw UserError("No picture was found at that link.")
    }
    throw UserError("No picture was found at that link.")
}
