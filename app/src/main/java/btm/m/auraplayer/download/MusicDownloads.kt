package btm.m.auraplayer.download

import android.app.DownloadManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Environment
import android.provider.DocumentsContract
import android.provider.MediaStore
import android.util.Log
import android.webkit.MimeTypeMap
import androidx.core.app.NotificationCompat
import androidx.work.*
import btm.m.auraplayer.AuraApplication
import btm.m.auraplayer.R
import btm.m.auraplayer.data.CloudHttpClient
import btm.m.auraplayer.data.Song
import btm.m.auraplayer.data.decodeSongArtists
import btm.m.auraplayer.data.encodeSongArtists
import btm.m.auraplayer.data.netease
import btm.m.auraplayer.lyrics.LyricsExport
import btm.m.auraplayer.lyrics.LyricsRepository
import btm.m.auraplayer.playback.DownloadSource
import btm.m.auraplayer.playback.PlaybackPreferences
import btm.m.auraplayer.playback.StreamQuality
import btm.m.auraplayer.ui.tr
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.Request
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong

object MusicDownloads {
    enum class LocalDeleteAccess {
        DIRECT,
        REQUEST_FOLDER_WRITE,
        REQUEST_MEDIASTORE_DELETE,
    }

    private val nextId = AtomicLong(System.currentTimeMillis() * 1_000L)
    private fun prefs(context: Context) = context.getSharedPreferences("aura.downloads", Context.MODE_PRIVATE)
    internal fun completedPreferences(context: Context) = context.getSharedPreferences("aura.downloaded", Context.MODE_PRIVATE)

    fun isDownloaded(context: Context, song: Song, quality: StreamQuality): Boolean {
        val prefs = completedPreferences(context)
        if (prefs.contains("${song.key}:${quality.level}")) return true
        return prefs.getString("${song.id}:${quality.level}", null)?.let(::JSONObject)
            ?.let { it.optString("provider") == song.provider } ?: false
    }

    fun downloadedSongs(context: Context): List<Song> = completedPreferences(context).all.values.mapNotNull { value ->
        runCatching {
            val info = JSONObject(value as String)
            info.song(cloud = false)
        }.getOrNull()
    }.distinctBy { it.key }

    fun deleteAccess(context: Context, songUri: String): LocalDeleteAccess {
        val uri = runCatching { Uri.parse(songUri) }.getOrNull()
            ?: return LocalDeleteAccess.DIRECT
        if (uri.scheme != ContentResolver.SCHEME_CONTENT) return LocalDeleteAccess.DIRECT
        val segments = uri.pathSegments
        if (uri.authority == MediaStore.AUTHORITY && segments.size == 4 &&
            segments[1] == "audio" && segments[2] == "media" && segments[3].toLongOrNull() != null
        ) {
            return LocalDeleteAccess.REQUEST_MEDIASTORE_DELETE
        }
        val tree = runCatching {
            if (!DocumentsContract.isTreeUri(uri)) return LocalDeleteAccess.DIRECT
            DocumentsContract.buildTreeDocumentUri(
                uri.authority ?: return LocalDeleteAccess.DIRECT,
                DocumentsContract.getTreeDocumentId(uri),
            )
        }.getOrNull() ?: return LocalDeleteAccess.DIRECT
        val writable = context.contentResolver.persistedUriPermissions.any { grant ->
            grant.isReadPermission && grant.isWritePermission && runCatching {
                grant.uri.authority == tree.authority &&
                    DocumentsContract.getTreeDocumentId(grant.uri) == DocumentsContract.getTreeDocumentId(tree)
            }.getOrDefault(false)
        }
        return if (writable) LocalDeleteAccess.DIRECT else LocalDeleteAccess.REQUEST_FOLDER_WRITE
    }

    @Synchronized
    internal fun markDownloaded(context: Context, source: Song, quality: String, result: JSONObject) {
        check(completedPreferences(context).edit().putString("${source.key}:$quality", result.toString()).commit())
    }

