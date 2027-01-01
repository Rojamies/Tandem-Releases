@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package app.tandem.player.playback

import androidx.media3.exoplayer.DefaultLoadControl
import app.tandem.player.data.BufferSize
import android.content.Context
import android.net.Uri
import android.view.ViewGroup
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.Tracks
import androidx.media3.common.VideoSize
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.upstream.DefaultLoadErrorHandlingPolicy
import androidx.media3.extractor.DefaultExtractorsFactory
import androidx.media3.extractor.ts.DefaultTsPayloadReaderFactory
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import app.tandem.player.addons.Subtitle
import app.tandem.player.data.http
import app.tandem.player.graph

class Playback(context: Context, live: Boolean, buffer: BufferSize = BufferSize.NORMAL) {
    val source = OkHttpDataSource.Factory(http).setUserAgent("Tandem")
    val player: ExoPlayer = ExoPlayer.Builder(context, DefaultRenderersFactory(context).setEnableDecoderFallback(true))
        .setMediaSourceFactory(
            DefaultMediaSourceFactory(
                source,
                DefaultExtractorsFactory().apply {
                    // Many IPTV streams never send full keyframes, and wouldn't start without this. Files
                    // always have them, and starting anywhere else would show a broken picture.
                    if (live) setTsExtractorFlags(DefaultTsPayloadReaderFactory.FLAG_ALLOW_NON_IDR_KEYFRAMES)
                },
            ).apply {
                // The live player has its own fallbacks, so don't linger on a dead channel.
                if (live) setLoadErrorHandlingPolicy(DefaultLoadErrorHandlingPolicy(1))
            }
        )
        .setAudioAttributes(AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MOVIE).build(), true)
        .setHandleAudioBecomingNoisy(true)
        .apply {
            // How much to hold: at least, at most, before starting and before carrying on after running dry.
            if (buffer == BufferSize.LOW) setLoadControl(DefaultLoadControl.Builder().setBufferDurationsMs(5_000, 20_000, 1_000, 2_000).build())
            if (buffer == BufferSize.HIGH) setLoadControl(DefaultLoadControl.Builder().setBufferDurationsMs(50_000, 60_000, 6_000, 10_000).build())
        }
        .build()

    init {
        // Also used by live TV. It makes no difference to a video with one audio track.
        graph.store.state.value.audioLanguage.code?.let {
            player.trackSelectionParameters = player.trackSelectionParameters.buildUpon().setPreferredAudioLanguage(it).build()
        }
    }
}

fun explain(e: PlaybackException) = when (e.errorCode) {
    PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED, PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT -> "Couldn't reach the stream. Check your connection."
    PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS -> "The server refused the stream. It may be offline, or you may have too many streams open."
    PlaybackException.ERROR_CODE_DECODER_INIT_FAILED, PlaybackException.ERROR_CODE_DECODING_FAILED,
    PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED, PlaybackException.ERROR_CODE_DECODING_FORMAT_EXCEEDS_CAPABILITIES -> "This device can't play this video format."
    else -> "This stream won't play."
}

class ExoEngine(context: Context, private val live: Boolean = false, buffer: BufferSize = BufferSize.NORMAL) : Engine() {
    private val playback = Playback(context, live, buffer)
    private val player = playback.player
    private var held = false

