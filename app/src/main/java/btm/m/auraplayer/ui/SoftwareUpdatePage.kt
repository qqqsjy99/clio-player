// SPDX-License-Identifier: AGPL-3.0-or-later
package btm.m.auraplayer.ui

import android.content.Context
import android.os.SystemClock
import android.util.Log
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import btm.m.auraplayer.BuildConfig
import btm.m.auraplayer.ui.navigation.DampedDragAnimation
import btm.m.auraplayer.ui.navigation.InteractiveHighlight
import btm.m.auraplayer.update.ApkDownloadState
import btm.m.auraplayer.update.AppUpdateManager
import btm.m.auraplayer.update.InstallLaunchResult
import btm.m.auraplayer.update.UpdateDownloadCoordinator
import btm.m.auraplayer.update.UpdateInfo
import com.kyant.backdrop.backdrops.LayerBackdrop
import com.kyant.backdrop.backdrops.layerBackdrop
import com.kyant.backdrop.backdrops.rememberLayerBackdrop
import com.kyant.backdrop.drawBackdrop
import com.kyant.backdrop.effects.blur
import com.kyant.backdrop.effects.vibrancy
import com.kyant.backdrop.shadow.Shadow
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.withContext
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.HorizontalDivider
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.shader.isRuntimeShaderSupported
import top.yukonga.miuix.kmp.theme.MiuixTheme

private sealed interface UpdateState {
    data object Checking : UpdateState
    data class Error(val message: String) : UpdateState
    data class Ready(
        val info: UpdateInfo,
        val note: String?,
        val noteFailed: Boolean = false,
    ) : UpdateState
}

