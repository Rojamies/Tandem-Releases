package app.tandem.player.ui

import android.view.KeyEvent
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.DragHandle
import androidx.compose.material.icons.filled.SwapVert
import androidx.compose.material.icons.filled.VerticalAlignTop
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.toMutableStateList
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import app.tandem.player.graph
import app.tandem.player.iptv.channel
import app.tandem.player.iptv.offlineYouTube

/**
 * A list people can put in their own order: by dragging on a touch screen, or on a TV by picking a
 * row up with OK, moving it with Up and Down, and putting it down with OK.
 */
@Composable
fun <T> ReorderList(
    nav: Nav, items: List<T>, id: (T) -> String, movable: Boolean, onOrder: (List<T>) -> Unit,
    header: @Composable () -> Unit, row: @Composable RowScope.(T) -> Unit,
) {
    val order = remember(items) { items.toMutableStateList() }
    val list = rememberLazyListState()
    val tv = LocalUiMode.current.isTv
    var held by remember { mutableStateOf<String?>(null) }
    var offset by remember { mutableFloatStateOf(0f) }
    val save by rememberUpdatedState(onOrder)
    val tops = remember { HashMap<String, FocusRequester>() }
    var refocus by remember { mutableStateOf<String?>(null) }
    refocus?.let { target ->
        LaunchedEffect(target) {
            withFrameNanos { }
            runCatching { tops[target]?.requestFocus() }
            refocus = null
        }
    }

    fun move(from: Int, to: Int) {
        if (from == to || from !in order.indices || to !in order.indices) return
        // Otherwise the list scrolls along when its top row is the one that moves.
        list.requestScrollToItem(list.firstVisibleItemIndex, list.firstVisibleItemScrollOffset)
        order.add(to, order.removeAt(from))
    }

    fun drop() {
        held = null
        offset = 0f
        save(order.toList())
    }

    /** Swaps the dragged row with the one it's now over. */
    fun settle() {
        val shown = list.layoutInfo.visibleItemsInfo
        val me = shown.firstOrNull { it.key == held } ?: return
        // A move that hasn't been laid out yet leaves these positions out of date.
        if (order.getOrNull(me.index - 1)?.let(id) != held) return
        val middle = me.offset + offset + me.size / 2
        val other = shown.firstOrNull { it.index > 0 && it.key != held && middle >= it.offset && middle < it.offset + it.size } ?: return
        move(me.index - 1, other.index - 1)
        offset += me.offset - other.offset
    }

    if (tv && held != null) {
        val at = order.indexOfFirst { id(it) == held }
        LaunchedEffect(at) {
            val shown = list.layoutInfo.visibleItemsInfo.filter { it.offset >= 0 && it.offset + it.size <= list.layoutInfo.viewportEndOffset }.map { it.index }
            if (shown.isNotEmpty() && (at + 1 < shown.first() + 1 || at + 1 > shown.last() - 1)) list.scrollToItem((at - 2).coerceAtLeast(0))
        }
        nav.CaptureKeys { k ->
            val down = k.action == KeyEvent.ACTION_DOWN
            val i = order.indexOfFirst { id(it) == held }
            when (k.keyCode) {
                KeyEvent.KEYCODE_DPAD_UP -> { if (down) move(i, i - 1); true }
                KeyEvent.KEYCODE_DPAD_DOWN -> { if (down) move(i, i + 1); true }
                KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT -> true
                // On release, so the same press doesn't pick it up again.
                KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER, KeyEvent.KEYCODE_BACK -> { if (!down) drop(); true }
                else -> false
            }
        }
    }
    if (!tv && held != null) LaunchedEffect(held) {
        while (true) {
            withFrameNanos { }
            val me = list.layoutInfo.visibleItemsInfo.firstOrNull { it.key == held } ?: continue
            val step = when {
                me.offset + offset < 20 -> -14f
                me.offset + offset + me.size > list.layoutInfo.viewportEndOffset - 20 -> 14f
                else -> continue
            }
            offset += list.scrollBy(step)
            settle()
        }
    }

    LazyColumn(Modifier.fillMaxSize(), list, PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        item("\u0000header") { header() }
        itemsIndexed(order, key = { _, t -> id(t) }) { i, t ->
            val key = id(t)
            val mine = held == key
            Row(
                Modifier.fillMaxWidth().then(
                    if (mine) Modifier.zIndex(1f).graphicsLayer { translationY = offset }.background(OnDemand.copy(alpha = 0.35f), RoundedCornerShape(10.dp)) else Modifier
                ),
                Arrangement.spacedBy(6.dp), Alignment.CenterVertically,
            ) {
                row(t)
                if (movable) {
                    IconAction(Icons.Filled.VerticalAlignTop, "Move to the top", Modifier.focusRequester(tops.getOrPut(key) { FocusRequester() }), focusKey = "top:$key") {
                        if (i > 0) {
                            move(i, 0)
                            save(order.toList())
                            // The remote stays where it was, on the row that took this one's place.
                            if (tv) refocus = id(order[i])
                        }
                    }
                    if (tv) IconAction(Icons.Filled.SwapVert, if (mine) "Put down" else "Move", active = mine, focusKey = "move:$key") { held = key }
                    else Box(
                        Modifier.size(48.dp).pointerInput(key, order) {
                            detectDragGestures(
                                onDragStart = { held = key; offset = 0f }, onDragEnd = ::drop, onDragCancel = ::drop,
                                onDrag = { change, by -> change.consume(); offset += by.y; settle() },
                            )
                        },
                        Alignment.Center,
                    ) { Icon(Icons.Filled.DragHandle, "Drag to move", tint = if (mine) OnDemand else Muted) }
                }
            }
        }
    }
}

@Composable
fun IconAction(icon: ImageVector, label: String, modifier: Modifier = Modifier, active: Boolean = false, focusKey: String? = null, onClick: () -> Unit) =
    FocusCard(onClick, modifier, shape = RoundedCornerShape(24.dp), color = if (active) OnDemand.copy(alpha = 0.5f) else Color.Transparent, focusKey = focusKey, grow = false) {
        Icon(icon, label, Modifier.padding(12.dp).size(24.dp), if (active) Color.White else Muted)
    }

/** Puts the favourite channels in order. */
@Composable
fun ChannelOrderScreen(nav: Nav) {
    val state by graph.store.state.collectAsState()
    val live by graph.iptv.state.collectAsState()
    ReorderList(
        nav, state.channels, { it }, true, { order -> graph.store.update { it.copy(channels = order) } },
        header = {
            Column {
                Heading("Order your favourite channels")
                MoveHint()
            }
        },
    ) { id ->
        val c = live.channel(id) ?: offlineYouTube(id, state.youtubeChannels)
        // A favourite whose service isn't loaded still keeps its place.
        FocusCard({}, Modifier.weight(1f), focusKey = "ch:$id", initial = id == state.channels.first(), grow = false) {
            Row(Modifier.padding(10.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                if (c != null) ChannelLogo(c, Modifier.size(56.dp, 36.dp))
                Text(c?.name ?: id.substringAfterLast('/').substringAfter(':'), maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.SemiBold, color = if (c == null) Muted else Color.White)
            }
        }
    }
}

@Composable
fun MoveHint() = Text(
    if (LocalUiMode.current.isTv) "Choose the arrows beside a row, move it with Up and Down, then press OK." else "Drag a row by its handle.",
    Modifier.padding(vertical = 4.dp), color = Muted,
)