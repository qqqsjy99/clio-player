package btm.m.auraplayer.provider

import android.content.Context
import android.net.Uri
import btm.m.auraplayer.data.PROVIDER_KUGOU
import btm.m.auraplayer.data.PROVIDER_KUWO
import btm.m.auraplayer.data.PROVIDER_NETEASE
import btm.m.auraplayer.data.PROVIDER_QQ
import btm.m.auraplayer.provider.core.MusicProvider
import btm.m.auraplayer.provider.core.ProviderCapability
import btm.m.auraplayer.provider.core.ProviderQuality
import btm.m.auraplayer.provider.core.ProviderSearchRequest
import btm.m.auraplayer.provider.core.ProviderStream
import btm.m.auraplayer.provider.core.ProviderTrack
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.util.Locale
import java.util.concurrent.TimeUnit

/**
 * A user-supplied HTTP source. The JSON file describes one search endpoint and one stream endpoint;
 * no code from imported files is executed.
 */
data class CustomSourceConfig(
    val id: String,
    val name: String,
    val searchUrl: String,
    val streamUrl: String,
    val itemsPath: String = "",
    val idField: String = "id",
    val titleField: String = "title",
    val artistField: String = "artist",
    val albumField: String = "album",
    val durationField: String = "duration",
    val artworkField: String = "artwork",
    val streamField: String = "url",
    val durationUnit: String = "ms",
    val headers: Map<String, String> = emptyMap(),
) {
    fun toJson(): JSONObject = JSONObject()
        .put("id", id)
        .put("name", name)
        .put("searchUrl", searchUrl)
        .put("streamUrl", streamUrl)
        .put("itemsPath", itemsPath)
        .put("idField", idField)
        .put("titleField", titleField)
        .put("artistField", artistField)
        .put("albumField", albumField)
        .put("durationField", durationField)
        .put("artworkField", artworkField)
        .put("streamField", streamField)
        .put("durationUnit", durationUnit)
        .put("headers", JSONObject(headers as Map<*, *>))

    companion object {
        const val TEMPLATE = """{
  "id": "my_source",
  "name": "我的音源",
  "searchUrl": "https://example.com/api/search?q={query}&limit={limit}",
  "streamUrl": "https://example.com/api/stream?id={id}",
  "itemsPath": "data.songs",
  "idField": "id",
  "titleField": "title",
  "artistField": "artist",
  "albumField": "album",
  "durationField": "duration",
  "artworkField": "cover",
  "streamField": "url",
  "durationUnit": "ms",
  "headers": { "User-Agent": "Clio Player" }
}"""

        fun fromJson(json: JSONObject): CustomSourceConfig {
            val id = json.optString("id").trim().lowercase(Locale.ROOT)
            require(id.matches(Regex("[a-z0-9_.-]{1,32}"))) { "id 只能使用小写字母、数字、下划线、点或短横线" }
            require(id !in BUILT_IN_SOURCE_IDS) { "id 不能与内置平台重复" }
            val name = json.optString("name").trim()
            require(name.isNotBlank()) { "缺少 name" }
            val searchUrl = json.optString("searchUrl").trim()
            val streamUrl = json.optString("streamUrl").trim()
            require(searchUrl.startsWith("http://") || searchUrl.startsWith("https://")) { "searchUrl 必须是 HTTP(S) 地址" }
            require(streamUrl.startsWith("http://") || streamUrl.startsWith("https://")) { "streamUrl 必须是 HTTP(S) 地址" }
            require(searchUrl.contains("{query}") || searchUrl.contains("{keyword}")) { "searchUrl 必须包含 {query}" }
            val headers = buildMap {
                json.optJSONObject("headers")?.let { objectValue ->
                    objectValue.keys().forEach { key -> put(key, objectValue.optString(key)) }
                }
            }
            return CustomSourceConfig(
                id = id,
                name = name,
                searchUrl = searchUrl,
                streamUrl = streamUrl,
                itemsPath = json.optString("itemsPath"),
                idField = json.optString("idField", "id"),
                titleField = json.optString("titleField", "title"),
                artistField = json.optString("artistField", "artist"),
                albumField = json.optString("albumField", "album"),
                durationField = json.optString("durationField", "duration"),
                artworkField = json.optString("artworkField", "artwork"),
                streamField = json.optString("streamField", "url"),
                durationUnit = json.optString("durationUnit", "ms"),
                headers = headers,
            )
        }

        val BUILT_IN_SOURCE_IDS = setOf(PROVIDER_NETEASE, PROVIDER_QQ, PROVIDER_KUWO, PROVIDER_KUGOU)
    }
}

