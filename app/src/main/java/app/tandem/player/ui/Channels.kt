package app.tandem.player.ui

import androidx.compose.material.icons.filled.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Edit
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
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.unit.dp
import app.tandem.player.data.IptvPlaylist
import app.tandem.player.graph
import app.tandem.player.iptv.Channel
import app.tandem.player.iptv.LiveState

/** Shows, hides and renames the channels of one group. */
@Composable
fun GroupChannelsScreen(playlistId: String, group: String) {
    val state by graph.store.state.collectAsState()
    val lives by graph.iptv.state.collectAsState()
    val p = state.playlists.firstOrNull { it.id == playlistId } ?: return
    val live = lives[playlistId] as? LiveState.Ready ?: return Busy("Loading channels…", Modifier.fillMaxWidth())
    val channels = remember(live, group) { live.channels.filter { it.group == group } }
    var renaming by remember { mutableStateOf<Channel?>(null) }
    var iconFor by remember { mutableStateOf<Channel?>(null) }
    fun change(edit: (IptvPlaylist) -> IptvPlaylist) = graph.store.updatePlaylist(playlistId, edit)

    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        item {
            Column(Modifier.padding(bottom = 8.dp), Arrangement.spacedBy(10.dp)) {
                Heading("Channels in ${p.groupName(group)}")
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ActionButton("Show all", { change { it.copy(hiddenChannels = it.hiddenChannels - channels.map(Channel::id).toSet()) } })
                    ActionButton("Hide all", { change { it.copy(hiddenChannels = it.hiddenChannels + channels.map(Channel::id)) } })
                }
                Text("Select a channel to show or hide it. ${channels.count { it.id !in p.hiddenChannels }} of ${channels.size} are shown. Favourites stay.", color = Muted, style = MaterialTheme.typography.bodySmall)
                if (group in p.hidden) Text("This group is hidden. Show the group to see its channels in Live TV.", color = Live, style = MaterialTheme.typography.bodySmall)
            }
        }
        itemsIndexed(channels, key = { _, c -> c.id }) { i, c ->
            val off = c.id in p.hiddenChannels
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                FocusCard(
                    { change { it.copy(hiddenChannels = if (off) it.hiddenChannels - c.id else it.hiddenChannels + c.id) } },
                    Modifier.weight(1f), color = if (off) Ink else Panel, focusKey = "channel:${c.id}", initial = i == 0, grow = false,
                ) { ShownRow(c.name, !off, Live) }
                IconAction(Icons.Filled.Image, "Change the icon of ${c.name}", focusKey = "icon:${c.id}") { iconFor = c }
                IconAction(Icons.Filled.Edit, "Rename ${c.name}", focusKey = "rename:${c.id}") { renaming = c }
            }
        }
    }
    iconFor?.let { c -> ChannelIconDialog(c) { iconFor = null } }
    renaming?.let { c ->
        RenameDialog("Rename channel", state.nameTrims.clean(c.listed), c.name, { name ->
            change { it.copy(channelNames = if (name == null) it.channelNames - c.id else it.channelNames + (c.id to name)) }
        }) { renaming = null }
    }
}

/** [onSave] gets null to go back to the [original] name. */
@Composable
fun RenameDialog(title: String, original: String, current: String, onSave: (String?) -> Unit, onClose: () -> Unit) {
    var text by remember { mutableStateOf(current) }
    fun save(name: String?) {
        onSave(name?.trim()?.takeIf { it.isNotEmpty() && it != original })
        onClose()
    }
    AppDialog(
        onDismissRequest = onClose,
        title = { Text(title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("From the service: $original", color = Muted, style = MaterialTheme.typography.bodySmall)
                Field(text, { text = it }, "Name", Modifier.focusRequester(rememberFocus()), onDone = {})
                if (current != original) ActionButton("Reset to original", { save(null) })
            }
        },
        confirmButton = { ActionButton("Save", { save(text) }) },
        dismissButton = { ActionButton("Cancel", onClose) },
    )
}
