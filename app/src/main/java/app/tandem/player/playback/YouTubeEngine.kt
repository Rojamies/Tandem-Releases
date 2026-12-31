package app.tandem.player.playback

import android.annotation.SuppressLint
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.os.Handler
import android.os.Looper
import android.view.MotionEvent
import android.view.ViewGroup
import android.webkit.JavascriptInterface
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import app.tandem.player.iptv.youtubeId
import kotlin.math.abs

/**
 * YouTube's own embedded player in a web view, ads and controls included. It must stay visible and
 * uncovered while it plays, so there is no miniplayer, background sound or picture details.
 */
@SuppressLint("SetJavaScriptEnabled", "ClickableViewAccessibility")
class YouTubeEngine(private val context: Context) : Engine() {
    // YouTube asks apps to name themselves this way.
    private val origin = "https://${context.packageName.lowercase()}"
    private val main = Handler(Looper.getMainLooper())
    /** Tells apart the page now loaded from one already left. */
    private var token = 0
    /** The player was tapped, or swiped up. The touch still reaches it. */
    var onTouched: (() -> Unit)? = null
    var onSwipedUp: (() -> Unit)? = null
    private var downX = 0f
    private var downY = 0f

    // A device can be without a web view, or be busy updating it.
    private val web: WebView? = runCatching {
        WebView(context).apply {
            layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
            setBackgroundColor(Color.BLACK)
            // The remote's keys stay with Tandem, for changing channels.
            isFocusable = false
            isFocusableInTouchMode = false
            descendantFocusability = ViewGroup.FOCUS_BLOCK_DESCENDANTS
            setOnTouchListener { _, event ->
                when (event.actionMasked) {
                    MotionEvent.ACTION_DOWN -> { downX = event.x; downY = event.y }
                    MotionEvent.ACTION_UP -> {
                        val up = downY - event.y
                        val across = abs(event.x - downX)
                        val density = resources.displayMetrics.density
                        if (up > SWIPE_DP * density && up > across) onSwipedUp?.invoke()
                        else if (abs(up) < TAP_DP * density && across < TAP_DP * density) onTouched?.invoke()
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
            }
        }
    }.getOrNull()

    private inner class Bridge {
        @JavascriptInterface
        fun state(page: Int, state: Int) {
            main.post {
                if (page != token) return@post
                when (state) {
                    ENDED -> { playing = false; buffering = false; ended = true; onFailed?.invoke("This stream has ended.") }
                    PLAYING -> { playing = true; buffering = false; onReady?.invoke() }
                    BUFFERING -> buffering = true
                    else -> { playing = false; buffering = false }
                }
            }
        }

        @JavascriptInterface
        fun failed(page: Int, code: Int) {
            main.post {
                if (page != token) return@post
                buffering = false
                onFailed?.invoke(
                    when (code) {
                        0 -> "Couldn't reach YouTube. Check your connection."
                        100 -> "This video is private or has been removed."
                        101, 150 -> "Its owner doesn't allow it to play outside YouTube."
                        else -> "YouTube couldn't play this (error $code)."
                    },
                )
            }
        }
    }

    override val position: Long get() = 0
    override val duration: Long get() = 0

    override fun load(source: Source, startMs: Long) {
        val page = ++token
        val id = youtubeId(source.url)
        val view = web
        if (id == null || view == null) {
            buffering = false
            onFailed?.invoke(if (view == null) "This device has no web view, which YouTube needs." else "That isn't a YouTube video link.")
            return
        }
        ended = false
        buffering = true
        aspect = 16f / 9f
        view.loadDataWithBaseURL(origin, html(page, id), "text/html", "utf-8", null)
    }

    private fun html(page: Int, id: String) = """<!DOCTYPE html><html><head>
<meta name="viewport" content="width=device-width, initial-scale=1">
<meta name="referrer" content="strict-origin-when-cross-origin">
<style>html,body{margin:0;width:100%;height:100%;background:#000;overflow:hidden}#player{width:100%;height:100%}</style>
</head><body><div id="player"></div><script>
var player;
var paused = false;
// A livestream carries on from the live moment after a pause, not from where it stopped.
function changed(state) {
  if (state === 2) paused = true;
  if (state === 1 && paused) {
    paused = false;
    var video = player.getVideoData ? player.getVideoData() : null;
    if (!video || video.isLive !== false) player.seekTo(player.getDuration(), true);
  }
  Tandem.state($page, state);
}
function onYouTubeIframeAPIReady() {
  player = new YT.Player('player', {
    width: '100%', height: '100%', videoId: '$id',
    playerVars: {autoplay: 1, playsinline: 1, rel: 0, origin: '$origin'},
    events: {
      onReady: function (e) { e.target.playVideo(); },
      onStateChange: function (e) { changed(e.data); },
      onError: function (e) { Tandem.failed($page, e.data); }
    }
  });
}
</script><script src="https://www.youtube.com/iframe_api" onerror="Tandem.failed($page, 0)"></script></body></html>"""

    private fun run(script: String) {
        web?.evaluateJavascript("if (window.player && player.playVideo) player.$script", null)
    }

    override fun play() = run("playVideo()")
    override fun pause() = run("pauseVideo()")
    override fun seekTo(ms: Long) {}
    override fun selectAudio(id: String) {}
    override fun selectSubtitle(id: String?) {}

    override fun release() {
        token++
        web?.let {
            (it.parent as? ViewGroup)?.removeView(it)
            it.destroy()
        }
    }

    override suspend fun stop() {
        token++
        playing = false
        web?.loadUrl("about:blank")
    }

    @Composable
    override fun Picture(modifier: Modifier) {
        val view = web ?: return
        AndroidView({ view.also { (it.parent as? ViewGroup)?.removeView(it) } }, modifier)
    }

    private companion object {
        const val SWIPE_DP = 60
        const val TAP_DP = 20
        const val ENDED = 0
        const val PLAYING = 1
        const val BUFFERING = 3
    }
}
