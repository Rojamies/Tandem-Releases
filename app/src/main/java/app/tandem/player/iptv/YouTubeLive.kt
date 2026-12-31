package app.tandem.player.iptv

import android.os.SystemClock
import app.tandem.player.data.HttpError
import app.tandem.player.data.UserError
import app.tandem.player.data.YouTubeChannel
import app.tandem.player.data.arr
import app.tandem.player.data.fetchJson
import app.tandem.player.data.friendly
import app.tandem.player.data.http
import app.tandem.player.data.obj
import app.tandem.player.data.str
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonElement
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Request

/** Each check spends some of the key's daily allowance, so they are spaced out. */
private const val CHECK_MS = 5 * 60_000L

/** How a channel was pointed to: the name of the API's parameter, and its value. */
fun youtubeChannelRef(text: String): Pair<String, String>? {
    val t = text.trim()
    Regex("""youtube\.com/channel/(UC[A-Za-z0-9_-]{22})""").find(t)?.let { return "id" to it.groupValues[1] }
    Regex("""youtube\.com/user/([^/?#\s]+)""").find(t)?.let { return "forUsername" to it.groupValues[1] }
    Regex("""(?:youtube\.com/|^)@([^/?#\s]+)""").find(t)?.let { return "forHandle" to "@" + it.groupValues[1] }
    return null
}

/** A stream that is on now. */
data class LiveVideo(val channelId: String, val videoId: String, val title: String)

/** The ones among a videos.list answer that are live, not upcoming or over. */
fun liveVideos(answer: JsonElement): List<LiveVideo> = answer.obj?.get("items").arr.mapNotNull { item ->
    val o = item.obj ?: return@mapNotNull null
    val s = o["snippet"].obj ?: return@mapNotNull null
    if (s.str("liveBroadcastContent") != "live") return@mapNotNull null
    LiveVideo(s.str("channelId") ?: return@mapNotNull null, o.str("id") ?: return@mapNotNull null, s.str("title").orEmpty())
}

/** The key goes in a header, so that it never shows up in an address or an error. */
private suspend fun api(key: String, path: String, vararg query: Pair<String, String>): JsonElement {
    val url = "https://www.googleapis.com/youtube/v3/$path".toHttpUrl().newBuilder()
        .apply { query.forEach { (k, v) -> addQueryParameter(k, v) } }.build()
    return try {
        http.fetchJson(Request.Builder().url(url).header("X-Goog-Api-Key", key).build())
    } catch (e: HttpError) {
        throw UserError(
            when {
                "quota" in e.body.lowercase() -> "Today's YouTube allowance for this key is used up."
                e.code == 400 || e.code == 403 -> "YouTube refused the key. Check that YouTube Data API v3 is turned on for it."
                else -> "YouTube didn't answer (error ${e.code})."
            },
        )
    }
}

suspend fun findYouTubeChannel(key: String, ref: Pair<String, String>): YouTubeChannel {
    val item = api(key, "channels", "part" to "snippet,contentDetails", ref).obj?.get("items").arr.firstOrNull()?.obj
    val uploads = item?.get("contentDetails").obj?.get("relatedPlaylists").obj?.str("uploads")
    val id = item?.str("id")
    if (item == null || id == null || uploads == null) throw UserError("YouTube has no channel by that name.")
    val s = item["snippet"].obj
    return YouTubeChannel(id, s?.str("title") ?: ref.second, uploads, s?.get("thumbnails").obj?.get("default").obj?.str("url"))
}

/** Watches the added channels and says which of them are streaming. */
class YouTubeLive {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _streams = MutableStateFlow<List<Channel>>(emptyList())
    val streams: StateFlow<List<Channel>> = _streams.asStateFlow()
    private val _problem = MutableStateFlow<String?>(null)
    /** Why the last check didn't work, if it didn't. */
    val problem: StateFlow<String?> = _problem.asStateFlow()

    private var key: String? = null
    private var channels: List<YouTubeChannel> = emptyList()
    private var job: Job? = null
    private var checkedAt = 0L

    @Synchronized
    fun watch(apiKey: String?, wanted: List<YouTubeChannel>) {
        key = apiKey
        channels = wanted
        job?.cancel()
        _problem.value = null
        val ids = wanted.map { "$YOUTUBE/${it.id}" }
        _streams.value = if (apiKey == null) emptyList() else _streams.value.filter { it.id.substringBefore(':') in ids }
        check(force = true)
    }

    /** Looks again if it's time to. */
    @Synchronized
    fun check(force: Boolean = false) {
        val apiKey = key ?: return
        val wanted = channels
        val now = SystemClock.elapsedRealtime()
        if (wanted.isEmpty() || job?.isActive == true && !force || !force && now - checkedAt < CHECK_MS) return
        checkedAt = now
        job = scope.launch {
            try {
                val recent = wanted.flatMap { recentVideos(apiKey, it) }.distinct()
                val live = recent.chunked(50).flatMap { liveVideos(api(apiKey, "videos", "part" to "snippet", "id" to it.joinToString(","))) }
                _streams.value = wanted.flatMap { c -> live.filter { it.channelId == c.id }.mapIndexed { i, v -> c.stream(v, first = i == 0) } }
                _problem.value = null
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // What was found last stays up.
                _problem.value = e.friendly()
            }
        }
    }
}

/**
 * The videos to look for a live one among. Far cheaper than searching. Each channel has a list of just its
 * livestreams, where a nonstop one isn't buried under later uploads. YouTube doesn't document that list, so
 * a channel without it is looked up by all its uploads.
 */
private suspend fun recentVideos(key: String, c: YouTubeChannel): List<String> {
    suspend fun list(playlist: String) =
        api(key, "playlistItems", "part" to "contentDetails", "playlistId" to playlist, "maxResults" to "50")
            .obj?.get("items").arr.mapNotNull { it.obj?.get("contentDetails").obj?.str("videoId") }
    val streams = try {
        list(liveList(c.id))
    } catch (e: UserError) {
        emptyList()
    }
    return streams.ifEmpty { list(c.uploads) }
}

/** The id of a channel's list of livestreams, made from the channel's own. */
fun liveList(channelId: String) = "UULV" + channelId.removePrefix("UC")

/** Stands in for a favourite channel that isn't streaming. Null for any other favourite. */
fun offlineYouTube(id: String, channels: List<YouTubeChannel>): Channel? =
    channels.firstOrNull { "$YOUTUBE/${it.id}" == id }?.let { Channel(id = id, name = it.name, group = "YouTube", url = "", logo = it.logo) }

/** The first stream keeps the channel's own id, so it stays a favourite from one broadcast to the next. */
fun YouTubeChannel.stream(v: LiveVideo, first: Boolean) = Channel(
    id = if (first) "$YOUTUBE/$id" else "$YOUTUBE/$id:${v.videoId}",
    name = "$name: ${v.title}",
    maker = name,
    group = "YouTube",
    url = watchLink(v.videoId),
    logo = logo,
)
