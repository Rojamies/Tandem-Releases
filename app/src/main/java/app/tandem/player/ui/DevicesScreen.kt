package app.tandem.player.ui

import android.graphics.Bitmap
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.text.style.TextOverflow
import app.tandem.player.BuildConfig
import app.tandem.player.graph
import app.tandem.player.sync.PairCode
import app.tandem.player.update.Release
import app.tandem.player.update.UpdateState
import com.google.zxing.BarcodeFormat
import com.google.zxing.qrcode.QRCodeWriter
import com.journeyapps.barcodescanner.ScanContract
import com.journeyapps.barcodescanner.ScanOptions

@Composable
fun DevicesSection(nav: Nav) = Section(if (LocalUiMode.current.isTv) "Your phone" else "Your TVs", Color.White) {
    val state by graph.store.state.collectAsState()
    if (LocalUiMode.current.isTv) {
        if (state.sync.paired) {
            Text("Paired. Sign-ins, add-ons, favourites and watch history stay the same as on your phone while Tandem is open here.", color = Muted)
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                ActionButton("Show pairing code", { nav.open(Screen.Pair) })
                ActionButton("Unpair", { graph.sync.unpairAll() })
            }
        } else {
            Text("Set everything up on your phone, and it appears here.", color = Muted)
            ActionButton("Pair with a phone", { nav.open(Screen.Pair) })
        }
        return@Section
    }
    val status by graph.sync.status.collectAsState()
    val actions = rememberActions()
    var typing by remember { mutableStateOf(false) }
    var code by remember { mutableStateOf("") }
    var added by remember { mutableStateOf<String?>(null) }
    fun pair(text: String) = actions.run("Connecting to the TV…") {
        added = graph.sync.pair(text)
        typing = false
        code = ""
    }
    val scan = rememberLauncherForActivityResult(ScanContract()) { result -> result.contents?.let(::pair) }

    Text("Sign-ins, add-ons, favourites and watch history stay the same on both. On the TV, open Settings, then ${SettingsGroup.DEVICES.label}, and choose Pair with a phone.", color = Muted)
    state.sync.peers.forEach { p ->
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Column(Modifier.weight(1f)) {
                Text(p.name)
                Text(status[p.id] ?: "Waiting to sync", color = Muted, style = MaterialTheme.typography.bodySmall)
            }
            ActionButton("Remove", { graph.sync.forget(p) })
        }
    }
    added?.let { Text("Connected to $it.", color = OnDemand) }
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        ActionButton("Scan TV code", {
            scan.launch(ScanOptions().setDesiredBarcodeFormats(ScanOptions.QR_CODE).setPrompt("Point at the code on your TV").setBeepEnabled(false).setOrientationLocked(false))
        })
        if (state.sync.peers.isNotEmpty()) ActionButton("Sync now", { actions.run("Syncing…") { graph.sync.syncAll() } })
        else if (!typing) ActionButton("Type it", { typing = true })
    }
    if (typing) {
        Field(code, { code = it }, "Code under the picture", onDone = { pair(code) })
        ActionButton("Connect", { pair(code) })
    }
}

