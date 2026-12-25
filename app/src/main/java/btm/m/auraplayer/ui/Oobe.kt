// SPDX-License-Identifier: AGPL-3.0-or-later
package btm.m.auraplayer.ui

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.BackEventCompat
import androidx.activity.compose.PredictiveBackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.EnterExitState
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import btm.m.auraplayer.AuraViewModel
import btm.m.auraplayer.BuildConfig
import btm.m.auraplayer.MainActivity
import btm.m.auraplayer.ui.navigation.DampedDragAnimation
import btm.m.auraplayer.ui.navigation.InteractiveHighlight
import com.kyant.backdrop.backdrops.LayerBackdrop
import com.kyant.backdrop.backdrops.layerBackdrop
import com.kyant.backdrop.backdrops.rememberLayerBackdrop
import com.kyant.backdrop.drawBackdrop
import com.kyant.backdrop.effects.blur
import com.kyant.backdrop.effects.vibrancy
import com.kyant.backdrop.shadow.Shadow
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import top.yukonga.miuix.kmp.basic.Scaffold
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.extended.ChevronBackward
import top.yukonga.miuix.kmp.icon.extended.ChevronForward
import top.yukonga.miuix.kmp.icon.extended.Close
import top.yukonga.miuix.kmp.shader.isRuntimeShaderSupported
import top.yukonga.miuix.kmp.theme.MiuixTheme
import kotlin.math.abs

private const val OOBE_PREDICTIVE_BACK_MAX_PROGRESS = .8f

private enum class OobePage { WELCOME, PREPARATION, AGREEMENTS, COMPLETE }
private enum class OobeLegalPage { AGREEMENT, DISCLAIMER, PRIVACY }
private data class OobeDestination(val page: OobePage, val legalPage: OobeLegalPage? = null)

private enum class OobeStatusState { OK, ACTION, ERROR }

