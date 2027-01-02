package app.tandem.player.iptv

import kotlinx.serialization.decodeFromString
import kotlinx.serialization.json.Json
import kotlinx.serialization.encodeToString
import kotlinx.serialization.Serializable
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.coroutineScope
import java.util.concurrent.ConcurrentLinkedQueue
import java.io.File
import android.os.SystemClock
import android.util.JsonReader
import android.util.JsonToken
import android.util.Xml
import app.tandem.player.data.HttpError
import app.tandem.player.data.IptvConfig
import app.tandem.player.data.IptvType
import app.tandem.player.data.UserError
import app.tandem.player.data.arr
import app.tandem.player.data.fetch
import app.tandem.player.data.friendly
import app.tandem.player.data.getJson
import app.tandem.player.data.http
import app.tandem.player.data.int
import app.tandem.player.data.long
import app.tandem.player.data.obj
import app.tandem.player.data.str
import java.io.BufferedInputStream
import java.io.InputStream
import java.util.concurrent.ConcurrentHashMap
import java.util.zip.GZIPInputStream
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Request
import org.xmlpull.v1.XmlPullParser

private const val HOUR = 3_600_000L

/** A full guide can be huge and covers a day, so it is fetched far less often than the channels. */
private const val GUIDE_STALE_MS = 6 * HOUR

/** Channels, and the service's own order for their groups. */
class ChannelList(val channels: List<Channel>, val groups: List<String>)

interface IptvSource {
    suspend fun channels(): ChannelList

    /** What is on now and next, soonest first; empty when the provider has no guide. */
    suspend fun guide(channel: Channel): List<Program>
}

private fun unzip(input: InputStream): InputStream {
    val s = BufferedInputStream(input)
    s.mark(2)
    val gz = s.read() == 0x1f && s.read() == 0x8b
    s.reset()
    return if (gz) GZIPInputStream(s) else s
}

class XtreamSource(private val c: IptvConfig) : IptvSource {
    private val base: HttpUrl = normaliseServer(c.server)

    internal fun api(action: String?, vararg params: Pair<String, String>) =
        base.newBuilder().addPathSegment("player_api.php")
            .addQueryParameter("username", c.username)
            .addQueryParameter("password", c.password)
            .apply {
                action?.let { addQueryParameter("action", it) }
                params.forEach { (k, v) -> addQueryParameter(k, v) }
            }.build().toString()

    private fun live(id: String, ext: String) =
        base.newBuilder().addPathSegment("live").addPathSegment(c.username)
            .addPathSegment(c.password).addPathSegment("$id.$ext").build().toString()

    private fun file(kind: String, item: VodItem, fallback: String) =
        base.newBuilder().addPathSegment(kind).addPathSegment(c.username).addPathSegment(c.password)
            .addPathSegment("${item.id}.${item.ext.ifEmpty { fallback }}").build().toString()

    fun movieLink(item: VodItem) = file("movie", item, "mp4")

    fun episodeLink(item: VodItem) = file("series", item, "mp4")

    override suspend fun channels(): ChannelList {
        val info = getJson(api(null)).obj?.get("user_info").obj
            ?: throw UserError("That server isn't an Xtream Codes service.")
        if (info.int("auth") == 0) throw UserError("The username or password is wrong.")
        when (info.str("status")?.lowercase()) {
            null, "active", "trial" -> Unit
            "expired" -> throw UserError("This IPTV subscription has expired.")
            else -> throw UserError("This IPTV account isn't active (${info.str("status")}).")
        }
        val groups = getJson(api("get_live_categories")).arr.mapNotNull { it.obj }
            .associate { it.str("category_id").orEmpty() to it.str("category_name").orEmpty() }
        // Streamed rather than loaded whole: some providers list tens of thousands of channels.
        val channels = http.fetch(Request.Builder().url(api("get_live_streams")).build()) { r ->
            JsonReader(r.body!!.charStream().buffered()).use { readStreams(it, groups) }
        }
        return ChannelList(channels, groups.values.toList())
    }

