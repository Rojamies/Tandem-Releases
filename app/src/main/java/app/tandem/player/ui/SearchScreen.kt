package app.tandem.player.ui

import java.util.Date
import kotlinx.coroutines.withContext
import kotlinx.coroutines.Dispatchers
import androidx.compose.runtime.produceState
import app.tandem.player.iptv.findShowings
import app.tandem.player.iptv.Showing
import android.content.ActivityNotFoundException
import android.content.Intent
import android.speech.RecognizerIntent
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.tandem.player.iptv.cardName
import app.tandem.player.addons.Addon
import app.tandem.player.addons.AddonClient
import app.tandem.player.addons.Catalog
import app.tandem.player.addons.MetaPreview
import app.tandem.player.graph
import app.tandem.player.iptv.Channel
import app.tandem.player.iptv.LiveState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay

/** The films or shows found so far. */
class Found {
    var items by mutableStateOf<List<MetaPreview>>(emptyList())
    var loading by mutableStateOf(false)
    var failed by mutableStateOf(false)
}

/** What's being searched for, kept while the person looks at a result and comes back. */
class SearchState {
    /** What's in the box. */
    var typed by mutableStateOf("")
    /** What was last searched for. */
    var query by mutableStateOf("")
    val movies = Found()
    val shows = Found()
    /** What [movies] and [shows] are complete for. */
    var done: Any? = null
}

private suspend fun search(found: Found, addons: List<Addon>, type: String, query: String) = coroutineScope {
    val catalogs: List<Pair<Addon, Catalog>> =
        addons.flatMap { a -> a.catalogs.filter { it.type == type && it.searchable && !it.unusable }.map { a to it } }
    // What was found for fewer letters stays up until the new answers arrive.
    var all = emptyList<MetaPreview>()
    found.failed = false
    found.loading = true
    // All asked at once, and listed in the person's add-on order.
    val answers = catalogs.map { (a, c) ->
        async {
            try {
                AddonClient.catalog(a, c, search = query)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                null
            }
        }
    }
    val seen = HashSet<String>()
    var failures = 0
    for (answer in answers) {
        val some = answer.await()
        if (some == null) failures++
        else {
            all = all + some.filter { m ->
                // Two add-ons may know one title by different ids, so the name and year are compared too.
                val newId = seen.add("id:${m.id}")
                val newName = m.year == null || seen.add("name:${m.name.lowercase()}|${m.year}")
                newId && newName
            }
            found.items = all
        }
    }
    found.items = all
    found.failed = catalogs.isNotEmpty() && failures == catalogs.size
    found.loading = false
}