@Composable
internal fun OobeFlow(
    model: AuraViewModel,
    onFinished: () -> Unit,
) {
    val context = LocalContext.current
    val isDark = MiuixTheme.colorScheme.background.luminance() < .5f
    val background = if (isDark) Color.Black else MiuixTheme.colorScheme.surface
    val advancedMaterial = LocalAdvancedMaterialEnabled.current

    SideEffect {
        val activity = context as? MainActivity ?: return@SideEffect
        WindowCompat.getInsetsController(activity.window, activity.window.decorView).apply {
            isAppearanceLightStatusBars = !isDark
            isAppearanceLightNavigationBars = !isDark
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }
        activity.window.statusBarColor = android.graphics.Color.TRANSPARENT
        activity.window.navigationBarColor = android.graphics.Color.TRANSPARENT
        activity.window.isStatusBarContrastEnforced = false
    }

    var page by rememberSaveable { mutableStateOf(OobePage.WELCOME) }
    var completionVisit by remember { mutableIntStateOf(0) }
    var legalPage by remember { mutableStateOf<OobeLegalPage?>(null) }
    var agreementsAccepted by rememberSaveable { mutableStateOf(false) }
    var navigatingForward by remember { mutableStateOf(true) }
    var predictiveHandoffDestination by remember { mutableStateOf<OobeDestination?>(null) }

    val go: (OobePage) -> Unit = { next ->
        if (next == OobePage.COMPLETE && page != OobePage.COMPLETE) completionVisit++
        navigatingForward = next.ordinal >= page.ordinal
        predictiveHandoffDestination = null
        page = next
    }
    val canNavigateBack = page != OobePage.WELCOME || legalPage != null
    val navigateBack: () -> Unit = {
        navigatingForward = false
        if (legalPage != null) legalPage = null else go(OobePage.entries[page.ordinal - 1])
    }

    val renderDestination: @Composable (OobeDestination) -> Unit = { destination ->
        destination.legalPage?.let { legal ->
            OobeLegalDocumentPage(legal) {
                navigatingForward = false
                predictiveHandoffDestination = null
                legalPage = null
            }
        } ?: when (destination.page) {
            OobePage.WELCOME -> OobeWelcomePage { go(OobePage.PREPARATION) }
            OobePage.PREPARATION -> OobePreparationPage(
                model = model,
                back = { go(OobePage.WELCOME) },
                next = { go(OobePage.AGREEMENTS) },
            )
            OobePage.AGREEMENTS -> OobeAgreementsPage(
                accepted = agreementsAccepted,
                back = { go(OobePage.PREPARATION) },
                open = {
                    navigatingForward = true
                    predictiveHandoffDestination = null
                    legalPage = it
                },
                toggleAcceptance = { agreementsAccepted = !agreementsAccepted },
                next = { go(OobePage.COMPLETE) },
            )
            OobePage.COMPLETE -> OobeCompletePage(
                confettiKey = completionVisit,
                back = { go(OobePage.AGREEMENTS) },
                finish = onFinished,
            )
        }
    }

    val currentDestination = OobeDestination(page, legalPage)
    val predictiveProgress = remember { Animatable(0f) }
    val predictivePreviewBlur = remember { Animatable(14f) }
    var predictivePreview by remember { mutableStateOf<OobeDestination?>(null) }
    var predictiveSwipeEdge by remember { mutableIntStateOf(BackEventCompat.EDGE_LEFT) }
    var predictiveGestureActive by remember { mutableStateOf(false) }

    PredictiveBackHandler(enabled = canNavigateBack) { events ->
        predictivePreviewBlur.snapTo(14f)
        predictivePreview = if (legalPage != null) {
            OobeDestination(page)
        } else {
            OobeDestination(OobePage.entries[page.ordinal - 1])
        }
        predictiveGestureActive = true
        try {
            events.collect { event ->
                predictiveSwipeEdge = event.swipeEdge
                predictiveProgress.snapTo(
                    event.progress.coerceAtMost(OOBE_PREDICTIVE_BACK_MAX_PROGRESS),
                )
                predictivePreviewBlur.snapTo(
                    14f - 10f *
                        (predictiveProgress.value / OOBE_PREDICTIVE_BACK_MAX_PROGRESS).coerceIn(0f, 1f),
                )
            }
            val completionDuration = ((1f - predictiveProgress.value) * 240f).toInt().coerceAtLeast(1)
            coroutineScope {
                launch {
                    predictiveProgress.animateTo(
                        1f,
                        tween(completionDuration, easing = FastOutSlowInEasing),
                    )
                }
                launch {
                    predictivePreviewBlur.animateTo(
                        0f,
                        tween(300, easing = FastOutSlowInEasing),
                    )
                }
            }
            val handoffDestination = predictivePreview
            navigateBack()
            predictiveHandoffDestination = handoffDestination
            withFrameNanos { }
        } catch (_: CancellationException) {
            predictiveProgress.animateTo(0f, tween(180, easing = FastOutSlowInEasing))
        } finally {
            predictiveGestureActive = false
            predictivePreview = null
            predictiveProgress.snapTo(0f)
            predictivePreviewBlur.snapTo(14f)
        }
    }

    Box(Modifier.fillMaxSize().background(background)) {
        val progress = predictiveProgress.value.coerceIn(0f, 1f)
        val swipeDirection = if (predictiveSwipeEdge == BackEventCompat.EDGE_LEFT) 1f else -1f
        if (predictiveGestureActive) {
            predictivePreview?.let { preview ->
                val previewBlur = if (advancedMaterial) predictivePreviewBlur.value else 0f
                Box(
                    Modifier
                        .fillMaxSize()
                        .graphicsLayer {
                            translationX = -swipeDirection * size.width * (1f - progress) / 7f
                            scaleX = .975f + .025f * progress
                            scaleY = scaleX
                            alpha = progress
                        }
                        .then(if (previewBlur > 0.1f) Modifier.blur(previewBlur.dp) else Modifier),
                ) {
                    renderDestination(preview)
                }
            }
        }
        Box(
            Modifier.fillMaxSize().graphicsLayer {
                translationX = swipeDirection * size.width * progress / 3f
                scaleX = 1f - .025f * progress
                scaleY = scaleX
                alpha = 1f - progress
            },
        ) {
            AnimatedContent(
                targetState = currentDestination,
                transitionSpec = {
                    if (predictiveHandoffDestination == targetState) {
                        EnterTransition.None togetherWith ExitTransition.None
                    } else {
                        val forward = when {
                            targetState.legalPage != null && initialState.legalPage == null -> true
                            targetState.legalPage == null && initialState.legalPage != null -> false
                            else -> targetState.page.ordinal >= initialState.page.ordinal
                        }
                        if (forward) {
                            (slideInHorizontally(
                                animationSpec = tween(560, easing = FastOutSlowInEasing),
                                initialOffsetX = { it / 7 },
                            ) + fadeIn(tween(420)) + scaleIn(
                                animationSpec = tween(560, easing = FastOutSlowInEasing),
                                initialScale = .985f,
                            )) togetherWith (slideOutHorizontally(
                                animationSpec = tween(460, easing = FastOutSlowInEasing),
                                targetOffsetX = { -it / 3 },
                            ) + fadeOut(tween(360)) + scaleOut(
                                animationSpec = tween(460, easing = FastOutSlowInEasing),
                                targetScale = .975f,
                            ))
                        } else {
                            (slideInHorizontally(
                                animationSpec = tween(520, easing = FastOutSlowInEasing),
                                initialOffsetX = { -it / 3 },
                            ) + fadeIn(tween(380)) + scaleIn(
                                animationSpec = tween(520, easing = FastOutSlowInEasing),
                                initialScale = .975f,
                            )) togetherWith (slideOutHorizontally(
                                animationSpec = tween(420, easing = FastOutSlowInEasing),
                                targetOffsetX = { it / 7 },
                            ) + fadeOut(tween(320)) + scaleOut(
                                animationSpec = tween(420, easing = FastOutSlowInEasing),
                                targetScale = .985f,
                            ))
                        }
                    }
                },
                label = "oobeNavigation",
                modifier = Modifier.fillMaxSize().background(background),
            ) { destination ->
                val navigationBlurRadius by transition.animateFloat(
                    transitionSpec = { tween(520, easing = FastOutSlowInEasing) },
                    label = "oobeNavigationBlur",
                ) { state ->
                    if (!advancedMaterial) 0f
                    else if (navigatingForward) {
                        if (state == EnterExitState.PostExit) 12f else 0f
                    } else {
                        if (state == EnterExitState.PreEnter) 12f else 0f
                    }
                }
                val appliedBlur = if (destination == predictiveHandoffDestination) 0f else navigationBlurRadius
                Box(
                    Modifier
                        .fillMaxSize()
                        .then(if (appliedBlur > 0.1f) Modifier.blur(appliedBlur.dp) else Modifier),
                ) {
                    renderDestination(destination)
                }
            }
        }
    }
}