    private fun readStreams(r: JsonReader, groups: Map<String, String>): List<Channel> {
        r.isLenient = true
        val out = ArrayList<Channel>()
        if (r.peek() != JsonToken.BEGIN_ARRAY) return out
        r.beginArray()
        while (r.hasNext()) {
            var id = ""; var name = ""; var cat = ""; var logo: String? = null; var epg: String? = null
            r.beginObject()
            while (r.hasNext()) {
                val key = r.nextName()
                if (r.peek() != JsonToken.STRING && r.peek() != JsonToken.NUMBER) {
                    r.skipValue()
                    continue
                }
                when (key) {
                    "stream_id" -> id = r.nextString()
                    "name" -> name = r.nextString().trim()
                    "category_id" -> cat = r.nextString()
                    "stream_icon" -> logo = r.nextString().ifBlank { null }
                    "epg_channel_id" -> epg = r.nextString().ifBlank { null }
                    else -> r.skipValue()
                }
            }
            r.endObject()
            if (id.isNotEmpty()) out += Channel(
                id = "xc:$id",
                name = name.ifBlank { "Channel $id" },
                group = groups[cat]?.ifBlank { null } ?: "Other",
                url = live(id, "ts"),
                altUrl = live(id, "m3u8"),
                logo = logo,
                epgId = epg,
            )
        }
        r.endArray()
        return out
    }

    /**
     * Every wanted channel's titles in one download, by guide id. Descriptions are left out, as this is only
     * searched and can run to a great many programmes.
     */
    suspend fun fullGuide(wanted: Set<String>): Map<String, List<Program>> {
        val url = base.newBuilder().addPathSegment("xmltv.php")
            .addQueryParameter("username", c.username).addQueryParameter("password", c.password).build()
        return http.fetch(Request.Builder().url(url).build()) { r ->
            unzip(r.body!!.byteStream()).use { XmltvParser.parse(it, wanted, System.currentTimeMillis(), SEARCH_HOURS, describe = false) }
        }
    }

    override suspend fun guide(channel: Channel): List<Program> {
        val id = channel.id.removePrefix("xc:")
        return getJson(api("get_short_epg", "stream_id" to id, "limit" to "24"))
            .obj?.get("epg_listings").arr.mapNotNull { e ->
                val o = e.obj ?: return@mapNotNull null
                Program(
                    title = decode(o.str("title")),
                    description = decode(o.str("description")),
                    start = (o.long("start_timestamp") ?: return@mapNotNull null) * 1000,
                    stop = (o.long("stop_timestamp") ?: return@mapNotNull null) * 1000,
                )
            }.sortedBy { it.start }
    }

    private fun decode(s: String?): String = s?.let {
        runCatching { android.util.Base64.decode(it, android.util.Base64.DEFAULT).decodeToString() }.getOrDefault(it)
    }.orEmpty()

    companion object {
        /** Accepts "host:8080", a bare domain, or a pasted full link to any page on the server. */
        fun normaliseServer(input: String): HttpUrl {
            val text = input.trim().let { if ("://" in it) it else "http://$it" }
            val url = text.toHttpUrl()
            val path = url.encodedPath.substringBefore("/player_api.php").substringBefore("/get.php").trimEnd('/')
            return url.newBuilder().encodedPath(path.ifEmpty { "/" }).query(null).fragment(null).build()
        }
    }
}

class M3uSource(private val c: IptvConfig, private val scope: CoroutineScope) : IptvSource {
    @Volatile private var guide: Map<String, List<Program>> = emptyMap()
    /** The playlist's films and episodes, from the same download as its channels. Kept in memory only. */
    @Volatile var vod: List<VodItem> = emptyList()
        private set
    private var guideJob: Job? = null
    @Volatile private var guideAt = 0L

