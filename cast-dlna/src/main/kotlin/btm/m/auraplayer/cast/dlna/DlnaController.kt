package btm.m.auraplayer.cast.dlna

import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.atomic.AtomicInteger

class DlnaController(private val device: DlnaDevice) {
    private val instanceId = AtomicInteger(0)

    fun setAvTransportUri(uri: String, title: String, mimeType: String = "audio/mpeg") {
        val metadata = buildDidl(title, uri, mimeType)
        invoke(
            serviceType = AV_TRANSPORT,
            controlUrl = device.avTransportControlUrl,
            action = "SetAVTransportURI",
            arguments = mapOf(
                "InstanceID" to instanceId.get().toString(),
                "CurrentURI" to uri,
                "CurrentURIMetaData" to metadata,
            ),
        )
    }

    fun play() = invoke(
        AV_TRANSPORT,
        device.avTransportControlUrl,
        "Play",
        mapOf("InstanceID" to instanceId.get().toString(), "Speed" to "1"),
    )

    fun pause() = invoke(
        AV_TRANSPORT,
        device.avTransportControlUrl,
        "Pause",
        mapOf("InstanceID" to instanceId.get().toString()),
    )

    fun stop() = invoke(
        AV_TRANSPORT,
        device.avTransportControlUrl,
        "Stop",
        mapOf("InstanceID" to instanceId.get().toString()),
    )

    fun seek(positionMs: Long) {
        val seconds = (positionMs.coerceAtLeast(0L) / 1000L)
        val h = seconds / 3600
        val m = (seconds % 3600) / 60
        val s = seconds % 60
        invoke(
            AV_TRANSPORT,
            device.avTransportControlUrl,
            "Seek",
            mapOf(
                "InstanceID" to instanceId.get().toString(),
                "Unit" to "REL_TIME",
                "Target" to "%02d:%02d:%02d".format(h, m, s),
            ),
        )
    }

    fun setVolume(percent: Int) {
        if (device.renderingControlUrl.isBlank()) return
        invoke(
            RENDERING_CONTROL,
            device.renderingControlUrl,
            "SetVolume",
            mapOf(
                "InstanceID" to instanceId.get().toString(),
                "Channel" to "Master",
                "DesiredVolume" to percent.coerceIn(0, 100).toString(),
            ),
        )
    }

    fun transportInfo(): DlnaTransportInfo {
        val xml = invoke(
            AV_TRANSPORT,
            device.avTransportControlUrl,
            "GetTransportInfo",
            mapOf("InstanceID" to instanceId.get().toString()),
        )
        return DlnaTransportInfo(
            state = xml.substringAfter("<CurrentTransportState>", "").substringBefore("</CurrentTransportState>"),
            status = xml.substringAfter("<CurrentTransportStatus>", "").substringBefore("</CurrentTransportStatus>"),
        )
    }

    private fun invoke(
        serviceType: String,
        controlUrl: String,
        action: String,
        arguments: Map<String, String>,
    ): String {
        val body = buildString {
            append("<?xml version=\"1.0\" encoding=\"utf-8\"?>")
            append("<s:Envelope xmlns:s=\"http://schemas.xmlsoap.org/soap/envelope/\" ")
            append("s:encodingStyle=\"http://schemas.xmlsoap.org/soap/encoding/\"><s:Body>")
            append("<u:").append(action).append(" xmlns:u=\"").append(serviceType).append("\">")
            arguments.forEach { (key, value) ->
                append("<").append(key).append(">").append(xmlEscape(value)).append("</").append(key).append(">")
            }
            append("</u:").append(action).append("></s:Body></s:Envelope>")
        }
        val connection = URL(controlUrl).openConnection() as HttpURLConnection
        connection.requestMethod = "POST"
        connection.connectTimeout = 4_000
        connection.readTimeout = 6_000
        connection.doOutput = true
        connection.setRequestProperty("Content-Type", "text/xml; charset=\"utf-8\"")
        connection.setRequestProperty("SOAPACTION", "\"$serviceType#$action\"")
        connection.setRequestProperty("User-Agent", "ClioPlayer-DLNA/1.0 UPnP/1.1")
        connection.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
        val code = connection.responseCode
        val stream = if (code in 200..299) connection.inputStream else connection.errorStream
        val response = stream?.buffered()?.use { it.readBytes().toString(Charsets.UTF_8) }.orEmpty()
        connection.disconnect()
        if (code !in 200..299) throw IOException("DLNA $action failed: HTTP $code $response")
        return response
    }

    private fun buildDidl(title: String, uri: String, mimeType: String): String =
        "<DIDL-Lite xmlns=\"urn:schemas-upnp-org:metadata-1-0/DIDL-Lite/\" " +
            "xmlns:dc=\"http://purl.org/dc/elements/1.1/\" " +
            "xmlns:upnp=\"urn:schemas-upnp-org:metadata-1-0/upnp/\">" +
            "<item id=\"1\" parentID=\"-1\" restricted=\"1\">" +
            "<dc:title>${xmlEscape(title)}</dc:title>" +
            "<upnp:class>object.item.audioItem.musicTrack</upnp:class>" +
            "<res protocolInfo=\"http-get:*:$mimeType:*\">${xmlEscape(uri)}</res>" +
            "</item></DIDL-Lite>"

    private fun xmlEscape(value: String): String = value
        .replace("&", "&amp;")
        .replace("<", "&lt;")
        .replace(">", "&gt;")
        .replace("\"", "&quot;")
        .replace("'", "&apos;")

    private companion object {
        const val AV_TRANSPORT = "urn:schemas-upnp-org:service:AVTransport:1"
        const val RENDERING_CONTROL = "urn:schemas-upnp-org:service:RenderingControl:1"
    }
}