@Composable
private fun OobeFrame(
    back: (() -> Unit)? = null,
    title: String? = null,
    bottom: (@Composable () -> Unit)? = null,
    backgroundBackdrop: LayerBackdrop? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val background = if (MiuixTheme.colorScheme.background.luminance() < .5f) Color.Black else MiuixTheme.colorScheme.surface
    Scaffold(containerColor = background) { padding ->
        Box(Modifier.fillMaxSize().padding(padding)) {
            Box(
                Modifier
                    .fillMaxSize()
                    .background(background)
                    .then(if (backgroundBackdrop != null) Modifier.layerBackdrop(backgroundBackdrop) else Modifier),
            )
            Column(
                Modifier
                    .fillMaxSize()
                    .windowInsetsPadding(WindowInsets.safeDrawing)
                    .padding(horizontal = 28.dp),
            ) {
                Row(Modifier.fillMaxWidth().height(76.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (back != null) {
                        Image(
                            MiuixIcons.Regular.ChevronBackward,
                            tr("返回", "返回"),
                            Modifier.size(38.dp).clickable(onClick = back),
                            colorFilter = ColorFilter.tint(MiuixTheme.colorScheme.onBackground),
                        )
                    }
                }
                if (title != null) {
                    Text(
                        title,
                        modifier = Modifier.fillMaxWidth().padding(top = 40.dp, bottom = 42.dp),
                        textAlign = TextAlign.Center,
                        fontSize = 36.sp,
                        fontWeight = FontWeight.Bold,
                    )
                }
                Column(Modifier.weight(1f).fillMaxWidth(), content = content)
                bottom?.let { Box(Modifier.fillMaxWidth().padding(bottom = 18.dp)) { it() } }
            }
        }
    }
}

@Composable
private fun OobeWelcomePage(next: () -> Unit) {
    val brandAccent = MiuixTheme.colorScheme.primary
    val onBrandAccent = MiuixTheme.colorScheme.onPrimary
    val backdrop = rememberLayerBackdrop()
    val animationScope = rememberCoroutineScope()
    val advancedMaterial = LocalAdvancedMaterialEnabled.current && isRuntimeShaderSupported()
    val drag = remember(animationScope) {
        DampedDragAnimation(
            animationScope = animationScope,
            initialValue = 0f,
            valueRange = -1f..1f,
            visibilityThreshold = .001f,
            initialScale = 1f,
            pressedScale = 1.08f,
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
    OobeFrame(backgroundBackdrop = backdrop) {
        Spacer(Modifier.weight(.37f))
        Text(tr("oobe_welcome", "欢迎使用"), fontSize = 36.sp, fontWeight = FontWeight.Bold)
        Text("Clio Player", color = brandAccent, fontSize = 39.sp, fontWeight = FontWeight.Bold)
        Text(
            tr("oobe_intro", "一款开源的\n本地与云端一体化\n高解析度音乐播放器"),
            modifier = Modifier.padding(top = 25.dp),
            fontSize = 27.sp,
            lineHeight = 38.sp,
            fontWeight = FontWeight.SemiBold,
        )
        Box(
            Modifier
                .padding(top = 40.dp)
                .size(65.dp)
                .then(highlight.gestureModifier)
                .then(drag.modifier)
                .clip(CircleShape)
                .then(
                    if (advancedMaterial) {
                        Modifier.drawBackdrop(
                            backdrop = backdrop,
                            shape = { CircleShape },
                            effects = {
                                vibrancy()
                                blur(TOOLBAR_GLASS_BLUR_RADIUS.toPx())
                                toolbarGlassLens(drag.pressProgress)
                            },
                            highlight = { toolbarGlassHighlight(drag.pressProgress) },
                            shadow = { Shadow.Default.copy(radius = 5.dp, color = Color.Black, alpha = .24f) },
                            innerShadow = null,
                            layerBlock = {
                                scaleX = drag.scaleX
                                scaleY = drag.scaleY
                                val velocity = abs(drag.velocity.coerceIn(-1f, 1f))
                                scaleX *= 1f + velocity * .12f
                                scaleY /= 1f + velocity * .08f
                                translationX = drag.value * 5.dp.toPx()
                            },
                            onDrawSurface = { drawCircle(brandAccent.copy(alpha = .92f)) },
                        )
                    } else {
                        Modifier
                            .graphicsLayer {
                                scaleX = drag.scaleX
                                scaleY = drag.scaleY
                                translationX = drag.value * 5.dp.toPx()
                            }
                            .background(brandAccent, CircleShape)
                    },
                )
                .then(highlight.modifier)
                .clickable(interactionSource = null, indication = null, onClick = next),
            contentAlignment = Alignment.Center,
        ) {
            Image(
                MiuixIcons.Regular.ChevronForward,
                tr("oobe_continue", "继续"),
                Modifier.size(34.dp),
                colorFilter = ColorFilter.tint(onBrandAccent),
            )
        }
        Spacer(Modifier.weight(.63f))
    }
}

@Composable
private fun OobePreparationPage(
    model: AuraViewModel,
    back: () -> Unit,
    next: () -> Unit,
) {
    val context = LocalContext.current
    val androidSupported = Build.VERSION.SDK_INT >= 33
    var audioGranted by remember { mutableStateOf(hasPermission(context, Manifest.permission.READ_MEDIA_AUDIO)) }
    var audioDeniedOnce by rememberSaveable { mutableStateOf(false) }
    var notifGranted by remember { mutableStateOf(hasPermission(context, Manifest.permission.POST_NOTIFICATIONS)) }
    var notifDeniedOnce by rememberSaveable { mutableStateOf(false) }
    val musicFolderPicker = rememberMusicFolderPicker(model)
    val selectedFolders = model.selectedFolders
    var folderPromptShown by rememberSaveable { mutableStateOf(false) }

    val audioLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        audioGranted = granted
        if (!granted) audioDeniedOnce = true
        if (granted) model.refreshLibrary()
    }
    val notifLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        notifGranted = granted
        if (!granted) notifDeniedOnce = true
    }
    val neteaseLoginLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode == android.app.Activity.RESULT_OK) {
            val cookie = result.data?.getStringExtra(OfficialLoginActivity.EXTRA_COOKIE).orEmpty()
            if (cookie.isNotBlank()) model.completeOfficialLogin(cookie)
        }
    }
    val qqLoginLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode == android.app.Activity.RESULT_OK) {
            val sessionCookie = result.data?.getStringExtra(OfficialLoginActivity.EXTRA_COOKIE).orEmpty()
            if (sessionCookie.isNotBlank()) model.completeQqOfficialLogin(sessionCookie)
        }
    }

    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        val nextAudio = hasPermission(context, Manifest.permission.READ_MEDIA_AUDIO)
        if (nextAudio && !audioGranted) model.refreshLibrary()
        audioGranted = nextAudio
        notifGranted = hasPermission(context, Manifest.permission.POST_NOTIFICATIONS)
    }

    // Walk straight from the audio permission into folder selection; the card
    // below stays available if this prompt is dismissed.
    LaunchedEffect(audioGranted, selectedFolders.isEmpty()) {
        if (audioGranted && selectedFolders.isEmpty() && !folderPromptShown) {
            folderPromptShown = true
            kotlinx.coroutines.delay(280)
            musicFolderPicker()
        }
    }

    val openAppSettings: () -> Unit = {
        runCatching {
            context.startActivity(
                Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${context.packageName}")),
            )
        }
    }

    AppPage(
        title = "",
        onBack = back,
        navigationIcon = { OobeBackButton(back) },
        compactTopBar = true,
        floatingToolbar = {
            Box(Modifier.fillMaxWidth().padding(horizontal = 24.dp)) {
                OobeButton(tr("oobe_continue", "继续"), androidSupported, next)
            }
        },
    ) { padding, _ ->
        LazyColumn(
            pageContentModifier(),
            contentPadding = oobeListPadding(padding, 104),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item { OobeSectionTitle(tr("oobe_preparation_title", "应用预备工作")) }
            item {
                OobeStatusCard(
                    title = tr("android_version", "Android 版本"),
                    summary = "${Build.VERSION.RELEASE} / API ${Build.VERSION.SDK_INT}",
                    status = if (androidSupported) OobeStatusState.OK else OobeStatusState.ERROR,
                )
            }
            item {
                OobeStatusCard(
                    title = tr("oobe_audio_permission_title", "本地音频读取权限"),
                    summary = if (audioGranted) {
                        tr("oobe_permission_granted", "已授权")
                    } else {
                        tr("oobe_audio_permission_summary", "点击授权以扫描并播放本地无损音乐（可稍后开启）")
                    },
                    status = if (audioGranted) OobeStatusState.OK else OobeStatusState.ACTION,
                    onClick = if (!audioGranted) {
                        {
                            if (audioDeniedOnce) openAppSettings()
                            else audioLauncher.launch(Manifest.permission.READ_MEDIA_AUDIO)
                        }
                    } else {
                        null
                    },
                )
            }
            item {
                OobeStatusCard(
                    title = tr("oobe_notification_permission_title", "媒体通知权限"),
                    summary = if (notifGranted) {
                        tr("oobe_permission_granted", "已授权")
                    } else {
                        tr("oobe_notification_permission_summary", "点击授权以显示播放控制与下载通知（可稍后开启）")
                    },
                    status = if (notifGranted) OobeStatusState.OK else OobeStatusState.ACTION,
                    onClick = if (!notifGranted) {
                        {
                            if (notifDeniedOnce) openAppSettings()
                            else notifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                        }
                    } else {
                        null
                    },
                )
            }
            item {
                OobeStatusCard(
                    title = tr("oobe_scan_folder_title", "音乐扫描文件夹"),
                    summary = if (selectedFolders.isEmpty()) {
                        tr("oobe_scan_folder_summary", "点击选择要扫描的音乐文件夹；本地音乐只显示这些目录中的歌曲")
                    } else {
                        tr("oobe_scan_folder_selected", "已选择 %d 个文件夹 · 点击可继续添加").format(selectedFolders.size)
                    },
                    status = if (selectedFolders.isEmpty()) OobeStatusState.ACTION else OobeStatusState.OK,
                    onClick = musicFolderPicker,
                )
            }
            item {
                val neteaseAccount = model.account
                val qqAccount = model.qqAccount
                SeamlessCard(Modifier.fillMaxWidth(), cornerRadius = 22.5.dp, insideMargin = PaddingValues(0.dp)) {
                    Preference(
                        title = tr("oobe_netease_login", "网易云音乐登录"),
                        summary = when {
                            model.cloudBusy -> tr("verifying_account", "正在验证账号…")
                            neteaseAccount != null -> tr("oobe_logged_in_as", "已登录：%s").format(neteaseAccount.nickname)
                            else -> tr("oobe_optional_login_summary", "可选，点击直接登录")
                        },
                    ) {
                        if (model.app.endpoint.isNotBlank()) model.useOfficialService()
                        neteaseLoginLauncher.launch(OfficialLoginActivity.createIntent(context, clearCookies = false))
                    }
                    Preference(
                        title = tr("oobe_qq_login", "QQ音乐登录"),
                        summary = when {
                            model.qqBusy -> tr("verifying_account", "正在验证账号…")
                            qqAccount != null -> tr("oobe_logged_in_as", "已登录：%s").format(qqAccount.nickname)
                            else -> tr("oobe_optional_login_summary", "可选，点击直接登录")
                        },
                    ) {
                        if (model.app.qqEndpoint.isNotBlank()) model.useQqOfficialService()
                        qqLoginLauncher.launch(OfficialLoginActivity.createIntent(context, clearCookies = false, provider = "qq"))
                    }
                }
            }
            item { OobeLanguageCard(model) }
        }
    }
}

