package app.tandem.player.ui

import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.flow.first
import app.tandem.player.data.StartLive
import app.tandem.player.playback.NowPlaying
import android.os.SystemClock
import app.tandem.player.playback.YouTubeEngine
import app.tandem.player.graph
import kotlinx.coroutines.delay
import androidx.compose.ui.platform.LocalContext
import androidx.compose.runtime.collectAsState
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.LiveTv
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import app.tandem.player.addons.AddonStream
import app.tandem.player.addons.Episode
import app.tandem.player.addons.Meta
import app.tandem.player.addons.Subtitle
import app.tandem.player.iptv.Channel
import app.tandem.player.iptv.isYouTube
import kotlin.math.roundToInt

enum class Tab(val label: String, val icon: ImageVector, val accent: Color) {
    HOME("Home", Icons.Filled.Home, Color.White),
    LIVE("Live TV", Icons.Filled.LiveTv, Live),
    LIBRARY("Library", Icons.Filled.Star, OnDemand),
    SEARCH("Search", Icons.Filled.Search, Color.White),
    SETTINGS("Settings", Icons.Filled.Settings, Color.White),
}

data class VodRequest(
    val key: String,
    val title: String,
    val subtitle: String,
    val poster: String?,
    val type: String,
    val metaId: String,
    val url: String,
    val headers: Map<String, String> = emptyMap(),
    val subtitles: List<Subtitle> = emptyList(),
    /** What this came from, so the player can work out what follows. */
    val meta: Meta? = null,
    val episode: Episode? = null,
    val stream: AddonStream? = null,
)

sealed class Screen(val key: String) {
    class Details(val type: String, val id: String) : Screen("details/$type/$id")
    class Streams(val meta: Meta, val episode: Episode?) : Screen("streams/${episode?.id ?: meta.id}")
    class Vod(request: VodRequest) : Screen("vod/${request.key}") {
        /** Changes in place when the next episode starts while the app is in the background. */
        var request by mutableStateOf(request)
    }
    class LivePlayer(channels: List<Channel>, start: Int) : Screen("live") {
        /** The channels that up and down move through, and the one that's on. */
        var channels by mutableStateOf(channels)
        var index by mutableIntStateOf(start.coerceIn(channels.indices))
        /** Whether YouTube's player is on, which has to stay in full view. */
        val youtube: Boolean get() = this.channels[index].isYouTube
    }
    /** Adds a playlist, or edits the one with this id. */
    class IptvLogin(val id: String?) : Screen("iptv/$id")
    class Groups(val playlistId: String) : Screen("groups/$playlistId")
    class GroupChannels(val playlistId: String, val group: String) : Screen("group-channels/$playlistId/$group")
    /** One add-on's list as a full grid, opened from its row on Home. */
    class Catalog(val addon: String, val type: String, val id: String) : Screen("catalog/$addon/$type/$id")
    class VodGroups(val playlistId: String, val movies: Boolean) : Screen("vod-groups/$playlistId/$movies")
    data object ChannelOrder : Screen("channel-order")
    class HomeRows(val addon: String) : Screen("home-rows/$addon")
    data object Pair : Screen("pair")
    data object AddonWeb : Screen("addon-web")
    class SettingsPage(val group: SettingsGroup) : Screen("settings/${group.name}")
}

class Nav {
    var tab by mutableStateOf(Tab.HOME)
    val stack = mutableStateListOf<Screen>()
    val focus = HashMap<String, String>()
    val pages = HashMap<String, PagedTitles>()
    val search = SearchState()
    /** The episode to offer after a finished one, by the finished one's id. Kept so Home doesn't jump. */
    val nextUp = mutableStateMapOf<String, Episode>()
    var returning = false
        private set
    /** Screens whose saved state should be thrown away. */
    val dropped = ArrayList<String>()

    /** A player shrunk to the corner while the person looks around. */
    var mini by mutableStateOf<Screen?>(null)
    /** How far it has been dragged from its corner, in pixels. */
    var miniOffset by mutableStateOf(Offset.Zero)
    /** When the sleep timer stops playback, counting time asleep. Null is off. */
    var sleepAt by mutableStateOf<Long?>(null)
        private set

    fun sleep(minutes: Int) {
        sleepAt = if (minutes == 0) null else SystemClock.elapsedRealtime() + minutes * 60_000L
    }

    /** Whether the app has only just been opened, so the last channel may start by itself. */
    var justOpened = false