    override suspend fun channels(): ChannelList {
        val list = http.fetch(Request.Builder().url(c.playlistUrl.trim()).build()) { r ->
            unzip(r.body!!.byteStream()).bufferedReader().use(M3uParser::parse)
        }
        vod = list.vod
        if (list.channels.isEmpty()) throw UserError("No live channels were found in that playlist.")
        val epg = c.epgUrl.trim().ifBlank { list.epgUrl }
        val due = guide.isEmpty() || System.currentTimeMillis() - guideAt > GUIDE_STALE_MS
        if (epg != null && due && guideJob?.isActive != true) guideJob = scope.launch {
            // A missing guide must never stop the channels from working, and a failed fetch keeps the last one.
            runCatching {
                val wanted = list.channels.mapNotNullTo(HashSet()) { it.epgId?.lowercase() }
                http.fetch(Request.Builder().url(epg).build()) { r ->
                    unzip(r.body!!.byteStream()).use { XmltvParser.parse(it, wanted, System.currentTimeMillis()) }
                }
            }.onSuccess {
                guide = it
                guideAt = System.currentTimeMillis()
            }
        }
        return ChannelList(list.channels, emptyList())
    }

    /** What has arrived of the guide, by guide id, without waiting. */
    fun listings(epgId: String): List<Program> = guide[epgId].orEmpty()

    override suspend fun guide(channel: Channel): List<Program> {
        // Only the first guide is waited for; a newer one takes its place when it arrives.
        if (guide.isEmpty()) guideJob?.join()
        val now = System.currentTimeMillis()
        return guide[channel.epgId?.lowercase()].orEmpty().filter { it.stop > now }
    }
}

object XmltvParser {
    private val time = Regex("""^(\d{14}|\d{12})\s*([+-])?(\d{2})?:?(\d{2})?""")

    /** Keeps only the next day for channels in the playlist, since full guides can be huge. */
    fun parse(input: InputStream, wanted: Set<String>, now: Long, hours: Int = 24, describe: Boolean = true): Map<String, List<Program>> {
        val out = HashMap<String, MutableList<Program>>()
        val p = Xml.newPullParser()
        p.setInput(input, null)
        while (p.next() != XmlPullParser.END_DOCUMENT) {
            if (p.eventType != XmlPullParser.START_TAG || p.name != "programme") continue
            val channel = p.getAttributeValue(null, "channel")?.lowercase() ?: continue
            if (channel !in wanted) continue
            val start = parseTime(p.getAttributeValue(null, "start")) ?: continue
            val stop = parseTime(p.getAttributeValue(null, "stop")) ?: (start + HOUR)
            if (stop < now || start > now + hours * HOUR) continue
            var title = ""
            var desc = ""
            while (!(p.next() == XmlPullParser.END_TAG && p.name == "programme")) {
                if (p.eventType == XmlPullParser.END_DOCUMENT) break
                if (p.eventType != XmlPullParser.START_TAG) continue
                when (p.name) {
                    "title" -> if (title.isEmpty()) title = p.nextText()
                    "desc" -> if (describe && desc.isEmpty()) desc = p.nextText()
                }
            }
            out.getOrPut(channel) { ArrayList() } += Program(title, desc, start, stop)
        }
        out.values.forEach { l -> l.sortBy { it.start } }
        return out
    }

    /** Parses XMLTV times such as "20261228183000 -0600"; no offset means UTC. */
    fun parseTime(s: String?): Long? {
        val m = time.find(s?.trim() ?: return null) ?: return null
        val d = m.groupValues[1].padEnd(14, '0')
        val cal = java.util.GregorianCalendar(java.util.TimeZone.getTimeZone("UTC")).apply {
            clear()
            set(
                d.substring(0, 4).toInt(), d.substring(4, 6).toInt() - 1, d.substring(6, 8).toInt(),
                d.substring(8, 10).toInt(), d.substring(10, 12).toInt(), d.substring(12, 14).toInt()
            )
        }
        val hours = m.groupValues[3].toIntOrNull() ?: 0
        val minutes = m.groupValues[4].toIntOrNull() ?: 0
        val offset = (hours * 60 + minutes) * 60_000L * if (m.groupValues[2] == "-") -1 else 1
        return cal.timeInMillis - offset
    }
}

