package app.tandem.player.ui

import android.text.format.DateFormat
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.StarBorder
import androidx.compose.material.icons.filled.SwapVert
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.tandem.player.data.IptvPlaylist
import app.tandem.player.graph
import app.tandem.player.iptv.Channel
import app.tandem.player.iptv.LiveState
import app.tandem.player.iptv.Program
import app.tandem.player.iptv.channel
import coil.compose.AsyncImage
import kotlinx.coroutines.delay
import java.util.Date

// Not text a service could use as a group's name.
private const val ALL = "\u0000all"
private const val FAVOURITES = "\u0000favourites"

private fun groupLabel(g: String) = when (g) { ALL -> "All channels"; FAVOURITES -> "Favourites"; else -> g }

@Composable
fun LiveScreen(nav: Nav) {
    val state by graph.store.state.collectAsState()
    val lives by graph.iptv.state.collectAsState()
    var chosen by rememberSaveable { mutableStateOf<String?>(null) }
    val playlist = state.playlists.firstOrNull { it.id == chosen } ?: state.playlists.firstOrNull()
    if (playlist == null) {
        Box(Modifier.fillMaxSize(), Alignment.Center) {
            Notice("Add your live TV", "Sign in with the details your IPTV provider gave you.") {
                ActionButton("Sign in", { nav.open(Screen.IptvLogin(null)) }, initial = true)
            }
        }
        return
    }
    Column(Modifier.fillMaxSize()) {
        if (state.playlists.size > 1) LazyRow(contentPadding = PaddingValues(12.dp, 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            items(state.playlists, key = { it.id }) { p ->
                FocusCard({ chosen = p.id }, shape = RoundedCornerShape(20.dp), color = if (p.id == playlist.id) Live.copy(alpha = 0.28f) else Panel, focusKey = "playlist:${p.id}") {
                    Text(p.name, Modifier.padding(16.dp, 10.dp), maxLines = 1, color = if (p.id == playlist.id) Color.White else Muted, fontWeight = FontWeight.SemiBold)
                }
            }
        }
        Box(Modifier.weight(1f).fillMaxWidth(), Alignment.Center) {
            when (val s = lives[playlist.id]) {
                null, LiveState.Loading -> Busy("Loading channels…")
                is LiveState.Failed -> Notice("${playlist.name} didn't load", s.message) {
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        ActionButton("Try again", { graph.iptv.reload(playlist.id) }, initial = true)
                        ActionButton("Edit sign-in", { nav.open(Screen.IptvLogin(playlist.id)) })
                    }
                }
                is LiveState.Ready -> key(playlist.id) { Channels(nav, playlist, s) }
            }
        }
    }
}

