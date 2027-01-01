package app.tandem.player

import android.annotation.SuppressLint
import android.app.PendingIntent
import android.app.PictureInPictureParams
import android.app.RemoteAction
import android.content.BroadcastReceiver
import android.content.Intent
import android.content.IntentFilter
import android.graphics.drawable.Icon
import android.os.Build
import android.util.Rational
import androidx.annotation.RequiresApi
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import app.tandem.player.playback.NowPlaying
import app.tandem.player.playback.PlaybackService
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import android.app.UiModeManager
import android.content.Context
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.Color
import android.os.Bundle
import android.os.SystemClock
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import app.tandem.player.ui.Nav
import app.tandem.player.ui.Screen
import app.tandem.player.ui.TandemUi

private const val PIP_TOGGLE = "app.tandem.player.PIP_TOGGLE"

class MainActivity : ComponentActivity() {
    private val nav = Nav()
    private var isTv = false

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge(SystemBarStyle.dark(Color.TRANSPARENT), SystemBarStyle.dark(Color.TRANSPARENT))
        super.onCreate(savedInstanceState)
        val mode = getSystemService(Context.UI_MODE_SERVICE) as UiModeManager
        isTv = mode.currentModeType == Configuration.UI_MODE_TYPE_TELEVISION ||
            packageManager.hasSystemFeature(PackageManager.FEATURE_LEANBACK)
        graph.updater.appOpened(fresh = savedInstanceState == null)
        // Opened after being closed, though Android may have kept the app in memory with its old lists.
        if (savedInstanceState == null && graph.store.state.value.refreshOnOpen) graph.iptv.refreshStale(0, force = true)
        // Only while the app is on screen. Coming back to it checks straight away. It waits while a player
        // fills the screen, so that a big download never competes with what's being watched.
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                while (true) {
                    val s = graph.store.state.value
                    val top = nav.stack.lastOrNull()
                    val waiting = s.holdRefresh && (top is Screen.Vod || top is Screen.LivePlayer)
                    if (s.refreshMinutes > 0 && !waiting) graph.iptv.refreshStale(s.refreshMinutes * 60_000L)
                    graph.youtube.check()
                    delay(15_000)
                }
            }
        }
        nav.justOpened = savedInstanceState == null
        setContent { TandemUi(nav, isTv) }
        if (!isTv && Build.VERSION.SDK_INT >= 26 && packageManager.hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE)) setUpPictureInPicture()
    }

    private var pipReady = false

    @RequiresApi(26)
    private fun setUpPictureInPicture() {
        pipReady = true
        addOnPictureInPictureModeChangedListener {
            nav.inPip = it.isInPictureInPictureMode
            if (!it.isInPictureInPictureMode) {
                // Leaving the window while the app is off screen means it was closed, not opened up.
                if (lifecycle.currentState == Lifecycle.State.CREATED) windowClosed() else leftPipAt = SystemClock.elapsedRealtime()
            }
        }
        ContextCompat.registerReceiver(this, pipButton, IntentFilter(PIP_TOGGLE), ContextCompat.RECEIVER_NOT_EXPORTED)
        lifecycleScope.launch {
            combine(NowPlaying.info, graph.store.state) { info, s -> info?.playing to (info != null && s.miniPlayer) }
                .distinctUntilChanged().collect { runCatching { setPictureInPictureParams(pipParams()) } }
        }
    }

    private val pipButton = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) = NowPlaying.toggle()
    }

    /** When the picture-in-picture window was last left, in case Android says so before stopping the app. */
    private var leftPipAt = 0L

    /** Closing the window ends playback, even with background play on. */
    private fun windowClosed() {
        leftPipAt = 0
        NowPlaying.pause()
        stopService(Intent(this, PlaybackService::class.java))
    }

    private fun wantsPip() = NowPlaying.info.value?.playing == true && graph.store.state.value.miniPlayer

    @RequiresApi(26)
    private fun pipParams(): PictureInPictureParams {
        val playing = NowPlaying.info.value?.playing == true
        val name = if (playing) "Pause" else "Play"
        val icon = Icon.createWithResource(this, if (playing) android.R.drawable.ic_media_pause else android.R.drawable.ic_media_play)
        val press = PendingIntent.getBroadcast(this, 0, Intent(PIP_TOGGLE).setPackage(packageName), PendingIntent.FLAG_IMMUTABLE)
        return PictureInPictureParams.Builder().setAspectRatio(Rational(16, 9)).setActions(listOf(RemoteAction(icon, name, name, press)))
            .apply { if (Build.VERSION.SDK_INT >= 31) setAutoEnterEnabled(wantsPip()) }.build()
    }

    // Android 12 and later enter by themselves.
    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        if (pipReady && Build.VERSION.SDK_INT in 26..30 && wantsPip()) runCatching { enterPictureInPictureMode(pipParams()) }
    }

    override fun onDestroy() {
        if (pipReady) unregisterReceiver(pipButton)
        super.onDestroy()
    }

    override fun onStart() {
        super.onStart()
        graph.sync.start(isTv)
        graph.updater.checkQuietly()
    }

    override fun onStop() {
        super.onStop()
        graph.sync.stop()
        if (leftPipAt != 0L && SystemClock.elapsedRealtime() - leftPipAt < 1000) windowClosed()
    }

    /** Whether Back is down while a channel plays in the preview, and whether holding it has done its work. */
    private var backDown = false
    private var backHeld = false

    /** While a TV plays a channel behind the guide, holding Back returns to it. A short press is Back as usual. */
    private fun holdBack(event: KeyEvent): Boolean {
        val first = event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0
        if (first) {
            backHeld = false
            backDown = isTv && nav.mini is Screen.LivePlayer
            return backDown
        }
        if (!backDown) return false
        // Some remotes send no repeats, so the time it was down counts too.
        if (!backHeld && event.eventTime - event.downTime >= 500 && nav.mini != null) {
            backHeld = true
            nav.expand()
        }
        if (event.action == KeyEvent.ACTION_UP) {
            backDown = false
            if (!backHeld && !event.isCanceled) onBackPressedDispatcher.onBackPressed()
        }
        return true
    }

    @SuppressLint("RestrictedApi")
    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (event.action == KeyEvent.ACTION_DOWN) nav.screenFocus?.claim()
        if (event.keyCode == KeyEvent.KEYCODE_BACK && holdBack(event)) return true
        return nav.keys?.invoke(event) == true || super.dispatchKeyEvent(event)
    }
}
