package app.tandem.player.playback

import android.annotation.SuppressLint
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.MotionEvent
import android.view.ViewGroup
import android.webkit.JavascriptInterface
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import app.tandem.player.iptv.youtubeId
import kotlin.math.abs

/**
 * The web view with YouTube's player in it. Building the player is most of the wait for a stream, so one
 * is made ready ahead of time, with no video, and each new channel is handed to the player already there.
 */
@SuppressLint("SetJavaScriptEnabled", "ClickableViewAccessibility")
private class YouTubePage(context: Context) {
    // YouTube asks apps to name themselves this way.
    private val origin = "https://${context.packageName.lowercase()}"
    private val main = Handler(Looper.getMainLooper())
    var owner: YouTubeEngine? = null
    /** The player is built and takes a new video straight away. */
    var ready = false
        private set
    /** The player is being built. */
    var building = false
        private set
    var dead = false
        private set
    private var downX = 0f
    private var downY = 0f

    val web = WebView(context).apply {
        layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        setBackgroundColor(Color.BLACK)
        // The remote's keys stay with Tandem, for changing channels.
        isFocusable = false
        isFocusableInTouchMode = false
        descendantFocusability = ViewGroup.FOCUS_BLOCK_DESCENDANTS
        setOnTouchListener { _, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downX = event.x
                    downY = event.y
                    // Drags are the player's own, for scrolling its menus.
                    parent?.requestDisallowInterceptTouchEvent(true)
                }
                MotionEvent.ACTION_UP -> {
                    val far = TAP_DP * resources.displayMetrics.density
                    if (abs(downY - event.y) < far && abs(event.x - downX) < far) owner?.touched() else owner?.dragged()
                }
            }
            false
        }
        settings.javaScriptEnabled = true
        settings.domStorageEnabled = true
        settings.mediaPlaybackRequiresUserGesture = false
        addJavascriptInterface(Bridge(), "Tandem")
        webViewClient = object : WebViewClient() {
            // Links in the player open in the browser or YouTube, not over it.
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                if (!request.isForMainFrame) return false
                try {
                    context.startActivity(Intent(Intent.ACTION_VIEW, request.url).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                } catch (e: ActivityNotFoundException) {
                    // Nothing to open it with.
                }
                return true
            }

            // Android may take the web view's process back. Left unhandled, that closes the app.
            override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
                dead = true
                ready = false
                building = false
                owner?.failed("YouTube's player stopped. Leave the channel and open it again.")
                return true
            }
        }
    }

    private inner class Bridge {
        @JavascriptInterface
        fun ready() {
            main.post {
                if (!building) return@post
                building = false
                ready = true
                owner?.pageReady()
            }
        }

        @JavascriptInterface
        fun state(page: Int, state: Int) {
            main.post { owner?.state(page, state) }
        }

        @JavascriptInterface
        fun failed(page: Int, code: Int) {
            main.post {
                if (code == 0) building = false
                owner?.failed(page, code)
            }
        }
    }

    /** Builds the player, with a video to play or with none yet. */
    fun build(page: Int, id: String?, height: Int = 0) {
        ready = false
        building = true
        web.loadDataWithBaseURL(origin, html(page, id, height), "text/html", "utf-8", null)
    }

    fun clear() {
        ready = false
        building = false
        web.loadUrl("about:blank")
    }

    fun destroy() {
        owner = null
        (web.parent as? ViewGroup)?.removeView(web)
        web.destroy()
    }

    private fun html(page: Int, id: String?, height: Int) = """<!DOCTYPE html><html><head>
<meta name="viewport" content="width=device-width, initial-scale=1">
<meta name="referrer" content="strict-origin-when-cross-origin">
<style>html,body{margin:0;width:100%;height:100%;background:#000;overflow:hidden}#box{position:absolute;left:0;top:0;width:100%;height:100%;transform-origin:0 0}#player{width:100%;height:100%}</style>
</head><body><div id="box"><div id="player"></div></div><script>
var player;
var page = $page;
var paused = false;
// A livestream carries on from the live moment after a pause, not from where it stopped.
function changed(state) {
  if (state === 2) paused = true;
  if (state === 1 && paused) {
    paused = false;
    var video = player.getVideoData ? player.getVideoData() : null;
    if (!video || video.isLive !== false) player.seekTo(player.getDuration(), true);
  }
  Tandem.state(page, state);
}
// The height, in screen pixels, that the player is laid out at before being scaled to fit. Never under
// the 200 that YouTube asks for.
var tall = $height;
function fit() {
  var box = document.getElementById('box'), by = 1;
  if (tall && innerHeight) by = Math.max(tall / (innerHeight * devicePixelRatio), 200 / innerHeight);
  box.style.width = (100 * by) + '%';
  box.style.height = (100 * by) + '%';
  box.style.transform = 'scale(' + (1 / by) + ')';
}
function size(height) { tall = height; fit(); }
addEventListener('resize', fit);
fit();
function load(next, id) {
  page = next;
  paused = false;
  player.loadVideoById(id);
}
function onYouTubeIframeAPIReady() {
  player = new YT.Player('player', {
    width: '100%', height: '100%',${if (id != null) " videoId: '$id'," else ""}
    playerVars: {autoplay: 1, playsinline: 1, rel: 0, origin: '$origin'},
    events: {
      onReady: function (e) { Tandem.ready();${if (id != null) " e.target.playVideo();" else ""} },
      onStateChange: function (e) { changed(e.data); },
      onError: function (e) { Tandem.failed(page, e.data); }
    }
  });
}
</script><script src="https://www.youtube.com/iframe_api" onerror="Tandem.failed(page, 0)"></script></body></html>"""

    private companion object {
        const val TAP_DP = 20
    }
}