sealed interface LiveState {
    data object Loading : LiveState
    data class Failed(val message: String) : LiveState
    class Ready(val channels: List<Channel>, serviceOrder: List<String> = emptyList()) : LiveState {
        /** In the service's order; groups it didn't list come last, as they first appear. */
        val groups: List<String> = channels.mapTo(LinkedHashSet()) { it.group }.let { used -> (serviceOrder.filter { it in used } + used).distinct() }
        val byId: Map<String, Channel> = channels.associateBy { it.id }

        /** With the person's names in place of the service's, and what they trim left off the rest. */
        fun renamed(names: Map<String, String>, trims: NameTrims, icons: Map<String, String> = emptyMap()): Ready =
            if (trims == NameTrims() && names.keys.none { it in byId } && icons.keys.none { it in byId }) this
            else Ready(channels.map { c ->
                val name = names[c.id] ?: trims.clean(c.listed)
                val logo = icons[c.id] ?: c.logo
                if (name == c.name && logo == c.logo) c else c.copy(name = name, logo = logo)
            }, groups)
    }
}

/** Finds a channel in whichever playlist it belongs to. */
fun Map<String, LiveState>.channel(id: String): Channel? = (this[id.substringBefore('/')] as? LiveState.Ready)?.byId?.get(id)

/** A channel's listings as last fetched, and when. */
@Serializable
data class Listings(val at: Long, val programs: List<Program>)

private const val MINUTE = 60_000L

/** Loads every playlist, each on its own so that one that's down doesn't affect the others. */
class IptvRepository(private val guideFile: File? = null) {
    private class Entry(val config: IptvConfig) {
        var job: Job? = null
        @Volatile var source: IptvSource? = null
        /** When the channels were last asked for, counting time asleep. */
        var askedAt = SystemClock.elapsedRealtime()
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _state = MutableStateFlow<Map<String, LiveState>>(emptyMap())
    private val names = MutableStateFlow<Map<String, String>>(emptyMap())
    private val trims = MutableStateFlow(NameTrims())
    private val icons = MutableStateFlow<Map<String, String>>(emptyMap())
    /** By playlist id. */
    val state: StateFlow<Map<String, LiveState>> = combine(_state, names, trims, icons) { lives, renames, cut, logos ->
        lives.mapValues { (id, l) -> if (l is LiveState.Ready && id != YOUTUBE) l.renamed(renames, cut, logos) else l }
    }.stateIn(scope, SharingStarted.Eagerly, emptyMap())

    /** Text the person has chosen to leave off channel names. */
    fun trim(cut: NameTrims) {
        trims.value = cut
    }

    /** The icons the person picked, by channel id. */
    fun icons(channels: Map<String, String>) {
        icons.value = channels
    }

    /** The person's own channel names, by channel id. */
    fun rename(channels: Map<String, String>) {
        names.value = channels
    }

    /** YouTube streams sit beside the playlists, though there is nothing to load for them. */
    fun youtube(channels: List<Channel>) {
        _state.update { if (channels.isEmpty()) it - YOUTUBE else it + (YOUTUBE to LiveState.Ready(channels)) }
    }

    private val entries = ConcurrentHashMap<String, Entry>()
    private val guideCache = ConcurrentHashMap<String, Listings>()
    private val guideSlots = Semaphore(3)
    /** How old listings may get before they are asked for again. */
    @Volatile var guideMaxAge = 3 * HOUR
    private val saving = Mutex()

    init {
        // What was fetched last time shows straight away, and saves asking for it all again.
        if (guideFile != null) scope.launch {
            runCatching { Json.decodeFromString<Map<String, Listings>>(guideFile.readText()) }
                .onSuccess { saved -> saved.forEach { (id, listings) -> guideCache.putIfAbsent(id, listings) } }
        }
    }

    private suspend fun saveGuide() {
        val file = guideFile ?: return
        saving.withLock {
            withContext(Dispatchers.IO) {
                runCatching {
                    val now = System.currentTimeMillis()
                    val keep = guideCache.filterValues { l -> l.programs.any { it.stop > now } }
                    val temp = File(file.path + ".tmp")
                    temp.writeText(Json.encodeToString(keep))
                    temp.renameTo(file)
                }
            }
        }
    }

