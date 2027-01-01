package app.tandem.player.ui

import androidx.compose.material.icons.filled.Bedtime
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.focusable
import app.tandem.player.cast.CastPanel
import app.tandem.player.cast.CastMedia
import app.tandem.player.cast.CastButton
import app.tandem.player.cast.Cast
import android.view.KeyEvent
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.AspectRatio
import androidx.compose.material.icons.filled.Audiotrack
import androidx.compose.material.icons.filled.Forward30
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Replay10
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.Subtitles
import androidx.compose.material.icons.filled.Tune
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
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.compose.LocalLifecycleOwner
import app.tandem.player.addons.Subtitle
import app.tandem.player.data.Progress
import app.tandem.player.data.pickedAudio
import app.tandem.player.data.watch
import app.tandem.player.graph
import app.tandem.player.playback.EngineKind
import app.tandem.player.playback.ExoEngine
import app.tandem.player.playback.Source
import app.tandem.player.playback.Track
import app.tandem.player.playback.VlcEngine
import app.tandem.player.playback.vlcCanSend
import java.util.Locale
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/** How long before the end the next episode is offered. */
private const val UP_NEXT_MS = 30_000L

/**
 * The movie and episode player. Remote keys come straight from the activity rather than through
 * focus, so the remote always works, whatever has focus or doesn't.
 */