    internal fun deleteLocalAudio(context: Context, songUri: String): Boolean {
        if (songUri.isBlank()) return false
        val completed = completedPreferences(context)
        fun matchingKeys() = completed.all.filterValues { value ->
            value is String && runCatching { JSONObject(value).optString("uri") == songUri }.getOrDefault(false)
        }.keys

        val resolver = context.contentResolver
        val uri = Uri.parse(songUri)
        val segments = uri.pathSegments
        val deleted = try {
            when {
                uri.scheme != "content" -> false
                DocumentsContract.isDocumentUri(context, uri) ->
                    resolver.getType(uri) != DocumentsContract.Document.MIME_TYPE_DIR &&
                        DocumentsContract.deleteDocument(resolver, uri)
                uri.authority == MediaStore.AUTHORITY && segments.size == 4 &&
                    segments[1] == "audio" && segments[2] == "media" && segments[3].toLongOrNull() != null ->
                    resolver.delete(uri, null, null) > 0
                else -> false
            }
        } catch (missing: java.io.FileNotFoundException) {
            true
        } catch (error: Exception) {
            Log.w("AuraDownload", "Delete call did not complete for $uri", error)
            false
        }
        if (!deleted) {
            val alreadyGone = waitUntilGone(context, uri, segments)
            if (!alreadyGone) return false
        }

        runCatching { deleteSiblingLyrics(context, uri) }
            .onFailure { Log.w("AuraDownload", "Could not delete the lyrics sidecar", it) }
        synchronized(this) {
            val editor = completed.edit()
            matchingKeys().forEach { editor.remove(it) }
            if (!editor.commit()) Log.w("AuraDownload", "Could not persist deletion of completed download record")
        }
        return true
    }