    /** Where the whole-guide download for search has got to. [version] goes up as each one lands. */
    data class FullGuide(val loading: Boolean = false, val failed: Boolean = false, val version: Int = 0)

    private class Titles(val at: Long, val byId: Map<String, List<Program>>)

    private val titles = ConcurrentHashMap<String, Titles>()
    private val _fullGuide = MutableStateFlow(FullGuide())
    val fullGuide: StateFlow<FullGuide> = _fullGuide
    private var titlesJob: Job? = null

    /**
     * Fetches each Xtream service's whole guide, for search, unless what there is will still do. M3U playlists
     * already have theirs. It carries on if the person leaves search meanwhile.
     */
    @Synchronized
    fun loadFullGuides() {
        if (titlesJob?.isActive == true) return
        titlesJob = scope.launch {
            entries.forEach { (id, entry) ->
                val source = entry.source as? XtreamSource ?: return@forEach
                val now = System.currentTimeMillis()
                // Only the next few hours are kept, so it goes out of date sooner than the setting may say.
                val keep = minOf(guideMaxAge, 3 * HOUR)
                if (titles[id]?.let { now - it.at < keep } == true) return@forEach
                val channels = (_state.value[id] as? LiveState.Ready)?.channels ?: return@forEach
                _fullGuide.update { it.copy(loading = true) }
                val found = try {
                    source.fullGuide(channels.mapNotNullTo(HashSet()) { it.epgId?.lowercase() })
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Throwable) {
                    // Including running out of memory: a guide too big for the device must not take the app down.
                    null
                }
                if (entries[id] !== entry) return@forEach
                // After a failure it keeps what there was, and asks again in a quarter of an hour.
                titles[id] = if (!found.isNullOrEmpty()) Titles(now, found)
                else Titles(now - keep + 15 * MINUTE, titles[id]?.byId.orEmpty())
                _fullGuide.update { it.copy(failed = found.isNullOrEmpty(), version = it.version + 1) }
            }
            _fullGuide.update { it.copy(loading = false) }
        }
    }

    /** What search knows of a channel's listings: the whole guide where there is one, else what has been fetched. */
    fun searchListings(channel: Channel): List<Program> {
        val epg = channel.epgId?.lowercase()
        val whole = epg?.let { titles[channel.playlist]?.byId?.get(it) ?: (entries[channel.playlist]?.source as? M3uSource)?.listings(it) }
        return whole?.takeIf { it.isNotEmpty() } ?: cachedGuide(channel)
    }

    private fun forgetGuide(playlist: String) {
        titles.remove(playlist)
        guideCache.keys.removeAll { it.startsWith("$playlist/") }
    }

    /** Whether listings can be used without asking again. Ones that are running out are asked for sooner. */
    private fun fresh(l: Listings, now: Long): Boolean =
        now - l.at < 15 * MINUTE || now - l.at < guideMaxAge && l.programs.any { it.start > now + 60 * MINUTE }

    private fun create(c: IptvConfig): IptvSource =
        if (c.type == IptvType.XTREAM) XtreamSource(c) else M3uSource(c, scope)

    private suspend fun fetch(id: String, source: IptvSource): LiveState.Ready {
        val list = source.channels()
        return LiveState.Ready(list.channels.map { it.copy(id = "$id/${it.id}") }, list.groups)
    }

    /** Brings what's loaded in line with these playlists. Ones that didn't change are left alone. */
    @Synchronized
    fun load(wanted: List<Pair<String, IptvConfig>>) {
        val gone = entries.keys - wanted.map { it.first }.toSet()
        gone.forEach { entries.remove(it)?.job?.cancel() }
        _state.update { it - gone }
        wanted.forEach { (id, config) ->
            val old = entries[id]
            if (old?.config == config) return@forEach
            if (old != null) forgetGuide(id)
            start(id, config)
        }
    }

