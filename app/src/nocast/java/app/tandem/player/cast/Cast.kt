package app.tandem.player.cast

import android.content.Context

/** Stands in for casting in the F-Droid build, which leaves out Google's library. */
object Cast {
    const val supported = false
    val device: String? = null
    val devices: List<CastTarget> = emptyList()
    val paused = false
    val ended = false
    val position = 0L
    val duration = 0L
    val failed: String? = null
    fun scan(context: Context): () -> Unit = {}
    fun connect(context: Context, id: String) {}
    fun play(media: CastMedia) {}
    fun toggle() {}
    fun seek(ms: Long) {}
    fun stop() {}
}
