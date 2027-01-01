package app.tandem.player.cast

/** What is handed to a TV to play. It fetches [url] itself, so nothing goes through the phone. */
data class CastMedia(
    val url: String, val title: String, val subtitle: String = "", val poster: String? = null,
    val live: Boolean = false, val startMs: Long = 0,
) {
    /** The TV has to be told the kind of video, which is read from the address. */
    val type: String
        get() = when (url.substringBefore('?').substringAfterLast('.').lowercase()) {
            "m3u8" -> "application/x-mpegURL"
            "mpd" -> "application/dash+xml"
            "ts" -> "video/mp2t"
            "mkv" -> "video/x-matroska"
            "webm" -> "video/webm"
            else -> if (live) "application/x-mpegURL" else "video/mp4"
        }
}

/** A TV that can be cast to. */
data class CastTarget(val id: String, val name: String)
