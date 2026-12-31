package app.tandem.player.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.tandem.player.data.AppState
import app.tandem.player.data.IptvPlaylist
import app.tandem.player.data.friendly
import app.tandem.player.graph
import app.tandem.player.iptv.VOD_LANGUAGES
import app.tandem.player.iptv.VideoQuality
import app.tandem.player.iptv.VodFilter
import app.tandem.player.iptv.VodLibrary
import kotlinx.coroutines.CancellationException

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Wrap(content: @Composable () -> Unit) =
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) { content() }

@Composable
private fun Note(text: String) = Text(text, color = Muted, style = MaterialTheme.typography.bodySmall)

/** Which services add their films and shows to the streams, and what is kept out. */
@Composable
fun IptvVodSettings(nav: Nav, state: AppState) {
    val filter = state.vodFilter
    fun change(edit: (VodFilter) -> VodFilter) = graph.store.update { it.copy(vodFilter = edit(it.vodFilter)) }
    var word by rememberSaveable { mutableStateOf("") }

    Section("IPTV movies and shows", Live) {
        Note("When a service has the movie or episode, it's listed on an IPTV tab beside your add-ons' streams. Matches are more accurate with an Xtream login than with an M3U link.")
        if (state.playlists.isEmpty()) Note("Add a service under Settings, Live TV first.")
        state.playlists.forEach { p ->
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(p.name)
                Wrap {
                    Chip("On", p.vod, Live, focusKey = "vod-on:${p.id}") { graph.store.updatePlaylist(p.id) { it.copy(vod = true) } }
                    Chip("Off", !p.vod, Live, focusKey = "vod-off:${p.id}") {
                        graph.store.updatePlaylist(p.id) { it.copy(vod = false) }
                        graph.vod.forget(p.id)
                    }
                    if (p.vod) {
                        ActionButton("Movie groups", { nav.open(Screen.VodGroups(p.id, true)) }, focusKey = "movie-groups:${p.id}")
                        ActionButton("Show groups", { nav.open(Screen.VodGroups(p.id, false)) }, focusKey = "show-groups:${p.id}")
                    }
                }
            }
        }
    }
    if (state.playlists.none { it.vod }) return
    Section("IPTV video filter", Live) {
        Note("These only filter the IPTV tab, going by how the service labels each title and group.")
        Text("Quality shown")
        Wrap {
            VideoQuality.entries.forEach { q ->
                Chip(q.label, q !in filter.hiddenQualities, Live) {
                    change { it.copy(hiddenQualities = if (q in it.hiddenQualities) it.hiddenQualities - q else it.hiddenQualities + q) }
                }
            }
        }
        Text("Languages shown")
        Note("Titles that don't say their language always show. With none picked, every language does.")
        val kept = filter.languages ?: setOfNotNull(state.audioLanguage.code)
        Wrap {
            VOD_LANGUAGES.forEach { (code, label) ->
                Chip(label, code in kept, Live, focusKey = "vod-language:$code") {
                    change { it.copy(languages = if (code in kept) kept - code else kept + code) }
                }
            }
        }
        Text("Blocked words")
        Note("Anything with one of these words in its title or group is left out.")
        Field(word, { word = it }, "Word to block", onDone = {})
        ActionButton("Block word", {
            val new = word.trim()
            if (new.isNotEmpty() && filter.blocked.none { it.equals(new, true) }) change { it.copy(blocked = it.blocked + new) }
            word = ""
        })
        if (filter.blocked.isNotEmpty()) Wrap {
            filter.blocked.forEach { w ->
                Chip("$w  ✕", true, Live, focusKey = "blocked:$w") { change { it.copy(blocked = it.blocked - w) } }
            }
        }
    }
    Section("Streams open on", Live) {
        Wrap {
            Chip("Add-ons", !state.iptvFirst, Live, focusKey = "first:addons") { graph.store.update { it.copy(iptvFirst = false) } }
            Chip("IPTV", state.iptvFirst, Live, focusKey = "first:iptv") { graph.store.update { it.copy(iptvFirst = true) } }
        }
    }
}

/** Shows or hides a service's movie or show groups. */
@Composable
fun VodGroupsScreen(playlistId: String, movies: Boolean) {
    val state by graph.store.state.collectAsState()
    val p = state.playlists.firstOrNull { it.id == playlistId } ?: return
    var library by remember { mutableStateOf<VodLibrary?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    val noun = if (movies) "movie" else "show"
    LaunchedEffect(Unit) {
        try {
            library = graph.vod.library(p)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            error = e.friendly()
        }
    }
    val found = library ?: run {
        error?.let { Notice("The groups didn't load", it, Modifier.fillMaxWidth()) } ?: Busy("Loading ${noun}s…", Modifier.fillMaxWidth())
        return
    }
    val groups = if (movies) found.movieGroups else found.showGroups
    val counts = remember(found) { (if (movies) found.movies else found.shows).groupingBy { it.group }.eachCount() }
    val hidden = if (movies) p.hiddenMovieGroups else p.hiddenShowGroups
    fun hide(all: Set<String>) = graph.store.updatePlaylist(playlistId) { q: IptvPlaylist ->
        if (movies) q.copy(hiddenMovieGroups = all) else q.copy(hiddenShowGroups = all)
    }

    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        item {
            Column(Modifier.padding(bottom = 8.dp), Arrangement.spacedBy(10.dp)) {
                Heading("${if (movies) "Movie" else "Show"} groups in ${p.name}")
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ActionButton("Show all", { hide(emptySet()) }, initial = true)
                    ActionButton("Hide all", { hide(groups.toSet()) })
                }
                Note("Select a group to show or hide it. ${groups.count { it !in hidden }} of ${groups.size} are shown. Hidden ones never appear among the streams.")
                if (groups.isEmpty()) Note("This service lists no ${noun}s.")
            }
        }
        items(groups, key = { it }) { g ->
            val off = g in hidden
            FocusCard({ hide(if (off) hidden - g else hidden + g) }, Modifier.fillMaxWidth(), color = if (off) Ink else Panel, focusKey = "vod-group:$g", grow = false) {
                ShownRow(g, !off, Live) { Note("${counts[g] ?: 0}") }
            }
        }
    }
}
