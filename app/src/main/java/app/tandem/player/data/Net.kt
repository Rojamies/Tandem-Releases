package app.tandem.player.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import okhttp3.Call
import okhttp3.Callback
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.IOException
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLException
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

val json = Json {
    ignoreUnknownKeys = true
    isLenient = true
    coerceInputValues = true
}

val http: OkHttpClient = OkHttpClient.Builder()
    .connectTimeout(15, TimeUnit.SECONDS)
    .readTimeout(60, TimeUnit.SECONDS)
    .build()

/** An error whose message is written for the person using the app. */
class UserError(message: String) : Exception(message)

class HttpError(val code: Int, val body: String) : IOException("HTTP $code")

suspend fun OkHttpClient.await(request: Request): Response = suspendCancellableCoroutine { cont ->
    val call = newCall(request)
    cont.invokeOnCancellation { call.cancel() }
    call.enqueue(object : Callback {
        override fun onFailure(call: Call, e: IOException) {
            if (cont.isActive) cont.resumeWithException(e)
        }

        override fun onResponse(call: Call, response: Response) {
            if (cont.isActive) cont.resume(response) else response.close()
        }
    })
}

/** Runs the request and hands a successful response to [read] on the IO dispatcher. */
suspend fun <T> OkHttpClient.fetch(request: Request, read: (Response) -> T): T =
    withContext(Dispatchers.IO) {
        await(request).use { r ->
            if (!r.isSuccessful) throw HttpError(r.code, r.body?.string().orEmpty().take(2000))
            read(r)
        }
    }

suspend fun OkHttpClient.fetchJson(request: Request): JsonElement = fetch(request) { r ->
    val text = r.body?.string().orEmpty()
    if (text.isBlank()) JsonNull else json.parseToJsonElement(text)
}

suspend fun getJson(url: String): JsonElement =
    http.fetchJson(Request.Builder().url(url).build())

// Providers disagree on whether numbers are strings, so every read is tolerant.
val JsonElement?.obj: JsonObject? get() = this as? JsonObject
val JsonElement?.arr: JsonArray get() = this as? JsonArray ?: JsonArray(emptyList())

fun JsonObject.str(key: String): String? =
    (this[key] as? JsonPrimitive)?.takeIf { it !is JsonNull }?.content?.takeIf { it.isNotBlank() }

fun JsonObject.long(key: String): Long? = str(key)?.let { it.toLongOrNull() ?: it.toDoubleOrNull()?.toLong() }
fun JsonObject.int(key: String): Int? = long(key)?.toInt()
fun JsonObject.bool(key: String): Boolean = str(key).let { it == "true" || it == "1" }

/** A message safe to show: never includes the URL, which can carry a username and password. */
fun Throwable.friendly(): String = when (this) {
    is UserError -> message ?: "Something went wrong."
    is HttpError -> when (code) {
        401, 403 -> "The server refused the sign-in (error $code). Check your details and subscription."
        404 -> "The server has nothing at that address (error 404)."
        429 -> "Too many requests. Wait a minute and try again."
        in 500..599 -> "The server is having trouble (error $code). Try again later."
        else -> "The server answered with error $code."
    }
    is UnknownHostException -> "Can't find that server. Check the address and your connection."
    is SocketTimeoutException -> "The server took too long to answer."
    is ConnectException -> "Can't connect to the server."
    is SSLException -> "Couldn't make a secure connection to the server."
    is kotlinx.serialization.SerializationException -> "The server sent something the app can't read."
    is IllegalArgumentException -> "That address doesn't look right."
    else -> "Something went wrong (${javaClass.simpleName})."
}
