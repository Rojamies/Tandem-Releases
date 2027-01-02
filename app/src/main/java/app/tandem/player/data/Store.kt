package app.tandem.player.data

import app.tandem.player.iptv.NameTrims
import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.AtomicFile
import android.util.Log
import app.tandem.player.addons.Meta
import app.tandem.player.iptv.VodFilter
import app.tandem.player.playback.AudioLanguage
import app.tandem.player.playback.EngineKind
import app.tandem.player.ui.today
import app.tandem.player.ui.withShowTick
import java.io.File
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.updateAndGet
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString

@Serializable
enum class IptvType { XTREAM, M3U }

@Serializable
data class IptvConfig(
    val type: IptvType,
    val server: String = "",
    val username: String = "",
    val password: String = "",
    val playlistUrl: String = "",
    val epgUrl: String = "",
)

@Serializable
enum class GroupSort(val label: String) { SERVICE("Per the service"), NAME("A to Z"), MANUAL("Manual") }

// Live TV's own groups. Not text a service could use as a group's name.
const val ALL_GROUP = "\u0000all"
const val FAVOURITES_GROUP = "\u0000favourites"
const val YOUTUBE_GROUP = "\u0000youtube"

enum class StartLive(val label: String) { OFF("Off"), APP("When the app opens"), LIVE_TAB("When I open Live TV") }

enum class GuideStart(val label: String) { FAVOURITES("Favourites"), ALL("All channels"), LAST("Last used") }

enum class BufferSize(val label: String) { LOW("Low"), NORMAL("Normal"), HIGH("High") }

/** One IPTV service, and how the person wants its groups shown. */
@Serializable
data class IptvPlaylist(
    val id: String,
    val name: String,
    val config: IptvConfig,
    val hidden: Set<String> = emptySet(),
    val sort: GroupSort = GroupSort.SERVICE,
    val manual: List<String> = emptyList(),
    /** Single channels that stay out of the lists, by channel id. */
    val hiddenChannels: Set<String> = emptySet(),
    /** The person's own names for groups, by the service's name for each. */
    val groupNames: Map<String, String> = emptyMap(),
    /** The person's own names for channels, by channel id. */
    val channelNames: Map<String, String> = emptyMap(),
    /** Channel icons the person picked, by channel id, as web addresses. */
    val channelLogos: Map<String, String> = emptyMap(),
    /** Whether this service's films and shows are offered among the streams. */
    val vod: Boolean = true,
    val hiddenMovieGroups: Set<String> = emptySet(),
    val hiddenShowGroups: Set<String> = emptySet(),
    /** Whether Live TV lists Favourites and All channels above this service's groups. */
    val showFavourites: Boolean = true,
    val showAll: Boolean = true,
    /** Where the YouTube group goes in that list, counted from the top. Null puts it above the service's groups. */
    val youtubeAt: Int? = null,
) {
    /** What Live TV lists for this service, given its groups that have something to show. */
    fun groupList(service: List<String>, youtube: Boolean): List<String> {
        val own = listOfNotNull(FAVOURITES_GROUP.takeIf { showFavourites }, ALL_GROUP.takeIf { showAll })
        val list = own + service
        if (!youtube) return list
        val at = (youtubeAt ?: own.size).coerceIn(0, list.size)
        return list.take(at) + YOUTUBE_GROUP + list.drop(at)
    }

    /** The same service with the YouTube group moved a place up ([by] -1) or down (1) in that list. */
    fun moveYouTube(service: List<String>, by: Int): IptvPlaylist {
        val list = groupList(service, true)
        val to = (list.indexOf(YOUTUBE_GROUP) + by).coerceIn(0, list.lastIndex)
        // At the bottom it stays at the bottom, however many groups the service adds.
        return copy(youtubeAt = if (to == list.lastIndex) Int.MAX_VALUE else to)
    }

    fun groupName(group: String): String = groupNames[group] ?: group

    /** Every group in the chosen order, given the order the service uses. */
    fun arrange(groups: List<String>): List<String> = when (sort) {
        GroupSort.SERVICE -> groups
        GroupSort.NAME -> groups.sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER, ::groupName))
        // Groups the service added since then go last.
        GroupSort.MANUAL -> groups.toSet().let { known -> manual.filter { it in known }.distinct() } + (groups - manual.toSet())
    }

    fun visible(groups: List<String>): List<String> = arrange(groups).filter { it !in hidden }
}