private fun hasPermission(context: Context, permission: String): Boolean =
    ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED

@Composable
private fun OobeStatusCard(
    title: String,
    summary: String?,
    status: OobeStatusState,
    onClick: (() -> Unit)? = null,
) {
    val accent = MiuixTheme.colorScheme.primary
    SeamlessCard(
        Modifier
            .fillMaxWidth()
            .then(if (summary == null) Modifier.height(64.dp) else Modifier),
        cornerRadius = 22.5.dp,
        insideMargin = PaddingValues(0.dp),
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
                .then(if (summary == null) Modifier.height(64.dp).padding(horizontal = 18.dp) else Modifier.padding(18.dp)),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f).padding(end = 12.dp)) {
                Text(
                    title,
                    style = MiuixTheme.textStyles.body1,
                    fontWeight = FontWeight.Bold,
                )
                summary?.let {
                    Text(
                        it,
                        style = MiuixTheme.textStyles.body2,
                        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                        modifier = Modifier.padding(top = 3.dp),
                    )
                }
            }
            when (status) {
                OobeStatusState.OK -> Image(
                    OobeCheckIcon,
                    null,
                    Modifier.size(24.dp),
                    colorFilter = ColorFilter.tint(accent),
                )
                OobeStatusState.ACTION -> Image(
                    MiuixIcons.Regular.ChevronForward,
                    null,
                    Modifier.size(22.dp),
                    colorFilter = ColorFilter.tint(MiuixTheme.colorScheme.onSurfaceVariantSummary),
                )
                OobeStatusState.ERROR -> Image(
                    MiuixIcons.Regular.Close,
                    null,
                    Modifier.size(24.dp),
                    colorFilter = ColorFilter.tint(Color(0xFFE53935)),
                )
            }
        }
    }
}

