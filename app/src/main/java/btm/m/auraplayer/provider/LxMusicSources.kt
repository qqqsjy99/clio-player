package btm.m.auraplayer.provider

import android.content.Context
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.webkit.JavascriptInterface
import android.webkit.WebView
import android.webkit.WebViewClient
import btm.m.auraplayer.data.PROVIDER_KUGOU
import btm.m.auraplayer.data.PROVIDER_KUWO
import btm.m.auraplayer.data.PROVIDER_NETEASE
import btm.m.auraplayer.data.PROVIDER_QQ
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

data class LxSourceScript(
    val id: String,
    val name: String,
    val version: String,
    val fileName: String,
    val sourceIds: List<String>,
    val enabled: Boolean = true,
    val importedAt: Long = 0L,
) {
    fun toJson(): JSONObject = JSONObject()
        .put("id", id)
        .put("name", name)
        .put("version", version)
        .put("fileName", fileName)
        .put("sourceIds", JSONArray(sourceIds))
        .put("enabled", enabled)
        .put("importedAt", importedAt)

    companion object {
        fun fromJson(json: JSONObject): LxSourceScript {
            val sourceArray = json.optJSONArray("sourceIds") ?: JSONArray()
            return LxSourceScript(
                id = json.optString("id"),
                name = json.optString("name", "LX 音源"),
                version = json.optString("version"),
                fileName = json.optString("fileName"),
                sourceIds = buildList {
                    for (index in 0 until sourceArray.length()) {
                        val id = sourceArray.optString(index).takeIf(String::isNotBlank) ?: continue
                        add(id)
                    }
                },
                enabled = json.optBoolean("enabled", true),
                importedAt = json.optLong("importedAt"),
            )
        }
    }
}

class LxSourceStore(context: Context) {
    private val appContext = context.applicationContext
    private val prefs = appContext.getSharedPreferences("aura.lx.sources", Context.MODE_PRIVATE)
    private val directory: File get() = File(appContext.filesDir, "lx-sources").apply { mkdirs() }

    fun load(): List<LxSourceScript> {
        val raw = prefs.getString(KEY_SCRIPTS, null) ?: return emptyList()
        return runCatching {
            val array = JSONArray(raw)
            buildList {
                for (index in 0 until array.length()) {
                    val item = array.optJSONObject(index) ?: continue
                    runCatching { LxSourceScript.fromJson(item) }.getOrNull()
                        ?.takeIf { it.id.isNotBlank() && scriptFile(it.fileName).isFile }
                        ?.let(::add)
                }
            }
        }.getOrDefault(emptyList())
    }

    fun save(scripts: List<LxSourceScript>) {
        val array = JSONArray()
        scripts.distinctBy { it.id }.forEach { array.put(it.toJson()) }
        prefs.edit().putString(KEY_SCRIPTS, array.toString()).apply()
    }

    fun setEnabled(id: String, enabled: Boolean) {
        save(load().map { if (it.id == id) it.copy(enabled = enabled) else it })
    }

    fun readScript(fileName: String): String? =
        runCatching { scriptFile(fileName).takeIf(File::isFile)?.readText(Charsets.UTF_8) }.getOrNull()

    fun scriptFile(fileName: String): File =
        File(directory, fileName.substringAfterLast('/').substringAfterLast('\\'))

    fun saveScript(content: String, fileName: String): File {
        val target = scriptFile(fileName)
        target.writeText(content, Charsets.UTF_8)
        return target
    }

    fun delete(script: LxSourceScript) {
        runCatching { scriptFile(script.fileName).delete() }
        save(load().filterNot { it.id == script.id })
    }

    fun idFor(content: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(content.toByteArray(Charsets.UTF_8))
        return digest.take(12).joinToString("") { "%02x".format(it) }
    }

    private companion object {
        const val KEY_SCRIPTS = "scripts"
    }
}

/**
 * Minimal LX Music host. LX scripts are designed to be loaded by LX Music and receive a
 * `globalThis.lx` object. We execute them in a hidden WebView (modern JS + async/await) and
 * implement only the documented host surface they use: request/on/send/env/version.
 */
