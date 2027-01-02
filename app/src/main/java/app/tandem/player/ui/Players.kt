package app.tandem.player.ui

import androidx.compose.material.icons.filled.Tune
import app.tandem.player.cast.CastPanel
import app.tandem.player.cast.CastMedia
import app.tandem.player.cast.CastButton
import app.tandem.player.cast.Cast
import androidx.compose.material.icons.filled.Check
import app.tandem.player.data.YouTubeQuality
import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.net.Uri
import android.view.KeyEvent
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.History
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
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.media3.common.MimeTypes
import app.tandem.player.iptv.cardName
import app.tandem.player.data.ClockPlace
import app.tandem.player.data.RemoteButton
import app.tandem.player.graph
import app.tandem.player.iptv.Channel
import app.tandem.player.iptv.channel
import app.tandem.player.iptv.isYouTube
import app.tandem.player.playback.Engine
import app.tandem.player.playback.EngineKind
import app.tandem.player.playback.ExoEngine
import app.tandem.player.playback.Source
import app.tandem.player.playback.VideoStats
import app.tandem.player.playback.VlcEngine
import app.tandem.player.playback.YouTubeEngine
import app.tandem.player.playback.videoSpec
import app.tandem.player.playback.vlcCanSend
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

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

private fun openLink(context: Context, url: String) {
    try {
        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
    } catch (e: ActivityNotFoundException) {
        Toast.makeText(context, "Nothing here can open that link.", Toast.LENGTH_LONG).show()
    }
}

@Composable
internal fun TouchButton(icon: ImageVector, label: String, onClick: () -> Unit) =
    Box(Modifier.size(48.dp).clickable(onClick = onClick), Alignment.Center) { Icon(icon, label, tint = Color.White) }