@Composable
fun VodPlayer(nav: Nav, screen: Screen.Vod, docked: Boolean) {
    val r = screen.request
    Immersive(!docked)
    // In a small window there is only room for the picture.
    val bare = docked || nav.inPip
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val isTv = LocalUiMode.current.isTv
    val state by graph.store.state.collectAsState()
    val actions = rememberActions()

    var kind by remember { mutableStateOf(if (vlcCanSend(r.headers)) state.engine else EngineKind.EXO) }
    var startAt by remember {
        mutableLongStateOf(state.watch(r.key).resume?.positionMs ?: 0)
    }
    var switched by remember { mutableStateOf(false) }
    val engine = remember(kind) { if (kind == EngineKind.VLC) VlcEngine(context.applicationContext) else ExoEngine(context.applicationContext) }

    var position by remember { mutableLongStateOf(startAt) }
    var duration by remember { mutableLongStateOf(0L) }
    /** Where a skip is heading. Quick presses add up, then move once. */
    var target by remember { mutableStateOf<Long?>(null) }
    var visible by remember { mutableStateOf(true) }
    var touched by remember { mutableIntStateOf(0) }
    var skipped by remember { mutableIntStateOf(0) }
    var menu by remember { mutableStateOf<String?>(null) }
    var next by remember { mutableStateOf<UpNext?>(null) }
    var dismissed by remember { mutableStateOf(false) }

    /** Waiting for the next episode to start in the background. */
    var advancing by remember { mutableStateOf(false) }
    /** The seek bar's dot is being dragged on a phone, or is selected on a TV. */
    var scrubbing by remember { mutableStateOf(false) }

    var pickedAudio by remember { mutableStateOf(state.pickedAudio(r.key, r.metaId)) }
    /** The video whose audio has been set, so that it is only done once. */
    var audioSet by remember(engine) { mutableStateOf<String?>(null) }

    fun save() {
        if (duration <= 0) return
        // Read afresh, since the episode can change while nothing is being redrawn.
        val now = screen.request
        graph.store.saveProgress(Progress(now.key, now.title, now.subtitle, now.poster, now.type, now.metaId, position, duration, System.currentTimeMillis(), now.stream?.ref(), pickedAudio))
        now.meta?.takeIf { now.episode != null }?.let(graph.store::tickShow)
    }
    fun playNext() {
        val n = next ?: return
        if (actions.busy != null) return
        engine.pause()
        dismissed = true
        // No dialog over whatever the person is doing while the player is small.
        if (bare) scope.launch { runCatching { n.open(nav) } }
        else actions.run("Getting the next episode…") { n.open(nav) }
    }
    fun toggle() { if (engine.playing) engine.pause() else engine.play() }
    fun skip(ms: Long) {
        if (duration <= 0) return
        target = ((target ?: position) + ms).coerceIn(0, duration)
        skipped++
    }
    fun show() { visible = true; touched++ }
    fun use(other: EngineKind) {
        startAt = position
        kind = other
    }

    DisposableEffect(engine) {
        if (isTv || Cast.device == null) engine.load(Source(r.url, r.headers, chooseSubtitles(r.subtitles)), startAt)
        onDispose { save(); engine.release() }
    }
    LifecycleStartEffect(engine) {
        engine.showPicture()
        onStopOrDispose {
            save()
            if (isTv || !graph.store.state.value.backgroundPlay) engine.pause()
            // Android throws the picture's surface away, and VLC only draws again on a new connection.
            engine.hidePicture()
        }
    }
    // While the video is on a TV, this player is stopped and only follows along. It takes over again after.
    val casting = !isTv && Cast.device != null
    var wasCasting by remember(engine) { mutableStateOf(false) }
    LaunchedEffect(engine, casting, r.url) {
        if (casting) {
            wasCasting = true
            engine.stop()
            Cast.play(CastMedia(r.url, r.title, r.subtitle, r.poster, startMs = position))
        } else if (wasCasting) {
            wasCasting = false
            engine.load(Source(r.url, r.headers, chooseSubtitles(r.subtitles)), position)
        }
    }
    LaunchedEffect(casting, Cast.position, Cast.duration) {
        if (casting && Cast.duration > 0) {
            position = Cast.position
            duration = Cast.duration
        }
    }
    LaunchedEffect(casting) { while (casting) { delay(10_000); save() } }
    LaunchedEffect(casting, Cast.ended, next) { if (casting && Cast.ended && state.autoplayNext) playNext() }
    ReportPlaying(r.title, { screen.request.subtitle }, { engine.playing || engine.stalled || advancing }, { engine.play() }, { engine.pause(); save() })
    LaunchedEffect(engine) {
        while (true) {
            if (target == null && (engine.playing || engine.ended)) position = engine.position
            if (engine.duration > 0) duration = engine.duration
            // Rewinding out of the credits brings the offer back at the end.
            if (duration > 0 && duration - position > UP_NEXT_MS) dismissed = false
            delay(250)
        }
    }
    LaunchedEffect(engine) { while (true) { delay(10_000); if (engine.playing) save() } }
    // Tracks are listed a moment after the video opens.
    LaunchedEffect(engine) {
        snapshotFlow { screen.request.url to engine.audio }.collect { (url, tracks) ->
            if (audioSet == url) return@collect
            tracks.firstOrNull { it.label == pickedAudio }?.let {
                audioSet = url
                if (!it.selected) engine.selectAudio(it.id)
            }
        }
    }
    LaunchedEffect(skipped) {
        val t = target ?: return@LaunchedEffect
        delay(400)
        engine.seekTo(t)
        position = t
        delay(900)
        if (isTv || !scrubbing) target = null
    }
    LaunchedEffect(Unit) { next = findNext(r) }
    LaunchedEffect(engine.ended, next, advancing) { if (engine.ended && !advancing && !dismissed && state.autoplayNext) playNext() }
    // Android stops redrawing in the background, so no new player can be opened there. This one
    // loads the next episode itself.
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    suspend fun advanceInBackground() {
        val last = screen.request
        val meta = last.meta ?: return
        val episode = last.episode?.let { meta.after(it, today()) } ?: return
        advancing = true
        try {
            // Without a matching stream, the list opens for the person to choose when they come back.
            val request = nextRequest(last, meta, episode) ?: return
            if (kind == EngineKind.VLC && !vlcCanSend(request.headers)) return
            save()
            screen.request = request
            position = graph.store.state.value.watch(request.key).resume?.positionMs ?: 0
            duration = 0
            target = null
            switched = false
            next = findNext(request)
            engine.load(Source(request.url, request.headers, chooseSubtitles(request.subtitles)), position)
            // Counted as playing until it does, so the phone doesn't go to sleep in between.
            withTimeoutOrNull(60_000) { snapshotFlow { engine.playing }.first { it } }
        } finally {
            advancing = false
        }
    }
    LaunchedEffect(engine) {
        snapshotFlow { engine.ended && next != null && !lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED) }.collect { over ->
            if (over && !dismissed && graph.store.state.value.autoplayNext) advanceInBackground()
        }
    }
    // One automatic try with the other player before giving up.
    LaunchedEffect(engine.error, engine.silent) {
        if ((engine.error != null || engine.silent) && !switched) { switched = true; use(kind.other) }
    }
    LaunchedEffect(touched, visible, engine.playing, menu, scrubbing) {
        if (visible && engine.playing && menu == null && (isTv || !scrubbing)) { delay(5000); visible = false }
    }

    val left = if (duration > 0) duration - (target ?: position) else Long.MAX_VALUE
    // ExoPlayer knows why it failed and VLC doesn't, so its reason is the one to show.
    var reason by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(engine.error) { if (kind == EngineKind.EXO) engine.error?.let { reason = it } }
    val error = engine.error?.takeIf { switched }?.let { reason ?: it }
    val offer = next?.takeIf { !bare && !dismissed && !scrubbing && error == null && (engine.ended || left <= UP_NEXT_MS) }
    val controls = !bare && visible && error == null && !(isTv && offer != null)

    // Read when a key arrives, so it always sees the current state.
    val onKey: (KeyEvent) -> Boolean = handler@{ e ->
        val down = e.action == KeyEvent.ACTION_DOWN
        when (e.keyCode) {
            KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE -> { if (down && e.repeatCount == 0) { toggle(); show() }; return@handler true }
            KeyEvent.KEYCODE_MEDIA_PLAY -> { if (down) engine.play(); return@handler true }
            KeyEvent.KEYCODE_MEDIA_PAUSE -> { if (down) { engine.pause(); show() }; return@handler true }
            KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> { if (down) skip(30_000); return@handler true }
            KeyEvent.KEYCODE_MEDIA_REWIND -> { if (down) skip(-10_000); return@handler true }
            KeyEvent.KEYCODE_MEDIA_NEXT -> { if (down && e.repeatCount == 0) playNext(); return@handler next != null }
        }
        if (error != null || offer != null && isTv) return@handler false
        if (controls) { if (down) touched++; return@handler false }
        when (e.keyCode) {
            KeyEvent.KEYCODE_DPAD_LEFT -> { if (down) skip(-10_000); true }
            KeyEvent.KEYCODE_DPAD_RIGHT -> { if (down) skip(30_000); true }
            // Acts on release, so the button that then gets focus isn't pressed by the same press.
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER, KeyEvent.KEYCODE_BUTTON_A, KeyEvent.KEYCODE_SPACE,
            KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_MENU, KeyEvent.KEYCODE_INFO -> { if (!down) show(); true }
            else -> false
        }
    }
    // Double taps on a phone: which side, the seconds added up so far, and a count that restarts the wait.
    var tapped by remember { mutableStateOf<Triple<Int, Int, Int>?>(null) }
    LaunchedEffect(tapped) { if (tapped != null) { delay(800); tapped = null } }
    val onTap by rememberUpdatedState { side: Int, double: Boolean ->
        val last = tapped
        // Once a double tap has started it, each further tap on that side adds more.
        if (side != 0 && duration > 0 && error == null && (double || last?.first == side)) {
            val step = state.tapSeekSeconds
            val total = if (last?.first == side) last.second + step else step
            tapped = Triple(side, total, (last?.third ?: 0) + 1)
            skip(side * step * 1000L)
        } else if (visible) visible = false else show()
    }
    val canDock = !isTv && state.miniPlayer && error == null && !casting
    if (!docked) nav.CaptureKeys(onKey)
    BackHandler(!docked) { nav.exitPlayer(canDock) }
    // On a TV, Back first puts the controls away.
    BackHandler(!docked && isTv && controls && menu == null) { visible = false }

    Box(
        Modifier.fillMaxSize().background(Color.Black)
            .pointerInput(isTv, bare) {
                if (isTv || bare) return@pointerInput
                // The left and right thirds seek; the middle only shows or hides the controls.
                fun side(x: Float) = if (x < size.width / 3f) -1 else if (x > size.width * 2 / 3f) 1 else 0
                detectTapGestures(onDoubleTap = { onTap(side(it.x), true) }, onTap = { onTap(side(it.x), false) })
            },
    ) {
        // The small windows always keep the video's own shape.
        val stretched = state.stretch && !bare
        SideEffect { engine.stretch = stretched }
        // Giving the picture the video's shape keeps it from being stretched, whichever player draws it.
        // VLC mishandles a tall window on a sideways screen, so upright videos are left to the player.
        Box(Modifier.fillMaxSize(), Alignment.Center) {
            val shaped = !stretched && engine.aspect >= 1f
            androidx.compose.runtime.key(engine) { engine.Picture(if (shaped) Modifier.aspectRatio(engine.aspect) else Modifier.fillMaxSize()) }
        }
        if (engine.buffering && error == null) CircularProgressIndicator(Modifier.align(Alignment.Center).size(if (bare) 28.dp else 64.dp), OnDemand)
        if (controls) {
            Row(
                Modifier.fillMaxWidth().background(Brush.verticalGradient(listOf(Color.Black.copy(alpha = 0.75f), Color.Transparent))).safeDrawingPadding().padding(24.dp, 16.dp, 24.dp, 28.dp),
                Arrangement.spacedBy(12.dp), Alignment.CenterVertically,
            ) {
                if (!isTv) TouchButton(Icons.AutoMirrored.Filled.ArrowBack, "Back") { nav.exitPlayer(canDock) }
                Column(Modifier.weight(1f)) {
                    Text(r.title, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis, color = Color.White)
                    Text(listOf(r.subtitle, engine.info, kind.label).filter { it.isNotEmpty() }.joinToString("   "), color = Muted, maxLines = 1, style = MaterialTheme.typography.bodySmall)
                    // On a line of its own, so a long episode name can't push it off the screen.
                    r.stream?.let { Text(sourceLabel(it, state), color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall) }
                }
                if (!isTv) CastButton()
            }
            Column(
                Modifier.align(Alignment.BottomCenter).fillMaxWidth()
                    .background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.9f)))).safeDrawingPadding().padding(24.dp, 28.dp, 24.dp, 16.dp),
                Arrangement.spacedBy(8.dp),
            ) {
                if (isTv) TvSeekBar(target ?: position, duration, { scrubbing = it }) { by ->
                    if (duration > 0) target = ((target ?: position) + by).coerceIn(0, duration)
                    skipped++
                    touched++
                } else TouchSeekBar(
                    target ?: position, duration,
                    onDrag = { scrubbing = true; target = it },
                    // Moves the video once, where the finger lets go.
                    onDone = { scrubbing = false; skipped++; touched++ },
                )
                Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                    RoundButton(Icons.Filled.Replay10, "Back 10 seconds") { skip(-10_000); touched++ }
                    RoundButton(if (engine.playing) Icons.Filled.Pause else Icons.Filled.PlayArrow, if (engine.playing) "Pause" else "Play", first = true) { toggle(); touched++ }
                    RoundButton(Icons.Filled.Forward30, "Forward 30 seconds") { skip(30_000); touched++ }
                    if (next != null) RoundButton(Icons.Filled.SkipNext, "Next episode") { playNext() }
                    Box(Modifier.weight(1f))
                    if (engine.audio.size > 1) RoundButton(Icons.Filled.Audiotrack, "Audio") { menu = "audio" }
                    if (engine.subtitles.isNotEmpty()) RoundButton(Icons.Filled.Subtitles, "Subtitles") { menu = "subtitles" }
                    RoundButton(Icons.Filled.AspectRatio, "Picture shape") { menu = "shape" }
                    RoundButton(Icons.Filled.Bedtime, "Sleep timer") { menu = "sleep" }
                    RoundButton(Icons.Filled.Tune, "Video player") { menu = "player" }
                }
            }
        } else if (!bare && target != null && error == null) Column(
            Modifier.align(Alignment.BottomCenter).fillMaxWidth().background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.8f)))).padding(40.dp, 24.dp),
        ) { SeekRow(target ?: position, duration) }

        tapped?.let { (side, total, _) ->
            Text(
                if (side < 0) "◀◀  $total s" else "$total s  ▶▶",
                Modifier.align(if (side < 0) Alignment.CenterStart else Alignment.CenterEnd).padding(48.dp)
                    .background(Color.Black.copy(alpha = 0.6f), RoundedCornerShape(24.dp)).padding(18.dp, 12.dp),
                color = Color.White, fontWeight = FontWeight.SemiBold,
            )
        }

        offer?.let {
            val seconds = if (state.autoplayNext && !engine.ended) (left + 999) / 1000 else null
            UpNextCard(it.label, seconds, ::playNext, { dismissed = true }, Modifier.align(Alignment.BottomEnd))
        }
        if (error != null && bare) Text("Playback stopped", Modifier.align(Alignment.Center), color = Color.White, style = MaterialTheme.typography.bodySmall)
        if (error != null && !bare) Column(
            Modifier.align(Alignment.Center).background(Color.Black.copy(alpha = 0.85f), RoundedCornerShape(14.dp)).padding(24.dp),
            Arrangement.spacedBy(14.dp), Alignment.CenterHorizontally,
        ) {
            Text(error, color = Color.White, textAlign = TextAlign.Center)
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                ActionButton("Choose another stream", { nav.back() }, Modifier.focusRequester(rememberFocus()))
                ActionButton("Open in another app", { openElsewhere(context, r.url) })
            }
        }
    }

    if (casting && !bare) CastPanel(r.title, r.subtitle, false, { nav.exitPlayer(false) }, onNext = next?.let { { playNext() } })

    if (!bare) when (menu) {
        "audio" -> TrackMenu("Audio", engine.audio, { menu = null }) { id ->
            pickedAudio = engine.audio.firstOrNull { it.id == id }?.label
            audioSet = r.url
            engine.selectAudio(id!!)
            save()
        }
        "subtitles" -> TrackMenu("Subtitles", listOf(Track("off", "Off", engine.subtitles.none { it.selected })) + engine.subtitles, { menu = null }) { engine.selectSubtitle(it.takeIf { id -> id != "off" }) }
        "sleep" -> TrackMenu("Sleep timer", SLEEP_MINUTES.map { Track("$it", sleepLabel(it), it == 0 && nav.sleepAt == null) }, { menu = null }) { nav.sleep(it!!.toInt()) }
        "shape" -> TrackMenu("Picture shape", listOf(Track("fit", "Video's own shape", !state.stretch), Track("stretch", "Stretch to fill the screen", state.stretch)), { menu = null }) { id ->
            graph.store.update { it.copy(stretch = id == "stretch") }
        }
        "player" -> TrackMenu("Video player", EngineKind.entries.map { Track(it.name, it.label, it == kind) } + Track("open", "Open in another app", false), { menu = null }) { id ->
            if (id == "open") {
                engine.pause()
                openElsewhere(context, r.url)
            } else EngineKind.valueOf(id!!).takeIf { it != kind }?.let { choice ->
                // Someone who picks a player wants to see it, not be switched away again.
                switched = true
                graph.store.update { it.copy(engine = choice) }
                use(choice)
            }
        }
    }
}

