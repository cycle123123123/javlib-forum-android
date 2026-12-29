package com.javlib.forum.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Movie
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.javlib.forum.data.model.VideoItem
import com.javlib.forum.data.model.VideoListPage
import com.javlib.forum.ui.theme.IosColors
import com.javlib.forum.ui.theme.IosHairline

@Composable
internal fun VideoListContent(
    page: VideoListPage?,
    isLoading: Boolean,
    error: String?,
    isCloudflareError: Boolean = false,
    textOnlyMode: Boolean,
    showRankBadges: Boolean = false,
    resetScrollKey: String = "",
    onRetry: () -> Unit,
    onVerify: () -> Unit,
    onLoadPage: (Int) -> Unit,
    onOpenVideo: (VideoItem) -> Unit
) {
    val gridState = rememberLazyGridState()
    val listState = rememberLazyListState()
    val scrollKey = "$resetScrollKey/$textOnlyMode"
    var previousScrollKey by rememberSaveable { mutableStateOf(scrollKey) }
    LaunchedEffect(scrollKey) {
        if (scrollKey != previousScrollKey) {
            previousScrollKey = scrollKey
            if (page != null) {
                if (textOnlyMode) listState.scrollToItem(0) else gridState.scrollToItem(0)
            }
        }
    }

    val codeCounts = remember(page?.items) {
        page?.items?.groupingBy { it.code }?.eachCount().orEmpty()
    }

    when {
        isLoading && page == null -> CatalogLoadingState()
        error != null && page == null -> CatalogErrorState(
            message = error,
            isCloudflareError = isCloudflareError,
            onRetry = onRetry,
            onVerify = onVerify
        )
        page != null && page.items.isEmpty() && !isLoading && error == null -> CatalogEmptyState("暂无影片数据")
        page != null -> Column(modifier = Modifier.fillMaxSize()) {
            if (isLoading) {
                LinearProgressIndicator(
                    modifier = Modifier.fillMaxWidth(),
                    color = IosColors.Blue,
                    trackColor = IosColors.BlueSoft
                )
            } else if (error != null) {
                CatalogInlineErrorBanner(
                    message = error,
                    isCloudflareError = isCloudflareError,
                    onRetry = onRetry,
                    onVerify = onVerify
                )
            }
            Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                if (textOnlyMode) {
                    LazyColumn(
                        state = listState,
                        contentPadding = PaddingValues(vertical = 8.dp, horizontal = 10.dp),
                        modifier = Modifier.fillMaxSize()
                    ) {
                        itemsIndexed(page.items, key = { _, v -> v.videoId }) { index, video ->
                            val isFirst = index == 0
                            val isLast = index == page.items.lastIndex
                            val displayCode = formatVideoCodeLabel(video.code, video.videoId, codeCounts)
                            val rank = if (showRankBadges) computeCatalogRank(page, index) else null
                            VideoCompactRow(
                                video = video,
                                displayCode = displayCode,
                                rank = rank,
                                isFirst = isFirst,
                                isLast = isLast,
                                onClick = { onOpenVideo(video) }
                            )
                        }
                    }
                } else {
                    LazyVerticalGrid(
                        state = gridState,
                        columns = GridCells.Fixed(2),
                        contentPadding = PaddingValues(10.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier.fillMaxSize()
                    ) {
                        items(page.items.size, key = { idx -> page.items[idx].videoId }) { index ->
                            val video = page.items[index]
                            val displayCode = formatVideoCodeLabel(video.code, video.videoId, codeCounts)
                            val rank = if (showRankBadges) computeCatalogRank(page, index) else null
                            VideoGridCard(
                                video = video,
                                displayCode = displayCode,
                                rank = rank,
                                textOnlyMode = false,
                                onClick = { onOpenVideo(video) }
                            )
                        }
                    }
                }
            }
            if (page.totalPages > 1 || page.hasNextPage || page.currentPage > 1) {
                CatalogPaginationBar(
                    currentPage = page.currentPage,
                    totalPages = page.totalPages,
                    hasNextPage = page.hasNextPage,
                    enabled = !isLoading,
                    onLoadPage = onLoadPage
                )
            }
        }
        else -> CatalogLoadingState()
    }
}

internal fun formatVideoCodeLabel(
    code: String,
    videoId: String,
    codeCounts: Map<String, Int>
): String {
    if (code.isBlank()) return ""
    val count = codeCounts[code] ?: 0
    return if (count > 1 && videoId.isNotBlank()) {
        "$code · ${videoId.takeLast(4)}"
    } else {
        code
    }
}

