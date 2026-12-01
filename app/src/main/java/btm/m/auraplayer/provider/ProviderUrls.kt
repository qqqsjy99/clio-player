package btm.m.auraplayer.provider

import java.net.URI

/**
 * Music CDNs commonly hand back plain HTTP URLs. Playback and DownloadManager
 * both work better on HTTPS, and the known CDNs below support it. Unknown hosts
 * are left untouched so a provider-specific HTTP-only endpoint keeps working.
 */
internal fun secureMusicUrl(url: String): String {
    if (!url.startsWith("http://", ignoreCase = true)) return url
    val host = runCatching { URI(url).host.orEmpty().lowercase() }.getOrDefault("")
    val supportsHttps = host.endsWith("126.net") || host.endsWith("163.com") ||
        host.endsWith("qq.com") || host.endsWith("kugou.com") || host.endsWith("kuwo.cn") ||
        host.endsWith("migu.cn") || host.endsWith("music.126.net")
    return if (supportsHttps) "https://" + url.substring(7) else url
}
