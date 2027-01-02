package app.tandem.player.ui

import app.tandem.player.data.StartLive
import app.tandem.player.data.GuideStart
import app.tandem.player.data.BufferSize
import app.tandem.player.iptv.NameTrims
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.tandem.player.BuildConfig
import app.tandem.player.addons.AddonClient
import app.tandem.player.addons.AddonRepository
import app.tandem.player.data.AppState
import app.tandem.player.data.ClockFade
import app.tandem.player.data.ClockPlace
import app.tandem.player.data.ClockSize
import app.tandem.player.data.IptvConfig
import app.tandem.player.data.IptvPlaylist
import app.tandem.player.data.IptvType
import app.tandem.player.data.PosterSize
import app.tandem.player.data.RemoteButton
import app.tandem.player.data.TimeStyle
import app.tandem.player.data.defaultName
import app.tandem.player.graph
import app.tandem.player.iptv.LiveState
import app.tandem.player.playback.AudioLanguage
import app.tandem.player.playback.EngineKind
import java.util.UUID
import app.tandem.player.data.UserError
import app.tandem.player.iptv.channel
import app.tandem.player.iptv.lookUpYouTube
import app.tandem.player.iptv.youtubeId
import app.tandem.player.iptv.YOUTUBE
import app.tandem.player.iptv.findYouTubeChannel
import app.tandem.player.iptv.youtubeChannelRef

@Composable
internal fun Section(title: String, accent: Color, content: @Composable ColumnScope.() -> Unit) =
    Surface(color = Panel, shape = RoundedCornerShape(14.dp)) {
        Column(Modifier.fillMaxWidth().padding(18.dp), Arrangement.spacedBy(10.dp)) {
            Text(title, color = accent, fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.titleMedium)
            content()
        }
    }

/** The groups the settings are sorted into. */
enum class SettingsGroup(val label: String, val summary: String, val accent: Color) {
    LIVE("Live TV", "Services, channel groups and refreshing", Live),
    ON_DEMAND("Movies & TV", "Add-ons, IPTV movies and shows, and rows on Home", OnDemand),
    PLAYBACK("Playback", "Video player, picture and audio language", OnDemand),
    APPEARANCE("Appearance", "Time format", Color.White),
    DEVICES(
        if (BuildConfig.SELF_UPDATE) "Devices & updates" else "Devices",
        if (BuildConfig.SELF_UPDATE) "Pairing, syncing and app updates" else "Pairing and syncing",
        Color.White,
    ),
}

@Composable
fun SettingsScreen(nav: Nav) = SettingsColumn {
    SettingsGroup.entries.forEach { g ->
        FocusCard({ nav.open(Screen.SettingsPage(g)) }, Modifier.fillMaxWidth(), focusKey = "settings:${g.name}", grow = false) {
            Column(Modifier.padding(18.dp), Arrangement.spacedBy(4.dp)) {
                Text(g.label, color = g.accent, fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.titleMedium)
                // Most of how things look can only be changed on a TV.
                val summary = if (g == SettingsGroup.APPEARANCE && LocalUiMode.current.isTv) "Clock, TV guide, posters, voice search and version number" else g.summary
                Text(summary, color = Muted)
            }
        }
    }
}

@Composable
private fun SettingsColumn(content: @Composable ColumnScope.() -> Unit) = Column(
    Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp).widthIn(max = 720.dp),
    Arrangement.spacedBy(14.dp), content = content,
)

@Composable
private fun Hint(text: String) = Text(text, color = Muted, style = MaterialTheme.typography.bodySmall)

