package app.tandem.player.update

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.os.Build
import app.tandem.player.BuildConfig
import app.tandem.player.data.HttpError
import app.tandem.player.data.Store
import app.tandem.player.data.UserError
import app.tandem.player.data.arr
import app.tandem.player.data.fetch
import app.tandem.player.data.fetchJson
import app.tandem.player.data.friendly
import app.tandem.player.data.http
import app.tandem.player.data.long
import app.tandem.player.data.obj
import app.tandem.player.data.str
import app.tandem.player.graph
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject
import okhttp3.Request
import java.io.File
import java.security.MessageDigest

data class Release(val version: String, val build: Int, val notes: String, val url: String, val size: Long, val sha256: String?)

sealed interface UpdateState {
    data object Idle : UpdateState
    data object Checking : UpdateState
    data object UpToDate : UpdateState
    data class Available(val release: Release) : UpdateState
    data class Downloading(val release: Release, val fraction: Float) : UpdateState
    data class Installing(val release: Release) : UpdateState
    data class Failed(val message: String, val release: Release?) : UpdateState
}

/**
 * Reads a GitHub release. The title has the version, and the last part of the tag is the build number.
 * The test channel's tag is always "test", so its title has the build number and its file the version.
 */
fun parseRelease(o: JsonObject): Release? {
    val tag = o.str("tag_name") ?: return null
    val test = tag == "test"
    val number = if (test) Regex("""^Test build (\d+)$""").find(o.str("name").orEmpty()) else Regex("""^v\d+\.\d+\.(\d+)$""").find(tag)
    val build = number?.groupValues?.get(1)?.toIntOrNull() ?: return null
    val apk = o["assets"].arr.mapNotNull { it.obj }.firstOrNull { it.str("name").orEmpty().endsWith(".apk") } ?: return null
    val version = if (test) {
        apk.str("name").orEmpty().removePrefix("tandem-test-").substringBefore('-') + " build $build"
    } else {
        o.str("name")?.removePrefix("Tandem ")?.takeIf { it.isNotBlank() } ?: tag.removePrefix("v")
    }
    return Release(
        version, build, o.str("body").orEmpty(), apk.str("url") ?: return null, apk.long("size") ?: 0,
        apk.str("digest")?.takeIf { it.startsWith("sha256:") }?.removePrefix("sha256:"),
    )
}

/** Finds new versions in the project's GitHub releases and installs them. */
class Updater(private val context: Context, private val store: Store, private val scope: CoroutineScope) {
    private val _state = MutableStateFlow<UpdateState>(UpdateState.Idle)
    val state = _state.asStateFlow()
    private var job: Job? = null
    private var checkedAt = 0L

    /** Whether to ask about an update once one is found. Only opening the app turns this on. */
    val asking = MutableStateFlow(false)
    private var opened = false

    /** What checks are made with: nothing for public releases, and null when a token is still needed. */
    private fun access(): String? = when {
        !BuildConfig.SELF_UPDATE -> null
        BuildConfig.PUBLIC_REPO.isNotEmpty() -> ""
        else -> store.state.value.githubToken
    }

    private fun Request.Builder.signedWith(token: String) = apply { if (token.isNotEmpty()) header("Authorization", "Bearer $token") }

    /** The app was opened. [fresh] is false when Android only rebuilt its window. */
    fun appOpened(fresh: Boolean) {
        if (opened && !fresh) return
        opened = true
        val busy = _state.value is UpdateState.Downloading || _state.value is UpdateState.Installing
        if (access() == null || busy) return
        asking.value = true
        check(quiet = true)
    }

    /** A quiet check now and then. It says nothing unless there is an update. */
    fun checkQuietly() {
        if (access() == null || job?.isActive == true || System.currentTimeMillis() - checkedAt < 3 * 3600_000L) return
        check(quiet = true)
    }

    fun check(quiet: Boolean = false) {
        val token = access() ?: return
        job?.cancel()
        job = scope.launch {
            if (!quiet) {
                asking.value = false
                _state.value = UpdateState.Checking
            }
            try {
                val r = if (quiet) patiently { latest(token) } else latest(token)
                checkedAt = System.currentTimeMillis()
                _state.value = if (r != null && r.build > BuildConfig.BUILD) UpdateState.Available(r) else if (quiet) UpdateState.Idle else UpdateState.UpToDate
                if (_state.value !is UpdateState.Available) asking.value = false
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                asking.value = false
                if (!quiet) _state.value = UpdateState.Failed(message(e), null)
            }
        }
    }

