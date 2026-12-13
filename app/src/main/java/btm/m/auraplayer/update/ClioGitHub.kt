package btm.m.auraplayer.update

import btm.m.auraplayer.BuildConfig
import java.net.URI

internal object ClioGitHub {
    /**
     * GitHub 的 release 资产（update.json / APK / 更新说明）在部分国内网络下 443 建连后
     * 长时间无响应，直连会以 SocketTimeoutException 失败。这两个镜像实测可在数秒内返回
     * 同一份内容，镜像 URL 形式为 "<mirror>/<原始 github URL>"。按顺序兜底；直连正常时
     * 不会走到这里。
     */
    val mirrors = listOf(
        "https://gh-proxy.com",
        "https://ghfast.top",
    )

    val repositoryUrl = BuildConfig.CLIO_GITHUB_REPOSITORY.takeIf(String::isNotEmpty)?.let { "https://github.com/$it" }
    val issuesUrl = repositoryUrl?.let { "$it/issues" }
    val releasesUrl = repositoryUrl?.let { "$it/releases" }

    fun isReleaseAsset(url: String, repository: String = BuildConfig.CLIO_GITHUB_REPOSITORY): Boolean {
        if (repository.isEmpty()) return false
        val parts = releasePath(url)?.split('/') ?: return false
        return parts.size == 7 &&
            "${parts[1]}/${parts[2]}".equals(repository, ignoreCase = true) &&
            parts[3] == "releases" && parts[4] == "download" &&
            parts[5].matches(Regex("[A-Za-z0-9][A-Za-z0-9_.+-]*")) &&
            parts[6].matches(Regex("[A-Za-z0-9][A-Za-z0-9_.+-]*"))
    }

    /** 直连源加上按顺序兜底的镜像源。用于小体积文本（update.json、更新说明）的并行竞速。 */
    fun candidates(url: String): List<String> = buildList {
        add(url)
        mirrors.forEach { add("$it/$url") }
    }

    /**
     * APK 下载的候选源：镜像优先、直连兜底。DownloadManager 一条 URL 对应一个任务，
     * 无法并行竞速，只能按顺序尝试；国内网络下直连 github release 资产常在建连后
     * 长期零速，所以把可用性更高的镜像放前面，直连留作最后兜底。
     */
    fun downloadCandidates(url: String): List<String> =
        mirrors.map { "$it/$url" } + url

    fun sourceLabel(url: String): String = runCatching { URI(url).host }.getOrNull().orEmpty()

    /**
     * 接受两种形式，返回 github 侧路径（/owner/repo/releases/...）：
     * 1. https://github.com/<path>
     * 2. https://<mirror>/https://github.com/<path>
     * 其余 host、带 query/fragment、带端口或 userInfo 的一律拒绝。
     */
    private fun releasePath(url: String): String? = runCatching {
        val uri = URI(url)
        if (uri.scheme != "https" || uri.port != -1 || uri.userInfo != null ||
            uri.query != null || uri.fragment != null
        ) {
            return@runCatching null
        }
        val host = uri.host ?: return@runCatching null
        when {
            host == "github.com" -> uri.path
            mirrors.any { URI(it).host == host } && uri.path.startsWith("/https://github.com/") ->
                uri.path.removePrefix("/https://github.com")
            else -> null
        }
    }.getOrNull()
}
