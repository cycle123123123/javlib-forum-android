package com.javlib.forum.ui.screens.topic

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroidSize
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.ContextCompat
import coil.compose.SubcomposeAsyncImage
import coil.request.ImageRequest
import com.javlib.forum.data.media.ImageSaver
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import kotlin.math.abs

internal data class ResolvedImageGallery(
    val urls: List<String>,
    val initialIndex: Int
)

internal fun resolveImageGallery(
    imageUrls: List<String>,
    initialIndex: Int
): ResolvedImageGallery? {
    val safeUrls = imageUrls.filter { it.isNotBlank() }
    if (safeUrls.isEmpty()) return null
    val clampedRawIndex = initialIndex.coerceIn(0, imageUrls.lastIndex)
    val mappedIndex = imageUrls
        .take(clampedRawIndex)
        .count { it.isNotBlank() }
        .coerceIn(0, safeUrls.lastIndex)
    return ResolvedImageGallery(
        urls = safeUrls,
        initialIndex = mappedIndex
    )
}

@Composable
internal fun FullScreenImageDialog(
    imageUrl: String,
    httpClient: OkHttpClient,
    onDismiss: () -> Unit,
    onOpenInBrowser: (String) -> Unit,
    onSaveFeedback: (String) -> Unit
) {
    FullScreenImageDialog(
        imageUrls = listOf(imageUrl),
        initialIndex = 0,
        httpClient = httpClient,
        onDismiss = onDismiss,
        onOpenInBrowser = onOpenInBrowser,
        onSaveFeedback = onSaveFeedback
    )
}