@Composable
fun LivePlayer(nav: Nav, screen: Screen.LivePlayer, docked: Boolean) {
    Immersive(!docked)
    val bare = docked || nav.inPip
    val state by graph.store.state.collectAsState()
    // Whether the channel should be playing, buffering or not.
    var playing by remember { mutableStateOf(true) }
    val context = LocalContext.current
    val isTv = LocalUiMode.current.isTv
    val channels = screen.channels
    val index = screen.index
    // The list opened with may be old by now; event channels change their names through the day.
    val lives by graph.iptv.state.collectAsState()
    val channel = lives.channel(channels[index].id) ?: channels[index]
    var attempt by remember { mutableIntStateOf(0) }
    var overlayAt by remember { mutableLongStateOf(System.nanoTime()) }
    var buffering by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf<String?>(null) }
    var visible by remember { mutableStateOf(true) }
    val focus = remember { FocusRequester() }
    /** The channel that the chosen player couldn't manage, and so gets the other one. */
    var fallback by remember { mutableStateOf<String?>(null) }

    // VLC can't send every header, so some channels always use ExoPlayer.
    fun kindFor(c: Channel) = when {
        !vlcCanSend(c.headers) -> EngineKind.EXO
        fallback == c.id -> state.liveEngine.other
        else -> state.liveEngine
    }
    /** Which player a channel needs. Null is YouTube's own. */
    fun playerFor(c: Channel) = if (c.isYouTube) null else kindFor(c)
    val kind = playerFor(channels[index])
    val youtube = kind == null
    fun current() = screen.channels[screen.index]
    val engine = remember(kind, state.liveBuffer) {
        if (kind == null) YouTubeEngine(context) else if (kind == EngineKind.VLC) VlcEngine(context.applicationContext, live = true, buffer = state.liveBuffer)
        else ExoEngine(context.applicationContext, live = true, buffer = state.liveBuffer)
    }

    // Ways to try a channel, in order; each failure moves to the next.
    fun ways(c: Channel) =
        listOfNotNull(c.url to null, c.altUrl?.let { it to MimeTypes.APPLICATION_M3U8 }, (c.url to MimeTypes.APPLICATION_M3U8).takeIf { c.altUrl == null }, c.url to null)
    // Counts fresh starts after a channel that had been playing well dropped.
    var rejoin by remember { mutableIntStateOf(0) }

    fun zap(step: Int) {
        playing = true
        screen.index = (screen.index + step).mod(screen.channels.size)
        attempt = 0
        rejoin = 0
        error = null
        fallback = null
        overlayAt = System.nanoTime()
    }

    /** Goes to a channel from anywhere, adding it to the list being moved through if it isn't there. */
    fun tune(c: Channel) {
        val at = screen.channels.indexOfFirst { it.id == c.id }
        if (at < 0) screen.channels = screen.channels.toMutableList().also { it.add(screen.index + 1, c) }
        screen.index = if (at < 0) screen.index + 1 else at
        overlayAt = System.nanoTime()
    }

    // The channels watched before this one, newest first.
    fun earlier(): List<Channel> = graph.store.state.value.recent.filter { it != current().id }.mapNotNull(graph.iptv.state.value::channel).take(5)
    var recents by remember { mutableStateOf<List<Channel>?>(null) }
    var recentsAt by remember { mutableLongStateOf(0L) }
    fun none() = Toast.makeText(context, "No other recent channels yet.", Toast.LENGTH_SHORT).show()
    fun lastChannel() { earlier().firstOrNull()?.let(::tune) ?: none() }
    fun showRecents() {
        val list = earlier()
        if (list.isEmpty()) return none()
        visible = false
        recentsAt = System.nanoTime()
        recents = list
    }
    fun closeRecents() {
        recents = null
        runCatching { focus.requestFocus() }
    }

    var stopped by remember { mutableStateOf(false) }
    var behind by remember { mutableStateOf(false) }
    var readyAt by remember { mutableLongStateOf(0L) }

    fun load(on: Engine) {
        // The TV has the channel, and many services allow one connection only.
        if (Cast.device != null && !current().isYouTube) return
        val now = current().let { if (it.isYouTube) graph.iptv.state.value.channel(it.id) ?: it else it }
        val ways = ways(now)
        val (url, mime) = ways[attempt.coerceAtMost(ways.lastIndex)]
        readyAt = 0
        on.load(Source(url, now.headers, mime = mime), 0)
    }

    /** Whether this channel can still be given to the other player. */
    fun tryOther(): Boolean {
        val c = current()
        if (fallback == c.id || !vlcCanSend(c.headers)) return false
        fallback = c.id
        attempt = 0
        rejoin = 0
        return true
    }

    fun failed(reason: String?) {
        val steady = readyAt != 0L && System.nanoTime() - readyAt > 30_000_000_000
        readyAt = 0
        // YouTube's player does its own retrying.
        if (current().isYouTube) {
            error = reason ?: "The stream stopped."
            buffering = false
            return
        }
        // A connection that had held is worth making again the same way.
        if (steady) rejoin++
        else if (attempt < ways(current()).lastIndex) attempt++
        else if (!tryOther()) {
            error = reason ?: "The channel stopped."
            buffering = false
        }
    }

    // A TV's channel heard away from the guide is sound alone.
    val unseen = isTv && docked && !(nav.stack.isEmpty() && nav.tab == Tab.LIVE)
    DisposableEffect(engine) {
        // Stopping the player this one takes over from says nothing about this one.
        stopped = false
        engine.onReady = { error = null; if (readyAt == 0L) readyAt = System.nanoTime() }
        engine.onFailed = ::failed
        (engine as? YouTubeEngine)?.let {
            it.onTouched = { if (recents != null) closeRecents() else overlayAt = System.nanoTime() }
            // Scrolling a menu keeps the title bar as it is, without bringing it out.
            it.onDragged = { if (visible) overlayAt = System.nanoTime() }
        }
        // Audio focus and unplugged headphones pause the player by themselves.
        // Carrying on by itself would play from where it paused, so that is noted and the channel rejoined.
        engine.onWanted = {
            if (it && !playing && !stopped) behind = true
            playing = it
        }
        onDispose { engine.release() }
    }
    LaunchedEffect(engine, unseen) { engine.soundOnly(unseen) }
    // Set before the first video is loaded, and again on a new choice. Phones use the player's own menu.
    LaunchedEffect(engine, state.youtubeQuality) { if (isTv) (engine as? YouTubeEngine)?.resize(state.youtubeQuality.height) }
    // Watches the values itself, so a dropped channel also reconnects while the app is in the background,
    // where nothing is redrawn.
    // The channel last loaded, kept when the other player takes over.
    var last by remember { mutableStateOf(current().id) }
    LaunchedEffect(engine) {
        snapshotFlow { Triple(current().id, attempt, rejoin) to (Cast.device != null) }.collectLatest { (way, casting) ->
            val (id, tried, again) = way
            // A new channel starts afresh, however it was picked.
            if (id != last) {
                last = id
                playing = true
                stopped = false
                error = null
                fallback = null
                if (attempt != 0 || rejoin != 0) {
                    attempt = 0
                    rejoin = 0
                    return@collectLatest
                }
            }
            // The next channel may need the other player, which takes over from here.
            if (playerFor(current()) != kind) return@collectLatest
            // Stop at once, since many providers allow one connection; then wait out quick channel changes.
            buffering = true
            // YouTube's player takes the next video as it is, which spares building it again.
            if (!youtube) engine.stop()
            delay(if (tried == 0 && again == 0) 250 else 1000)
            if (casting && !youtube) {
                engine.stop()
                current().let { Cast.play(CastMedia(it.altUrl ?: it.url, it.name, "Live TV", it.logo?.takeIf { l -> l.startsWith("http") && !l.endsWith(".svg", true) }, live = true)) }
            } else load(engine)
        }
    }
    LaunchedEffect(engine) { snapshotFlow { engine.buffering to engine.playing }.collect { (waiting, on) -> buffering = waiting && !on } }
    // A sound format that this player can't decode here.
    LaunchedEffect(engine, engine.silent) { if (engine.silent) tryOther() }
    // A channel that stands still while it should be playing is loaded again.
    var played by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(engine, channel.id, attempt, rejoin) {
        // An ad stands still as far as the stream is concerned, and must not be taken for a stuck channel.
        if (youtube) return@LaunchedEffect
        var last = engine.position
        var moved = false
        var still = 0
        while (true) {
            delay(1000)
            val limit = graph.store.state.value.reloadSeconds
            val now = engine.position
            if (now != last && now > 0 && !engine.stalled) {
                moved = true
                played = channel.id
            }
            still = if ((now == last || engine.stalled) && playing && !stopped && error == null && Cast.device == null) still + 1 else 0
            last = now
            // One that hasn't started yet is given longer, and one that never has is left to fail by itself.
            if (limit > 0 && (moved && still >= limit || !moved && played == channel.id && still >= maxOf(15, limit * 3))) {
                buffering = true
                rejoin++
                return@LaunchedEffect
            }
        }
    }
    // Notes the picture's size and rate, shown on the channel's info card. It keeps looking while the channel
    // plays, as a service can change either one between programmes.
    LaunchedEffect(engine, channel.id, unseen, buffering) {
        if (!isTv || unseen || buffering || youtube) return@LaunchedEffect
        fun note(v: VideoStats, fps: Float) {
            videoSpec(v.width, v.height, fps)?.let { graph.store.noteSpec(channel.id, it) }
        }
        // Where the count of frames started, for a stream that doesn't give its rate.
        var mark: VideoStats? = null
        var from = 0L
        var rated = false
        delay(500)
        while (true) {
            delay(if (rated) 3000 else 250)
            val v = engine.video()?.takeIf { it.width > 0 && it.height > 0 }
            if (v == null || !engine.playing) {
                mark = null
                continue
            }
            if (v.fps > 0) {
                note(v, v.fps)
                rated = true
                continue
            }
            val start = mark
            val taken = System.nanoTime() - from
            if (start != null && taken < 6_000_000_000L) continue
            if (start == null) note(v, 0f) else {
                note(v, (v.frames - start.frames) * 1e9f / taken)
                rated = true
            }
            mark = v
            from = System.nanoTime()
        }
    }
    // Channels only passed on the way to another don't count as watched.
    LaunchedEffect(channel.id) {
        delay(3000)
        if (error == null) graph.store.watched(channel.id)
    }
    LaunchedEffect(overlayAt) {
        visible = true
        // Longer on a phone's YouTube stream, as the player moves when the title bar goes.
        delay(if (youtube && !isTv) 10_000 else state.infoSeconds * 1000L)
        visible = false
    }
    val scope = rememberCoroutineScope()
    // Starts at once, so that the connection is closed before anything else asks for one.
    fun stop() {
        stopped = true
        scope.launch(start = CoroutineStart.UNDISPATCHED) { engine.stop() }
    }
    fun resume() {
        stopped = false
        scope.launch(start = CoroutineStart.UNDISPATCHED) { engine.stop(); load(engine) }
    }
    LaunchedEffect(behind) {
        if (behind) {
            behind = false
            resume()
        }
    }
    LifecycleStartEffect(engine) {
        engine.showPicture()
        if (stopped && playing) resume()
        onStopOrDispose {
            // YouTube's player may only play while it can be seen.
            if (youtube || isTv || !graph.store.state.value.backgroundPlay) stop()
            // Android throws the picture's surface away, and VLC only draws again on a new connection.
            engine.hidePicture()
        }
    }
    // Live has no pause worth keeping: stop, and join again where the channel is now.
    // Left out for YouTube, which has no picture-in-picture or background sound.
    if (!youtube) ReportPlaying(channel.name, { "Live TV" }, { playing }, { playing = true; resume() }, { playing = false; stop() })
    // Also on coming back to a channel from its preview.
    LaunchedEffect(docked) {
        if (docked) {
            recents = null
            return@LaunchedEffect
        }
        overlayAt = System.nanoTime()
        runCatching { focus.requestFocus() }
        if (error != null) {
            error = null
            attempt = 0
            rejoin = 0
            load(engine)
        } else if (isTv && !playing) {
            playing = true
            resume()
        }
    }
    val casting = !isTv && !youtube && Cast.device != null
    val canDock = !isTv && state.miniPlayer && error == null && !youtube && !casting
    BackHandler(!docked) { nav.exitPlayer(canDock) }
    // On a TV, Back first puts the info card away.
    BackHandler(!docked && isTv && visible && error == null && recents == null) { visible = false }
    BackHandler(!docked && recents != null) { closeRecents() }
    // Unused while the list of recent channels is open, so left alone by it.
    LaunchedEffect(recents != null, recentsAt) {
        if (recents == null) return@LaunchedEffect
        delay(10_000)
        closeRecents()
    }
    /** Whether OK is down and may yet turn into a hold, and whether what follows a hold is still to be ignored. */
    var okDown by remember { mutableStateOf(false) }
    var okHeld by remember { mutableStateOf(false) }
    // A TV's choice of quality for a YouTube stream, shown under the player.
    var qualities by remember { mutableStateOf(false) }
    var qualitiesAt by remember { mutableLongStateOf(0L) }
    // Audio, captions and the rest, brought up with OK while the info card is showing.
    var options by remember { mutableStateOf(false) }
    LaunchedEffect(channel.id, docked) { options = false }
    fun closeQualities() {
        qualities = false
        runCatching { focus.requestFocus() }
    }
    LaunchedEffect(channel.id, error, docked) { qualities = false }
    LaunchedEffect(qualities, qualitiesAt) {
        if (!qualities) return@LaunchedEffect
        delay(10_000)
        closeQualities()
    }
    fun toggleInfo() {
        if (!visible) overlayAt = System.nanoTime()
        else {
            visible = false
            // OK a second time, on a YouTube stream, offers its quality.
            if (isTv && youtube) {
                qualitiesAt = System.nanoTime()
                qualities = true
            } else if (isTv) options = true
        }
    }
    BackHandler(!docked && qualities) { closeQualities() }
    /** Does what a remote button was given to do. False if it was given nothing. */
    fun press(button: RemoteButton): Boolean {
        val s = graph.store.state.value
        when (button) {
            s.lastChannelButton -> lastChannel()
            s.recentButton -> showRecents()
            else -> return false
        }
        return true
    }
    if (!docked) nav.CaptureKeys { k ->
        if (error != null) return@CaptureKeys false
        val down = k.action == KeyEvent.ACTION_DOWN
        val first = down && k.repeatCount == 0
        // A TV remote's play and pause. Phones take theirs through the notification's buttons.
        if (isTv && (k.keyCode == KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE || k.keyCode == KeyEvent.KEYCODE_MEDIA_PLAY || k.keyCode == KeyEvent.KEYCODE_MEDIA_PAUSE)) {
            val on = if (youtube) engine.playing else playing
            val want = if (k.keyCode == KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE) !on else k.keyCode == KeyEvent.KEYCODE_MEDIA_PLAY
            if (first && want != on) {
                if (youtube) { if (want) engine.play() else engine.pause() }
                else {
                    playing = want
                    if (want) resume() else stop()
                }
                Toast.makeText(context, if (want) "Live" else "Paused", Toast.LENGTH_SHORT).show()
            }
            return@CaptureKeys true
        }
        val ok = k.keyCode == KeyEvent.KEYCODE_DPAD_CENTER || k.keyCode == KeyEvent.KEYCODE_ENTER
        if (ok && okHeld) {
            if (first) okHeld = false else {
                if (!down) okHeld = false
                return@CaptureKeys true
            }
        }
        if (qualities) {
            // Left, right and OK belong to the choices. Changing channel closes them.
            qualitiesAt = System.nanoTime()
            if (k.keyCode == KeyEvent.KEYCODE_CHANNEL_UP || k.keyCode == KeyEvent.KEYCODE_CHANNEL_DOWN) closeQualities()
            when (k.keyCode) {
                KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_MENU -> { if (down) closeQualities(); return@CaptureKeys true }
                KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> return@CaptureKeys false
            }
        }
        if (recents != null) {
            // Left, right and OK belong to the list. Changing channel closes it.
            recentsAt = System.nanoTime()
            if (k.keyCode == KeyEvent.KEYCODE_CHANNEL_UP || k.keyCode == KeyEvent.KEYCODE_CHANNEL_DOWN) closeRecents()
            when (k.keyCode) {
                KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_MENU -> { if (down) closeRecents(); return@CaptureKeys true }
                KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> return@CaptureKeys false
            }
        }
        val s = graph.store.state.value
        val holds = s.lastChannelButton == RemoteButton.HOLD_OK || s.recentButton == RemoteButton.HOLD_OK
        when (k.keyCode) {
            KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_CHANNEL_UP, KeyEvent.KEYCODE_PAGE_UP -> { if (down) zap(1); true }
            KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_CHANNEL_DOWN, KeyEvent.KEYCODE_PAGE_DOWN -> { if (down) zap(-1); true }
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> {
                if (!holds) { if (down) toggleInfo() }
                // With something on a hold, a plain press can only act on release.
                else if (first) okDown = true
                else if (down && okDown) { okDown = false; okHeld = true; press(RemoteButton.HOLD_OK) }
                else if (!down && okDown) { okDown = false; toggleInfo() }
                true
            }
            KeyEvent.KEYCODE_INFO -> { if (down) toggleInfo(); true }
            KeyEvent.KEYCODE_DPAD_LEFT -> if (first) press(RemoteButton.LEFT) else s.lastChannelButton == RemoteButton.LEFT || s.recentButton == RemoteButton.LEFT
            KeyEvent.KEYCODE_DPAD_RIGHT -> if (first) press(RemoteButton.RIGHT) else s.lastChannelButton == RemoteButton.RIGHT || s.recentButton == RemoteButton.RIGHT
            KeyEvent.KEYCODE_MENU -> if (first) press(RemoteButton.MENU) else s.lastChannelButton == RemoteButton.MENU || s.recentButton == RemoteButton.MENU
            else -> false
        }
    }

    Box(
        Modifier.fillMaxSize().background(Color.Black)
            .focusRequester(focus).focusable(!docked)
            .clickable(remember { MutableInteractionSource() }, null, enabled = !isTv && !bare) {
                if (recents != null) closeRecents() else if (visible) visible = false else overlayAt = System.nanoTime()
            }
            // Phones: a swipe up brings out the recent channels.
            // Not on YouTube, where a drag scrolls its player's menus. Its title bar has a button instead.
            .pointerInput(bare, youtube) {
                if (isTv || bare || youtube) return@pointerInput
                var moved = 0f
                detectVerticalDragGestures(
                    onDragStart = { moved = 0f },
                    onDragEnd = { if (-moved > 60.dp.toPx() && error == null) showRecents() },
                ) { _, by -> moved += by }
            },
    ) {
        val stretched = state.stretch && !bare
        SideEffect { engine.stretch = stretched }
        // Nothing may lie over YouTube's player, so it shrinks to make room for what's around it.
        if (youtube) Column(Modifier.fillMaxSize().then(if (isTv) Modifier else Modifier.safeDrawingPadding())) {
            // Away after a few seconds, leaving the whole height to the video. A tap brings it back.
            if (!isTv && !bare && (visible || error != null)) Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                TouchButton(Icons.AutoMirrored.Filled.ArrowBack, "Back") { nav.exitPlayer(false) }
                Text(channel.name, Modifier.weight(1f).padding(horizontal = 8.dp), color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text("${index + 1} of ${channels.size}", color = Muted, style = MaterialTheme.typography.bodySmall)
                TouchButton(Icons.Filled.History, "Recent channels") { showRecents() }
                TouchButton(Icons.Filled.KeyboardArrowDown, "Previous channel") { zap(-1) }
                TouchButton(Icons.Filled.KeyboardArrowUp, "Next channel") { zap(1) }
            }
            Box(Modifier.weight(1f).fillMaxWidth(), Alignment.Center) {
                key(engine) { engine.Picture(Modifier.fillMaxSize()) }
            }
            val list = recents
            if (list != null) RecentBar(list, Modifier) { c ->
                closeRecents()
                tune(c)
            } else if (qualities) Row(Modifier.fillMaxWidth().padding(32.dp, 12.dp), Arrangement.spacedBy(16.dp, Alignment.CenterHorizontally), Alignment.CenterVertically) {
                Text("Video quality", color = Color.White, fontWeight = FontWeight.Bold)
                YouTubeQuality.entries.forEach { q ->
                    val chosen = q == state.youtubeQuality
                    ActionButton(q.label, {
                        graph.store.update { it.copy(youtubeQuality = q) }
                        closeQualities()
                    }, icon = Icons.Filled.Check.takeIf { chosen }, initial = chosen)
                }
            } else if (isTv && visible && error == null) Row(Modifier.fillMaxWidth().padding(32.dp, 12.dp), Arrangement.spacedBy(16.dp), Alignment.CenterVertically) {
                ChannelLogo(channel, Modifier.size(72.dp, 40.dp))
                Column(Modifier.weight(1f)) {
                    Text(channel.cardName, color = Color.White, fontWeight = FontWeight.Bold, maxLines = 3, overflow = TextOverflow.Ellipsis)
                    Text("Press OK for video quality", color = Muted, style = MaterialTheme.typography.bodySmall)
                }
                Text("${index + 1} of ${channels.size}", color = Muted, style = MaterialTheme.typography.bodySmall)
            }
        } else Box(Modifier.fillMaxSize(), Alignment.Center) {
            val shaped = !stretched && engine.aspect >= 1f
            if (!unseen) key(engine) { engine.Picture(if (shaped) Modifier.aspectRatio(engine.aspect) else Modifier.fillMaxSize()) }
        }
        if (!youtube && buffering && error == null && !unseen) CircularProgressIndicator(Modifier.align(Alignment.Center), Live)
        if (!youtube && !bare && visible && error == null) {
            if (!isTv) Row(Modifier.fillMaxWidth().safeDrawingPadding().padding(12.dp), Arrangement.SpaceBetween) {
                TouchButton(Icons.AutoMirrored.Filled.ArrowBack, "Back") { nav.exitPlayer(canDock) }
                Row {
                    CastButton()
                    TouchButton(Icons.Filled.Tune, "Options") { options = true }
                    TouchButton(Icons.Filled.AspectRatio, if (state.stretch) "Show the video's own shape" else "Stretch to fill the screen") {
                        graph.store.update { it.copy(stretch = !it.stretch) }
                        overlayAt = System.nanoTime()
                    }
                    TouchButton(Icons.Filled.KeyboardArrowDown, "Previous channel") { zap(-1) }
                    TouchButton(Icons.Filled.KeyboardArrowUp, "Next channel") { zap(1) }
                }
            }
            LiveInfo(channel, index, channels.size, Modifier.align(Alignment.BottomCenter))
            if (isTv) PictureSpec(channel.id, Modifier.align(Alignment.TopEnd))
        }
        if (error != null && bare) Text("Channel stopped", Modifier.align(Alignment.Center), color = Color.White, style = MaterialTheme.typography.bodySmall)
        if (options && !bare && !youtube) LiveOptions(nav, engine) {
            options = false
            runCatching { focus.requestFocus() }
        }
        if (casting && !bare) CastPanel(channel.name, "Live TV", true, { nav.exitPlayer(false) }, { zap(-1) }, { zap(1) })
        recents?.takeIf { !bare && !youtube }?.let { list ->
            RecentBar(list, Modifier.align(Alignment.BottomCenter)) { c ->
                closeRecents()
                tune(c)
            }
        }
        error?.takeIf { !bare }?.let { message ->
            Column(
                Modifier.align(Alignment.Center).background(Color.Black.copy(alpha = 0.85f), RoundedCornerShape(14.dp)).padding(24.dp),
                Arrangement.spacedBy(14.dp), Alignment.CenterHorizontally,
            ) {
                Text(channel.name, fontWeight = FontWeight.SemiBold, color = Color.White)
                Text(message, color = Muted, textAlign = TextAlign.Center)
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    ActionButton("Try again", {
                        error = null
                        attempt = 0
                        rejoin = 0
                        // Going back to the chosen player loads the channel by itself.
                        if (fallback != null) fallback = null else load(engine)
                        focus.requestFocus()
                    }, initial = true)
                    ActionButton("Next channel", { zap(1); focus.requestFocus() })
                    ActionButton("Open in another app", { if (youtube) openLink(context, channel.url) else openElsewhere(context, channel.url) })
                }
            }
        }
    }
}

