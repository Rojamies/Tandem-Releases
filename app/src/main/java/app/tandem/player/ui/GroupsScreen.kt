package app.tandem.player.ui

import app.tandem.player.data.YOUTUBE_GROUP
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.tandem.player.addons.Addon
import app.tandem.player.data.GroupSort
import app.tandem.player.graph
import app.tandem.player.iptv.LiveState

/** Chooses which of a service's groups are listed, and in what order. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun GroupsScreen(nav: Nav, playlistId: String) {
    val state by graph.store.state.collectAsState()
    val lives by graph.iptv.state.collectAsState()
    val p = state.playlists.firstOrNull { it.id == playlistId } ?: return
    val live = lives[playlistId]
    if (live !is LiveState.Ready) {
        if (live is LiveState.Failed) Notice("The groups didn't load", live.message, Modifier.fillMaxWidth()) else Busy("Loading channels…", Modifier.fillMaxWidth())
        return
    }
    val counts = remember(live) { live.channels.groupingBy { it.group }.eachCount() }
    val groups = remember(live, p.sort, p.manual, p.groupNames) { p.arrange(live.groups) }
    var renaming by remember { mutableStateOf<String?>(null) }
    fun change(edit: (app.tandem.player.data.IptvPlaylist) -> app.tandem.player.data.IptvPlaylist) = graph.store.updatePlaylist(playlistId, edit)

    ReorderList(
        nav, groups, { it }, p.sort == GroupSort.MANUAL, { order -> change { it.copy(manual = order) } },
        header = {
            Column(Modifier.padding(bottom = 8.dp), Arrangement.spacedBy(10.dp)) {
                Heading("Groups in ${p.name}")
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    GroupSort.entries.forEach { s ->
                        // Manual starts from the order on screen, so there's something sensible to adjust.
                        Chip(s.label, p.sort == s, Live) { if (p.sort != s) change { it.copy(sort = s, manual = if (s == GroupSort.MANUAL && it.manual.isEmpty()) groups else it.manual) } }
                    }
                }
                // The groups that Live TV adds to the service's own.
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Chip("Favourites: " + if (p.showFavourites) "shown" else "hidden", p.showFavourites, Live) { change { it.copy(showFavourites = !it.showFavourites) } }
                    Chip("All channels: " + if (p.showAll) "shown" else "hidden", p.showAll, Live) { change { it.copy(showAll = !it.showAll) } }
                }
                if (state.youtube.isNotEmpty() || state.youtubeChannels.isNotEmpty()) {
                    val service = p.visible(live.groups)
                    val list = p.groupList(service, true)
                    val at = list.indexOf(YOUTUBE_GROUP)
                    Text("YouTube group: " + if (at == 0) "first in the list" else "below ${groupLabel(list[at - 1], p)}", style = MaterialTheme.typography.bodyMedium)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        ActionButton("Move up", { change { it.moveYouTube(service, -1) } })
                        ActionButton("Move down", { change { it.moveYouTube(service, 1) } })
                        ActionButton("To bottom", { change { it.copy(youtubeAt = Int.MAX_VALUE) } })
                    }
                }
                if (p.sort == GroupSort.MANUAL) MoveHint()
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    ActionButton("Show all", { change { it.copy(hidden = emptySet()) } })
                    ActionButton("Hide all", { change { it.copy(hidden = live.groups.toSet()) } })
                }
                Text("Select a group to show or hide it. ${groups.count { it !in p.hidden }} of ${groups.size} are shown. Favourites stay, even from hidden groups. The buttons beside a group open its channels, or rename it.", color = Muted, style = MaterialTheme.typography.bodySmall)
            }
        },
    ) { g ->
        val off = g in p.hidden
        FocusCard({ change { it.copy(hidden = if (off) it.hidden - g else it.hidden + g) } }, Modifier.weight(1f), color = if (off) Ink else Panel, focusKey = "group:$g", initial = g == groups.first(), grow = false) {
            ShownRow(p.groupName(g), !off, Live) { Text("${counts[g] ?: 0}", color = Muted, style = MaterialTheme.typography.bodySmall) }
        }
        IconAction(Icons.AutoMirrored.Filled.List, "Channels in ${p.groupName(g)}", focusKey = "channels:$g") { nav.open(Screen.GroupChannels(playlistId, g)) }
        IconAction(Icons.Filled.Edit, "Rename ${p.groupName(g)}", focusKey = "rename:$g") { renaming = g }
    }
    renaming?.let { g ->
        RenameDialog("Rename group", g, p.groupName(g), { name ->
            change { it.copy(groupNames = if (name == null) it.groupNames - g else it.groupNames + (g to name)) }
        }) { renaming = null }
    }
}

@Composable
internal fun ShownRow(name: String, shown: Boolean, accent: Color, end: @Composable () -> Unit = {}) =
    Row(Modifier.padding(14.dp, 11.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
        Icon(if (shown) Icons.Filled.Visibility else Icons.Filled.VisibilityOff, if (shown) "Shown" else "Hidden", Modifier.size(22.dp), if (shown) accent else Muted)
        Text(name, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.SemiBold, color = if (shown) Color.White else Muted)
        end()
    }

/** Chooses which of an add-on's catalogues get a row on Home. */
@Composable
fun HomeRowsScreen(url: String) {
    val state by graph.store.state.collectAsState()
    val addons by graph.addons.addons.collectAsState()
    val addon = addons.firstOrNull { it.url == url } ?: return
    val rows = addon.homeCatalogs
    val shown = addon.shownOnHome(state.offHome)
    fun change(edit: Addon.(Set<String>) -> Set<String>) = graph.store.update { it.copy(offHome = addon.edit(it.offHome)) }

    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        item {
            Column(Modifier.padding(bottom = 8.dp), Arrangement.spacedBy(10.dp)) {
                Heading("${addon.name} on Home")
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ActionButton("Show all", { change { showAllOnHome(it) } })
                    ActionButton("Hide all", { change { hideAllOnHome(it) } })
                }
                Text("Select a row to show or hide it. ${shown.size} of ${rows.size} are shown. Search still finds what's in hidden ones.", color = Muted, style = MaterialTheme.typography.bodySmall)
            }
        }
        items(rows, key = { addon.homeKey(it) }) { c ->
            val on = c in shown
            FocusCard({ change { toggleOnHome(it, c) } }, Modifier.fillMaxWidth(), color = if (on) Panel else Ink, focusKey = addon.homeKey(c), initial = c == rows.first(), grow = false) {
                ShownRow(addon.rowTitle(c), on, OnDemand)
            }
        }
    }
}
