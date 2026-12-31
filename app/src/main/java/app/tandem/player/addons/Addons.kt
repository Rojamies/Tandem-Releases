package app.tandem.player.addons

import android.net.Uri
import app.tandem.player.data.UserError
import app.tandem.player.data.arr
import app.tandem.player.data.bool
import app.tandem.player.data.friendly
import app.tandem.player.data.getJson
import app.tandem.player.data.int
import app.tandem.player.data.obj
import app.tandem.player.data.str
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

data class Resource(val name: String, val types: List<String>, val idPrefixes: List<String>)

data class Catalog(
    val type: String,
    val id: String,
    val name: String,
    val genres: List<String>,
    val genreRequired: Boolean,
    val searchable: Boolean,
    val pageable: Boolean,
    /** Needs something the app can't supply, so it is not shown. */
    val unusable: Boolean,
    val searchOnly: Boolean,
)

data class Addon(
    val url: String,
    val name: String,
    val description: String,
    val resources: List<Resource>,
    val catalogs: List<Catalog>,
) {
    val base: String get() = url.substringBefore("/manifest.json")

    /** Lists that can fill a row on Home. By convention, add-ons keep the others off by requiring a choice first. */
    val homeCatalogs: List<Catalog>
        get() = if (url == AddonRepository.CINEMETA) catalogs.filter { it.id == "top" }
        // Live channels and events from add-ons stay off Home, which is for films and shows.
        else catalogs.filter { !it.unusable && !it.searchOnly && !it.genreRequired && it.type !in setOf("tv", "channel", "events") }
            .distinctBy(::homeKey)

    fun homeKey(c: Catalog) = "$url|${c.type}|${c.id}"

    /** The rows to show, given what's hidden: single catalogues by [homeKey], or a whole add-on by its link. */
    fun shownOnHome(off: Set<String>): List<Catalog> = if (url in off) emptyList() else homeCatalogs.filter { homeKey(it) !in off }

    fun showAllOnHome(off: Set<String>): Set<String> = off.filterTo(HashSet()) { it != url && !it.startsWith("$url|") }

    fun hideAllOnHome(off: Set<String>): Set<String> = showAllOnHome(off) + url

    fun toggleOnHome(off: Set<String>, c: Catalog): Set<String> {
        // Showing one row of a hidden add-on leaves its others hidden.
        val each = if (url in off) showAllOnHome(off) + homeCatalogs.map(::homeKey) else off
        return if (homeKey(c) in each) each - homeKey(c) else each + homeKey(c)
    }

    fun supports(resource: String, type: String, id: String) = resources.any { r ->
        r.name == resource && (r.types.isEmpty() || type in r.types) &&
            (r.idPrefixes.isEmpty() || r.idPrefixes.any { id.startsWith(it) })
    }
}

data class MetaPreview(
    val id: String,
    val type: String,
    val name: String,
    val poster: String?,
    val year: String?,
)

data class Episode(
    val id: String,
    val title: String,
    val season: Int,
    val episode: Int,
    val released: String?,
    val thumbnail: String?,
    val overview: String?,
)

data class Meta(
    val id: String,
    val type: String,
    val name: String,
    val poster: String?,
    val background: String?,
    val description: String?,
    val releaseInfo: String?,
    val runtime: String?,
    val rating: String?,
    val genres: List<String>,
    val episodes: List<Episode>,
    /** What to ask stream add-ons for when this is a film. Catalogues with their own ids give the usual one separately. */
    val videoId: String = id,
    /** The number The Movie Database knows it by, which some IPTV services also give. */
    val tmdb: String? = null,
) {
    val year: String? get() = releaseInfo?.take(4)?.takeIf { it.toIntOrNull() != null }

    /** The episode after this one, if it's out by [today] (yyyy-MM-dd). Specials only lead to specials. */
    fun after(e: Episode, today: String): Episode? =
        episodes.filter { if (e.season == 0) it.season == 0 else it.season > 0 }
            .firstOrNull { it.season > e.season || it.season == e.season && it.episode > e.episode }
            ?.takeIf { it.released == null || it.released <= today }
}

data class Subtitle(val url: String, val lang: String)

data class AddonStream(
    val addon: String,
    val name: String,
    val description: String,
    /** Null for torrents, which can't be played. They're kept so the app can say why nothing is listed. */
    val url: String?,
    val headers: Map<String, String>,
    val subtitles: List<Subtitle>,
    /** Add-ons give streams of the same release and quality the same group, across episodes. */
    val bingeGroup: String? = null,
) {
    /**
     * The stream in the next episode's list that carries on from this one, or null when nothing is
     * close enough to start without asking. The name always has to match, since it's the only sign of
     * whether a link is ready to play.
     */
    fun follow(next: List<AddonStream>): AddonStream? {
        val same = next.filter { it.url != null && it.name == name }
        return same.firstOrNull { bingeGroup != null && it.bingeGroup == bingeGroup } ?: same.firstOrNull()
    }
}

