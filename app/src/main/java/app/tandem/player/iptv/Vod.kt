package app.tandem.player.iptv

import android.util.JsonReader
import android.util.JsonToken
import app.tandem.player.data.IptvPlaylist
import app.tandem.player.data.IptvType
import app.tandem.player.data.arr
import app.tandem.player.data.fetch
import app.tandem.player.data.getJson
import app.tandem.player.data.http
import app.tandem.player.data.int
import app.tandem.player.data.json
import app.tandem.player.data.obj
import app.tandem.player.data.str
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.abs
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.Transient
import okhttp3.Request

/** A film, a show or an episode that a service has. */
@Serializable
data class VodItem(
    /** The service's number for it. An M3U playlist has none, so there an episode's show stands in. */
    val id: String,
    val name: String,
    val group: String,
    val ext: String = "",
    val tmdb: String? = null,
    val year: Int? = null,
    /** Only for M3U entries. An Xtream link holds the sign-in, so it is made when needed and never saved. */
    val url: String? = null,
    val headers: Map<String, String> = emptyMap(),
    val season: Int = 0,
    val episode: Int = 0,
)

/** The film or show being looked for. */
data class Wanted(val title: String, val year: Int?, val tmdb: String?)

@Serializable
class VodLibrary(
    val movies: List<VodItem> = emptyList(),
    val shows: List<VodItem> = emptyList(),
    val movieGroups: List<String> = emptyList(),
    val showGroups: List<String> = emptyList(),
    /** Every episode, for M3U playlists. Xtream services are asked show by show. */
    val episodes: List<VodItem> = emptyList(),
    val at: Long = 0,
    /** Which sign-in this came from. */
    val account: String = "",
) {
    private class Index(items: List<VodItem>) {
        val byTmdb = items.filter { it.tmdb != null }.groupBy { it.tmdb }
        val byTitle = HashMap<String, MutableList<Pair<VodItem, Int?>>>().also { map ->
            for (item in items) for ((title, year) in VodNames.titles(item.name)) map.getOrPut(title) { ArrayList() } += item to (year ?: item.year)
        }
    }

    @Transient private val movieIndex = lazy { Index(movies) }
    @Transient private val showIndex = lazy { Index(shows) }

    /** Sorts the titles for searching ahead of time, which takes a while for a long list. */
    fun prepare() {
        movieIndex.value
        showIndex.value
    }

    /**
     * The entries that are [wanted]. The database number settles it where both sides have one. Otherwise the title
     * has to match and the year be within one, and a film that gives no year is left out as too doubtful.
     */
    fun find(wanted: Wanted, movie: Boolean): List<VodItem> {
        val index = (if (movie) movieIndex else showIndex).value
        val numbered = wanted.tmdb?.let { index.byTmdb[it] }.orEmpty()
        val named = index.byTitle[VodNames.plain(wanted.title)].orEmpty().filter { (item, year) ->
            (item.tmdb == null || wanted.tmdb == null) && when {
                year != null && wanted.year != null -> abs(year - wanted.year) <= 1
                year == null -> !movie
                else -> true
            }
        }.map { it.first }
        return (numbered + named).distinct()
    }
}

private const val DAY = 86_400_000L

/** The films and shows of each service, fetched once a day. */
class VodRepository(private val folder: File, private val iptv: IptvRepository) {
    private val loaded = ConcurrentHashMap<String, VodLibrary>()
    private val fromPlaylist = ConcurrentHashMap<String, Pair<List<VodItem>, VodLibrary>>()
    private val series = ConcurrentHashMap<String, Pair<Long, List<VodItem>>>()
    private val locks = ConcurrentHashMap<String, Mutex>()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val updating = ConcurrentHashMap<String, Job>()

    private fun file(id: String) = File(folder, "vod-$id.json")

    /** Throws away what's kept for a service, so it is fetched again. */
    fun forget(id: String) {
        updating.remove(id)?.cancel()
        loaded.remove(id)
        fromPlaylist.remove(id)
        series.keys.removeAll { it.startsWith("$id/") }
        file(id).delete()
    }

    suspend fun library(p: IptvPlaylist): VodLibrary = withContext(Dispatchers.IO) {
        if (p.config.type == IptvType.M3U) return@withContext playlistLibrary(p.id)
        locks.getOrPut(p.id) { Mutex() }.withLock {
            val account = "${p.config.server}|${p.config.username}".hashCode().toString()
            val kept = (loaded[p.id] ?: runCatching { json.decodeFromString<VodLibrary>(file(p.id).readText()) }.getOrNull())
                ?.takeIf { it.account == account }
            if (kept == null) return@withLock fetch(p, account)
            loaded[p.id] = kept
            // An old list is used straight away, and a new one takes its place when it arrives.
            if (System.currentTimeMillis() - kept.at >= DAY && updating[p.id]?.isActive != true) updating[p.id] = scope.launch {
                try {
                    fetch(p, account)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    // Yesterday's list is better than none, and it's tried again next time.
                }
            }
            kept
        }
    }

    private suspend fun fetch(p: IptvPlaylist, account: String): VodLibrary {
        val fresh = XtreamSource(p.config).library(account)
        currentCoroutineContext().ensureActive()
        fresh.prepare()
        loaded[p.id] = fresh
        runCatching { file(p.id).writeText(json.encodeToString(VodLibrary.serializer(), fresh)) }
        return fresh
    }

    private suspend fun playlistLibrary(id: String): VodLibrary {
        val items = iptv.playlistVod(id)
        fromPlaylist[id]?.takeIf { it.first === items }?.let { return it.second }
        val (episodes, movies) = items.partition { it.season > 0 || it.episode > 0 }
        val shows = episodes.distinctBy { it.id }
        return VodLibrary(movies, shows, movies.map { it.group }.distinct(), shows.map { it.group }.distinct(), episodes)
            .also { fromPlaylist[id] = items to it }
    }