/** The picture's size and rate, in the top right corner of a TV while the info card is up. */
@Composable
private fun PictureSpec(channelId: String, modifier: Modifier) {
    val state by graph.store.state.collectAsState()
    val spec = state.specs[channelId] ?: return
    // A clock in the same corner keeps its place, with this underneath.
    val clock = if (state.showClock && state.clockPlace == ClockPlace.TOP_RIGHT)
        with(LocalDensity.current) { (state.clockSize.sp * 1.2f).sp.toDp() } + 4.dp else 0.dp
    Text(
        spec,
        modifier.padding(start = 20.dp, top = 10.dp + clock, end = 20.dp)
            .background(Color.Black.copy(alpha = 0.7f), RoundedCornerShape(6.dp)).padding(horizontal = 10.dp, vertical = 4.dp),
        color = Color.White, style = MaterialTheme.typography.bodyMedium,
    )
}

/** The channels watched before this one, to pick from without leaving the picture. */
@Composable
private fun RecentBar(channels: List<Channel>, modifier: Modifier, onPick: (Channel) -> Unit) {
    val first = rememberFocus()
    val tv = LocalUiMode.current.isTv
    Column(
        modifier.fillMaxWidth().background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.9f))))
            .padding(if (tv) PaddingValues(32.dp, 48.dp, 32.dp, 24.dp) else PaddingValues(16.dp, 8.dp)),
        Arrangement.spacedBy(if (tv) 10.dp else 6.dp),
    ) {
        Text("Recent channels", color = Color.White, fontWeight = FontWeight.Bold)
        val lines = if (channels.any { it.maker != null }) 3 else 2
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            channels.forEachIndexed { i, c ->
                key(c.id) {
                    FocusCard({ onPick(c) }, (if (i == 0) Modifier.focusRequester(first) else Modifier).weight(1f, fill = false).width(170.dp)) {
                        Column(Modifier.fillMaxWidth().padding(12.dp), Arrangement.spacedBy(8.dp), Alignment.CenterHorizontally) {
                            ChannelLogo(c, Modifier.height(40.dp).fillMaxWidth())
                            Text(c.cardName, maxLines = lines, minLines = lines, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center, color = Color.White, style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun LiveInfo(c: Channel, index: Int, total: Int, modifier: Modifier) {
    val guide = rememberGuide(c, wait = 0)
    val now = System.currentTimeMillis()
    val time = rememberTimeFormat()
    val on = guide.firstOrNull { it.isOn(now) }
    val next = guide.firstOrNull { it.start > now }
    Row(
        modifier.fillMaxWidth().background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.9f)))).padding(32.dp, 48.dp, 32.dp, 24.dp),
        Arrangement.spacedBy(20.dp), Alignment.CenterVertically,
    ) {
        ChannelLogo(c, Modifier.size(84.dp, 56.dp))
        Column(Modifier.weight(1f), Arrangement.spacedBy(5.dp)) {
            Text(c.name, color = Color.White, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
            // Every line keeps its place, so nothing moves when the guide arrives.
            Text(on?.title ?: " ", color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (on != null) Bar((now - on.start).toFloat() / (on.stop - on.start), Live, Modifier.fillMaxWidth())
            else Spacer(Modifier.height(4.dp))
            Text(next?.let { "${time.format(java.util.Date(it.start))}  ${it.title}" } ?: " ", color = Muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Text("${index + 1} of $total", color = Muted, style = MaterialTheme.typography.bodySmall)
    }
}