@Composable
internal fun UpdateAvailableDialog(
    show: Boolean,
    currentVersion: String,
    latestVersion: String,
    onDismiss: () -> Unit,
    onViewUpdate: () -> Unit,
) {
    WindowDialog(
        show = show,
        title = tr("update_available_title", "检测到新版本"),
        titleTextAlign = TextAlign.Start,
        onDismissRequest = onDismiss,
    ) {
        Column(Modifier.fillMaxWidth()) {
            Text(
                text = "${tr("update_current_version", "当前版本")}：$currentVersion",
                style = MiuixTheme.textStyles.body2,
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
            )
            Text(
                text = "${tr("update_latest_version", "最新版本")}：$latestVersion",
                style = MiuixTheme.textStyles.body2,
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                modifier = Modifier.padding(top = 4.dp),
            )
            Spacer(Modifier.height(20.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                GlassDialogButton(onDismiss, Modifier.weight(1f)) {
                    Text(tr("cancel", "取消"))
                }
                GlassDialogButton(
                    onClick = onViewUpdate,
                    modifier = Modifier.weight(1f),
                    colors = ButtonDefaults.buttonColorsPrimary(),
                ) {
                    Text(tr("update_view_action", "查看更新"))
                }
            }
        }
    }
}

@Composable
fun SoftwareUpdatePage(
    padding: PaddingValues,
    open: (String) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val backdrop = LocalToolbarBackdrop.current
    var state by remember { mutableStateOf<UpdateState>(UpdateState.Checking) }
    var downloadState by remember { mutableStateOf<ApkDownloadState>(ApkDownloadState.Idle) }
    var rootAvailable by remember { mutableStateOf(false) }
    var installing by remember { mutableStateOf(false) }
    var installPermissionMissing by remember { mutableStateOf(false) }
    val installPreferences = remember { context.getSharedPreferences("software_update", Context.MODE_PRIVATE) }
    var installMode by remember { mutableStateOf(installPreferences.getString("install_mode", "manual") ?: "manual") }
    var checkJob by remember { mutableStateOf<Job?>(null) }
    val updateInfo = (state as? UpdateState.Ready)?.info
    val hasUpdate = updateInfo?.versionCode?.let { it > BuildConfig.VERSION_CODE.toLong() } == true
    val useThemePrimary = LocalAuraColorStyle.current.isDynamicEnabled ||
        LocalAuraColorStyle.current.usesMobileRockGrayTheme() ||
        LocalAppUiStyle.current != AppUiStyle.HYPER ||
        LocalAuraOklabScheme.current != null
    val downloadCoordinator = remember(updateInfo?.apkUrl) {
        updateInfo?.let { info ->
            UpdateDownloadCoordinator(
                context = context,
                info = info,
                scope = scope,
                notificationDescription = tr("update_downloading_description", "下载更新"),
            ) { downloadState = it }
        }
    }

    fun checkUpdate() {
        checkJob?.cancel()
        state = UpdateState.Checking
        downloadCoordinator?.cancel()
        installPermissionMissing = false
        checkJob = scope.launch {
            val fetched = withContext(Dispatchers.IO) {
                runCatching { AppUpdateManager.fetchUpdateInfo() }
            }
            fetched.onSuccess { info ->
                Log.i("ClioUpdate", "update.json via ${info.feedSource}")
                state = UpdateState.Ready(info, null)
                val note = withContext(Dispatchers.IO) {
                    AppUpdateManager.fetchReleaseNote(info.releaseNoteUrl)
                }
                val current = state
                if (current is UpdateState.Ready && current.info.apkUrl == info.apkUrl) {
                    state = current.copy(note = note, noteFailed = note == null)
                }
            }.onFailure { error ->
                Log.w(
                    "ClioUpdate",
                    "Update check failed for ${BuildConfig.CLIO_UPDATE_FEED_URL}",
                    error,
                )
                state = if (error is btm.m.auraplayer.update.UpdateSourceException) {
                    UpdateState.Error(
                        tr(
                            "update_network_unreachable",
                            "无法连接 GitHub（直连与镜像均失败），请检查网络后重试",
                        ),
                    )
                } else {
                    UpdateState.Error(tr("update_unavailable", "暂时无法获取更新信息"))
                }
            }
        }
    }

    LaunchedEffect(Unit) {
        checkUpdate()
    }
    LaunchedEffect(Unit) {
        while (true) {
            rootAvailable = withContext(Dispatchers.IO) { AppUpdateManager.hasRootAccess() }
            delay(10_000)
        }
    }
    LaunchedEffect(rootAvailable) {
        if (rootAvailable) {
            installMode = installPreferences.getString("install_mode", "manual") ?: "manual"
        }
    }
    // 把下载状态变化记录到 logcat，便于用时间戳验证「点击 → UI 变化」的真实延迟。
    LaunchedEffect(downloadState) {
        when (val download = downloadState) {
            is ApkDownloadState.Preparing -> Log.i(
                "ClioUpdate",
                "UI render Preparing source=${download.source} waited=${download.elapsedSeconds}s " +
                    "at=${SystemClock.elapsedRealtime()}",
            )
            is ApkDownloadState.Switching -> Log.i(
                "ClioUpdate",
                "UI render Switching next=${download.nextSource} at=${SystemClock.elapsedRealtime()}",
            )
            is ApkDownloadState.Completed -> Log.i(
                "ClioUpdate",
                "UI render Completed source=${download.source} at=${SystemClock.elapsedRealtime()}",
            )
            is ApkDownloadState.Failed -> Log.i(
                "ClioUpdate",
                "UI render Failed attempted=${download.attempted} at=${SystemClock.elapsedRealtime()}",
            )
            is ApkDownloadState.Downloading, ApkDownloadState.Idle -> Unit
        }
    }

    fun startDownload() {
        Log.i(
            "ClioUpdate",
            "Download button clicked state=$downloadState at=${SystemClock.elapsedRealtime()}",
        )
        updateInfo ?: return
        when (val current = downloadState) {
            is ApkDownloadState.Completed -> {
                if (installMode == "silent" && rootAvailable) {
                    installing = true
                    scope.launch {
                        val success = withContext(Dispatchers.IO) {
                            AppUpdateManager.installApkSilently(current.file.absolutePath)
                        }
                        installing = false
                        Toast.makeText(
                            context,
                            if (success) {
                                tr("update_installed_ok", "安装完成")
                            } else {
                                tr("update_silent_install_failed", "静默安装失败，请改用手动安装")
                            },
                            Toast.LENGTH_SHORT,
                        ).show()
                    }
                    return
                }
                when (val result = AppUpdateManager.launchInstaller(context, current.file)) {
                    InstallLaunchResult.PermissionRequired -> {
                        installPermissionMissing = true
                        AppUpdateManager.openInstallPermissionSettings(context)
                        Toast.makeText(
                            context,
                            tr(
                                "update_install_permission_required",
                                "请允许 Clio Player 安装未知应用后重试",
                            ),
                            Toast.LENGTH_LONG,
                        ).show()
                    }
                    is InstallLaunchResult.Failed -> {
                        Toast.makeText(context, result.message, Toast.LENGTH_LONG).show()
                    }
                    InstallLaunchResult.Launched -> installPermissionMissing = false
                }
                return
            }
            is ApkDownloadState.Preparing,
            is ApkDownloadState.Downloading,
            is ApkDownloadState.Switching,
            -> {
                downloadCoordinator?.cancel()
                Toast.makeText(
                    context,
                    tr("update_download_cancelled", "已取消下载"),
                    Toast.LENGTH_SHORT,
                ).show()
                return
            }
            else -> Unit
        }
        installPermissionMissing = false
        // start() 会在当前线程同步发出 Preparing，再启动协程；不要改成在协程里发首个状态。
        downloadCoordinator?.start()
    }

    LazyColumn(
        pageContentModifier(),
        contentPadding = padding,
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            SeamlessCard(Modifier.fillMaxWidth(), cornerRadius = 22.5.dp, insideMargin = PaddingValues(0.dp)) {
                GlassDropdownPreference(
                    title = tr("update_install_mode", "安装方式"),
                    items = listOf(
                        tr("update_install_manual", "手动安装"),
                        tr("update_install_silent", "静默安装"),
                    ),
                    selectedIndex = if (installMode == "silent" && rootAvailable) 1 else 0,
                    enabled = rootAvailable,
                    backdrop = backdrop,
                ) { index ->
                    installMode = if (index == 1) "silent" else "manual"
                    installPreferences.edit().putString("install_mode", installMode).apply()
                }
            }
        }
        item {
            SeamlessCard(
                Modifier.fillMaxWidth(),
                cornerRadius = 22.5.dp,
                insideMargin = PaddingValues(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 11.4.dp),
            ) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            "Clio Player v${if (hasUpdate) updateInfo?.versionName else BuildConfig.VERSION_NAME}",
                            style = MiuixTheme.textStyles.body1.copy(fontSize = MiuixTheme.textStyles.body1.fontSize * 1.2f),
                            fontWeight = FontWeight.Bold,
                        )
                        Text(
                            when (state) {
                                UpdateState.Checking -> tr("update_checking", "检查更新中")
                                is UpdateState.Error -> tr("update_check_failed", "检查更新失败")
                                is UpdateState.Ready -> if (hasUpdate) {
                                    "${tr("update_available_title", "检测到新版本")} · ${AppUpdateManager.formatApkSize(updateInfo?.apkSize ?: 0L)}"
                                } else {
                                    tr("update_latest_already", "已是最新版本")
                                }
                            },
                            style = MiuixTheme.textStyles.body2.copy(fontSize = MiuixTheme.textStyles.body2.fontSize * 1.2f),
                            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                        )
                    }
                }
                when (val current = state) {
                    UpdateState.Checking -> Column {
                        Text(
                            tr("update_checking_dots", "检查更新中......"),
                            color = MiuixTheme.colorScheme.onSurfaceVariantSummary.copy(alpha = .6f),
                            modifier = Modifier.padding(top = 18.dp),
                        )
                        Text(
                            tr(
                                "update_checking_hint",
                                "直连失败会自动切换镜像，通常几秒内完成",
                            ),
                            style = MiuixTheme.textStyles.body2,
                            color = MiuixTheme.colorScheme.onSurfaceVariantSummary.copy(alpha = .6f),
                            modifier = Modifier.padding(top = 6.dp),
                        )
                    }
                    is UpdateState.Error -> Column {
                        Text(
                            current.message,
                            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                            modifier = Modifier.padding(top = 18.dp),
                        )
                        Text(
                            tr("update_retry", "重试"),
                            color = if (useThemePrimary) MiuixTheme.colorScheme.primary else Color(0xFF1976D2),
                            style = MiuixTheme.textStyles.body1,
                            modifier = Modifier
                                .padding(top = 8.dp)
                                .clickable { checkUpdate() },
                        )
                    }
                    is UpdateState.Ready -> {
                        Text(
                            when {
                                current.note != null ->
                                    AppUpdateManager.stripMarkdown(current.note).lines().take(6).joinToString("\n")
                                current.noteFailed -> tr("update_note_failed", "更新说明获取失败")
                                else -> tr("update_note_loading", "更新说明加载中…")
                            },
                            style = MiuixTheme.textStyles.body2,
                            color = if (current.note == null) {
                                MiuixTheme.colorScheme.onSurfaceVariantSummary.copy(alpha = .6f)
                            } else {
                                Color.Unspecified
                            },
                            modifier = Modifier.padding(top = 18.dp, bottom = 0.dp),
                        )
                        Text(
                            tr("update_learn_more", "了解更多..."),
                            color = if (useThemePrimary) MiuixTheme.colorScheme.primary else Color(0xFF1976D2),
                            style = MiuixTheme.textStyles.body1,
                            modifier = Modifier
                                .padding(top = 8.dp)
                                .clickable { open("update_log") },
                        )
                        if (hasUpdate) {
                            val statusLine = when (val download = downloadState) {
                                is ApkDownloadState.Preparing -> buildString {
                                    append(tr("update_download_connecting", "正在连接"))
                                    append(' ')
                                    append(download.source)
                                    append(" … ")
                                    append(tr("update_download_waited", "已等待"))
                                    append(' ')
                                    append(download.elapsedSeconds)
                                    append('s')
                                    append("（")
                                    append(download.attempt)
                                    append('/')
                                    append(download.totalSources)
                                    append('）')
                                }
                                is ApkDownloadState.Switching ->
                                    "${tr("update_download_switching", "当前源无响应，正在切换下载源")} · ${download.nextSource}（${download.attempt}/${download.totalSources}）"
                                is ApkDownloadState.Downloading -> if (download.bytes == 0L) {
                                    "${tr("update_download_connecting", "正在连接")} ${download.source}（${download.attempt}/${download.totalSources}）"
                                } else {
                                    buildString {
                                        append(tr("update_download_source", "下载源"))
                                        append(": ")
                                        append(download.source)
                                        append(" · ")
                                        append(AppUpdateManager.formatApkSize(download.bytes))
                                        if (download.total > 0L) {
                                            append(" / ")
                                            append(AppUpdateManager.formatApkSize(download.total))
                                        }
                                    }
                                }
                                is ApkDownloadState.Failed ->
                                    tr("update_download_all_failed", "直连与镜像均下载失败，请检查网络后重试")
                                is ApkDownloadState.Completed ->
                                    "${tr("update_download_done", "下载完成")} · ${download.source}"
                                ApkDownloadState.Idle -> ""
                            }
                            if (statusLine.isNotEmpty()) {
                                Text(
                                    statusLine,
                                    style = MiuixTheme.textStyles.body2,
                                    color = if (downloadState is ApkDownloadState.Failed) {
                                        MiuixTheme.colorScheme.error
                                    } else {
                                        MiuixTheme.colorScheme.onSurfaceVariantSummary
                                    },
                                    modifier = Modifier.padding(top = 14.dp),
                                )
                            }
                            if (installPermissionMissing) {
                                Text(
                                    tr(
                                        "update_install_permission_required",
                                        "需要允许 Clio Player 安装未知应用",
                                    ),
                                    style = MiuixTheme.textStyles.body2,
                                    color = MiuixTheme.colorScheme.error,
                                    modifier = Modifier.padding(top = 10.dp),
                                )
                                Text(
                                    tr("update_install_open_settings", "打开设置"),
                                    color = if (useThemePrimary) MiuixTheme.colorScheme.primary else Color(0xFF1976D2),
                                    style = MiuixTheme.textStyles.body1,
                                    modifier = Modifier
                                        .padding(top = 6.dp)
                                        .clickable { AppUpdateManager.openInstallPermissionSettings(context) },
                                )
                            }
                            HorizontalDivider(modifier = Modifier.padding(top = 14.dp, bottom = 12.dp))
                            val buttonBackdrop = rememberLayerBackdrop()
                            Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                                Box(
                                    Modifier
                                        .matchParentSize()
                                        .layerBackdrop(buttonBackdrop)
                                        .background(MiuixTheme.colorScheme.surfaceContainer.copy(alpha = .12f)),
                                )
                                UpdateToolbarButton(
                                    onClick = ::startDownload,
                                    text = if (installing) {
                                        tr("update_installing", "安装中")
                                    } else {
                                        when (val download = downloadState) {
                                            is ApkDownloadState.Completed -> tr("update_install_now", "立即安装")
                                            is ApkDownloadState.Preparing ->
                                                tr("update_download_preparing_button", "准备下载…")
                                            is ApkDownloadState.Switching ->
                                                tr("update_download_switching_button", "切换下载源…")
                                            is ApkDownloadState.Downloading -> buildString {
                                                append(tr("update_downloading", "下载中"))
                                                download.percent?.let { append(" $it%") }
                                                val speed = AppUpdateManager.formatDownloadSpeed(download.bytesPerSecond)
                                                if (speed.isNotEmpty()) append(" · $speed")
                                            }
                                            is ApkDownloadState.Failed ->
                                                tr("update_download_retry", "重试下载")
                                            else -> tr("update_download_now", "立即下载")
                                        }
                                    },
                                    primary = true,
                                    enabled = !installing,
                                    modifier = Modifier.fillMaxWidth(),
                                    backdrop = buttonBackdrop,
                                )
                            }
                        }
                    }
                }
            }
        }
    }

}

