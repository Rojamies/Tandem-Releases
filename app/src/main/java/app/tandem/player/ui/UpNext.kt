package app.tandem.player.ui

import app.tandem.player.addons.AddonClient
import app.tandem.player.addons.AddonStream
import app.tandem.player.addons.Episode
import app.tandem.player.addons.Meta
import app.tandem.player.data.Progress
import app.tandem.player.data.StreamRef
import app.tandem.player.graph
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

val Episode.label: String get() = "S$season E$episode  $title"

fun today(): String = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())

/** What follows the video that's playing. [open] finds it and moves the player on. */
class UpNext(val label: String, val open: suspend (Nav) -> Unit)

suspend fun titleRequest(meta: Meta, episode: Episode?, stream: AddonStream): VodRequest {
    val id = episode?.id ?: meta.id
    return VodRequest(
        id, meta.name, episode?.label.orEmpty(), meta.poster, meta.type, meta.id, stream.url!!, stream.headers,
        stream.subtitles + graph.addons.subtitles(meta.type, episode?.id ?: meta.videoId), meta = meta, episode = episode, stream = stream,
    )
}

fun findNext(r: VodRequest): UpNext? {
    if (r.meta == null || r.episode == null) return null
    val episode = r.meta.after(r.episode, today()) ?: return null
    // Without a match, the list of streams for that episode opens for the person to choose.
    return UpNext(episode.label) { nav -> nav.advance(r.meta, episode, nextRequest(r, r.meta, episode)) }
}

fun AddonStream.ref() = StreamRef(addon, name, description, bingeGroup)

/** The very stream played before if it's listed, or else one of the same kind. */
fun StreamRef.find(streams: List<AddonStream>): AddonStream? =
    streams.firstOrNull { it.url != null && it.name == name && it.description == description }
        ?: AddonStream(addon, name, description, null, emptyMap(), emptyList(), bingeGroup).follow(streams)

/**
 * Goes from Continue watching straight into the player, with the same stream as last time. The list of
 * streams opens instead when that one can't be found.
 */
suspend fun resume(nav: Nav, last: Progress, episodeId: String?) {
    // Add-ons may still be loading just after the app opens.
    withTimeoutOrNull(15_000) { graph.addons.addons.first { it.isNotEmpty() } }
    val meta = graph.addons.meta(last.type, last.metaId)
    val episode = episodeId?.let { id -> meta.episodes.firstOrNull { it.id == id } }
    // A show's page is the place to go when the episode is no longer listed.
    if (episodeId != null && episode == null) return nav.open(Screen.Details(last.type, last.metaId))
    val videoId = episode?.id ?: meta.videoId
    val request = try {
        last.source?.let { ref ->
            graph.addons.addons.value.filter { it.name == ref.addon && it.supports("stream", meta.type, videoId) }
                .firstNotNullOfOrNull { ref.find(AddonClient.streams(it, meta.type, videoId)) }
        }?.let { titleRequest(meta, episode, it) }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        null
    }
    nav.open(if (request != null) Screen.Vod(request) else Screen.Streams(meta, episode))
}

/** The same kind of stream for the next episode, or null when there isn't one or it can't be found out. */
suspend fun nextRequest(r: VodRequest, meta: Meta, e: Episode): VodRequest? = try {
    r.stream?.let { last ->
        graph.addons.addons.value.filter { it.name == last.addon && it.supports("stream", meta.type, e.id) }
            .firstNotNullOfOrNull { last.follow(AddonClient.streams(it, meta.type, e.id)) }
    }?.let { titleRequest(meta, e, it) }
} catch (x: CancellationException) {
    throw x
} catch (x: Exception) {
    null
}