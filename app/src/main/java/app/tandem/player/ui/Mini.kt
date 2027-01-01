package app.tandem.player.ui

import androidx.compose.ui.draw.alpha
import android.content.Intent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.BiasAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleStartEffect
import app.tandem.player.graph
import app.tandem.player.playback.MediaButtons
import app.tandem.player.playback.NowPlaying
import app.tandem.player.playback.PlaybackService
import kotlin.math.roundToInt

/** Holds whatever is playing, full screen or in the corner. */
@Composable
fun PlayerLayer(nav: Nav, screen: Screen, docked: Boolean) {
    val state by graph.store.state.collectAsState()
    val tv = LocalUiMode.current.isTv
    val small = docked && !nav.inPip
    /** A TV's channel heard from somewhere other than the guide, with nothing to see. */
    val unseen = tv && docked && !(nav.stack.isEmpty() && nav.tab == Tab.LIVE)
    // Turning the miniplayer off closes the one that's open.
    LaunchedEffect(docked, state.miniPlayer) { if (docked && !state.miniPlayer && !tv) nav.mini = null }
    var space by remember { mutableStateOf(IntSize.Zero) }
    var size by remember { mutableStateOf(IntSize.Zero) }
    val density = LocalDensity.current
    val top = WindowInsets.statusBars.getTop(density)
    val bottom = WindowInsets.navigationBars.getBottom(density)
    /** Keeps the small window on screen, from wherever it was dragged to or the screen was turned. */
    fun within(o: Offset) = with(density) {
        Offset(
            o.x.coerceIn(-(space.width - size.width - 20.dp.toPx()).coerceAtLeast(0f), 0f),
            o.y.coerceIn(-(space.height - size.height - 90.dp.toPx() - top - bottom).coerceAtLeast(0f), 0f),
        )
    }
    key(screen) {
        var origin by remember { mutableStateOf(Offset.Zero) }
        val slot = nav.previewSlot
        Box(Modifier.fillMaxSize().onSizeChanged { space = it }.onGloballyPositioned { origin = it.positionInRoot() }) {
            Box(
                // Above the bar at the bottom.
                // A TV's channel keeps playing its picture, only smaller. Dropping the picture makes some TVs
                // change their refresh rate and go black for a moment.
                if (unseen) Modifier.size(1.dp).alpha(0f)
                else if (tv && docked && slot != null) Modifier
                    .offset { IntOffset((slot.left - origin.x).roundToInt(), (slot.top - origin.y).roundToInt()) }
                    .size(with(density) { slot.width.toDp() }, with(density) { slot.height.toDp() })
                // Screens without a place for it have it in the corner.
                else if (tv && docked) Modifier.align(Alignment.BottomEnd).padding(end = PreviewMargin, bottom = PreviewMargin)
                    .width(PreviewWidth).aspectRatio(16f / 9f)
                else if (small) Modifier.align(BiasAlignment(1f, 1f)).offset { within(nav.miniOffset).let { IntOffset(it.x.roundToInt(), it.y.roundToInt()) } }
                    .navigationBarsPadding().padding(end = 10.dp, bottom = 90.dp).width(220.dp).aspectRatio(16f / 9f).onSizeChanged { size = it }
                else Modifier.fillMaxSize(),
            ) {
                when (screen) {
                    is Screen.Vod -> VodPlayer(nav, screen, docked)
                    is Screen.LivePlayer -> LivePlayer(nav, screen, docked)
                    else -> Unit
                }
                if (small && !tv) {
                    // Tap to open it up, or drag to move it out of the way.
                    Box(
                        Modifier.fillMaxSize()
                            .pointerInput(Unit) {
                                detectDragGestures { change, drag ->
                                    change.consume()
                                    nav.miniOffset = within(within(nav.miniOffset) + drag)
                                }
                            }
                            .clickable(remember { MutableInteractionSource() }, null) { nav.expand() },
                    )
                    val playing = NowPlaying.info.collectAsState().value?.playing == true
                    MiniButton(if (playing) Icons.Filled.Pause else Icons.Filled.PlayArrow, if (playing) "Pause" else "Play", Modifier.align(Alignment.BottomStart)) { NowPlaying.toggle() }
                    MiniButton(Icons.Filled.Close, "Close", Modifier.align(Alignment.TopEnd)) { nav.mini = null }
                }
            }
        }
    }
}

/** The width of a TV's live preview, and its distance from the corner where it has no place of its own. */
internal val PreviewWidth = 288.dp
internal val PreviewHeight = PreviewWidth * 9f / 16f
internal val PreviewMargin = 28.dp

@Composable
private fun MiniButton(icon: ImageVector, label: String, modifier: Modifier, onClick: () -> Unit) =
    Box(modifier.size(44.dp).clickable(onClick = onClick), Alignment.Center) {
        Box(Modifier.size(30.dp).background(Color.Black.copy(alpha = 0.6f), CircleShape), Alignment.Center) {
            Icon(icon, label, Modifier.size(20.dp), Color.White)
        }
    }

/** Tells the rest of the phone what's playing, and keeps it going in the background if asked to. */
@Composable
fun ReportPlaying(title: String, subtitle: () -> String, playing: () -> Boolean, play: () -> Unit, pause: () -> Unit) {
    if (LocalUiMode.current.isTv) return
    val context = LocalContext.current.applicationContext
    val owner = remember { Any() }
    val background = graph.store.state.collectAsState().value.backgroundPlay
    val name by rememberUpdatedState(title)
    val detail by rememberUpdatedState(subtitle)
    val isPlaying by rememberUpdatedState(playing)
    val start by rememberUpdatedState(play)
    val stop by rememberUpdatedState(pause)
    // Watches the values directly, so it also follows along while the app is in the background.
    LaunchedEffect(background) {
        snapshotFlow { NowPlaying.Info(name, detail(), isPlaying()) }.collect {
            NowPlaying.set(owner, it, { start() }, { stop() })
            MediaButtons.show(context, it)
            if (background && it.playing) runCatching { context.startService(Intent(context, PlaybackService::class.java)) }
        }
    }
    DisposableEffect(background) { onDispose { if (background) context.stopService(Intent(context, PlaybackService::class.java)) } }
    // Without background play, a button must not start sound from an app that is off screen.
    LifecycleStartEffect(background) {
        MediaButtons.session(context)
        MediaButtons.listen(true)
        onStopOrDispose { if (!background) MediaButtons.listen(false) }
    }
    DisposableEffect(Unit) {
        onDispose {
            NowPlaying.clear(owner)
            if (NowPlaying.info.value == null) MediaButtons.listen(false)
        }
    }
}