/** Asks for focus until it sticks; a remote with nothing focused does nothing. */
@Composable
fun rememberFocus(): FocusRequester {
    val focus = remember { FocusRequester() }
    if (LocalUiMode.current.isTv) LaunchedEffect(Unit) { repeat(6) { withFrameNanos { }; runCatching { focus.requestFocus() } } }
    return focus
}

@Composable
private fun RoundButton(icon: ImageVector, label: String, first: Boolean = false, onClick: () -> Unit) {
    var focused by remember { mutableStateOf(false) }
    val base = if (first) Modifier.focusRequester(rememberFocus()) else Modifier
    Box(
        base.size(52.dp).background(if (focused) Color.White else Color.White.copy(alpha = 0.12f), CircleShape)
            .onFocusChanged { focused = it.isFocused }.clickable(remember { MutableInteractionSource() }, null, onClick = onClick),
        Alignment.Center,
    ) { Icon(icon, label, Modifier.size(28.dp), if (focused) Ink else Color.White) }
}

/** The time so far, the bar and the length. [bar] makes the bar answer to a finger or a remote. */
@Composable
private fun SeekRow(position: Long, duration: Long, bar: Modifier = Modifier, dot: Dp = 0.dp, dotColor: Color = OnDemand) =
    Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
        Text(clock(position), color = Color.White)
        val fraction = if (duration > 0) (position.toFloat() / duration).coerceIn(0f, 1f) else 0f
        BoxWithConstraints(Modifier.weight(1f).then(bar).height(if (dot > 0.dp) 32.dp else 4.dp), Alignment.CenterStart) {
            Bar(fraction, OnDemand, Modifier.fillMaxWidth())
            if (dot > 0.dp) Box(Modifier.offset(x = (maxWidth - dot) * fraction).size(dot).background(dotColor, CircleShape))
        }
        Text(clock(duration), color = Muted)
    }

