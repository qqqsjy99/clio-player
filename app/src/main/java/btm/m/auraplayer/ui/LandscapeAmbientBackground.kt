// SPDX-License-Identifier: GPL-3.0-or-later
package btm.m.auraplayer.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import btm.m.auraplayer.data.MusicCollection
import btm.m.auraplayer.playback.NowPlayingConfig

/**
 * True while a landscape split page draws one window-wide ambient backdrop behind both the
 * navigation rail and the detail pane. Pages that normally paint their own opaque surface or
 * their own cover backdrop must stay transparent so the shared layer remains continuous.
 */
internal val LocalLandscapeAmbientBackground = staticCompositionLocalOf { false }

/**
 * Window-wide cover backdrop for the landscape split layout.
 *
 * The same source that a detail page would normally paint inside the right pane is painted once
 * here, across the whole window, so the rail and the detail pane never meet at a hard edge.
 */
@Composable
internal fun LandscapeDetailAmbientBackground(
    route: String?,
    collection: MusicCollection,
    nowPlayingConfig: NowPlayingConfig,
    modifier: Modifier = Modifier,
) {
    when (route?.substringBefore(':')) {
        "albumInfo", "artistInfo" -> AlbumInfoBackground(collection, modifier)
        else -> if (collection.isCatalog()) {
            CatalogBackground(collection, modifier, nowPlayingConfig)
        } else {
            // 与 CollectionPage 一致：歌单本身没有封面时，退回首曲封面。
            val coverUri = collection.artwork.ifBlank {
                collection.songs.firstOrNull { it.artwork.isNotBlank() }?.artwork.orEmpty()
            }
            BlurredPlaylistCoverBackdrop(
                coverUri = coverUri,
                bannerTheme = rememberHomeBannerTheme(coverUri),
                modifier = modifier,
            )
        }
    }
}
