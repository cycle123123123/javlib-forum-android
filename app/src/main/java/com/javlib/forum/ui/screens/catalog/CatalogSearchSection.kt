package com.javlib.forum.ui.screens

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
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.FilterList
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.javlib.forum.data.model.CatalogSearchType
import com.javlib.forum.data.model.ComboLookupKind
import com.javlib.forum.data.model.ComboLookupOption
import com.javlib.forum.data.model.ComboSearchDraft
import com.javlib.forum.data.model.GenreGroup
import com.javlib.forum.ui.theme.IosColors
import com.javlib.forum.ui.theme.IosGroupedCard
import com.javlib.forum.ui.theme.IosHairline
import com.javlib.forum.ui.theme.IosSearchBar

private val YearQuickOptions = listOf("", "2026", "2025", "2024", "2023", "2020", "2015")
private val RatingQuickOptions = listOf(0, 5, 6, 7, 8, 9, 10)

@OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3Api::class)
@Composable
internal fun AdvancedSearchContent(
    searchType: CatalogSearchType,
    keyword: String,
    searchHistory: List<String>,
    genreGroups: List<GenreGroup>,
    genresLoading: Boolean,
    genresError: String?,
    onRetryGenres: () -> Unit,
    isSubmittingSearch: Boolean = false,
    comboDraft: ComboSearchDraft = ComboSearchDraft(),
    comboLookupKind: ComboLookupKind? = null,
    comboLookupResults: List<ComboLookupOption> = emptyList(),
    isLookingUpCombo: Boolean = false,
    onSearchTypeChange: (CatalogSearchType) -> Unit,
    onKeywordChange: (String) -> Unit,
    onSubmit: () -> Unit,
    onSelectHistory: (String) -> Unit,
    onClearHistory: () -> Unit,
    onUpdateComboDraft: ((ComboSearchDraft) -> ComboSearchDraft) -> Unit = {},
    onResetComboDraft: () -> Unit = {},
    onLookupComboOptions: (ComboLookupKind, String) -> Unit = { _, _ -> },
    onClearComboLookup: () -> Unit = {},
    onSubmitComboSearch: (onStarted: () -> Unit) -> Unit = {},
    onOpenGenres: () -> Unit,
    onOpenStarDirectory: () -> Unit,
    onOpenGenre: (id: String, name: String) -> Unit
) {
    var showComboSheet by remember { mutableStateOf(false) }

    val placeholder = when (searchType) {
        CatalogSearchType.BY_ID -> "输入识别码，如 YAKO-104 或 SSIS"
        CatalogSearchType.BY_TITLE -> "输入影片标题关键词（至少 2 字）"
        CatalogSearchType.BY_STAR -> "输入演员名称关键词（至少 2 字）"
        CatalogSearchType.BY_DIRECTOR -> "输入导演名称关键词（至少 2 字）"
        CatalogSearchType.BY_MAKER -> "输入制作商名称关键词（至少 2 字）"
        CatalogSearchType.BY_LABEL -> "输入发行商名称关键词（至少 2 字）"
    }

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
                    LazyRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        items(CatalogSearchType.entries) { type ->
                            val selected = type == searchType
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(14.dp))
                                    .background(if (selected) IosColors.BlueSoft else IosColors.Fill)
                                    .clickable { onSearchTypeChange(type) }
                                    .padding(horizontal = 11.dp, vertical = 5.dp)
                            ) {
                                Text(
                                    text = type.label,
                                    color = if (selected) IosColors.Blue else IosColors.SecondaryLabel,
                                    fontSize = 12.sp,
                                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium
                                )
                            }
                        }
                    }
                    IosSearchBar(
                        value = keyword,
                        onValueChange = onKeywordChange,
                        placeholder = placeholder,
                        onSearch = onSubmit,
                        onClear = { onKeywordChange("") }
                    )
                    Button(
                        onClick = onSubmit,
                        enabled = !isSubmittingSearch,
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
                        Text(
                            text = if (isSubmittingSearch) "搜索中…" else "按${searchType.label}搜索",
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                    OutlinedButton(
                        onClick = { showComboSheet = true },
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.FilterList,
                            contentDescription = null,
                            tint = IosColors.Blue,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = if (comboDraft.hasAnyCriteria()) "多重条件筛选（已选条件）" else "多重条件筛选",
                            color = IosColors.Blue,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                    Text(
                        text = "提示：识别码搜索支持直达详情或前缀列表；标题/演员/导演/制作商/发行商与多重筛选调用原站 search.php 接口，受站点冷却限流影响。",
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
                        GenreStatus(genresLoading, genresError, onRetryGenres)
                    }
                }
            }
        }
    }

    if (showComboSheet) {
        ComboSearchFilterSheet(
            draft = comboDraft,
            genreGroups = genreGroups,
            genresLoading = genresLoading,
            genresError = genresError,
            onRetryGenres = onRetryGenres,
            lookupKind = comboLookupKind,
            lookupResults = comboLookupResults,
            isLookingUp = isLookingUpCombo,
            isSubmitting = isSubmittingSearch,
            onDismiss = {
                onClearComboLookup()
                showComboSheet = false
            },
            onUpdateDraft = onUpdateComboDraft,
            onReset = onResetComboDraft,
            onLookup = onLookupComboOptions,
            onClearLookup = onClearComboLookup,
            onSubmit = {
                onSubmitComboSearch {
                    onClearComboLookup()
                    showComboSheet = false
                }
            }
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun ComboSearchFilterSheet(
    draft: ComboSearchDraft,
    genreGroups: List<GenreGroup>,
    genresLoading: Boolean,
    genresError: String?,
    onRetryGenres: () -> Unit,
    lookupKind: ComboLookupKind?,
    lookupResults: List<ComboLookupOption>,
    isLookingUp: Boolean,
    isSubmitting: Boolean,
    onDismiss: () -> Unit,
    onUpdateDraft: ((ComboSearchDraft) -> ComboSearchDraft) -> Unit,
    onReset: () -> Unit,
    onLookup: (ComboLookupKind, String) -> Unit,
    onClearLookup: () -> Unit,
    onSubmit: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var activeLookupKind by remember { mutableStateOf(ComboLookupKind.CAST) }
    var lookupQuery by remember { mutableStateOf("") }
    var genreQuery by remember { mutableStateOf("") }

    val allGenres = remember(genreGroups) { genreGroups.flatMap { it.genres } }
    val filteredGenres = remember(allGenres, genreQuery) {
        val q = genreQuery.trim()
        if (q.isEmpty()) allGenres.take(24)
        else allGenres.filter { it.name.contains(q, ignoreCase = true) }.take(24)
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = IosColors.Surface
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 620.dp)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "多重条件筛选",
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Bold,
                    color = IosColors.Label
                )
                TextButton(onClick = onReset) {
                    Text("重置条件", color = IosColors.Red, fontSize = 13.sp)
                }
            }

            // Title keyword
            Text("标题关键词", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = IosColors.Label)
            IosSearchBar(
                value = draft.title,
                onValueChange = { v -> onUpdateDraft { it.copy(title = v) } },
                placeholder = "可选，留空表示不限",
                onSearch = {},
                onClear = { onUpdateDraft { it.copy(title = "") } }
            )

            IosHairline()

            // Release year range
            Text("发行年份区间", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = IosColors.Label)
            Text("起始年份", fontSize = 11.sp, color = IosColors.Muted)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                YearQuickOptions.forEach { year ->
                    val selected = draft.startYear == year
                    FilterOptionChip(
                        label = year.ifEmpty { "不限" },
                        selected = selected,
                        onClick = { onUpdateDraft { it.copy(startYear = year) } }
                    )
                }
            }
            Text("结束年份", fontSize = 11.sp, color = IosColors.Muted)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                YearQuickOptions.forEach { year ->
                    val selected = draft.endYear == year
                    FilterOptionChip(
                        label = year.ifEmpty { "不限" },
                        selected = selected,
                        onClick = { onUpdateDraft { it.copy(endYear = year) } }
                    )
                }
            }

            IosHairline()

            // Rating range
            Text(
                text = "评分范围：${draft.minRating} ~ ${draft.maxRating}",
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
                color = IosColors.Label
            )
            Text("最低评分", fontSize = 11.sp, color = IosColors.Muted)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                RatingQuickOptions.forEach { r ->
                    FilterOptionChip(
                        label = if (r == 0) "不限" else "$r+",
                        selected = draft.minRating == r,
                        onClick = {
                            onUpdateDraft { cur -> cur.copy(minRating = r, maxRating = maxOf(cur.maxRating, r)) }
                        }
                    )
                }
            }
            Text("最高评分", fontSize = 11.sp, color = IosColors.Muted)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                RatingQuickOptions.filter { it >= 5 }.forEach { r ->
                    FilterOptionChip(
                        label = if (r == 10) "10(不限)" else "≤$r",
                        selected = draft.maxRating == r,
                        onClick = {
                            onUpdateDraft { cur -> cur.copy(maxRating = r, minRating = minOf(cur.minRating, r)) }
                        }
                    )
                }
            }

            IosHairline()

            // Lookup: cast / director / maker / label
            Text("演员 / 导演 / 制作商 / 发行商", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = IosColors.Label)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                ComboLookupKind.entries.forEach { kind ->
                    FilterOptionChip(
                        label = kind.label,
                        selected = activeLookupKind == kind,
                        onClick = {
                            activeLookupKind = kind
                            onClearLookup()
                        }
                    )
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(modifier = Modifier.weight(1f)) {
                    IosSearchBar(
                        value = lookupQuery,
                        onValueChange = { lookupQuery = it },
                        placeholder = "搜索${activeLookupKind.label}（至少 2 字）",
                        onSearch = { onLookup(activeLookupKind, lookupQuery) },
                        onClear = {
                            lookupQuery = ""
                            onClearLookup()
                        }
                    )
                }
                Button(
                    onClick = { onLookup(activeLookupKind, lookupQuery) },
                    enabled = !isLookingUp,
                    shape = RoundedCornerShape(10.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = IosColors.Blue)
                ) {
                    Text(if (isLookingUp) "查找中" else "查找", fontSize = 13.sp)
                }
            }
            if (lookupKind == activeLookupKind && lookupResults.isNotEmpty()) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    lookupResults.take(16).forEach { opt ->
                        CatalogChip(
                            label = "+ ${opt.label}",
                            onClick = {
                                onUpdateDraft { cur ->
                                    when (activeLookupKind) {
                                        ComboLookupKind.CAST -> {
                                            val next = (cur.casts.filterNot { it.key == opt.key } + opt).takeLast(2)
                                            cur.copy(casts = next)
                                        }
                                        ComboLookupKind.DIRECTOR -> cur.copy(director = opt)
                                        ComboLookupKind.MAKER -> cur.copy(maker = opt)
                                        ComboLookupKind.LABEL -> cur.copy(label = opt)
                                    }
                                }
                                onClearLookup()
                            }
                        )
                    }
                }
            }

            // Selected people/entity chips
            val hasEntities = draft.director != null || draft.maker != null || draft.label != null || draft.casts.isNotEmpty()
            if (hasEntities) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    draft.casts.forEach { c ->
                        RemovableChip("演员: ${c.label}") {
                            onUpdateDraft { it.copy(casts = it.casts.filterNot { x -> x.key == c.key }) }
                        }
                    }
                    draft.director?.let { d ->
                        RemovableChip("导演: ${d.label}") { onUpdateDraft { it.copy(director = null) } }
                    }
                    draft.maker?.let { m ->
                        RemovableChip("制作商: ${m.label}") { onUpdateDraft { it.copy(maker = null) } }
                    }
                    draft.label?.let { l ->
                        RemovableChip("发行商: ${l.label}") { onUpdateDraft { it.copy(label = null) } }
                    }
                }
            }

            IosHairline()

            // Genres (up to 2)
            Text("分类标签（最多选 2 个）", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = IosColors.Label)
            if (draft.genres.isNotEmpty()) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    draft.genres.forEach { g ->
                        RemovableChip(g.name) {
                            onUpdateDraft { it.copy(genres = it.genres.filterNot { x -> x.id == g.id }) }
                        }
                    }
                }
            }
            if (allGenres.isNotEmpty()) {
                IosSearchBar(
                    value = genreQuery,
                    onValueChange = { genreQuery = it },
                    placeholder = "筛选分类名称",
                    onSearch = {},
                    onClear = { genreQuery = "" }
                )
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    filteredGenres.forEach { g ->
                        val selected = draft.genres.any { it.id == g.id }
                        FilterOptionChip(
                            label = g.name,
                            selected = selected,
                            onClick = {
                                onUpdateDraft { cur ->
                                    if (selected) {
                                        cur.copy(genres = cur.genres.filterNot { it.id == g.id })
                                    } else {
                                        cur.copy(genres = (cur.genres + g).takeLast(2))
                                    }
                                }
                            }
                        )
                    }
                }
            } else {
                GenreStatus(genresLoading, genresError, onRetryGenres)
            }

            Button(
                onClick = onSubmit,
                enabled = !isSubmitting,
                modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
                shape = RoundedCornerShape(12.dp),
                colors = ButtonDefaults.buttonColors(containerColor = IosColors.Blue)
            ) {
                Text(if (isSubmitting) "正在提交筛选…" else "开始多重筛选", fontWeight = FontWeight.SemiBold)
            }
        }
    }
}

@Composable
private fun FilterOptionChip(label: String, selected: Boolean, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(14.dp))
            .background(if (selected) IosColors.BlueSoft else IosColors.Fill)
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 5.dp)
    ) {
        Text(
            text = label,
            color = if (selected) IosColors.Blue else IosColors.SecondaryLabel,
            fontSize = 12.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium
        )
    }
}

@Composable
private fun RemovableChip(label: String, onRemove: () -> Unit) {
    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(14.dp))
            .background(IosColors.OrangeSoft)
            .clickable(onClick = onRemove)
            .padding(horizontal = 10.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Text(
            text = label,
            color = IosColors.Orange,
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold
        )
        Icon(
            imageVector = Icons.Rounded.Close,
            contentDescription = "移除",
            tint = IosColors.Orange,
            modifier = Modifier.size(13.dp)
        )
    }
}

@Composable
private fun GenreStatus(loading: Boolean, error: String?, retry: () -> Unit) {
    Text(
        text = if (loading) "分类标签加载中，可先使用其他条件。" else error ?: "暂无分类标签",
        fontSize = 12.sp,
        color = IosColors.Muted
    )
    if (!loading) {
        TextButton(onClick = retry) { Text("重新加载分类", color = IosColors.Blue) }
    }
}