/** Speaks the open add-on protocol used by Stremio. */
object AddonClient {
    fun normaliseUrl(input: String): String {
        var u = input.trim().replaceFirst("stremio://", "https://")
        if ("://" !in u) u = "https://$u"
        u = u.substringBefore('?').trimEnd('/').removeSuffix("/configure")
        return if (u.endsWith("/manifest.json")) u else "$u/manifest.json"
    }

    suspend fun load(url: String): Addon {
        val o = getJson(url).obj?.takeIf { it.str("id") != null && it.str("name") != null }
            ?: throw UserError("That link isn't an add-on.")
        return parseManifest(url, o)
    }

    fun parseManifest(url: String, o: JsonObject): Addon {
        fun JsonObject.strings(key: String) = this[key].arr.mapNotNull { (it as? JsonPrimitive)?.content }
        val types = o.strings("types")
        val prefixes = o.strings("idPrefixes")
        return Addon(
            url = url,
            name = o.str("name").orEmpty(),
            description = o.str("description").orEmpty(),
            resources = o["resources"].arr.mapNotNull { r ->
                r.obj?.let {
                    Resource(it.str("name").orEmpty(), it.strings("types").ifEmpty { types }, it.strings("idPrefixes"))
                } ?: (r as? JsonPrimitive)?.let { Resource(it.content, types, prefixes) }
            },
            catalogs = o["catalogs"].arr.mapNotNull { it.obj }.map { c ->
                val extra = c["extra"].arr.mapNotNull { it.obj }
                val genre = extra.firstOrNull { it.str("name") == "genre" }
                val search = extra.firstOrNull { it.str("name") == "search" }
                Catalog(
                    type = c.str("type").orEmpty(),
                    id = c.str("id").orEmpty(),
                    name = c.str("name") ?: c.str("id").orEmpty(),
                    genres = genre?.strings("options").orEmpty(),
                    genreRequired = genre?.bool("isRequired") == true,
                    searchable = search != null,
                    pageable = extra.any { it.str("name") == "skip" },
                    unusable = extra.any { it.bool("isRequired") && it.str("name") !in setOf("genre", "search") },
                    searchOnly = search?.bool("isRequired") == true,
                )
            },
        )
    }

    suspend fun catalog(
        addon: Addon, c: Catalog, genre: String? = null, search: String? = null, skip: Int = 0,
    ): List<MetaPreview> {
        val extra = listOfNotNull(
            search?.let { "search=" + Uri.encode(it) },
            genre?.let { "genre=" + Uri.encode(it) },
            skip.takeIf { it > 0 }?.let { "skip=$it" },
        ).joinToString("&")
        val path = "${addon.base}/catalog/${Uri.encode(c.type)}/${Uri.encode(c.id)}" + (if (extra.isEmpty()) "" else "/$extra") + ".json"
        return getJson(path).obj?.get("metas").arr.mapNotNull { m ->
            val o = m.obj ?: return@mapNotNull null
            MetaPreview(
                id = o.str("id") ?: return@mapNotNull null,
                type = o.str("type") ?: c.type,
                name = o.str("name") ?: return@mapNotNull null,
                poster = o.str("poster"),
                year = o.str("releaseInfo")?.take(4),
            )
        }
    }

    suspend fun meta(addon: Addon, type: String, id: String): Meta? {
        val o = getJson("${addon.base}/meta/${Uri.encode(type)}/${Uri.encode(id)}.json").obj?.get("meta").obj ?: return null
        return Meta(
            id = id,
            type = type,
            name = o.str("name") ?: return null,
            poster = o.str("poster"),
            background = o.str("background"),
            description = o.str("description"),
            releaseInfo = o.str("releaseInfo") ?: o.str("year"),
            runtime = o.str("runtime"),
            rating = o.str("imdbRating"),
            genres = (o["genres"] ?: o["genre"]).arr.mapNotNull { (it as? JsonPrimitive)?.content },
            episodes = o["videos"].arr.mapNotNull { v ->
                val e = v.obj ?: return@mapNotNull null
                Episode(
                    id = e.str("id") ?: return@mapNotNull null,
                    title = e.str("title") ?: e.str("name").orEmpty(),
                    season = e.int("season") ?: return@mapNotNull null,
                    episode = e.int("episode") ?: e.int("number") ?: return@mapNotNull null,
                    released = e.str("released")?.take(10),
                    thumbnail = e.str("thumbnail"),
                    overview = e.str("overview") ?: e.str("description"),
                )
            }.sortedWith(compareBy({ it.season }, { it.episode })),
            videoId = o["behaviorHints"].obj?.str("defaultVideoId") ?: o.str("imdb_id")?.takeIf { it.startsWith("tt") } ?: id,
            tmdb = o.str("moviedb_id") ?: id.takeIf { it.startsWith("tmdb:") }?.substringAfter(':'),
        )
    }