private sealed interface UpdateNoteState {
    data object Loading : UpdateNoteState
    data object Error : UpdateNoteState
    data class Ready(val note: String) : UpdateNoteState
}

@Composable
fun UpdateLogPage(padding: PaddingValues) {
    var state by remember { mutableStateOf<UpdateNoteState>(UpdateNoteState.Loading) }
    var attempt by remember { mutableIntStateOf(0) }
    LaunchedEffect(attempt) {
        state = UpdateNoteState.Loading
        // 阻塞式 HTTP 不吃协程取消，必须把请求放到独立线程，只让 await 受 20s 上限约束；
        // 否则网络/DNS 卡住时 withTimeoutOrNull 也无法按时返回，页面会一直转圈。
        val result = CompletableDeferred<String?>()
        Thread({
            result.complete(
                runCatching {
                    val info = AppUpdateManager.lastUpdateInfo ?: AppUpdateManager.fetchUpdateInfo()
                    AppUpdateManager.fetchReleaseNote(info.releaseNoteUrl)
                }.getOrNull(),
            )
        }, "clio-update-note").apply { isDaemon = true }.start()
        val loaded = withTimeoutOrNull(20_000) { result.await() }
        state = if (loaded.isNullOrBlank()) UpdateNoteState.Error else UpdateNoteState.Ready(loaded)
    }
    LazyColumn(
        pageContentModifier(),
        contentPadding = padding,
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            SeamlessCard(Modifier.fillMaxWidth(), cornerRadius = 22.5.dp, insideMargin = PaddingValues(16.dp)) {
                when (val current = state) {
                    UpdateNoteState.Loading -> Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text(
                            tr("update_note_loading", "更新说明加载中…"),
                            style = MiuixTheme.textStyles.body2,
                            color = MiuixTheme.colorScheme.onSurfaceVariantSummary.copy(alpha = .6f),
                        )
                        listOf(1f, .92f, .96f, .6f).forEach { fraction ->
                            Box(
                                Modifier
                                    .fillMaxWidth(fraction)
                                    .height(14.dp)
                                    .clip(RoundedCornerShape(7.dp))
                                    .background(MiuixTheme.colorScheme.onSurfaceVariantSummary.copy(alpha = .10f)),
                            )
                        }
                    }
                    UpdateNoteState.Error -> Column {
                        Text(
                            tr("update_note_failed", "更新说明获取失败") +
                                "（" + tr("update_network_short", "直连与镜像均不可用") + "）",
                            style = MiuixTheme.textStyles.body2,
                            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                        )
                        Text(
                            tr("update_retry", "重试"),
                            style = MiuixTheme.textStyles.body1,
                            color = MiuixTheme.colorScheme.primary,
                            modifier = Modifier
                                .padding(top = 12.dp)
                                .clickable { attempt += 1 },
                        )
                    }
                    is UpdateNoteState.Ready -> Text(
                        markdownAnnotatedString(current.note),
                        style = MiuixTheme.textStyles.body2,
                    )
                }
            }
        }
    }
}