internal fun computeCatalogRank(page: VideoListPage, index: Int): Int? {
    if (index < 0 || index >= page.items.size || page.items.isEmpty()) return null
    return when {
        page.currentPage <= 1 -> index + 1
        page.hasNextPage -> (page.currentPage - 1) * page.items.size + index + 1
        else -> null
    }
}


@Composable
private fun VideoRankBadge(
    rank: Int,
    overImage: Boolean,
    modifier: Modifier = Modifier
) {
    val (badgeColor, textColor) = rankBadgeColors(rank) ?: if (overImage) {
        Color.Black.copy(alpha = 0.62f) to Color.White
    } else {
        IosColors.Fill to IosColors.Muted
    }
    val borderColor = if (overImage) {
        when (rank) {
            1, 2, 3 -> Color.Black.copy(alpha = 0.2f)
            else -> Color.White.copy(alpha = 0.28f)
        }
    } else {
        null
    }
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(6.dp))
            .background(badgeColor)
            .then(
                if (borderColor != null) {
                    Modifier.border(0.5.dp, borderColor, RoundedCornerShape(6.dp))
                } else {
                    Modifier
                }
            )
            .padding(horizontal = 6.dp, vertical = 2.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = "#$rank",
            color = textColor,
            fontSize = 10.sp,
            fontWeight = FontWeight.Bold
        )
    }
}

@Composable
private fun VideoCompactRow(
    video: VideoItem,
    displayCode: String,
    rank: Int?,
    isFirst: Boolean,
    isLast: Boolean,
    onClick: () -> Unit
) {
    val shape = when {
        isFirst && isLast -> RoundedCornerShape(12.dp)
        isFirst -> RoundedCornerShape(topStart = 12.dp, topEnd = 12.dp)
        isLast -> RoundedCornerShape(bottomStart = 12.dp, bottomEnd = 12.dp)
        else -> RoundedCornerShape(0.dp)
    }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(IosColors.Surface)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(onClick = onClick)
                .padding(horizontal = 12.dp, vertical = 9.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(3.dp)
            ) {
                if (rank != null || displayCode.isNotBlank()) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        if (rank != null) {
                            VideoRankBadge(rank = rank, overImage = false)
                        }
                        if (displayCode.isNotBlank()) {
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(5.dp))
                                    .background(IosColors.BlueSoft)
                                    .padding(horizontal = 6.dp, vertical = 1.dp)
                            ) {
                                Text(
                                    text = displayCode,
                                    color = IosColors.Blue,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                }
                Text(
                    text = video.title.ifBlank { video.code.ifBlank { video.videoId } },
                    color = IosColors.Label,
                    fontSize = 13.sp,
                    lineHeight = 17.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Icon(
                imageVector = Icons.Rounded.ChevronRight,
                contentDescription = null,
                tint = IosColors.Muted,
                modifier = Modifier.size(18.dp)
            )
        }
        if (!isLast) {
            IosHairline(modifier = Modifier.padding(start = 12.dp))
        }
    }
}

@Composable
internal fun VideoGridCard(
    video: VideoItem,
    textOnlyMode: Boolean,
    displayCode: String = video.code,
    rank: Int? = null,
    onClick: () -> Unit
) {
    val context = LocalContext.current
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(IosColors.Surface)
            .border(0.5.dp, IosColors.Hairline, RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(0.95f)
                .background(IosColors.Fill),
            contentAlignment = Alignment.Center
        ) {
            if (!textOnlyMode && video.coverUrl.isNotBlank()) {
                AsyncImage(
                    model = ImageRequest.Builder(context)
                        .data(video.coverUrl)
                        .crossfade(true)
                        .build(),
                    contentDescription = video.title,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                )
            } else {
                Icon(
                    imageVector = Icons.Rounded.Movie,
                    contentDescription = null,
                    tint = IosColors.Muted,
                    modifier = Modifier.size(30.dp)
                )
            }
            if (rank != null) {
                VideoRankBadge(
                    rank = rank,
                    overImage = true,
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(6.dp)
                )
            }
        }
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 6.dp),
            verticalArrangement = Arrangement.spacedBy(3.dp)
        ) {
            if (displayCode.isNotBlank()) {
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(5.dp))
                        .background(IosColors.BlueSoft)
                        .padding(horizontal = 6.dp, vertical = 1.dp)
                ) {
                    Text(
                        text = displayCode,
                        color = IosColors.Blue,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
            Text(
                text = video.title.ifBlank { video.code.ifBlank { video.videoId } },
                color = IosColors.Label,
                fontSize = 12.sp,
                lineHeight = 16.sp,
                minLines = 2,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}