    /** Ends whatever is playing, as the sleep timer does. */
    fun stopPlayback() {
        sleepAt = null
        // A phone playing in the background redraws nothing, so its player is also told directly.
        if (NowPlaying.info.value?.playing == true) NowPlaying.toggle()
        mini = null
        when (stack.lastOrNull()) {
            is Screen.Vod -> leavePlayer()
            is Screen.LivePlayer -> back()
            else -> Unit
        }
    }

    /** TV: where the guide has made room for the playing channel, while the guide is on screen. */
    var previewSlot by mutableStateOf<Rect?>(null)
    /** Whether the app is in its picture-in-picture window. */
    var inPip by mutableStateOf(false)

    var isTv = false
    /** TV: whether the tabs at the side are on screen. They slide away once focus moves past them. */
    var railOpen by mutableStateOf(true)
    /** TV: counts the tabs picked, each of which moves focus into what it shows. */
    var picked by mutableIntStateOf(0)

    /** Leaves a player with Back, shrinking it to the corner if [dock]. */
    fun exitPlayer(dock: Boolean) {
        val s = stack.lastOrNull()
        // On a TV, a live channel carries on in a small preview while the guide is browsed.
        val listen = isTv && s is Screen.LivePlayer && tab == Tab.LIVE
        val youtube = s is Screen.LivePlayer && s.youtube
        if (!youtube && (listen || dock && (s is Screen.Vod || s is Screen.LivePlayer))) mini = s
        if (s is Screen.Vod) leavePlayer() else back()
    }

    fun expand() {
        val s = mini ?: return
        mini = null
        stack += s
    }

    fun open(s: Screen) {
        // The channel still playing behind the guide changes to the one picked, without a second connection.
        val playing = mini
        if (isTv && s is Screen.LivePlayer && playing is Screen.LivePlayer) {
            playing.channels = s.channels
            playing.index = s.index
            mini = null
            stack += playing
            return
        }
        // Only one thing plays at a time.
        if (s is Screen.Vod || s is Screen.LivePlayer) mini = null
        focus.remove(s.key)
        stack += s
    }

    /** TV: plays a channel in the guide's preview without leaving the guide. */
    fun preview(s: Screen.LivePlayer) {
        val playing = mini
        if (playing is Screen.LivePlayer) {
            playing.channels = s.channels
            playing.index = s.index
        } else mini = s
    }

    /** Swaps the current screen, so going back skips it. */
    fun replace(s: Screen) {
        stack.removeAt(stack.lastIndex)
        open(s)
    }

    fun back() {
        if (stack.isEmpty()) return
        dropped += stack.removeAt(stack.lastIndex).key
        returning = true
    }

    /** Goes from the player to the page of the show or film, past the list of streams. */
    fun leavePlayer() {
        while (stack.lastOrNull() is Screen.Vod || stack.lastOrNull() is Screen.Streams) dropped += stack.removeAt(stack.lastIndex).key
        returning = true
    }

    /** The screen placing its first focus. Any key press ends that. */
    var screenFocus: ScreenFocus? = null

    /** Gets every remote or keyboard key before the focused item does. True means it was used. */
    var keys: ((android.view.KeyEvent) -> Boolean)? = null

    @Composable
    fun CaptureKeys(onKey: (android.view.KeyEvent) -> Boolean) {
        val current by rememberUpdatedState(onKey)
        DisposableEffect(Unit) {
            val mine: (android.view.KeyEvent) -> Boolean = { current(it) }
            keys = mine
            onDispose { if (keys === mine) keys = null }
        }
    }

    /** Leaves the player for the next episode, so that going back leads to that one and not the last. */
    fun advance(meta: Meta, episode: Episode, request: VodRequest?) {
        // A small player changes episode where it is, without moving what's behind it.
        if (mini != null) {
            request?.let { mini = Screen.Vod(it) }
            return
        }
        if (inPip && request == null) return
        while (stack.lastOrNull() is Screen.Vod || stack.lastOrNull() is Screen.Streams) dropped += stack.removeAt(stack.lastIndex).key
        (stack.lastOrNull() as? Screen.Details)?.let { dropped += it.key; focus.remove(it.key) }
        open(Screen.Streams(meta, episode))
        request?.let { open(Screen.Vod(it)) }
    }

    /** Goes to one group of settings, with Back leading to the rest of them. */
    fun openSettings(group: SettingsGroup) {
        while (stack.isNotEmpty()) back()
        select(Tab.SETTINGS)
        open(Screen.SettingsPage(group))
    }

