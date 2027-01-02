package app.tandem.player.ui

import app.tandem.player.data.StartLive
import app.tandem.player.data.GuideStart
import app.tandem.player.data.AppState
import app.tandem.player.data.YOUTUBE_GROUP
import app.tandem.player.data.FAVOURITES_GROUP
import app.tandem.player.data.ALL_GROUP
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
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
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.tandem.player.iptv.cardName
import app.tandem.player.data.IptvPlaylist
import app.tandem.player.graph
import app.tandem.player.iptv.Channel
import app.tandem.player.iptv.LiveState
import app.tandem.player.iptv.Program
import app.tandem.player.iptv.YOUTUBE
import app.tandem.player.iptv.channel
import java.util.Date
import kotlinx.coroutines.delay

internal fun groupLabel(g: String, p: IptvPlaylist) = when (g) { ALL_GROUP -> "All channels"; FAVOURITES_GROUP -> "Favourites"; YOUTUBE_GROUP -> "YouTube"; else -> p.groupName(g) }

/** The channel watched last, with the list it would be found in. Null while that isn't loaded. */
internal fun lastPlayer(state: AppState, lives: Map<String, LiveState>): Screen.LivePlayer? {
    val id = state.recent.firstOrNull() ?: return null
    val channel = lives.channel(id) ?: return null
    val playlist = state.playlists.firstOrNull { it.id == channel.playlist }
    val list = when {
        id in state.channels -> state.channels.mapNotNull(lives::channel)
        else -> (lives[channel.playlist] as? LiveState.Ready)?.channels.orEmpty()
            .filter { it.group == channel.group && it.id !in playlist?.hiddenChannels.orEmpty() }
    }
    val at = list.indexOfFirst { it.id == id }
    return if (at < 0) Screen.LivePlayer(listOf(channel), 0) else Screen.LivePlayer(list, at)
}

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