@Composable
internal fun UpdateToolbarButton(
    onClick: () -> Unit,
    text: String,
    modifier: Modifier = Modifier,
    primary: Boolean = false,
    enabled: Boolean = true,
    backdrop: LayerBackdrop? = LocalToolbarBackdrop.current as? LayerBackdrop,
    shape: Shape = RoundedCornerShape(50.dp),
    surfaceColor: Color? = null,
    primaryContentColor: Color? = null,
    blurRadius: Dp = TOOLBAR_GLASS_BLUR_RADIUS,
    leadingIcon: (@Composable () -> Unit)? = null,
    allowDrag: Boolean = true,
) {
    val animationScope = rememberCoroutineScope()
    val drag = remember(animationScope) {
        DampedDragAnimation(
            animationScope = animationScope,
            initialValue = 0f,
            valueRange = -1f..1f,
            visibilityThreshold = .001f,
            initialScale = 1f,
            pressedScale = 1.035f,
            onDragStopped = { animateToValue(0f) },
            onDrag = { size, amount ->
                updateValue((targetValue + amount.x / size.width.coerceAtLeast(1)).coerceIn(-1f, 1f))
            },
        )
    }
    val highlight = remember(animationScope) {
        InteractiveHighlight(animationScope) { size, offset ->
            Offset(offset.x.coerceIn(0f, size.width), offset.y.coerceIn(0f, size.height))
        }
    }
    val colorStyle = LocalAuraColorStyle.current
    val useThemePrimary = colorStyle.isDynamicEnabled ||
        colorStyle.usesMobileRockGrayTheme() ||
        LocalAppUiStyle.current != AppUiStyle.HYPER ||
        LocalAuraOklabScheme.current != null
    val tint = surfaceColor ?: if (primary) {
        (if (useThemePrimary) MiuixTheme.colorScheme.primary else Color(0xFF0088FF)).copy(alpha = .92f)
    } else {
        MiuixTheme.colorScheme.surfaceContainer.copy(alpha = .82f)
    }
    val advancedMaterial = LocalAdvancedMaterialEnabled.current && isRuntimeShaderSupported()
    Box(
        modifier
            .height(48.dp)
            .then(if (enabled) highlight.gestureModifier else Modifier)
            .then(if (enabled && allowDrag) drag.modifier else Modifier)
            .clip(shape)
            .then(
                if (backdrop != null && advancedMaterial) {
                    Modifier.drawBackdrop(
                        backdrop = backdrop,
                        shape = { shape },
                        effects = {
                            vibrancy()
                            if (blurRadius > 0.dp) blur(blurRadius.toPx())
                            toolbarGlassLens(drag.pressProgress)
                        },
                        highlight = { toolbarGlassHighlight(drag.pressProgress) },
                        shadow = { Shadow.Default.copy(radius = 5.dp, color = Color.Black, alpha = .24f) },
                        innerShadow = null,
                        onDrawSurface = { drawRoundRect(tint) },
                    )
                } else {
                    Modifier.background(tint)
                },
            )
            .graphicsLayer {
                alpha = if (enabled) 1f else .42f
                scaleX = drag.scaleX
                scaleY = drag.scaleY
                translationX = drag.value * 4.dp.toPx()
            }
            .then(if (enabled) highlight.modifier else Modifier)
            .clickable(enabled = enabled, interactionSource = null, indication = null, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center) {
            leadingIcon?.let {
                it()
                Spacer(Modifier.width(9.dp))
            }
            Text(
                text,
                color = if (primary) {
                    primaryContentColor ?: if (useThemePrimary) MiuixTheme.colorScheme.onPrimary else Color.White
                } else {
                    MiuixTheme.colorScheme.onSurface
                },
                style = MiuixTheme.textStyles.body1,
                fontWeight = FontWeight.Bold,
            )
        }
    }
}

private fun markdownAnnotatedString(markdown: String): AnnotatedString = buildAnnotatedString {
    markdown.lines().forEachIndexed { index, line ->
        val heading = Regex("^\\s*#{1,6}\\s+(.*)$").find(line)
        val content = heading?.groupValues?.get(1) ?: line
        val headingStyle = if (heading != null) {
            SpanStyle(fontWeight = FontWeight.Bold, fontSize = 18.sp)
        } else {
            SpanStyle()
        }
        withStyle(headingStyle) {
            var cursor = 0
            Regex("(\\*\\*|__)(.+?)\\1|`(.+?)`|\\[([^]]+)]\\(([^)]+)\\)").findAll(content).forEach { match ->
                append(content.substring(cursor, match.range.first))
                when {
                    match.groupValues[2].isNotEmpty() -> {
                        withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { append(match.groupValues[2]) }
                    }
                    match.groupValues[3].isNotEmpty() -> {
                        withStyle(SpanStyle(fontFamily = FontFamily.Monospace)) { append(match.groupValues[3]) }
                    }
                    else -> append(match.groupValues[4])
                }
                cursor = match.range.last + 1
            }
            append(content.substring(cursor))
        }
        if (index < markdown.lines().lastIndex) append("\n")
    }
}
