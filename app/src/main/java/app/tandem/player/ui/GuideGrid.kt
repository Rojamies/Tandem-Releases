package app.tandem.player.ui

import kotlin.math.abs
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.LinearEasing
import android.os.SystemClock
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Star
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
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.unit.toSize
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.tandem.player.data.ClockPlace
import app.tandem.player.graph
import app.tandem.player.iptv.Channel
import app.tandem.player.iptv.Guide
import app.tandem.player.iptv.Sport
import app.tandem.player.iptv.cardName
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private val ARROWS = setOf(Key.DirectionUp, Key.DirectionDown, Key.DirectionLeft, Key.DirectionRight)
private val NAME_WIDTH = 190.dp
private val ROW_GAP = 3.dp
private val NowLine = Color(0xFFFF7A59)

/** A press of OK that may yet turn into a hold. */
private class Press {
    var waiting: Job? = null
    fun cancel() {
        waiting?.cancel()
        waiting = null
    }
}

/**
 * The TV's guide: channels down the side and time across, under the playing channel and what is picked. The whole
 * grid takes focus as one thing and moves its own highlight, so that Up and Down keep their place in time however
 * unevenly the programmes fall.
 */
@Composable
fun GuideGrid(
    nav: Nav, channels: List<Channel>, group: String, emptyText: String, listState: LazyListState, focus: FocusRequester,
    onFocused: () -> Unit, side: @Composable () -> Unit, onLeft: () -> Unit,
) {
    val state by graph.store.state.collectAsState()
    val screen = LocalScreenFocus.current
    val time = rememberTimeFormat()
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(15_000)
            now = System.currentTimeMillis()
        }
    }
    val earliest = Guide.slotStart(now)
    /** How many half hours the grid shows across, and how long that is. */
    val slots = state.guideSlots
    val window = slots * Guide.SLOT
    val playing = (nav.mini as? Screen.LivePlayer)?.let { it.channels.getOrNull(it.index) }

    // The row picked, kept by channel so that a refreshed list doesn't move it.
    var picked by rememberSaveable(group) { mutableStateOf<String?>(null) }
    // Whatever was watched last is where the guide opens, including after changing channel in full screen.
    remember(group) { playing?.id?.takeIf { id -> channels.any { it.id == id } }?.let { picked = it } }
    val row = channels.indexOfFirst { it.id == picked }.coerceAtLeast(0)
    var anchor by remember(group) { mutableLongStateOf(now) }
    var edge by remember(group) { mutableLongStateOf(Guide.slotStart(now)) }
    val left = maxOf(edge, earliest)
    var focused by remember { mutableStateOf(false) }
    /** How wide the timeline is, in pixels. */
    var span by remember { mutableIntStateOf(0) }
    val width = with(LocalDensity.current) { span.toDp() }
    var movedAt by remember { mutableLongStateOf(0L) }

    fun blocks(c: Channel) = Guide.blocks(graph.iptv.cachedGuide(c), earliest, earliest + Guide.AHEAD, now)

    val density = LocalDensity.current
    val gap = with(density) { ROW_GAP.roundToPx() }
    val count = state.guideRows
    /** The height of the space for rows, and of one row, in pixels. */
    var room by remember { mutableIntStateOf(0) }
    val rowPx = ((room - gap * (count - 1)) / count).coerceAtLeast(0)
    val rowHeight = with(density) { rowPx.toDp() }
    /** The channel whose choices are up, and the one being renamed. */
    var menuFor by remember { mutableStateOf<Channel?>(null) }
    var renaming by remember { mutableStateOf<Channel?>(null) }
    var iconFor by remember { mutableStateOf<Channel?>(null) }
    fun back() {
        menuFor = null
        renaming = null
        runCatching { focus.requestFocus() }
    }
    menuFor?.let { c ->
        val favourite = c.id in state.channels
        val own = state.playlists.firstOrNull { it.id == c.playlist }
        GuideMenu(
            c.name,
            buildList {
                add((if (favourite) "Remove from favourites" else "Add to favourites") to { graph.store.toggleChannel(c.id); back() })
                if (own != null) {
                    add("Rename" to { menuFor = null; renaming = c })
                    add("Change icon" to { menuFor = null; iconFor = c })
                    add("Hide channel" to {
                        // The remote stays where it was, on the channel that moves up.
                        val at = channels.indexOfFirst { it.id == c.id }
                        picked = (channels.getOrNull(at + 1) ?: channels.getOrNull(at - 1))?.id
                        graph.store.updatePlaylist(own.id) { it.copy(hiddenChannels = it.hiddenChannels + c.id) }
                        back()
                    })
                }
            },
            ::back,
        )
    }
    iconFor?.let { c -> ChannelIconDialog(c, ::back) }
    renaming?.let { c ->
        RenameDialog("Rename channel", state.nameTrims.clean(c.listed), c.name, { name ->
            graph.store.updatePlaylist(c.playlist) { it.copy(channelNames = if (name == null) it.channelNames - c.id else it.channelNames + (c.id to name)) }
        }, ::back)
    }
    // Keeps the picked row on screen, sliding there when it is near and jumping when it is far.
    var top by remember(group) { mutableIntStateOf(0) }
    LaunchedEffect(row, channels.size, rowPx, count) {
        if (rowPx == 0) return@LaunchedEffect
        if (listState.layoutInfo.visibleItemsInfo.isEmpty()) withFrameNanos { }
        val pitch = rowPx + gap
        if (row < top) top = row else if (row >= top + count) top = row - count + 1
        val by = (top - listState.firstVisibleItemIndex) * pitch - listState.firstVisibleItemScrollOffset
        if (by == 0) return@LaunchedEffect
        if (abs(by) > pitch * 3) listState.scrollToItem(top) else listState.animateScrollBy(by.toFloat(), tween(110, easing = LinearEasing))
    }
    // Listings for the channels around are fetched ahead, while the remote is at rest.
    LaunchedEffect(channels, row / 20) {
        delay(1000)
        val near = (maxOf(0, row - 30) until minOf(channels.size, row + 100)).sortedBy { abs(it - row) }.map { channels[it] }
        while (true) {
            graph.iptv.prefetch(near) { while (SystemClock.uptimeMillis() - movedAt < 600) delay(200) }
            delay(5 * 60_000)
        }
    }
    // Coming back to the guide puts the remote back on it.
    LaunchedEffect(Unit) {
        if (!screen.wants("guide", false)) return@LaunchedEffect
        repeat(90) {
            withFrameNanos { }
            if (!screen.pending) return@LaunchedEffect
            if (!focused) runCatching { focus.requestFocus() }
        }
        screen.claim()
    }

    fun watch() {
        val c = channels.getOrNull(row) ?: return
        val player = Screen.LivePlayer(channels, row)
        // YouTube's player may only play in full view.
        if (state.guidePreviewFirst && !player.youtube && c.id != playing?.id) nav.preview(player)
        else nav.open(player)
    }

    fun move(step: Int) {
        val c = channels.getOrNull(row) ?: return
        val list = blocks(c)
        val i = Guide.at(list, maxOf(anchor, now))
        val next = i + step
        if (next < 0) return onLeft()
        val block = list.getOrNull(next) ?: return
        anchor = block.start
        edge = Guide.scrolled(left, block.start, earliest, window)
    }

    val scope = rememberCoroutineScope()
    val press = remember { Press() }

    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().height(PreviewHeight), Arrangement.spacedBy(14.dp)) {
            PreviewSlot(nav)
            channels.getOrNull(row)?.let { Details(it, maxOf(anchor, now), now, it.id in state.channels, Modifier.weight(1f)) }
        }
        // The groups open beside the grid only, so that the preview above stays where it is.
        Row(Modifier.fillMaxWidth().weight(1f).padding(top = 8.dp)) {
        side()
        Column(Modifier.weight(1f).fillMaxHeight()) {
        Row(Modifier.fillMaxWidth().padding(bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            val day = remember { SimpleDateFormat("EEE, MMM d", Locale.getDefault()) }
            Text("${day.format(Date(now))}, ${time.format(Date(now))}", Modifier.width(NAME_WIDTH), color = NowLine, maxLines = 1, style = MaterialTheme.typography.labelLarge)
            Row(Modifier.weight(1f).onSizeChanged { span = it.width }) {
                repeat(slots) { i -> Text(time.format(Date(left + i * Guide.SLOT)), Modifier.width(width / slots), color = Muted, maxLines = 1, style = MaterialTheme.typography.labelLarge) }
            }
        }
        if (channels.isEmpty()) Text(emptyText, Modifier.padding(12.dp), color = Muted)
        Box(Modifier.fillMaxWidth().weight(1f).onSizeChanged { room = it.height }) {
        LazyColumn(
            // Exactly as tall as its rows, so that no channel is ever cut off.
            Modifier.fillMaxWidth().height(with(density) { (rowPx * count + gap * (count - 1)).toDp() })
                .focusRequester(focus)
                .onFocusChanged {
                    focused = it.isFocused
                    if (it.isFocused) {
                        screen.remember("guide")
                        onFocused()
                    } else press.cancel()
                }
                .onPreviewKeyEvent { e ->
                    val down = e.type == KeyEventType.KeyDown
                    // A held arrow repeats faster than some TVs can draw. The extra ones are dropped, so that they
                    // don't queue up and carry on moving after the button is let go.
                    if (down && e.key in ARROWS) {
                        val at = e.nativeKeyEvent.eventTime
                        if (e.nativeKeyEvent.repeatCount > 0 && at - movedAt < 90) return@onPreviewKeyEvent true
                        movedAt = at
                    }
                    val c = channels.getOrNull(row)
                    when (e.key) {
                        Key.DirectionLeft -> { if (down) { if (c == null) onLeft() else move(-1) }; true }
                        Key.DirectionRight -> { if (down) move(1); true }
                        Key.DirectionDown -> { if (down) channels.getOrNull(row + 1)?.let { picked = it.id }; true }
                        // From the top row, Up goes on to whatever is above the guide.
                        Key.DirectionUp -> if (row == 0) false else { if (down) picked = channels[row - 1].id; true }
                        Key.Menu -> { if (!down && c != null) menuFor = c; true }
                        Key.DirectionCenter, Key.Enter, Key.NumPadEnter -> {
                            if (down) {
                                if (e.nativeKeyEvent.repeatCount == 0) {
                                    press.cancel()
                                    press.waiting = scope.launch {
                                        delay(500)
                                        press.waiting = null
                                        menuFor = c
                                    }
                                }
                            } else if (press.waiting != null) {
                                press.cancel()
                                watch()
                            }
                            true
                        }
                        else -> false
                    }
                }
                .focusable()
                .drawWithContent {
                    drawContent()
                    val names = NAME_WIDTH.toPx()
                    val x = names + (size.width - names) * (now - left) / window
                    if (x >= names && x < size.width) drawLine(NowLine, Offset(x, 0f), Offset(x, size.height), 2.dp.toPx())
                },
            listState, verticalArrangement = Arrangement.spacedBy(ROW_GAP),
        ) {
            itemsIndexed(channels, key = { _, c -> c.id }) { i, c ->
                // Rows that aren't picked are given nothing that changes as the remote moves, so they aren't redrawn.
                val picking = i == row
                GuideRow(
                    c, picking, picking && focused, c.id == playing?.id, left, earliest,
                    if (picking) maxOf(anchor, now) else 0L, now, width, window, rowHeight,
                )
            }
        }
        }
        }
        }
    }
}