    /**
     * After a user-confirmed MediaStore delete request the provider removes the row itself.
     * A second delete then throws, and some providers remove the row slightly later than the
     * activity result, so poll briefly and also accept a row whose file is already missing.
     */
    private fun waitUntilGone(context: Context, uri: Uri, segments: List<String>): Boolean {
        val resolver = context.contentResolver
        repeat(8) { attempt ->
            val gone = runCatching {
                if (uri.scheme != ContentResolver.SCHEME_CONTENT) {
                    false
                } else if (uri.authority == MediaStore.AUTHORITY && segments.size == 4 &&
                    segments[1] == "audio" && segments[2] == "media"
                ) {
                    resolver.query(
                        uri,
                        arrayOf(MediaStore.Audio.Media._ID, MediaStore.Audio.Media.DATA),
                        null,
                        null,
                        null,
                    )?.use { cursor ->
                        if (!cursor.moveToFirst()) {
                            true
                        } else {
                            val data = cursor.getString(cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.DATA))
                            !data.isNullOrBlank() && !java.io.File(data).exists()
                        }
                    } == true
                } else {
                    DocumentsContract.isDocumentUri(context, uri) && (resolver.query(
                        uri,
                        arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID),
                        null,
                        null,
                        null,
                    )?.use { !it.moveToFirst() } == true)
                }
            }.getOrDefault(false)
            if (gone) return true
            if (attempt < 7) Thread.sleep(100)
        }
        return false
    }

    private fun deleteSiblingLyrics(context: Context, audioUri: Uri) {
        if (audioUri.scheme != ContentResolver.SCHEME_CONTENT ||
            !DocumentsContract.isDocumentUri(context, audioUri)
        ) return
        val segments = audioUri.pathSegments
        if (segments.size < 4 || segments[0] != "tree" || segments[2] != "document") return
        val documentId = DocumentsContract.getDocumentId(audioUri)
        val fileName = documentId.substringAfterLast('/').substringAfterLast(':')
        if (fileName.isBlank()) return
        val stem = fileName.substringBeforeLast('.', fileName)
        if (stem == fileName) return
        val parent = documentId.dropLast(fileName.length)
        val treeUri = DocumentsContract.buildTreeDocumentUri(audioUri.authority ?: return, segments[1])
        val lyricsUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, "$parent$stem.lrc")
        val resolver = context.contentResolver
        val exists = runCatching {
            resolver.query(lyricsUri, arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID), null, null, null)
                ?.use { it.moveToFirst() }
        }.getOrNull() == true
        if (exists) DocumentsContract.deleteDocument(resolver, lyricsUri)
    }

    fun enqueue(context: Context, song: Song, quality: StreamQuality): Long {
        val tree = DownloadFolder.selected(context) ?: error("DOWNLOAD_FOLDER_MISSING")
        check(DownloadFolder.writable(context, tree)) { "DOWNLOAD_FOLDER_PERMISSION" }
        val id = -nextId.incrementAndGet()
        save(context, id, song.toRecord().put("quality", quality.level).put("tree", tree.toString()))
        schedule(context, id)
        return id
    }

    fun schedule(context: Context, id: Long) {
        if (!prefs(context).contains("$id")) return
        val request = OneTimeWorkRequestBuilder<MusicDownloadWorker>()
            .setInputData(workDataOf("downloadId" to id))
            .setBackoffCriteria(BackoffPolicy.LINEAR, 10, TimeUnit.SECONDS)
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .build()
        WorkManager.getInstance(context).enqueueUniqueWork("music-download-$id", ExistingWorkPolicy.KEEP, request)
    }

    fun resume(context: Context) = prefs(context).all.keys.mapNotNull(String::toLongOrNull).forEach { schedule(context, it) }
    internal fun record(context: Context, id: Long): JSONObject? = prefs(context).getString("$id", null)?.let(::JSONObject)
    internal fun pendingAudioUris(context: Context): Set<String> = prefs(context).all.values.mapNotNull { value ->
        runCatching { JSONObject(value as String) }.getOrNull()?.takeUnless { it.has("completed") }
            ?.optString("pendingAudio")?.takeIf(String::isNotBlank)
    }.toSet()
    internal fun save(context: Context, id: Long, value: JSONObject) { check(prefs(context).edit().putString("$id", value.toString()).commit()) }
    internal fun remove(context: Context, id: Long) { prefs(context).edit().remove("$id").commit() }
}

private fun Song.toRecord(): JSONObject = JSONObject()
    .put("id", id).put("title", title).put("artist", artist).put("album", album)
    .put("albumId", albumId).put("artistId", artistId).put("duration", duration)
    .put("artwork", artwork).put("track", track).put("year", year)
    .put("artists", encodeSongArtists(artists)).put("provider", provider)
    .put("composer", composer).put("albumArtist", albumArtist).put("uri", uri)
    .put("relativePath", relativePath).put("fileName", fileName).put("size", size).put("added", added)

private fun JSONObject.song(cloud: Boolean): Song = Song(
    getLong("id"), optString("title"), optString("artist"), optString("album"),
    optLong("albumId"), optLong("artistId"), optLong("duration"), optString("uri"), optString("artwork"),
    cloud = cloud, relativePath = optString("relativePath"), track = optInt("track"), year = optInt("year"),
    composer = optString("composer"), albumArtist = optString("albumArtist"), artists = decodeSongArtists(optString("artists")),
    provider = optString("provider"), fileName = optString("fileName"), size = optLong("size"), added = optLong("added"),
)

class DownloadCompletedReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == DownloadManager.ACTION_DOWNLOAD_COMPLETE) {
            MusicDownloads.schedule(context, intent.getLongExtra(DownloadManager.EXTRA_DOWNLOAD_ID, -1))
        }
    }
}

