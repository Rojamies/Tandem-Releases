package app.tandem.player.ui

import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.StarBorder
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.tandem.player.addons.posterFor
import app.tandem.player.iptv.cardName
import app.tandem.player.addons.Addon
import app.tandem.player.addons.AddonClient
import app.tandem.player.addons.AddonRepository
import app.tandem.player.addons.AddonStream
import app.tandem.player.addons.Catalog
import app.tandem.player.addons.Episode
import app.tandem.player.addons.Meta
import app.tandem.player.addons.MetaPreview
import app.tandem.player.data.SavedTitle
import app.tandem.player.data.WatchState
import app.tandem.player.data.friendly
import app.tandem.player.data.watch
import app.tandem.player.data.watchState
import app.tandem.player.graph
import app.tandem.player.iptv.channel
import coil.compose.AsyncImage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch

/** One scrolling list of titles, kept across screens so coming back doesn't reload it. */
class PagedTitles {
    val items = mutableStateListOf<MetaPreview>()
    var done by mutableStateOf(false)
    var loading by mutableStateOf(false)
    var error by mutableStateOf<String?>(null)

    suspend fun more(load: suspend (skip: Int) -> List<MetaPreview>) {
        if (loading || done) return
        loading = true
        error = null
        try {
            val known = items.mapTo(HashSet()) { it.type + it.id }
            val fresh = load(items.size).filter { known.add(it.type + it.id) }
            items += fresh
            if (fresh.isEmpty()) done = true
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            error = e.friendly()
        } finally {
            loading = false
        }
    }
}

/** A row on Home that an add-on fills. */
private class HomeRow(val addon: Addon, val catalog: Catalog) {
    val key = "home/" + addon.homeKey(catalog)
    val title = addon.rowTitle(catalog)
}

fun Addon.rowTitle(c: Catalog) = when {
    url != AddonRepository.CINEMETA -> c.name + when (c.type) { "movie" -> " · Movies"; "series" -> " · TV shows"; else -> "" }
    c.type == "movie" -> "Popular movies"
    else -> "Popular shows"
}

/** The chosen poster size, which only a TV offers. */
@Composable
fun posterScale(): Float {
    val size = graph.store.state.collectAsState().value.posterSize
    return if (LocalUiMode.current.isTv) size.scale else 1f
}

