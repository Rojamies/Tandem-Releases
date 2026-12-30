package app.tandem.player.playback

import kotlinx.coroutines.flow.MutableStateFlow

/** What is playing on a phone, for the notification and picture-in-picture, which live outside the screens. */
object NowPlaying {
    data class Info(val title: String, val subtitle: String, val playing: Boolean)

    val info = MutableStateFlow<Info?>(null)
    private var owner: Any? = null
    private var onPlay: () -> Unit = {}
    private var onPause: () -> Unit = {}

    fun set(by: Any, value: Info, play: () -> Unit, pause: () -> Unit) {
        owner = by
        onPlay = play
        onPause = pause
        info.value = value
    }

    /** A player that closes must not clear the one that replaced it. */
    fun clear(by: Any) {
        if (owner !== by) return
        owner = null
        onPlay = {}
        onPause = {}
        info.value = null
    }

    fun play() = onPlay()
    fun pause() = onPause()
    fun toggle() = if (info.value?.playing == true) pause() else play()
}