@Composable
internal fun FullScreenImageDialog(
    imageUrls: List<String>,
    initialIndex: Int = 0,
    httpClient: OkHttpClient,
    onDismiss: () -> Unit,
    onOpenInBrowser: (String) -> Unit,
    onSaveFeedback: (String) -> Unit
) {
    val resolved = remember(imageUrls, initialIndex) {
        resolveImageGallery(imageUrls, initialIndex)
    }
    if (resolved == null) {
        LaunchedEffect(Unit) { onDismiss() }
        return
    }

    val safeUrls = resolved.urls
    val safeInitialIndex = resolved.initialIndex
    val pagerState = rememberPagerState(
        initialPage = safeInitialIndex,
        pageCount = { safeUrls.size }
    )
    val currentUrl = safeUrls[pagerState.currentPage.coerceIn(0, safeUrls.lastIndex)]

    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var scale by remember { mutableFloatStateOf(1f) }
    var offset by remember { mutableStateOf(Offset.Zero) }
    var containerSize by remember { mutableStateOf(IntSize.Zero) }
    var isSaving by remember { mutableStateOf(false) }
    var pendingSaveUrl by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(pagerState.currentPage) {
        scale = 1f
        offset = Offset.Zero
    }

    fun clampOffset(candidate: Offset, currentScale: Float): Offset {
        if (currentScale <= 1f || containerSize == IntSize.Zero) return Offset.Zero
        val maxX = ((currentScale - 1f) * containerSize.width) / 2f
        val maxY = ((currentScale - 1f) * containerSize.height) / 2f
        return Offset(
            x = candidate.x.coerceIn(-maxX, maxX),
            y = candidate.y.coerceIn(-maxY, maxY)
        )
    }

    fun triggerSave(targetUrl: String) {
        if (isSaving) return
        scope.launch {
            isSaving = true
            val res = ImageSaver.saveToGallery(context, targetUrl, httpClient)
            isSaving = false
            res.onSuccess { msg -> onSaveFeedback(msg) }
                .onFailure { err -> onSaveFeedback("保存失败：${err.message}") }
        }
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        val urlToSave = pendingSaveUrl ?: currentUrl
        pendingSaveUrl = null
        if (granted) {
            triggerSave(urlToSave)
        } else {
            onSaveFeedback("需要存储权限才能保存图片到相册")
        }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black)
                .onSizeChanged { containerSize = it }
        ) {
            HorizontalPager(
                state = pagerState,
                userScrollEnabled = safeUrls.size > 1 && scale <= 1.05f,
                modifier = Modifier.fillMaxSize()
            ) { page ->
                val pageUrl = safeUrls[page]
                val isCurrentPage = page == pagerState.currentPage

                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .pointerInput(pageUrl) {
                            detectTapGestures(
                                onDoubleTap = {
                                    if (scale > 1.05f) {
                                        scale = 1f
                                        offset = Offset.Zero
                                    } else {
                                        scale = 2.5f
                                        offset = Offset.Zero
                                    }
                                },
                                onTap = {
                                    if (scale <= 1.05f) {
                                        onDismiss()
                                    }
                                }
                            )
                        }
                        .pointerInput(pageUrl) {
                            awaitEachGesture {
                                awaitFirstDown(requireUnconsumed = false)
                                var zoomAccum = 1f
                                var panAccum = Offset.Zero
                                var pastTouchSlop = false
                                val touchSlop = viewConfiguration.touchSlop
                                do {
                                    val event = awaitPointerEvent()
                                    val pressedCount = event.changes.count { it.pressed }
                                    val isMultiTouch = pressedCount > 1

                                    if (isMultiTouch) {
                                        val zoomChange = event.calculateZoom()
                                        val panChange = event.calculatePan()
                                        if (!pastTouchSlop) {
                                            zoomAccum *= zoomChange
                                            panAccum += panChange
                                            val centroidSize = event.calculateCentroidSize(useCurrent = false)
                                            val zoomMotion = abs(1 - zoomAccum) * centroidSize
                                            val panMotion = panAccum.getDistance()
                                            if (zoomMotion > touchSlop || panMotion > touchSlop) {
                                                pastTouchSlop = true
                                            }
                                        }
                                        if (pastTouchSlop && (zoomChange != 1f || panChange != Offset.Zero)) {
                                            val nextScale = (scale * zoomChange).coerceIn(1f, 5f)
                                            scale = nextScale
                                            offset = if (nextScale > 1.05f) {
                                                clampOffset(offset + panChange, nextScale)
                                            } else {
                                                Offset.Zero
                                            }
                                            event.changes.forEach { change ->
                                                if (change.positionChanged()) {
                                                    change.consume()
                                                }
                                            }
                                        }
                                    } else if (scale > 1.05f) {
                                        val panChange = event.calculatePan()
                                        if (!pastTouchSlop) {
                                            panAccum += panChange
                                            if (panAccum.getDistance() > touchSlop) {
                                                pastTouchSlop = true
                                            }
                                        }
                                        if (pastTouchSlop && panChange != Offset.Zero) {
                                            offset = clampOffset(offset + panChange, scale)
                                            event.changes.forEach { change ->
                                                if (change.positionChanged()) {
                                                    change.consume()
                                                }
                                            }
                                        }
                                    }
                                } while (event.changes.any { it.pressed })

                                if (scale <= 1.05f) {
                                    scale = 1f
                                    offset = Offset.Zero
                                }
                            }
                        }
                        .padding(16.dp)
                ) {
                    SubcomposeAsyncImage(
                        model = remember(pageUrl) {
                            ImageRequest.Builder(context)
                                .data(pageUrl)
                                .crossfade(false)
                                .allowHardware(false)
                                .build()
                        },
                        contentDescription = "全屏预览",
                        contentScale = ContentScale.Fit,
                        loading = {
                            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                CircularProgressIndicator(color = Color.White, strokeWidth = 2.5.dp)
                            }
                        },
                        error = {
                            InlineWebViewImage(
                                url = pageUrl,
                                modifier = Modifier
                                    .fillMaxSize()
                                    .padding(bottom = 68.dp),
                                backgroundColor = android.graphics.Color.BLACK
                            )
                        },
                        modifier = Modifier
                            .fillMaxSize()
                            .align(Alignment.Center)
                            .graphicsLayer {
                                if (isCurrentPage) {
                                    scaleX = scale
                                    scaleY = scale
                                    translationX = offset.x
                                    translationY = offset.y
                                }
                            }
                    )
                }
            }

            if (safeUrls.size > 1 || scale > 1.05f) {
                Column(
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .padding(top = 28.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    if (safeUrls.size > 1) {
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(999.dp))
                                .background(Color.Black.copy(alpha = 0.6f))
                                .padding(horizontal = 12.dp, vertical = 5.dp)
                        ) {
                            Text(
                                text = "${pagerState.currentPage + 1} / ${safeUrls.size}",
                                color = Color.White,
                                fontSize = 12.sp
                            )
                        }
                    }
                    if (scale > 1.05f) {
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(999.dp))
                                .background(Color.Black.copy(alpha = 0.6f))
                                .padding(horizontal = 12.dp, vertical = 5.dp)
                        ) {
                            Text(
                                text = "${(scale * 100).toInt()}% · 双击还原",
                                color = Color.White,
                                fontSize = 12.sp
                            )
                        }
                    }
                }
            }

            Row(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = 32.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(999.dp))
                        .background(Color.White.copy(alpha = 0.18f))
                        .clickable(enabled = !isSaving) {
                            val targetUrl = currentUrl
                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q ||
                                ContextCompat.checkSelfPermission(
                                    context,
                                    Manifest.permission.WRITE_EXTERNAL_STORAGE
                                ) == PackageManager.PERMISSION_GRANTED
                            ) {
                                triggerSave(targetUrl)
                            } else {
                                pendingSaveUrl = targetUrl
                                permissionLauncher.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
                            }
                        }
                        .padding(horizontal = 16.dp, vertical = 8.dp)
                ) {
                    Text(
                        text = if (isSaving) "保存中..." else "保存相册",
                        color = Color.White,
                        fontSize = 13.sp
                    )
                }
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(999.dp))
                        .background(Color.White.copy(alpha = 0.18f))
                        .clickable {
                            val targetUrl = currentUrl
                            onDismiss()
                            onOpenInBrowser(targetUrl)
                        }
                        .padding(horizontal = 16.dp, vertical = 8.dp)
                ) {
                    Text("浏览器打开", color = Color.White, fontSize = 13.sp)
                }
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(999.dp))
                        .background(Color.White.copy(alpha = 0.18f))
                        .clickable { onDismiss() }
                        .padding(horizontal = 16.dp, vertical = 8.dp)
                ) {
                    Text("关闭", color = Color.White, fontSize = 13.sp)
                }
            }
        }
    }
}
