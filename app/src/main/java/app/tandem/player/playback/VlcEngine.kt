package app.tandem.player.playback

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.res.Configuration
import android.media.AudioManager
import android.net.Uri
import android.view.ViewGroup
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import app.tandem.player.graph
import org.videolan.libvlc.LibVLC
import org.videolan.libvlc.Media
import org.videolan.libvlc.MediaPlayer
import org.videolan.libvlc.interfaces.IMedia
import org.videolan.libvlc.util.VLCVideoLayout
import kotlin.concurrent.thread

/** Plays with VLC, which brings its own decoders for formats the device's chip handles badly or not at all. */
class VlcEngine(private val context: Context) : Engine() {
    private val vlc = LibVLC(context, arrayListOf("--network-caching=3000", "--http-reconnect", "--avcodec-skiploopfilter=0"))
    private val player = MediaPlayer(vlc)
    private var source: Source? = null
    private var length = 0L
    private var chosen: String? = null
    /** Set once a language has been chosen, so a track the person picks afterwards stays. */
    private var audioSettled = false
    private var layout: VLCVideoLayout? = null
    private var hidden = false

    private val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private val focusListener = AudioManager.OnAudioFocusChangeListener { if (it < 0) pause() }
    private val unplugged = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) = pause()
    }

    init {
        ContextCompat.registerReceiver(context, unplugged, IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY), ContextCompat.RECEIVER_NOT_EXPORTED)
        player.setEventListener { e ->
            when (e.type) {
                MediaPlayer.Event.Buffering -> buffering = e.buffering < 100f
                MediaPlayer.Event.Playing -> {
                    playing = true
                    ended = false
                    // A video that started with the screen off has nowhere to draw yet.
                    if (hidden) player.setVideoTrackEnabled(false)
                    readTracks()
                }
                MediaPlayer.Event.Paused, MediaPlayer.Event.Stopped -> playing = false
                MediaPlayer.Event.EndReached -> { playing = false; buffering = false; ended = true }
                MediaPlayer.Event.EncounteredError -> { playing = false; buffering = false; error = "VLC couldn't play this stream." }
                MediaPlayer.Event.LengthChanged -> length = e.lengthChanged
                MediaPlayer.Event.Vout, MediaPlayer.Event.ESAdded, MediaPlayer.Event.ESDeleted, MediaPlayer.Event.ESSelected -> readTracks()
            }
        }
    }

    override val position: Long get() = if (ended) length else player.time.coerceAtLeast(0)
    override val duration: Long get() = length

    override fun load(source: Source, startMs: Long) {
        // A new video: its length isn't known yet, and the last one's subtitle choice doesn't apply.
        if (this.source?.url != source.url) { length = 0; chosen = null; audioSettled = false }
        this.source = source
        error = null
        ended = false
        buffering = true
        val media = Media(vlc, Uri.parse(source.url))
        media.setHWDecoderEnabled(true, false)
        fun header(name: String) = source.headers.entries.firstOrNull { it.key.equals(name, true) }?.value
        media.addOption(":http-user-agent=" + (header("User-Agent") ?: "Tandem"))
        header("Referer")?.let { media.addOption(":http-referrer=$it") }
        if (startMs > 0) media.addOption(":start-time=${startMs / 1000}")
        graph.store.state.value.audioLanguage.code?.let { media.addOption(":audio-language=$it") }
        player.media = media
        media.release()
        play()
    }

    override fun play() {
        @Suppress("DEPRECATION")
        audioManager.requestAudioFocus(focusListener, AudioManager.STREAM_MUSIC, AudioManager.AUDIOFOCUS_GAIN)
        if (ended) source?.let { load(it, 0) } else player.play()
    }

    override fun pause() {
        if (player.isPlaying) player.pause()
    }

    override fun seekTo(ms: Long) {
        if (ended) source?.let { load(it, ms) } else player.time = ms
    }

    private fun readTracks() {
        val own = player.audioTracks.orEmpty().filter { it.id >= 0 }
        // VLC doesn't always go by the option above, so the track's name is checked too.
        if (!audioSettled) graph.store.state.value.audioLanguage.pick(own.map { it.name })?.let {
            audioSettled = true
            if (own[it].id != player.audioTrack) player.audioTrack = own[it].id
        }
        audio = player.audioTracks.orEmpty().filter { it.id >= 0 }.map { Track("${it.id}", it.name, it.id == player.audioTrack) }
        val written = player.spuTracks.orEmpty().filter { it.id >= 0 }
        // Subtitles from add-ons are only fetched when picked. Once added, VLC lists them itself.
        val extra = source?.subtitles.orEmpty().mapIndexed { i, s -> Track("ext:$i", "${languageName(s.lang) ?: s.lang} (add-on)", chosen == "ext:$i") }
        val external = chosen?.startsWith("ext:") == true
        subtitles = written.map { Track("${it.id}", it.name, !external && it.id == player.spuTrack) } + extra
        player.currentVideoTrack?.let { v: IMedia.VideoTrack ->
            info = "${v.width}×${v.height} ${v.codec.orEmpty().substringBefore(" - ")}".trim()
            // Some broadcasts have pixels that aren't square.
            val pixel = if (v.sarNum > 0 && v.sarDen > 0) v.sarNum.toFloat() / v.sarDen else 1f
            if (v.width > 0 && v.height > 0) aspect = v.width * pixel / v.height
        }
    }

    override fun selectAudio(id: String) {
        audioSettled = true
        player.audioTrack = id.toInt()
        readTracks()
    }

    override fun selectSubtitle(id: String?) {
        chosen = id
        when {
            id == null -> player.spuTrack = -1
            id.startsWith("ext:") -> source?.subtitles?.getOrNull(id.removePrefix("ext:").toInt())?.let { player.addSlave(IMedia.Slave.Type.Subtitle, Uri.parse(it.url), true) }
            else -> player.spuTrack = id.toInt()
        }
        readTracks()
    }

    override fun hidePicture() {
        if (layout == null || hidden) return
        hidden = true
        player.setVideoTrackEnabled(false)
        player.detachViews()
    }

    override fun showPicture() {
        val view = layout
        if (!hidden || view == null) return
        hidden = false
        player.attachViews(view, null, true, false)
        applyShape()
        // Off first, so that the picture is opened afresh even if VLC thinks it still has one.
        player.setVideoTrackEnabled(false)
        player.setVideoTrackEnabled(true)
        // A paused video has no new frame to draw, so ask for the current one again.
        view.postDelayed({ if (layout === view && !hidden && !ended && !player.isPlaying) player.time = player.time }, 500)
    }

    private fun applyShape() {
        player.videoScale = if (stretch) MediaPlayer.ScaleType.SURFACE_FILL else MediaPlayer.ScaleType.SURFACE_BEST_FIT
    }

    override fun release() {
        // Nothing may touch the picture from here on.
        layout = null
        player.setEventListener(null)
        context.unregisterReceiver(unplugged)
        @Suppress("DEPRECATION")
        audioManager.abandonAudioFocus(focusListener)
        player.detachViews()
        // Stopping waits for the network, which would freeze the screen.
        thread {
            player.stop()
            player.release()
            vlc.release()
        }
    }

    @Composable
    override fun Picture(modifier: Modifier) = AndroidView(
        factory = {
            // VLC swaps width and height when its window's shape differs from the way the device is held, which
            // shrinks the picture in the miniplayer of an upright phone. The picture's window is always wide.
            val wide = it.createConfigurationContext(Configuration().apply { orientation = Configuration.ORIENTATION_LANDSCAPE })
            VLCVideoLayout(wide).apply {
                descendantFocusability = ViewGroup.FOCUS_BLOCK_DESCENDANTS
                player.attachViews(this, null, true, false)
                layout = this
            }
        },
        modifier = modifier,
        update = { applyShape() },
    )
}

/** VLC can only be told these two. Streams that need other headers have to use ExoPlayer. */
fun vlcCanSend(headers: Map<String, String>) = headers.keys.all { it.equals("User-Agent", true) || it.equals("Referer", true) }
