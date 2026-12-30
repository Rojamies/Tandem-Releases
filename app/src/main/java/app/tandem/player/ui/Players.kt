@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package app.tandem.player.ui

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.net.Uri
import android.view.KeyEvent
import android.view.View
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.AspectRatio
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.ui.PlayerView
import app.tandem.player.graph
import app.tandem.player.iptv.Channel
import app.tandem.player.iptv.channel
import app.tandem.player.playback.Playback
import app.tandem.player.playback.explain
import app.tandem.player.playback.resizeMode
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest

@Composable
private fun rememberPlayback(live: Boolean): Playback {
    val context = LocalContext.current
    val playback = remember { Playback(context.applicationContext, live) }
    DisposableEffect(Unit) { onDispose { playback.player.release() } }
    return playback
}

/** Full screen, and landscape on phones, for as long as a player is open. */
@Composable
internal fun Immersive(full: Boolean) {
    val view = LocalView.current
    val tv = LocalUiMode.current.isTv
    // The screen also stays awake while the player is small.
    DisposableEffect(Unit) {
        view.keepScreenOn = true
        onDispose { view.keepScreenOn = false }
    }
    DisposableEffect(full) {
        if (!full) return@DisposableEffect onDispose {}
        val activity = view.context as Activity
        val bars = WindowCompat.getInsetsController(activity.window, view)
        bars.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        bars.hide(WindowInsetsCompat.Type.systemBars())
        if (!tv) activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        onDispose {
            bars.show(WindowInsetsCompat.Type.systemBars())
            if (!tv) activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        }
    }
}

internal fun openElsewhere(context: Context, url: String) {
    val intent = Intent(Intent.ACTION_VIEW).setDataAndType(Uri.parse(url), "video/*")
    try {
        context.startActivity(Intent.createChooser(intent, "Play with"))
    } catch (e: ActivityNotFoundException) {
        Toast.makeText(context, "No other video player is installed.", Toast.LENGTH_LONG).show()
    }
}

@Composable
internal fun TouchButton(icon: ImageVector, label: String, onClick: () -> Unit) =
    Box(Modifier.size(48.dp).clickable(onClick = onClick), Alignment.Center) { Icon(icon, label, tint = Color.White) }

