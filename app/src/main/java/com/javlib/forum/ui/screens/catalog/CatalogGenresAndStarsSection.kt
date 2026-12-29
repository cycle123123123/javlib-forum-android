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
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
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
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.SubcomposeAsyncImage
import coil.request.ImageRequest
import com.javlib.forum.data.model.GenreGroup
import com.javlib.forum.data.model.StarItem
import com.javlib.forum.data.model.StarListPage
import com.javlib.forum.ui.theme.IosColors
import com.javlib.forum.ui.theme.IosGroupedCard
import com.javlib.forum.ui.theme.IosHairline
import com.javlib.forum.ui.theme.IosSearchBar

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun GenresSectionContent(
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
internal fun StarListContent(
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
                                        val (badgeColor, textColor) = rankBadgeColors(star.rank)
                                            ?: (IosColors.Fill to IosColors.Muted)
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