    /** A TV that just woke up may need a moment to get online. */
    private suspend fun <T> patiently(task: suspend () -> T): T {
        repeat(3) {
            try {
                return task()
            } catch (e: HttpError) {
                throw e
            } catch (e: java.io.IOException) {
                delay(5000)
            }
        }
        return task()
    }

    /** Checks a token by using it. */
    suspend fun tryToken(token: String) {
        try {
            latest(token)
        } catch (e: HttpError) {
            throw UserError(message(e))
        }
    }

    private suspend fun latest(token: String): Release? {
        // Test builds follow the "test" pre-release, which "latest" never includes.
        val channel = if (BuildConfig.TEST_BUILD) "tags/test" else "latest"
        val repo = BuildConfig.PUBLIC_REPO.ifEmpty { REPO }
        val request = Request.Builder().url("https://api.github.com/repos/$repo/releases/$channel")
            .signedWith(token).header("Accept", "application/vnd.github+json").build()
        return http.fetchJson(request).obj?.let(::parseRelease)
    }

    private fun message(e: Exception) = if (BuildConfig.PUBLIC_REPO.isEmpty() && e is HttpError && e.code in listOf(401, 403, 404))
        "GitHub didn't accept the token. It may have expired, or not cover the Tandem repository." else e.friendly()

    fun install(r: Release) {
        val token = access() ?: return
        job?.cancel()
        job = scope.launch {
            try {
                _state.value = UpdateState.Downloading(r, 0f)
                val file = download(r, token)
                _state.value = UpdateState.Installing(r)
                hand(file)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.value = UpdateState.Failed(e.friendly(), r)
            }
        }
    }

    private suspend fun download(r: Release, token: String): File {
        val file = File(context.cacheDir, "update.apk")
        // GitHub passes this on to a download server, and OkHttp doesn't send the token there.
        val request = Request.Builder().url(r.url).signedWith(token).header("Accept", "application/octet-stream").build()
        val hash = MessageDigest.getInstance("SHA-256")
        http.fetch(request) { response ->
            file.outputStream().use { out ->
                val input = response.body!!.byteStream()
                val buffer = ByteArray(64 * 1024)
                var done = 0L
                while (true) {
                    val n = input.read(buffer)
                    if (n < 0) break
                    out.write(buffer, 0, n)
                    hash.update(buffer, 0, n)
                    done += n
                    if (r.size > 0) _state.value = UpdateState.Downloading(r, done.toFloat() / r.size)
                }
            }
        }
        val got = hash.digest().joinToString("") { "%02x".format(it) }
        if (r.sha256 != null && !got.equals(r.sha256, true)) throw UserError("The download was damaged. Try again.")
        return file
    }

    /** Android checks that the update is signed with the same key before replacing the app. */
    private fun hand(file: File) {
        val installer = context.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
            setAppPackageName(context.packageName)
            if (Build.VERSION.SDK_INT >= 31) setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
        }
        val id = installer.createSession(params)
        installer.openSession(id).use { s ->
            s.openWrite("tandem", 0, file.length()).use { out -> file.inputStream().use { it.copyTo(out) }; s.fsync(out) }
            val flags = PendingIntent.FLAG_UPDATE_CURRENT or if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0
            s.commit(PendingIntent.getBroadcast(context, id, Intent(context, InstallReceiver::class.java), flags).intentSender)
        }
        file.delete()
    }

    fun installerSaid(status: Int) {
        val r = (_state.value as? UpdateState.Installing)?.release
        _state.value = when (status) {
            PackageInstaller.STATUS_SUCCESS -> UpdateState.UpToDate
            PackageInstaller.STATUS_FAILURE_ABORTED -> r?.let { UpdateState.Available(it) } ?: UpdateState.Idle
            PackageInstaller.STATUS_FAILURE_CONFLICT, PackageInstaller.STATUS_FAILURE_INCOMPATIBLE -> UpdateState.Failed("This update can't replace the installed copy. It was signed with a different key.", r)
            PackageInstaller.STATUS_FAILURE_STORAGE -> UpdateState.Failed("There isn't enough free space to install the update.", r)
            else -> UpdateState.Failed("Android didn't install the update. Check that Tandem may install apps, in the device's settings.", r)
        }
    }

    private companion object {
        const val REPO = "Rojamies/Tandem"
    }
}

class InstallReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
        if (status != PackageInstaller.STATUS_PENDING_USER_ACTION) return graph.updater.installerSaid(status)
        @Suppress("DEPRECATION")
        val confirm = intent.getParcelableExtra<Intent>(Intent.EXTRA_INTENT) ?: return
        context.startActivity(confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }
}