/** Room for the playing channel, which the player layer draws over this spot. */
@Composable
private fun PreviewSlot(nav: Nav) {
    DisposableEffect(Unit) { onDispose { nav.previewSlot = null } }
    Box(
        Modifier.size(PreviewWidth, PreviewHeight).background(Color.Black)
            .onGloballyPositioned { nav.previewSlot = Rect(it.positionInRoot(), it.size.toSize()) },
        Alignment.Center,
    ) {
        if (nav.mini == null) Text("Nothing playing", color = Muted, style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
private fun Details(c: Channel, anchor: Long, now: Long, favourite: Boolean, modifier: Modifier) {
    val state by graph.store.state.collectAsState()
    val guide = rememberGuide(c)
    val time = rememberTimeFormat()
    val earliest = Guide.slotStart(now)
    val blocks = Guide.blocks(guide, earliest, earliest + Guide.AHEAD, now)
    val p = blocks.getOrNull(Guide.at(blocks, anchor))?.program
    // A clock in the top right corner keeps its place.
    val clock = if (state.showClock && state.clockPlace == ClockPlace.TOP_RIGHT) 90.dp else 0.dp
    Column(modifier.fillMaxHeight().border(1.dp, PanelHigh, RoundedCornerShape(8.dp)).padding(14.dp, 10.dp), Arrangement.spacedBy(5.dp)) {
        Row(Modifier.fillMaxWidth().padding(end = clock), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
            Text(p?.title ?: c.cardName.replace('\n', ' '), Modifier.weight(1f), fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleMedium)
            if (favourite) Icon(Icons.Filled.Star, "Favourite", Modifier.size(20.dp), Color.White)
        }
        if (p != null) Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
            Text("${time.format(Date(p.start))} – ${time.format(Date(p.stop))}", color = Muted, style = MaterialTheme.typography.bodySmall)
            if (p.isOn(now)) {
                Bar((now - p.start).toFloat() / (p.stop - p.start), Color.White, Modifier.width(70.dp))
                Text("${(p.stop - now + 59_999) / 60_000} min", color = Muted, style = MaterialTheme.typography.bodySmall)
            }
        }
        Text(if (p == null) "No information" else p.description, Modifier.weight(1f), overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall)
        val sport = p?.let { Sport.of(it.title, it.description, c.name, c.group) }
        Text(listOfNotNull(sport, c.name, c.group).joinToString("  ·  "), color = Muted, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
private fun GuideRow(
    c: Channel, selected: Boolean, focused: Boolean, playing: Boolean,
    left: Long, earliest: Long, anchor: Long, now: Long, width: Dp, window: Long, height: Dp,
) {
    val lines = if (height < 40.dp) 1 else 2
    // Fetched for the rows on screen, a moment after they appear.
    val guide = rememberGuide(c)
    val blocks = remember(guide, earliest, now) { Guide.blocks(guide, earliest, earliest + Guide.AHEAD, now) }
    val at = Guide.at(blocks, anchor)
    Row(Modifier.fillMaxWidth().height(height), verticalAlignment = Alignment.CenterVertically) {
        Row(
            Modifier.width(NAME_WIDTH).fillMaxHeight().padding(end = 4.dp)
                .background(if (selected) PanelHigh else Color.Transparent, RoundedCornerShape(6.dp)).padding(horizontal = 8.dp),
            Arrangement.spacedBy(8.dp), Alignment.CenterVertically,
        ) {
            ChannelLogo(c, Modifier.size(40.dp, minOf(28.dp, height)))
            Text(c.cardName, Modifier.weight(1f), fontWeight = FontWeight.SemiBold, maxLines = lines, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.labelMedium)
            if (playing) Icon(Icons.Filled.PlayArrow, "Playing", Modifier.size(18.dp), NowLine)
        }
        Box(Modifier.weight(1f).fillMaxHeight()) {
            fun x(t: Long): Dp = width * ((t - left).toFloat() / window)
            blocks.forEachIndexed { i, b ->
                if (b.stop <= left || b.start >= left + window) return@forEachIndexed
                val from = x(maxOf(b.start, left))
                val to = x(minOf(b.stop, left + window))
                val on = selected && i == at
                val bright = on && focused
                Box(
                    Modifier.offset(x = from).width((to - from - 3.dp).coerceAtLeast(1.dp)).fillMaxHeight()
                        .clip(RoundedCornerShape(5.dp))
                        .background(if (bright) Color(0xFFF2F5F7) else if (on) PanelHigh else Panel),
                    Alignment.CenterStart,
                ) {
                    // Too narrow a sliver holds no words.
                    if (to - from > 24.dp) Text(
                        b.program?.title ?: "No information", Modifier.padding(horizontal = 8.dp),
                        color = if (bright) Ink else if (b.program == null) Muted else Color.White,
                        maxLines = lines, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.labelMedium,
                    )
                }
            }
        }
    }
}
