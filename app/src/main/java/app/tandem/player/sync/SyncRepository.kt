package app.tandem.player.sync

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.Build
import android.provider.Settings
import android.util.Log
import app.tandem.player.data.AppState
import app.tandem.player.data.Peer
import app.tandem.player.data.Store
import app.tandem.player.data.UserError
import app.tandem.player.data.json
import app.tandem.player.data.shared
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import java.net.Inet4Address
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import kotlin.coroutines.resume

@Serializable
private data class Message(val id: String, val name: String, val state: AppState)

/**
 * Keeps a phone and TVs the same over the home network, with no server in between. The TV listens
 * while Tandem is open on it; the phone connects, and both end up with the newest of everything.
 */
class SyncRepository(private val context: Context, private val store: Store, private val scope: CoroutineScope) {
    private val nsd = context.getSystemService(Context.NSD_SERVICE) as NsdManager
    private val me get() = store.state.value.sync
    private val name: String = Settings.Global.getString(context.contentResolver, Settings.Global.DEVICE_NAME)?.takeIf { it.isNotBlank() } ?: Build.MODEL

    private var active: Job? = null
    private var server: ServerSocket? = null
    private val _code = MutableStateFlow<PairCode?>(null)
    /** On a TV: the code to show, once it's listening. */
    val code = _code.asStateFlow()
    private val _lastPhone = MutableStateFlow<String?>(null)
    /** On a TV: the phone that connected last. */
    val lastPhone = _lastPhone.asStateFlow()
    private val _status = MutableStateFlow<Map<String, String>>(emptyMap())
    /** On a phone: how the last sync with each TV went. */
    val status = _status.asStateFlow()
    private val busy = Mutex()

    fun start(isTv: Boolean) {
        if (active?.isActive == true) return
        active = scope.launch(Dispatchers.IO) { if (isTv) { if (me.paired) serve() } else follow() }
    }

    fun stop() {
        active?.cancel()
        active = null
        server?.close()
    }

    // ---- TV ----

    /** Starts listening because the pairing screen is open. */
    fun offerPairing() {
        if (me.key.isEmpty()) store.update { it.copy(sync = it.sync.copy(key = PairCode.newKey())) }
        _lastPhone.value = null
        if (server?.isClosed == false) return
        active?.cancel()
        active = scope.launch(Dispatchers.IO) { serve() }
    }

    /** Forgets every phone by changing the secret. */
    fun unpairAll() {
        store.update { it.copy(sync = it.sync.copy(key = PairCode.newKey(), paired = false)) }
        stop()
    }

    private suspend fun serve() {
        val socket = runCatching { ServerSocket(PORT) }.getOrElse { ServerSocket(0) }
        server = socket
        val registration = object : NsdManager.RegistrationListener {
            override fun onRegistrationFailed(i: NsdServiceInfo, e: Int) = Unit
            override fun onUnregistrationFailed(i: NsdServiceInfo, e: Int) = Unit
            override fun onServiceRegistered(i: NsdServiceInfo) = Unit
            override fun onServiceUnregistered(i: NsdServiceInfo) = Unit
        }
        try {
            runCatching {
                nsd.registerService(NsdServiceInfo().apply { serviceName = "tandem-${me.id}"; serviceType = TYPE; port = socket.localPort }, NsdManager.PROTOCOL_DNS_SD, registration)
            }
            _code.value = localAddress()?.let { PairCode(it, socket.localPort, me.key) }
            while (kotlin.coroutines.coroutineContext.isActive) {
                val client = try { socket.accept() } catch (e: java.io.IOException) { break }
                scope.launch(Dispatchers.IO) {
                    try {
                        client.use { answer(it) }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        Log.w("Sync", "Refused a connection: ${e.javaClass.simpleName}")
                    }
                }
            }
        } finally {
            _code.value = null
            runCatching { nsd.unregisterService(registration) }
            socket.close()
        }
    }

    private fun answer(client: Socket) {
        client.soTimeout = 10_000
        val key = me.key
        val message = json.decodeFromString<Message>(Wire.receive(client.getInputStream(), key, "phone"))
        // The phone is where people type things in, so it wins when neither side is newer.
        val merged = store.mergeIn(message.state, theirsWinTies = true)
        if (!me.paired) store.update { it.copy(sync = it.sync.copy(paired = true)) }
        Wire.send(client.getOutputStream(), key, "tv", json.encodeToString(Message(me.id, name, merged.shared())))
        _lastPhone.value = message.name
    }

    // ---- Phone ----

    @OptIn(FlowPreview::class)
    private suspend fun follow() {
        scope.launch(kotlin.coroutines.coroutineContext) {
            store.state.map { it.shared() to it.sync.peers.map(Peer::id) }.distinctUntilChanged().debounce(2000).collectLatest { syncAll() }
        }
        while (true) { delay(60_000); syncAll() }
    }

