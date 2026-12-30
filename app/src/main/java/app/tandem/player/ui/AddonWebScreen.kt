package app.tandem.player.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleStartEffect
import app.tandem.player.addons.AddonClient
import app.tandem.player.addons.AddonRepository
import app.tandem.player.addons.LinkPage
import app.tandem.player.graph
import app.tandem.player.sync.PairCode
import app.tandem.player.sync.localAddress
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.net.ServerSocket

private const val PORT = 47181

/** On a TV: add-ons pasted into a web page from any phone or computer on the same network. */
@Composable
fun AddonWebScreen(nav: Nav) {
    val scope = rememberCoroutineScope()
    var address by remember { mutableStateOf<String?>(null) }
    var added by remember { mutableStateOf<String?>(null) }
    // Listens only while this screen is showing, at a new address each time.
    LifecycleStartEffect(Unit) {
        val socket = runCatching { ServerSocket(PORT) }.recoverCatching { ServerSocket(0) }.getOrNull()
        val secret = PairCode.newKey().take(8).lowercase()
        val page = LinkPage(secret) { link ->
            val url = AddonClient.normaliseUrl(link)
            val addon = AddonClient.load(url)
            graph.store.update { it.copy(addons = AddonRepository.ordered(it.addons + url)) }
            added = addon.name
            addon.name
        }
        address = socket?.let { s -> localAddress()?.let { "http://$it:${s.localPort}/$secret" } }
        val job = socket?.let { scope.launch(Dispatchers.IO) { page.serve(it) } }
        onStopOrDispose {
            job?.cancel()
            socket?.close()
        }
    }
    Box(Modifier.fillMaxSize(), Alignment.Center) {
        val a = address
        Row(horizontalArrangement = Arrangement.spacedBy(36.dp), verticalAlignment = Alignment.CenterVertically) {
            if (a != null) Image(remember(a) { qr(a).asImageBitmap() }, "Web address", Modifier.size(240.dp).background(Color.White).padding(6.dp))
            Column(Modifier.widthIn(max = 460.dp), Arrangement.spacedBy(12.dp)) {
                Heading("Add an add-on")
                if (a == null) Text("The TV needs to be connected to your home network.")
                else {
                    Text("1. On a phone or computer on the same Wi-Fi, scan the code or type this into a web browser:")
                    Text(a, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold)
                    Text("2. Paste your add-on link there and choose Add to TV.")
                    Text("Use this on your own network only: the link is sent across it unencrypted.", color = Muted, style = MaterialTheme.typography.bodySmall)
                }
                added?.let { Text("Added $it.", color = OnDemand, fontWeight = FontWeight.SemiBold) }
                ActionButton("Done", { nav.back() }, initial = true)
            }
        }
    }
}