class LxScriptRuntime(
    context: Context,
    private val script: LxSourceScript,
    private val scriptText: String,
) {
    private val appContext = context.applicationContext
    private val mainHandler = Handler(Looper.getMainLooper())
    private val initResult = CompletableDeferred<LxInitInfo>()
    private val pendingRequests = ConcurrentHashMap<String, CompletableDeferred<String>>()
    private val initMutex = Mutex()
    private val httpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(25, TimeUnit.SECONDS)
        .followRedirects(true)
        .build()
    private var webView: WebView? = null
    private var initialized = false
    private var sequence = 0

    data class LxInitInfo(
        val status: Boolean,
        val sources: Map<String, Set<String>>,
        val message: String = "",
    )

    suspend fun initialize(): LxInitInfo {
        initMutex.withLock {
            if (initialized) return runCatching { initResult.await() }.getOrElse {
                LxInitInfo(false, emptyMap(), it.message.orEmpty())
            }
            initialized = true
            ProviderDiagnostics.log(appContext, "LX", "初始化 ${script.name} (${script.version})")
            withContext(Dispatchers.Main) { createWebView() }
        }
        return try {
            withTimeout(20_000L) { initResult.await() }.also { info ->
                ProviderDiagnostics.log(
                    appContext,
                    "LX",
                    "初始化${if (info.status) "成功" else "失败"} ${script.name}: " +
                        info.sources.keys.joinToString(",") + if (info.message.isBlank()) "" else " ${info.message}",
                )
            }
        } catch (e: Exception) {
            ProviderDiagnostics.log(appContext, "LX", "初始化超时/异常 ${script.name}: ${e.message.orEmpty()}")
            throw e
        }
    }

    suspend fun resolveMusicUrl(source: String, musicInfo: JSONObject, quality: String): String? {
        val info = initialize()
        if (!info.status) error(info.message.ifBlank { "LX 音源初始化失败" })
        val supported = info.sources[source].orEmpty()
        val chosenQuality = chooseQuality(supported, quality)
        val requestId = "lx-${System.currentTimeMillis()}-${++sequence}"
        val deferred = CompletableDeferred<String>()
        pendingRequests[requestId] = deferred
        val infoJson = JSONObject()
            .put("musicInfo", musicInfo)
            .put("type", chosenQuality)
        withContext(Dispatchers.Main) {
            webView?.evaluateJavascript(
                "window.__lxDispatch(${JSONObject.quote(requestId)}, ${JSONObject.quote(source)}, 'musicUrl', ${JSONObject.quote(infoJson.toString())});",
                null,
            ) ?: run {
                pendingRequests.remove(requestId)
                error("LX 运行时不可用")
            }
        }
        return try {
            withTimeout(18_000L) { deferred.await() }.takeIf(String::isNotBlank)?.let(::secureMusicUrl)
        } catch (e: Exception) {
            ProviderDiagnostics.log(
                appContext,
                "LX",
                "解析失败 ${script.name} $source:${musicInfo.optString("id")} q=$quality: ${e.message.orEmpty()}",
            )
            throw e
        } finally {
            pendingRequests.remove(requestId)
        }
    }

    fun close() {
        mainHandler.post {
            webView?.let { view ->
                view.stopLoading()
                view.webViewClient = WebViewClient()
                view.loadUrl("about:blank")
                view.destroy()
            }
            webView = null
        }
    }

    private fun createWebView() {
        if (webView != null) return
        val view = WebView(appContext)
        view.settings.javaScriptEnabled = true
        view.settings.domStorageEnabled = false
        view.settings.allowFileAccess = false
        view.settings.allowContentAccess = false
        view.settings.blockNetworkLoads = false
        view.addJavascriptInterface(Bridge(), "__lxBridgeNative")
        view.webViewClient = object : WebViewClient() {
            override fun onPageFinished(view: WebView?, url: String?) {
                super.onPageFinished(view, url)
                view?.evaluateJavascript(HOST_JS) { result ->
                    ProviderDiagnostics.log(appContext, "LX", "Host JS: ${result.take(80)}")
                }
                view?.evaluateJavascript(scriptText) { result ->
                    ProviderDiagnostics.log(appContext, "LX", "脚本执行: ${result.take(120)}")
                }
            }
        }
        webView = view
        view.loadDataWithBaseURL(
            "https://lx.local/",
            "<!doctype html><html><head><meta charset=\"utf-8\"></head><body></body></html>",
            "text/html",
            "utf-8",
            null,
        )
    }

    inner class Bridge {
        @JavascriptInterface
        fun post(event: String, data: String) {
            if (event != "inited") return
            runCatching {
                val json = JSONObject(data.ifBlank { "{}" })
                val sourcesJson = json.optJSONObject("sources")
                val sources = buildMap {
                    sourcesJson?.keys()?.forEach { key ->
                        val item = sourcesJson.optJSONObject(key) ?: return@forEach
                        val qualities = item.optJSONArray("qualitys") ?: JSONArray()
                        put(
                            key,
                            buildSet {
                                for (index in 0 until qualities.length()) {
                                    qualities.optString(index).takeIf(String::isNotBlank)?.let(::add)
                                }
                            },
                        )
                    }
                }
                val status = json.optBoolean("status", true)
                if (status) initResult.complete(LxInitInfo(true, sources))
                else initResult.complete(LxInitInfo(false, sources, json.optString("message")))
            }.onFailure { initResult.complete(LxInitInfo(false, emptyMap(), it.message.orEmpty())) }
        }

        @JavascriptInterface
        fun result(requestId: String, ok: Boolean, value: String, error: String) {
            val target = pendingRequests.remove(requestId) ?: return
            if (ok) target.complete(value)
            else target.completeExceptionally(IllegalStateException(error.ifBlank { "LX 音源解析失败" }))
        }

        @JavascriptInterface
        fun httpRequest(requestId: String, url: String, optionsJson: String) {
            val options = runCatching { JSONObject(optionsJson.ifBlank { "{}" }) }.getOrElse { JSONObject() }
            val method = options.optString("method", "GET").uppercase()
            val headers = options.optJSONObject("headers")
            val body = options.optString("body").takeIf { it.isNotEmpty() }
            val request = runCatching {
                Request.Builder().url(url).apply {
                    headers?.keys()?.forEach { key -> header(key, headers.optString(key)) }
                    val requestBody = body?.toRequestBody("application/json".toMediaType())
                    when (method) {
                        "POST" -> post(requestBody ?: ByteArray(0).toRequestBody())
                        "PUT" -> put(requestBody ?: ByteArray(0).toRequestBody())
                        "DELETE" -> delete()
                        else -> get()
                    }
                }.build()
            }.getOrElse { error ->
                deliverHttpResult(requestId, null, error)
                return
            }
            httpClient.newCall(request).enqueue(object : okhttp3.Callback {
                override fun onFailure(call: okhttp3.Call, e: java.io.IOException) {
                    deliverHttpResult(requestId, null, e)
                }

                override fun onResponse(call: okhttp3.Call, response: okhttp3.Response) {
                    response.use {
                        val text = it.body?.string().orEmpty()
                        deliverHttpResult(
                            requestId,
                            JSONObject()
                                .put("statusCode", it.code)
                                .put("status", it.code)
                                .put("body", text),
                            null,
                        )
                    }
                }
            })
        }

        @JavascriptInterface
        fun log(level: String, message: String) {
            android.util.Log.d("LxMusicSource", "[$level] $message")
        }
    }

    private fun deliverHttpResult(requestId: String, response: JSONObject?, error: Throwable?) {
        val script = if (response != null) {
            "__lxHttpCallback(${JSONObject.quote(requestId)}, true, ${JSONObject.quote(response.toString())}, '')"
        } else {
            "__lxHttpCallback(${JSONObject.quote(requestId)}, false, '', ${JSONObject.quote(error?.message.orEmpty())})"
        }
        mainHandler.post { webView?.evaluateJavascript(script, null) }
    }

    private fun chooseQuality(available: Set<String>, requested: String): String {
        if (available.isEmpty()) return "128k"
        val preferred = when (requested.lowercase()) {
            "standard", "normal" -> listOf("128k")
            "high", "exhigh" -> listOf("320k")
            "lossless" -> listOf("flac", "flac24bit")
            "hires" -> listOf("hires", "flac24bit", "flac")
            "atmos" -> listOf("atmos", "atmos_plus", "flac")
            "master" -> listOf("master", "hires", "flac")
            else -> listOf(requested)
        }
        return preferred.firstOrNull { it in available } ?: available.last()
    }

    private companion object {
        val HOST_JS = """
            (function () {
              window.__lxReq = {};
              var seq = 0;
              var handlers = {};
              window.onerror = function (message, source, line, column) {
                try { __lxBridgeNative.log('error', String(message) + ' @' + line + ':' + column); } catch (e) {}
              };
              ['log', 'info', 'warn', 'error'].forEach(function (level) {
                console[level] = function () {
                  try {
                    __lxBridgeNative.log(level, Array.prototype.map.call(arguments, function (v) {
                      return typeof v === 'string' ? v : JSON.stringify(v);
                    }).join(' '));
                  } catch (e) {}
                };
              });
              var EVENT_NAMES = { request: 'request', inited: 'inited', updateAlert: 'updateAlert' };
              window.lx = {
                EVENT_NAMES: EVENT_NAMES,
                env: 'android',
                version: '1.0',
                on: function (name, fn) { handlers[name] = fn; },
                send: function (name, data) {
                  try { __lxBridgeNative.post(String(name), JSON.stringify(data === undefined ? null : data)); }
                  catch (e) { __lxBridgeNative.log('error', 'send failed: ' + e); }
                },
                request: function (url, options, callback) {
                  var id = 'r' + (++seq);
                  window.__lxReq[id] = callback;
                  try { __lxBridgeNative.httpRequest(id, String(url), JSON.stringify(options || {})); }
                  catch (e) { delete window.__lxReq[id]; callback(e, null); }
                }
              };
              window.__lxHttpCallback = function (id, ok, responseText, errorText) {
                var callback = window.__lxReq[id];
                delete window.__lxReq[id];
                if (!callback) return;
                if (!ok) { callback(new Error(errorText || 'request failed'), null); return; }
                try { callback(null, JSON.parse(responseText)); }
                catch (e) { callback(e, null); }
              };
              window.__lxDispatch = function (requestId, source, action, infoText) {
                var handler = handlers[EVENT_NAMES.request];
                if (!handler) {
                  __lxBridgeNative.result(requestId, false, '', 'LX request handler not registered');
                  return;
                }
                try {
                  Promise.resolve(handler({ action: action, source: source, info: JSON.parse(infoText) })).then(
                    function (value) { __lxBridgeNative.result(requestId, true, value == null ? '' : String(value), ''); },
                    function (error) { __lxBridgeNative.result(requestId, false, '', String(error && error.message ? error.message : error)); }
                  );
                } catch (e) {
                  __lxBridgeNative.result(requestId, false, '', String(e));
                }
              };
            })();
        """.trimIndent()
    }
}