class MusicDownloadWorker(context: Context, parameters: WorkerParameters) : CoroutineWorker(context, parameters) {
    private val app = applicationContext as AuraApplication
    private val id = inputData.getLong("downloadId", -1)
    private val manager = app.getSystemService(DownloadManager::class.java)
    private val resolver = app.contentResolver

    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        val info = MusicDownloads.record(app, id) ?: return@withContext Result.success()
        val song = info.song(cloud = true)
        val quality = StreamQuality.entries.firstOrNull { it.level == info.optString("quality") } ?: StreamQuality.STANDARD
        val legacySource = legacyFile(info)
        val staging = app.cacheDir.resolve("music-download-$id")
        try {
            val completed = info.optJSONObject("completed")
            if (completed != null) {
                MusicDownloads.markDownloaded(app, song, quality.level, completed)
                finish(legacySource)
                return@withContext Result.success()
            }
            if (recoverLegacyPublish(info, song, quality, legacySource)) return@withContext Result.success()
            clearPartialDocuments(info)
            val tree = info.optString("tree").takeIf(String::isNotBlank)?.let(Uri::parse) ?: DownloadFolder.selected(app)
                ?: throw SecurityException("DOWNLOAD_FOLDER_MISSING")
            if (!DownloadFolder.writable(app, tree)) throw SecurityException("DOWNLOAD_FOLDER_PERMISSION")
            if (id > 0 && legacyPending()) return@withContext Result.retry()
            check(staging.isDirectory || staging.mkdirs()) { "DOWNLOAD_STAGING_FAILED" }
            val raw = staging.resolve("transfer")
            val decoded = staging.resolve("decoded")
            val fallback = song.toTags()
            val audio = legacySource?.takeIf(File::isFile)?.let { file ->
                try { decodeComplete(file, decoded, fallback, song.duration) }
                catch (_: Exception) { null }
            } ?: fetchAudio(song, quality, raw, decoded, fallback)
            val metadata = enrichMetadata(song)
            val lyrics = resolveLyrics(metadata)
            val tags = audio.tags.copy(
                title = metadata.title.ifBlank { audio.tags.title },
                artist = metadata.artist.ifBlank { audio.tags.artist },
                album = metadata.album.ifBlank { audio.tags.album },
                track = metadata.track.takeIf { it > 0 } ?: audio.tags.track,
                year = metadata.year.takeIf { it > 0 } ?: audio.tags.year,
                composer = metadata.composer.ifBlank { audio.tags.composer },
                albumArtist = metadata.albumArtist.ifBlank { audio.tags.albumArtist },
                lyrics = lyrics,
            )
            val cover = audio.cover.takeIf { it.isNotEmpty() } ?: loadCover(metadata.artwork)
            val name = downloadFileStem(tags.artist, tags.title)
            val file = staging.resolve("tagged.${audio.codec}")
            val written = AudioFileTools.prepareTagged(audio.copy(tags = tags), file, cover)
            val mime = audioMime(audio.codec)
            val uri = DownloadFolder.create(app, tree, mime, "$name.${audio.codec}")
            journal(info, "pendingAudio", uri)
            val displayName = DownloadFolder.displayName(app, uri)
            resolver.openOutputStream(uri, "w")?.use { output -> file.inputStream().use { it.copyTo(output) } }
                ?: throw IOException("DOWNLOAD_FILE_WRITE_FAILED")
            if (written.lyrics.isNotBlank()) {
                val sidecar = DownloadFolder.create(app, tree, "application/octet-stream", "${displayName.substringBeforeLast('.')}.lrc")
                journal(info, "pendingLyrics", sidecar)
                check(DownloadFolder.displayName(app, sidecar) == "${displayName.substringBeforeLast('.')}.lrc") { "DOWNLOAD_LYRICS_NAME_CONFLICT" }
                resolver.openOutputStream(sidecar, "w")?.use { it.write(written.lyrics.toByteArray(Charsets.UTF_8)) }
                    ?: throw IOException("DOWNLOAD_LYRICS_WRITE_FAILED")
            }
            val path = DownloadFolder.label(tree)
            val result = metadata.copy(
                title = written.title, artist = written.artist, album = written.album, track = written.track,
                year = written.year, composer = written.composer, albumArtist = written.albumArtist,
                uri = uri.toString(), relativePath = "$path/", fileName = displayName, size = file.length(),
                added = System.currentTimeMillis() / 1000L,
            ).toRecord()
            info.put("completed", result)
            MusicDownloads.save(app, id, info)
            MusicDownloads.markDownloaded(app, song, quality.level, result)
            finish(legacySource)
            val message = if (written.lyrics.isBlank()) "已保存到 $path，音源未提供可用歌词" else "已保存歌曲和歌词到 $path"
            notify(song.title, message, uri, mime)
            Log.i(TAG, "Saved ${audio.codec}, lyrics=${written.lyrics.isNotBlank()}, folder=$path")
            Result.success()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            if (!info.has("completed")) runCatching { clearPartialDocuments(info) }
            Log.w(TAG, "Download $id failed: ${error.javaClass.simpleName} ${error.message.orEmpty().substringBefore("http")}")
            if (error is TransferFailed && runAttemptCount < 2) return@withContext Result.retry()
            val reason = when (error) {
                is SecurityException -> "文件夹无法写入，请重新授权本地扫描文件夹后下载"
                is TransferFailed -> "可用音源未提供完整音频，请检查音源或切换音质"
                else -> "保存音乐或歌词失败，请检查文件夹、剩余空间后重试"
            }
            notify(song.title, reason)
            if (!info.has("completed")) finish(legacySource)
            Result.failure()
        } finally {
            staging.deleteRecursively()
        }
    }

    private suspend fun fetchAudio(song: Song, quality: StreamQuality, raw: File, decoded: File, tags: MusicTags): DecodedAudio {
        return downloadSources(app, song, quality).mapNotNull { source ->
            try {
                transfer(source, raw)
                decodeComplete(raw, decoded, tags, song.duration)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                raw.delete()
                decoded.delete()
                Log.w(TAG, "Rejected source: ${error.javaClass.simpleName} ${error.message.orEmpty().substringBefore("http")}")
                null
            }
        }.firstOrNull() ?: throw TransferFailed()
    }

    private suspend fun transfer(source: DownloadSource, target: File) {
        val request = Request.Builder().url(source.url)
        val host = Uri.parse(source.url).host.orEmpty().lowercase()
        source.requestHeaders.forEach { (key, value) -> request.header(key, value) }
        if (source.requestHeaders.keys.none { it.equals("User-Agent", true) }) {
            request.header("User-Agent", "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 Chrome/131.0 Mobile Safari/537.36")
        }
        if (source.requestHeaders.keys.none { it.equals("Referer", true) }) {
            val referer = when {
                host.endsWith(".163.com") || host.endsWith(".126.net") -> "https://music.163.com/"
                host.endsWith(".qq.com") -> "https://y.qq.com/"
                host.endsWith(".kugou.com") -> "https://www.kugou.com/"
                host.endsWith(".kuwo.cn") -> "https://www.kuwo.cn/"
                else -> null
            }
            referer?.let { request.header("Referer", it) }
        }
        request.removeHeader("Range")
        val coroutine = currentCoroutineContext()
        CloudHttpClient.media.newCall(request.build()).execute().use { response ->
            if (!response.isSuccessful || response.code == 206) throw IOException("DOWNLOAD_HTTP_${response.code}")
            val body = response.body ?: throw IOException("DOWNLOAD_EMPTY_RESPONSE")
            val length = body.contentLength()
            val written = target.outputStream().buffered().use { output ->
                val buffer = ByteArray(64 * 1024)
                var total = 0L
                val input = body.byteStream()
                while (true) {
                    coroutine.ensureActive()
                    val count = input.read(buffer)
                    if (count < 0) break
                    output.write(buffer, 0, count)
                    total += count
                }
                total
            }
            if (written <= 0L || length >= 0L && written != length) throw IOException("DOWNLOAD_INCOMPLETE_RESPONSE")
        }
    }

    private fun decodeComplete(raw: File, decoded: File, tags: MusicTags, expectedDuration: Long): DecodedAudio {
        val audio = AudioFileTools.decode(raw, decoded, tags)
        val duration = MediaMetadataRetriever().use { retriever ->
            retriever.setDataSource(audio.file.absolutePath)
            retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
        }
        if (duration <= 0L || expectedDuration > 0L && duration + maxOf(4_000L, expectedDuration / 20) < expectedDuration) {
            throw IOException("DOWNLOAD_AUDIO_TOO_SHORT")
        }
        return audio
    }

    private suspend fun resolveLyrics(song: Song): String {
        val source = PlaybackPreferences(app).translationSource
        var best = ""
        withTimeoutOrNull(28_000L) {
            try {
                LyricsRepository(app, persistCloudResults = false, enrichCachedLyrics = true).resolveLyrics(song).collect { resolved ->
                    val text = LyricsExport.toLrc(resolved.select(source))
                    if (text.isNotBlank()) best = text
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                Log.w(TAG, "Lyrics lookup failed", error)
            }
        }
        return best
    }

    private suspend fun enrichMetadata(song: Song): Song {
        if (!song.netease) return song
        val detail = withTimeoutOrNull(12_000L) {
            try { app.api.songDetail(song.id) }
            catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { null }
        } ?: return song
        return song.copy(
            title = detail.title.ifBlank { song.title }, artist = detail.artist.ifBlank { song.artist },
            album = detail.album.ifBlank { song.album }, artwork = detail.artwork.ifBlank { song.artwork },
            albumId = detail.albumId.takeIf { it > 0 } ?: song.albumId,
            artistId = detail.artistId.takeIf { it > 0 } ?: song.artistId,
            duration = detail.duration.takeIf { it > 0 } ?: song.duration,
            track = detail.track.takeIf { it > 0 } ?: song.track, year = detail.year.takeIf { it > 0 } ?: song.year,
            composer = detail.composer.ifBlank { song.composer }, albumArtist = detail.albumArtist.ifBlank { song.albumArtist },
            artists = detail.artists.ifEmpty { song.artists },
        )
    }

    private fun loadCover(url: String): ByteArray = runCatching {
        val request = Request.Builder().url(url).build()
        coverClient.newCall(request).execute().use { response ->
            if (!response.isSuccessful) return@use byteArrayOf()
            val bytes = response.body?.byteStream()?.readNBytes(MAX_COVER_BYTES + 1) ?: return@use byteArrayOf()
            if (bytes.size > MAX_COVER_BYTES) return@use byteArrayOf()
            val bounds = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
            android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return@use byteArrayOf()
            if (bounds.outMimeType == "image/jpeg" || bounds.outMimeType == "image/png") return@use bytes
            bounds.inJustDecodeBounds = false
            bounds.inSampleSize = (maxOf(bounds.outWidth, bounds.outHeight) / 800).coerceAtLeast(1)
            val image = android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds) ?: return@use byteArrayOf()
            try {
                java.io.ByteArrayOutputStream().use { output ->
                    if (image.compress(android.graphics.Bitmap.CompressFormat.JPEG, 92, output)) output.toByteArray() else byteArrayOf()
                }
            } finally { image.recycle() }
        }
    }.getOrDefault(byteArrayOf())

    private fun journal(info: JSONObject, field: String, uri: Uri) {
        try {
            MusicDownloads.save(app, id, info.put(field, uri.toString()))
        } catch (error: Exception) {
            runCatching { DocumentsContract.deleteDocument(resolver, uri) }
            throw error
        }
    }

    private fun clearPartialDocuments(info: JSONObject) {
        for (field in listOf("pendingLyrics", "pendingAudio")) {
            val uri = info.optString(field).takeIf(String::isNotBlank)?.let(Uri::parse) ?: continue
            if (resolver.query(uri, arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID), null, null, null)?.use { it.moveToFirst() } == true) {
                check(DocumentsContract.deleteDocument(resolver, uri)) { "DOWNLOAD_CLEANUP_FAILED" }
            }
            info.remove(field)
        }
        MusicDownloads.save(app, id, info)
    }

    private fun legacyPending(): Boolean = manager.query(DownloadManager.Query().setFilterById(id))?.use { cursor ->
        cursor.moveToFirst() && cursor.getInt(cursor.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS)) in listOf(
            DownloadManager.STATUS_PENDING, DownloadManager.STATUS_RUNNING, DownloadManager.STATUS_PAUSED,
        )
    } == true

    private fun legacyFile(info: JSONObject): File? = info.optString("cachedSource").takeIf(String::isNotBlank)?.let(::File)
        ?: info.optString("name").takeIf(String::isNotBlank)?.let { File(app.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS), it) }

    private fun recoverLegacyPublish(info: JSONObject, song: Song, quality: StreamQuality, legacySource: File?): Boolean {
        val uri = info.optString("published").takeIf(String::isNotBlank)?.let(Uri::parse) ?: return false
        val pending = resolver.query(uri, arrayOf(MediaStore.Audio.Media.IS_PENDING), null, null, null)?.use {
            if (it.moveToFirst()) it.getInt(0) else null
        }
        if (pending == 0) {
            MusicDownloads.markDownloaded(app, song, quality.level, song.toRecord().put("uri", uri.toString()))
            finish(legacySource)
            return true
        }
        if (pending != null) resolver.delete(uri, null, null)
        info.remove("published")
        return false
    }

    private fun finish(legacySource: File?) {
        legacySource?.delete()
        if (id > 0) runCatching { manager.remove(id) }
        MusicDownloads.remove(app, id)
    }

    private fun notify(title: String, message: String, uri: Uri? = null, mime: String? = null) = runCatching {
        val notifications = app.getSystemService(NotificationManager::class.java)
        notifications.createNotificationChannel(NotificationChannel("music-downloads", tr("downloads", "音乐下载"), NotificationManager.IMPORTANCE_DEFAULT))
        val notification = NotificationCompat.Builder(app, "music-downloads").setSmallIcon(R.drawable.ic_clio)
            .setContentTitle(title).setContentText(message).setAutoCancel(true)
        if (uri != null) notification.setContentIntent(PendingIntent.getActivity(app, id.toInt(),
            Intent(Intent.ACTION_VIEW).setDataAndType(uri, mime).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION), PendingIntent.FLAG_IMMUTABLE))
        notifications.notify(id.toInt(), notification.build())
    }

    private class TransferFailed : IOException("DOWNLOAD_SOURCE_UNAVAILABLE")

    private companion object {
        const val TAG = "AuraDownload"
        const val MAX_COVER_BYTES = 8 * 1024 * 1024
        val coverClient = CloudHttpClient.media.newBuilder().callTimeout(12, TimeUnit.SECONDS).build()
    }
}

private fun Song.toTags() = MusicTags(title, artist, album, track, year, composer, albumArtist)

internal fun downloadFileStem(artist: String, title: String): String = listOf(artist, title)
    .filter(String::isNotBlank).joinToString(" - ").replace(Regex("[\\\\/:*?\"<>|\\p{Cntrl}]"), "_")
    .trim(' ', '.').take(72).trimEnd(' ', '.').ifBlank { "Clio Track" }

private fun audioMime(codec: String): String = MimeTypeMap.getSingleton().getMimeTypeFromExtension(codec) ?: when (codec) {
    "flac" -> "audio/flac"
    "m4a" -> "audio/mp4"
    "ogg" -> "audio/ogg"
    "wav" -> "audio/wav"
    else -> "audio/mpeg"
}
