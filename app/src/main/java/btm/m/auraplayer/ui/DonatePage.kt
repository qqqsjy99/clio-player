// SPDX-License-Identifier: AGPL-3.0-or-later
package btm.m.auraplayer.ui

import android.content.ComponentName
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import android.widget.Toast
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import btm.m.auraplayer.R
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.extended.ChevronBackward
import top.yukonga.miuix.kmp.theme.MiuixTheme
import kotlin.math.abs

private enum class DonateChannel {
    WECHAT,
    ALIPAY,
}

private enum class ScannerLaunch {
    SCANNER_OPENED,
    APP_OPENED,
    FAILED,
}

@Composable
fun DonatePage(back: () -> Unit) {
    var channel by rememberSaveable { mutableStateOf(DonateChannel.WECHAT) }
    if (LocalAuraLayout.current.landscape) {
        DonatePageContent(
            channel = channel,
            onChannelChange = { channel = it },
            modifier = Modifier.fillMaxSize().background(MiuixTheme.colorScheme.surface).safeDrawingPadding(),
            landscapeBack = back,
        )
    } else {
        AppPage(title = tr("donate", "赞赏"), onBack = back) { padding, _ ->
            DonatePageContent(
                channel = channel,
                onChannelChange = { channel = it },
                modifier = pageContentModifier(),
                contentPadding = padding,
            )
        }
    }
}

@Composable
private fun DonatePageContent(
    channel: DonateChannel,
    onChannelChange: (DonateChannel) -> Unit,
    modifier: Modifier,
    contentPadding: PaddingValues = PaddingValues(),
    landscapeBack: (() -> Unit)? = null,
) {
    val onSwipeSwitch = {
        onChannelChange(if (channel == DonateChannel.WECHAT) DonateChannel.ALIPAY else DonateChannel.WECHAT)
    }

    BoxWithConstraints(modifier.padding(horizontal = 20.dp)) {
        val sideBySide = landscapeBack != null && maxWidth >= 400.dp
        val cardHeight = (maxHeight - 68.dp).coerceIn(240.dp, 340.dp)
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(contentPadding)) {
            if (landscapeBack != null) DonateLandscapeHeader(landscapeBack)
            Spacer(Modifier.height(12.dp))
            if (sideBySide) {
                Row(
                    modifier = Modifier.widthIn(max = 660.dp).fillMaxWidth().align(Alignment.CenterHorizontally),
                    horizontalArrangement = Arrangement.spacedBy(24.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    DonateCard(channel, onSwipeSwitch, Modifier.width(cardHeight * 0.68f), height = cardHeight)
                    Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                        DonateChannelSwitcher(channel, onChannelChange)
                        Spacer(Modifier.height(16.dp))
                        DonateActions(channel)
                    }
                }
            } else {
                Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                    DonateChannelSwitcher(channel, onChannelChange)
                }
                Spacer(Modifier.height(14.dp))
                DonateCard(channel, onSwipeSwitch, Modifier.fillMaxWidth())
                Spacer(Modifier.height(16.dp))
                DonateActions(channel)
            }
            Spacer(Modifier.height(16.dp))
        }
    }
}

@Composable
private fun DonateLandscapeHeader(back: () -> Unit) {
    val scheme = MiuixTheme.colorScheme
    Row(
        modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(38.dp)
                .clip(CircleShape)
                .background(scheme.surfaceContainer)
                .clickable(onClick = back),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = MiuixIcons.Regular.ChevronBackward,
                contentDescription = tr("back", "返回"),
                tint = scheme.onSurface,
                modifier = Modifier.size(20.dp).offset(x = (-1).dp),
            )
        }
        Spacer(Modifier.width(12.dp))
        Text(
            text = tr("donate", "赞赏"),
            fontSize = 24.sp,
            fontWeight = FontWeight.Bold,
            color = scheme.onSurface,
        )
    }
}