/** The orders favourite films and shows can be listed in. */
@Serializable
enum class TitleSort(val label: String) {
    ADDED("Recently added"), OLDEST("First added"), NAME("A to Z"), NAME_REVERSE("Z to A"),
    NEWEST("Newest release"), EARLIEST("Oldest release"), WATCHED("Recently watched"),
}

/** [titles] as saved, newest first, put in the chosen order. Ties and unknowns keep the saved order. */
fun AppState.sorted(titles: List<SavedTitle>, sort: TitleSort): List<SavedTitle> {
    fun year(t: SavedTitle) = t.year?.take(4)?.toIntOrNull()
    val name = compareBy<SavedTitle, String>(String.CASE_INSENSITIVE_ORDER) { it.name }
    return when (sort) {
        TitleSort.ADDED -> titles
        TitleSort.OLDEST -> titles.reversed()
        TitleSort.NAME -> titles.sortedWith(name)
        TitleSort.NAME_REVERSE -> titles.sortedWith(name.reversed())
        TitleSort.NEWEST -> titles.sortedByDescending { year(it) ?: 0 }
        TitleSort.EARLIEST -> titles.sortedBy { year(it) ?: Int.MAX_VALUE }
        TitleSort.WATCHED -> {
            val played = progress.groupBy { it.metaId }.mapValues { (_, same) -> same.maxOf { it.updatedAt } }
            titles.sortedByDescending { maxOf(played[it.id] ?: 0, marks[it.id]?.takeIf { m -> m.watched }?.at ?: 0) }
        }
    }
}

/** A YouTube livestream added to Live TV. */
@Serializable
data class YouTubeLink(val id: String, val name: String, val author: String = "", val thumbnail: String? = null)

/** A YouTube channel to show in Live TV while it streams. [uploads] is the list of its videos. */
@Serializable
data class YouTubeChannel(val id: String, val name: String, val uploads: String, val logo: String? = null)

/** A film or show the person marked as a favourite. */
@Serializable
data class SavedTitle(val id: String, val type: String, val name: String, val poster: String? = null, val year: String? = null)

@Serializable
data class Progress(
    /** Video id: an IMDb id, or "tt123:1:2" for an episode. */
    val key: String,
    val title: String,
    val subtitle: String = "",
    val poster: String? = null,
    val type: String = "",
    val metaId: String = "",
    val positionMs: Long = 0,
    val durationMs: Long = 0,
    val updatedAt: Long = 0,
    /** The stream that was played, so Continue watching can go back into it. */
    val source: StreamRef? = null,
    /** The audio track the person picked, by name. */
    val audio: String? = null,
) {
    val fraction: Float
        get() = if (durationMs > 0) (positionMs.toFloat() / durationMs).coerceIn(0f, 1f) else 0f
    val finished: Boolean get() = fraction > 0.93f
}

/** Enough to find a stream again. Its link isn't kept, since links expire and can hold private details. */
@Serializable
data class StreamRef(val addon: String, val name: String, val description: String = "", val bingeGroup: String? = null)

/** The audio picked for this video, or else last picked for another episode of the same show. */
fun AppState.pickedAudio(key: String, metaId: String): String? =
    (progress.firstOrNull { it.key == key && it.audio != null } ?: progress.firstOrNull { it.metaId == metaId && it.audio != null })?.audio

/** Watched or not, set by finishing a video or by hand. [at] decides between this and older progress or marks. */
@Serializable
data class Mark(val watched: Boolean, val at: Long)

/** What to show for a video: whether it has been watched, and where to pick it up. */
data class WatchState(val watched: Boolean, val resume: Progress?)

/** Progress from before the person's latest mark no longer counts. */
fun watchState(progress: Progress?, mark: Mark?): WatchState {
    val current = progress?.takeIf { mark == null || it.updatedAt > mark.at }
    return WatchState(
        watched = mark?.watched == true || current?.finished == true,
        resume = current?.takeIf { !it.finished && it.positionMs > 30_000 },
    )
}

/** What Continue watching lists once: a film, or a whole show. */
val Progress.continueId: String get() = if (type == "movie") key else metaId

/** Takes it off Continue watching, keeping where it was up to. The newest 500 are remembered. */
fun AppState.withDismissed(p: Progress, now: Long): AppState =
    copy(dismissed = (dismissed - p.continueId + (p.continueId to maxOf(now, p.updatedAt))).entries.toList().takeLast(500).associate { it.key to it.value })

fun AppState.watch(key: String): WatchState = watchState(progress.firstOrNull { it.key == key }, marks[key])