    suspend fun streams(addon: Addon, type: String, videoId: String): List<AddonStream> =
        parseStreams(addon.name, getJson("${addon.base}/stream/${Uri.encode(type)}/${Uri.encode(videoId)}.json").obj)

    fun parseStreams(addon: String, o: JsonObject?): List<AddonStream> = o?.get("streams").arr.mapNotNull { s ->
        val e = s.obj ?: return@mapNotNull null
        val url = e.str("url")?.takeIf { it.startsWith("http", true) }
        if (url == null && e.str("infoHash") == null) return@mapNotNull null
        val hints = e["behaviorHints"].obj
        AddonStream(
            addon = addon,
            name = e.str("name") ?: addon,
            description = e.str("description") ?: e.str("title").orEmpty(),
            url = url,
            headers = hints?.get("proxyHeaders").obj?.get("request").obj
                ?.mapNotNull { (k, v) -> (v as? JsonPrimitive)?.let { k to it.content } }?.toMap().orEmpty(),
            subtitles = parseSubtitles(e),
            bingeGroup = hints?.str("bingeGroup"),
        )
    }

    fun parseSubtitles(o: JsonObject?): List<Subtitle> = o?.get("subtitles").arr.mapNotNull { s ->
        val e = s.obj ?: return@mapNotNull null
        Subtitle(e.str("url") ?: return@mapNotNull null, e.str("lang") ?: "und")
    }

    suspend fun subtitles(addon: Addon, type: String, videoId: String): List<Subtitle> =
        parseSubtitles(getJson("${addon.base}/subtitles/${Uri.encode(type)}/${Uri.encode(videoId)}.json").obj)
}

class AddonRepository {
    private val _addons = MutableStateFlow<List<Addon>>(emptyList())
    val addons: StateFlow<List<Addon>> = _addons.asStateFlow()
    private val _errors = MutableStateFlow<Map<String, String>>(emptyMap())
    /** Add-on link to the reason it failed to load. */
    val errors: StateFlow<Map<String, String>> = _errors.asStateFlow()

    private val metaCache = java.util.concurrent.ConcurrentHashMap<String, Meta>()

    suspend fun load(urls: List<String>) = coroutineScope {
        val failed = java.util.concurrent.ConcurrentHashMap<String, String>()
        val known = _addons.value.associateBy { it.url }
        val loaded = ordered(urls).map { url ->
            async {
                known[url] ?: try {
                    AddonClient.load(url)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    failed[url] = e.friendly()
                    null
                }
            }
        }.awaitAll().filterNotNull()
        _addons.value = loaded
        _errors.value = failed
    }

    suspend fun meta(type: String, id: String): Meta {
        metaCache["$type/$id"]?.let { return it }
        var last: Exception? = null
        for (a in addons.value.filter { it.supports("meta", type, id) }) {
            try {
                AddonClient.meta(a, type, id)?.let { m ->
                    metaCache["$type/$id"] = m
                    return m
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                last = e
            }
        }
        throw last ?: UserError("No details were found for this title.")
    }

    /** Subtitles are a bonus: slow or broken sources are skipped. */
    suspend fun subtitles(type: String, videoId: String): List<Subtitle> = coroutineScope {
        addons.value.filter { it.supports("subtitles", type, videoId) }.map { a ->
            async {
                withTimeoutOrNull(5000) {
                    try {
                        AddonClient.subtitles(a, type, videoId)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        emptyList()
                    }
                }.orEmpty()
            }
        }.awaitAll().flatten()
    }

    companion object {
        /** Public catalogue of titles, posters and episode lists. It provides no streams. */
        const val CINEMETA = "https://v3-cinemeta.strem.io/manifest.json"

        /** Adds the built-in catalogue, at the top unless the person moved it. */
        fun ordered(urls: List<String>) = (if (CINEMETA in urls) urls else listOf(CINEMETA) + urls).distinct()
    }
}
