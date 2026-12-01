package btm.m.auraplayer.ui

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import btm.m.auraplayer.AuraViewModel
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

@Composable
fun DlnaSettingsPage(model: AuraViewModel, padding: PaddingValues) {
    val context = LocalContext.current
    val requiresLocalNetworkPermission = Build.VERSION.SDK_INT >= 36
    var localNetworkAllowed by remember {
        mutableStateOf(
            !requiresLocalNetworkPermission ||
                ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_LOCAL_NETWORK) ==
                PackageManager.PERMISSION_GRANTED,
        )
    }
    val permissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        localNetworkAllowed = granted ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_LOCAL_NETWORK) ==
            PackageManager.PERMISSION_GRANTED
        if (localNetworkAllowed) {
            model.discoverDlnaDevices()
        } else {
            Toast.makeText(context, "未授予局域网权限，无法搜索 DLNA 设备", Toast.LENGTH_SHORT).show()
        }
    }
    LaunchedEffect(Unit) {
        if (localNetworkAllowed && model.dlnaDevices.isEmpty() && !model.dlnaDiscovering) {
            model.discoverDlnaDevices()
        }
    }
    LazyColumn(
        pageContentModifier(),
        contentPadding = padding,
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            Group(tr("dlna_cast", "DLNA 投送")) {
                if (!localNetworkAllowed) {
                    Preference(
                        title = tr("dlna_local_network_permission", "允许访问局域网"),
                        summary = tr(
                            "dlna_local_network_permission_summary",
                            "Android 17 需要局域网权限，才能发现播放设备并提供本地音频中继",
                        ),
                        enabled = !model.dlnaDiscovering,
                    ) {
                        permissionLauncher.launch(Manifest.permission.ACCESS_LOCAL_NETWORK)
                    }
                }
                Preference(
                    title = tr("dlna_discover", "搜索局域网设备"),
                    summary = if (model.dlnaDiscovering) {
                        tr("searching", "正在搜索…")
                    } else {
                        tr("dlna_discover_summary", "通过 SSDP 查找同一 Wi-Fi 下的媒体渲染器")
                    },
                    enabled = !model.dlnaDiscovering && !model.dlnaCasting,
                ) { model.discoverDlnaDevices() }
                Preference(
                    title = tr("dlna_current_song", "当前歌曲"),
                    summary = model.current?.let { "${it.title} · ${it.artist}" }
                        ?: tr("dlna_no_current_song", "请先播放一首歌曲"),
                ) { }
                if (model.app.dlna.activeDevice != null) {
                    Preference(
                        title = tr("dlna_stop", "停止投送"),
                        summary = model.app.dlna.activeDevice?.friendlyName.orEmpty(),
                    ) { model.stopDlnaCasting() }
                }
                if (model.dlnaStatus.isNotBlank()) {
                    Text(
                        model.dlnaStatus,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
                        style = MiuixTheme.textStyles.footnote1,
                        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                    )
                }
            }
        }
        item {
            Group(tr("dlna_devices", "可用设备")) {
                if (model.dlnaDevices.isEmpty()) {
                    Preference(
                        title = if (model.dlnaDiscovering) tr("searching", "正在搜索…") else tr("dlna_no_devices_short", "未发现设备"),
                        summary = tr("dlna_network_hint", "请确认手机与音箱、电视或播放器连接到同一局域网"),
                    ) { }
                } else {
                    model.dlnaDevices.forEach { device ->
                        Preference(
                            title = device.friendlyName,
                            summary = listOf(device.manufacturer, device.modelName)
                                .filter(String::isNotBlank)
                                .joinToString(" · ")
                                .ifBlank { device.location },
                            enabled = !model.dlnaCasting,
                        ) {
                            model.castCurrentToDlna(device)
                        }
                    }
                }
            }
        }
        item {
            Group(tr("dlna_notes", "说明")) {
                Text(
                    tr(
                        "dlna_local_relay_note",
                        "本地歌曲会通过 Clio 内置的只读 HTTP 服务以 Range 方式提供给播放设备；在线歌曲仅在平台返回可公开播放地址时投送。",
                    ),
                    modifier = Modifier.fillMaxWidth().padding(16.dp),
                    style = MiuixTheme.textStyles.footnote1,
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                )
            }
        }
    }
}
