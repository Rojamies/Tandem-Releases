package app.tandem.player.ui

import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.SwapVert
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import app.tandem.player.data.TitleSort
import app.tandem.player.data.sorted
import app.tandem.player.graph
import app.tandem.player.iptv.LiveState
import app.tandem.player.iptv.channel
import app.tandem.player.iptv.offlineYouTube

private enum class Kind(val label: String) { MOVIES("Movies"), SHOWS("TV shows"), CHANNELS("TV channels") }

/** Everything marked as a favourite. */
@Composable
fun LibraryScreen(nav: Nav) {
    val state by graph.store.state.collectAsState()
    val lives by graph.iptv.state.collectAsState()
    var kind by rememberSaveable { mutableStateOf(Kind.MOVIES) }
    val titles = state.sorted(state.titles.filter { (it.type == "movie") == (kind == Kind.MOVIES) }, state.titleSort)
    var sorting by remember { mutableStateOf(false) }
    // YouTube favourites stay listed between streams; only those on now can be played.
    val favourites = remember(state.channels, lives, state.youtubeChannels) {
        state.channels.mapNotNull { lives.channel(it) ?: offlineYouTube(it, state.youtubeChannels) }
    }
    val channels = favourites.filter { it.url.isNotEmpty() }
    val context = LocalContext.current

    LazyVerticalGrid(
        if (kind == Kind.CHANNELS) GridCells.Adaptive(if (LocalUiMode.current.isTv) 420.dp else 320.dp)
        else GridCells.Adaptive(if (LocalUiMode.current.wide) 124.dp * posterScale() else 104.dp),
        Modifier.fillMaxSize().swipeTabs(Kind.entries, kind) { kind = it }, contentPadding = PaddingValues(16.dp),
        horizontalArrangement = Arrangement.spacedBy(14.dp), verticalArrangement = Arrangement.spacedBy(if (kind == Kind.CHANNELS) 6.dp else 14.dp),
    ) {
        item(span = { GridItemSpan(maxLineSpan) }) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Kind.entries.forEach { k -> Chip(k.label, k == kind, if (k == Kind.CHANNELS) Live else OnDemand) { kind = k } }
            }
        }
        if (kind == Kind.CHANNELS) {
            if (favourites.size > 1) item(span = { GridItemSpan(maxLineSpan) }) {
                Row { ActionButton("Reorder", { nav.open(Screen.ChannelOrder) }, icon = Icons.Filled.SwapVert) }
            }
            if (favourites.isEmpty()) item(span = { GridItemSpan(maxLineSpan) }) {
                when {
                    state.channels.isEmpty() -> Notice("No favourite channels yet", "In Live TV, use the star beside a channel to keep it here.", Modifier.fillMaxWidth())
                    lives.values.any { it is LiveState.Loading } -> Busy("Loading channels…", Modifier.fillMaxWidth())
                    else -> Notice("Your favourite channels didn't load", "Check your IPTV services in Settings.", Modifier.fillMaxWidth())
                }
            }
            itemsIndexed(favourites, key = { _, c -> c.id }) { i, c ->
                val off = c.url.isEmpty()
                val from = if (off) "Not live" else state.playlists.takeIf { it.size > 1 }?.firstOrNull { it.id == c.playlist }?.name
                ChannelRow(c, true, i == 0, {}, from) {
                    if (off) Toast.makeText(context, "${c.name} isn't live right now.", Toast.LENGTH_SHORT).show()
                    else nav.open(Screen.LivePlayer(channels, channels.indexOfFirst { it.id == c.id }))
                }
            }
        } else {
            if (titles.isEmpty()) item(span = { GridItemSpan(maxLineSpan) }) {
                Notice(
                    if (kind == Kind.MOVIES) "No favourite movies yet" else "No favourite shows yet",
                    "Open a title and choose Add to favourites to keep it here.", Modifier.fillMaxWidth(),
                )
            }
            if (titles.size > 1) item(span = { GridItemSpan(maxLineSpan) }) {
                Row { ActionButton("Sort: ${state.titleSort.label}", { sorting = true }, icon = Icons.Filled.SwapVert, focusKey = "sort") }
            }
            items(titles, key = { it.type + it.id }) { t ->
                TitlePoster(t.id, t.type, t.name, t.year, t.poster, "title:${t.id}", { nav.open(Screen.Details(t.type, t.id)) })
            }
        }
    }
    if (sorting) ChoiceMenu(
        "Sort favourites",
        TitleSort.entries.map { sort ->
            Choice(if (sort == state.titleSort) "✓ ${sort.label}" else sort.label) { graph.store.update { it.copy(titleSort = sort) } }
        },
    ) { sorting = false }
}
