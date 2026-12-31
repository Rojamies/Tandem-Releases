package app.tandem.player.iptv

import app.tandem.player.data.YouTubeLink
import app.tandem.player.data.getJson
import app.tandem.player.data.obj
import app.tandem.player.data.str
import kotlinx.coroutines.CancellationException

/** Stands where a playlist's id would, so YouTube streams work as channels do. */
const val YOUTUBE = "youtube"

val Channel.isYouTube: Boolean get() = playlist == YOUTUBE

/** The name as a card shows it: a stream's title goes under whose it is. */
val Channel.cardName: String
    get() = maker?.takeIf { name.startsWith("$it: ") }?.let { "$it:\n${name.substring(it.length + 2)}" } ?: name

private val videoLink = Regex("""(?:youtu\.be/|youtube\.com/(?:watch\?(?:[^#\s]*&)?v=|live/|embed/|shorts/))([A-Za-z0-9_-]{11})(?![A-Za-z0-9_-])""")

/** The video a pasted link or share message points to, or null if it isn't a link to one. */
fun youtubeId(text: String): String? = videoLink.find(text)?.groupValues?.get(1)

fun watchLink(id: String) = "https://www.youtube.com/watch?v=$id"

fun YouTubeLink.channel() = Channel(
    id = "$YOUTUBE/$id",
    name = if (author.isBlank()) name else "$author: $name",
    group = "YouTube",
    url = watchLink(id),
    logo = thumbnail,
)

/** Asks YouTube for the video's title. A link it won't describe is still kept, under its id. */
suspend fun lookUpYouTube(id: String): YouTubeLink = try {
    val o = getJson("https://www.youtube.com/oembed?format=json&url=https%3A%2F%2Fwww.youtube.com%2Fwatch%3Fv%3D$id").obj
    YouTubeLink(id, o?.str("title") ?: "YouTube $id", o?.str("author_name").orEmpty(), o?.str("thumbnail_url"))
} catch (e: CancellationException) {
    throw e
} catch (e: Exception) {
    YouTubeLink(id, "YouTube $id")
}
