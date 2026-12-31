package app.tandem.player

import android.app.Application
import app.tandem.player.addons.AddonRepository
import app.tandem.player.data.Store
import app.tandem.player.iptv.IptvRepository
import app.tandem.player.sync.SyncRepository
import app.tandem.player.update.Updater
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

class Graph(app: Application) {
    val store = Store(app)
    val iptv = IptvRepository()
    val addons = AddonRepository()
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    val sync = SyncRepository(app, store, scope)
    val updater = Updater(app, store, scope)

    init {
        scope.launch { store.state.map { s -> s.playlists.map { it.id to it.config } }.distinctUntilChanged().collect { iptv.load(it) } }
        scope.launch { store.state.map { s -> buildMap { s.playlists.forEach { putAll(it.channelNames) } } }.distinctUntilChanged().collect { iptv.rename(it) } }
        scope.launch { store.state.map { it.addons }.distinctUntilChanged().collectLatest { addons.load(it) } }
    }
}

lateinit var graph: Graph
    private set

class TandemApp : Application() {
    override fun onCreate() {
        super.onCreate()
        graph = Graph(this)
    }
}