fun AppState.withProgress(p: Progress): AppState = copy(
    progress = (listOf(p) + progress.filter { it.key != p.key }).take(200),
    // Kept apart from progress, which only holds the latest 200.
    marks = if (p.finished) marks + (p.key to Mark(true, p.updatedAt)) else marks,
)

fun AppState.withWatched(keys: List<String>, watched: Boolean, now: Long): AppState = copy(
    progress = progress.filter { it.key !in keys },
    marks = marks + keys.associateWith { Mark(watched, now) },
)

/**
 * YouTube lets no app choose a resolution, but its player picks one to suit its own size. So it is laid
 * out [height] pixels tall, whatever room it has, and then scaled to fit. Zero leaves it as it is.
 */
enum class YouTubeQuality(val label: String, val height: Int) { AUTO("Auto", 0), HIGHER("Higher", 1440), LOWER("Lower", 480) }

@Serializable
data class AppState(
    val playlists: List<IptvPlaylist> = emptyList(),
    /** Favourite channels in the person's order. Channel ids start with their playlist's id. */
    val channels: List<String> = emptyList(),
    /** Favourite films and shows, newest first. */
    val titles: List<SavedTitle> = emptyList(),
    /** The channels watched last, newest first. */
    val recent: List<String> = emptyList(),
    /** Add-on links, most important first. */
    val addons: List<String> = emptyList(),
    /** Catalogues that stay off Home, as [app.tandem.player.addons.Addon.shownOnHome] reads them. */
    val offHome: Set<String> = emptySet(),
    val progress: List<Progress> = emptyList(),
    /** By video id, as in [Progress.key]. Combined between devices like the history, newest first. */
    val marks: Map<String, Mark> = emptyMap(),
    /**
     * When each film or show was taken off Continue watching, by [continueId]. Playing it again brings it back.
     * Combined between devices like the history, newest first.
     */
    val dismissed: Map<String, Long> = emptyMap(),
    val autoplayNext: Boolean = true,
    /** Read-only GitHub token for update checks, needed while the repository is private. */
    val githubToken: String? = null,
    /** YouTube livestreams shown in Live TV. */
    val youtube: List<YouTubeLink> = emptyList(),
    val youtubeChannels: List<YouTubeChannel> = emptyList(),
    /** The person's own Google API key, for finding out which channels are live. */
    val youtubeKey: String? = null,
    /** When each synced part last changed, by [Section] name. */
    val changed: Map<String, Long> = emptyMap(),
    // The rest belongs to this device and is never sent.
    /** TVs: the quality asked of YouTube's player. */
    val youtubeQuality: YouTubeQuality = YouTubeQuality.AUTO,
    /** TVs: OK on a channel in the guide plays it in the preview first, and again for full screen. */
    val guidePreviewFirst: Boolean = false,
    /** TVs: how many half hours the guide shows across. */
    val guideSlots: Int = 4,
    /** TVs: how many hours the guide's listings are kept before being fetched again. */
    val guideRefreshHours: Int = 3,
    /** TVs: how many channels the guide fits on screen. */
    val guideRows: Int = 6,
    /** Whether the channel watched last starts by itself. */
    val startLive: StartLive = StartLive.OFF,
    /** TVs: the group the guide opens on, and the one last chosen there. */
    val guideStart: GuideStart = GuideStart.FAVOURITES,
    val lastGroup: String = "",
    /** How much of a live channel is held ready. More rides out a weak connection, and starts slower. */
    val liveBuffer: BufferSize = BufferSize.NORMAL,
    /** Seconds the info card stays up over a live channel. */
    val infoSeconds: Int = 5,
    /** Synced. Text left off channel names. */
    val nameTrims: NameTrims = NameTrims(),
    /** Synced. Channels without an icon are given one from an online collection, by name. */
    val findLogos: Boolean = true,
    /** The player for movies and shows. */
    val engine: EngineKind = EngineKind.VLC,
    /** The player for live TV. */
    val liveEngine: EngineKind = EngineKind.EXO,
    /** Phones only: keeps the video in a corner after leaving the player, or the app. */
    val miniPlayer: Boolean = true,
    /**
     * Phones only: keeps the sound going with the screen off. Without [miniPlayer], also after leaving
     * the app.
     */
    val backgroundPlay: Boolean = false,
    /** Fills the whole screen, even if that changes the picture's shape. */
    val stretch: Boolean = false,
    /** How often channel lists are fetched again while the app is open. Zero turns that off. */
    val refreshMinutes: Int = 30,
    /** Fetch them when the app is opened again, even if it was still in memory. */
    val refreshOnOpen: Boolean = true,
    /** Wait for a full-screen player to close before refreshing. */
    val holdRefresh: Boolean = true,
    /** The order of favourite films and shows in the library. */
    val titleSort: TitleSort = TitleSort.ADDED,
    val audioLanguage: AudioLanguage = AudioLanguage.ENGLISH,
    /** TV: the version number in the corner of the menus. */
    val showVersion: Boolean = true,
    /** TV: a clock over everything, and how it looks. */
    val showClock: Boolean = false,
    val clockSize: ClockSize = ClockSize.MEDIUM,
    val clockPlace: ClockPlace = ClockPlace.TOP_RIGHT,
    val clockFade: ClockFade = ClockFade.NONE,
    val timeStyle: TimeStyle = TimeStyle.DEVICE,
    /** TV: how big movie and show posters are. */
    val posterSize: PosterSize = PosterSize.MEDIUM,
    /** TV: remote buttons that work while watching live TV. */
    val lastChannelButton: RemoteButton = RemoteButton.RIGHT,
    val recentButton: RemoteButton = RemoteButton.LEFT,
    /** Seconds a live channel may stand still before it is loaded again. Zero turns that off. */
    val reloadSeconds: Int = 5,
    /** Picture size and rate of channels that have been watched here, by channel id. */
    val specs: Map<String, String> = emptyMap(),
    /** What was last searched for on this device, newest first. */
    val searches: List<String> = emptyList(),
    /** Whether a TV offers to search by voice. */
    val voiceSearch: Boolean = true,
    /** What's kept out of the IPTV streams. */
    val vodFilter: VodFilter = VodFilter(),
    /** Whether the list of streams opens on the IPTV tab. */
    val iptvFirst: Boolean = false,
    /** How far a double tap on a phone moves through a movie or episode. */
    val tapSeekSeconds: Int = 10,
    val sync: SyncState = SyncState(),
    // Only read from saves made before 0.4, by [migrate].
    val iptv: IptvConfig? = null,
    val favourites: Set<String> = emptySet(),
)

