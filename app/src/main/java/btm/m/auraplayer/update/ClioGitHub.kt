package btm.m.auraplayer.update

import btm.m.auraplayer.BuildConfig
import java.net.URI

internal object ClioGitHub {
    val repositoryUrl = BuildConfig.CLIO_GITHUB_REPOSITORY.takeIf(String::isNotEmpty)?.let { "https://github.com/$it" }
    val issuesUrl = repositoryUrl?.let { "$it/issues" }
    val releasesUrl = repositoryUrl?.let { "$it/releases" }

    fun isReleaseAsset(url: String, repository: String = BuildConfig.CLIO_GITHUB_REPOSITORY): Boolean {
        if (repository.isEmpty()) return false
        return runCatching {
            val uri = URI(url)
            val parts = uri.path.split('/')
            uri.scheme == "https" && uri.host == "github.com" && uri.port == -1 && uri.userInfo == null &&
                uri.query == null && uri.fragment == null && parts.size == 7 &&
                "${parts[1]}/${parts[2]}".equals(repository, ignoreCase = true) &&
                parts[3] == "releases" && parts[4] == "download" &&
                parts[5].matches(Regex("[A-Za-z0-9][A-Za-z0-9_.+-]*")) &&
                parts[6].matches(Regex("[A-Za-z0-9][A-Za-z0-9_.+-]*"))
        }.getOrDefault(false)
    }
}
