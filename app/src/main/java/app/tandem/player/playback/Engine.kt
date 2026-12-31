package app.tandem.player.playback

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import app.tandem.player.addons.Subtitle

data class Track(val id: String, val label: String, val selected: Boolean)

/** [mime] tells ExoPlayer what a stream is when its address doesn't. */
data class Source(val url: String, val headers: Map<String, String>, val subtitles: List<Subtitle> = emptyList(), val mime: String? = null)

enum class EngineKind(val label: String) {
    VLC("VLC"), EXO("ExoPlayer");

    val other get() = if (this == VLC) EXO else VLC
}

/** What the players need from a playback library, so their controls work with any of them. */
abstract class Engine {
    var playing by mutableStateOf(false)
        protected set
    var buffering by mutableStateOf(true)
        protected set
    /** Meant to be playing, but waiting for more of the stream to arrive. */
    var stalled by mutableStateOf(false)
        protected set
    var ended by mutableStateOf(false)
        protected set
    var error by mutableStateOf<String?>(null)
        protected set
    /** The sound is in a format this engine can't decode here. */
    var silent by mutableStateOf(false)
        protected set
    /** Picture size and format, such as "1920×1080 HEVC". */
    var info by mutableStateOf("")
        protected set
    var audio by mutableStateOf<List<Track>>(emptyList())
        protected set
    var subtitles by mutableStateOf<List<Track>>(emptyList())
        protected set
    /** The picture's width over its height, or zero until it's known. */
    var aspect by mutableFloatStateOf(0f)
        protected set
    /** It started, or started again. */
    var onReady: (() -> Unit)? = null
    /** It gave up. The reason is null when a live stream just ended. */
    var onFailed: ((String?) -> Unit)? = null
    /** Something other than the screen, such as a phone call, started or paused it. */
    var onWanted: ((Boolean) -> Unit)? = null
    /** Whether the picture fills its space even if that changes its shape. */
    var stretch by mutableStateOf(false)

    abstract val position: Long
    /** Zero until it's known. */
    abstract val duration: Long
    abstract fun load(source: Source, startMs: Long)
    abstract fun play()
    abstract fun pause()
    abstract fun seekTo(ms: Long)
    abstract fun selectAudio(id: String)
    /** Null turns subtitles off. */
    abstract fun selectSubtitle(id: String?)
    abstract fun release()
    /** Ends the connection, waiting until it has. [load] starts again. */
    abstract suspend fun stop()
    /** The app left the screen. */
    open fun hidePicture() {}
    open fun showPicture() {}
    /**
     * Stops decoding the picture and leaves the sound. A TV changes its refresh rate to suit any video that is
     * being decoded, even one out of sight. Take [Picture] off the screen while this is on.
     */
    open fun soundOnly(on: Boolean) {}

    @Composable
    abstract fun Picture(modifier: Modifier)
}

fun languageName(code: String?): String? {
    val c = code?.trim()?.takeIf { it.isNotEmpty() && it != "und" } ?: return null
    val name = java.util.Locale(c.substringBefore('-').take(3)).displayLanguage
    return name.replaceFirstChar(Char::uppercase)
}