/**
 * YouTube's own embedded player in a web view, ads and controls included. It must stay visible and
 * uncovered while it plays, so there is no miniplayer, background sound or picture details.
 */
class YouTubeEngine(context: Context) : Engine() {
    private val main = Handler(Looper.getMainLooper())
    /** Tells apart the video now asked for from one already left. */
    private var token = 0
    /** The newest video that the player has said anything about. */
    private var heard = 0
    /** A video waiting for the player to be built. */
    private var waiting: String? = null
    private var wanted: String? = null
    /** How tall the player is laid out, to sway the quality YouTube picks. Zero for its own size. */
    private var height = 0
    /** The player was tapped, or dragged across. The touch still reaches it. */
    var onTouched: (() -> Unit)? = null
    var onDragged: (() -> Unit)? = null

    // A device can be without a web view, or be busy updating it.
    private val page: YouTubePage? = (spare?.takeUnless { it.dead } ?: create(context))?.also {
        spare = null
        it.owner = this
    }

    // A player built ahead that doesn't answer is built again, with the video in it.
    private val retry = Runnable {
        val id = wanted
        if (id != null && heard != token) {
            waiting = null
            page?.build(token, id, height)
        }
    }

    internal fun touched() {
        onTouched?.invoke()
    }

    internal fun dragged() {
        onDragged?.invoke()
    }

    internal fun pageReady() {
        val id = waiting ?: return
        waiting = null
        page?.web?.evaluateJavascript("size($height); load($token, '$id')", null)
    }

    internal fun state(number: Int, state: Int) {
        if (number != token) return
        heard = number
        when (state) {
            ENDED -> { playing = false; buffering = false; ended = true; onFailed?.invoke("This stream has ended.") }
            PLAYING -> { playing = true; buffering = false; onReady?.invoke() }
            BUFFERING -> buffering = true
            else -> { playing = false; buffering = false }
        }
    }

    internal fun failed(number: Int, code: Int) {
        if (number != token) return
        heard = number
        failed(
            when (code) {
                0 -> "Couldn't reach YouTube. Check your connection."
                100 -> "This video is private or has been removed."
                101, 150 -> "Its owner doesn't allow it to play outside YouTube."
                else -> "YouTube couldn't play this (error $code)."
            },
        )
    }

    internal fun failed(reason: String) {
        main.removeCallbacks(retry)
        buffering = false
        onFailed?.invoke(reason)
    }

    override val position: Long get() = 0
    override val duration: Long get() = 0

    /** Lays the player out at another size. The video is loaded again, so that the change shows at once. */
    fun resize(to: Int) {
        if (to == height) return
        height = to
        wanted?.let(::start)
    }

    override fun load(source: Source, startMs: Long) = start(youtubeId(source.url))

    private fun start(id: String?) {
        token = ++number
        main.removeCallbacks(retry)
        waiting = null
        val page = page?.takeUnless { it.dead }
        wanted = id
        if (id == null || page == null) {
            buffering = false
            onFailed?.invoke(if (page == null) "This device has no web view, which YouTube needs." else "That isn't a YouTube video link.")
            return
        }
        ended = false
        buffering = true
        aspect = 16f / 9f
        if (page.ready) page.web.evaluateJavascript("size($height); load($token, '$id')", null)
        else if (page.building) waiting = id
        else return page.build(token, id, height)
        main.postDelayed(retry, ANSWER_MS)
    }

    private fun run(script: String) {
        page?.takeUnless { it.dead }?.web?.evaluateJavascript("if (window.player && player.playVideo) player.$script", null)
    }

    override fun play() = run("playVideo()")
    override fun pause() = run("pauseVideo()")
    override fun seekTo(ms: Long) {}
    override fun selectAudio(id: String) {}
    override fun selectSubtitle(id: String?) {}

    // Thrown away, so that nothing can go on sounding once the player is left.
    override fun release() {
        token = ++number
        main.removeCallbacks(retry)
        page?.destroy()
    }

    override suspend fun stop() {
        token = ++number
        main.removeCallbacks(retry)
        waiting = null
        wanted = null
        playing = false
        page?.takeUnless { it.dead }?.clear()
    }

    @Composable
    override fun Picture(modifier: Modifier) {
        val view = page?.web ?: return
        AndroidView({ view.also { (it.parent as? ViewGroup)?.removeView(it) } }, modifier)
    }

    companion object {
        private const val ENDED = 0
        private const val PLAYING = 1
        private const val BUFFERING = 3
        private const val ANSWER_MS = 8_000L
        private var number = 0
        private var spare: YouTubePage? = null

        private fun create(context: Context) = runCatching { YouTubePage(context.applicationContext) }.getOrNull()

        /** Builds a player before one is asked for, so that the first stream starts sooner. */
        fun warm(context: Context) {
            if (spare?.takeUnless { it.dead || !it.ready && !it.building } != null) return
            spare?.destroy()
            spare = create(context)?.also { it.build(0, null) }
        }
    }
}