@Composable
private fun DonateCard(channel: DonateChannel, onSwipeSwitch: () -> Unit, modifier: Modifier, height: Dp? = null) {
    val cardHeight = if (height != null) Modifier.height(height) else Modifier.heightIn(min = 340.dp)
    Box(modifier.then(cardHeight), contentAlignment = Alignment.Center) {
        Donate3DCard(channel, onSwipeSwitch)
    }
}

@Composable
private fun DonateActions(channel: DonateChannel) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val scheme = MiuixTheme.colorScheme
    val primaryButtonColor by animateColorAsState(
        targetValue = if (channel == DonateChannel.WECHAT) Color(0xFF07C160) else Color(0xFF1677FF),
        animationSpec = tween(260),
        label = "donate-primary-btn",
    )

    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp)
                .clip(RoundedCornerShape(50))
                .background(primaryButtonColor)
                .clickable {
                    scope.launch {
                        val saved = saveDonateQrToGallery(context, channel)
                        if (saved) {
                            val launch = openPaymentScanner(context, channel)
                            if (launch != ScannerLaunch.SCANNER_OPENED) {
                                val message = when {
                                    launch == ScannerLaunch.APP_OPENED && channel == DonateChannel.WECHAT ->
                                        tr("donate_wechat_opened_app_toast", "收款码已保存至相册，已打开微信，请点击「扫一扫」")
                                    launch == ScannerLaunch.APP_OPENED ->
                                        tr("donate_alipay_opened_app_toast", "收款码已保存至相册，已打开支付宝，请点击「扫一扫」")
                                    else ->
                                        tr("donate_app_not_installed_toast", "收款码已保存至相册，请打开对应应用扫一扫")
                                }
                                Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
                            }
                        } else {
                            Toast.makeText(
                                context,
                                tr("donate_save_failed_toast", "保存收款码失败"),
                                Toast.LENGTH_SHORT,
                            ).show()
                        }
                    }
                },
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = if (channel == DonateChannel.WECHAT) {
                    tr("donate_save_and_open_wechat", "保存并打开微信扫一扫")
                } else {
                    tr("donate_save_and_open_alipay", "保存并打开支付宝扫一扫")
                },
                color = Color.White,
                fontSize = 15.sp,
                fontWeight = FontWeight.SemiBold,
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
            )
        }

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp)
                .clip(RoundedCornerShape(50))
                .background(scheme.surfaceContainer)
                .clickable {
                    scope.launch {
                        val saved = saveDonateQrToGallery(context, channel)
                        Toast.makeText(
                            context,
                            if (saved) {
                                tr("donate_saved_toast", "收款码已保存至相册")
                            } else {
                                tr("donate_save_failed_toast", "保存收款码失败")
                            },
                            Toast.LENGTH_SHORT,
                        ).show()
                    }
                },
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = tr("donate_save_qr", "保存收款码"),
                color = scheme.onSurface,
                fontSize = 15.sp,
                fontWeight = FontWeight.Medium,
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
            )
        }
    }
}

@Composable
private fun DonateChannelSwitcher(
    selected: DonateChannel,
    onSelect: (DonateChannel) -> Unit,
) {
    val scheme = MiuixTheme.colorScheme
    Row(
        modifier = Modifier
            .widthIn(max = 240.dp)
            .fillMaxWidth()
            .clip(RoundedCornerShape(50))
            .background(scheme.surfaceContainer.copy(alpha = 0.72f))
            .padding(4.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        DonateChannelTab(
            label = tr("donate_wechat", "微信"),
            selected = selected == DonateChannel.WECHAT,
            modifier = Modifier.weight(1f),
            onClick = { onSelect(DonateChannel.WECHAT) },
        )
        DonateChannelTab(
            label = tr("donate_alipay", "支付宝"),
            selected = selected == DonateChannel.ALIPAY,
            modifier = Modifier.weight(1f),
            onClick = { onSelect(DonateChannel.ALIPAY) },
        )
    }
}

@Composable
private fun DonateChannelTab(
    label: String,
    selected: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val scheme = MiuixTheme.colorScheme
    val bgColor by animateColorAsState(
        targetValue = if (selected) scheme.surfaceContainerHighest else Color.Transparent,
        animationSpec = tween(200),
        label = "donate-tab-bg",
    )
    Box(
        modifier = modifier
            .height(36.dp)
            .clip(RoundedCornerShape(50))
            .background(bgColor)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onClick,
            ),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            fontSize = 14.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
            color = if (selected) scheme.onSurface else scheme.onSurfaceVariantSummary,
        )
    }
}

