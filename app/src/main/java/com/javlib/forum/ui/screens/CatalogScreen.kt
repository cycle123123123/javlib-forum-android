package com.javlib.forum.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ChevronLeft
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Movie
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import coil.compose.SubcomposeAsyncImage
import coil.request.ImageRequest
import com.javlib.forum.data.model.CatalogListTarget
import com.javlib.forum.data.model.CatalogSearchType
import com.javlib.forum.data.model.CatalogSection
import com.javlib.forum.data.model.GenreGroup
import com.javlib.forum.data.model.StarItem
import com.javlib.forum.data.model.StarListPage
import com.javlib.forum.data.model.VideoItem
import com.javlib.forum.data.model.VideoListPage
import com.javlib.forum.ui.theme.IosColors
import com.javlib.forum.ui.theme.IosGroupedCard
import com.javlib.forum.ui.theme.IosHairline
import com.javlib.forum.ui.theme.IosSearchBar
import com.javlib.forum.ui.theme.IosSegmentedControl
import com.javlib.forum.ui.viewmodel.CatalogUiState

private val AlphabetPrefixes = ('A'..'Z').map { it.toString() }

@Composable
fun CatalogScreen(
    state: CatalogUiState,
    textOnlyMode: Boolean,
    onSelectSection: (CatalogSection) -> Unit,
    onSelectMode: (Int) -> Unit,
    onLoadPage: (Int) -> Unit,
    onRefresh: () -> Unit,
    onSelectStarPrefix: (String) -> Unit,
    onSearchTypeChange: (CatalogSearchType) -> Unit,
    onSearchKeywordChange: (String) -> Unit,
    onSearchSubmit: () -> Unit,
    onSelectSearchHistory: (String) -> Unit,
    onClearSearchHistory: () -> Unit,
    onOpenSubList: (CatalogListTarget) -> Unit,
    onOpenVideo: (VideoItem) -> Unit,
    onOpenVerify: () -> Unit
) {
    val pillListState = rememberLazyListState()
    LaunchedEffect(state.activeSection) {
        val idx = CatalogSection.entries.indexOf(state.activeSection)
        if (idx >= 0) {
            pillListState.animateScrollToItem(idx)
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(IosColors.Background)
    ) {
        // Top header
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(IosColors.Glass)
                .padding(horizontal = 16.dp, vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = "影片库",
                fontSize = 20.sp,
                fontWeight = FontWeight.Bold,
                color = IosColors.Label,
                modifier = Modifier.padding(vertical = 2.dp)
            )
            if (state.activeSection != CatalogSection.ADVANCED_SEARCH) {
                IconButton(
                    onClick = onRefresh,
                    modifier = Modifier.size(40.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Refresh,
                        contentDescription = "刷新",
                        tint = IosColors.Blue
                    )
                }
            }
        }
        IosHairline()

        // Horizontal section selector pills with soft horizontal edge fades
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .background(IosColors.Surface)
        ) {
            LazyRow(
                state = pillListState,
                modifier = Modifier.fillMaxWidth(),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 5.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                items(CatalogSection.entries) { section ->
                    val selected = section == state.activeSection
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(16.dp))
                            .background(if (selected) IosColors.Blue else IosColors.Fill)
                            .clickable { onSelectSection(section) }
                            .padding(horizontal = 12.dp, vertical = 5.dp)
                    ) {
                        Text(
                            text = section.label,
                            color = if (selected) Color.White else IosColors.Label,
                            fontSize = 13.sp,
                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium
                        )
                    }
                }
            }
            HorizontalScrollEdgeFade(surfaceColor = IosColors.Surface, modifier = Modifier.matchParentSize())
        }

        // Mode segmented control for video sections
        if (state.activeSection.hasModeToggle) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(IosColors.Surface)
                    .padding(horizontal = 12.dp, vertical = 4.dp)
            ) {
                IosSegmentedControl(
                    options = listOf(state.activeSection.mode1Label, state.activeSection.mode2Label),
                    selectedIndex = (state.sectionMode - 1).coerceIn(0, 1),
                    onSelect = { idx -> onSelectMode(idx + 1) }
                )
            }
        }
        IosHairline()

        // Body content
        Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
            when (state.activeSection) {
                CatalogSection.ADVANCED_SEARCH -> AdvancedSearchContent(
                    searchType = state.searchType,
                    keyword = state.searchKeyword,
                    searchHistory = state.searchHistory,
                    genreGroups = state.genreGroups,
                    onSearchTypeChange = onSearchTypeChange,
                    onKeywordChange = onSearchKeywordChange,
                    onSubmit = onSearchSubmit,
                    onSelectHistory = onSelectSearchHistory,
                    onClearHistory = onClearSearchHistory,
                    onOpenGenres = { onSelectSection(CatalogSection.GENRES) },
                    onOpenStarDirectory = { onSelectSection(CatalogSection.STAR_DIRECTORY) },
                    onOpenGenre = { id, name -> onOpenSubList(CatalogListTarget.Genre(id, name)) }
                )

                CatalogSection.GENRES -> GenresSectionContent(
                    groups = state.genreGroups,
                    isLoading = state.isLoadingMain,
                    error = state.mainError,
                    isCloudflareError = state.mainIsCloudflareError,
                    onRetry = onRefresh,
                    onVerify = onOpenVerify,
                    onSelectGenre = { id, name -> onOpenSubList(CatalogListTarget.Genre(id, name)) }
                )

                CatalogSection.STAR_RANKING -> StarListContent(
                    page = state.starRankingPage,
                    isLoading = state.isLoadingMain,
                    error = state.mainError,
                    isCloudflareError = state.mainIsCloudflareError,
                    textOnlyMode = textOnlyMode,
                    showRank = true,
                    twoColumn = false,
                    resetScrollKey = "${state.activeSection.name}_${state.starRankingPage?.currentPage ?: 0}",
                    onRetry = onRefresh,
                    onVerify = onOpenVerify,
                    onLoadPage = onLoadPage,
                    onSelectStar = { star -> onOpenSubList(CatalogListTarget.Star(star.starId, star.name)) }
                )

                CatalogSection.STAR_DIRECTORY -> Column(modifier = Modifier.fillMaxSize()) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(IosColors.Surface)
                    ) {
                        LazyRow(
                            modifier = Modifier.fillMaxWidth(),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 7.dp),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            items(AlphabetPrefixes) { letter ->
                                val selected = letter == state.starPrefix
                                Box(
                                    modifier = Modifier
                                        .size(34.dp)
                                        .clip(CircleShape)
                                        .background(if (selected) IosColors.Blue else IosColors.Fill)
                                        .clickable { onSelectStarPrefix(letter) },
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(
                                        text = letter,
                                        color = if (selected) Color.White else IosColors.Label,
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                }
                            }
                        }
                        HorizontalScrollEdgeFade(surfaceColor = IosColors.Surface, modifier = Modifier.matchParentSize())
                    }
                    IosHairline()
                    Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                        StarListContent(
                            page = state.starDirectoryPage,
                            isLoading = state.isLoadingMain,
                            error = state.mainError,
                            isCloudflareError = state.mainIsCloudflareError,
                            textOnlyMode = textOnlyMode,
                            showRank = false,
                            twoColumn = true,
                            resetScrollKey = "${state.activeSection.name}_${state.starPrefix}_${state.starDirectoryPage?.currentPage ?: 0}",
                            onRetry = onRefresh,
                            onVerify = onOpenVerify,
                            onLoadPage = onLoadPage,
                            onSelectStar = { star -> onOpenSubList(CatalogListTarget.Star(star.starId, star.name)) }
                        )
                    }
                }

                else -> VideoListContent(
                    page = state.videoListPage,
                    isLoading = state.isLoadingMain,
                    error = state.mainError,
                    isCloudflareError = state.mainIsCloudflareError,
                    textOnlyMode = textOnlyMode,
                    showRankBadges = state.activeSection == CatalogSection.MOST_WANTED ||
                        state.activeSection == CatalogSection.BEST_RATED,
                    resetScrollKey = "${state.activeSection.name}_${state.sectionMode}_${state.videoListPage?.currentPage ?: 0}",
                    onRetry = onRefresh,
                    onVerify = onOpenVerify,
                    onLoadPage = onLoadPage,
                    onOpenVideo = onOpenVideo
                )
            }
        }
    }
}