@Composable
fun HomeScreen(nav: Nav) {
    val state by graph.store.state.collectAsState()
    val lives by graph.iptv.state.collectAsState()
    val addons by graph.addons.addons.collectAsState()
    val candidates = remember(state.progress, state.marks, state.dismissed) { continueCandidates(state).take(30) }
    LaunchedEffect(candidates, state.marks, addons) {
        if (addons.isEmpty()) return@LaunchedEffect
        for (p in candidates.filter { it.finished }) {
            val meta = try {
                graph.addons.meta(p.type, p.metaId)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                continue
            }
            // A show that has had new episodes since it was finished loses its tick here.
            graph.store.tickShow(meta)
            val e = nextToWatch(meta, p.key, graph.store.state.value, today())
            if (e == null) nav.nextUp.remove(p.key) else nav.nextUp[p.key] = e
        }
    }
    // A partly watched video shows as it is; a finished episode makes way for the one after it.
    val watching = candidates.mapNotNull { p -> if (p.finished) nav.nextUp[p.key]?.let { p to it } else p to null }.take(20)
    val recent = remember(state.recent, lives) { state.recent.mapNotNull(lives::channel).take(5) }
    val actions = rememberActions()
    val rows = remember(addons, state.offHome) {
        addons.flatMap { a -> a.shownOnHome(state.offHome).map { HomeRow(a, it) } }
    }

    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(vertical = 16.dp), verticalArrangement = Arrangement.spacedBy(24.dp)) {
        item("update") {
            Column {
                Spacer(Modifier.height(1.dp))
                UpdateBanner()
            }
        }
        val needsAddon = state.addons.all { it == AddonRepository.CINEMETA }
        if (state.playlists.isEmpty() || needsAddon) item("setup") {
            Column(Modifier.padding(horizontal = 16.dp), Arrangement.spacedBy(12.dp)) {
                Heading("Finish setting up")
                if (LocalUiMode.current.isTv && !state.sync.paired) SetupCard("Copy from your phone", "Pair with Tandem on your phone instead of typing here", Color.White, Modifier.fillMaxWidth()) { nav.open(Screen.Pair) }
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    if (state.playlists.isEmpty()) SetupCard("Live TV", "Sign in to your IPTV provider", Live, Modifier.weight(1f)) { nav.open(Screen.IptvLogin(null)) }
                    if (needsAddon) SetupCard("Movies & TV", "Add a Stremio add-on for streams", OnDemand, Modifier.weight(1f)) { nav.openSettings(SettingsGroup.ON_DEMAND) }
                }
            }
        }
        if (watching.isNotEmpty()) item("watching") {
            TitleRow("Continue watching") {
                items(watching, key = { (p, _) -> p.metaId.ifEmpty { p.key } }) { (p, next) ->
                    var menu by remember { mutableStateOf(false) }
                    val key = next?.id ?: p.key
                    val subtitle = next?.label ?: p.subtitle
                    val watch = state.watch(key)
                    val episodeId = next?.id ?: p.key.takeIf { p.type != "movie" }
                    PosterCard(
                        p.title, if (next != null) "Next: $subtitle" else subtitle, posterFor(p.metaId, p.poster), "watch:${p.metaId.ifEmpty { p.key }}",
                        { actions.run("Getting your stream…") { resume(nav, p, episodeId) } }, Modifier.width(130.dp * posterScale()), watch.resume?.fraction, onLongClick = { menu = true },
                    )
                    val choices = listOf(
                        // Without the last stream, the list comes up.
                        Choice("Choose another stream") { actions.run("Opening…") { resume(nav, p.copy(source = null), episodeId) } },
                        Choice(if (p.type == "movie") "Movie details" else "All episodes") { nav.open(Screen.Details(p.type, p.metaId)) },
                    ) + watchChoices(watch, key) + Choice("Remove from Continue watching") { graph.store.dismiss(p) }
                    if (menu) ChoiceMenu(listOf(p.title, subtitle).filter { it.isNotEmpty() }.joinToString(" "), choices) { menu = false }
                }
            }
        }
        if (recent.isNotEmpty()) item("recent") {
            TitleRow("Recent channels") {
                items(recent, key = { it.id }) { c ->
                    var menu by remember { mutableStateOf(false) }
                    if (menu) ChoiceMenu(c.name, listOf(Choice("Remove from Recent channels") { graph.store.forgetRecent(c.id) })) { menu = false }
                    FocusCard({ nav.open(Screen.LivePlayer(recent, recent.indexOf(c))) }, Modifier.width(150.dp), focusKey = "recent:${c.id}", onLongClick = { menu = true }) {
                        Column(Modifier.fillMaxWidth().padding(12.dp), Arrangement.spacedBy(8.dp), Alignment.CenterHorizontally) {
                            ChannelLogo(c, Modifier.height(48.dp).fillMaxWidth())
                            // With a YouTube stream in the row, every card holds its three lines.
                            val lines = if (recent.any { it.maker != null }) 3 else 1
                            Text(c.cardName, minLines = lines, maxLines = lines, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center, style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                }
            }
        }
        items(rows, key = { it.key }) { row -> CatalogRow(nav, row) }
    }
}

/** How many titles a row on Home holds before "See all". */
private const val ROW_TITLES = 20

@Composable
private fun CatalogRow(nav: Nav, row: HomeRow) {
    val pages = nav.pages.getOrPut(row.key) { PagedTitles() }
    // Filled before it's shown, since a row that goes round has to know its length.
    LaunchedEffect(row.key) {
        while (pages.items.size < ROW_TITLES && !pages.done) {
            pages.more { if (it > 0 && !row.catalog.pageable) emptyList() else AddonClient.catalog(row.addon, row.catalog, skip = it) }
            if (pages.error != null) break
        }
    }
    if (pages.items.isEmpty() && pages.done) return
    val ready = pages.items.size >= ROW_TITLES || pages.done || pages.error != null
    if (!ready || pages.items.isEmpty()) return TitleRow(row.title) {
        item {
            // As tall as the posters that replace it, so the rows below don't jump.
            Box(Modifier.height(245.dp * posterScale()).padding(end = 16.dp), Alignment.CenterStart) { Text(pages.error ?: "Loading…", color = Muted) }
        }
    }
    val titles = pages.items.take(ROW_TITLES)
    val count = titles.size + 1
    // A row long enough to fill the screen goes round: left of the first title is "See all".
    val loops = count > 8
    val start = if (loops) Int.MAX_VALUE / 2 / count * count else 0
    Column {
        Heading(row.title, Modifier.padding(horizontal = 16.dp))
        LazyRow(
            state = rememberLazyListState(start), contentPadding = PaddingValues(16.dp, 12.dp),
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            items(if (loops) Int.MAX_VALUE else count, key = { it }) { at ->
                val width = Modifier.width(130.dp * posterScale())
                val m = titles.getOrNull(at % count)
                if (m != null) TitlePoster(m.id, m.type, m.name, m.year, m.poster, "${row.key}:${m.id}", { nav.open(Screen.Details(m.type, m.id)) }, width)
                else PosterCard("See all", null, null, "${row.key}:all", { nav.open(Screen.Catalog(row.addon.url, row.catalog.type, row.catalog.id)) }, width)
            }
        }
    }
}

@Composable
private fun SetupCard(title: String, body: String, accent: Color, modifier: Modifier, onClick: () -> Unit) =
    FocusCard(onClick, modifier, focusKey = "setup:$title") {
        Column(Modifier.padding(18.dp), Arrangement.spacedBy(4.dp)) {
            Text(title, color = accent, fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.titleMedium)
            Text(body, color = Muted)
        }
    }

@Composable
private fun TitleRow(title: String, content: androidx.compose.foundation.lazy.LazyListScope.() -> Unit) = Column {
    Heading(title, Modifier.padding(horizontal = 16.dp))
    // Vertical room lets a focused card grow without being cut off.
    LazyRow(contentPadding = PaddingValues(16.dp, 12.dp), horizontalArrangement = Arrangement.spacedBy(14.dp), content = content)
}

@Composable
fun CatalogScreen(nav: Nav, opened: Screen.Catalog) {
    val addons by graph.addons.addons.collectAsState()
    val errors by graph.addons.errors.collectAsState()
    var type by rememberSaveable { mutableStateOf(opened.type) }
    var catalogKey by rememberSaveable { mutableStateOf<String?>(opened.addon + "|" + opened.id) }
    var genre by rememberSaveable { mutableStateOf<String?>(null) }

    val all: List<Pair<Addon, Catalog>> = addons.flatMap { a -> a.catalogs.map { a to it } }.filter { it.second.type == type && !it.second.unusable }
    val shown = all.filter { !it.second.searchOnly }
    fun keyOf(p: Pair<Addon, Catalog>) = p.first.url + "|" + p.second.id
    val current = shown.firstOrNull { keyOf(it) == catalogKey } ?: shown.firstOrNull()
    if (current == null) {
        if (errors.isNotEmpty()) Notice("The catalogue didn't load", errors.values.first(), Modifier.fillMaxWidth())
        else Busy(modifier = Modifier.fillMaxWidth())
        return
    }
    val (addon, catalog) = current
    val activeGenre = genre?.takeIf { it in catalog.genres } ?: catalog.genres.firstOrNull().takeIf { catalog.genreRequired }
    val pageKey = "$type/${keyOf(current)}/$activeGenre"
    val pages = remember(pageKey) { nav.pages.getOrPut(pageKey) { PagedTitles() } }

    suspend fun loadMore() = pages.more { skip ->
        if (skip > 0 && !catalog.pageable) emptyList() else AddonClient.catalog(addon, catalog, activeGenre, skip = skip)
    }
    LaunchedEffect(pageKey) { if (pages.items.isEmpty()) loadMore() }

    LazyVerticalGrid(
        GridCells.Adaptive(if (LocalUiMode.current.wide) 124.dp * posterScale() else 104.dp), Modifier.fillMaxSize().swipeTabs(listOf("movie", "series"), type) { type = it },
        contentPadding = PaddingValues(16.dp), horizontalArrangement = Arrangement.spacedBy(14.dp), verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        item(span = { GridItemSpan(maxLineSpan) }) {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Chip("Movies", type == "movie", OnDemand) { type = "movie" }
                    Chip("TV shows", type == "series", OnDemand) { type = "series" }
                }
                if (shown.size > 1) LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(shown) { p ->
                        val label = if (p.first.url == AddonRepository.CINEMETA) p.second.name else "${p.second.name} · ${p.first.name}"
                        Chip(label, p === current || keyOf(p) == keyOf(current), OnDemand) { catalogKey = keyOf(p) }
                    }
                }
                if (catalog.genres.isNotEmpty()) LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (!catalog.genreRequired) item { Chip("All", activeGenre == null, OnDemand) { genre = null } }
                    items(catalog.genres) { g -> Chip(g, g == activeGenre, OnDemand) { genre = g } }
                }
            }
        }
        itemsIndexed(pages.items, key = { _, m -> m.type + m.id }) { i, m ->
            if (i >= pages.items.size - 12) LaunchedEffect(pages.items.size) { loadMore() }
            TitlePoster(m.id, m.type, m.name, m.year, m.poster, "title:${m.id}", { nav.open(Screen.Details(m.type, m.id)) }, initial = i == 0)
        }
        item(span = { GridItemSpan(maxLineSpan) }) {
            val error = pages.error
            when {
                pages.loading -> Busy()
                error != null -> Notice("That didn't load", error)
                pages.items.isEmpty() && pages.done -> Notice("Nothing found", "This list is empty.")
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class, ExperimentalComposeUiApi::class)
@Composable
fun DetailsScreen(nav: Nav, type: String, id: String) {
    val addons by graph.addons.addons.collectAsState()
    val state by graph.store.state.collectAsState()
    var meta by remember { mutableStateOf<Meta?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(addons) {
        if (meta != null || addons.isEmpty()) return@LaunchedEffect
        error = null
        try {
            meta = graph.addons.meta(type, id)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            error = e.friendly()
        }
    }
    val m = meta
    if (m == null) {
        Box(Modifier.fillMaxSize(), Alignment.Center) { error?.let { Notice("Details didn't load", it) } ?: Busy() }
        return
    }
    val seasons = m.episodes.map { it.season }.distinct().sortedBy { if (it == 0) Int.MAX_VALUE else it }
    val progress = state.progress.associateBy { it.key }
    val last = state.progress.firstOrNull { it.metaId == m.id }
    // Past a finished episode, the page opens at the one that follows.
    val lastWatched = last?.let { p -> if (p.finished) nextToWatch(m, p.key, state, today())?.id ?: p.key else p.key }
    LaunchedEffect(m, state.marks) { if (m.episodes.isNotEmpty()) graph.store.tickShow(m) }
    // The season or episode whose options are open.
    var seasonMenu by remember { mutableStateOf<Int?>(null) }
    var episodeMenu by remember { mutableStateOf<Episode?>(null) }
    var season by rememberSaveable { mutableStateOf(m.episodes.firstOrNull { it.id == lastWatched }?.season ?: seasons.firstOrNull() ?: 1) }

    // Opens at the last watched episode, which may be far down the list.
    val resumeAt = m.episodes.filter { it.season == season }.indexOfFirst { it.id == lastWatched }
    // On a TV it has to be on screen to take focus, and the third one already isn't.
    val rows = if (LocalUiMode.current.isTv) 0 else 2
    val scroll = rememberLazyListState(if (resumeAt > rows) resumeAt + (if (seasons.size > 1) 2 else 1) else 0)

    Box(Modifier.fillMaxSize()) {
        m.background?.let { AsyncImage(it, null, Modifier.fillMaxWidth().aspectRatio(16f / 9f).alpha(0.22f), contentScale = ContentScale.Crop) }
        LazyColumn(Modifier.fillMaxSize().swipeTabs(seasons, season) { season = it }, scroll, PaddingValues(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            item {
                Row(horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                    if (LocalUiMode.current.wide) AsyncImage(posterFor(m.id, m.poster), null, Modifier.width(150.dp).aspectRatio(2f / 3f), contentScale = ContentScale.Crop)
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text(m.name, style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
                        Text(listOfNotNull(m.releaseInfo, m.runtime, m.rating?.let { "IMDb $it" }, m.genres.take(3).joinToString(", ").ifEmpty { null }).joinToString("   "), color = Muted)
                        m.description?.let { Text(it, maxLines = 6, overflow = TextOverflow.Ellipsis) }
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            if (m.episodes.isEmpty()) {
                                val watch = watchState(progress[m.id], state.marks[m.id])
                                val p = watch.resume
                                ActionButton(if (p != null) "Resume from ${clock(p.positionMs)}" else "Watch", { nav.open(Screen.Streams(m, null)) }, icon = Icons.Filled.PlayArrow, accent = Color(0xFF23756A), initial = true, focusKey = "watch")
                                ActionButton(
                                    if (watch.watched) "Mark as unwatched" else "Mark as watched",
                                    { graph.store.setWatched(listOf(m.id), !watch.watched) }, focusKey = "watched",
                                )
                            }
                            val saved = state.titles.any { it.id == m.id }
                            ActionButton(
                                if (saved) "In favourites" else "Add to favourites",
                                { graph.store.toggleTitle(SavedTitle(m.id, m.type, m.name, m.poster, m.year)) },
                                icon = if (saved) Icons.Filled.Star else Icons.Filled.StarBorder, focusKey = "favourite",
                            )
                        }
                    }
                }
            }
            if (seasons.size > 1) item {
                val at = seasons.indexOf(season).coerceAtLeast(0)
                // Starts at the chosen season, and keeps it in sight when it was swiped to.
                val chips = rememberLazyListState(maxOf(0, at - 1))
                val chosen = remember { FocusRequester() }
                val tv = LocalUiMode.current.isTv
                LaunchedEffect(season) { if (!tv) chips.animateScrollToItem(maxOf(0, at - 1)) }
                LazyRow(
                    // Coming to this row with a remote lands on the season being shown, not whichever is nearest.
                    Modifier.focusProperties {
                        enter = { if (chips.layoutInfo.visibleItemsInfo.any { it.index == at }) chosen else FocusRequester.Default }
                    }.focusGroup(),
                    chips, horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    items(seasons) { s ->
                        Box(if (s == season) Modifier.focusRequester(chosen) else Modifier) {
                            Chip(if (s == 0) "Specials" else "Season $s", s == season, OnDemand, { seasonMenu = s }) { season = s }
                        }
                    }
                }
            }
            if (m.episodes.isNotEmpty()) item {
                Text("Hold an episode or season for watched options.", color = Muted, style = MaterialTheme.typography.bodySmall)
            }
            val list = m.episodes.filter { it.season == season }
            items(list, key = { it.id }) { e ->
                EpisodeRow(
                    e, watchState(progress[e.id], state.marks[e.id]), initial = e.id == lastWatched || e === list.first() && list.none { it.id == lastWatched },
                    onLongClick = { episodeMenu = e },
                ) { nav.open(Screen.Streams(m, e)) }
            }
        }
    }

    episodeMenu?.let { e ->
        val choices = watchChoices(watchState(progress[e.id], state.marks[e.id]), e.id, "episode") + seasonChoices(m, e.season)
        ChoiceMenu(e.label, choices) { episodeMenu = null }
    }
    seasonMenu?.let { s ->
        ChoiceMenu(if (s == 0) "Specials" else "Season $s", seasonChoices(m, s)) { seasonMenu = null }
    }
}

/** For every episode of a season that is out. */
private fun seasonChoices(m: Meta, season: Int): List<Choice> {
    val today = today()
    val ids = m.episodes.filter { it.season == season && (it.released == null || it.released <= today) }.map { it.id }
    if (ids.isEmpty()) return emptyList()
    val what = if (season == 0) "all specials" else "season $season"
    return listOf(
        Choice("Mark $what as watched") { graph.store.setWatched(ids, true) },
        Choice("Mark $what as unwatched") { graph.store.setWatched(ids, false) },
    )
}

@Composable
private fun EpisodeRow(e: Episode, watch: WatchState, initial: Boolean, onLongClick: () -> Unit, onClick: () -> Unit) =
    FocusCard(onClick, Modifier.fillMaxWidth(), focusKey = "ep:${e.id}", initial = initial, grow = false, onLongClick = onLongClick) {
        Row(Modifier.padding(10.dp), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
            Box(Modifier.width(124.dp).aspectRatio(16f / 9f)) {
                e.thumbnail?.let { AsyncImage(it, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
                watch.resume?.let { Bar(it.fraction, OnDemand, Modifier.align(Alignment.BottomCenter).fillMaxWidth()) }
                if (watch.watched) WatchedBadge(Modifier.align(Alignment.TopEnd))
            }
            Column(Modifier.weight(1f), Arrangement.spacedBy(2.dp)) {
                Text("${e.episode}. ${e.title}", fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(listOfNotNull(e.released, if (watch.watched) "Watched" else null, watch.resume?.let { "Resume from ${clock(it.positionMs)}" }).joinToString("   "), color = Muted, style = MaterialTheme.typography.bodySmall)
                e.overview?.let { Text(it, color = Muted, maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall) }
            }
        }
    }

private sealed interface StreamGroup {
    data object Loading : StreamGroup
    data class Failed(val message: String) : StreamGroup
    data class Ready(val streams: List<AddonStream>) : StreamGroup
}

@Composable
fun StreamsScreen(nav: Nav, meta: Meta, episode: Episode?) {
    val videoId = episode?.id ?: meta.videoId
    val actions = rememberActions()
    // In the person's order, which is also the order they're listed in.
    val sources = remember { graph.addons.addons.value.filter { it.supports("stream", meta.type, videoId) } }
    val groups = remember { mutableStateMapOf<String, StreamGroup>() }

    LaunchedEffect(Unit) {
        coroutineScope {
            sources.forEach { a ->
                groups[a.url] = StreamGroup.Loading
                launch {
                    groups[a.url] = try {
                        StreamGroup.Ready(AddonClient.streams(a, meta.type, videoId))
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        StreamGroup.Failed(e.friendly())
                    }
                }
            }
        }
    }
    // The remote starts on the best stream there is, once every add-on above it has answered.
    val first = sources.firstOrNull { a -> groups[a.url].let { it == null || it is StreamGroup.Loading || it is StreamGroup.Ready && it.streams.any { s -> s.url != null } } }

    val state by graph.store.state.collectAsState()
    val services = state.playlists.filter { it.vod }
    var iptvTab by rememberSaveable { mutableStateOf(state.iptvFirst) }
    val own = remember { mutableStateMapOf<String, StreamGroup>() }
    LaunchedEffect(Unit) {
        coroutineScope {
            services.forEach { p ->
                own[p.id] = StreamGroup.Loading
                launch {
                    own[p.id] = try {
                        StreamGroup.Ready(iptvStreams(p.id, meta, episode))
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        StreamGroup.Failed(e.friendly())
                    }
                }
            }
        }
    }
    val showOwn = iptvTab && services.isNotEmpty()
    val firstOwn = services.firstOrNull { p -> own[p.id].let { it == null || it is StreamGroup.Loading || it is StreamGroup.Ready && it.streams.isNotEmpty() } }
    fun play(s: AddonStream) = actions.run("Getting your stream…") { nav.open(Screen.Vod(titleRequest(meta, episode, s))) }

    LazyColumn(
        // On a phone, swiping sideways changes between the two tabs.
        Modifier.fillMaxSize().swipeTabs(if (services.isEmpty()) listOf(false) else listOf(false, true), showOwn) { iptvTab = it },
        contentPadding = PaddingValues(20.dp), verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item {
            Heading(meta.name)
            episode?.let { Text(it.label, color = Muted) }
        }
        if (services.isNotEmpty()) item("tabs") {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Chip("Add-ons", !showOwn, OnDemand) { iptvTab = false }
                Chip("IPTV", showOwn, Live) { iptvTab = true }
            }
        }
        if (showOwn) services.forEachIndexed { n, p ->
            item("iptv/${p.id}") { Text(p.name, Modifier.padding(top = 8.dp), color = Live, fontWeight = FontWeight.SemiBold) }
            when (val g = own[p.id]) {
                null, StreamGroup.Loading -> item { Busy() }
                is StreamGroup.Failed -> item { Text(g.message, color = Muted) }
                is StreamGroup.Ready -> {
                    if (g.streams.isEmpty()) item { Text("This service doesn't have it, or your filters keep it out.", color = Muted) }
                    items(g.streams.size) { i ->
                        val s = g.streams[i]
                        StreamRow("iptv:$n:$i", s.name, "${p.name}  ·  ${s.description}", p === firstOwn && i == 0) { play(s) }
                    }
                }
            }
        }
        else sources.forEachIndexed { n, a ->
            item(a.url) { Text(a.name, Modifier.padding(top = 8.dp), color = OnDemand, fontWeight = FontWeight.SemiBold) }
            when (val g = groups[a.url]) {
                null, StreamGroup.Loading -> item { Busy() }
                is StreamGroup.Failed -> item { Text(g.message, color = Muted) }
                is StreamGroup.Ready -> {
                    val playable = g.streams.filter { it.url != null }
                    if (playable.isEmpty()) item {
                        Text(
                            if (g.streams.isEmpty()) "Nothing here for this title."
                            else "This add-on only found torrents, which Tandem can't play directly. Add your debrid service on the add-on's own page, then add the new link it gives you in Settings.",
                            color = Muted,
                        )
                    }
                    items(playable.size) { i ->
                        val s = playable[i]
                        StreamRow("stream:$n:$i", s.name.replace('\n', ' '), s.description, a === first && i == 0) { play(s) }
                    }
                }
            }
        }
        if (!showOwn && sources.isEmpty()) item {
            Notice("No streams for this yet", "None of your add-ons provide streams for this title. You can add one in Settings.", Modifier.fillMaxWidth()) {
                ActionButton("Open Settings", { nav.openSettings(SettingsGroup.ON_DEMAND) }, initial = true)
            }
        }
    }
}

@Composable
private fun StreamRow(key: String, name: String, details: String, initial: Boolean, onClick: () -> Unit) =
    FocusCard(onClick, Modifier.fillMaxWidth(), focusKey = key, initial = initial, grow = false) {
        Column(Modifier.padding(14.dp), Arrangement.spacedBy(4.dp)) {
            Text(name, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (details.isNotBlank()) Text(details, color = Muted, maxLines = 5, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall)
        }
    }
fun clock(ms: Long): String {
    val s = ms / 1000
    return if (s >= 3600) "%d:%02d:%02d".format(s / 3600, s / 60 % 60, s % 60) else "%d:%02d".format(s / 60, s % 60)
}
