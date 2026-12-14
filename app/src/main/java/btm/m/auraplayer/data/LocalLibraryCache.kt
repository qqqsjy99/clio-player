package btm.m.auraplayer.data

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * 持久化最近一次成功的本地曲库扫描快照，以便冷启动直接展示曲库。
 * 将整库曲目数据（local-library-cache.json）与轻量扫描完成标记（local-library-meta.json）分离：
 * - 有效曲目集合未变化时跳过整库 JSON 序列化与大文件写盘，仅更新轻量扫描标记；
 * - 通过单调递增 generation 防止取消或落后的后台扫描覆盖更新后的手动导入/下载快照；
 * - 向下兼容旧版单文件 JSONArray 与 v2 JSONObject 缓存格式。
 */
class LocalLibraryCache internal constructor(dir: File) {
    constructor(context: Context) : this(context.applicationContext.filesDir)

    private val file = File(dir, "local-library-cache.json")
    private val metaFile = File(dir, "local-library-meta.json")
    private val ioLock = Any()

    private var hasPersistedBaseline = false
    private var persistedSongs: List<Song> = emptyList()
    private var lastCommittedGeneration: Long = Long.MIN_VALUE

    /** 统计整库曲目 JSON 写盘次数（供单元测试与性能对比）。 */
    @Volatile
    internal var songsFileWriteCount: Int = 0
        private set

    /** 统计轻量扫描完成标记写盘次数（供单元测试与性能对比）。 */
    @Volatile
    internal var metaFileWriteCount: Int = 0
        private set

    internal enum class SaveOutcome {
        FULL_WRITE,
        META_ONLY,
        SKIPPED_STALE,
    }

    data class Snapshot(
        val songs: List<Song>,
        val folderUris: Set<String> = emptySet(),
        val scannedAt: Long = 0L,
    )

    private data class ScanMeta(
        val folderUris: Set<String>,
        val scannedAt: Long,
    )

    fun loadSnapshot(): Snapshot = synchronized(ioLock) {
        val parsed = runCatching {
            val meta = readMetaLocked()
            if (!file.isFile) {
                return@runCatching if (meta != null) {
                    Snapshot(emptyList(), meta.folderUris, meta.scannedAt)
                } else {
                    Snapshot(emptyList())
                }
            }
            val raw = file.readText(Charsets.UTF_8)
            val trimmed = raw.trimStart()
            if (!trimmed.startsWith("{")) {
                val songs = decodeSongs(JSONArray(raw))
                return@runCatching Snapshot(
                    songs = songs,
                    folderUris = meta?.folderUris ?: emptySet(),
                    scannedAt = meta?.scannedAt ?: 0L,
                )
            }
            val root = JSONObject(raw)
            val songs = decodeSongs(root.optJSONArray("songs") ?: JSONArray())
            val embeddedFolders = decodeFolders(root.optJSONArray("folders"))
            val embeddedScannedAt = root.optLong("scannedAt")
            val useMeta = meta != null && meta.scannedAt >= embeddedScannedAt
            Snapshot(
                songs = songs,
                folderUris = if (useMeta) meta!!.folderUris else embeddedFolders,
                scannedAt = if (useMeta) meta!!.scannedAt else embeddedScannedAt,
            )
        }
        val loaded = parsed.getOrDefault(Snapshot(emptyList()))
        // 仅在成功解析已有缓存时才建立基线；损坏文件不得被误判为「空曲库」而跳过重写。
        if (parsed.isSuccess && file.isFile) {
            hasPersistedBaseline = true
            persistedSongs = loaded.songs
        }
        loaded
    }

    fun load(): List<Song> = loadSnapshot().songs

    fun save(
        songs: List<Song>,
        folderUris: Collection<String> = emptyList(),
        scannedAt: Long = System.currentTimeMillis(),
    ) {
        saveInternal(
            generation = Long.MIN_VALUE,
            songs = songs,
            folderUris = folderUris,
            scannedAt = scannedAt,
        )
    }

    /**
     * 按单调递增代次写盘：若已有更高代次的快照已提交（例如并发手动导入或下载完成），
     * 则丢弃过期写入，绝不覆盖新快照。
     */
    internal fun saveIfLatest(
        generation: Long,
        songs: List<Song>,
        folderUris: Collection<String> = emptyList(),
        scannedAt: Long = System.currentTimeMillis(),
    ): SaveOutcome = saveInternal(
        generation = generation,
        songs = songs,
        folderUris = folderUris,
        scannedAt = scannedAt,
    )

