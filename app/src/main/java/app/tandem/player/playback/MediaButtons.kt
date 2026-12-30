package app.tandem.player.playback

import android.content.Context
import android.content.Intent
import android.media.MediaMetadata
import android.media.session.MediaSession
import android.media.session.PlaybackState

/**
 * How headsets, earbuds, watches and cars reach the player. Android sends their buttons to whichever
 * app has a media session, so there is one whenever something is playing, in the background or not.
 */
object MediaButtons {
    private var current: MediaSession? = null

    fun session(context: Context): MediaSession = current ?: context.applicationContext.let { app ->
        MediaSession(app, "Tandem").apply {
            // Android turns a headset's single button into whichever of these applies.
            setCallback(object : MediaSession.Callback() {
                override fun onPlay() = NowPlaying.play()
                override fun onPause() = NowPlaying.pause()
                override fun onStop() {
                    NowPlaying.pause()
                    app.stopService(Intent(app, PlaybackService::class.java))
                }
            })
        }.also { current = it }
    }

    fun show(context: Context, info: NowPlaying.Info) {
        val session = session(context)
        session.setMetadata(
            MediaMetadata.Builder().putString(MediaMetadata.METADATA_KEY_TITLE, info.title).putString(MediaMetadata.METADATA_KEY_ARTIST, info.subtitle).build(),
        )
        session.setPlaybackState(
            PlaybackState.Builder()
                .setActions(PlaybackState.ACTION_PLAY or PlaybackState.ACTION_PAUSE or PlaybackState.ACTION_PLAY_PAUSE or PlaybackState.ACTION_STOP)
                .setState(if (info.playing) PlaybackState.STATE_PLAYING else PlaybackState.STATE_PAUSED, PlaybackState.PLAYBACK_POSITION_UNKNOWN, 1f)
                .build(),
        )
    }

    /** Whether the buttons are Tandem's to answer. */
    fun listen(on: Boolean) {
        current?.isActive = on
    }
}