@Composable
private fun OobeLanguageCard(model: AuraViewModel) {
    val current = model.settings.value.language
    val values = if (BuildConfig.CLIO_CAR_EDITION) listOf("zh", "en") else listOf("zh", "en", "ja")
    val labels = if (BuildConfig.CLIO_CAR_EDITION) {
        listOf(tr("chinese", "简体中文"), tr("english", "English"))
    } else {
        listOf(tr("chinese", "简体中文"), tr("english", "English"), "日本語")
    }
    val selected = values.indexOf(current).coerceAtLeast(0)
    SeamlessCard(Modifier.fillMaxWidth(), cornerRadius = 22.5.dp, insideMargin = PaddingValues(0.dp)) {
        GlassDropdownPreference(
            title = tr("select_language", "选择语言"),
            items = labels,
            selectedIndex = selected,
            backdrop = LocalToolbarBackdrop.current,
        ) { index ->
            val nextLang = values[index]
            model.updateSettings { it.copy(language = nextLang) }
            I18n.language = nextLang
        }
    }
}

@Composable
private fun OobeAgreementsPage(
    accepted: Boolean,
    back: () -> Unit,
    open: (OobeLegalPage) -> Unit,
    toggleAcceptance: () -> Unit,
    next: () -> Unit,
) {
    AppPage(
        title = "",
        onBack = back,
        navigationIcon = { OobeBackButton(back) },
        compactTopBar = true,
        floatingToolbar = {
            Box(Modifier.fillMaxWidth().padding(horizontal = 24.dp)) {
                OobeButton(tr("oobe_continue", "继续"), accepted, next)
            }
        },
    ) { padding, _ ->
        LazyColumn(
            pageContentModifier(),
            contentPadding = oobeListPadding(padding, 104),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item { OobeSectionTitle(tr("oobe_agreements_title", "协议与声明")) }
            item {
                SeamlessCard(Modifier.fillMaxWidth(), cornerRadius = 22.5.dp, insideMargin = PaddingValues(0.dp)) {
                    Preference(tr("user_agreement", "用户协议")) { open(OobeLegalPage.AGREEMENT) }
                    Preference(tr("disclaimer", "免责声明")) { open(OobeLegalPage.DISCLAIMER) }
                    Preference(tr("privacy", "隐私政策")) { open(OobeLegalPage.PRIVACY) }
                }
            }
            item {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(16.dp))
                        .clickable(onClick = toggleAcceptance)
                        .padding(horizontal = 8.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.Top,
                ) {
                    AuraCheckbox(
                        checked = accepted,
                        onCheckedChange = { toggleAcceptance() },
                    )
                    Text(
                        tr(
                            "oobe_agreement_checkbox",
                            "我已阅读并同意《用户协议》《免责声明》及《隐私政策》，了解 Clio Player 作为本地与第三方音乐播放器的使用范围与相关说明，自愿按上述条款使用本应用。",
                        ),
                        Modifier.padding(start = 12.dp),
                        style = MiuixTheme.textStyles.body2,
                        fontSize = 14.7.sp,
                        lineHeight = 21.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = MiuixTheme.colorScheme.onSurface,
                    )
                }
            }
        }
    }
}