    suspend fun syncAll() {
        for (p in me.peers) {
            val result = try {
                exchange(p)
                "Up to date"
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (e is UserError) e.message!! else "Not reachable. Open Tandem on the TV, on the same Wi-Fi."
            }
            _status.value += p.id to result
        }
    }

    /** Connects to the TV that showed this code. Returns its name. */
    suspend fun pair(input: String): String {
        val code = PairCode.parse(input) ?: throw UserError("That isn't a Tandem pairing code.")
        val peer = try {
            exchange(Peer("", "", code.key, code.host, code.port))
        } catch (e: java.io.IOException) {
            throw UserError("Couldn't reach the TV. Keep the code on its screen, and use the same Wi-Fi on both.")
        }
        store.update { s -> s.copy(sync = s.sync.copy(peers = s.sync.peers.filter { it.id != peer.id } + peer)) }
        _status.value += peer.id to "Up to date"
        return peer.name
    }

    fun forget(p: Peer) = store.update { s -> s.copy(sync = s.sync.copy(peers = s.sync.peers.filter { it.id != p.id })) }

    private suspend fun exchange(p: Peer): Peer = busy.withLock {
        withContext(Dispatchers.IO) {
            val (socket, host, port) = connect(p)
            socket.use { s ->
                s.soTimeout = 15_000
                Wire.send(s.getOutputStream(), p.key, "phone", json.encodeToString(Message(me.id, name, store.state.value.shared())))
                val reply = try {
                    json.decodeFromString<Message>(Wire.receive(s.getInputStream(), p.key, "tv"))
                } catch (e: java.io.EOFException) {
                    throw UserError("The TV didn't accept this phone. Pair it again.")
                }
                store.mergeIn(reply.state, theirsWinTies = false)
                val fresh = Peer(reply.id, reply.name, p.key, host, port)
                if (p.id.isNotEmpty() && fresh != p) store.update { st -> st.copy(sync = st.sync.copy(peers = st.sync.peers.map { if (it.id == p.id) fresh else it })) }
                fresh
            }
        }
    }

    /** Tries the last address, then looks for the TV by name, since routers hand out new addresses. */
    private suspend fun connect(p: Peer): Triple<Socket, String, Int> {
        fun open(host: String, port: Int) = Triple(Socket().apply { connect(InetSocketAddress(host, port), 3000) }, host, port)
        return try {
            open(p.host, p.port)
        } catch (e: java.io.IOException) {
            val found = if (p.id.isEmpty()) null else find("tandem-${p.id}")
            open(found?.first ?: throw e, found.second)
        }
    }

    @Suppress("DEPRECATION")
    private suspend fun find(service: String): Pair<String, Int>? {
        var listener: NsdManager.DiscoveryListener? = null
        try {
            return withTimeoutOrNull(5000) {
                suspendCancellableCoroutine { cont ->
                    val l = object : NsdManager.DiscoveryListener {
                        override fun onStartDiscoveryFailed(t: String, e: Int) { if (cont.isActive) cont.resume(null) }
                        override fun onStopDiscoveryFailed(t: String, e: Int) = Unit
                        override fun onDiscoveryStarted(t: String) = Unit
                        override fun onDiscoveryStopped(t: String) = Unit
                        override fun onServiceLost(i: NsdServiceInfo) = Unit
                        override fun onServiceFound(i: NsdServiceInfo) {
                            if (i.serviceName != service) return
                            nsd.resolveService(i, object : NsdManager.ResolveListener {
                                override fun onResolveFailed(i: NsdServiceInfo, e: Int) = Unit
                                override fun onServiceResolved(i: NsdServiceInfo) {
                                    val host = i.host?.hostAddress ?: return
                                    if (cont.isActive) cont.resume(host to i.port)
                                }
                            })
                        }
                    }
                    listener = l
                    nsd.discoverServices(TYPE, NsdManager.PROTOCOL_DNS_SD, l)
                }
            }
        } finally {
            listener?.let { l -> runCatching { nsd.stopServiceDiscovery(l) } }
        }
    }

    private companion object {
        const val PORT = 47180
        const val TYPE = "_tandem._tcp."
    }
}

/** This device's address on the home network. */
internal fun localAddress(): String? = NetworkInterface.getNetworkInterfaces().toList()
    .filter { it.isUp && !it.isLoopback && !it.isPointToPoint }
    .sortedByDescending { it.name.startsWith("wlan") || it.name.startsWith("eth") }
    .flatMap { it.inetAddresses.toList() }.filterIsInstance<Inet4Address>().firstOrNull { it.isSiteLocalAddress }?.hostAddress