@Composable
private fun Donate3DCard(
    channel: DonateChannel,
    onSwipeSwitch: () -> Unit,
) {
    val density = LocalDensity.current
    val swipeThresholdPx = with(density) { 64.dp.toPx() }
    val currentSwipeSwitch by rememberUpdatedState(onSwipeSwitch)
    val scope = rememberCoroutineScope()
    val rotY = remember { Animatable(0f) }
    val rotX = remember { Animatable(0f) }
    var dragAccumulatedX by remember { mutableFloatStateOf(0f) }
    var swipeDirection by remember { mutableIntStateOf(1) }
    var flipStep by remember { mutableIntStateOf(0) }

    // 每次切换渠道时沿滑动方向翻转 180°，同时保持文字与二维码正向
    LaunchedEffect(channel) {
        if (flipStep == 0 && channel == DonateChannel.WECHAT) return@LaunchedEffect
        flipStep += swipeDirection
    }

    val switchFlip by animateFloatAsState(
        targetValue = flipStep * 180f,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioMediumBouncy,
            stiffness = Spring.StiffnessLow,
        ),
        label = "donate-switch-flip",
    )
    val normalizedFlip = ((switchFlip % 360f) + 360f) % 360f
    val contentYawFix = if (normalizedFlip in 90f..270f) 180f else 0f

    val totalRotY = rotY.value + switchFlip + contentYawFix
    val totalRotX = rotX.value

    BoxWithConstraints(
        modifier = Modifier.fillMaxSize(),
        contentAlignment = Alignment.Center,
    ) {
        // 根据可用宽高计算卡片尺寸，保证竖屏一屏完整展示
        val maxCardWidth = minOf(maxWidth, 286.dp)
        val maxCardHeight = maxHeight
        val targetRatio = 0.68f
        val (cardW, cardH) = if (maxCardWidth / maxCardHeight > targetRatio) {
            val h = maxCardHeight
            (h * targetRatio) to h
        } else {
            val w = maxCardWidth
            w to (w / targetRatio)
        }

        val cardModifier = Modifier
            .size(width = cardW, height = cardH)
            .pointerInput(swipeThresholdPx) {
                detectDragGestures(
                    onDragStart = {
                        dragAccumulatedX = 0f
                    },
                    onDragEnd = {
                        val shouldSwitch = abs(dragAccumulatedX) >= swipeThresholdPx
                        if (shouldSwitch) {
                            swipeDirection = if (dragAccumulatedX >= 0f) 1 else -1
                            currentSwipeSwitch()
                        }
                        dragAccumulatedX = 0f
                        scope.launch {
                            launch {
                                rotY.animateTo(
                                    0f,
                                    spring(
                                        dampingRatio = Spring.DampingRatioMediumBouncy,
                                        stiffness = Spring.StiffnessLow,
                                    ),
                                )
                            }
                            launch {
                                rotX.animateTo(
                                    0f,
                                    spring(
                                        dampingRatio = Spring.DampingRatioMediumBouncy,
                                        stiffness = Spring.StiffnessLow,
                                    ),
                                )
                            }
                        }
                    },
                    onDragCancel = {
                        dragAccumulatedX = 0f
                        scope.launch {
                            launch { rotY.animateTo(0f, spring()) }
                            launch { rotX.animateTo(0f, spring()) }
                        }
                    },
                ) { change, dragAmount ->
                    change.consume()
                    dragAccumulatedX += dragAmount.x
                    scope.launch {
                        val nextY = (rotY.value + dragAmount.x * 0.25f).coerceIn(-55f, 55f)
                        val nextX = (rotX.value - dragAmount.y * 0.14f).coerceIn(-18f, 18f)
                        rotY.snapTo(nextY)
                        rotX.snapTo(nextX)
                    }
                }
            }
            .graphicsLayer {
                cameraDistance = 14f * density.density
                rotationY = totalRotY
                rotationX = totalRotX
            }
            .shadow(
                elevation = 16.dp,
                shape = RoundedCornerShape(26.dp),
                ambientColor = if (channel == DonateChannel.WECHAT) Color(0x66069F4E) else Color(0x660D63E5),
                spotColor = if (channel == DonateChannel.WECHAT) Color(0x88069F4E) else Color(0x880D63E5),
            )
            .clip(RoundedCornerShape(26.dp))

        Box(modifier = cardModifier) {
            AnimatedContent(
                targetState = channel,
                transitionSpec = { fadeIn(tween(180)) togetherWith fadeOut(tween(180)) },
                label = "donate-card-channel",
            ) { target ->
                val gradientColors = if (target == DonateChannel.WECHAT) {
                    listOf(Color(0xFF15C865), Color(0xFF079E4E), Color(0xFF057E3B))
                } else {
                    listOf(Color(0xFF2888FF), Color(0xFF1269EB), Color(0xFF0A49B8))
                }
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Brush.verticalGradient(gradientColors)),
                ) {
                    val sheenBias = (rotY.value / 55f).coerceIn(-1f, 1f)
                    val sheenVertical = (rotX.value / 18f).coerceIn(-1f, 1f)
                    Canvas(modifier = Modifier.fillMaxSize()) {
                        val w = size.width
                        val h = size.height
                        val lineCount = 54
                        for (i in 0 until lineCount) {
                            val x = w * i / lineCount
                            drawLine(
                                color = Color.White.copy(alpha = if (i % 3 == 0) 0.045f else 0.02f),
                                start = Offset(x, 0f),
                                end = Offset(x + w * 0.06f, h),
                                strokeWidth = 1.2f,
                            )
                        }
                        val centerX = w * (0.5f + sheenBias * 0.42f)
                        val centerY = h * (0.38f - sheenVertical * 0.25f)
                        drawRect(
                            brush = Brush.radialGradient(
                                colors = listOf(
                                    Color.White.copy(alpha = 0.22f + abs(sheenBias) * 0.08f),
                                    Color.Transparent,
                                ),
                                center = Offset(centerX, centerY),
                                radius = w * 0.85f,
                            ),
                        )
                    }

                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(horizontal = 22.dp, vertical = 20.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Text(
                            text = if (target == DonateChannel.WECHAT) {
                                tr("donate_wechat_card_title", "微信赞赏")
                            } else {
                                tr("donate_alipay_card_title", "支付宝赞赏")
                            },
                            color = Color.White,
                            fontSize = 17.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.fillMaxWidth(),
                        )

                        Spacer(Modifier.weight(1f))

                        Box(
                            modifier = Modifier
                                .fillMaxWidth(0.86f)
                                .aspectRatio(1f)
                                .clip(RoundedCornerShape(20.dp))
                                .background(Color.White)
                                .padding(10.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Image(
                                painter = painterResource(
                                    if (target == DonateChannel.WECHAT) {
                                        R.drawable.qr_donate_wechat
                                    } else {
                                        R.drawable.qr_donate_alipay
                                    },
                                ),
                                contentDescription = null,
                                contentScale = ContentScale.Fit,
                                modifier = Modifier.fillMaxSize(),
                            )
                        }

                        Spacer(Modifier.weight(1f))

                        Text(
                            text = "十减一",
                            color = Color.White,
                            fontSize = 17.sp,
                            fontWeight = FontWeight.Bold,
                            textAlign = TextAlign.Center,
                        )
                        Spacer(Modifier.height(3.dp))
                        Text(
                            text = if (target == DonateChannel.WECHAT) {
                                tr("donate_wechat_subtitle", "微信扫一扫，请作者喝杯咖啡")
                            } else {
                                tr("donate_alipay_subtitle", "支付宝扫一扫，请作者喝杯咖啡")
                            },
                            color = Color.White.copy(alpha = 0.88f),
                            fontSize = 12.sp,
                            textAlign = TextAlign.Center,
                        )
                    }
                }
            }
        }
    }
}