class CustomSourceStore(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("aura.sources", Context.MODE_PRIVATE)

    fun load(): List<CustomSourceConfig> {
        val raw = prefs.getString(KEY_CUSTOM, null) ?: return emptyList()
        return runCatching {
            val array = JSONArray(raw)
            buildList {
                for (index in 0 until array.length()) {
                    val item = array.optJSONObject(index) ?: continue
                    runCatching { CustomSourceConfig.fromJson(item) }.getOrNull()?.let(::add)
                }
            }
        }.getOrDefault(emptyList())
    }

    fun save(configs: List<CustomSourceConfig>) {
        val array = JSONArray()
        configs.distinctBy { it.id }.forEach { array.put(it.toJson()) }
        prefs.edit().putString(KEY_CUSTOM, array.toString()).apply()
    }

    fun enabled(): Set<String> =
        prefs.getStringSet(KEY_ENABLED, CustomSourceConfig.BUILT_IN_SOURCE_IDS)?.toSet()
            ?: CustomSourceConfig.BUILT_IN_SOURCE_IDS

    fun setEnabled(id: String, enabled: Boolean) {
        val next = enabled().toMutableSet().apply { if (enabled) add(id) else remove(id) }
        prefs.edit().putStringSet(KEY_ENABLED, next).apply()
    }

    /** Reads a JSON source file chosen through SAF. Imported files are data only, never executed. */
    fun import(uri: Uri, resolver: android.content.ContentResolver): CustomSourceConfig {
        val bytes = resolver.openInputStream(uri)?.use { input ->
            val buffer = ByteArray(256 * 1024 + 1)
            var total = 0
            while (total < buffer.size) {
                val read = input.read(buffer, total, buffer.size - total)
                if (read <= 0) break
                total += read
            }
            buffer.copyOf(total)
        } ?: error("无法读取所选文件")
        require(bytes.size <= 256 * 1024) { "音源文件不能超过 256 KB" }
        val text = bytes.toString(Charsets.UTF_8)
        val config = CustomSourceConfig.fromJson(JSONObject(text))
        save(load().filterNot { it.id == config.id } + config)
        return config
    }

    private companion object {
        const val KEY_CUSTOM = "custom"
        const val KEY_ENABLED = "enabled"
    }
}