@Composable
fun SearchScreen(nav: Nav) {
    val s = nav.search
    val state by graph.store.state.collectAsState()
    val lives by graph.iptv.state.collectAsState()
    val addons by graph.addons.addons.collectAsState()
    val tv = LocalUiMode.current.isTv
    val context = LocalContext.current
    val box = remember { FocusRequester() }

    /** Searches straight away, and remembers it. */
    fun submit(text: String) {
        s.typed = text
        s.query = text.trim()
        graph.store.noteSearch(text)
    }
    // Searches by itself as the person types, once there is the briefest gap.
    LaunchedEffect(s.typed) {
        val t = s.typed.trim()
        if (t == s.query) return@LaunchedEffect
        if (t.isEmpty()) s.query = "" else if (t.length >= 2) {
            delay(250)
            s.query = t
        }
    }
    LaunchedEffect(s.query, addons) {
        val wanted = s.query to addons
        if (s.query.isEmpty()) {
            s.movies.items = emptyList()
            s.shows.items = emptyList()
            s.done = null
            return@LaunchedEffect
        }
        if (s.done == wanted) return@LaunchedEffect
        s.done = null
        coroutineScope {
            async { search(s.movies, addons, "movie", s.query) }
            async { search(s.shows, addons, "series", s.query) }
        }
        s.done = wanted
    }

    val channels = remember(s.query, lives, state.playlists) {
        if (s.query.isEmpty()) emptyList() else state.playlists.flatMap { p ->
            (lives[p.id] as? LiveState.Ready)?.channels.orEmpty().filter {
                it.group !in p.hidden && it.id !in p.hiddenChannels &&
                    (it.name.contains(s.query, true) || it.listed.contains(s.query, true))
            }
        }
    }
    // Programmes: what is on now or soon that matches, which takes the whole of each service's guide.
    val fullGuide by graph.iptv.fullGuide.collectAsState()
    LaunchedEffect(s.query.length >= 2, lives) { if (s.query.length >= 2) graph.iptv.loadFullGuides() }
    val showings by produceState(emptyList<Showing>(), s.query, lives, state.playlists, fullGuide) {
        value = if (s.query.length < 2) emptyList() else withContext(Dispatchers.Default) {
            val visible = state.playlists.flatMap { p ->
                (lives[p.id] as? LiveState.Ready)?.channels.orEmpty().filter { it.group !in p.hidden && it.id !in p.hiddenChannels }
            }
            findShowings(visible, s.query, System.currentTimeMillis(), graph.iptv::searchListings)
        }
    }
    val time = rememberTimeFormat()
    val loadingChannels = state.playlists.any { lives[it.id].let { l -> l == null || l is LiveState.Loading } }

    val recognise = remember {
        Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
    }
    val canListen = remember { recognise.resolveActivity(context.packageManager) != null }
    // The system's own voice screen listens, so Tandem never needs the microphone itself.
    val voice = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        result.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()?.let(::submit)
    }

    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(vertical = 16.dp), verticalArrangement = Arrangement.spacedBy(18.dp)) {
        item("box") {
            Row(Modifier.padding(horizontal = 16.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
                Box(Modifier.weight(1f)) {
                    Field(s.typed, { s.typed = it }, "Search channels, programmes, movies and shows", Modifier.focusRequester(box), search = true, onDone = { submit(s.typed) })
                }
                if (tv && state.voiceSearch && canListen) IconAction(Icons.Filled.Mic, "Voice search", focusKey = "voice") {
                    try {
                        voice.launch(recognise)
                    } catch (e: ActivityNotFoundException) {
                        Toast.makeText(context, "Voice search isn't available on this TV.", Toast.LENGTH_SHORT).show()
                    }
                }
                if (s.typed.isNotEmpty()) IconAction(Icons.Filled.Close, "Clear the search box", focusKey = "clear-box") {
                    s.typed = ""
                    s.query = ""
                    runCatching { box.requestFocus() }
                }
            }
        }
        if (s.query.isEmpty()) {
            if (state.searches.isNotEmpty()) {
                item("recent-title") {
                    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                        Heading("Recent searches")
                        ActionButton("Clear all", { graph.store.clearSearches(); runCatching { box.requestFocus() } })
                    }
                }
                items(state.searches, key = { "recent:$it" }) { q ->
                    Row(Modifier.padding(horizontal = 16.dp), Arrangement.spacedBy(6.dp), Alignment.CenterVertically) {
                        FocusCard({ submit(q); runCatching { box.requestFocus() } }, Modifier.weight(1f), focusKey = "recent:$q", grow = false) {
                            Row(Modifier.padding(12.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                                Icon(Icons.Filled.History, null, tint = Muted)
                                Text(q, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                        IconAction(Icons.Filled.Close, "Remove $q", focusKey = "forget:$q") {
                            graph.store.removeSearch(q)
                            runCatching { box.requestFocus() }
                        }
                    }
                }
            } else item("hint") {
                Text("Find a live channel, movie or TV show.", Modifier.fillMaxWidth().padding(24.dp), color = Muted, textAlign = TextAlign.Center)
            }
        } else {
            if (channels.isNotEmpty()) item("live") {
                ResultRow("Live TV") {
                    itemsIndexed(channels, key = { _, c -> c.id }) { i, c ->
                        val from = if (state.playlists.size > 1) state.playlists.firstOrNull { it.id == c.playlist }?.name else null
                        ChannelResult(c, c.id in state.channels, from) {
                            graph.store.noteSearch(s.query)
                            nav.open(Screen.LivePlayer(channels, i))
                        }
                    }
                }
            }
            if (showings.isNotEmpty()) item("programmes") {
                ResultRow("On TV") {
                    itemsIndexed(showings, key = { _, it -> it.channel.id }) { i, (c, p) ->
                        val whenOn = if (p.isOn(System.currentTimeMillis())) "Now" else time.format(Date(p.start))
                        ChannelResult(c, c.id in state.channels, null, "search/tv:${c.id}", "$whenOn · ${p.title}") {
                            graph.store.noteSearch(s.query)
                            nav.open(Screen.LivePlayer(showings.map { it.channel }, i))
                        }
                    }
                }
            }
            if (fullGuide.loading || fullGuide.failed) item("guide") {
                Text(
                    if (fullGuide.loading) "Loading your TV guide. More may appear under On TV."
                    else "Your provider's full guide couldn't be loaded, so only channels you've browsed are searched by programme.",
                    Modifier.padding(horizontal = 16.dp), color = Muted, style = MaterialTheme.typography.bodySmall,
                )
            }
            titles(nav, "Movies", "movies", s.movies)
            titles(nav, "TV shows", "shows", s.shows)
            val loading = loadingChannels || s.movies.loading || s.shows.loading
            if (loading) item("loading") { Busy(modifier = Modifier.fillMaxWidth()) }
            else if (s.movies.failed || s.shows.failed) item("failed") {
                Notice("Some results didn't load", "Check your connection, then search again.", Modifier.fillMaxWidth()) {
                    ActionButton("Try again", { val q = s.query; s.done = null; s.query = ""; s.typed = q; s.query = q })
                }
            }
            else if (channels.isEmpty() && showings.isEmpty() && !fullGuide.loading && s.movies.items.isEmpty() && s.shows.items.isEmpty()) item("none") {
                Notice("Nothing found", "Try fewer letters or a different spelling.", Modifier.fillMaxWidth())
            }
        }
    }
}

private fun androidx.compose.foundation.lazy.LazyListScope.titles(nav: Nav, title: String, row: String, found: Found) {
    if (found.items.isEmpty()) return
    item(row) {
        ResultRow(title) {
            items(found.items, key = { it.type + it.id }) { m ->
                TitlePoster(m.id, m.type, m.name, m.year, m.poster, "search/$row:${m.id}", {
                    graph.store.noteSearch(nav.search.query)
                    nav.open(Screen.Details(m.type, m.id))
                }, Modifier.width(130.dp * posterScale()))
            }
        }
    }
}

@Composable
private fun ResultRow(title: String, content: androidx.compose.foundation.lazy.LazyListScope.() -> Unit) = Column {
    Heading(title, Modifier.padding(horizontal = 16.dp))
    // Vertical room lets a focused card grow without being cut off.
    LazyRow(contentPadding = PaddingValues(16.dp, 12.dp), horizontalArrangement = Arrangement.spacedBy(14.dp), content = content)
}

/** Holding it adds or removes a favourite. */
@Composable
private fun ChannelResult(
    c: Channel, favourite: Boolean, from: String?, focusKey: String = "search/ch:${c.id}",
    /** In place of what is on, for a result found by its programme. */
    programme: String? = null, onClick: () -> Unit,
) {
    var menu by remember { mutableStateOf(false) }
    val guide = rememberGuide(c)
    val on = guide.firstOrNull { it.isOn(System.currentTimeMillis()) }
    FocusCard(onClick, Modifier.width(170.dp), focusKey = focusKey, onLongClick = { menu = true }) {
        Column(Modifier.fillMaxWidth().padding(12.dp), Arrangement.spacedBy(6.dp), Alignment.CenterHorizontally) {
            ChannelLogo(c, Modifier.height(48.dp).fillMaxWidth())
            Text(c.cardName, minLines = 2, maxLines = if (c.maker != null) 3 else 2, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center, style = MaterialTheme.typography.bodyMedium)
            // Held from the start, so nothing moves when the guide arrives.
            val line = programme ?: listOfNotNull(from, on?.title).joinToString("  ")
            Text(line.ifEmpty { " " }, color = Muted, minLines = if (programme != null) 2 else 1, maxLines = if (programme != null) 2 else 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall)
        }
    }
    if (menu) ChoiceMenu(c.name, listOf(
        Choice(if (favourite) "Remove from favourites" else "Add to favourites") { graph.store.toggleChannel(c.id) },
    )) { menu = false }
}
