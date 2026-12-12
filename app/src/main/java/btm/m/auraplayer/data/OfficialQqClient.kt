package btm.m.auraplayer.data

import okhttp3.MediaType.Companion.toMediaType
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException

/** Official QQ Music endpoints used when no self-hosted QQMusicApi service is configured. */
internal class OfficialQqClient(
    private val cookie: () -> String,
    private val uin: () -> String,
    private val client: OkHttpClient,
    private val uOrigin: String = "https://u.y.qq.com",
    private val cOrigin: String = "https://c.y.qq.com",
) {
    private val jsonMedia = "application/json; charset=utf-8".toMediaType()
    private val ua = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/130.0.0.0 Safari/537.36"
    private val trackInfoCache = java.util.concurrent.ConcurrentHashMap<String, QqTrackFileInfo>()

    internal data class QqTrackFileInfo(
        val mediaMid: String,
        val intervalSec: Long,
        val fileJson: JSONObject,
        val qualities: List<btm.m.auraplayer.playback.CloudQuality>,
    )

    internal fun rememberTrackInfo(songmid: String, trackOrFile: JSONObject, intervalSec: Long = 0L) {
        if (songmid.isBlank()) return
        val file = trackOrFile.optJSONObject("file") ?: trackOrFile
        val durationSec = trackOrFile.optLong("interval", intervalSec).coerceAtLeast(0L)
        val mediaMid = file.optString("media_mid").ifBlank { songmid }
        val qualities = QqMusicApi.parseTrackQualities(trackOrFile, durationSec)
        if (qualities.isNotEmpty() || file.has("media_mid")) {
            trackInfoCache[songmid] = QqTrackFileInfo(mediaMid, durationSec, file, qualities)
        }
    }

    internal fun cachedQualities(songmid: String): List<btm.m.auraplayer.playback.CloudQuality> =
        trackInfoCache[songmid]?.qualities.orEmpty()

    internal fun qualityDetails(songmid: String): List<btm.m.auraplayer.playback.CloudQuality> {
        val fetched = runCatching { fetchTrackInfo(songmid) }
        fetched.getOrNull()?.let { info ->
            if (info.qualities.isNotEmpty()) return info.qualities
        }
        val cached = trackInfoCache[songmid]?.qualities.orEmpty()
        if (cached.isNotEmpty()) return cached
        fetched.exceptionOrNull()?.let { throw it }
        return emptyList()
    }

    private fun fetchTrackInfo(songmid: String): QqTrackFileInfo? {
        val primary = runCatching {
            musicu(mapOf("songinfo" to JSONObject().apply {
                put("module", "music.pf_song_detail_svr")
                put("method", "get_song_detail_yqq")
                put("param", JSONObject().apply {
                    put("song_mid", songmid)
                    put("song_type", 0)
                })
            })).optJSONObject("songinfo")?.optJSONObject("data")?.optJSONObject("track_info")
        }
        val primaryTrack = primary.getOrNull()
        if (primaryTrack != null) {
            rememberTrackInfo(songmid, primaryTrack)
            trackInfoCache[songmid]?.takeIf { it.qualities.isNotEmpty() }?.let { return it }
        }
        val fallback = runCatching {
            val url = "$cOrigin/v8/fcg-bin/fcg_play_single_song.fcg?songmid=$songmid&tpl=yqq_song_detail&format=json"
            getJson(url).optJSONArray("data")?.optJSONObject(0)
        }
        val fallbackTrack = fallback.getOrNull()
        if (fallbackTrack != null) {
            rememberTrackInfo(songmid, fallbackTrack)
            trackInfoCache[songmid]?.let { return it }
        }
        if (primary.isFailure && fallback.isFailure) {
            throw (primary.exceptionOrNull() ?: fallback.exceptionOrNull()!!)
        }
        return trackInfoCache[songmid]
    }

    private fun cookies(): Map<String, String> = QqSession(cookie()).cookies

    private fun effectiveUin(session: QqSession = QqSession(cookie())): String {
        return session.uin()
            .ifEmpty { QqSession.normalizeUin(uin()) }.ifEmpty { "0" }
    }

    private fun gtk(): Long = QqSession(cookie()).gtk()

    private fun guid(map: Map<String, String> = cookies()): String =
        map["pgv_pvid"]?.takeIf { it.isNotBlank() } ?: "1234567890"

    private fun getJson(url: String): JSONObject {
        val session = QqSession(cookie())
        val authenticatedUrl = url.toHttpUrl().newBuilder()
            .setQueryParameter("uin", effectiveUin(session))
            .setQueryParameter("g_tk", session.gtk().toString())
            .setQueryParameter("g_tk_new_20200303", session.gtk(modern = true).toString())
            .build()
        val request = Request.Builder().url(authenticatedUrl).get()
            .header("Referer", "https://y.qq.com/")
            .header("User-Agent", ua)
            .header("Accept", "application/json")
            .apply { cookie().takeIf { it.isNotBlank() }?.let { header("Cookie", it) } }
            .build()
        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw CloudApiException(response.code, "HTTP ${response.code}")
            val body = response.body?.string().orEmpty().trim()
            val cleaned = if (body.startsWith("callback(") && body.endsWith(")")) body.substring(9, body.length - 1) else body
            return try { JSONObject(cleaned.ifEmpty { "{}" }) } catch (_: Exception) { throw IOException("INVALID_RESPONSE") }
        }
    }

    private fun musicu(blocks: Map<String, JSONObject>, authenticated: Boolean = true): JSONObject {
        val requestCookie = if (authenticated) cookie() else ""
        val session = QqSession(requestCookie)
        val payload = JSONObject().put("comm", JSONObject().apply {
            put("ct", 24)
            put("cv", 0)
            put("format", "json")
            put("uin", if (authenticated) effectiveUin(session) else "0")
            put("g_tk", session.gtk())
            put("g_tk_new_20200303", session.gtk(modern = true))
        })
        blocks.forEach { (k, v) -> payload.put(k, v) }
        val request = Request.Builder().url("$uOrigin/cgi-bin/musicu.fcg").post(payload.toString().toRequestBody(jsonMedia))
            .header("Referer", "https://y.qq.com/")
            .header("Origin", "https://y.qq.com")
            .header("User-Agent", ua)
            .apply { if (requestCookie.isNotBlank()) header("Cookie", requestCookie) }
            .build()
        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw CloudApiException(response.code, "HTTP ${response.code}")
            val json = try { JSONObject(response.body?.string().orEmpty()) } catch (_: Exception) { throw IOException("INVALID_RESPONSE") }
            val code = json.optInt("code", 0)
            if (code != 0) throw CloudApiException(code, "QQ API $code")
            return json
        }
    }

    private fun profileHomepage(self: Boolean = false): JSONObject {
        val effUin = effectiveUin()
        val userId = if (self) "0" else effUin
        val url = "$cOrigin/rsc/fcgi-bin/fcg_get_profile_homepage.fcg?cid=205360838&ct=24&cv=4747474&format=json&inCharset=utf8&outCharset=utf-8&notice=0&platform=yqq.json&needNewCode=0&userid=$userId&reqfrom=1&reqtype=0&hostUin=0&loginUin=$effUin"
        val json = getJson(url)
        val code = json.optInt("code", 0)
        if (code == 1000 || code == 200003) throw CloudApiException(301, "SESSION_EXPIRED")
        if (code != 0) throw CloudApiException(code, "QQ API $code")
        return json
    }

    fun account(): CloudAccount {
        val session = QqSession(cookie())
        val effUin = effectiveUin(session)
        if (!session.hasCredentials) throw CloudApiException(301, "LOGIN_REQUIRED")
        // userid=0 asks for the authenticated user rather than a possibly public profile.
        val creator = profileHomepage(self = true).optJSONObject("data")?.optJSONObject("creator")
            ?: throw IOException("INVALID_RESPONSE")
        val id = creator.optLong("uin", effUin.toLongOrNull() ?: 0L).takeIf { it > 0L } ?: (effUin.toLongOrNull() ?: 0L)
        val nick = creator.optString("nick").ifBlank { "QQ $effUin" }
        val avatar = creator.optString("headpic")
            .ifBlank { creator.optString("logo") }
            .ifBlank { if (id > 0L) "https://q.qlogo.cn/g?b=qq&nk=$id&s=640" else "" }
            .https()
        return CloudAccount(id, nick, avatar)
    }

    fun playlists(): CloudPage<CloudPlaylist> {
        val effUin = effectiveUin()
        if (effUin == "0") return CloudPage(emptyList(), 0, false, 0)
        val gTk = gtk()
        val result = mutableListOf<CloudPlaylist>()
        // Each section is best-effort so one flaky endpoint cannot hide the others, but a
        // response where *every* section failed must not masquerade as an empty account:
        // callers use that distinction to keep the last successfully loaded playlist list.
        var succeededSections = 0
        // 1. "我喜欢" playlist from profile homepage (often has tid == 0 in created_diss).
        runCatching {
            val myMusic = profileHomepage().optJSONObject("data")?.optJSONArray("mymusic") ?: JSONArray()
            succeededSections++
            for (i in 0 until myMusic.length()) {
                val item = myMusic.getJSONObject(i)
                val id = item.optLong("id")
                if (id > 0L) result += CloudPlaylist(
                    id = id,
                    name = item.optString("title").ifBlank { "我喜欢的音乐" },
                    count = item.optInt("num0"),
                    artwork = item.optString("picurl").https(),
                    specialType = 5,
                    provider = PROVIDER_QQ,
                )
            }
        }
        // 2. Created playlists.
        runCatching {
            val url = "$cOrigin/rsc/fcgi-bin/fcg_user_created_diss?hostuin=$effUin&sin=0&size=200&r=${System.currentTimeMillis()}&g_tk=$gTk&format=json&inCharset=utf8&outCharset=utf-8&notice=0&platform=yqq.json&needNewCode=0"
            val json = getJson(url)
            if (json.optInt("code", 0) == 0) {
                succeededSections++
                val list = json.optJSONObject("data")?.optJSONArray("disslist") ?: JSONArray()
                for (i in 0 until list.length()) {
                    val o = list.getJSONObject(i)
                    val id = o.optLong("tid", o.optLong("dissid"))
                    if (id > 0L) result += CloudPlaylist(
                        id = id,
                        name = o.optString("diss_name", o.optString("dissname")),
                        count = o.optInt("song_cnt", o.optInt("songnum")),
                        artwork = o.optString("diss_cover", o.optString("imgurl")).https(),
                        specialType = if (o.optInt("dirid") == 201) 5 else 0,
                        provider = PROVIDER_QQ,
                    )
                }
            }
        }
        // 3. Collected / subscribed playlists.
        runCatching {
            val url = "$cOrigin/fav/fcgi-bin/fcg_get_profile_order_asset.fcg?ct=24&cv=4747474&cid=205360956&userid=$effUin&reqtype=3&sin=0&ein=50&format=json&g_tk=$gTk"
            val json = getJson(url)
            if (json.optInt("code", 0) == 0) {
                succeededSections++
                val list = json.optJSONObject("data")?.optJSONArray("cdlist") ?: JSONArray()
                for (i in 0 until list.length()) {
                    val o = list.getJSONObject(i)
                    val id = o.optLong("dissid", o.optLong("tid"))
                    if (id > 0L) result += CloudPlaylist(
                        id = id,
                        name = o.optString("dissname", o.optString("diss_name")),
                        count = o.optInt("songnum", o.optInt("song_cnt")),
                        artwork = o.optString("logo", o.optString("diss_cover")).https(),
                        provider = PROVIDER_QQ,
                    )
                }
            }
        }
        if (succeededSections == 0) throw CloudApiException(502, "QQ_PLAYLISTS_UNAVAILABLE")
        val items = result.distinctBy { it.id }
        return CloudPage(items, items.size, false, items.size)
    }

    fun publicBanners(): List<CloudHomeItem> {
        val focus = musicu(mapOf("focus" to JSONObject().apply {
            put("module", "music.musicHall.MusicHallPlatform")
            put("method", "GetFocus")
            put("param", JSONObject())
        }), authenticated = false).optJSONObject("focus") ?: throw IOException("INVALID_RESPONSE")
        val code = focus.optInt("code")
        if (code != 0) throw CloudApiException(code, "QQ API $code")
        val niches = focus.optJSONObject("data")?.optJSONObject("shelf")?.optJSONArray("v_niche")
            ?: return emptyList()
        return buildList {
            for (nicheIndex in 0 until niches.length()) {
                val cards = niches.optJSONObject(nicheIndex)?.optJSONArray("v_card") ?: continue
                for (cardIndex in 0 until cards.length()) {
                    val card = cards.optJSONObject(cardIndex) ?: continue
                    val cover = card.optString("cover").https().toHttpUrlOrNull()
                        ?.takeIf { it.isHttps } ?: continue
                    val target = card.optString("id")
                    val albumId = target.toLongOrNull()?.takeIf { it > 0L } ?: 0L
                    val albumMid = card.optString("subid").takeIf { it.matches(qqAlbumMidPattern) }.orEmpty()
                    val url = if (card.optInt("jumptype") == 3001) {
                        target.toHttpUrlOrNull()?.takeIf {
                            it.isHttps && it.username.isEmpty() && it.password.isEmpty() &&
                                (it.host == "qq.com" || it.host.endsWith(".qq.com"))
                        }
                    } else null
                    val action = when {
                        card.optInt("jumptype") == 10002 && albumId > 0L -> "qq_album"
                        url != null -> "url"
                        else -> continue
                    }
                    val metadata = card.optJSONObject("miscellany")
                    add(CloudHomeItem(
                        id = metadata?.optLong("focusid")?.takeIf { it > 0L } ?: (size + 1L),
                        title = card.optString("title").ifBlank { "QQ Music" },
                        subtitle = url?.toString().orEmpty(),
                        artwork = cover.toString(),
                        kind = "banner",
                        section = metadata?.optString("tag").orEmpty(),
                        actionType = action,
                        actionId = albumId,
                        actionKey = albumMid,
                    ))
                }
            }
        }.distinctBy { it.artwork }.take(12)
    }

    fun recommendedPlaylists(): List<CloudPlaylist> {
        val url = "$cOrigin/splcloud/fcgi-bin/fcg_get_diss_by_tag.fcg?picmid=1&rnd=${System.currentTimeMillis()}&g_tk=5381&loginUin=0&hostUin=0&format=json&inCharset=utf8&outCharset=utf-8&notice=0&platform=yqq.json&needNewCode=0&categoryId=10000000&sortId=5&sin=0&ein=29"
        val json = getJson(url)
        if (json.optInt("code", 0) != 0) return emptyList()
        val list = json.optJSONObject("data")?.optJSONArray("list") ?: JSONArray()
        return List(list.length()) { i ->
            val o = list.getJSONObject(i)
            CloudPlaylist(
                id = o.optLong("dissid", o.optLong("tid")),
                name = o.optString("dissname", o.optString("diss_name")),
                count = o.optInt("songnum", o.optInt("song_cnt")),
                artwork = o.optString("imgurl", o.optString("diss_cover")).https(),
                provider = PROVIDER_QQ,
            )
        }.filter { it.id > 0 }
    }

    fun hotPlaylists(): List<CloudPlaylist> {
        val resp = musicu(mapOf("req_0" to JSONObject().apply {
            put("module", "playlist.HotRecommendServer")
            put("method", "get_hot_recommend")
            put("param", JSONObject().apply {
                put("cmd", 2)
                put("sin", 0)
                put("num", 12)
            })
        }))
        val data = resp.optJSONObject("req_0")?.optJSONObject("data")
            ?: resp.optJSONObject("recomPlaylist")?.optJSONObject("data")
            ?: return emptyList()
        val list = data.optJSONArray("v_hot") ?: JSONArray()
        return (0 until list.length()).mapNotNull { i ->
            val o = list.optJSONObject(i) ?: return@mapNotNull null
            val id = o.optLong("content_id", o.optLong("dissid", o.optLong("tid")))
            if (id <= 0L) return@mapNotNull null
            CloudPlaylist(
                id = id,
                name = o.optString("title").ifBlank { o.optString("dissname") },
                count = o.optInt("song_count", o.optInt("songnum", 0)),
                artwork = o.optString("cover", o.optString("imgurl")).https(),
                provider = PROVIDER_QQ,
            )
        }.distinctBy { it.id }
    }

    fun newSongs(parseSongs: (JSONArray) -> List<Song>): List<Song> {
        val resp = musicu(mapOf("req_0" to JSONObject().apply {
            put("module", "newsong.NewSongServer")
            put("method", "get_new_song_info")
            put("param", JSONObject().apply {
                put("type", 5)
                put("num", 30)
            })
        }))
        val data = resp.optJSONObject("req_0")?.optJSONObject("data") ?: return emptyList()
        val array = data.optJSONArray("songlist") ?: data.optJSONArray("songList") ?: JSONArray()
        return parseSongs(array).distinctBy { it.key }
    }

    fun newAlbums(parseAlbums: (JSONArray) -> List<CatalogAlbum>): List<CatalogAlbum> {
        val resp = musicu(mapOf("req_0" to JSONObject().apply {
            put("module", "newalbum.NewAlbumServer")
            put("method", "get_new_album_info")
            put("param", JSONObject().apply {
                put("area", 1)
                put("sin", 0)
                put("num", 12)
            })
        }))
        val data = resp.optJSONObject("req_0")?.optJSONObject("data") ?: return emptyList()
        val array = data.optJSONArray("albums") ?: data.optJSONArray("albumlist") ?: JSONArray()
        return parseAlbums(array).distinctBy { it.id }
    }

    fun charts(): List<QqChart> {
        val resp = musicu(mapOf("req_0" to JSONObject().apply {
            put("module", "musicToplist.ToplistInfoServer")
            put("method", "GetAll")
            put("param", JSONObject())
        }))
        val data = resp.optJSONObject("req_0")?.optJSONObject("data")
            ?: resp.optJSONObject("topList")?.optJSONObject("data")
            ?: return emptyList()
        val groups = data.optJSONArray("group") ?: return emptyList()
        val charts = mutableListOf<QqChart>()
        for (g in 0 until groups.length()) {
            val toplist = groups.optJSONObject(g)?.optJSONArray("toplist") ?: continue
            for (i in 0 until toplist.length()) {
                val o = toplist.optJSONObject(i) ?: continue
                val id = o.optInt("topId", o.optInt("topIdNew", 0))
                val title = o.optString("title").ifBlank { o.optString("musichallTitle") }
                if (id <= 0 || title.isBlank()) continue
                val artwork = o.optString("frontPicUrl")
                    .ifBlank { o.optString("mbFrontPicUrl") }
                    .ifBlank { o.optString("mbHeadPicUrl") }
                    .ifBlank { o.optString("headPicUrl") }
                    .https()
                charts += QqChart(
                    id = id,
                    title = title,
                    subtitle = o.optString("updateTips").ifBlank { o.optString("titleDetail") },
                    artwork = artwork,
                )
            }
        }
        return charts.distinctBy { it.id }.take(10)
    }

    fun chartSongs(
        topId: Int,
        offset: Int,
        pageSize: Int,
        parseSongs: (JSONArray) -> List<Song>,
    ): CloudPage<Song> {
        val resp = musicu(mapOf("req_0" to JSONObject().apply {
            put("module", "musicToplist.ToplistInfoServer")
            put("method", "GetDetail")
            put("param", JSONObject().apply {
                put("topId", topId)
                put("offset", offset)
                put("num", pageSize)
                put("period", "")
            })
        }))
        val data = resp.optJSONObject("req_0")?.optJSONObject("data") ?: return CloudPage(emptyList(), offset, false, 0)
        val array = data.optJSONArray("songInfoList")
            ?: data.optJSONObject("data")?.optJSONArray("song")
            ?: data.optJSONArray("songlist")
            ?: JSONArray()
        val songs = parseSongs(array).distinctBy { it.key }
        val nested = data.optJSONObject("data")
        val total = data.optInt("totalNum", nested?.optInt("totalNum", 0) ?: 0)
        val nextOffset = offset + songs.size
        return CloudPage(
            items = songs,
            nextOffset = nextOffset,
            hasMore = songs.isNotEmpty() && (total <= 0 || nextOffset < total),
            total = total.takeIf { it > 0 },
        )
    }

    fun playlistSongs(id: Long, parseSongs: (JSONArray) -> List<Song>): CloudPage<Song> {
        val effUin = effectiveUin().toLongOrNull() ?: 0L
        val musicuResp = runCatching {
            musicu(mapOf("req_0" to JSONObject().apply {
                put("module", "music.srfDissInfo.aiDissInfo")
                put("method", "uniform_get_Dissinfo")
                put("param", JSONObject().apply {
                    put("disstid", id)
                    put("login_uin", effUin)
                    put("tag", 1)
                    put("userinfo", 1)
                    put("song_begin", 0)
                    put("song_num", 100)
                })
            })).optJSONObject("req_0")?.optJSONObject("data")?.optJSONArray("songlist")
        }.getOrNull()
        val array = musicuResp?.takeIf { it.length() > 0 } ?: run {
            val url = "$cOrigin/qzone/fcg-bin/fcg_ucc_getcdinfo_byids_cp.fcg?type=1&json=1&utf8=1&onlysong=0&new_format=1&disstid=$id&g_tk=${gtk()}&format=json&inCharset=utf8&outCharset=utf-8&platform=yqq.json&needNewCode=0"
            val json = getJson(url)
            json.optJSONArray("cdlist")?.optJSONObject(0)?.optJSONArray("songlist") ?: JSONArray()
        }
        val songs = parseSongs(array).distinctBy { it.key }
        return CloudPage(songs, songs.size, false, songs.size)
    }

    fun search(query: String, offset: Int, pageSize: Int, parseSongs: (JSONArray) -> List<Song>): CloudPage<Song> {
        val page = offset + 1
        val resp = musicu(mapOf("req_1" to JSONObject().apply {
            put("module", "music.search.SearchCgiService")
            put("method", "DoSearchForQQMusicDesktop")
            put("param", JSONObject().apply {
                put("grp", 1)
                put("num_per_page", pageSize)
                put("page_num", page)
                put("query", query)
                put("search_type", 0)
            })
        }))
        val data = resp.optJSONObject("req_1")?.optJSONObject("data") ?: JSONObject()
        val songObj = data.optJSONObject("body")?.optJSONObject("song") ?: JSONObject()
        val songs = parseSongs(songObj.optJSONArray("list") ?: JSONArray())
        val total = data.optJSONObject("meta")?.optInt("sum") ?: data.optInt("totalnum", 0)
        return CloudPage(songs, page, songs.isNotEmpty() && (total == 0 || page * pageSize < total), total.takeIf { it > 0 })
    }

    fun resolveBlocking(songmid: String, level: String = "standard"): String {
        val map = cookies()
        val effUin = effectiveUin()
        var info = trackInfoCache[songmid]
        if (info == null && level != "standard") {
            info = runCatching { fetchTrackInfo(songmid) }.getOrNull()
        }
        val mediaMid = info?.mediaMid?.takeIf { it.isNotBlank() } ?: songmid
        val file = info?.fileJson
        fun hasSize(vararg keys: String): Boolean {
            if (file == null) return true
            val present = keys.any { file.has(it) }
            return !present || keys.any { file.optLong(it, 0L) > 0L }
        }
        fun hasNewSize(index: Int): Boolean {
            if (file == null || !file.has("size_new")) return true
            val arr = file.optJSONArray("size_new") ?: return true
            return arr.optLong(index, 0L) > 0L
        }
        val candidates = buildList<String?> {
            when (level) {
                "jymaster" -> {
                    if (hasNewSize(0)) add("AI00$mediaMid.flac")
                    if (hasSize("size_hires")) add("RS01$mediaMid.flac")
                    if (hasSize("size_flac")) add("F000$mediaMid.flac")
                    if (hasSize("size_320mp3", "size_320")) add("M800$mediaMid.mp3")
                    if (hasSize("size_192ogg")) add("O600$mediaMid.ogg")
                    if (hasSize("size_128mp3", "size_128")) add("M500$mediaMid.mp3")
                    add(null)
                }
                "vivid" -> {
                    if (hasNewSize(2)) add("Q001$mediaMid.flac")
                    if (hasNewSize(1)) add("Q000$mediaMid.flac")
                    if (hasSize("size_hires")) add("RS01$mediaMid.flac")
                    if (hasSize("size_flac")) add("F000$mediaMid.flac")
                    if (hasSize("size_320mp3", "size_320")) add("M800$mediaMid.mp3")
                    if (hasSize("size_128mp3", "size_128")) add("M500$mediaMid.mp3")
                    add(null)
                }
                "jyeffect" -> {
                    if (hasNewSize(1)) add("Q000$mediaMid.flac")
                    if (hasSize("size_hires")) add("RS01$mediaMid.flac")
                    if (hasSize("size_flac")) add("F000$mediaMid.flac")
                    if (hasSize("size_320mp3", "size_320")) add("M800$mediaMid.mp3")
                    if (hasSize("size_128mp3", "size_128")) add("M500$mediaMid.mp3")
                    add(null)
                }
                "hires", "sky", "dolby" -> {
                    if (hasSize("size_hires")) add("RS01$mediaMid.flac")
                    if (hasSize("size_flac")) add("F000$mediaMid.flac")
                    if (hasSize("size_320mp3", "size_320")) add("M800$mediaMid.mp3")
                    if (hasSize("size_192ogg")) add("O600$mediaMid.ogg")
                    if (hasSize("size_128mp3", "size_128")) add("M500$mediaMid.mp3")
                    add(null)
                }
                "lossless" -> {
                    if (hasSize("size_flac")) add("F000$mediaMid.flac")
                    if (hasSize("size_320mp3", "size_320")) add("M800$mediaMid.mp3")
                    if (hasSize("size_192ogg")) add("O600$mediaMid.ogg")
                    if (hasSize("size_128mp3", "size_128")) add("M500$mediaMid.mp3")
                    add(null)
                }
                "exhigh" -> {
                    if (hasSize("size_320mp3", "size_320")) add("M800$mediaMid.mp3")
                    if (hasSize("size_192ogg")) add("O600$mediaMid.ogg")
                    if (hasSize("size_128mp3", "size_128")) add("M500$mediaMid.mp3")
                    add(null)
                }
                "higher" -> {
                    if (hasSize("size_192ogg")) add("O600$mediaMid.ogg")
                    if (hasSize("size_192aac")) add("C600$mediaMid.m4a")
                    if (hasSize("size_128mp3", "size_128")) add("M500$mediaMid.mp3")
                    add(null)
                }
                else -> {
                    if (info != null) {
                        if (hasSize("size_128mp3", "size_128")) add("M500$mediaMid.mp3")
                        if (hasSize("size_96aac", "size_48aac")) add("C400$mediaMid.m4a")
                    }
                    add(null)
                }
            }
        }.distinct()

        for (filename in candidates) {
            val resp = runCatching {
                musicu(mapOf("req_0" to JSONObject().apply {
                    put("module", "vkey.GetVkeyServer")
                    put("method", "CgiGetVkey")
                    put("param", JSONObject().apply {
                        put("guid", guid(map))
                        put("songmid", JSONArray().put(songmid))
                        put("songtype", JSONArray().put(0))
                        if (filename != null) put("filename", JSONArray().put(filename))
                        put("uin", effUin)
                        put("loginflag", 1)
                        put("platform", "20")
                    })
                }))
            }.getOrNull() ?: continue
            val data = resp.optJSONObject("req_0")?.optJSONObject("data") ?: continue
            val purl = data.optJSONArray("midurlinfo")?.optJSONObject(0)?.optString("purl").orEmpty()
            if (purl.isBlank()) continue
            val sip = data.optJSONArray("sip")?.optString(0)?.takeIf { it.isNotBlank() } ?: "https://isure.stream.qqmusic.qq.com/"
            val resolved = sip.https().trimEnd('/') + "/" + purl.trimStart('/')
            btm.m.auraplayer.playback.PlaybackStreams.qqRecords[songmid] =
                QqMusicApi.streamInfoFromUrl(resolved, level, info?.qualities.orEmpty())
            return resolved
        }
        throw IOException("UNAVAILABLE_SONG")
    }

    fun albumTracks(albumMidOrId: String, parseSongs: (JSONArray) -> List<Song>): List<Song> {
        val resp = musicu(mapOf("req_0" to JSONObject().apply {
            put("module", "music.musichallAlbum.AlbumSongList")
            put("method", "GetAlbumSongList")
            put("param", JSONObject().apply {
                albumMidOrId.toLongOrNull()?.let { put("albumId", it) } ?: put("albumMid", albumMidOrId)
                put("begin", 0)
                put("num", 100)
                put("order", 2)
            })
        }))
        val data = resp.optJSONObject("req_0")?.optJSONObject("data") ?: JSONObject()
        val array = data.optJSONArray("songList")
            ?: data.optJSONArray("songlist")
            ?: data.optJSONArray("list")
            ?: JSONArray()
        return parseSongs(array)
    }

    fun artistAlbums(
        singerMidOrId: String,
        offset: Int,
        pageSize: Int,
        parseAlbums: (JSONArray) -> List<CatalogAlbum>,
    ): CloudPage<CatalogAlbum> {
        val resp = musicu(mapOf("req_0" to JSONObject().apply {
            put("module", "music.musichallAlbum.AlbumListServer")
            put("method", "GetAlbumList")
            put("param", JSONObject().apply {
                singerMidOrId.toLongOrNull()?.let { put("singerId", it) } ?: put("singerMid", singerMidOrId)
                put("begin", offset)
                put("num", pageSize)
                put("order", 0)
            })
        }))
        val data = resp.optJSONObject("req_0")?.optJSONObject("data") ?: JSONObject()
        val array = data.optJSONArray("albumList") ?: data.optJSONArray("list") ?: JSONArray()
        val albums = parseAlbums(array)
        val total = data.optInt("total", 0)
        val hasMore = albums.isNotEmpty() && (if (total > 0) offset + albums.size < total else albums.size >= pageSize)
        return CloudPage(albums, offset + albums.size, hasMore, total.takeIf { it > 0 })
    }
    fun subscribeAlbum(albumMidOrId: String, subscribe: Boolean) {
        val method = if (subscribe) "AddFavAlbum" else "DelFavAlbum"
        val param = JSONObject().apply {
            albumMidOrId.toLongOrNull()?.let { put("v_albumId", JSONArray().put(it)) }
                ?: put("v_albumMid", JSONArray().put(albumMidOrId))
        }
        musicu(mapOf("fav" to JSONObject().apply {
            put("module", "music.musicasset.AlbumFavWriteServer")
            put("method", method)
            put("param", param)
        }))
    }

    private val qqAlbumMidPattern = Regex("[A-Za-z0-9]{1,32}")

    private fun String.https() = if (startsWith("http://")) "https://" + removePrefix("http://") else this
}