/** A phone's seek bar: hold the dot, or anywhere on the bar, and slide. */
@Composable
private fun TouchSeekBar(position: Long, duration: Long, onDrag: (Long) -> Unit, onDone: () -> Unit) {
    var held by remember { mutableStateOf(false) }
    val drag by rememberUpdatedState(onDrag)
    val done by rememberUpdatedState(onDone)
    val touch = Modifier.pointerInput(duration) {
        if (duration <= 0) return@pointerInput
        awaitEachGesture {
            val down = awaitFirstDown()
            fun to(x: Float) = drag(((x / size.width).coerceIn(0f, 1f) * duration).toLong())
            down.consume()
            held = true
            try {
                to(down.position.x)
                drag(down.id) {
                    to(it.position.x)
                    it.consume()
                }
            } finally {
                held = false
                done()
            }
        }
    }
    SeekRow(position, duration, touch, if (held) 22.dp else 16.dp)
}

/**
 * A TV's seek bar, reached with Up from the buttons. Left or right moves 15 seconds, and holding one moves
 * on in steps that grow to 30.
 */
@Composable
private fun TvSeekBar(position: Long, duration: Long, onSelected: (Boolean) -> Unit, onMove: (Long) -> Unit) {
    var focused by remember { mutableStateOf(false) }
    var ticks by remember { mutableIntStateOf(0) }
    var last by remember { mutableLongStateOf(0L) }
    val selected by rememberUpdatedState(onSelected)
    DisposableEffect(Unit) { onDispose { selected(false) } }
    val keys = Modifier
        .onFocusChanged { focused = it.isFocused; selected(it.isFocused) }
        .onKeyEvent { e ->
            val key = e.nativeKeyEvent
            val way = when (key.keyCode) { KeyEvent.KEYCODE_DPAD_LEFT -> -1; KeyEvent.KEYCODE_DPAD_RIGHT -> 1; else -> return@onKeyEvent false }
            if (key.action != KeyEvent.ACTION_DOWN) return@onKeyEvent true
            if (key.repeatCount == 0) ticks = 0
            // A held key repeats far faster than the dot can be followed.
            else if (key.eventTime - last < 150) return@onKeyEvent true
            else ticks++
            last = key.eventTime
            onMove(way * minOf(30, 15 + 3 * ticks) * 1000L)
            true
        }
        .focusable()
    SeekRow(position, duration, keys, if (focused) 22.dp else 12.dp, if (focused) Color.White else OnDemand)
}

