package com.javlib.forum.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.javlib.forum.data.model.CatalogListTarget
import com.javlib.forum.data.model.CatalogSearchType
import com.javlib.forum.data.model.CatalogSection
import com.javlib.forum.data.model.ComboLookupKind
import com.javlib.forum.data.model.ComboSearchDraft
import com.javlib.forum.data.model.VideoItem
import com.javlib.forum.ui.theme.IosColors
import com.javlib.forum.ui.theme.IosHairline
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
    onUpdateComboDraft: ((ComboSearchDraft) -> ComboSearchDraft) -> Unit = {},
    onResetComboDraft: () -> Unit = {},
    onLookupComboOptions: (ComboLookupKind, String) -> Unit = { _, _ -> },
    onClearComboLookup: () -> Unit = {},
    onSubmitComboSearch: (onStarted: () -> Unit) -> Unit = {},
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
                modifier = Modifier.selectableGroup().fillMaxWidth(),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 5.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                items(CatalogSection.entries) { section ->
                    val selected = section == state.activeSection
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(16.dp))
                            .background(if (selected) IosColors.Blue else IosColors.Fill)
                            .selectable(selected = selected, role = Role.Tab) { onSelectSection(section) }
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
                    genresLoading = state.isLoadingMain,
                    genresError = state.mainError,
                    onRetryGenres = onRefresh,
                    isSubmittingSearch = state.isSubmittingSearch,
                    comboDraft = state.comboDraft,
                    comboLookupKind = state.comboLookupKind,
                    comboLookupResults = state.comboLookupResults,
                    isLookingUpCombo = state.isLookingUpCombo,
                    onSearchTypeChange = onSearchTypeChange,
                    onKeywordChange = onSearchKeywordChange,
                    onSubmit = onSearchSubmit,
                    onSelectHistory = onSelectSearchHistory,
                    onClearHistory = onClearSearchHistory,
                    onUpdateComboDraft = onUpdateComboDraft,
                    onResetComboDraft = onResetComboDraft,
                    onLookupComboOptions = onLookupComboOptions,
                    onClearComboLookup = onClearComboLookup,
                    onSubmitComboSearch = onSubmitComboSearch,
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