@Composable
private fun Channels(nav: Nav, playlist: IptvPlaylist, live: LiveState.Ready) {
    val store by graph.store.state.collectAsState()
    val lives by graph.iptv.state.collectAsState()
    val wide = LocalUiMode.current.wide
    var picked by rememberSaveable { mutableStateOf(if (store.channels.any { it in live.byId }) FAVOURITES else ALL) }
    var query by rememberSaveable { mutableStateOf("") }
    val groups = remember(live, playlist) { listOf(FAVOURITES, ALL) + playlist.visible(live.groups) }
    val group = picked.takeIf { it in groups } ?: ALL
    val all = remember(live, playlist.hidden) { if (playlist.hidden.isEmpty()) live.channels else live.channels.filter { it.group !in playlist.hidden } }
    // Favourites are read when the list opens, so un-starring one doesn't make it vanish mid-browse.
    val channels = remember(all, group, query) {
        when {
            // Searching looks through everything that isn't hidden, not only the open group.
            query.isNotBlank() -> all.filter { it.name.contains(query.trim(), true) }
            group == ALL -> all
            group == FAVOURITES -> graph.store.state.value.channels.mapNotNull(lives::channel)
            else -> all.filter { it.group == group }
        }
    }
    var focused by remember { mutableStateOf<Channel?>(null) }

    val list: @Composable (Modifier) -> Unit = { modifier ->
        LazyColumn(modifier, contentPadding = PaddingValues(12.dp, 8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            item { Field(query, { query = it }, "Search channels", search = true, onDone = {}) }
            if (group == FAVOURITES && query.isBlank() && channels.size > 1) item { Row { ActionButton("Reorder", { nav.open(Screen.ChannelOrder) }, icon = Icons.Filled.SwapVert) } }
            if (channels.isEmpty()) item {
                Notice(
                    if (query.isNotBlank()) "No channel matches" else if (group == FAVOURITES) "No favourites yet" else "Every group is hidden",
                    if (query.isNotBlank()) "Try fewer letters." else if (group == FAVOURITES) "Use the star beside a channel to keep it here." else "Choose Edit groups to show some again.",
                )
            }
            itemsIndexed(channels, key = { _, c -> c.id }) { i, c ->
                val from = if (group == FAVOURITES && store.playlists.size > 1) store.playlists.firstOrNull { it.id == c.playlist }?.name else null
                ChannelRow(c, c.id in store.channels, i == 0, { focused = c }, from) { nav.open(Screen.LivePlayer(channels, i)) }
            }
        }
    }

    if (wide) Row(Modifier.fillMaxSize()) {
        LazyColumn(Modifier.width(190.dp).fillMaxHeight(), contentPadding = PaddingValues(4.dp, 8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            item {
                FocusCard({ nav.open(Screen.Groups(playlist.id)) }, Modifier.fillMaxWidth(), color = Ink, focusKey = "groups", grow = false) {
                    Row(Modifier.padding(12.dp, 10.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
                        Icon(Icons.Filled.Tune, null, Modifier.size(18.dp), Muted)
                        Text("Edit groups", color = Muted, maxLines = 1)
                    }
                }
            }
            items(groups) { g ->
                FocusCard({ picked = g; query = "" }, Modifier.fillMaxWidth(), color = if (g == group) Live.copy(alpha = 0.25f) else Ink, focusKey = "group:$g", grow = false) {
                    Text(groupLabel(g), Modifier.padding(12.dp, 10.dp), maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
        list(Modifier.weight(1f).fillMaxHeight())
        if (LocalConfiguration.current.screenWidthDp >= 900) Column(Modifier.width(230.dp).padding(8.dp), Arrangement.spacedBy(12.dp)) {
            focused?.let { Schedule(lives.channel(it.id) ?: it, 6) }
        }
    } else Column(Modifier.fillMaxSize()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            LazyRow(Modifier.weight(1f), contentPadding = PaddingValues(12.dp, 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(groups) { g -> Chip(groupLabel(g), g == group, Live) { picked = g; query = "" } }
            }
            IconAction(Icons.Filled.Tune, "Edit groups") { nav.open(Screen.Groups(playlist.id)) }
        }
        list(Modifier.weight(1f))
    }
}

/** [from] names the service, for lists that mix several. */
@Composable
fun ChannelRow(c: Channel, favourite: Boolean, initial: Boolean, onFocus: () -> Unit, from: String? = null, onClick: () -> Unit) {
    val guide = rememberGuide(c)
    val now = System.currentTimeMillis()
    val on = guide.firstOrNull { it.isOn(now) }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        FocusCard(onClick, Modifier.weight(1f), focusKey = "ch:${c.id}", initial = initial, grow = false, onFocus = onFocus) {
            Row(Modifier.padding(10.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                ChannelLogo(c, Modifier.size(56.dp, 40.dp))
                Column(Modifier.weight(1f), Arrangement.spacedBy(3.dp)) {
                    Text(c.name, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    val line = listOfNotNull(from, on?.title).joinToString("   ")
                    // The guide arrives after the name, so its space is held from the start and nothing moves.
                    Text(line.ifEmpty { " " }, color = Muted, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall)
                    if (on != null) Bar((now - on.start).toFloat() / (on.stop - on.start), Live, Modifier.fillMaxWidth())
                    else Spacer(Modifier.height(4.dp))
                }
            }
        }
        FocusCard({ graph.store.toggleChannel(c.id) }, shape = RoundedCornerShape(24.dp), color = Ink) {
            Icon(
                if (favourite) Icons.Filled.Star else Icons.Filled.StarBorder,
                if (favourite) "Remove ${c.name} from favourites" else "Add ${c.name} to favourites",
                Modifier.padding(12.dp).size(22.dp), if (favourite) Live else Muted,
            )
        }
    }
}
/** Waits a moment first, so fast scrolling doesn't request a guide for every row that passes. */
@Composable
fun rememberGuide(c: Channel): List<Program> = produceState(emptyList<Program>(), c.id) {
    value = emptyList()
    delay(350)
    while (true) {
        value = graph.iptv.guide(c)
        delay(60_000)
    }
}.value

@Composable
fun ChannelLogo(c: Channel, modifier: Modifier) = Box(modifier, Alignment.Center) {
    if (c.logo != null) AsyncImage(c.logo, null, Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
    else Text(c.name.take(3).uppercase(), color = Muted, fontWeight = FontWeight.Bold)
}

@Composable
fun Schedule(c: Channel, count: Int) {
    val guide = rememberGuide(c)
    val time = DateFormat.getTimeFormat(LocalContext.current)
    val now = System.currentTimeMillis()
    Text(c.name, fontWeight = FontWeight.SemiBold, maxLines = 2)
    if (guide.isEmpty()) Text("No guide for this channel.", color = Muted, style = MaterialTheme.typography.bodySmall)
    guide.take(count).forEach { p ->
        Column {
            Text(if (p.isOn(now)) "Now" else time.format(Date(p.start)), color = if (p.isOn(now)) Live else Muted, style = MaterialTheme.typography.labelMedium)
            Text(p.title, maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium)
        }
    }
}
