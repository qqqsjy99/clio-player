package btm.m.auraplayer.cast

import android.content.ContentResolver
import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import btm.m.auraplayer.AuraApplication
import btm.m.auraplayer.cast.dlna.DlnaController
import btm.m.auraplayer.cast.dlna.DlnaDevice
import btm.m.auraplayer.cast.dlna.LocalMediaRelay
import btm.m.auraplayer.cast.dlna.RelayResource
import btm.m.auraplayer.data.PROVIDER_NETEASE
import btm.m.auraplayer.data.qqMid
import btm.m.auraplayer.data.Song
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.FileInputStream
import java.io.IOException
import java.io.InputStream

class DlnaCastManager(private val app: AuraApplication) {
    private var controller: DlnaController? = null
    private var relay: LocalMediaRelay? = null
    @Volatile var activeDevice: DlnaDevice? = null
        private set
    @Volatile var activeTitle: String = ""
        private set

    suspend fun cast(device: DlnaDevice, song: Song): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            stop()
            val localUri = if (!song.cloud && song.uri.startsWith("content://")) Uri.parse(song.uri) else null
            val relayed = localUri?.let { uri ->
                val resource = buildLocalResource(uri, song)
                val server = LocalMediaRelay()
                val media = server.serve(resource)
                relay = server
                media.url to resource.mimeType
            }
            val remote: Pair<String, String>? = if (relayed == null) {
                val providerId = song.provider.ifBlank { PROVIDER_NETEASE }
                val trackId = when (providerId) {
                    "qq" -> song.qqMid()
                    PROVIDER_NETEASE -> song.id.toString()
                    else -> song.uri.substringAfter("aura://$providerId/", "").substringBefore('?').trim('/')
                        .ifBlank { song.id.toString() }
                }
                val stream = app.providers.streamBlocking(providerId, trackId, "standard")
                    ?: throw IOException("当前歌曲没有可投送的公网播放地址")
                stream.url to stream.mimeType.ifBlank { "audio/mpeg" }
            } else null
            val (url, mimeType) = relayed ?: remote ?: throw IOException("无法准备投送地址")
            val dlna = DlnaController(device)
            dlna.setAvTransportUri(url, song.title, mimeType)
            dlna.setVolume(100)
            dlna.play()
            controller = dlna
            activeDevice = device
            activeTitle = song.title
            DlnaCastService.start(app, device.friendlyName, song.title)
        }.onFailure {
            stop()
        }
    }

    fun stop() {
        runCatching { controller?.stop() }
        controller = null
        relay?.close()
        relay = null
        activeDevice = null
        activeTitle = ""
    }

    private fun buildLocalResource(uri: Uri, song: Song): RelayResource {
        val resolver = app.contentResolver
        val mimeType = resolver.getType(uri).orEmpty().ifBlank { "audio/mpeg" }
        val length = queryLength(resolver, uri)
        val name = song.fileName.ifBlank { song.title.ifBlank { "audio" } }
        return RelayResource(
            mimeType = mimeType,
            contentLength = length,
            displayName = name,
            open = { start, endExclusive ->
                val descriptor = resolver.openFileDescriptor(uri, "r")
                    ?: throw IOException("无法读取本地音频")
                val input = FileInputStream(descriptor.fileDescriptor)
                if (start > 0L) input.channel.position(start)
                val limit = if (endExclusive >= 0L) (endExclusive - start).coerceAtLeast(0L) else Long.MAX_VALUE
                BoundedInputStream(input, limit).also {
                    it.onClose = { runCatching { descriptor.close() } }
                }
            },
        )
    }

    private fun queryLength(resolver: ContentResolver, uri: Uri): Long {
        runCatching {
            resolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)?.use { cursor ->
                if (cursor.moveToFirst() && !cursor.isNull(0)) return cursor.getLong(0).coerceAtLeast(0L)
            }
        }
        return runCatching { resolver.openAssetFileDescriptor(uri, "r")?.use { it.length } ?: -1L }
            .getOrDefault(-1L)
    }

    private class BoundedInputStream(
        private val wrapped: InputStream,
        private var remaining: Long,
    ) : InputStream() {
        var onClose: (() -> Unit)? = null

        override fun read(): Int {
            if (remaining == 0L) return -1
            val value = wrapped.read()
            if (value >= 0 && remaining > 0L) remaining--
            return value
        }

        override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
            if (remaining == 0L) return -1
            val requested = if (remaining in 1 until length.toLong()) remaining.toInt() else length
            val count = wrapped.read(buffer, offset, requested)
            if (count > 0 && remaining > 0L) remaining -= count
            return count
        }

        override fun close() {
            runCatching { wrapped.close() }
            onClose?.invoke()
        }
    }
}