@Serializable
data class SyncState(
    val id: String = "",
    /** On a TV: the secret in its pairing code. */
    val key: String = "",
    /** On a TV: whether a phone has paired. */
    val paired: Boolean = false,
    /** On a phone: the TVs it sends to. */
    val peers: List<Peer> = emptyList(),
)

@Serializable
data class Peer(val id: String, val name: String, val key: String, val host: String, val port: Int)

/** The parts that sync between devices, each on its own so a change to one never undoes another. */
enum class Section(val read: (AppState) -> Any?, val copy: (from: AppState, to: AppState) -> AppState) {
    PLAYLISTS({ it.playlists }, { f, t -> t.copy(playlists = f.playlists) }),
    CHANNELS({ it.channels }, { f, t -> t.copy(channels = f.channels) }),
    TITLES({ it.titles }, { f, t -> t.copy(titles = f.titles) }),
    RECENT({ it.recent }, { f, t -> t.copy(recent = f.recent) }),
    ADDONS({ it.addons to it.offHome }, { f, t -> t.copy(addons = f.addons, offHome = f.offHome) }),
    PREFERENCES({ it.autoplayNext }, { f, t -> t.copy(autoplayNext = f.autoplayNext) }),
    UPDATES({ it.githubToken }, { f, t -> t.copy(githubToken = f.githubToken) }),
    LOGOS({ it.findLogos }, { f, t -> t.copy(findLogos = f.findLogos) }),
    NAME_TRIMS({ it.nameTrims }, { f, t -> t.copy(nameTrims = f.nameTrims) }),
    VOD_FILTER({ it.vodFilter }, { f, t -> t.copy(vodFilter = f.vodFilter) }),
    YOUTUBE(
        { Triple(it.youtube, it.youtubeChannels, it.youtubeKey) },
        { f, t -> t.copy(youtube = f.youtube, youtubeChannels = f.youtubeChannels, youtubeKey = f.youtubeKey) },
    ),
}

/**
 * Brings a save from 0.3 up to date. Both of someone's devices do this separately, so the result has
 * to be the same on each: hence the fixed playlist id and the kept times.
 */
