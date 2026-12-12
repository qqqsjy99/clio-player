// SPDX-License-Identifier: AGPL-3.0-or-later
package btm.m.auraplayer.ui.player

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import btm.m.auraplayer.AuraViewModel
import btm.m.auraplayer.ui.GlassDialogButton
import btm.m.auraplayer.ui.SliderPreference
import btm.m.auraplayer.ui.WindowDialog
import btm.m.auraplayer.ui.tr
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Text
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

/** "+0.6s" / "-2.0s" / "0.0s" — the sign carries the direction. */
internal fun formatLyricOffset(ms: Int): String {
    val magnitude = abs(ms).toFloat() / 1000f
    val sign = when {
        ms > 0 -> "+"
        ms < 0 -> "-"
        else -> ""
    }
    return sign + String.format(Locale.ROOT, "%.1f", magnitude) + "s"
}

/**
 * Per-song calibration. Dragging only updates an in-memory preview so the playback page follows
 * the finger without rebuilding the media notification on every 0.1 s step; releasing the slider
 * (or tapping ±0.1) commits the value and lets every lyric surface resync once.
 */
@Composable
internal fun LyricOffsetPanel(
    model: AuraViewModel,
    show: Boolean,
    onDismiss: () -> Unit,
) {
    val value = model.effectiveLyricOffsetMs
    val dismiss = {
        model.cancelLyricOffsetPreview()
        onDismiss()
    }
    WindowDialog(
        show = show,
        title = tr("lyric_offset", "歌词偏移"),
        summary = tr(
            "lyric_offset_summary",
            "正值让歌词延后，负值让歌词提前。拖动时实时预览，松开后保存到当前歌曲。",
        ),
        onDismissRequest = dismiss,
    ) {
        Column(
            Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(formatLyricOffset(value), fontSize = 34.sp, fontWeight = FontWeight.Bold)
            SliderPreference(
                title = tr("lyric_offset_seconds", "偏移量（秒）"),
                value = value / 1000f,
                range = -10f..10f,
                valueText = formatLyricOffset(value),
                steps = 199,
                defaultValue = 0f,
                onChange = { model.previewCurrentSongLyricOffset((it * 1000).roundToInt()) },
                onChangeFinished = { model.commitCurrentSongLyricOffset(model.effectiveLyricOffsetMs) },
            )
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                GlassDialogButton(
                    onClick = { model.commitCurrentSongLyricOffset(model.effectiveLyricOffsetMs - 100) },
                    modifier = Modifier.weight(1f),
                    enabled = value > -10_000,
                ) { Text("-0.1s") }
                GlassDialogButton(
                    onClick = { model.commitCurrentSongLyricOffset(model.effectiveLyricOffsetMs + 100) },
                    modifier = Modifier.weight(1f),
                    enabled = value < 10_000,
                ) { Text("+0.1s") }
            }
            Text(
                if (model.lyricOffsetOverridden) {
                    tr("lyric_offset_song_value", "当前歌曲已单独设置")
                } else {
                    tr("lyric_offset_follows_global", "跟随全局") + "（" + formatLyricOffset(model.globalLyricOffsetMs) + "）"
                },
                fontSize = 13.sp,
            )
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                GlassDialogButton(
                    onClick = { model.resetCurrentSongLyricOffset() },
                    modifier = Modifier.weight(1f),
                ) { Text(tr("reset", "重置")) }
                GlassDialogButton(
                    onClick = dismiss,
                    modifier = Modifier.weight(1f),
                    colors = ButtonDefaults.buttonColorsPrimary(),
                ) { Text(tr("done", "完成")) }
            }
        }
    }
}