/** The TV's side of pairing. */
@Composable
fun PairScreen(nav: Nav) {
    val code by graph.sync.code.collectAsState()
    val phone by graph.sync.lastPhone.collectAsState()
    LaunchedEffect(Unit) { graph.sync.offerPairing() }
    Box(Modifier.fillMaxSize(), Alignment.Center) {
        val name = phone
        val c = code
        if (name != null) Notice("Connected to $name", "Your sign-ins and add-ons are here now. Changes on either device reach the other while Tandem is open on both.") {
            ActionButton("Done", { nav.back() }, initial = true)
        } else if (c == null) Notice("Getting ready", "The TV needs to be connected to your home network.")
        else Row(horizontalArrangement = Arrangement.spacedBy(36.dp), verticalAlignment = Alignment.CenterVertically) {
            Image(remember(c) { qr(PairCode.PREFIX + c.text()).asImageBitmap() }, "Pairing code", Modifier.size(260.dp).background(Color.White).padding(6.dp))
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Heading("Pair with your phone")
                Text("1. Open Tandem on your phone, on the same Wi-Fi.")
                Text("2. Go to Settings, Devices & updates, then Your TVs.")
                Text("3. Choose Scan TV code and point it here.")
                Text("Or type this code:", Modifier.padding(top = 10.dp), color = Muted)
                Text(c.text().chunked(4).joinToString(" "), fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold)
                Text("Only show this to people you trust: it gives access to your sign-ins.", color = Muted, style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}

internal fun qr(text: String): Bitmap {
    val m = QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, 520, 520)
    val pixels = IntArray(m.width * m.height) { if (m[it % m.width, it / m.width]) android.graphics.Color.BLACK else android.graphics.Color.WHITE }
    return Bitmap.createBitmap(pixels, m.width, m.height, Bitmap.Config.RGB_565)
}

@Composable
fun UpdatesSection() = Section("App updates", Color.White) {
    val state by graph.store.state.collectAsState()
    val update by graph.updater.state.collectAsState()
    val actions = rememberActions()
    var token by remember { mutableStateOf("") }
    val tv = LocalUiMode.current.isTv
    val name = if (BuildConfig.TEST_BUILD) "Tandem Test ${BuildConfig.VERSION_NAME} build ${BuildConfig.BUILD}" else "Tandem ${BuildConfig.VERSION_NAME}"
    Text("You have $name.", color = Muted)
    // Public releases need no token.
    val needsToken = BuildConfig.PUBLIC_REPO.isEmpty()
    if (needsToken && state.githubToken == null) {
        Text(
            if (tv) "Add your GitHub token on your phone, and it reaches this TV when they're paired. You can also type it here."
            else "Tandem's repository is private, so checking for updates needs a read-only GitHub token. Paste it once; paired TVs get it too.",
            color = Muted, style = MaterialTheme.typography.bodySmall,
        )
        fun save() = actions.run("Checking the token…") {
            val t = token.trim()
            if (t.isEmpty()) return@run
            graph.updater.tryToken(t)
            graph.store.update { it.copy(githubToken = t) }
            token = ""
            graph.updater.check()
        }
        Field(token, { token = it }, "GitHub token", secret = true, onDone = ::save)
        ActionButton("Save token", ::save)
        return@Section
    }
    UpdateStatus(update)
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        when (val u = update) {
            is UpdateState.Available -> ActionButton("Install ${u.release.version}", { graph.updater.install(u.release) }, accent = Color(0xFF23756A))
            is UpdateState.Downloading, is UpdateState.Installing, UpdateState.Checking -> Unit
            is UpdateState.Failed -> ActionButton("Try again", { u.release?.let(graph.updater::install) ?: graph.updater.check() })
            else -> ActionButton("Check for updates", { graph.updater.check() })
        }
        if (needsToken) ActionButton("Remove token", { graph.store.update { it.copy(githubToken = null) } })
    }
}

@Composable
private fun UpdateStatus(u: UpdateState) = when (u) {
    UpdateState.Idle -> Unit
    UpdateState.Checking -> Text("Checking…", color = Muted)
    UpdateState.UpToDate -> Text("That's the newest version.", color = OnDemand)
    is UpdateState.Available -> ReleaseNotes(u.release)
    is UpdateState.Downloading -> Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Downloading ${u.release.version}… ${(u.fraction * 100).toInt()}%", color = Muted)
        Bar(u.fraction, OnDemand, Modifier.fillMaxWidth())
    }
    is UpdateState.Installing -> Text("Installing ${u.release.version}. Tandem closes when it's done; open it again to use the new version.", color = Muted)
    is UpdateState.Failed -> Text(u.message, color = Live)
}

@Composable
private fun ReleaseNotes(r: Release) = Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
    Text("Version ${r.version} is ready.", color = OnDemand)
    if (r.notes.isNotBlank()) Text(r.notes.trim(), color = Muted, maxLines = 8, style = MaterialTheme.typography.bodySmall)
}

/** Offers an update when the app opens, and shows how it's going once accepted. */
@Composable
fun UpdatePrompt() {
    val asking by graph.updater.asking.collectAsState()
    val update by graph.updater.state.collectAsState()
    if (!asking) return
    val close = { graph.updater.asking.value = false }
    val focus = remember { FocusRequester() }
    when (val u = update) {
        is UpdateState.Available -> AppDialog(
            onDismissRequest = close,
            title = { Text("Update to Tandem ${u.release.version}?") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), Arrangement.spacedBy(10.dp)) {
                    Text("You have ${BuildConfig.VERSION_NAME}.")
                    if (u.release.notes.isNotBlank()) Text(u.release.notes.trim(), color = Muted, maxLines = 12, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall)
                }
            },
            confirmButton = {
                ActionButton("Update", { graph.updater.install(u.release) }, Modifier.focusRequester(focus), accent = Color(0xFF23756A))
                LaunchedEffect(Unit) { withFrameNanos { }; runCatching { focus.requestFocus() } }
            },
            dismissButton = { ActionButton("Not now", close) },
        )
        is UpdateState.Downloading, is UpdateState.Installing -> AppDialog(
            onDismissRequest = close, text = { UpdateStatus(u) }, confirmButton = { ActionButton("Hide", close) },
        )
        is UpdateState.Failed -> if (u.release != null) AppDialog(
            onDismissRequest = close, text = { UpdateStatus(u) },
            confirmButton = { ActionButton("Try again", { graph.updater.install(u.release) }) },
            dismissButton = { ActionButton("Close", close) },
        )
        else -> Unit
    }
}

/** Shown on Home while an update is waiting. */
@Composable
fun UpdateBanner() {
    val update by graph.updater.state.collectAsState()
    val release = when (val u = update) {
        is UpdateState.Available -> u.release
        is UpdateState.Downloading -> u.release
        is UpdateState.Installing -> u.release
        is UpdateState.Failed -> u.release ?: return
        else -> return
    }
    FocusCard({ if (update is UpdateState.Available || update is UpdateState.Failed) graph.updater.install(release) }, Modifier.fillMaxWidth().padding(horizontal = 16.dp), focusKey = "update", grow = false) {
        Column(Modifier.padding(18.dp), Arrangement.spacedBy(4.dp)) {
            if (update is UpdateState.Available) {
                Text("Update to Tandem ${release.version}", color = OnDemand, fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.titleMedium)
                Text("Select to download and install it.", color = Muted)
            } else UpdateStatus(update)
        }
    }
}