@OptIn(ExperimentalComposeUiApi::class)
@Composable
private fun Channels(nav: Nav, playlist: IptvPlaylist, live: LiveState.Ready) {
    val store by graph.store.state.collectAsState()
    val lives by graph.iptv.state.collectAsState()
    val wide = LocalUiMode.current.wide
    var picked by rememberSaveable {
        val usual = if (playlist.showFavourites && store.channels.any { it in live.byId }) FAVOURITES_GROUP else ALL_GROUP
        mutableStateOf(when (store.guideStart) {
            GuideStart.FAVOURITES -> usual
            GuideStart.ALL -> ALL_GROUP
            GuideStart.LAST -> store.lastGroup.ifEmpty { usual }
        })
    }
    val youtube = (lives[YOUTUBE] as? LiveState.Ready)?.channels.orEmpty()
    val own = remember(live, playlist.hidden, playlist.hiddenChannels) {
        live.channels.filter { it.group !in playlist.hidden && it.id !in playlist.hiddenChannels }
    }
    // YouTube streams come first, so that up and down move between them and the service's channels.
    val all = remember(own, youtube) { youtube + own }
    // A group whose channels are all hidden goes too.
    val groups = remember(own, youtube.isEmpty(), playlist) {
        val used = own.mapTo(HashSet()) { it.group }
        playlist.groupList(playlist.visible(live.groups).filter { it in used }, youtube.isNotEmpty())
    }
    val group = picked.takeIf { it in groups } ?: ALL_GROUP.takeIf { it in groups } ?: groups.firstOrNull() ?: ALL_GROUP
    // Favourites are read when the list opens, so un-starring one doesn't make it vanish mid-browse.
    val channels = remember(all, group) {
        when {
            group == ALL_GROUP -> all
            group == FAVOURITES_GROUP -> graph.store.state.value.channels.mapNotNull(lives::channel)
            group == YOUTUBE_GROUP -> youtube
            else -> own.filter { it.group == group }
        }
    }
    var focused by remember { mutableStateOf<Channel?>(null) }
    // A TV puts the groups away once focus has moved on to the channels.
    val tv = LocalUiMode.current.isTv
    var groupsOpen by rememberSaveable { mutableStateOf(true) }
    var chosenNow by remember { mutableStateOf(0) }
    val listState = rememberLazyListState()
    val groupState = rememberLazyListState()
    val firstChannel = remember { FocusRequester() }
    val currentGroup = remember { FocusRequester() }
    val groupColumn = remember { FocusRequester() }
    /** The group last chosen, or the column it's in if it has been scrolled out of sight. */
    fun backToGroups() = if (groupState.layoutInfo.visibleItemsInfo.any { it.index == groups.indexOf(group) + 1 }) currentGroup else groupColumn
    var inGroups by remember { mutableStateOf(false) }
    var groupsAsked by remember { mutableStateOf(0) }
    val focusManager = LocalFocusManager.current
    /** Opens the groups first and then moves to them, as a column that is still shut may not take the remote. */
    fun showGroups() {
        groupsOpen = true
        groupsAsked++
    }
    LaunchedEffect(groupsAsked) {
        if (groupsAsked == 0) return@LaunchedEffect
        repeat(20) { frame ->
            withFrameNanos { }
            if (inGroups) return@LaunchedEffect
            runCatching { backToGroups().requestFocus() }
            // Should neither of those take it, step across to the column as the Left button would.
            if (!inGroups && frame > 2) focusManager.moveFocus(FocusDirection.Left)
        }
    }
    /** The group whose choices are up, and the one being renamed. */
    var menuFor by remember { mutableStateOf<String?>(null) }
    var renaming by remember { mutableStateOf<String?>(null) }
    fun change(edit: (IptvPlaylist) -> IptvPlaylist) = graph.store.updatePlaylist(playlist.id, edit)
    menuFor?.let { g ->
        fun close() {
            menuFor = null
            showGroups()
        }
        val choices: List<Pair<String, () -> Unit>> = when (g) {
            FAVOURITES_GROUP -> listOf("Reorder channels" to { menuFor = null; nav.open(Screen.ChannelOrder) })
            ALL_GROUP -> listOf("Hide group" to { change { it.copy(showAll = false) }; close() })
            else -> listOf(
                "Hide group" to { change { it.copy(hidden = it.hidden + g) }; close() },
                "Rename group" to { menuFor = null; renaming = g },
            )
        }
        GuideMenu(groupLabel(g, playlist), choices, ::close)
    }
    renaming?.let { g ->
        RenameDialog("Rename group", g, playlist.groupName(g), { name ->
            change { it.copy(groupNames = if (name == null) it.groupNames - g else it.groupNames + (g to name)) }
        }) {
            renaming = null
            showGroups()
        }
    }
    // Back from the channels brings the groups out before the tabs.
    BackHandler(tv && wide && !groupsOpen && !nav.railOpen) { showGroups() }
    LaunchedEffect(chosenNow) {
        if (chosenNow == 0) return@LaunchedEffect
        listState.scrollToItem(0)
        repeat(30) {
            withFrameNanos { }
            if (!groupsOpen) return@LaunchedEffect
            runCatching { firstChannel.requestFocus() }
        }
    }

    val list: @Composable (Modifier) -> Unit = { modifier ->
        LazyColumn(modifier, listState, contentPadding = PaddingValues(12.dp, 8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            if (group == FAVOURITES_GROUP && channels.size > 1) item { Row { ActionButton("Reorder", { nav.open(Screen.ChannelOrder) }, icon = Icons.Filled.SwapVert) } }
            if (channels.isEmpty()) item {
                Notice(
                    if (group == FAVOURITES_GROUP) "No favourites yet" else "Nothing to show",
                    if (group == FAVOURITES_GROUP) "Use the star beside a channel to keep it here." else "Choose Edit groups to show some channels again.",
                )
            }
            itemsIndexed(channels, key = { _, c -> c.id }) { i, c ->
                val from = if (group == FAVOURITES_GROUP && store.playlists.size > 1) store.playlists.firstOrNull { it.id == c.playlist }?.name else null
                ChannelRow(c, c.id in store.channels, i == 0, { focused = c }, from, if (i == 0) Modifier.focusRequester(firstChannel) else Modifier) { nav.open(Screen.LivePlayer(channels, i)) }
            }
        }
    }

    val groupsPane: @Composable () -> Unit = {
        val width = if (!tv || groupsOpen) 190.dp else 0.dp
        // Put away just off the left edge, where pressing Left still finds it, and on the group last chosen.
        Box(
            Modifier.width(width).fillMaxHeight().focusRequester(groupColumn)
                .onFocusChanged {
                    inGroups = it.hasFocus
                    if (it.hasFocus) groupsOpen = true
                }
                .focusProperties {
                    enter = {
                        if (groupState.layoutInfo.visibleItemsInfo.any { it.index == groups.indexOf(group) + 1 }) currentGroup else FocusRequester.Default
                    }
                }
                .focusGroup(),
        ) {
        Box(Modifier.wrapContentWidth(Alignment.End, unbounded = true).width(190.dp).alpha(width / 190.dp)) {
        LazyColumn(
            Modifier.fillMaxSize(), groupState, contentPadding = PaddingValues(4.dp, 8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            item {
                FocusCard({ nav.open(Screen.Groups(playlist.id)) }, Modifier.fillMaxWidth(), color = Ink, focusKey = "groups", grow = false) {
                    Row(Modifier.padding(12.dp, 10.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
                        Icon(Icons.Filled.Tune, null, Modifier.size(18.dp), Muted)
                        Text("Edit groups", color = Muted, maxLines = 1)
                    }
                }
            }
            items(groups) { g ->
                FocusCard({
                    picked = g
                    if (tv) {
                        chosenNow++
                        graph.store.update { it.copy(lastGroup = g) }
                    }
                }, (if (g == group) Modifier.focusRequester(currentGroup) else Modifier).fillMaxWidth(), color = if (g == group) Live.copy(alpha = 0.25f) else Ink, focusKey = "group:$g", grow = false, onLongClick = if (tv && g != YOUTUBE_GROUP) ({ menuFor = g }) else null) {
                    Text(groupLabel(g, playlist), Modifier.padding(12.dp, 10.dp), maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
        }
        }
    }

    // With nothing playing, the last channel starts in the guide's preview, if that's wanted.
    LaunchedEffect(Unit) {
        val saved = graph.store.state.value
        if (!tv || saved.startLive != StartLive.LIVE_TAB || nav.mini != null || nav.stack.isNotEmpty()) return@LaunchedEffect
        lastPlayer(saved, lives)?.takeIf { !it.youtube }?.let(nav::preview)
    }

    if (tv) {
        val empty = if (group == FAVOURITES_GROUP) "No favourites yet. Hold OK on a channel to add one." else "Nothing to show. Choose Edit groups to show some channels again."
        GuideGrid(nav, channels, group, empty, listState, firstChannel, { groupsOpen = false }, groupsPane) { showGroups() }
    } else if (wide) Row(Modifier.fillMaxSize()) {
        groupsPane()
        Row(
            Modifier.weight(1f).fillMaxHeight()
                .onFocusChanged { if (it.hasFocus) groupsOpen = false }
                // Left leads to the groups, not past them to the tabs hidden in the same place.
                .focusProperties { exit = { if (tv && it == FocusDirection.Left) backToGroups() else FocusRequester.Default } }
                .focusGroup(),
        ) {
        list(Modifier.weight(1f).fillMaxHeight())
        if (LocalConfiguration.current.screenWidthDp >= 900) Column(Modifier.width(230.dp).padding(8.dp), Arrangement.spacedBy(12.dp)) {
            focused?.let { Schedule(lives.channel(it.id) ?: it, 6) }
        }
        }
    } else Column(Modifier.fillMaxSize()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            LazyRow(Modifier.weight(1f), contentPadding = PaddingValues(12.dp, 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(groups) { g -> Chip(groupLabel(g, playlist), g == group, Live) { picked = g } }
            }
            IconAction(Icons.Filled.Tune, "Edit groups") { nav.open(Screen.Groups(playlist.id)) }
        }
        list(Modifier.weight(1f))
    }
}

/** [from] names the service, for lists that mix several. */
@Composable
fun ChannelRow(
    c: Channel, favourite: Boolean, initial: Boolean, onFocus: () -> Unit, from: String? = null,
    modifier: Modifier = Modifier, onClick: () -> Unit,
) {
    val tv = LocalUiMode.current.isTv
    val guide = rememberGuide(c)
    val now = System.currentTimeMillis()
    val on = guide.firstOrNull { it.isOn(now) }
    var menu by remember { mutableStateOf(false) }
    var icon by remember { mutableStateOf(false) }
    if (menu) ChoiceMenu(c.name, listOf(Choice("Change icon") { icon = true })) { menu = false }
    if (icon) ChannelIconDialog(c) { icon = false }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        FocusCard(onClick, modifier.weight(1f), focusKey = "ch:${c.id}", initial = initial, grow = false, onFocus = onFocus,
            // YouTube streams aren't in a playlist to keep the choice in.
            onLongClick = if (c.playlist == YOUTUBE) null else ({ menu = true })) {
            Row(Modifier.padding(10.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                ChannelLogo(c, Modifier.size(56.dp, 40.dp))
                Column(Modifier.weight(1f), Arrangement.spacedBy(3.dp)) {
                    // A TV's cards are wide, and event channels can still need a second line.
                    Text(c.cardName, fontWeight = FontWeight.SemiBold, maxLines = if (c.maker != null) 3 else if (tv) 2 else 1, overflow = TextOverflow.Ellipsis)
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
/**
 * A moment is waited first in lists, so fast scrolling doesn't request a guide for every row that passes.
 * What is already known shows straight away.
 */
@Composable
fun rememberGuide(c: Channel, wait: Long = 350): List<Program> {
    var guide by remember(c.id) { mutableStateOf(graph.iptv.cachedGuide(c)) }
    LaunchedEffect(c.id) {
        if (guide.isEmpty()) delay(wait)
        while (true) {
            guide = graph.iptv.guide(c)
            delay(60_000)
        }
    }
    return guide
}



@Composable
fun Schedule(c: Channel, count: Int) {
    val guide = rememberGuide(c)
    val time = rememberTimeFormat()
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
