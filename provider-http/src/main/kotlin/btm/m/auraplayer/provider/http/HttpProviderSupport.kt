package btm.m.auraplayer.provider.http

import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resumeWithException

internal object ProviderHttp {
    val client: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(12, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .build()
    }
}

internal suspend fun OkHttpClient.getText(
    baseUrl: String,
    query: Map<String, String>,
    headers: Map<String, String> = emptyMap(),
): String {
    val url = baseUrl.toHttpUrl().newBuilder().apply {
        query.forEach { (key, value) -> addQueryParameter(key, value) }
    }.build()
    val request = Request.Builder().url(url).get().apply {
        headers.forEach { (key, value) -> header(key, value) }
    }.build()
    return suspendCancellableCoroutine { continuation ->
        val call = newCall(request)
        continuation.invokeOnCancellation { call.cancel() }
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, error: IOException) {
                continuation.resumeWithException(error)
            }

            override fun onResponse(call: Call, response: Response) {
                continuation.resumeWith(runCatching {
                    response.use {
                        if (!it.isSuccessful) throw IOException("HTTP ${it.code} from ${url.host}")
                        it.body?.string().orEmpty()
                    }
                })
            }
        })
    }
}

internal suspend fun OkHttpClient.getJson(
    baseUrl: String,
    query: Map<String, String>,
    headers: Map<String, String> = emptyMap(),
): JSONObject {
    val body = getText(baseUrl, query, headers)
    return try {
        JSONObject(body)
    } catch (e: Exception) {
        throw IOException("Invalid JSON from ${baseUrl.toHttpUrl().host}", e)
    }
}

internal fun htmlDecode(raw: String): String = raw
    .replace("&nbsp;", " ")
    .replace("&amp;", "&")
    .replace("&quot;", "\"")
    .replace("&#39;", "'")
    .replace("<em>", "")
    .replace("</em>", "")
    .trim()

internal fun String.https(): String =
    if (startsWith("http://")) "https://" + removePrefix("http://") else this