@Composable
fun LivePlayer(nav: Nav, channels: List<Channel>, start: Int, docked: Boolean) {
    Immersive(!docked)
    val bare = docked || nav.inPip
    val state by graph.store.state.collectAsState()
    // Whether the channel should be playing, buffering or not.
    var playing by remember { mutableStateOf(true) }
    val context = LocalContext.current
    val isTv = LocalUiMode.current.isTv
    val playback = rememberPlayback(live = true)
    val player = playback.player
    var index by remember { mutableIntStateOf(start.coerceIn(channels.indices)) }
    // The list opened with may be old by now; event channels change their names through the day.
    val lives by graph.iptv.state.collectAsState()
    val channel = lives.channel(channels[index].id) ?: channels[index]
    var attempt by remember { mutableIntStateOf(0) }
    var overlayAt by remember { mutableLongStateOf(System.nanoTime()) }
    var buffering by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf<String?>(null) }
    var visible by remember { mutableStateOf(true) }
    val focus = remember { FocusRequester() }

    // Ways to try a channel, in order; each failure moves to the next.
    fun ways(c: Channel) =
        listOfNotNull(c.url to null, c.altUrl?.let { it to MimeTypes.APPLICATION_M3U8 }, (c.url to MimeTypes.APPLICATION_M3U8).takeIf { c.altUrl == null }, c.url to null)
    // Counts fresh starts after a channel that had been playing well dropped.
    var rejoin by remember { mutableIntStateOf(0) }

    fun zap(step: Int) {
        playing = true
        index = (index + step).mod(channels.size)
        attempt = 0
        rejoin = 0
        error = null
        overlayAt = System.nanoTime()
    }

    fun load() {
        val now = channels[index]
        val ways = ways(now)
        val (url, mime) = ways[attempt.coerceAtMost(ways.lastIndex)]
        playback.source.setDefaultRequestProperties(now.headers)
        player.setMediaItem(MediaItem.Builder().setUri(url).setMimeType(mime).build())
        player.prepare()
        player.playWhenReady = true
    }

    // Watches the values itself, so a dropped channel also reconnects while the app is in the background,
    // where nothing is redrawn.
    LaunchedEffect(Unit) {
        snapshotFlow { Triple(index, attempt, rejoin) }.collectLatest { (_, tried, again) ->
            // Stop at once, since many providers allow one connection; then wait out quick channel changes.
            player.stop()
            buffering = true
            delay(if (tried == 0 && again == 0) 250 else 1000)
            load()
        }
    }
    // Channels only passed on the way to another don't count as watched.
    LaunchedEffect(channel.id) {
        delay(10_000)
        if (error == null) graph.store.watched(channel.id)
    }
    LaunchedEffect(overlayAt) {
        visible = true
        delay(5000)
        visible = false
    }
    DisposableEffect(Unit) {
        val listener = object : Player.Listener {
            /** When the stream last started playing, or zero. */
            private var readyAt = 0L

            override fun onPlaybackStateChanged(state: Int) {
                buffering = state == Player.STATE_BUFFERING
                // Stopped, or about to load something else. An error is reported before this.
                if (state == Player.STATE_IDLE) readyAt = 0
                if (state == Player.STATE_READY) {
                    error = null
                    if (readyAt == 0L) readyAt = System.nanoTime()
                }
                // Live never truly ends, so this is a dropped connection.
                if (state == Player.STATE_ENDED) retry(null)
            }

            override fun onPlayerError(e: PlaybackException) {
                if (e.errorCode == PlaybackException.ERROR_CODE_BEHIND_LIVE_WINDOW) {
                    player.seekToDefaultPosition()
                    player.prepare()
                } else retry(e)
            }

            private fun retry(e: PlaybackException?) {
                val steady = readyAt != 0L && System.nanoTime() - readyAt > 30_000_000_000
                readyAt = 0
                // A connection that had held is worth making again the same way.
                if (steady) rejoin++
                else if (attempt < ways(channels[index]).lastIndex) attempt++
                else {
                    error = e?.let(::explain) ?: "The channel stopped."
                    buffering = false
                }
            }
        }
        player.addListener(listener)
        onDispose { player.removeListener(listener) }
    }
    var stopped by remember { mutableStateOf(false) }
    LifecycleStartEffect(Unit) {
        if (stopped && playing) { stopped = false; load() }
        onStopOrDispose {
            if (isTv || !graph.store.state.value.backgroundPlay) { stopped = true; player.stop() }
        }
    }
    // Live has no pause worth keeping: stop, and join again where the channel is now.
    ReportPlaying(channel.name, { "Live TV" }, { playing }, { playing = true; stopped = false; load() }, { playing = false; stopped = true; player.stop() })
    // Audio focus and unplugged headphones pause the player by themselves.
    DisposableEffect(Unit) {
        val listener = object : Player.Listener {
            override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) { playing = playWhenReady }
        }
        player.addListener(listener)
        onDispose { player.removeListener(listener) }
    }
    LaunchedEffect(Unit) { focus.requestFocus() }
    val canDock = !isTv && state.miniPlayer && error == null
    BackHandler(!docked) { nav.exitPlayer(canDock) }
    if (!docked) nav.CaptureKeys { k ->
        if (error != null) return@CaptureKeys false
        val down = k.action == KeyEvent.ACTION_DOWN
        when (k.keyCode) {
            KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_CHANNEL_UP, KeyEvent.KEYCODE_PAGE_UP -> { if (down) zap(1); true }
            KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_CHANNEL_DOWN, KeyEvent.KEYCODE_PAGE_DOWN -> { if (down) zap(-1); true }
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_INFO -> { if (down) { if (visible) visible = false else overlayAt = System.nanoTime() }; true }
            else -> false
        }
    }

    Box(
        Modifier.fillMaxSize().background(Color.Black)
            .focusRequester(focus).focusable()
            .clickable(remember { MutableInteractionSource() }, null, enabled = !isTv && !bare) { if (visible) visible = false else overlayAt = System.nanoTime() },
    ) {
        val stretched = state.stretch && !bare
        AndroidView(
            factory = { PlayerView(it).apply { useController = false; this.player = player; isFocusable = false } },
            modifier = Modifier.fillMaxSize(),
            update = { it.resizeMode = resizeMode(stretched) },
            onRelease = { it.player = null },
        )
        if (buffering && error == null) CircularProgressIndicator(Modifier.align(Alignment.Center), Live)
        if (!bare && visible && error == null) {
            if (!isTv) Row(Modifier.fillMaxWidth().safeDrawingPadding().padding(12.dp), Arrangement.SpaceBetween) {
                TouchButton(Icons.AutoMirrored.Filled.ArrowBack, "Back") { nav.exitPlayer(canDock) }
                Row {
                    TouchButton(Icons.Filled.AspectRatio, if (state.stretch) "Show the video's own shape" else "Stretch to fill the screen") {
                        graph.store.update { it.copy(stretch = !it.stretch) }
                        overlayAt = System.nanoTime()
                    }
                    TouchButton(Icons.Filled.KeyboardArrowDown, "Previous channel") { zap(-1) }
                    TouchButton(Icons.Filled.KeyboardArrowUp, "Next channel") { zap(1) }
                }
            }
            LiveInfo(channel, index, channels.size, Modifier.align(Alignment.BottomCenter))
        }
        if (error != null && bare) Text("Channel stopped", Modifier.align(Alignment.Center), color = Color.White, style = MaterialTheme.typography.bodySmall)
        error?.takeIf { !bare }?.let { message ->
            Column(
                Modifier.align(Alignment.Center).background(Color.Black.copy(alpha = 0.85f), RoundedCornerShape(14.dp)).padding(24.dp),
                Arrangement.spacedBy(14.dp), Alignment.CenterHorizontally,
            ) {
                Text(channel.name, fontWeight = FontWeight.SemiBold, color = Color.White)
                Text(message, color = Muted, textAlign = TextAlign.Center)
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    ActionButton("Try again", { error = null; attempt = 0; load(); focus.requestFocus() }, initial = true)
                    ActionButton("Next channel", { zap(1); focus.requestFocus() })
                    ActionButton("Open in another app", { openElsewhere(context, channel.url) })
                }
            }
        }
    }
}

@Composable
private fun LiveInfo(c: Channel, index: Int, total: Int, modifier: Modifier) {
    val guide = rememberGuide(c)
    val now = System.currentTimeMillis()
    val time = android.text.format.DateFormat.getTimeFormat(LocalContext.current)
    val on = guide.firstOrNull { it.isOn(now) }
    val next = guide.firstOrNull { it.start > now }
    Row(
        modifier.fillMaxWidth().background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.9f)))).padding(32.dp, 48.dp, 32.dp, 24.dp),
        Arrangement.spacedBy(20.dp), Alignment.CenterVertically,
    ) {
        ChannelLogo(c, Modifier.size(84.dp, 56.dp))
        Column(Modifier.weight(1f), Arrangement.spacedBy(5.dp)) {
            Text(c.name, color = Color.White, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (on != null) {
                Text(on.title, color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Bar((now - on.start).toFloat() / (on.stop - on.start), Live, Modifier.fillMaxWidth())
            }
            next?.let { Text("${time.format(java.util.Date(it.start))}  ${it.title}", color = Muted, maxLines = 1, overflow = TextOverflow.Ellipsis) }
        }
        Text("${index + 1} of $total", color = Muted, style = MaterialTheme.typography.bodySmall)
    }
}
