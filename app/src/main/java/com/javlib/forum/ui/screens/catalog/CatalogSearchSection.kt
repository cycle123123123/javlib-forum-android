package com.javlib.forum.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.javlib.forum.data.model.CatalogSearchType
import com.javlib.forum.data.model.GenreGroup
import com.javlib.forum.ui.theme.IosColors
import com.javlib.forum.ui.theme.IosGroupedCard
import com.javlib.forum.ui.theme.IosSearchBar

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun AdvancedSearchContent(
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