    private suspend fun episodesOf(p: IptvPlaylist, library: VodLibrary, show: VodItem): List<VodItem> {
        if (p.config.type == IptvType.M3U) return library.episodes.filter { it.id == show.id }
        val key = "${p.id}/${show.id}"
        series[key]?.takeIf { System.currentTimeMillis() - it.first < 15 * 60_000L }?.let { return it.second }
        return XtreamSource(p.config).episodes(show).also { series[key] = System.currentTimeMillis() to it }
    }

    /**
     * What this service has of a film, or of one episode when [season] and [episode] are given, less what the person
     * keeps out. Each comes with the link to play it.
     */
    suspend fun find(p: IptvPlaylist, wanted: Wanted, season: Int?, episode: Int?, filter: VodFilter, preferred: String?): List<VodItem> =
        withContext(Dispatchers.Default) {
            val library = library(p)
            if (season == null || episode == null) {
                library.find(wanted, movie = true)
                    .filter { it.group !in p.hiddenMovieGroups && filter.allows(it.name, it.group, preferred) }
                    .map { if (it.url != null) it else it.copy(url = XtreamSource(p.config).movieLink(it)) }
            } else {
                library.find(wanted, movie = false)
                    .filter { it.group !in p.hiddenShowGroups && filter.allows(it.name, it.group, preferred) }
                    .let { shows ->
                        // Each version of a show is asked about separately, a few at once so none waits for the rest.
                        val slots = Semaphore(4)
                        coroutineScope {
                            shows.map { show ->
                                async {
                                    slots.withPermit { episodesOf(p, library, show) }.filter { it.season == season && it.episode == episode }
                                        // Listed under the show's name, which is what carries from one episode to the next.
                                        .map { show.copy(url = it.url ?: XtreamSource(p.config).episodeLink(it), headers = it.headers) }
                                }
                            }.awaitAll().flatten()
                        }
                    }
            }
        }
}

/** The lists an Xtream service gives, read as they arrive since they can be very long. */
internal suspend fun XtreamSource.library(account: String): VodLibrary = coroutineScope {
    suspend fun categories(action: String) = getJson(api(action)).arr.mapNotNull { it.obj }
        .associate { it.str("category_id").orEmpty() to it.str("category_name").orEmpty() }

    suspend fun items(action: String, idKey: String, groups: Map<String, String>): List<VodItem> =
        http.fetch(Request.Builder().url(api(action)).build()) { r ->
            JsonReader(r.body!!.charStream().buffered()).use { readItems(it, idKey, groups) }
        }

    // Movies and shows side by side, which is about as long as the bigger of the two takes.
    val movieList = async { categories("get_vod_categories").let { it to items("get_vod_streams", "stream_id", it) } }
    val showList = async { categories("get_series_categories").let { it to items("get_series", "series_id", it) } }
    val (movieGroups, movies) = movieList.await()
    val (showGroups, shows) = showList.await()
    fun order(groups: Map<String, String>, used: List<VodItem>): List<String> {
        val present = used.mapTo(LinkedHashSet()) { it.group }
        return (groups.values.filter { it in present } + present).distinct()
    }
    VodLibrary(movies, shows, order(movieGroups, movies), order(showGroups, shows), at = System.currentTimeMillis(), account = account)
}

private fun readItems(r: JsonReader, idKey: String, groups: Map<String, String>): List<VodItem> {
    r.isLenient = true
    val out = ArrayList<VodItem>()
    if (r.peek() != JsonToken.BEGIN_ARRAY) return out
    r.beginArray()
    while (r.hasNext()) {
        var id = ""; var name = ""; var cat = ""; var ext = ""; var tmdb: String? = null; var year: Int? = null
        r.beginObject()
        while (r.hasNext()) {
            val key = r.nextName()
            if (r.peek() != JsonToken.STRING && r.peek() != JsonToken.NUMBER) {
                r.skipValue()
                continue
            }
            when (key) {
                idKey -> id = r.nextString()
                "name" -> name = r.nextString().trim()
                "category_id" -> cat = r.nextString()
                "container_extension" -> ext = r.nextString()
                "tmdb", "tmdb_id" -> r.nextString().trim().takeIf { it.isNotEmpty() && it != "0" }?.let { tmdb = it }
                "year", "releaseDate", "release_date" -> r.nextString().take(4).toIntOrNull()?.takeIf { it > 1870 }?.let { year = it }
                else -> r.skipValue()
            }
        }
        r.endObject()
        if (id.isNotEmpty() && name.isNotEmpty()) out += VodItem(id, name, groups[cat]?.ifBlank { null } ?: "Other", ext, tmdb, year)
    }
    r.endArray()
    return out
}

internal suspend fun XtreamSource.episodes(show: VodItem): List<VodItem> {
    val seasons = getJson(api("get_series_info", "series_id" to show.id)).obj?.get("episodes")
    // Usually an object with a list for each season, though some send a list of lists.
    val all = seasons.obj?.values?.flatMap { it.arr } ?: seasons.arr.flatMap { it.arr }
    return all.mapNotNull { e ->
        val o = e.obj ?: return@mapNotNull null
        VodItem(
            id = o.str("id") ?: return@mapNotNull null, name = show.name, group = show.group,
            ext = o.str("container_extension").orEmpty(),
            season = o.int("season") ?: return@mapNotNull null,
            episode = o.int("episode_num") ?: return@mapNotNull null,
        )
    }
}