    private fun saveInternal(
        generation: Long,
        songs: List<Song>,
        folderUris: Collection<String>,
        scannedAt: Long,
    ): SaveOutcome = synchronized(ioLock) {
        if (generation != Long.MIN_VALUE && generation < lastCommittedGeneration) {
            return@synchronized SaveOutcome.SKIPPED_STALE
        }
        val normalizedSongs = songs.asSequence().filterNot { it.cloud }.distinctBy { it.key }.toList()
        val distinctFolders = folderUris.distinct()
        val songsUnchanged = hasPersistedBaseline && file.isFile && persistedSongs == normalizedSongs
        if (songsUnchanged) {
            writeMetaLocked(distinctFolders, scannedAt)
            if (generation != Long.MIN_VALUE && generation > lastCommittedGeneration) {
                lastCommittedGeneration = generation
            }
            return@synchronized SaveOutcome.META_ONLY
        }
        val wrote = runCatching {
            val array = JSONArray()
            normalizedSongs.forEach { array.put(it.toJson()) }
            val root = JSONObject()
                .put("version", 2)
                .put("scannedAt", scannedAt)
                .put("folders", JSONArray(distinctFolders))
                .put("songs", array)
            writeAtomically(file, root.toString())
        }.isSuccess
        if (wrote) {
            songsFileWriteCount++
            writeMetaLocked(distinctFolders, scannedAt)
            hasPersistedBaseline = true
            persistedSongs = normalizedSongs
            if (generation != Long.MIN_VALUE && generation > lastCommittedGeneration) {
                lastCommittedGeneration = generation
            }
        }
        SaveOutcome.FULL_WRITE
    }

    private fun readMetaLocked(): ScanMeta? = runCatching {
        if (!metaFile.isFile) return null
        val root = JSONObject(metaFile.readText(Charsets.UTF_8))
        ScanMeta(
            folderUris = decodeFolders(root.optJSONArray("folders")),
            scannedAt = root.optLong("scannedAt"),
        )
    }.getOrNull()

    private fun writeMetaLocked(folders: List<String>, scannedAt: Long) {
        runCatching {
            val meta = JSONObject()
                .put("version", 1)
                .put("scannedAt", scannedAt)
                .put("folders", JSONArray(folders))
            writeAtomically(metaFile, meta.toString())
            metaFileWriteCount++
        }
    }

    private fun writeAtomically(target: File, content: String) {
        val temp = File(target.parentFile, "${target.name}.tmp")
        temp.writeText(content, Charsets.UTF_8)
        if (!temp.renameTo(target)) {
            target.writeText(content, Charsets.UTF_8)
            temp.delete()
        }
    }

    private fun decodeFolders(foldersJson: JSONArray?): Set<String> {
        if (foldersJson == null) return emptySet()
        return buildSet {
            for (index in 0 until foldersJson.length()) {
                foldersJson.optString(index).takeIf(String::isNotBlank)?.let(::add)
            }
        }
    }

    private fun decodeSongs(array: JSONArray): List<Song> =
        buildList {
            for (index in 0 until array.length()) {
                val item = array.optJSONObject(index) ?: continue
                item.toSong()?.let(::add)
            }
        }.distinctBy { it.key }

    private fun Song.toJson(): JSONObject = JSONObject()
        .put("id", id)
        .put("title", title)
        .put("artist", artist)
        .put("album", album)
        .put("albumId", albumId)
        .put("artistId", artistId)
        .put("duration", duration)
        .put("uri", uri)
        .put("artwork", artwork)
        .put("relativePath", relativePath)
        .put("added", added)
        .put("track", track)
        .put("volume", volume)
        .put("year", year)
        .put("modified", modified)
        .put("composer", composer)
        .put("albumArtist", albumArtist)
        .put("artists", encodeSongArtists(artists))
        .put("playCount", playCount)
        .put("fileName", fileName)
        .put("size", size)

    private fun JSONObject.toSong(): Song? {
        val uri = optString("uri").takeIf(String::isNotBlank) ?: return null
        return Song(
            id = optLong("id"),
            title = optString("title"),
            artist = optString("artist"),
            album = optString("album"),
            albumId = optLong("albumId"),
            artistId = optLong("artistId"),
            duration = optLong("duration"),
            uri = uri,
            artwork = optString("artwork"),
            relativePath = optString("relativePath"),
            added = optLong("added"),
            track = optInt("track"),
            volume = optString("volume", "external_primary"),
            year = optInt("year"),
            modified = optLong("modified"),
            composer = optString("composer"),
            albumArtist = optString("albumArtist"),
            artists = decodeSongArtists(optString("artists")),
            playCount = optInt("playCount"),
            fileName = optString("fileName"),
            size = optLong("size"),
        )
    }
}