private suspend fun saveDonateQrToGallery(context: Context, channel: DonateChannel): Boolean =
    withContext(Dispatchers.IO) {
        runCatching {
            val resId = if (channel == DonateChannel.WECHAT) {
                R.drawable.qr_donate_wechat
            } else {
                R.drawable.qr_donate_alipay
            }
            val bitmap = BitmapFactory.decodeResource(context.resources, resId) ?: return@withContext false
            val fileName = if (channel == DonateChannel.WECHAT) {
                "Clio_Donate_WeChat_${System.currentTimeMillis()}.png"
            } else {
                "Clio_Donate_Alipay_${System.currentTimeMillis()}.png"
            }
            val values = ContentValues().apply {
                put(MediaStore.Images.Media.DISPLAY_NAME, fileName)
                put(MediaStore.Images.Media.MIME_TYPE, "image/png")
                put(MediaStore.Images.Media.RELATIVE_PATH, "${Environment.DIRECTORY_PICTURES}/Clio Player")
                put(MediaStore.Images.Media.IS_PENDING, 1)
            }
            val resolver = context.contentResolver
            val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
                ?: return@withContext false
            val ok = resolver.openOutputStream(uri)?.use { stream ->
                bitmap.compress(Bitmap.CompressFormat.PNG, 100, stream)
            } ?: false
            values.clear()
            values.put(MediaStore.Images.Media.IS_PENDING, 0)
            resolver.update(uri, values, null, null)
            ok
        }.getOrDefault(false)
    }