    fun select(t: Tab) {
        returning = false
        tab = t
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun TandemUi(nav: Nav, isTv: Boolean) = MaterialTheme(TandemColors) {
    nav.isTv = isTv
    val mode = UiMode(isTv, isTv || LocalConfiguration.current.screenWidthDp >= 720)
    val holder = rememberSaveableStateHolder()
    val top = nav.stack.lastOrNull()
    val key = top?.key ?: "tab/${nav.tab}"
    nav.dropped.forEach(holder::removeState)
    nav.dropped.clear()
    val focus = remember(key) { ScreenFocus(nav.focus, key, pending = top != null || nav.returning).also { nav.screenFocus = it } }

    LaunchedEffect(nav.sleepAt) {
        val at = nav.sleepAt ?: return@LaunchedEffect
        delay((at - SystemClock.elapsedRealtime()).coerceAtLeast(0))
        nav.stopPlayback()
    }
    LaunchedEffect(Unit) {
        if (!nav.justOpened) return@LaunchedEffect
        nav.justOpened = false
        if (graph.store.state.value.startLive != StartLive.APP) return@LaunchedEffect
        // Waits for the channels, but not so long that it interrupts someone who has moved on.
        val player = withTimeoutOrNull(20_000) { graph.iptv.state.mapNotNull { lastPlayer(graph.store.state.value, it) }.first() }
        if (player != null && nav.stack.isEmpty() && nav.mini == null && nav.tab == Tab.HOME) {
            nav.select(Tab.LIVE)
            nav.open(player)
        }
    }
    BackHandler(top != null) { nav.back() }
    BackHandler(top == null && nav.tab != Tab.HOME) { nav.select(Tab.HOME) }

    CompositionLocalProvider(
        LocalUiMode provides mode,
        LocalScreenFocus provides focus,
        LocalContentColor provides MaterialTheme.colorScheme.onBackground,
    ) {
        Box(Modifier.fillMaxSize().background(Ink)) {
            val content: @Composable () -> Unit = {
                holder.SaveableStateProvider(key) {
                    when (top) {
                        null -> when (nav.tab) {
                            Tab.HOME -> HomeScreen(nav)
                            Tab.LIVE -> LiveScreen(nav)
                            Tab.LIBRARY -> LibraryScreen(nav)
                            Tab.SEARCH -> SearchScreen(nav)
                            Tab.SETTINGS -> SettingsScreen(nav)
                        }
                        is Screen.VodGroups -> VodGroupsScreen(top.playlistId, top.movies)
                        is Screen.Catalog -> CatalogScreen(nav, top)
                        is Screen.Details -> DetailsScreen(nav, top.type, top.id)
                        is Screen.Streams -> StreamsScreen(nav, top.meta, top.episode)
                        // Drawn by PlayerLayer, so that shrinking one doesn't restart it.
                        is Screen.Vod, is Screen.LivePlayer -> Unit
                        is Screen.IptvLogin -> IptvLoginScreen(nav, top.id)
                        is Screen.Groups -> GroupsScreen(nav, top.playlistId)
                        is Screen.GroupChannels -> GroupChannelsScreen(top.playlistId, top.group)
                        Screen.ChannelOrder -> ChannelOrderScreen(nav)
                        is Screen.HomeRows -> HomeRowsScreen(top.addon)
                        Screen.Pair -> PairScreen(nav)
                        Screen.AddonWeb -> AddonWebScreen(nav)
                        is Screen.SettingsPage -> SettingsPageScreen(nav, top.group)
                    }
                }
            }
            // Waits while something is playing.
            val playerOnTop = top.takeIf { it is Screen.Vod || it is Screen.LivePlayer }
            if (playerOnTop == null && nav.mini == null) UpdatePrompt()
            when {
                playerOnTop != null -> Unit
                top != null -> Box(Modifier.safeDrawingPadding().tvMargin(isTv)) { content() }
                isTv -> TvTabs(nav, content)
                mode.wide -> Row(Modifier.safeDrawingPadding().tvMargin(isTv)) {
                    Rail(nav)
                    Box(Modifier.weight(1f).fillMaxHeight()) { content() }
                }
                else -> Column(Modifier.imePadding()) {
                    Box(Modifier.weight(1f).safeDrawingPaddingTop()) { content() }
                    if (!WindowInsets.isImeVisible) NavigationBar(containerColor = Panel) {
                        Tab.entries.forEach { t ->
                            NavigationBarItem(
                                selected = nav.tab == t,
                                onClick = { nav.select(t) },
                                icon = { Icon(t.icon, null, tint = if (nav.tab == t) t.accent else Muted) },
                                label = { Text(t.label, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.labelSmall) },
                            )
                        }
                    }
                }
            }
            (playerOnTop ?: nav.mini)?.let { PlayerLayer(nav, it, docked = playerOnTop == null) }
            WarmYouTube(free = playerOnTop == null && nav.mini == null)
            ScreenExtras(inMenus = playerOnTop == null, clock = (playerOnTop as? Screen.LivePlayer)?.youtube != true)
        }
    }
}

/** Readies YouTube's player ahead of time, while there is something to play on it and no player is in use. */
@Composable
private fun WarmYouTube(free: Boolean) {
    val streams by graph.youtube.streams.collectAsState()
    val state by graph.store.state.collectAsState()
    val wanted = streams.isNotEmpty() || state.youtube.isNotEmpty()
    val context = LocalContext.current
    LaunchedEffect(wanted, free) {
        if (!wanted || !free) return@LaunchedEffect
        delay(1000)
        YouTubeEngine.warm(context)
    }
}

@Composable
private fun Rail(nav: Nav, requesters: Map<Tab, FocusRequester> = emptyMap()) =
    Column(Modifier.width(92.dp).fillMaxHeight().verticalScroll(rememberScrollState()).padding(end = 8.dp), Arrangement.spacedBy(6.dp, Alignment.CenterVertically)) {
        Tab.entries.forEach { t ->
            val on = nav.tab == t
            val own = requesters[t]?.let { Modifier.focusRequester(it) } ?: Modifier
            FocusCard({ nav.select(t); if (nav.isTv) nav.picked++ }, own.fillMaxWidth(), color = if (on) Panel else Color.Transparent, grow = false) {
                Column(Modifier.fillMaxWidth().padding(vertical = 9.dp), Arrangement.spacedBy(4.dp), Alignment.CenterHorizontally) {
                    Icon(t.icon, null, Modifier.size(24.dp), if (on) t.accent else Muted)
                    Text(t.label, maxLines = 1, style = MaterialTheme.typography.labelSmall, color = if (on) Color.White else Muted)
                }
            }
        }
    }

/** A TV's tabs sit at the side only while they have focus, which leaves the width to what they show. */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
private fun TvTabs(nav: Nav, content: @Composable () -> Unit) {
    val inside = remember { FocusRequester() }
    val tabs = remember { Tab.entries.associateWith { FocusRequester() } }
    // The guide's preview can't keep pace with a slide, so with it on screen the tabs appear at once.
    val out by animateFloatAsState(if (nav.railOpen) 1f else 0f, if (nav.previewSlot != null) snap() else spring(), label = "rail")
    var seen by remember { mutableIntStateOf(nav.picked) }
    LaunchedEffect(nav.picked) {
        if (nav.picked == seen) return@LaunchedEffect
        seen = nav.picked
        // What was picked may take a moment to have something to focus.
        repeat(30) {
            withFrameNanos { }
            if (!nav.railOpen) return@LaunchedEffect
            runCatching { inside.requestFocus() }
        }
    }
    // Where the remote starts, while the tabs are showing.
    LaunchedEffect(Unit) {
        if (!nav.railOpen) return@LaunchedEffect
        withFrameNanos { }
        runCatching { tabs.getValue(nav.tab).requestFocus() }
    }
    // Back goes to the tabs first, and from there to Home or out of the app.
    BackHandler(!nav.railOpen) { runCatching { tabs.getValue(nav.tab).requestFocus() } }
    Box(Modifier.safeDrawingPadding().tvMargin(true).fillMaxSize()) {
        // Slid across rather than squeezed, so nothing is laid out again as the tabs come and go.
        Box(
            Modifier.fillMaxSize().offset { IntOffset((92.dp.toPx() * out).roundToInt(), 0) }
                .focusRequester(inside).onFocusChanged { if (it.hasFocus) nav.railOpen = false }.focusGroup(),
        ) { content() }
        // Hidden just off the left edge, where pressing Left still finds it.
        Box(
            Modifier.width(92.dp).fillMaxHeight().offset { IntOffset((92.dp.toPx() * (out - 1)).roundToInt(), 0) }.alpha(out)
                .onFocusChanged { if (it.hasFocus) nav.railOpen = true }
                .focusProperties {
                    enter = { tabs.getValue(nav.tab) }
                    // Up and Down stay among the tabs.
                    exit = { if (it == FocusDirection.Up || it == FocusDirection.Down) FocusRequester.Cancel else FocusRequester.Default }
                }.focusGroup(),
        ) { Rail(nav, tabs) }
    }
}

// TVs can crop the picture's edges, so keep content clear of them.
private fun Modifier.tvMargin(isTv: Boolean) = if (isTv) padding(horizontal = 32.dp, vertical = 18.dp) else this