@Composable
private fun TrackMenu(title: String, tracks: List<Track>, onClose: () -> Unit, onPick: (String?) -> Unit) = AppDialog(
    onDismissRequest = onClose,
    title = { Text(title) },
    confirmButton = {},
    text = {
        LazyColumn(Modifier.heightIn(max = 320.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            items(tracks, key = { it.id }) { t ->
                val first = t.selected || t === tracks.first() && tracks.none { it.selected }
                FocusCard(
                    { onPick(t.id); onClose() }, (if (first) Modifier.focusRequester(rememberFocus()) else Modifier).fillMaxWidth(),
                    color = if (t.selected) OnDemand.copy(alpha = 0.28f) else PanelHigh, grow = false,
                ) { Text(t.label, Modifier.padding(14.dp), color = Color.White, fontWeight = if (t.selected) FontWeight.SemiBold else FontWeight.Normal) }
            }
        }
    },
)

@Composable
private fun UpNextCard(label: String, seconds: Long?, onPlay: () -> Unit, onDismiss: () -> Unit, modifier: Modifier) {
    // Sits above the seek bar and buttons.
    Column(
        modifier.safeDrawingPadding().padding(end = 32.dp, bottom = if (LocalUiMode.current.isTv) 40.dp else 130.dp).widthIn(max = 380.dp)
            .background(Panel.copy(alpha = 0.95f), RoundedCornerShape(14.dp)).padding(18.dp),
        Arrangement.spacedBy(10.dp),
    ) {
        Text(if (seconds != null) "Next episode in $seconds s" else "Next episode", color = Muted, style = MaterialTheme.typography.bodySmall)
        Text(label, color = Color.White, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            ActionButton("Play now", onPlay, Modifier.focusRequester(rememberFocus()), accent = Color(0xFF23756A))
            ActionButton("Not now", onDismiss)
        }
    }
}

/** The person's own language first, then English; long lists from add-ons are trimmed. */
private fun chooseSubtitles(all: List<Subtitle>): List<Subtitle> {
    fun iso3(l: String) = runCatching { Locale(l.take(3).substringBefore('-')).isO3Language }.getOrDefault(l)
    val mine = Locale.getDefault().isO3Language
    val usual = all.filter { iso3(it.lang) == mine }.take(4) + all.filter { iso3(it.lang) == "eng" }.take(4)
    return usual.ifEmpty { all.take(8) }.distinctBy { it.url }
}