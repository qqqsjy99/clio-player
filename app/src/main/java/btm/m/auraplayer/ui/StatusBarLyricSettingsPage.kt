package btm.m.auraplayer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import btm.m.auraplayer.AuraApplication
import btm.m.auraplayer.playback.LyriconConnection
import btm.m.auraplayer.playback.PlaybackPreferences
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

@Composable
fun StatusBarLyricSettingsPage(padding: PaddingValues) {
    val context = LocalContext.current
    val store = (context.applicationContext as AuraApplication).statusLyric
    val state by store.state.collectAsState()
    val connection by store.connection.collectAsState()
    val playbackPreferences = remember { PlaybackPreferences(context) }
    var mediaCardLiveLyric by remember { mutableStateOf(playbackPreferences.mediaCardLiveLyric) }
    LazyColumn(
        pageContentModifier(),
        contentPadding = padding,
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            Group(tr("status_bar_lyric", "词幕状态栏歌词")) {
                SwitchPreference(
                    title = tr("status_bar_lyric_enable", "启用词幕"),
                    summary = tr("status_bar_lyric_enable_summary", "在状态栏区域显示当前歌词"),
                    checked = state.enabled,
                ) { value -> store.update { it.copy(enabled = value) } }
                SwitchPreference(
                    title = tr("status_bar_lyric_translation", "显示歌词翻译"),
                    summary = tr("status_bar_lyric_translation_summary", "有翻译时在歌词下方显示译文"),
                    checked = state.showTranslation,
                ) { value -> store.update { it.copy(showTranslation = value) } }
                SwitchPreference(
                    title = tr("status_bar_lyric_only_playing", "仅播放时显示"),
                    summary = tr("status_bar_lyric_only_playing_summary", "暂停或无歌曲时自动隐藏词幕"),
                    checked = state.onlyWhenPlaying,
                ) { value -> store.update { it.copy(onlyWhenPlaying = value) } }
            }
        }
        if (state.enabled) item {
            Text(
                text = when (connection) {
                    LyriconConnection.IDLE -> tr("status_bar_lyric_idle", "播放歌曲后连接词幕")
                    LyriconConnection.CONNECTING -> tr("status_bar_lyric_connecting", "正在连接词幕")
                    LyriconConnection.CONNECTED -> tr("status_bar_lyric_connected", "已连接词幕")
                    LyriconConnection.UNAVAILABLE -> tr("status_bar_lyric_disconnected", "未连接词幕，请检查 SystemUI 作用域")
                },
                style = MiuixTheme.textStyles.body2,
                color = MiuixTheme.colorScheme.onSurface,
                modifier = Modifier.padding(horizontal = 18.dp),
            )
        }
        item {
            Group(tr("media_card_live_lyric", "息屏 / 锁屏媒体卡歌词（实验）")) {
                SwitchPreference(
                    title = tr("media_card_live_lyric_enable", "在媒体卡显示当前歌词行"),
                    summary = tr(
                        "media_card_live_lyric_summary",
                        "把当前歌词写进媒体卡的展示标题，只按歌名/歌手渲染的息屏卡片也可能因此显示歌词。歌曲身份不变；是否生效取决于 ColorOS 版本，可能需要开关一次屏幕。",
                    ),
                    checked = mediaCardLiveLyric,
                ) { value ->
                    mediaCardLiveLyric = value
                    playbackPreferences.mediaCardLiveLyric = value
                }
            }
        }
        item {
            Text(
                text = tr(
                    "status_bar_lyric_lyricon_hint",
                    "Clio 已接入 Kifranei 版 Lyricon。请在 LSPosed 中启用词幕的 SystemUI 作用域，再在词幕中开启状态栏歌词。",
                ),
                style = MiuixTheme.textStyles.body2,
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                modifier = Modifier.padding(horizontal = 18.dp),
            )
        }
    }
}