fun migrate(s: AppState): AppState {
    var out = s.copy(progress = s.progress.filter { it.type != "library" }, iptv = null, favourites = emptySet())
    if (s.iptv != null && s.playlists.isEmpty()) out = out.copy(
        playlists = listOf(IptvPlaylist("main", s.iptv.defaultName(), s.iptv)),
        channels = s.favourites.map { "main/$it" },
        changed = out.changed + ("PLAYLISTS" to (s.changed["IPTV"] ?: 1L)) + ("CHANNELS" to (s.changed["FAVOURITES"] ?: 1L)),
    )
    // Videos finished before marks existed.
    out = out.copy(marks = out.progress.filter { it.finished && it.key !in out.marks }.associate { it.key to Mark(true, it.updatedAt) } + out.marks)
    // A device still on 0.3 would take a time without its data to mean "signed out".
    val current = Section.entries.map { it.name }
    return out.copy(changed = out.changed.filterKeys { it in current })
}

fun IptvConfig.defaultName(): String =
    (if (type == IptvType.XTREAM) server else playlistUrl).substringAfter("://").substringBefore('/').substringBefore(':').ifBlank { "Live TV" }

fun stamp(old: AppState, new: AppState, now: Long): AppState {
    val touched = Section.entries.filter { it.read(old) != it.read(new) }
    return if (touched.isEmpty()) new else new.copy(changed = new.changed + touched.associate { it.name to now })
}

/** The newest version of each part wins, and watch history is combined. [theirsWinTies] settles equal times. */
fun merge(mine: AppState, theirs: AppState, theirsWinTies: Boolean): AppState {
    var out = mine
    for (s in Section.entries) {
        val t = theirs.changed[s.name] ?: 0
        val m = mine.changed[s.name] ?: 0
        if (t > m || theirsWinTies && t > 0 && t == m) out = s.copy(theirs, out).let { it.copy(changed = it.changed + (s.name to t)) }
    }
    val progress = (mine.progress + theirs.progress).filter { it.type != "library" }.groupBy { it.key }.map { (_, same) -> same.maxBy { it.updatedAt } }
        .sortedByDescending { it.updatedAt }.take(200)
    val marks = mine.marks.toMutableMap()
    for ((key, t) in theirs.marks) {
        val m = marks[key]
        if (m == null || t.at > m.at || theirsWinTies && t.at == m.at) marks[key] = t
    }
    val dismissed = mine.dismissed.toMutableMap()
    for ((id, at) in theirs.dismissed) if (at > (dismissed[id] ?: 0)) dismissed[id] = at
    return out.copy(progress = progress, marks = marks, dismissed = dismissed)
}

/** What is sent: everything except what belongs to one device. */
/** With [text] at the front, once, whatever its capitals. Ten are kept. */
fun List<String>.noting(text: String): List<String> {
    val t = text.trim()
    return if (t.isEmpty()) this else (listOf(t) + filterNot { it.equals(t, true) }).take(10)
}

fun AppState.shared() = copy(sync = SyncState(), engine = EngineKind.VLC, liveEngine = EngineKind.EXO, miniPlayer = true, backgroundPlay = false, stretch = false, refreshMinutes = 30, refreshOnOpen = true, holdRefresh = true, titleSort = TitleSort.ADDED, audioLanguage = AudioLanguage.ENGLISH,
    showVersion = true, showClock = false, clockSize = ClockSize.MEDIUM, clockPlace = ClockPlace.TOP_RIGHT, clockFade = ClockFade.NONE,
    timeStyle = TimeStyle.DEVICE, posterSize = PosterSize.MEDIUM, lastChannelButton = RemoteButton.RIGHT, recentButton = RemoteButton.LEFT,
    reloadSeconds = 5, specs = emptyMap(), searches = emptyList(), voiceSearch = true, iptvFirst = false, tapSeekSeconds = 10, youtubeQuality = YouTubeQuality.AUTO, guidePreviewFirst = false, guideSlots = 4, guideRefreshHours = 3, guideRows = 6,
    startLive = StartLive.OFF, guideStart = GuideStart.FAVOURITES, lastGroup = "", liveBuffer = BufferSize.NORMAL, infoSeconds = 5)

/**
 * All settings, sign-ins and watch history, kept in one file that is encrypted with a key held in
 * the Android Keystore, so passwords and tokens are never on disk in the clear.
 */
