package app.tandem.player.ui

import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import kotlinx.coroutines.withContext
import kotlinx.coroutines.launch
import kotlinx.coroutines.Dispatchers
import java.io.ByteArrayOutputStream
import coil.imageLoader
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.foundation.Image
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.compose.rememberLauncherForActivityResult
import android.util.Base64
import android.net.Uri
import android.graphics.BitmapFactory
import android.content.Context
import android.content.ActivityNotFoundException
import kotlinx.coroutines.delay
import app.tandem.player.data.UserError
import app.tandem.player.iptv.imageAddress
import android.graphics.Bitmap
import android.graphics.drawable.BitmapDrawable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.tandem.player.graph
import app.tandem.player.iptv.Channel
import app.tandem.player.iptv.LogoIndex
import coil.compose.AsyncImage
import coil.request.ImageRequest

/** Which library pictures turned out to have a transparent background, by address. */
private val checked = mutableStateMapOf<String, Boolean>()

private fun seeThrough(b: Bitmap): Boolean {
    if (!b.hasAlpha()) return false
    val x = b.width - 1
    val y = b.height - 1
    return listOf(b.getPixel(0, 0), b.getPixel(x, 0), b.getPixel(0, y), b.getPixel(x, y)).count { it ushr 24 < 16 } >= 3
}

/** A picture the person uploaded is kept in the settings as text, so that it syncs with them. */
private const val UPLOAD = "data:image/png;base64,"
/** All uploads together stay well inside what one sync can carry. */
private const val UPLOAD_ROOM = 3_000_000

private fun uploaded(logo: String): Bitmap? = runCatching {
    val bytes = Base64.decode(logo.removePrefix(UPLOAD), Base64.DEFAULT)
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
}.getOrNull()

