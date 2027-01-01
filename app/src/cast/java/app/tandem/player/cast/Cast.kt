package app.tandem.player.cast

import android.content.Context
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.mediarouter.media.MediaRouteSelector
import androidx.mediarouter.media.MediaRouter
import com.google.android.gms.cast.CastMediaControlIntent
import com.google.android.gms.cast.MediaInfo
import com.google.android.gms.cast.MediaLoadRequestData
import com.google.android.gms.cast.MediaMetadata
import com.google.android.gms.cast.MediaSeekOptions
import com.google.android.gms.cast.MediaStatus
import com.google.android.gms.cast.framework.CastContext
import com.google.android.gms.cast.framework.CastSession
import com.google.android.gms.cast.framework.SessionManagerListener
import com.google.android.gms.cast.framework.media.RemoteMediaClient
import com.google.android.gms.common.images.WebImage

/** Casting to a TV with Google Cast. All of it is used from the main thread. */
object Cast {
    const val supported = true

    /** The TV being cast to, or null while there is none. */
    var device by mutableStateOf<String?>(null)
        private set
    var devices by mutableStateOf<List<CastTarget>>(emptyList())
        private set
    var paused by mutableStateOf(false)
        private set
    var ended by mutableStateOf(false)
        private set
    var position by mutableLongStateOf(0L)
        private set
    var duration by mutableLongStateOf(0L)
        private set
    var failed by mutableStateOf<String?>(null)
        private set

    private var cast: CastContext? = null
    private var client: RemoteMediaClient? = null
    /** The address the TV was last given, so that it isn't started again for nothing. */
    private var sent: String? = null

    private val selector by lazy {
        MediaRouteSelector.Builder()
            .addControlCategory(CastMediaControlIntent.categoryForCast(CastMediaControlIntent.DEFAULT_MEDIA_RECEIVER_APPLICATION_ID))
            .build()
    }

    private val status = object : RemoteMediaClient.Callback() {
        override fun onStatusUpdated() {
            val on = client ?: return
            paused = on.isPaused
            if (on.playerState != MediaStatus.PLAYER_STATE_IDLE) {
                ended = false
                return
            }
            if (on.idleReason == MediaStatus.IDLE_REASON_FINISHED) ended = true
            if (on.idleReason == MediaStatus.IDLE_REASON_ERROR) failed = "The TV couldn't play this."
        }
    }
    private val progress = RemoteMediaClient.ProgressListener { at, of ->
        position = at
        duration = of
    }

    private fun joined(session: CastSession) {
        client = session.remoteMediaClient?.also {
            it.registerCallback(status)
            it.addProgressListener(progress, 1000)
        }
        sent = null
        device = session.castDevice?.friendlyName ?: "your TV"
    }

    private fun left() {
        client?.unregisterCallback(status)
        client?.removeProgressListener(progress)
        client = null
        sent = null
        device = null
        paused = false
        ended = false
        failed = null
    }

    private val sessions = object : SessionManagerListener<CastSession> {
        override fun onSessionStarted(session: CastSession, sessionId: String) = joined(session)
        override fun onSessionResumed(session: CastSession, wasSuspended: Boolean) = joined(session)
        override fun onSessionEnded(session: CastSession, error: Int) = left()
        override fun onSessionStartFailed(session: CastSession, error: Int) = left()
        override fun onSessionResumeFailed(session: CastSession, error: Int) = left()
        override fun onSessionStarting(session: CastSession) {}
        override fun onSessionEnding(session: CastSession) {}
        override fun onSessionResuming(session: CastSession, sessionId: String) {}
        override fun onSessionSuspended(session: CastSession, reason: Int) {}
    }

    // Null on a device without Google's services, which has nothing to cast with.
    private fun ready(context: Context): CastContext? = cast ?: runCatching {
        @Suppress("DEPRECATION")
        CastContext.getSharedInstance(context.applicationContext).also {
            it.sessionManager.addSessionManagerListener(sessions, CastSession::class.java)
        }
    }.getOrNull()?.also { cast = it }

    /** Looks for TVs until the returned function is called. */
    fun scan(context: Context): () -> Unit {
        if (ready(context) == null) return {}
        val router = MediaRouter.getInstance(context.applicationContext)
        fun list() {
            devices = router.routes.filter { !it.isDefault && it.matchesSelector(selector) }.map { CastTarget(it.id, it.name) }
        }
        val found = object : MediaRouter.Callback() {
            override fun onRouteAdded(router: MediaRouter, route: MediaRouter.RouteInfo) = list()
            override fun onRouteRemoved(router: MediaRouter, route: MediaRouter.RouteInfo) = list()
            override fun onRouteChanged(router: MediaRouter, route: MediaRouter.RouteInfo) = list()
        }
        router.addCallback(selector, found, MediaRouter.CALLBACK_FLAG_PERFORM_ACTIVE_SCAN)
        list()
        return { router.removeCallback(found) }
    }

    /** Picking a TV starts a session with it. */
    fun connect(context: Context, id: String) {
        MediaRouter.getInstance(context.applicationContext).routes.firstOrNull { it.id == id }?.select()
    }

    fun play(media: CastMedia) {
        val on = client ?: return
        if (media.url == sent) return
        sent = media.url
        failed = null
        ended = false
        position = media.startMs
        duration = 0
        val about = MediaMetadata(MediaMetadata.MEDIA_TYPE_MOVIE).apply {
            putString(MediaMetadata.KEY_TITLE, media.title)
            putString(MediaMetadata.KEY_SUBTITLE, media.subtitle)
            media.poster?.let { addImage(WebImage(Uri.parse(it))) }
        }
        val info = MediaInfo.Builder(media.url)
            .setContentUrl(media.url)
            .setStreamType(if (media.live) MediaInfo.STREAM_TYPE_LIVE else MediaInfo.STREAM_TYPE_BUFFERED)
            .setContentType(media.type)
            .setMetadata(about)
            .build()
        val request = MediaLoadRequestData.Builder().setMediaInfo(info).setAutoplay(true).setCurrentTime(media.startMs).build()
        on.load(request).setResultCallback { if (!it.status.isSuccess && sent == media.url) failed = "The TV couldn't play this." }
    }

    fun toggle() {
        client?.togglePlayback()
    }

    fun seek(ms: Long) {
        client?.seek(MediaSeekOptions.Builder().setPosition(ms.coerceAtLeast(0)).build())
    }

    fun stop() {
        cast?.sessionManager?.endCurrentSession(true)
    }
}