@Composable
private fun OobeLegalDocumentPage(
    page: OobeLegalPage,
    back: () -> Unit,
) {
    val context = LocalContext.current
    val lang = when (I18n.language) {
        "en" -> "en"
        "ja" -> "ja"
        else -> "zh"
    }
    val title = when (page) {
        OobeLegalPage.AGREEMENT -> tr("user_agreement", "用户协议")
        OobeLegalPage.DISCLAIMER -> tr("disclaimer", "免责声明")
        OobeLegalPage.PRIVACY -> tr("privacy", "隐私政策")
    }
    val assetName = when (page) {
        OobeLegalPage.AGREEMENT -> "user_agreement.txt"
        OobeLegalPage.DISCLAIMER -> "disclaimer.txt"
        OobeLegalPage.PRIVACY -> "privacy.txt"
    }
    val content = remember(assetName, lang) {
        runCatching {
            context.assets.open("legal/$lang/$assetName").bufferedReader().use { it.readText() }
        }.getOrElse {
            context.assets.open("legal/zh/$assetName").bufferedReader().use { it.readText() }
        }
    }
    AppPage(title, back) { padding, _ ->
        LazyColumn(
            pageContentModifier(),
            contentPadding = oobeListPadding(padding, 28),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            legalDocumentItems(content)
        }
    }
}