    @Synchronized
    fun reload(id: String) {
        entries[id]?.let {
            forgetGuide(id)
            start(id, it.config)
        }
    }

    /**
     * Fetches lists again once they're older than [maxAgeMs]. It happens quietly: the channels on screen stay until the
     * new ones arrive, and stay for good if the fetch fails or comes back empty. [force] fetches them,
     * and the guide, however new they are.
     */
    @Synchronized
    fun refreshStale(maxAgeMs: Long, force: Boolean = false) {
        val now = SystemClock.elapsedRealtime()
        entries.forEach { (id, entry) ->
            if (entry.job?.isActive == true || !force && now - entry.askedAt < maxAgeMs) return@forEach
            entry.askedAt = now
            entry.job = scope.launch {
                try {
                    val source = entry.source.takeUnless { force } ?: create(entry.config)
                    val fresh = fetch(id, source)
                    if (fresh.channels.isEmpty()) return@launch
                    entry.source = source
                    _state.update {
                        val old = it[id] as? LiveState.Ready
                        if (entries[id] !== entry || old != null && old.channels == fresh.channels && old.groups == fresh.groups) it
                        else it + (id to fresh)
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    // Tried again next time.
                }
            }
        }
    }

    private fun start(id: String, config: IptvConfig) {
        val entry = Entry(config)
        entries.put(id, entry)?.job?.cancel()
        _state.update { it + (id to LiveState.Loading) }
        entry.job = scope.launch {
            val result = try {
                val source = create(config)
                fetch(id, source).also { entry.source = source }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                LiveState.Failed(e.friendly())
            }
            _state.update { if (entries[id] === entry) it + (id to result) else it }
        }
    }

    /** Signs in and loads a playlist before it's saved. A failure leaves everything as it was. */
    suspend fun connect(id: String, config: IptvConfig) = withContext(Dispatchers.IO) {
        val source = create(config)
        val ready = fetch(id, source)
        entries.put(id, Entry(config).also { it.source = source })?.job?.cancel()
        forgetGuide(id)
        _state.update { it + (id to ready) }
    }

    /** The films and episodes in an M3U playlist, once it has loaded. */
    suspend fun playlistVod(id: String): List<VodItem> {
        val entry = entries[id] ?: return emptyList()
        if (entry.source == null) entry.job?.join()
        return (entry.source as? M3uSource)?.vod ?: throw UserError("That playlist hasn't loaded. Try Reload in Settings.")
    }

    /** What the guide last said, without waiting. Empty if it hasn't been asked. */
    fun cachedGuide(channel: Channel): List<Program> {
        val now = System.currentTimeMillis()
        return guideCache[channel.id]?.programs.orEmpty().filter { it.stop > now }
    }

    suspend fun guide(channel: Channel): List<Program> {
        val now = System.currentTimeMillis()
        val old = guideCache[channel.id]
        if (old != null && fresh(old, now)) return old.programs.filter { it.stop > now }
        val s = entries[channel.playlist]?.source ?: return cachedGuide(channel)
        val listings = try {
            Listings(now, guideSlots.withPermit { withContext(Dispatchers.Default) { s.guide(channel.copy(id = channel.id.substringAfter('/'))) } })
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // Keeps what there was, and asks again in a quarter of an hour.
            Listings(now, old?.programs.orEmpty())
        }
        guideCache[channel.id] = listings
        return listings.programs.filter { it.stop > now }
    }

    /**
     * Fetches the listings these channels lack, in the order given and two at a time, so that they are there before
     * the guide reaches them. [pause] is waited on before each one.
     */
    suspend fun prefetch(channels: List<Channel>, pause: suspend () -> Unit) {
        val now = System.currentTimeMillis()
        val due = ConcurrentLinkedQueue(channels.filter { c -> entries[c.playlist]?.source != null && guideCache[c.id]?.let { fresh(it, now) } != true })
        if (due.isEmpty()) return
        coroutineScope {
            repeat(2) {
                launch {
                    while (true) {
                        pause()
                        guide(due.poll() ?: break)
                    }
                }
            }
        }
        saveGuide()
    }
}