class LxSourceManager(context: Context) {
    private val appContext = context.applicationContext
    private val store = LxSourceStore(appContext)
    private val runtimes = ConcurrentHashMap<String, LxScriptRuntime>()
    private val mutex = Mutex()

    fun scripts(): List<LxSourceScript> = store.load()

    fun supports(providerId: String): Boolean {
        val lxSource = lxSourceId(providerId) ?: return false
        return store.load().any { it.enabled && lxSource in it.sourceIds }
    }

    suspend fun import(uri: Uri, resolver: android.content.ContentResolver): LxSourceScript {
        val bytes = resolver.openInputStream(uri)?.use { input ->
            val buffer = ByteArray(512 * 1024 + 1)
            var total = 0
            while (total < buffer.size) {
                val read = input.read(buffer, total, buffer.size - total)
                if (read <= 0) break
                total += read
            }
            buffer.copyOf(total)
        } ?: error("无法读取所选文件")
        require(bytes.size <= 512 * 1024) { "LX 音源文件不能超过 512 KB" }
        val content = bytes.toString(Charsets.UTF_8)
        require(content.contains("globalThis.lx") || content.contains("EVENT_NAMES") || content.contains("module.exports")) {
            "不是可识别的 LX Music 音源脚本"
        }
        val id = store.idFor(content)
        val displayName = Regex("""@name\s+(.+)""").find(content)?.groupValues?.getOrNull(1)?.trim()
            ?.substringBefore('[')?.trim()
            .orEmpty().ifBlank { uri.lastPathSegment?.substringAfterLast('/').orEmpty().ifBlank { "LX 音源" } }
        val version = Regex("""@version\s+(.+)""").find(content)?.groupValues?.getOrNull(1)?.trim().orEmpty()
        val fileName = "lx-$id.js"
        store.saveScript(content, fileName)
        val provisional = LxSourceScript(
            id = id,
            name = displayName,
            version = version,
            fileName = fileName,
            sourceIds = emptyList(),
            importedAt = System.currentTimeMillis(),
        )
        val runtime = LxScriptRuntime(appContext, provisional, content)
        val init = try {
            withTimeout(25_000L) { runtime.initialize() }
        } catch (e: Exception) {
            runtime.close()
            store.delete(provisional)
            throw e
        }
        if (!init.status) {
            runtime.close()
            store.delete(provisional)
            error(init.message.ifBlank { "LX 音源初始化失败" })
        }
        runtimes[id]?.close()
        runtimes[id] = runtime
        val saved = provisional.copy(sourceIds = init.sources.keys.sorted())
        store.save(store.load().filterNot { it.id == saved.id } + saved)
        return saved
    }

