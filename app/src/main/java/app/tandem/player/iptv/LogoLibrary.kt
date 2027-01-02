package app.tandem.player.iptv

import app.tandem.player.data.arr
import app.tandem.player.data.fetch
import app.tandem.player.data.http
import app.tandem.player.data.json
import app.tandem.player.data.obj
import app.tandem.player.data.str
import java.io.File
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.Request

private const val TREE = "https://api.github.com/repos/tv-logo/tv-logos/git/trees/main?recursive=1"
private const val RAW = "https://raw.githubusercontent.com/tv-logo/tv-logos/main/"
private const val WEEK = 7 * 24 * 3_600_000L

/** Fetches the list of icons there are, once a week, and keeps it on the device. */
class LogoLibrary(private val file: File) {
    private val _index = MutableStateFlow<LogoIndex?>(null)
    val index: StateFlow<LogoIndex?> = _index
    /** Whether channels without an icon are given one by name. */
    val auto = MutableStateFlow(false)
    val home: String = Locale.getDefault().country.lowercase().let { if (it == "gb") "uk" else it.ifEmpty { "us" } }
    private val loading = Mutex()
    private var loadedAt = 0L

    fun url(path: String) = RAW + path

    /** Does nothing when the list is recent. A failure keeps the old one, and is tried again next time. */
    suspend fun load() = loading.withLock {
        withContext(Dispatchers.IO) {
            val now = System.currentTimeMillis()
            if (_index.value != null && now - loadedAt < WEEK) return@withContext
            if (_index.value == null && file.exists()) runCatching {
                _index.value = LogoIndex(file.readLines())
                loadedAt = file.lastModified()
            }
            if (_index.value != null && now - loadedAt < WEEK) return@withContext
            try {
                val paths = http.fetch(Request.Builder().url(TREE).build()) { r ->
                    json.parseToJsonElement(r.body!!.string()).obj?.get("tree").arr.mapNotNull { it.obj?.str("path") }
                        .filter { it.startsWith("countries/") && it.endsWith(".png") }
                }
                if (paths.isNotEmpty()) {
                    _index.value = LogoIndex(paths)
                    loadedAt = now
                    file.writeText(paths.joinToString("\n"))
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // No icons are better than a crash.
            }
        }
    }
}