class Store(context: Context) {
    private val file = AtomicFile(File(context.filesDir, "state.bin"))
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO.limitedParallelism(1))
    private var unreadable = false
    private val _state = MutableStateFlow(prepare(read()))
    val state: StateFlow<AppState> = _state.asStateFlow()

    init {
        // The first value is written too, so what an update no longer uses, such as old sign-ins, is erased.
        scope.launch { _state.drop(if (unreadable) 1 else 0).collect { write(it) } }
    }

    fun update(change: (AppState) -> AppState) = _state.update { old -> stamp(old, change(old), System.currentTimeMillis()) }

    /** Takes in another device's state and returns the result. */
    fun mergeIn(theirs: AppState, theirsWinTies: Boolean): AppState = _state.updateAndGet { merge(it, theirs, theirsWinTies) }

    fun saveProgress(p: Progress) = update { it.withProgress(p) }

    fun setWatched(keys: List<String>, watched: Boolean) = update { it.withWatched(keys, watched, System.currentTimeMillis()) }

    fun tickShow(meta: Meta) = update { it.withShowTick(meta, today(), System.currentTimeMillis()) }

    fun toggleChannel(id: String) = update { s -> s.copy(channels = if (id in s.channels) s.channels - id else s.channels + id) }

    fun toggleTitle(t: SavedTitle) = update { s ->
        s.copy(titles = if (s.titles.any { it.id == t.id }) s.titles.filter { it.id != t.id } else listOf(t) + s.titles)
    }

    fun watched(channelId: String) = update { s -> s.copy(recent = (listOf(channelId) + (s.recent - channelId)).take(6)) }

    fun dismiss(p: Progress) = update { it.withDismissed(p, System.currentTimeMillis()) }

    fun forgetRecent(channelId: String) = update { s -> s.copy(recent = s.recent - channelId) }

    fun noteSearch(text: String) = update { s -> s.copy(searches = s.searches.noting(text)) }

    fun removeSearch(text: String) = update { s -> s.copy(searches = s.searches - text) }

    fun clearSearches() = update { s -> s.copy(searches = emptyList()) }

    /** Keeps the newest 500, and doesn't forget a rate when only the size is known this time. */
    fun noteSpec(channelId: String, spec: String) = update { s ->
        val old = s.specs[channelId]
        if (old == spec || old != null && old.startsWith("$spec ·")) s
        else s.copy(specs = (s.specs - channelId + (channelId to spec)).entries.toList().takeLast(500).associate { it.key to it.value })
    }

    fun updatePlaylist(id: String, change: (IptvPlaylist) -> IptvPlaylist) = update { s ->
        s.copy(playlists = s.playlists.map { if (it.id == id) change(it) else it })
    }

    fun removePlaylist(id: String) = update { s ->
        fun List<String>.rest() = filter { !it.startsWith("$id/") }
        s.copy(playlists = s.playlists.filter { it.id != id }, channels = s.channels.rest(), recent = s.recent.rest())
    }

    /** Gives this device an identity, and dates what was set up before syncing existed. */
    private fun prepare(saved: AppState): AppState {
        val s = migrate(saved)
        val empty = AppState()
        val undated = Section.entries.filter { it.name !in s.changed && it.read(s) != it.read(empty) }
        val sync = if (s.sync.id.isNotEmpty()) s.sync else s.sync.copy(id = java.util.UUID.randomUUID().toString().take(8))
        return s.copy(changed = s.changed + undated.associate { it.name to 1L }, sync = sync)
    }

    private fun key(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").run {
            init(
                KeyGenParameterSpec.Builder(
                    ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
                )
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .build()
            )
            generateKey()
        }
    }

    private fun read(): AppState {
        if (!file.baseFile.exists()) return AppState()
        return runCatching {
            val bytes = file.readFully()
            val cipher = Cipher.getInstance(TRANSFORM)
            cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, bytes, 0, IV_SIZE))
            val plain = cipher.doFinal(bytes, IV_SIZE, bytes.size - IV_SIZE)
            json.decodeFromString<AppState>(plain.decodeToString())
        }.getOrElse {
            Log.w("Store", "Saved state could not be read; starting fresh", it)
            unreadable = true
            AppState()
        }
    }

    private fun write(s: AppState) {
        var out: java.io.FileOutputStream? = null
        try {
            val cipher = Cipher.getInstance(TRANSFORM)
            cipher.init(Cipher.ENCRYPT_MODE, key())
            val data = cipher.doFinal(json.encodeToString(s).encodeToByteArray())
            out = file.startWrite()
            out.write(cipher.iv)
            out.write(data)
            file.finishWrite(out)
        } catch (e: Exception) {
            out?.let { file.failWrite(it) }
            Log.e("Store", "Could not save state", e)
        }
    }

    private companion object {
        const val ALIAS = "tandem_state"
        const val TRANSFORM = "AES/GCM/NoPadding"
        const val IV_SIZE = 12
    }
}