    init {
        player.addListener(object : Player.Listener {
            override fun onIsPlayingChanged(isPlaying: Boolean) { playing = isPlaying }
            override fun onPlaybackStateChanged(state: Int) {
                buffering = state == Player.STATE_BUFFERING
                ended = state == Player.STATE_ENDED
                stalled = state == Player.STATE_BUFFERING && player.playWhenReady
                if (state == Player.STATE_READY) { error = null; onReady?.invoke() }
                // Live never truly ends, so this is a dropped connection.
                if (live && state == Player.STATE_ENDED) onFailed?.invoke(null)
            }
            override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
                stalled = playWhenReady && player.playbackState == Player.STATE_BUFFERING
                onWanted?.invoke(playWhenReady)
            }
            // A call or voice assistant holds live TV without a pause, and it would carry on from there.
            override fun onPlaybackSuppressionReasonChanged(reason: Int) {
                if (!live) return
                if (reason == Player.PLAYBACK_SUPPRESSION_REASON_TRANSIENT_AUDIO_FOCUS_LOSS) {
                    held = true
                    onWanted?.invoke(false)
                } else if (held) {
                    held = false
                    if (player.playWhenReady) onWanted?.invoke(true)
                }
            }
            override fun onPlayerError(e: PlaybackException) {
                if (live && e.errorCode == PlaybackException.ERROR_CODE_BEHIND_LIVE_WINDOW) {
                    player.seekToDefaultPosition()
                    player.prepare()
                    return
                }
                buffering = false
                error = explain(e)
                onFailed?.invoke(error)
            }
            override fun onVideoSizeChanged(size: VideoSize) {
                aspect = size.aspect()
                readInfo()
            }
            override fun onTracksChanged(tracks: Tracks) {
                silent = tracks.containsType(C.TRACK_TYPE_AUDIO) && !tracks.isTypeSupported(C.TRACK_TYPE_AUDIO)
                audio = read(tracks, C.TRACK_TYPE_AUDIO)
                subtitles = read(tracks, C.TRACK_TYPE_TEXT)
                readInfo()
            }
        })
    }

    init {
        player.setVideoFrameMetadataListener { timeUs, _, _, _ -> stamp(timeUs) }
    }

    private fun readInfo() {
        val f = player.videoFormat ?: return
        info = "${f.width}×${f.height} ${f.sampleMimeType.orEmpty().substringAfter('/').uppercase()}".trim()
    }

    private fun read(tracks: Tracks, type: Int): List<Track> = tracks.groups.flatMapIndexed { g, group ->
        if (group.type != type) emptyList()
        else (0 until group.length).filter(group::isTrackSupported).map { i -> Track("$g:$i", name(group.getTrackFormat(i)), group.isTrackSelected(i)) }
    }.let { list -> list.mapIndexed { n, t -> if (t.label.isEmpty()) t.copy(label = "Track ${n + 1}") else t } }

    private fun name(f: Format) = listOfNotNull(
        languageName(f.language), f.label,
        when (f.channelCount) { 1 -> "Mono"; 2 -> "Stereo"; 6 -> "5.1"; 8 -> "7.1"; else -> null },
    ).joinToString(" · ")

    // Live streams seldom say their frame rate, but the times of the frames give it away. Each batch of them is
    // read afresh, so a change part way through is noticed.
    private val stamps = LongArray(31)
    private var stamped = 0
    @Volatile private var measured = 0f

    private fun stamp(timeUs: Long) {
        if (stamped >= stamps.size) stamped = 0
        stamps[stamped++] = timeUs
        if (stamped < stamps.size) return
        // The middle gap, so a dropped frame or a jump in the stream doesn't count.
        val gap = LongArray(stamps.size - 1) { stamps[it + 1] - stamps[it] }.apply { sort() }[(stamps.size - 1) / 2]
        if (gap > 0) measured = 1_000_000f / gap
    }

    override fun video(): VideoStats? {
        val f = player.videoFormat ?: return null
        val frames = player.videoDecoderCounters?.let { it.renderedOutputBufferCount + it.droppedBufferCount } ?: 0
        return VideoStats(f.width, f.height, if (f.frameRate > 0) f.frameRate else measured, frames)
    }

    override val position: Long get() = player.currentPosition
    override val duration: Long get() = player.duration.takeIf { it != C.TIME_UNSET && it > 0 } ?: 0

    override fun load(source: Source, startMs: Long) {
        playback.source.setDefaultRequestProperties(source.headers)
        error = null
        silent = false
        stamped = 0
        measured = 0f
        player.setMediaItem(MediaItem.Builder().setUri(source.url).setMimeType(source.mime).setSubtitleConfigurations(source.subtitles.map(::subtitleTrack)).build())
        if (startMs > 0) player.seekTo(startMs)
        player.prepare()
        player.playWhenReady = true
    }

    override fun play() {
        if (ended) player.seekTo(0)
        player.play()
    }

    override fun pause() = player.pause()
    override fun seekTo(ms: Long) = player.seekTo(ms)

    private fun pick(id: String) {
        val (g, i) = id.split(':').map(String::toInt)
        val group = player.currentTracks.groups.getOrNull(g) ?: return
        player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
            .setTrackTypeDisabled(group.type, false)
            .setOverrideForType(TrackSelectionOverride(group.mediaTrackGroup, i)).build()
    }

    override fun selectAudio(id: String) = pick(id)

    override fun selectSubtitle(id: String?) {
        if (id != null) pick(id)
        else player.trackSelectionParameters = player.trackSelectionParameters.buildUpon().setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true).build()
    }

    override fun release() = player.release()
    override suspend fun stop() = player.stop()

    @Composable
    override fun Picture(modifier: Modifier) = AndroidView(
        factory = {
            PlayerView(it).apply {
                useController = false
                descendantFocusability = ViewGroup.FOCUS_BLOCK_DESCENDANTS
                isFocusable = false
                player = this@ExoEngine.player
            }
        },
        modifier = modifier,
        update = { it.resizeMode = resizeMode(stretch) },
        onRelease = { it.player = null },
    )
}

fun VideoSize.aspect() = if (width > 0 && height > 0) width * pixelWidthHeightRatio / height else 0f

fun resizeMode(stretch: Boolean) = if (stretch) AspectRatioFrameLayout.RESIZE_MODE_FILL else AspectRatioFrameLayout.RESIZE_MODE_FIT

private fun subtitleTrack(s: Subtitle): MediaItem.SubtitleConfiguration {
    val path = s.url.substringBefore('?').lowercase()
    val mime = when {
        path.endsWith(".vtt") -> MimeTypes.TEXT_VTT
        path.endsWith(".ass") || path.endsWith(".ssa") -> MimeTypes.TEXT_SSA
        else -> MimeTypes.APPLICATION_SUBRIP
    }
    return MediaItem.SubtitleConfiguration.Builder(Uri.parse(s.url)).setMimeType(mime).setLanguage(s.lang).build()
}