/** Executes a [CustomSourceConfig] with plain HTTP GET requests. */
class JsonHttpProvider(
    private val config: CustomSourceConfig,
    private val client: OkHttpClient = defaultClient,
) : MusicProvider {
    override val id: String = config.id
    override val displayName: String = config.name
    override val capabilities: Set<ProviderCapability> =
        setOf(ProviderCapability.SEARCH, ProviderCapability.STREAM)

    override suspend fun search(request: ProviderSearchRequest): List<ProviderTrack> {
        if (request.query.isBlank()) return emptyList()
        val encoded = URLEncoder.encode(request.query, Charsets.UTF_8.name())
        val endpoint = config.searchUrl
            .replace("{query}", encoded)
            .replace("{keyword}", encoded)
            .replace("{limit}", request.limit.coerceIn(1, 50).toString())
        val root = JSONObject(get(endpoint))
        val items = asArray(navigate(root, config.itemsPath)) ?: findFirstArray(root) ?: return emptyList()
        return buildList {
            for (index in 0 until items.length()) {
                val item = items.optJSONObject(index) ?: continue
                val trackId = scalar(navigate(item, config.idField))?.trim().orEmpty()
                val title = scalar(navigate(item, config.titleField))?.trim().orEmpty()
                if (trackId.isBlank() || title.isBlank()) continue
                val artists = when (val value = navigate(item, config.artistField)) {
                    is JSONArray -> (0 until value.length()).mapNotNull { value.optString(it).takeIf(String::isNotBlank) }
                    else -> scalar(value)?.split('/', '&', '、', ',')
                        ?.map(String::trim)?.filter(String::isNotBlank).orEmpty()
                }
                add(
                    ProviderTrack(
                        providerId = id,
                        trackId = trackId,
                        title = title,
                        artists = artists,
                        album = scalar(navigate(item, config.albumField)).orEmpty(),
                        durationMs = durationMs(navigate(item, config.durationField)),
                        artworkUrl = scalar(navigate(item, config.artworkField)).orEmpty(),
                    ),
                )
            }
        }.distinctBy { it.trackId }
    }

    override suspend fun stream(track: ProviderTrack, quality: ProviderQuality): ProviderStream? {
        if (track.trackId.isBlank()) return null
        val encoded = URLEncoder.encode(track.trackId, Charsets.UTF_8.name())
        val endpoint = config.streamUrl
            .replace("{id}", encoded)
            .replace("{trackId}", encoded)
        val url = resolveStream(endpoint)
        if (url.isNullOrBlank() || !url.startsWith("http")) return null
        return ProviderStream(
            url = url,
            expiresAtEpochMs = System.currentTimeMillis() + 10 * 60_000L,
        )
    }

    private fun resolveStream(endpoint: String): String? {
        val request = Request.Builder().url(endpoint).get().apply {
            config.headers.forEach { (key, value) -> header(key, value) }
        }.build()
        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) error("HTTP ${response.code}")
            val contentType = response.body?.contentType()?.toString().orEmpty()
            val textual = contentType.contains("json", ignoreCase = true) ||
                contentType.startsWith("text/", ignoreCase = true)
            if (!textual) return response.request.url.toString()
            val body = response.body?.string().orEmpty().trim()
            if (body.startsWith("http://") || body.startsWith("https://")) return body
            return runCatching {
                val json = JSONObject(body)
                scalar(navigate(json, config.streamField))
                    ?: scalar(navigate(json, "data.url"))
                    ?: scalar(navigate(json, "url"))
            }.getOrNull()
        }
    }

    private fun get(endpoint: String): String {
        val request = Request.Builder().url(endpoint).get().apply {
            config.headers.forEach { (key, value) -> header(key, value) }
        }.build()
        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) error("HTTP ${response.code}")
            return response.body?.string().orEmpty()
        }
    }

    private fun durationMs(value: Any?): Long {
        val raw = when (value) {
            is Number -> value.toDouble()
            else -> scalar(value)?.toDoubleOrNull() ?: return 0L
        }
        return if (config.durationUnit.equals("s", ignoreCase = true) || config.durationUnit.equals("sec", ignoreCase = true)) {
            (raw * 1000).toLong().coerceAtLeast(0L)
        } else {
            raw.toLong().coerceAtLeast(0L)
        }
    }

    private fun navigate(value: Any?, path: String): Any? {
        if (path.isBlank()) return value
        var current = value
        for (segment in path.removePrefix("$.").split('.')) {
            if (segment.isBlank()) continue
            current = when (current) {
                is JSONObject -> current.opt(segment)
                is JSONArray -> segment.toIntOrNull()?.let(current::opt)
                else -> null
            } ?: return null
        }
        return current
    }

    private fun asArray(value: Any?): JSONArray? = when (value) {
        is JSONArray -> value
        is JSONObject -> value.keys().asSequence().mapNotNull { key -> value.opt(key) as? JSONArray }.firstOrNull()
        else -> null
    }

    private fun findFirstArray(value: Any?, depth: Int = 0): JSONArray? {
        if (depth > 4) return null
        return when (value) {
            is JSONArray -> value
            is JSONObject -> value.keys().asSequence().firstNotNullOfOrNull { key ->
                findFirstArray(value.opt(key), depth + 1)
            }
            else -> null
        }
    }

    private fun scalar(value: Any?): String? = when (value) {
        null, JSONObject.NULL -> null
        is String -> value
        is Number, is Boolean -> value.toString()
        else -> null
    }

    private companion object {
        val defaultClient: OkHttpClient by lazy {
            OkHttpClient.Builder()
                .connectTimeout(12, TimeUnit.SECONDS)
                .readTimeout(20, TimeUnit.SECONDS)
                .build()
        }
    }
}