    fun delete(script: LxSourceScript) {
        runtimes.remove(script.id)?.close()
        store.delete(script)
    }

    fun setEnabled(script: LxSourceScript, enabled: Boolean) {
        if (!enabled) runtimes.remove(script.id)?.close()
        store.setEnabled(script.id, enabled)
    }

    suspend fun resolve(
        providerId: String,
        trackId: String,
        quality: String,
        title: String = "",
        artists: List<String> = emptyList(),
        album: String = "",
        durationMs: Long = 0L,
    ): String? {
        if (trackId.isBlank()) return null
        val lxSource = lxSourceId(providerId) ?: return null
        val candidateScripts = store.load().filter { it.enabled && lxSource in it.sourceIds }
        if (candidateScripts.isEmpty()) {
            android.util.Log.w("AuraProvider", "LX resolve skipped: no enabled script for $lxSource")
            return null
        }
        val musicInfo = JSONObject()
            .put("id", trackId)
            .put("songmid", trackId)
            .put("hash", trackId)
            .put("rid", trackId)
            .put("copyrightId", trackId)
            .put("name", title)
            .put("singer", artists.filter(String::isNotBlank).joinToString(" / "))
            .put("albumName", album)
            .put("interval", if (durationMs > 0L) (durationMs / 1000L).toString() else "")
            .put("duration", durationMs)
        for (script in candidateScripts) {
            var runtime = runtimes[script.id]
            if (runtime == null) {
                val text = store.readScript(script.fileName) ?: continue
                runtime = LxScriptRuntime(appContext, script, text)
                runtimes[script.id] = runtime
            }
            val result = runCatching {
                mutex.withLock { runtime.resolveMusicUrl(lxSource, musicInfo, quality) }
            }
            result.exceptionOrNull()?.let { error ->
                ProviderDiagnostics.log(
                    appContext,
                    "LX",
                    "脚本 ${script.name} 失败 $lxSource:$trackId ($title): ${error.message.orEmpty()}",
                )
                android.util.Log.w(
                    "AuraProvider",
                    "LX ${script.name} failed for $lxSource:$trackId ($title) - ${error.message.orEmpty()}",
                )
            }
            val url = result.getOrNull()
            if (!url.isNullOrBlank()) {
                ProviderDiagnostics.log(appContext, "LX", "脚本 ${script.name} 成功 $lxSource:$trackId ($title) q=$quality")
                android.util.Log.d("AuraProvider", "LX ${script.name} resolved $lxSource:$trackId as $quality")
                return url
            }
        }
        return null
    }

    private fun lxSourceId(providerId: String): String? = when (providerId) {
        PROVIDER_NETEASE -> "wy"
        PROVIDER_QQ -> "tx"
        PROVIDER_KUWO -> "kw"
        PROVIDER_KUGOU -> "kg"
        else -> null
    }

    fun close() {
        runtimes.values.forEach(LxScriptRuntime::close)
        runtimes.clear()
    }
}
