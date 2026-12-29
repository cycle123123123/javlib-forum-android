package com.javlib.forum.ui.screens

import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.ChatBubbleOutline
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Fullscreen
import androidx.compose.material.icons.rounded.Movie
import androidx.compose.material.icons.rounded.OpenInBrowser
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material.icons.rounded.StarBorder
import androidx.compose.material3.BottomSheetScaffold
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberBottomSheetScaffoldState
import androidx.compose.material3.rememberStandardBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.javlib.forum.data.model.CatalogListTarget
import com.javlib.forum.data.model.VideoComment
import com.javlib.forum.data.model.VideoFavoriteType
import com.javlib.forum.data.network.CatalogParser
import com.javlib.forum.data.network.videoDetailPath
import com.javlib.forum.ui.screens.topic.FullScreenImageDialog
import com.javlib.forum.ui.theme.IosColors
import com.javlib.forum.ui.theme.IosGroupedCard
import com.javlib.forum.ui.theme.IosGroupedRow
import com.javlib.forum.ui.theme.IosHairline
import com.javlib.forum.ui.viewmodel.VideoDetailState
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient

private data class FullscreenGalleryState(
    val imageUrls: List<String>,
    val initialIndex: Int,
    val title: String
)

@OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3Api::class)
@Composable
fun VideoDetailScreen(
    state: VideoDetailState,
    textOnlyMode: Boolean,
    httpClient: OkHttpClient,
    onBack: () -> Unit,
    onRefresh: () -> Unit,
    onOpenSubList: (CatalogListTarget) -> Unit,
    mirrorHost: String,
    isBookmarked: Boolean = false,
    onToggleBookmark: () -> Unit = {},
    onToggleFavorite: (VideoFavoriteType) -> Unit = {},
    onSubmitRating: (Int) -> Unit = {},
    onLoadMoreComments: () -> Unit = {},
    onLoadMoreReviews: () -> Unit = {},
    onToggleAllLanguages: () -> Unit = {},
    onOpenVideo: (videoId: String) -> Unit = {},
    onOpenWebView: (title: String, relativeOrFullUrl: String) -> Unit,
    onOpenVerify: () -> Unit,
    onFeedback: (String) -> Unit
) {
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    var fullscreenGallery by remember(state.videoId) { mutableStateOf<FullscreenGalleryState?>(null) }

    val detail = state.detail
    val headerTitle = detail?.code?.ifBlank { state.initialCode }
        ?: state.initialCode.ifBlank { state.videoId }

    fullscreenGallery?.let { gallery ->
        FullScreenImageDialog(
            imageUrls = gallery.imageUrls,
            initialIndex = gallery.initialIndex,
            httpClient = httpClient,
            onDismiss = { fullscreenGallery = null },
            onOpenInBrowser = { targetUrl ->
                fullscreenGallery = null
                onOpenWebView(gallery.title, targetUrl)
            },
            onSaveFeedback = onFeedback
        )
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(IosColors.Background)
    ) {
        // Top bar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(IosColors.Glass)
                .padding(horizontal = 4.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = onBack) {
                Icon(
                    imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                    contentDescription = "返回",
                    tint = IosColors.Blue
                )
            }
            Text(
                text = headerTitle,
                fontSize = 17.sp,
                fontWeight = FontWeight.SemiBold,
                color = IosColors.Label,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .weight(1f)
                    .padding(horizontal = 4.dp)
            )
            if (detail != null) {
                IconButton(onClick = onToggleBookmark) {
                    Icon(
                        imageVector = if (isBookmarked) Icons.Rounded.Star else Icons.Rounded.StarBorder,
                        contentDescription = if (isBookmarked) "取消收藏影片" else "收藏影片",
                        tint = if (isBookmarked) IosColors.Orange else IosColors.Blue
                    )
                }
            }
            IconButton(onClick = onRefresh) {
                Icon(
                    imageVector = Icons.Rounded.Refresh,
                    contentDescription = "刷新",
                    tint = IosColors.Blue
                )
            }
        }
        IosHairline()

        Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
            when {
                state.isLoading && detail == null -> CatalogLoadingState()
                state.error != null && detail == null -> CatalogErrorState(
                    message = state.error,
                    isCloudflareError = state.isCloudflareError,
                    onRetry = onRefresh,
                    onVerify = onOpenVerify
                )
                detail != null -> {
                    val listState = rememberLazyListState()
                    val scope = rememberCoroutineScope()
                    val totalCommentCount = detail.reviews.size + detail.comments.size
                    val bottomSheetState = rememberStandardBottomSheetState(
                        initialValue = SheetValue.PartiallyExpanded,
                        skipHiddenState = true
                    )
                    val scaffoldState = rememberBottomSheetScaffoldState(
                        bottomSheetState = bottomSheetState
                    )
                    var selectedCommentTab by remember(state.videoId) {
                        mutableStateOf(VideoCommentTab.ALL)
                    }
                    var selectedCommentSort by remember(state.videoId) {
                        mutableStateOf(VideoCommentSort.DEFAULT)
                    }

                    LaunchedEffect(state.videoId) {
                        if (bottomSheetState.currentValue == SheetValue.Expanded) {
                            bottomSheetState.partialExpand()
                        }
                    }

                    BackHandler(
                        enabled = bottomSheetState.currentValue == SheetValue.Expanded ||
                            bottomSheetState.targetValue == SheetValue.Expanded
                    ) {
                        scope.launch { bottomSheetState.partialExpand() }
                    }

                    BottomSheetScaffold(
                        scaffoldState = scaffoldState,
                        sheetPeekHeight = 84.dp,
                        sheetShape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp),
                        sheetContainerColor = IosColors.Surface,
                        sheetContentColor = IosColors.Label,
                        sheetShadowElevation = 8.dp,
                        sheetDragHandle = null,
                        containerColor = IosColors.Background,
                        sheetContent = {
                            VideoCommentsBottomSheetContent(
                                videoId = state.videoId,
                                reviews = detail.reviews,
                                comments = detail.comments,
                                selectedTab = selectedCommentTab,
                                selectedSort = selectedCommentSort,
                                mirrorHost = mirrorHost,
                                allLanguages = state.allLanguagesComments,
                                hasMoreReviews = state.reviewsHasMore,
                                hasMoreComments = state.commentsHasMore,
                                isLoadingMoreReviews = state.isLoadingMoreReviews,
                                isLoadingMoreComments = state.isLoadingMoreComments,
                                onToggleAllLanguages = onToggleAllLanguages,
                                onLoadMoreReviews = onLoadMoreReviews,
                                onLoadMoreComments = onLoadMoreComments,
                                onSelectTab = { tab ->
                                    selectedCommentTab = tab
                                    if (bottomSheetState.currentValue != SheetValue.Expanded) {
                                        scope.launch { bottomSheetState.expand() }
                                    }
                                },
                                onSelectSort = { selectedCommentSort = it },
                                onHeaderClick = {
                                    scope.launch {
                                        if (bottomSheetState.currentValue == SheetValue.Expanded) {
                                            bottomSheetState.partialExpand()
                                        } else {
                                            bottomSheetState.expand()
                                        }
                                    }
                                },
                                onOpenVideo = onOpenVideo,
                                onOpenWebView = onOpenWebView
                            )
                        }
                    ) { innerPadding ->
                    Column(modifier = Modifier.fillMaxSize()) {
                    if (state.isLoading) {
                        LinearProgressIndicator(
                            modifier = Modifier.fillMaxWidth(),
                            color = IosColors.Blue,
                            trackColor = IosColors.BlueSoft
                        )
                    } else if (state.error != null) {
                        CatalogInlineErrorBanner(
                            message = state.error,
                            isCloudflareError = state.isCloudflareError,
                            onRetry = onRefresh,
                            onVerify = onOpenVerify
                        )
                    }

                    LazyColumn(
                        state = listState,
                        contentPadding = PaddingValues(
                            start = 14.dp,
                            top = 14.dp,
                            end = 14.dp,
                            bottom = innerPadding.calculateBottomPadding() + 14.dp
                        ),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                        modifier = Modifier.weight(1f).fillMaxWidth()
                    ) {
                    // Cover image
                    item {
                        if (textOnlyMode) {
                            val hasCover = detail.coverUrl.isNotBlank()
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(52.dp)
                                    .clip(RoundedCornerShape(14.dp))
                                    .background(IosColors.Fill)
                                    .clickable(enabled = hasCover) {
                                        fullscreenGallery = FullscreenGalleryState(
                                            imageUrls = listOf(detail.coverUrl),
                                            initialIndex = 0,
                                            title = "查看封面"
                                        )
                                    }
                                    .padding(horizontal = 14.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Movie,
                                    contentDescription = null,
                                    tint = IosColors.Muted,
                                    modifier = Modifier.size(20.dp)
                                )
                                Text(
                                    text = if (hasCover) "无图模式 · 点击查看封面" else "暂无封面",
                                    color = if (hasCover) IosColors.Label else IosColors.Muted,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Medium,
                                    modifier = Modifier.weight(1f)
                                )
                                if (hasCover) {
                                    Icon(
                                        imageVector = Icons.Rounded.Fullscreen,
                                        contentDescription = "查看封面",
                                        tint = IosColors.Blue,
                                        modifier = Modifier.size(20.dp)
                                    )
                                }
                            }
                        } else {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .aspectRatio(1.48f)
                                    .clip(RoundedCornerShape(14.dp))
                                    .background(IosColors.Fill)
                                    .clickable(enabled = detail.coverUrl.isNotBlank()) {
                                        fullscreenGallery = FullscreenGalleryState(
                                            imageUrls = listOf(detail.coverUrl),
                                            initialIndex = 0,
                                            title = "查看封面"
                                        )
                                    },
                                contentAlignment = Alignment.Center
                            ) {
                                if (detail.coverUrl.isNotBlank()) {
                                    AsyncImage(
                                        model = ImageRequest.Builder(context)
                                            .data(detail.coverUrl)
                                            .crossfade(true)
                                            .build(),
                                        contentDescription = detail.title,
                                        contentScale = ContentScale.Crop,
                                        modifier = Modifier.fillMaxSize()
                                    )
                                    Row(
                                        modifier = Modifier
                                            .align(Alignment.BottomEnd)
                                            .padding(10.dp)
                                            .clip(RoundedCornerShape(8.dp))
                                            .background(Color.Black.copy(alpha = 0.55f))
                                            .padding(horizontal = 8.dp, vertical = 4.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(3.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Rounded.Fullscreen,
                                            contentDescription = "点击放大",
                                            tint = Color.White,
                                            modifier = Modifier.size(14.dp)
                                        )
                                        Text(
                                            text = "点击放大",
                                            color = Color.White,
                                            fontSize = 11.sp,
                                            fontWeight = FontWeight.Medium
                                        )
                                    }
                                } else {
                                    Icon(
                                        imageVector = Icons.Rounded.Movie,
                                        contentDescription = null,
                                        tint = IosColors.Muted,
                                        modifier = Modifier.size(36.dp)
                                    )
                                }
                            }
                        }
                    }

                    // Title & copyable code
                    item {
                        IosGroupedCard {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(14.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    if (detail.code.isNotBlank()) {
                                        Text(
                                            text = detail.code,
                                            color = IosColors.Blue,
                                            fontSize = 18.sp,
                                            fontWeight = FontWeight.Bold
                                        )
                                        Row(
                                            modifier = Modifier
                                                .clip(RoundedCornerShape(8.dp))
                                                .background(IosColors.Blue.copy(alpha = 0.1f))
                                                .clickable {
                                                    clipboard.setText(AnnotatedString(detail.code))
                                                    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
                                                        onFeedback("已复制识别码: ${detail.code}")
                                                    }
                                                }
                                                .padding(horizontal = 8.dp, vertical = 4.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                                        ) {
                                            Icon(
                                                imageVector = Icons.Rounded.ContentCopy,
                                                contentDescription = "复制识别码",
                                                tint = IosColors.Blue,
                                                modifier = Modifier.size(13.dp)
                                            )
                                            Text(
                                                text = "复制",
                                                color = IosColors.Blue,
                                                fontSize = 11.sp,
                                                fontWeight = FontWeight.SemiBold
                                            )
                                        }
                                    }
                                    Spacer(modifier = Modifier.weight(1f))
                                    if (totalCommentCount > 0) {
                                        Row(
                                            modifier = Modifier
                                                .clip(RoundedCornerShape(8.dp))
                                                .background(IosColors.Fill)
                                                .clickable {
                                                    scope.launch {
                                                        bottomSheetState.expand()
                                                    }
                                                }
                                                .padding(horizontal = 8.dp, vertical = 4.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                                        ) {
                                            Icon(
                                                imageVector = Icons.Rounded.ChatBubbleOutline,
                                                contentDescription = null,
                                                tint = IosColors.SecondaryLabel,
                                                modifier = Modifier.size(13.dp)
                                            )
                                            Text(
                                                text = "评论 ($totalCommentCount${if (state.commentsHasMore || state.reviewsHasMore) "+" else ""})",
                                                color = IosColors.SecondaryLabel,
                                                fontSize = 11.sp,
                                                fontWeight = FontWeight.SemiBold
                                            )
                                        }
                                    }
                                }
                                Text(
                                    text = detail.title.ifBlank { state.initialTitle.ifBlank { detail.code } },
                                    color = IosColors.Label,
                                    fontSize = 16.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    lineHeight = 22.sp
                                )
                            }
                        }
                    }

                    item {
                        IosGroupedCard {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 14.dp, vertical = 12.dp),
                                verticalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    VideoFavoriteType.entries.forEach { favType ->
                                        val marked = detail.userStatus.isMarked(favType)
                                        val count = detail.userStatus.countOf(favType)
                                        val busy = state.activeFavoriteAction == favType
                                        val bg = when {
                                            marked && favType == VideoFavoriteType.WANTED -> IosColors.OrangeSoft
                                            marked -> IosColors.BlueSoft
                                            else -> IosColors.Fill
                                        }
                                        val fg = when {
                                            marked && favType == VideoFavoriteType.WANTED -> IosColors.Orange
                                            marked -> IosColors.Blue
                                            else -> IosColors.SecondaryLabel
                                        }
                                        Box(
                                            modifier = Modifier
                                                .weight(1f)
                                                .clip(RoundedCornerShape(8.dp))
                                                .background(bg)
                                                .clickable(enabled = state.activeFavoriteAction == null) {
                                                    onToggleFavorite(favType)
                                                }
                                                .padding(vertical = 8.dp),
                                            contentAlignment = Alignment.Center
                                        ) {
                                            Text(
                                                text = when {
                                                    busy -> "${favType.label}…"
                                                    count > 0 -> "${favType.label} ($count)"
                                                    else -> favType.label
                                                },
                                                color = fg,
                                                fontSize = 12.sp,
                                                fontWeight = if (marked) FontWeight.SemiBold else FontWeight.Medium,
                                                maxLines = 1
                                            )
                                        }
                                    }
                                }

                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = if (state.isSubmittingRating) {
                                            "正在提交评分…"
                                        } else {
                                            detail.userStatus.userScore?.let { "我的评分：$it / 10" } ?: "快速评分 (1–10)"
                                        },
                                        color = IosColors.Muted,
                                        fontSize = 12.sp
                                    )
                                    Text(
                                        text = "在网页中评论 / 查看 ›",
                                        color = IosColors.Blue,
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.Medium,
                                        modifier = Modifier.clickable {
                                            onOpenWebView(headerTitle, videoDetailPath(state.videoId))
                                        }
                                    )
                                }

                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    (1..10).forEach { score ->
                                        val selected = detail.userStatus.userScore == score
                                        Box(
                                            modifier = Modifier
                                                .weight(1f)
                                                .clip(RoundedCornerShape(6.dp))
                                                .background(if (selected) IosColors.OrangeSoft else IosColors.Fill)
                                                .clickable(enabled = !state.isSubmittingRating) {
                                                    onSubmitRating(score)
                                                }
                                                .padding(vertical = 6.dp),
                                            contentAlignment = Alignment.Center
                                        ) {
                                            Text(
                                                text = score.toString(),
                                                color = if (selected) IosColors.Orange else IosColors.SecondaryLabel,
                                                fontSize = 12.sp,
                                                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }

                    // Metadata table
                    item {
                        val rows = buildList {
                            if (detail.releaseDate.isNotBlank()) {
                                add(Triple("发行日期", detail.releaseDate, null))
                            }
                            if (detail.lengthMinutes.isNotBlank()) {
                                add(Triple("长度", "${detail.lengthMinutes} 分钟", null))
                            }
                            if (detail.score.isNotBlank()) {
                                add(Triple("评价评分", detail.score, null))
                            }
                            detail.director?.let { ref ->
                                add(
                                    Triple(
                                        "导演",
                                        ref.name,
                                        if (ref.id.isNotBlank()) ({ onOpenSubList(CatalogListTarget.Director(ref.id, ref.name)) }) else null
                                    )
                                )
                            }
                            detail.maker?.let { ref ->
                                add(
                                    Triple(
                                        "制作商",
                                        ref.name,
                                        if (ref.id.isNotBlank()) ({ onOpenSubList(CatalogListTarget.Maker(ref.id, ref.name)) }) else null
                                    )
                                )
                            }
                            detail.label?.let { ref ->
                                add(
                                    Triple(
                                        "发行商",
                                        ref.name,
                                        if (ref.id.isNotBlank()) ({ onOpenSubList(CatalogListTarget.Label(ref.id, ref.name)) }) else null
                                    )
                                )
                            }
                        }
                        if (rows.isNotEmpty()) {
                            IosGroupedCard {
                                rows.forEachIndexed { idx, (label, value, action) ->
                                    IosGroupedRow(first = idx == 0, last = idx == rows.lastIndex) {
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .then(
                                                    if (action != null) Modifier.clickable(onClick = action)
                                                    else Modifier
                                                )
                                                .padding(horizontal = 14.dp, vertical = 11.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.SpaceBetween
                                        ) {
                                            Text(
                                                text = label,
                                                color = IosColors.Muted,
                                                fontSize = 13.sp,
                                                modifier = Modifier.width(72.dp)
                                            )
                                            Text(
                                                text = value,
                                                color = if (action != null) IosColors.Blue else IosColors.Label,
                                                fontSize = 14.sp,
                                                fontWeight = FontWeight.Medium,
                                                modifier = Modifier.weight(1f)
                                            )
                                            if (action != null) {
                                                Icon(
                                                    imageVector = Icons.Rounded.ChevronRight,
                                                    contentDescription = null,
                                                    tint = IosColors.Muted,
                                                    modifier = Modifier.size(18.dp)
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }

                    // Preview thumbnails (速览图)
                    if (detail.previewImages.isNotEmpty()) {
                        item {
                            val previewUrls = remember(detail.previewImages) {
                                detail.previewImages.map { it.fullUrl }
                            }
                            IosGroupedCard {
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(14.dp),
                                    verticalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    Text(
                                        text = "速览图 (${detail.previewImages.size})",
                                        fontSize = 14.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = IosColors.Label
                                    )
                                    if (textOnlyMode) {
                                        FlowRow(
                                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                                            verticalArrangement = Arrangement.spacedBy(8.dp)
                                        ) {
                                            detail.previewImages.forEachIndexed { idx, _ ->
                                                CatalogChip(
                                                    label = "图 ${idx + 1}",
                                                    accent = true,
                                                    onClick = {
                                                        fullscreenGallery = FullscreenGalleryState(
                                                            imageUrls = previewUrls,
                                                            initialIndex = idx,
                                                            title = "查看速览图"
                                                        )
                                                    }
                                                )
                                            }
                                        }
                                    } else {
                                        LazyRow(
                                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                                        ) {
                                            itemsIndexed(detail.previewImages) { idx, preview ->
                                                Box(
                                                    modifier = Modifier
                                                        .size(width = 140.dp, height = 94.dp)
                                                        .clip(RoundedCornerShape(8.dp))
                                                        .background(IosColors.Fill)
                                                        .clickable {
                                                            fullscreenGallery = FullscreenGalleryState(
                                                                imageUrls = previewUrls,
                                                                initialIndex = idx,
                                                                title = "查看速览图"
                                                            )
                                                        }
                                                ) {
                                                    AsyncImage(
                                                        model = ImageRequest.Builder(context)
                                                            .data(preview.thumbUrl)
                                                            .crossfade(true)
                                                            .build(),
                                                        contentDescription = "速览图 ${idx + 1}",
                                                        contentScale = ContentScale.Crop,
                                                        modifier = Modifier.fillMaxSize()
                                                    )
                                                    Text(
                                                        text = "${idx + 1}/${detail.previewImages.size}",
                                                        color = Color.White,
                                                        fontSize = 10.sp,
                                                        fontWeight = FontWeight.SemiBold,
                                                        modifier = Modifier
                                                            .align(Alignment.BottomEnd)
                                                            .padding(4.dp)
                                                            .clip(RoundedCornerShape(4.dp))
                                                            .background(Color.Black.copy(alpha = 0.55f))
                                                            .padding(horizontal = 5.dp, vertical = 1.dp)
                                                    )
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }

                    // Cast
                    if (detail.cast.isNotEmpty()) {
                        item {
                            IosGroupedCard {
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(14.dp),
                                    verticalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    Text(
                                        text = "演员",
                                        fontSize = 14.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = IosColors.Label
                                    )
                                    FlowRow(
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        verticalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        detail.cast.forEach { star ->
                                            CatalogChip(
                                                label = star.name,
                                                accent = true,
                                                onClick = {
                                                    if (star.id.isNotBlank()) {
                                                        onOpenSubList(CatalogListTarget.Star(star.id, star.name))
                                                    }
                                                }
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }

                    // Genres
                    if (detail.genres.isNotEmpty()) {
                        item {
                            IosGroupedCard {
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(14.dp),
                                    verticalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    Text(
                                        text = "类别",
                                        fontSize = 14.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = IosColors.Label
                                    )
                                    FlowRow(
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        verticalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        detail.genres.forEach { genre ->
                                            CatalogChip(
                                                label = genre.name,
                                                onClick = {
                                                    if (genre.id.isNotBlank()) {
                                                        onOpenSubList(CatalogListTarget.Genre(genre.id, genre.name))
                                                    }
                                                }
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                    }
                    }
                    }
                }
                else -> CatalogLoadingState()
            }
        }
    }
}

private val CommentUrlRegex = Regex("""https?://[^\s<>"'\]）)。，；！？」』]+""")
private const val TrailingUrlPunctuation = ".,;:!?)]}"

internal fun findHttpUrls(text: String): List<Pair<IntRange, String>> {
    if (text.isEmpty() || !text.contains("http")) return emptyList()
    return CommentUrlRegex.findAll(text).mapNotNull { match ->
        var end = match.range.last
        while (end >= match.range.first && text[end] in TrailingUrlPunctuation) {
            end--
        }
        if (end < match.range.first) null
        else {
            val range = match.range.first..end
            val url = text.substring(range)
            if (url.length > "https://".length || (url.startsWith("http://") && url.length > "http://".length)) {
                range to url
            } else {
                null
            }
        }
    }.toList()
}
