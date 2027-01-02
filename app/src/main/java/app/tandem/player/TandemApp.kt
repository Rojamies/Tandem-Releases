package app.tandem.player

import coil.decode.SvgDecoder
import coil.ImageLoaderFactory
import coil.ImageLoader
import app.tandem.player.iptv.LogoLibrary
import java.io.File
import android.app.Application
import app.tandem.player.addons.AddonRepository
import app.tandem.player.data.Store
import app.tandem.player.iptv.IptvRepository
import app.tandem.player.iptv.VodRepository
import app.tandem.player.iptv.YouTubeLive
import kotlinx.coroutines.flow.combine
import app.tandem.player.iptv.channel
import app.tandem.player.sync.SyncRepository
import app.tandem.player.update.Updater
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

class Graph(app: Application) {
    val store = Store(app)
    val iptv = IptvRepository(File(app.cacheDir, "guide.json"))
    val vod = VodRepository(app.cacheDir, iptv)
    val youtube = YouTubeLive()
    val logos = LogoLibrary(File(app.cacheDir, "logos.txt"))
    val addons = AddonRepository()
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    val sync = SyncRepository(app, store, scope)
    val updater = Updater(app, store, scope)

    init {
        scope.launch { store.state.map { s -> s.playlists.map { it.id to it.config } }.distinctUntilChanged().collect { iptv.load(it) } }
        scope.launch { store.state.map { s -> buildMap { s.playlists.forEach { putAll(it.channelNames) } } }.distinctUntilChanged().collect { iptv.rename(it) } }
        scope.launch { store.state.map { s -> buildMap { s.playlists.forEach { putAll(it.channelLogos) } } }.distinctUntilChanged().collect { iptv.icons(it) } }
        scope.launch {
            store.state.map { it.findLogos && it.playlists.isNotEmpty() }.distinctUntilChanged().collectLatest {
                logos.auto.value = it
                if (it) logos.load()
            }
        }
        scope.launch { store.state.map { it.nameTrims }.distinctUntilChanged().collect { iptv.trim(it) } }
        scope.launch { store.state.map { it.guideRefreshHours }.distinctUntilChanged().collect { iptv.guideMaxAge = it * 3_600_000L } }
        scope.launch { store.state.map { it.youtubeKey to it.youtubeChannels }.distinctUntilChanged().collect { (key, list) -> youtube.watch(key, list) } }
        // Live channels first, then the streams added by link.
        scope.launch {
            combine(youtube.streams, store.state.map { it.youtube }.distinctUntilChanged()) { live, links -> live + links.map { it.channel() } }
                .collect { iptv.youtube(it) }
        }
        // Got ready a little after starting, so the first list of streams doesn't wait for it.
        scope.launch {
            store.state.map { s -> s.playlists.filter { it.vod }.map { it.id to it.config } }
                .distinctUntilChanged().collectLatest { wanted ->
                    delay(3_000)
                    wanted.forEach { (id, _) ->
                        val p = store.state.value.playlists.firstOrNull { it.id == id } ?: return@forEach
                        try {
                            vod.library(p).prepare()
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            // Tried again when it's wanted.
                        }
                    }
                }
        }
        scope.launch { store.state.map { it.addons }.distinctUntilChanged().collectLatest { addons.load(it) } }
    }
}

lateinit var graph: Graph
    private set

class TandemApp : Application(), ImageLoaderFactory {
    /** Every picture in the app is loaded by this, so SVG ones work too. */
    override fun newImageLoader(): ImageLoader = ImageLoader.Builder(this).components { add(SvgDecoder.Factory()) }.build()

    override fun onCreate() {
        super.onCreate()
        graph = Graph(this)
    }
}