@Composable
private fun HorizontalScrollEdgeFade(surfaceColor: Color, modifier: Modifier = Modifier) {
    Box(modifier = modifier) {
        Box(
            modifier = Modifier
                .align(Alignment.CenterStart)
                .width(14.dp)
                .fillMaxHeight()
                .background(Brush.horizontalGradient(listOf(surfaceColor, Color.Transparent)))
        )
        Box(
            modifier = Modifier
                .align(Alignment.CenterEnd)
                .width(14.dp)
                .fillMaxHeight()
                .background(Brush.horizontalGradient(listOf(Color.Transparent, surfaceColor)))
        )
    }
}

@Composable
internal fun CatalogInlineErrorBanner(
    message: String,
    isCloudflareError: Boolean,
    onRetry: () -> Unit,
    onVerify: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(IosColors.RedSoft)
            .padding(horizontal = 12.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Text(
            text = message,
            color = IosColors.Red,
            fontSize = 12.sp,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f)
        )
        TextButton(onClick = onRetry, contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp)) {
            Text("重试", color = IosColors.Blue, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
        }
        if (isCloudflareError) {
            TextButton(onClick = onVerify, contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp)) {
                Text("验证", color = IosColors.Orange, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
            }
        }
    }
}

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
    val (badgeColor, textColor) = when (rank) {
        1 -> Color(0xFFFFC93C) to Color(0xFF3A2A00)
        2 -> Color(0xFFD5D9E0) to Color(0xFF22252A)
        3 -> Color(0xFFD99457) to Color(0xFF2D1600)
        else -> if (overImage) {
            Color.Black.copy(alpha = 0.62f) to Color.White
        } else {
            IosColors.Fill to IosColors.Muted
        }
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

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun GenresSectionContent(
    groups: List<GenreGroup>,
    isLoading: Boolean,
    error: String?,
    isCloudflareError: Boolean,
    onRetry: () -> Unit,
    onVerify: () -> Unit,
    onSelectGenre: (id: String, name: String) -> Unit
) {
    var filterQuery by remember { mutableStateOf("") }
    val filteredGroups = remember(groups, filterQuery) {
        val q = filterQuery.trim()
        if (q.isEmpty()) groups
        else groups.mapNotNull { group ->
            val matched = group.genres.filter { it.name.contains(q, ignoreCase = true) }
            if (matched.isEmpty()) null else group.copy(genres = matched)
        }
    }

    when {
        isLoading && groups.isEmpty() -> CatalogLoadingState()
        error != null && groups.isEmpty() -> CatalogErrorState(error, isCloudflareError, onRetry, onVerify)
        groups.isEmpty() -> CatalogEmptyState("暂无分类数据")
        else -> Column(modifier = Modifier.fillMaxSize()) {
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
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(IosColors.Surface)
                    .padding(horizontal = 12.dp, vertical = 8.dp)
            ) {
                IosSearchBar(
                    value = filterQuery,
                    onValueChange = { filterQuery = it },
                    placeholder = "筛选分类标签...",
                    onClear = { filterQuery = "" }
                )
            }
            IosHairline()
            if (filteredGroups.isEmpty()) {
                CatalogEmptyState("未找到匹配「$filterQuery」的分类")
            } else {
                LazyColumn(
                    contentPadding = PaddingValues(12.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    modifier = Modifier.weight(1f).fillMaxWidth()
                ) {
                    itemsIndexed(filteredGroups, key = { idx, g -> "${idx}_${g.title}" }) { _, group ->
                        IosGroupedCard {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(12.dp),
                                verticalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Text(
                                    text = "${group.title} (${group.genres.size})",
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = IosColors.Label
                                )
                                FlowRow(
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    group.genres.forEach { genre ->
                                        CatalogChip(
                                            label = genre.name,
                                            onClick = { onSelectGenre(genre.id, genre.name) }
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

@Composable
private fun StarListContent(
    page: StarListPage?,
    isLoading: Boolean,
    error: String?,
    isCloudflareError: Boolean,
    textOnlyMode: Boolean,
    showRank: Boolean,
    twoColumn: Boolean,
    resetScrollKey: String,
    onRetry: () -> Unit,
    onVerify: () -> Unit,
    onLoadPage: (Int) -> Unit,
    onSelectStar: (StarItem) -> Unit
) {
    val context = LocalContext.current
    val listState = rememberLazyListState()
    val gridState = rememberLazyGridState()
    val scrollKey = "$resetScrollKey/$twoColumn"
    var previousScrollKey by rememberSaveable { mutableStateOf(scrollKey) }
    LaunchedEffect(scrollKey) {
        if (scrollKey != previousScrollKey) {
            previousScrollKey = scrollKey
            if (page != null) {
                if (twoColumn) gridState.scrollToItem(0) else listState.scrollToItem(0)
            }
        }
    }

    when {
        isLoading && page == null -> CatalogLoadingState()
        error != null && page == null -> CatalogErrorState(error, isCloudflareError, onRetry, onVerify)
        page != null && page.items.isEmpty() && !isLoading && error == null -> CatalogEmptyState("暂无演员数据")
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
                if (twoColumn) {
                    LazyVerticalGrid(
                        state = gridState,
                        columns = GridCells.Fixed(2),
                        contentPadding = PaddingValues(12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.fillMaxSize()
                    ) {
                        items(page.items, key = { it.starId }) { star ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(IosColors.Surface)
                                    .border(0.5.dp, IosColors.Hairline, RoundedCornerShape(10.dp))
                                    .clickable { onSelectStar(star) }
                                    .padding(horizontal = 10.dp, vertical = 12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Text(
                                    text = star.name,
                                    color = IosColors.Label,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Medium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f)
                                )
                                Icon(
                                    imageVector = Icons.Rounded.ChevronRight,
                                    contentDescription = null,
                                    tint = IosColors.Muted,
                                    modifier = Modifier.size(16.dp)
                                )
                            }
                        }
                    }
                } else {
                    LazyColumn(
                        state = listState,
                        contentPadding = PaddingValues(12.dp),
                        modifier = Modifier.fillMaxSize()
                    ) {
                        itemsIndexed(page.items, key = { _, s -> s.starId }) { idx, star ->
                            val isFirst = idx == 0
                            val isLast = idx == page.items.lastIndex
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
                                        .clickable { onSelectStar(star) }
                                        .padding(horizontal = 14.dp, vertical = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    if (showRank && star.rank != null) {
                                        val (badgeColor, textColor) = when (star.rank) {
                                            1 -> Color(0xFFFFC93C) to Color(0xFF3A2A00)
                                            2 -> Color(0xFFD5D9E0) to Color(0xFF22252A)
                                            3 -> Color(0xFFD99457) to Color(0xFF2D1600)
                                            else -> IosColors.Fill to IosColors.Muted
                                        }
                                        Box(
                                            modifier = Modifier
                                                .width(34.dp)
                                                .clip(RoundedCornerShape(8.dp))
                                                .background(badgeColor)
                                                .padding(vertical = 3.dp),
                                            contentAlignment = Alignment.Center
                                        ) {
                                            Text(
                                                text = "#${star.rank}",
                                                color = textColor,
                                                fontSize = 12.sp,
                                                fontWeight = FontWeight.Bold
                                            )
                                        }
                                    }
                                    if (!textOnlyMode) {
                                        if (star.avatarUrl.isNotBlank()) {
                                            SubcomposeAsyncImage(
                                                model = ImageRequest.Builder(context)
                                                    .data(star.avatarUrl)
                                                    .crossfade(true)
                                                    .build(),
                                                contentDescription = star.name,
                                                contentScale = ContentScale.Crop,
                                                loading = {
                                                    Box(
                                                        modifier = Modifier
                                                            .fillMaxSize()
                                                            .background(IosColors.Fill),
                                                        contentAlignment = Alignment.Center
                                                    ) {
                                                        Icon(
                                                            imageVector = Icons.Rounded.Person,
                                                            contentDescription = null,
                                                            tint = IosColors.Muted,
                                                            modifier = Modifier.size(18.dp)
                                                        )
                                                    }
                                                },
                                                error = {
                                                    Box(
                                                        modifier = Modifier
                                                            .fillMaxSize()
                                                            .background(IosColors.Fill),
                                                        contentAlignment = Alignment.Center
                                                    ) {
                                                        Icon(
                                                            imageVector = Icons.Rounded.Person,
                                                            contentDescription = null,
                                                            tint = IosColors.Muted,
                                                            modifier = Modifier.size(18.dp)
                                                        )
                                                    }
                                                },
                                                modifier = Modifier
                                                    .size(36.dp)
                                                    .clip(CircleShape)
                                                    .background(IosColors.Fill)
                                            )
                                        } else {
                                            Box(
                                                modifier = Modifier
                                                    .size(36.dp)
                                                    .clip(CircleShape)
                                                    .background(IosColors.Fill),
                                                contentAlignment = Alignment.Center
                                            ) {
                                                Icon(
                                                    imageVector = Icons.Rounded.Person,
                                                    contentDescription = null,
                                                    tint = IosColors.Muted,
                                                    modifier = Modifier.size(18.dp)
                                                )
                                            }
                                        }
                                    }
                                    Text(
                                        text = star.name,
                                        color = IosColors.Label,
                                        fontSize = 15.sp,
                                        fontWeight = FontWeight.Medium,
                                        modifier = Modifier.weight(1f)
                                    )
                                    Icon(
                                        imageVector = Icons.Rounded.ChevronRight,
                                        contentDescription = null,
                                        tint = IosColors.Muted,
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                                if (!isLast) {
                                    IosHairline(modifier = Modifier.padding(start = 14.dp))
                                }
                            }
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

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AdvancedSearchContent(
    searchType: CatalogSearchType,
    keyword: String,
    searchHistory: List<String>,
    genreGroups: List<GenreGroup>,
    onSearchTypeChange: (CatalogSearchType) -> Unit,
    onKeywordChange: (String) -> Unit,
    onSubmit: () -> Unit,
    onSelectHistory: (String) -> Unit,
    onClearHistory: () -> Unit,
    onOpenGenres: () -> Unit,
    onOpenStarDirectory: () -> Unit,
    onOpenGenre: (id: String, name: String) -> Unit
) {
    LazyColumn(
        contentPadding = PaddingValues(12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
        modifier = Modifier.fillMaxSize()
    ) {
        item {
            IosGroupedCard {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = "影片进阶搜索",
                        fontSize = 16.sp,
                        fontWeight = FontWeight.Bold,
                        color = IosColors.Label
                    )
                    IosSearchBar(
                        value = keyword,
                        onValueChange = onKeywordChange,
                        placeholder = "输入识别码，如 YAKO-104 或 SSIS",
                        onSearch = onSubmit,
                        onClear = { onKeywordChange("") }
                    )
                    Button(
                        onClick = onSubmit,
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(12.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = IosColors.Blue)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Search,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("按识别码搜索", fontWeight = FontWeight.SemiBold)
                    }
                    Text(
                        text = "提示：输入完整识别码将直接打开详情页；输入厂牌前缀（如 SSIS）可浏览匹配列表。也可通过「演员名鉴」或「依分类」快速浏览。",
                        color = IosColors.Muted,
                        fontSize = 12.sp,
                        lineHeight = 17.sp
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedButton(
                            onClick = onOpenStarDirectory,
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(10.dp)
                        ) {
                            Text("演员名鉴", fontSize = 12.sp, color = IosColors.Blue)
                        }
                        OutlinedButton(
                            onClick = onOpenGenres,
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(10.dp)
                        ) {
                            Text("依分类浏览", fontSize = 12.sp, color = IosColors.Blue)
                        }
                    }
                }
            }
        }

        if (searchHistory.isNotEmpty()) {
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
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.History,
                                    contentDescription = null,
                                    tint = IosColors.Muted,
                                    modifier = Modifier.size(16.dp)
                                )
                                Text(
                                    text = "最近搜索",
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = IosColors.Label
                                )
                            }
                            TextButton(onClick = onClearHistory) {
                                Text("清空", color = IosColors.Muted, fontSize = 12.sp)
                            }
                        }
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            searchHistory.forEach { kw ->
                                CatalogChip(label = kw, accent = true, onClick = { onSelectHistory(kw) })
                            }
                        }
                    }
                }
            }
        }

        item {
            IosGroupedCard {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = "按分类浏览",
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Bold,
                            color = IosColors.Label
                        )
                        TextButton(onClick = onOpenGenres) {
                            Text("查看全部分类", color = IosColors.Blue, fontSize = 13.sp)
                        }
                    }
                    val quickGenres = remember(genreGroups) {
                        genreGroups.flatMap { it.genres }.take(12)
                    }
                    if (quickGenres.isNotEmpty()) {
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            quickGenres.forEach { genre ->
                                CatalogChip(
                                    label = genre.name,
                                    onClick = { onOpenGenre(genre.id, genre.name) }
                                )
                            }
                        }
                    } else {
                        Text(
                            text = "点击右上角「查看全部分类」加载完整分类标签。",
                            color = IosColors.Muted,
                            fontSize = 12.sp
                        )
                    }
                }
            }
        }
    }
}

@Composable
internal fun CatalogChip(
    label: String,
    accent: Boolean = false,
    onClick: () -> Unit
) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(10.dp))
            .background(if (accent) IosColors.Blue.copy(alpha = 0.12f) else IosColors.Fill)
            .clickable(onClick = onClick)
            .padding(horizontal = 11.dp, vertical = 7.dp)
    ) {
        Text(
            text = label,
            color = if (accent) IosColors.Blue else IosColors.Label,
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium
        )
    }
}

@Composable
internal fun CatalogPaginationBar(
    currentPage: Int,
    totalPages: Int,
    hasNextPage: Boolean,
    enabled: Boolean,
    onLoadPage: (Int) -> Unit
) {
    val safeTotal = totalPages.coerceAtLeast(currentPage)
    var showJump by remember { mutableStateOf(false) }
    var jumpInput by remember { mutableStateOf(currentPage.toString()) }

    if (showJump) {
        JumpPageDialog(
            currentPage = currentPage,
            totalPages = safeTotal,
            jumpInput = jumpInput,
            firstPageLabel = "首页",
            onInputChange = { jumpInput = it },
            onDismiss = { showJump = false },
            onLoadPage = onLoadPage
        )
    }

    Column(modifier = Modifier.fillMaxWidth().background(IosColors.Glass)) {
        IosHairline()
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            TextButton(
                onClick = { onLoadPage((currentPage - 1).coerceAtLeast(1)) },
                enabled = enabled && currentPage > 1
            ) {
                Icon(Icons.Rounded.ChevronLeft, contentDescription = null, modifier = Modifier.size(18.dp))
                Text("上一页", fontSize = 13.sp)
            }
            Text(
                text = "$currentPage / $safeTotal",
                color = IosColors.Blue,
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .clickable(enabled = enabled && safeTotal > 1) {
                        jumpInput = currentPage.toString()
                        showJump = true
                    }
                    .padding(horizontal = 12.dp, vertical = 8.dp)
            )
            TextButton(
                onClick = { onLoadPage(currentPage + 1) },
                enabled = enabled && (hasNextPage || currentPage < safeTotal)
            ) {
                Text("下一页", fontSize = 13.sp)
                Icon(Icons.Rounded.ChevronRight, contentDescription = null, modifier = Modifier.size(18.dp))
            }
        }
    }
}

@Composable
internal fun CatalogLoadingState() {
    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            CircularProgressIndicator(color = IosColors.Blue)
            Text("加载中...", color = IosColors.Muted, fontSize = 13.sp)
        }
    }
}

@Composable
internal fun CatalogEmptyState(message: String) {
    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Text(
            text = message,
            color = IosColors.Muted,
            fontSize = 14.sp,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(24.dp)
        )
    }
}

@Composable
internal fun CatalogErrorState(
    message: String,
    isCloudflareError: Boolean = false,
    onRetry: () -> Unit,
    onVerify: () -> Unit
) {
    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier.padding(24.dp)
        ) {
            Text(
                text = message,
                color = IosColors.Muted,
                fontSize = 14.sp,
                textAlign = TextAlign.Center
            )
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Button(
                    onClick = onRetry,
                    colors = ButtonDefaults.buttonColors(containerColor = IosColors.Blue)
                ) {
                    Text("重试")
                }
                if (isCloudflareError) {
                    Button(
                        onClick = onVerify,
                        colors = ButtonDefaults.buttonColors(containerColor = IosColors.Orange)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Shield,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("去验证")
                    }
                }
            }
        }
    }
}