@OptIn(ExperimentalLayoutApi::class, ExperimentalFoundationApi::class)
@Composable
fun SettingsPageScreen(nav: Nav, group: SettingsGroup) {
    val state by graph.store.state.collectAsState()
    val lives by graph.iptv.state.collectAsState()
    val addons by graph.addons.addons.collectAsState()
    val addonErrors by graph.addons.errors.collectAsState()
    val actions = rememberActions()
    var link by rememberSaveable { mutableStateOf("") }
    var stream by rememberSaveable { mutableStateOf("") }
    // Not kept with the screen's saved state, which is written to disk in the clear.
    var apiKey by remember { mutableStateOf("") }
    var removing by remember { mutableStateOf<IptvPlaylist?>(null) }

    fun addAddon() {
        if (link.isBlank()) return
        actions.run("Checking the add-on…") {
            val url = AddonClient.normaliseUrl(link)
            AddonClient.load(url)
            graph.store.update { it.copy(addons = AddonRepository.ordered(it.addons + url)) }
            link = ""
        }
    }

    SettingsColumn {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            // Also where the remote starts.
            ActionButton("Back", { nav.back() }, initial = true, focusKey = "settings-back")
            Heading(group.label)
        }
        when (group) {
            SettingsGroup.LIVE -> {
                Section("Services", Live) {
                    if (state.playlists.isEmpty()) Text("No services yet", color = Muted)
                    state.playlists.forEach { p ->
                        key(p.id) {
                            Column(Modifier.padding(bottom = 6.dp), Arrangement.spacedBy(8.dp)) {
                                Text(p.name, fontWeight = FontWeight.SemiBold)
                                Text(
                                    when (val l = lives[p.id]) {
                                        is LiveState.Ready -> "${l.channels.size} channels" + p.visible(l.groups).size.let { if (it < l.groups.size) ", showing $it of ${l.groups.size} groups" else " in ${l.groups.size} groups" }
                                        is LiveState.Failed -> l.message
                                        else -> "Loading channels…"
                                    },
                                    color = Muted, style = MaterialTheme.typography.bodySmall,
                                )
                                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    ActionButton("Groups", { nav.open(Screen.Groups(p.id)) }, focusKey = "groups:${p.id}")
                                    ActionButton("Edit", { nav.open(Screen.IptvLogin(p.id)) }, focusKey = "edit:${p.id}")
                                    ActionButton("Reload", { graph.vod.forget(p.id); graph.iptv.reload(p.id) }, focusKey = "reload:${p.id}")
                                    ActionButton("Remove", { removing = p }, focusKey = "remove:${p.id}")
                                }
                            }
                        }
                    }
                    ActionButton(if (state.playlists.isEmpty()) "Sign in" else "Add another service", { nav.open(Screen.IptvLogin(null)) }, focusKey = "add-playlist")
                }
                Section("YouTube livestreams (beta)", Live) {
                    Hint("Add a channel and it appears in Live TV under YouTube while it is live. A link to one livestream also works. This syncs to paired devices.")
                    val streams by graph.youtube.streams.collectAsState()
                    val problem by graph.youtube.problem.collectAsState()
                    problem?.let { Text(it, color = Live, style = MaterialTheme.typography.bodySmall) }
                    state.youtubeChannels.forEach { c ->
                        key(c.id) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f).padding(end = 8.dp)) {
                                    Text(c.name, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Hint(if (streams.any { it.id.substringBefore(':') == "$YOUTUBE/${c.id}" }) "Live now" else "Not live")
                                }
                                IconAction(Icons.Filled.Delete, "Remove", focusKey = "youtube:${c.id}") {
                                    graph.store.update { s -> s.copy(youtubeChannels = s.youtubeChannels.filter { it.id != c.id }) }
                                }
                            }
                        }
                    }
                    state.youtube.forEach { v ->
                        key(v.id) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(v.channel().name, Modifier.weight(1f).padding(end = 8.dp), maxLines = 2, overflow = TextOverflow.Ellipsis)
                                IconAction(Icons.Filled.Delete, "Remove", focusKey = "youtube:${v.id}") {
                                    graph.store.update { s -> s.copy(youtube = s.youtube.filter { it.id != v.id }) }
                                }
                            }
                        }
                    }
                    if (state.youtubeChannels.isNotEmpty()) ActionButton("Check now", { graph.youtube.check(force = true) })
                    fun add() {
                        if (stream.isBlank()) return
                        actions.run("Checking…") {
                            val id = youtubeId(stream)
                            if (id != null) {
                                val video = lookUpYouTube(id)
                                graph.store.update { s -> s.copy(youtube = (s.youtube.filter { it.id != id } + video).takeLast(20)) }
                            } else {
                                val ref = youtubeChannelRef(stream) ?: throw UserError("Paste a channel link, an @name, or a link to a livestream.")
                                val apiKey = graph.store.state.value.youtubeKey ?: throw UserError("Channels need a Google API key. Save one below first.")
                                val found = findYouTubeChannel(apiKey, ref)
                                // Each channel spends some of the daily allowance.
                                graph.store.update { s -> s.copy(youtubeChannels = (s.youtubeChannels.filter { it.id != found.id } + found).takeLast(10)) }
                            }
                            stream = ""
                        }
                    }
                    Field(stream, { stream = it }, "Channel or livestream link", uri = true, onDone = ::add)
                    ActionButton("Add", ::add)
                    if (state.youtubeKey == null) {
                        fun save() {
                            val typed = apiKey.trim()
                            if (typed.isEmpty()) return
                            graph.store.update { it.copy(youtubeKey = typed) }
                            apiKey = ""
                        }
                        Field(apiKey, { apiKey = it }, "Google API key", secret = true, onDone = ::save)
                        ActionButton("Save key", ::save)
                    } else {
                        Hint("Your Google API key is saved. Channels are checked every 5 minutes while Tandem is open.")
                        ActionButton("Remove key", { graph.store.update { it.copy(youtubeKey = null) } })
                    }
                    Hint("Videos play in YouTube's own player, ads included, under YouTube's Terms of Service and Google's Privacy Policy.")
                }
                Section("Channel refresh", Live) {
                    Hint("Updates channel names, such as event channels, while the app is open.")
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf(15 to "15 minutes", 30 to "30 minutes", 60 to "1 hour", 360 to "6 hours", 0 to "Off").forEach { (minutes, label) ->
                            Chip(label, state.refreshMinutes == minutes, Live) { graph.store.update { it.copy(refreshMinutes = minutes) } }
                        }
                    }
                    Hint("When you open the app again and it was still in memory. After a full restart, channels always load fresh.")
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Chip("Refresh on open", state.refreshOnOpen, Live) { graph.store.update { it.copy(refreshOnOpen = true) } }
                        Chip("Keep the list", !state.refreshOnOpen, Live) { graph.store.update { it.copy(refreshOnOpen = false) } }
                    }
                    Hint("While a player fills the screen. Waiting keeps a big download from competing with what you're watching.")
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Chip("Wait until I leave", state.holdRefresh, Live) { graph.store.update { it.copy(holdRefresh = true) } }
                        Chip("Refresh anyway", !state.holdRefresh, Live) { graph.store.update { it.copy(holdRefresh = false) } }
                    }
                }
                Section("Start on the last channel", Live) {
                    Hint(if (LocalUiMode.current.isTv) "Opening the app goes to full screen. Opening Live TV with nothing playing starts it in the guide's preview." else "Goes straight to the channel you watched last.")
                    Choices("startlive", if (LocalUiMode.current.isTv) StartLive.entries else listOf(StartLive.OFF, StartLive.APP), state.startLive, { it.label }, Live) { v ->
                        graph.store.update { it.copy(startLive = v) }
                    }
                }
                Section("Info card", Live) {
                    Hint("How long it stays up over a live channel.")
                    Choices("info", listOf(3, 5, 10, 15), state.infoSeconds, { "$it seconds" }, Live) { v -> graph.store.update { it.copy(infoSeconds = v) } }
                }
                Section("Buffer size", Live) {
                    Hint("High helps a channel that stutters, but takes longer to start. Low starts sooner.")
                    Choices("buffer", BufferSize.entries, state.liveBuffer, { it.label }, Live) { v -> graph.store.update { it.copy(liveBuffer = v) } }
                }
                Section("Channel icons", Live) {
                    Hint("Gives channels without an icon one from the free tv-logos collection, matched by name, when it has a transparent background. To pick one yourself, hold a channel.")
                    Choices("find-logos", listOf(true, false), state.findLogos, { if (it) "Find missing icons" else "Off" }, Live) { v ->
                        graph.store.update { it.copy(findLogos = v) }
                    }
                }
                Section("Channel names", Live) {
                    Hint("Text to leave off the start or end of channel names, such as US: or FHD. Put commas between several. Names you've typed yourself stay as they are.")
                    var front by remember(state.nameTrims) { mutableStateOf(state.nameTrims.prefixes) }
                    var back by remember(state.nameTrims) { mutableStateOf(state.nameTrims.suffixes) }
                    fun save() = graph.store.update { it.copy(nameTrims = NameTrims(front.trim(), back.trim())) }
                    Field(front, { front = it }, "Remove from the start", onDone = {})
                    Field(back, { back = it }, "Remove from the end", onDone = {})
                    ActionButton("Save", { save() })
                }
                Section("Stuck channels", Live) {
                    Hint("Loads a live channel again when it has stood still this long.")
                    Choices("stall", listOf(3, 5, 10, 15, 0), state.reloadSeconds, { if (it == 0) "Off" else "$it seconds" }, Live) { v ->
                        graph.store.update { it.copy(reloadSeconds = v) }
                    }
                }
                if (LocalUiMode.current.isTv) Section("Remote buttons while watching", Live) {
                    Hint("These only work while live TV fills the screen. A button can do one of the two.")
                    Text("Last channel: swaps to the one you watched before")
                    ButtonChoice("last", state.lastChannelButton) { b ->
                        graph.store.update { it.copy(lastChannelButton = b, recentButton = if (it.recentButton == b) RemoteButton.OFF else it.recentButton) }
                    }
                    Text("Recent channels: a list along the bottom")
                    ButtonChoice("recent", state.recentButton) { b ->
                        graph.store.update { it.copy(recentButton = b, lastChannelButton = if (it.lastChannelButton == b) RemoteButton.OFF else it.lastChannelButton) }
                    }
                }
            }
            SettingsGroup.ON_DEMAND -> {
                IptvVodSettings(nav, state)
                Section("Play the next episode automatically", OnDemand) {
                    Text("When an episode ends, the next one starts by itself.", color = Muted, style = MaterialTheme.typography.bodySmall)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Chip("On", state.autoplayNext, OnDemand) { graph.store.update { it.copy(autoplayNext = true) } }
                        Chip("Off", !state.autoplayNext, OnDemand) { graph.store.update { it.copy(autoplayNext = false) } }
                    }
                }
                Section("Add-ons", OnDemand) {
                    Text("Works with Stremio add-on links. Only add ones you trust: an add-on sees which titles you open.", color = Muted, style = MaterialTheme.typography.bodySmall)
                    val urls = AddonRepository.ordered(state.addons)
                    if (urls.size > 1) Text("The top add-on comes first, both for streams and for rows on Home.", color = Muted, style = MaterialTheme.typography.bodySmall)
                    var moved by remember { mutableStateOf<String?>(null) }
                    fun move(url: String, step: Int) {
                        moved = url
                        graph.store.update { s ->
                            val list = AddonRepository.ordered(s.addons).toMutableList()
                            val i = list.indexOf(url)
                            if (i + step in list.indices) list.add(i + step, list.removeAt(i))
                            s.copy(addons = list)
                        }
                    }
                    urls.forEachIndexed { i, url ->
                        key(url) {
                            val addon = addons.firstOrNull { it.url == url }
                            val builtIn = url == AddonRepository.CINEMETA
                            val view = remember { BringIntoViewRequester() }
                            LaunchedEffect(i) { if (moved == url) view.bringIntoView() }
                            Column(Modifier.bringIntoViewRequester(view), Arrangement.spacedBy(6.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Column(Modifier.weight(1f).padding(end = 8.dp)) {
                                        // Show the site only: the rest of the link can hold private settings.
                                        Text("${i + 1}. " + (addon?.name ?: url.substringAfter("://").substringBefore('/')), fontWeight = FontWeight.SemiBold)
                                        (addonErrors[url] ?: if (builtIn) "Built in. Titles, posters and episode lists." else addon?.description)
                                            ?.let { Text(it, color = if (addonErrors[url] != null) Live else Muted, maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall) }
                                    }
                                    if (urls.size > 1) {
                                        IconAction(Icons.Filled.KeyboardArrowUp, "Move up", focusKey = "up:$url") { move(url, -1) }
                                        IconAction(Icons.Filled.KeyboardArrowDown, "Move down", focusKey = "down:$url") { move(url, 1) }
                                    }
                                    if (!builtIn) IconAction(Icons.Filled.Delete, "Remove", focusKey = "delete:$url") { graph.store.update { it.copy(addons = it.addons - url, offHome = it.offHome.filterTo(HashSet()) { k -> k != url && !k.startsWith("$url|") }) } }
                                }
                                if (addon != null && addon.homeCatalogs.isNotEmpty()) {
                                    ActionButton("Rows on Home: ${addon.shownOnHome(state.offHome).size} of ${addon.homeCatalogs.size}", { nav.open(Screen.HomeRows(url)) }, focusKey = "home:$url")
                                }
                            }
                        }
                    }
                    // Typing a long link with a remote is painful.
                    if (LocalUiMode.current.isTv) ActionButton("Add from a phone or computer", { nav.open(Screen.AddonWeb) })
                    Field(link, { link = it }, "Add-on link", uri = true, onDone = ::addAddon)
                    ActionButton("Add", ::addAddon)
                }
            }
            SettingsGroup.PLAYBACK -> {
                if (!LocalUiMode.current.isTv) Section("Double tap to seek", OnDemand) {
                    Hint("Double tap the left or right side of a movie or episode to skip back or ahead. More taps add more.")
                    Choices("tap-seek", listOf(5, 10, 15, 30, 60), state.tapSeekSeconds, { "$it seconds" }, OnDemand) { v ->
                        graph.store.update { it.copy(tapSeekSeconds = v) }
                    }
                }
                Section("Video player for live TV", Live) {
                    Hint("If a channel won't play with this one, the other is tried.")
                    Hint("Surround sound is only possible with ExoPlayer. VLC plays everything in stereo.")
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        EngineKind.entries.forEach { k -> Chip(k.label, state.liveEngine == k, Live) { graph.store.update { it.copy(liveEngine = k) } } }
                    }
                }
                Section("Video player for movies & shows", OnDemand) {
                    Text("If the picture or sound isn't right, try the other one. You can also switch while watching.", color = Muted, style = MaterialTheme.typography.bodySmall)
                    Hint("Surround sound is only possible with ExoPlayer. VLC plays everything in stereo.")
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        EngineKind.entries.forEach { k -> Chip(k.label, state.engine == k, OnDemand) { graph.store.update { it.copy(engine = k) } } }
                    }
                }
                Section("Audio language", OnDemand) {
                    Hint("Where a video or channel has more than one, this one is picked. You can still switch while watching a movie or episode.")
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        AudioLanguage.entries.forEach { l -> Chip(l.label, state.audioLanguage == l, OnDemand) { graph.store.update { it.copy(audioLanguage = l) } } }
                    }
                }
                Section("Picture shape", OnDemand) {
                    Text("For video that isn't the same shape as your screen, in both movies and live TV.", color = Muted, style = MaterialTheme.typography.bodySmall)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Chip("Video's own shape", !state.stretch, OnDemand) { graph.store.update { it.copy(stretch = false) } }
                        Chip("Stretch to fill", state.stretch, OnDemand) { graph.store.update { it.copy(stretch = true) } }
                    }
                }
                if (!LocalUiMode.current.isTv) Section("Miniplayer and background play", OnDemand) {
                    val battery = rememberBatteryAccess()
                    Text("Miniplayer: the video stays in a corner while you browse or use other apps.", color = Muted, style = MaterialTheme.typography.bodySmall)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Chip("Miniplayer on", state.miniPlayer, OnDemand) { graph.store.update { it.copy(miniPlayer = true) } }
                        Chip("Miniplayer off", !state.miniPlayer, OnDemand) { graph.store.update { it.copy(miniPlayer = false) } }
                    }
                    Text("Background play: the sound carries on when you turn off the screen. With the miniplayer off, it also carries on after you leave the app.", color = Muted, style = MaterialTheme.typography.bodySmall)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Chip("Background on", state.backgroundPlay, OnDemand) {
                            graph.store.update { it.copy(backgroundPlay = true) }
                            if (!battery.allowed) battery.ask()
                        }
                        Chip("Background off", !state.backgroundPlay, OnDemand) { graph.store.update { it.copy(backgroundPlay = false) } }
                    }
                    if (state.backgroundPlay) {
                        if (battery.allowed) Hint("Battery: Tandem is allowed to keep playing while the phone sleeps.")
                        else {
                            Hint("Your phone may stop the sound while it sleeps, to save battery. Allowing Tandem to run unrestricted prevents that. Everything else works without it.")
                            ActionButton("Allow playing while asleep", battery.ask, focusKey = "battery")
                        }
                    }
                }
            }
            SettingsGroup.APPEARANCE -> AppearanceSettings(state)
            SettingsGroup.DEVICES -> {
                DevicesSection(nav)
                if (BuildConfig.SELF_UPDATE) UpdatesSection()
            }
        }
    }
    removing?.let { p ->
        AppDialog(
            onDismissRequest = { removing = null },
            title = { Text("Remove ${p.name}?") },
            text = { Text("Its sign-in, group settings and favourite channels are removed too.") },
            confirmButton = { ActionButton("Remove", { removing = null; graph.vod.forget(p.id); graph.store.removePlaylist(p.id) }) },
            dismissButton = { ActionButton("Keep", { removing = null }) },
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun <T> Choices(row: String, all: List<T>, chosen: T, label: (T) -> String, accent: Color, onPick: (T) -> Unit) =
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        all.forEach { Chip(label(it), it == chosen, accent, focusKey = "$row:${label(it)}") { onPick(it) } }
    }

@Composable
private fun ButtonChoice(row: String, chosen: RemoteButton, onPick: (RemoteButton) -> Unit) =
    Choices(row, RemoteButton.entries, chosen, { it.label }, Live, onPick)

@Composable
private fun AppearanceSettings(state: AppState) {
    fun set(change: (AppState) -> AppState) = graph.store.update(change)
    val tv = LocalUiMode.current.isTv
    if (tv) Section("Clock", Color.White) {
        Hint("Stays on screen in the menus and while you watch.")
        Choices("clock", listOf(true, false), state.showClock, { if (it) "Clock on" else "Clock off" }, OnDemand) { on -> set { it.copy(showClock = on) } }
        if (state.showClock) {
            Text("Size")
            Choices("clock-size", ClockSize.entries, state.clockSize, { it.label }, OnDemand) { v -> set { it.copy(clockSize = v) } }
            Text("Position")
            Choices("clock-place", ClockPlace.entries, state.clockPlace, { it.label }, OnDemand) { v -> set { it.copy(clockPlace = v) } }
            Text("Transparency")
            Choices("clock-fade", ClockFade.entries, state.clockFade, { it.label }, OnDemand) { v -> set { it.copy(clockFade = v) } }
        }
    }
    Section("Time format", Color.White) {
        Hint("For programme times" + if (tv) " and the clock." else ".")
        Choices("time", TimeStyle.entries, state.timeStyle, { it.label }, OnDemand) { v -> set { it.copy(timeStyle = v) } }
    }
    if (tv) {
        Section("TV guide", Color.White) {
            Hint("What OK does on a channel in the guide. With preview first, press OK again for full screen. Hold OK on a channel or a group for more choices.")
            Choices("guideok", listOf(false, true), state.guidePreviewFirst, { if (it) "Preview first" else "Full screen" }, OnDemand) { v -> set { it.copy(guidePreviewFirst = v) } }
            Text("Group shown first")
            Choices("guidestart", GuideStart.entries, state.guideStart, { it.label }, OnDemand) { v -> set { it.copy(guideStart = v) } }
            Text("Channels on screen")
            Choices("guiderows", listOf(5, 6, 7, 8, 9), state.guideRows, { "$it" }, OnDemand) { v -> set { it.copy(guideRows = v) } }
            Text("Time shown across")
            Choices("guidehours", listOf(3, 4, 5, 6), state.guideSlots, { mapOf(3 to "1½ hours", 4 to "2 hours", 5 to "2½ hours", 6 to "3 hours").getValue(it) }, OnDemand) { v -> set { it.copy(guideSlots = v) } }
            Text("Update listings every")
            Choices("guiderefresh", listOf(1, 3, 6, 12), state.guideRefreshHours, { if (it == 1) "1 hour" else "$it hours" }, OnDemand) { v -> set { it.copy(guideRefreshHours = v) } }
        }
        Section("Poster size", Color.White) {
            Hint("Movies and shows on Home, in Search and in Library.")
            Choices("posters", PosterSize.entries, state.posterSize, { it.label }, OnDemand) { v -> set { it.copy(posterSize = v) } }
        }
        Section("Voice search", Color.White) {
            Hint("A microphone button beside the box on the Search tab.")
            Choices("voice", listOf(true, false), state.voiceSearch, { if (it) "On" else "Off" }, OnDemand) { v -> set { it.copy(voiceSearch = v) } }
        }
        Section("Version number", Color.White) {
            Hint("In small text at the bottom right of the menus.")
            Choices("version", listOf(true, false), state.showVersion, { if (it) "Shown" else "Hidden" }, OnDemand) { v -> set { it.copy(showVersion = v) } }
        }
    }
}

/** Adds a playlist, or changes the one with this [id]. */
@Composable
fun IptvLoginScreen(nav: Nav, id: String?) {
    val saved = remember { graph.store.state.value.playlists.firstOrNull { it.id == id } }
    val old = saved?.config
    val actions = rememberActions()
    var type by rememberSaveable { mutableStateOf(old?.type ?: IptvType.XTREAM) }
    var name by rememberSaveable { mutableStateOf(saved?.name.orEmpty()) }
    var server by rememberSaveable { mutableStateOf(old?.server.orEmpty()) }
    var username by rememberSaveable { mutableStateOf(old?.username.orEmpty()) }
    var password by remember { mutableStateOf(old?.password.orEmpty()) }
    var showPassword by remember { mutableStateOf(false) }
    var playlist by rememberSaveable { mutableStateOf(old?.playlistUrl.orEmpty()) }
    var epg by rememberSaveable { mutableStateOf(old?.epgUrl.orEmpty()) }
    var problem by remember { mutableStateOf<String?>(null) }

    fun submit() {
        problem = when {
            type == IptvType.XTREAM && (server.isBlank() || username.isBlank() || password.isBlank()) -> "Fill in the server, username and password."
            type == IptvType.M3U && !playlist.trim().startsWith("http", true) -> "Enter the full playlist link, starting with http."
            else -> null
        }
        if (problem != null) return
        val config = if (type == IptvType.XTREAM) IptvConfig(type, server.trim(), username.trim(), password.trim())
        else IptvConfig(type, playlistUrl = playlist.trim(), epgUrl = epg.trim())
        val title = name.trim().ifEmpty { config.defaultName() }
        actions.run("Loading channels…") {
            val key = saved?.id ?: UUID.randomUUID().toString().take(8)
            if (config != old) graph.iptv.connect(key, config)
            if (saved != null) graph.store.updatePlaylist(key) { it.copy(name = title, config = config) }
            else graph.store.update { it.copy(playlists = it.playlists + IptvPlaylist(key, title, config)) }
            nav.back()
            // A new service goes straight to its channels.
            if (saved == null) {
                while (nav.stack.isNotEmpty()) nav.back()
                nav.tab = Tab.LIVE
            }
        }
    }

    Form(if (saved == null) "Add live TV" else "Edit ${saved.name}") {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Chip("Username and password", type == IptvType.XTREAM, Live) { type = IptvType.XTREAM }
            Chip("M3U link", type == IptvType.M3U, Live) { type = IptvType.M3U }
        }
        Field(name, { name = it }, "Name, such as Home or Sports (optional)")
        if (type == IptvType.XTREAM) {
            Text("Also called Xtream Codes login.", color = Muted, style = MaterialTheme.typography.bodySmall)
            Field(server, { server = it }, "Server address", uri = true)
            Field(username, { username = it }, "Username")
            Field(password, { password = it }, "Password", secret = true, reveal = showPassword, onDone = ::submit)
            ActionButton(
                if (showPassword) "Hide password" else "Show password", { showPassword = !showPassword },
                icon = if (showPassword) Icons.Filled.VisibilityOff else Icons.Filled.Visibility, focusKey = "show-password",
            )
        } else {
            Field(playlist, { playlist = it }, "Playlist link", uri = true)
            Field(epg, { epg = it }, "TV guide link (optional)", uri = true, onDone = ::submit)
        }
        problem?.let { Text(it, color = Live) }
        ActionButton(if (saved == null) "Sign in" else "Save", ::submit, accent = Color(0xFFA8432A))
    }
}
@Composable
private fun Form(title: String, content: @Composable ColumnScope.() -> Unit) =
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp).widthIn(max = 560.dp), Arrangement.spacedBy(12.dp)) {
        Heading(title)
        content()
    }