private val OobeCheckIcon: ImageVector by lazy {
    ImageVector.Builder(
        name = "OobeCheck",
        defaultWidth = 24.dp,
        defaultHeight = 24.dp,
        viewportWidth = 24f,
        viewportHeight = 24f,
    ).apply {
        path(
            stroke = SolidColor(Color.Black),
            strokeLineWidth = 2.4f,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round,
        ) {
            moveTo(5.2f, 12.6f)
            lineTo(9.8f, 17.2f)
            lineTo(19.0f, 7.6f)
        }
    }.build()
}

@Composable
private fun OobeCompletePage(
    confettiKey: Int,
    back: () -> Unit,
    finish: () -> Unit,
) {
    val brandAccent = MiuixTheme.colorScheme.primary
    Box(Modifier.fillMaxSize()) {
        AppPage(
            title = "",
            onBack = back,
            navigationIcon = { OobeBackButton(back) },
            compactTopBar = true,
            floatingToolbar = {
                Box(Modifier.fillMaxWidth().padding(horizontal = 24.dp)) {
                    OobeButton(tr("oobe_start", "开始使用"), true, finish)
                }
            },
        ) { padding, _ ->
            Column(Modifier.fillMaxSize().padding(padding).padding(horizontal = 28.dp)) {
                Spacer(Modifier.weight(.32f))
                Text(tr("oobe_complete_title", "设置完成！"), fontSize = 36.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(54.dp))
                Text(tr("oobe_welcome", "欢迎使用"), fontSize = 36.sp, fontWeight = FontWeight.Bold)
                Text("Clio Player", color = brandAccent, fontSize = 39.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.weight(.68f))
            }
        }
        CompletionConfetti(confettiKey, Modifier.fillMaxSize())
    }
}