private fun openPaymentScanner(context: Context, channel: DonateChannel): ScannerLaunch {
    val scanIntents = if (channel == DonateChannel.WECHAT) {
        listOf(
            // WeChat 8.x ignores weixin://scanqrcode and only shows its main UI. This explicit
            // LauncherUI launch with the scanner-shortcut extra is what WeChat's own "scan"
            // launcher shortcut sends, and it lands directly on 扫一扫.
            Intent(Intent.ACTION_VIEW).apply {
                component = ComponentName("com.tencent.mm", "com.tencent.mm.ui.LauncherUI")
                putExtra("LauncherUI.From.Scaner.Shortcut", true)
                addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP)
            },
            Intent(Intent.ACTION_VIEW, Uri.parse("weixin://dl/scan")),
            Intent(Intent.ACTION_VIEW, Uri.parse("weixin://scanqrcode")),
        )
    } else {
        listOf(
            Intent(Intent.ACTION_VIEW, Uri.parse("alipays://platformapi/startapp?saId=10000007")),
        )
    }
    if (scanIntents.any { launchExternal(context, it) }) return ScannerLaunch.SCANNER_OPENED

    val packageName = if (channel == DonateChannel.WECHAT) "com.tencent.mm" else "com.eg.android.AlipayGphone"
    val appIntent = context.packageManager.getLaunchIntentForPackage(packageName)
        ?: return ScannerLaunch.FAILED
    return if (launchExternal(context, appIntent)) ScannerLaunch.APP_OPENED else ScannerLaunch.FAILED
}

private fun launchExternal(context: Context, intent: Intent): Boolean {
    intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    return runCatching { context.startActivity(intent) }.isSuccess
}