/** The picture at [uri] shrunk to icon size, or null if it isn't a picture. */
private suspend fun readUpload(context: Context, uri: Uri): String? = withContext(Dispatchers.Default) {
    val request = ImageRequest.Builder(context).data(uri).size(200).allowHardware(false).build()
    val full = (context.imageLoader.execute(request).drawable as? BitmapDrawable)?.bitmap ?: return@withContext null
    // Smaller still if it is the sort of picture that doesn't pack down well.
    var out = ByteArray(0)
    for (side in listOf(200, 128, 96)) {
        val by = minOf(1f, side.toFloat() / maxOf(full.width, full.height))
        val small = if (by == 1f) full else Bitmap.createScaledBitmap(full, maxOf(1, (full.width * by).toInt()), maxOf(1, (full.height * by).toInt()), true)
        out = ByteArrayOutputStream().also { small.compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()
        if (out.size <= 60_000) break
    }
    UPLOAD + Base64.encodeToString(out, Base64.NO_WRAP)
}

/**
 * The service's icon, or the one the person picked. Where there's none, or it won't load, one is looked for by
 * name, and shown only if its background is transparent. Failing all that, the first letters of the name.
 */
@Composable
fun ChannelLogo(c: Channel, modifier: Modifier) = Box(modifier, Alignment.Center) {
    val upload = remember(c.logo) { c.logo?.takeIf { it.startsWith(UPLOAD) }?.let(::uploaded) }
    if (upload != null) {
        Image(upload.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
        return@Box
    }
    var broken by remember(c.logo) { mutableStateOf(false) }
    val own = c.logo?.takeUnless { broken }
    if (own != null) {
        AsyncImage(own, null, Modifier.fillMaxSize(), contentScale = ContentScale.Fit, onError = { broken = true })
        return@Box
    }
    val auto by graph.logos.auto.collectAsState()
    val index by graph.logos.index.collectAsState()
    val found = remember(auto, index, c.id, c.name, c.listed) {
        if (!auto) null else index?.find(listOf(c.listed, c.name), c.group, graph.logos.home)?.let(graph.logos::url)
    }
    val ok = found?.let { checked[it] }
    if (ok != true) Text(c.name.take(3).uppercase(), color = Muted, fontWeight = FontWeight.Bold)
    if (found != null && ok != false) {
        val context = LocalContext.current
        // A hardware bitmap's pixels can't be read.
        val request = remember(found) { ImageRequest.Builder(context).data(found).allowHardware(false).build() }
        AsyncImage(
            request, null, Modifier.fillMaxSize().alpha(if (ok == true) 1f else 0f), contentScale = ContentScale.Fit,
            onSuccess = { s -> checked[found] = (s.result.drawable as? BitmapDrawable)?.bitmap?.let(::seeThrough) == true },
        )
    }
}

/** [IconDialog] for a playlist's channel, saving the choice with its playlist. */
@Composable
fun ChannelIconDialog(c: Channel, onClose: () -> Unit) {
    val state by graph.store.state.collectAsState()
    val p = state.playlists.firstOrNull { it.id == c.playlist } ?: return
    IconDialog(c, c.id in p.channelLogos, { url ->
        graph.store.updatePlaylist(p.id) { it.copy(channelLogos = if (url == null) it.channelLogos - c.id else it.channelLogos + (c.id to url)) }
    }, onClose)
}

/** Picks a channel's icon from the library or from a link. [onPick] gets null to go back to the service's own. */
@Composable
fun IconDialog(c: Channel, picked: Boolean, onPick: (String?) -> Unit, onClose: () -> Unit) {
    var query by remember { mutableStateOf(LogoIndex.clean(c.name)) }
    var link by remember { mutableStateOf("") }
    // What the pasted link leads to, or why it leads nowhere.
    var picture by remember(link) { mutableStateOf<String?>(null) }
    var wrong by remember(link) { mutableStateOf<String?>(null) }
    LaunchedEffect(link) {
        if (link.isBlank()) return@LaunchedEffect
        delay(500)
        try {
            picture = imageAddress(link)
        } catch (e: UserError) {
            wrong = e.message
        }
    }
    val index by graph.logos.index.collectAsState()
    var tried by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        graph.logos.load()
        tried = true
    }
    val results = remember(index, query) { index?.search(query, graph.logos.home).orEmpty() }
    fun pick(url: String?) {
        onPick(url)
        onClose()
    }
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var trouble by remember { mutableStateOf<String?>(null) }
    val chooser = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) scope.launch {
            val picture = readUpload(context, uri)
            val used = graph.store.state.value.playlists.sumOf { p -> p.channelLogos.values.sumOf { if (it.startsWith(UPLOAD)) it.length else 0 } }
            if (picture == null) trouble = "That file couldn't be read as a picture."
            else if (used + picture.length > UPLOAD_ROOM) trouble = "There's no room for more uploaded icons. Use the original on some channels, or pick icons from the list."
            else pick(picture)
        }
    }
    AppDialog(
        onDismissRequest = onClose,
        title = { Text("Icon for ${c.name}") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), Arrangement.spacedBy(10.dp)) {
                Field(query, { query = it }, "Search icons", Modifier.focusRequester(rememberFocus()), onDone = {})
                if (results.isEmpty()) Text(
                    if (index != null) "No icons found. Try fewer words." else if (tried) "The icon list couldn't be loaded." else "Loading icons…",
                    color = Muted, style = MaterialTheme.typography.bodySmall,
                )
                else LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(results, key = { it }) { path ->
                        FocusCard({ pick(graph.logos.url(path)) }, focusKey = "icon:$path") {
                            AsyncImage(graph.logos.url(path), path.substringAfterLast('/').removeSuffix(".png"), Modifier.padding(10.dp).size(96.dp, 64.dp), contentScale = ContentScale.Fit)
                        }
                    }
                }
                Field(link, { link = it }, "Or paste an image link", uri = true, onDone = {})
                val found = picture
                if (found != null) {
                    AsyncImage(
                        found, "The picture at that link", Modifier.size(144.dp, 96.dp), contentScale = ContentScale.Fit,
                        onError = { picture = null; wrong = "That picture wouldn't load. The website may not allow it." },
                    )
                    ActionButton("Use this picture", { pick(found) })
                } else if (link.isNotBlank()) Text(wrong ?: "Looking for the picture…", color = Muted, style = MaterialTheme.typography.bodySmall)
                ActionButton("Upload a picture", {
                    trouble = null
                    try {
                        chooser.launch("image/*")
                    } catch (e: ActivityNotFoundException) {
                        trouble = "This device can't browse for files. Upload it on your phone, and it will sync here."
                    }
                })
                trouble?.let { Text(it, color = Muted, style = MaterialTheme.typography.bodySmall) }
                if (picked) ActionButton("Use the original", { pick(null) })
            }
        },
        confirmButton = { ActionButton("Close", onClose) },
    )
}