@Composable
private fun OobeSectionTitle(title: String) {
    Text(
        title,
        modifier = Modifier.fillMaxWidth().padding(top = 42.dp, bottom = 36.dp),
        textAlign = TextAlign.Center,
        fontSize = 32.sp,
        fontWeight = FontWeight.Bold,
    )
}

@Composable
private fun oobeListPadding(padding: PaddingValues, bottom: Int) = PaddingValues(
    start = LocalAuraLayout.current.pageMargin,
    top = padding.calculateTopPadding() + 4.dp,
    end = LocalAuraLayout.current.pageMargin,
    bottom = padding.calculateBottomPadding() + bottom.dp,
)

@Composable
private fun OobeBackButton(onClick: () -> Unit) {
    Box(
        Modifier
            .size(48.dp)
            .clip(CircleShape)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Image(
            MiuixIcons.Regular.ChevronBackward,
            tr("返回", "返回"),
            Modifier.size(27.dp),
            colorFilter = ColorFilter.tint(MiuixTheme.colorScheme.onSurface),
        )
    }
}

@Composable
private fun OobeButton(
    text: String,
    enabled: Boolean,
    click: () -> Unit,
    modifier: Modifier = Modifier.fillMaxWidth(),
) = UpdateToolbarButton(
    onClick = click,
    text = text,
    modifier = modifier.height(58.dp),
    primary = true,
    enabled = enabled,
    surfaceColor = MiuixTheme.colorScheme.primary.copy(alpha = .92f),
    primaryContentColor = MiuixTheme.colorScheme.onPrimary,
)
