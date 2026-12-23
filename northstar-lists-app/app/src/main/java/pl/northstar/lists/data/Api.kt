package pl.northstar.lists.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.sse.EventSource
import okhttp3.sse.EventSourceListener
import okhttp3.sse.EventSources
import java.io.IOException
import java.io.InputStream
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume

/** The server responded with an error. The UI shows a translated message based on [code]. */
class ApiException(val code: Int, message: String) : IOException(message)

/** The address answers, but not the way a Northstar Lists server does. */
class NotListsServerException(cause: Throwable? = null) : IOException("No Northstar Lists server at this address.", cause)

/** The format of everything exchanged with the server. */
internal val wireJson = Json {
    ignoreUnknownKeys = true
    encodeDefaults = true
}

/**
 * Reads a successful response. One that makes no sense (e.g. a proxy's HTML page or a number out of
 * range) counts as a failed connection, so callers handle it together with other network errors.
 */
internal inline fun <reified T> decodeResponse(body: String): T = try {
    wireJson.decodeFromString<T>(body)
} catch (e: SerializationException) {
    throw NotListsServerException(e)
}

/** Adds https:// when the protocol is missing and strips trailing slashes. */
fun normalizeUrl(input: String): String {
    val trimmed = input.trim().trimEnd('/')
    return if (trimmed.startsWith("http://") || trimmed.startsWith("https://")) trimmed else "https://$trimmed"
}

class Api {
    private val jsonType = "application/json; charset=utf-8".toMediaType()

    private val client = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .build()

    // The server writes to the stream every 25 s; a minute of silence means the connection is gone.
    private val streamClient = client.newBuilder().readTimeout(60, TimeUnit.SECONDS).build()

    /** Checks that the address belongs to a server of this app. */
    suspend fun health(baseUrl: String) {
        val body = call(Request.Builder().url("$baseUrl/api/health").build())
        if (decodeResponse<HealthResponse>(body).app != "northstar-lists") throw NotListsServerException()
    }

    suspend fun login(baseUrl: String, password: String, device: String): LoginResponse =
        decodeResponse(post("$baseUrl/api/login", null, wireJson.encodeToString(LoginRequest(password, device))))

    suspend fun logout(session: Session) {
        post("${session.url}/api/logout", session.token, "{}")
    }

    suspend fun sync(session: Session, request: SyncRequest): SyncResponse =
        decodeResponse(post("${session.url}/api/sync", session.token, wireJson.encodeToString(request)))

    /** The app build the server offers, or null when it has none (a server too old to keep builds included). */
    suspend fun appRelease(session: Session): AppRelease? {
        val request = Request.Builder().url("${session.url}/api/app").header("Authorization", "Bearer ${session.token}")
        return try {
            decodeResponse<AppRelease>(call(request.build()))
        } catch (e: ApiException) {
            if (e.code == 404) null else throw e
        }
    }

    /** Downloads the app build and hands its bytes to [read] as they arrive. */
    suspend fun downloadApp(session: Session, read: (InputStream) -> Unit) = withContext(Dispatchers.IO) {
        val request = Request.Builder()
            .url("${session.url}/api/app/apk")
            .header("Authorization", "Bearer ${session.token}")
            .build()
        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw ApiException(response.code, "HTTP ${response.code}")
            read(response.body.byteStream())
        }
    }

    /**
     * Listens for change notifications from the server and returns only once the connection drops.
     * [onRev] receives the current change number: once after connecting and after every change.
     * Returns the HTTP status if the server rejected the connection, otherwise null.
     */
    suspend fun listen(session: Session, onRev: (Long) -> Unit): Int? = suspendCancellableCoroutine { cont ->
        val request = Request.Builder()
            .url("${session.url}/api/events")
            .header("Authorization", "Bearer ${session.token}")
            .build()
        val source = EventSources.createFactory(streamClient).newEventSource(request, object : EventSourceListener() {
            override fun onEvent(eventSource: EventSource, id: String?, type: String?, data: String) {
                data.trim().toLongOrNull()?.let(onRev)
            }

            override fun onClosed(eventSource: EventSource) {
                if (cont.isActive) cont.resume(null)
            }

            override fun onFailure(eventSource: EventSource, t: Throwable?, response: Response?) {
                if (cont.isActive) cont.resume(response?.code)
            }
        })
        cont.invokeOnCancellation { source.cancel() }
    }

    private suspend fun post(url: String, token: String?, body: String): String {
        val request = Request.Builder().url(url).post(body.toRequestBody(jsonType))
        if (token != null) request.header("Authorization", "Bearer $token")
        return call(request.build())
    }

    private suspend fun call(request: Request): String = withContext(Dispatchers.IO) {
        client.newCall(request).execute().use { response ->
            val body = response.body.string()
            if (!response.isSuccessful) {
                val message = runCatching { wireJson.decodeFromString<ErrorResponse>(body).error }.getOrDefault("")
                throw ApiException(response.code, message.ifEmpty { "HTTP ${response.code}" })
            }
            body
        }
    }
}
