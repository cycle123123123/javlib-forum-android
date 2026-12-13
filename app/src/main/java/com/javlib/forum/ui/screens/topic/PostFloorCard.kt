package com.javlib.forum.ui.screens.topic

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.OpenInBrowser
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.findRootCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.SubcomposeAsyncImage
import coil.request.ImageRequest
import coil.size.Precision
import coil.size.Scale
import com.javlib.forum.data.model.ForumPost
import com.javlib.forum.data.model.PostBlock
import com.javlib.forum.ui.theme.IosColors
import com.javlib.forum.ui.theme.IosGroupedCard
import com.javlib.forum.ui.theme.IosHairline

@Composable
internal fun PostFloorCard(
    post: ForumPost,
    isOwnPost: Boolean,
    textOnlyMode: Boolean,
    expandedHiddenKeys: Set<String>,
    isFollowed: Boolean,
    isBlocked: Boolean,
    onToggleHidden: (String) -> Unit,
    onOpenImage: (String) -> Unit,
    onOpenLink: (String) -> Unit,
    onCopyFeedback: (String) -> Unit,
    onReplyToPost: () -> Unit,
    onQuote: () -> Unit,
    onPmUser: () -> Unit,
    onFollowUser: () -> Unit,
    onRequestBlockUser: () -> Unit,
    onOpenUserProfile: () -> Unit,
    onEditPost: () -> Unit,
    onRequestDeletePost: () -> Unit
) {
    val clipboard = LocalClipboardManager.current
    if (isBlocked) {
        IosGroupedCard {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "已拉黑用户 ${post.author} 的发言",
                    color = IosColors.Muted,
                    fontSize = 13.sp
                )
                Text(
                    text = "#${post.floor}",
                    color = IosColors.Muted,
                    fontSize = 12.sp
                )
            }
        }
        return
    }

    IosGroupedCard {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            // Author Header
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier
                        .weight(1f)
                        .clickable { onOpenUserProfile() }
                ) {
                    Box(
                        modifier = Modifier
                            .size(32.dp)
                            .clip(CircleShape)
                            .background(IosColors.Blue),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = post.author.take(1).uppercase().ifBlank { "?" },
                            color = Color.White,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                    Column {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Text(
                                text = post.author,
                                color = IosColors.Label,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                            if (post.flagCode.isNotBlank()) {
                                Box(
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(4.dp))
                                        .background(IosColors.Fill)
                                        .padding(horizontal = 5.dp, vertical = 1.dp)
                                ) {
                                    Text(post.flagCode, color = IosColors.Muted, fontSize = 11.sp)
                                }
                            }
                            if (post.floor == 1) {
                                Box(
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(4.dp))
                                        .background(IosColors.BlueSoft)
                                        .padding(horizontal = 5.dp, vertical = 1.dp)
                                ) {
                                    Text("楼主", color = IosColors.Blue, fontSize = 11.sp, fontWeight = FontWeight.Medium)
                                }
                            }
                        }
                        Text(
                            text = post.timestamp,
                            color = IosColors.Muted,
                            fontSize = 11.sp
                        )
                    }
                }
                Text(
                    text = "#${post.floor}",
                    color = IosColors.Muted,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium
                )
            }

            post.blocks.forEachIndexed { idx, block ->
                when (block) {
                    is PostBlock.Text -> SelectionContainer {
                        Text(
                            text = block.content,
                            color = IosColors.Label,
                            fontSize = 14.sp,
                            lineHeight = 21.sp
                        )
                    }

                    is PostBlock.Quote -> SelectionContainer {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .background(IosColors.QuoteBg)
                        ) {
                            Box(
                                modifier = Modifier
                                    .width(3.dp)
                                    .height(48.dp)
                                    .background(IosColors.Blue)
                            )
                            Column(
                                modifier = Modifier.padding(10.dp),
                                verticalArrangement = Arrangement.spacedBy(3.dp)
                            ) {
                                Text(
                                    text = block.header,
                                    color = IosColors.Blue,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.SemiBold
                                )
                                Text(
                                    text = block.content,
                                    color = IosColors.SecondaryLabel,
                                    fontSize = 13.sp,
                                    lineHeight = 18.sp
                                )
                            }
                        }
                    }

                    is PostBlock.Hidden -> {
                        val key = "${post.id}_h_$idx"
                        val expanded = key in expandedHiddenKeys
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .background(IosColors.Background)
                                .clickable { onToggleHidden(key) }
                                .padding(10.dp)
                        ) {
                            Text(
                                text = if (expanded) "🔓 ${block.content}" else "🔒 隐藏内容 · 点击展开防剧透文本",
                                color = IosColors.SecondaryLabel,
                                fontSize = 13.sp
                            )
                        }
                    }
                    is PostBlock.Image -> {
                        val key = "${post.id}_img_$idx"
                        val manualShow = key in expandedHiddenKeys
                        val isGif = block.url.contains(".gif", ignoreCase = true)
                        val context = LocalContext.current
                        if (textOnlyMode && !manualShow) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(IosColors.Background)
                                    .clickable { onToggleHidden(key) }
                                    .padding(12.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = if (isGif) "🎞️ 省流模式已隐藏 GIF 动图（点击加载）" else "🖼️ 省流模式已隐藏贴图（点击加载）",
                                    color = IosColors.Muted,
                                    fontSize = 12.sp
                                )
                            }
                        } else {
                            val density = LocalDensity.current
                            val configuration = LocalConfiguration.current
                            val maxRequestWidthPx = remember(configuration.screenWidthDp, density.density) {
                                with(density) { configuration.screenWidthDp.dp.roundToPx().coerceAtLeast(1) }
                            }
                            val maxRequestHeightPx = remember(density.density) {
                                with(density) { 460.dp.roundToPx().coerceAtLeast(1) }
                            }
                            var isInViewport by remember(block.url) { mutableStateOf(false) }
                            var isInPreloadWindow by remember(block.url) { mutableStateOf(false) }
                            var isSettledLayout by remember(block.url) { mutableStateOf(false) }
                            var lastMeasuredHeightPx by remember(block.url) { mutableIntStateOf(0) }
                            var rememberedHeightDp by remember(block.url) { mutableStateOf<Dp?>(null) }

                            // GIFs decode/animate only inside the actual visible area; static images prefetch within ±0.5 screen.
                            val shouldLoadImage = if (isGif) isInViewport else isInPreloadWindow
                            val placeholderHeight = rememberedHeightDp ?: 140.dp

                            LaunchedEffect(shouldLoadImage) {
                                if (!shouldLoadImage) {
                                    isSettledLayout = false
                                }
                            }
                            LaunchedEffect(isSettledLayout, lastMeasuredHeightPx) {
                                if (isSettledLayout && lastMeasuredHeightPx > 0) {
                                    rememberedHeightDp = with(density) { lastMeasuredHeightPx.toDp() }
                                }
                            }

                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .onGloballyPositioned { coordinates ->
                                        if (!coordinates.isAttached) return@onGloballyPositioned
                                        val clippedBounds = coordinates.boundsInWindow()
                                        isInViewport = clippedBounds.width > 0f && clippedBounds.height > 0f

                                        val size = coordinates.size
                                        if (size.width <= 0 || size.height <= 0) {
                                            isInPreloadWindow = false
                                            return@onGloballyPositioned
                                        }
                                        val topLeft = coordinates.positionInWindow()
                                        val unclippedLeft = topLeft.x
                                        val unclippedTop = topLeft.y
                                        val unclippedRight = unclippedLeft + size.width
                                        val unclippedBottom = unclippedTop + size.height

                                        val rootBounds = coordinates.findRootCoordinates().boundsInWindow()
                                        val rootHeight = rootBounds.height
                                        if (rootHeight <= 0f || rootBounds.width <= 0f) {
                                            isInPreloadWindow = false
                                            return@onGloballyPositioned
                                        }
                                        val preloadMargin = rootHeight * 0.5f
                                        val overlapsHorizontally =
                                            unclippedRight > rootBounds.left && unclippedLeft < rootBounds.right
                                        val withinVerticalBand =
                                            unclippedBottom >= (rootBounds.top - preloadMargin) &&
                                                unclippedTop <= (rootBounds.bottom + preloadMargin)
                                        isInPreloadWindow = overlapsHorizontally && withinVerticalBand
                                    }
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(IosColors.Background)
                                    .clickable { onOpenImage(block.url) }
                            ) {
                                if (!shouldLoadImage) {
                                    Box(Modifier.fillMaxWidth().height(placeholderHeight))
                                    return@Box
                                }
                                SubcomposeAsyncImage(
                                    model = remember(block.url, maxRequestWidthPx, maxRequestHeightPx) {
                                        ImageRequest.Builder(context)
                                            .data(block.url)
                                            .size(maxRequestWidthPx, maxRequestHeightPx)
                                            .scale(Scale.FIT)
                                            .precision(Precision.INEXACT)
                                            .crossfade(false)
                                            .allowHardware(false)
                                            .build()
                                    },
                                    contentDescription = if (isGif) "GIF动图" else "帖子图片",
                                    contentScale = ContentScale.FillWidth,
                                    onLoading = { isSettledLayout = false },
                                    onSuccess = { isSettledLayout = true },
                                    onError = { isSettledLayout = true },
                                    loading = {
                                        Box(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .height(placeholderHeight),
                                            contentAlignment = Alignment.Center
                                        ) {
                                            Column(
                                                horizontalAlignment = Alignment.CenterHorizontally,
                                                verticalArrangement = Arrangement.spacedBy(6.dp)
                                            ) {
                                                CircularProgressIndicator(
                                                    color = IosColors.Blue,
                                                    strokeWidth = 2.dp,
                                                    modifier = Modifier.size(22.dp)
                                                )
                                                Text(
                                                    text = if (isGif) "正在加载 GIF 动图..." else "正在加载图片...",
                                                    color = IosColors.Muted,
                                                    fontSize = 12.sp
                                                )
                                            }
                                        }
                                    },
                                    error = {
                                        Column(modifier = Modifier.fillMaxWidth()) {
                                            val previewSize = Modifier.fillMaxWidth().height(240.dp)
                                            if (isInViewport) {
                                                InlineWebViewImage(block.url, modifier = previewSize)
                                            } else {
                                                Box(previewSize)
                                            }
                                            Row(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .background(IosColors.Background)
                                                    .clickable { onOpenLink(block.url) }
                                                    .padding(horizontal = 12.dp, vertical = 6.dp),
                                                horizontalArrangement = Arrangement.SpaceBetween,
                                                verticalAlignment = Alignment.CenterVertically
                                            ) {
                                                Text(
                                                    text = if (isGif) "Chromium 内嵌播放" else "Chromium 内嵌加载",
                                                    color = IosColors.Muted,
                                                    fontSize = 11.sp
                                                )
                                                Text(
                                                    text = "全屏打开 ›",
                                                    color = IosColors.Blue,
                                                    fontSize = 11.sp,
                                                    fontWeight = FontWeight.Medium
                                                )
                                            }
                                        }
                                    },
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .heightIn(min = 60.dp, max = 460.dp)
                                        .onSizeChanged { lastMeasuredHeightPx = it.height }
                                )
                                if (isGif) {
                                    Box(
                                        modifier = Modifier
                                            .align(Alignment.TopEnd)
                                            .padding(8.dp)
                                            .clip(RoundedCornerShape(6.dp))
                                            .background(Color.Black.copy(alpha = 0.55f))
                                            .padding(horizontal = 6.dp, vertical = 2.dp)
                                    ) {
                                        Text("GIF", color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                                    }
                                }
                            }
                        }
                    }
                    is PostBlock.Link -> {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .background(IosColors.BlueSoft)
                                .clickable { onOpenLink(block.url) }
                                .padding(horizontal = 10.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.OpenInBrowser,
                                contentDescription = "打开链接",
                                tint = IosColors.Blue,
                                modifier = Modifier.size(16.dp)
                            )
                            Text(
                                text = block.url,
                                color = IosColors.Blue,
                                fontSize = 12.sp,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }
                }
            }

            if (post.signature.isNotBlank()) {
                IosHairline()
                Text(
                    text = post.signature,
                    color = IosColors.Muted,
                    fontSize = 12.sp,
                    fontStyle = FontStyle.Italic
                )
            }

            // Floor Actions
            IosHairline()
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (isOwnPost) {
                        Text(
                            text = if (post.originalBbcode == null) "网页编辑" else "编辑",
                            color = IosColors.Blue,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium,
                            modifier = Modifier
                                .clickable { onEditPost() }
                                .padding(vertical = 2.dp)
                        )
                        Text(
                            text = "删除",
                            color = IosColors.Red,
                            fontSize = 13.sp,
                            modifier = Modifier
                                .clickable { onRequestDeletePost() }
                                .padding(vertical = 2.dp)
                        )
                    } else {
                        Text(
                            text = if (isFollowed) "已关注" else "关注",
                            color = if (isFollowed) IosColors.Green else IosColors.Blue,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium,
                            modifier = Modifier
                                .clickable(enabled = !isFollowed) { onFollowUser() }
                                .padding(vertical = 2.dp)
                        )
                        Text(
                            text = "拉黑",
                            color = IosColors.Red,
                            fontSize = 13.sp,
                            modifier = Modifier
                                .clickable { onRequestBlockUser() }
                                .padding(vertical = 2.dp)
                        )
                    }
                }

                Row(
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (post.rawPlainText.isNotBlank()) {
                        Text(
                            text = "复制",
                            color = IosColors.Muted,
                            fontSize = 13.sp,
                            modifier = Modifier
                                .clickable {
                                    clipboard.setText(AnnotatedString(post.rawPlainText))
                                    onCopyFeedback("已复制 #${post.floor} 楼内容")
                                }
                                .padding(vertical = 2.dp)
                        )
                    }
                    if (!isOwnPost) {
                        Text(
                            text = "私信",
                            color = IosColors.Muted,
                            fontSize = 13.sp,
                            modifier = Modifier
                                .clickable { onPmUser() }
                                .padding(vertical = 2.dp)
                        )
                    }
                    Text(
                        text = "引用",
                        color = IosColors.Muted,
                        fontSize = 13.sp,
                        modifier = Modifier
                            .clickable { onQuote() }
                            .padding(vertical = 2.dp)
                    )
                    Text(
                        text = "回复",
                        color = IosColors.Blue,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier
                            .clickable { onReplyToPost() }
                            .padding(vertical = 2.dp)
                    )
                }
            }
        }
    }
}
