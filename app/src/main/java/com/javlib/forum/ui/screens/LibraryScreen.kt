package com.javlib.forum.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.javlib.forum.data.model.SavedTopicRecord
import com.javlib.forum.data.model.SavedVideoRecord
import com.javlib.forum.ui.theme.IosColors
import com.javlib.forum.ui.theme.IosGroupedCard
import com.javlib.forum.ui.theme.IosGroupedRow
import com.javlib.forum.ui.theme.IosHairline
import com.javlib.forum.ui.theme.IosSegmentedControl
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun LibraryScreen(
    bookmarks: List<SavedTopicRecord>,
    history: List<SavedTopicRecord>,
    videoBookmarks: List<SavedVideoRecord> = emptyList(),
    videoHistory: List<SavedVideoRecord> = emptyList(),
    textOnlyMode: Boolean = false,
    isCheckingBookmarks: Boolean,
    bookmarkCheckProgress: String,
    onCheckBookmarksUpdates: () -> Unit,
    onOpenRecord: (SavedTopicRecord, Int) -> Unit,
    onRemoveBookmark: (Int) -> Unit,
    onClearHistory: () -> Unit,
    onOpenVideo: (SavedVideoRecord) -> Unit = {},
    onRemoveVideoBookmark: (String) -> Unit = {},
    onClearVideoHistory: () -> Unit = {}
) {
    var segmentIndex by remember { mutableIntStateOf(0) } // 0 = bookmarks, 1 = history
    var categoryIndex by remember { mutableIntStateOf(0) } // 0 = forum topics, 1 = videos
    var showClearConfirm by remember { mutableStateOf(false) }

    val totalBookmarks = bookmarks.size + videoBookmarks.size
    val totalHistory = history.size + videoHistory.size
    val isBookmarks = segmentIndex == 0
    val isVideos = categoryIndex == 1
    val activeTopicCount = if (isBookmarks) bookmarks.size else history.size
    val activeVideoCount = if (isBookmarks) videoBookmarks.size else videoHistory.size

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(IosColors.Background)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(IosColors.Glass)
                .padding(horizontal = 16.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.Bottom
            ) {
                Text(
                    text = "收藏与足迹",
                    color = IosColors.Label,
                    fontSize = 28.sp,
                    fontWeight = FontWeight.Bold
                )
                if (isBookmarks && !isVideos && bookmarks.isNotEmpty()) {
                    Text(
                        text = if (isCheckingBookmarks) "检查中 ($bookmarkCheckProgress)" else "检查更新",
                        color = if (isCheckingBookmarks) IosColors.Muted else IosColors.Blue,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier
                            .clickable(enabled = !isCheckingBookmarks) { onCheckBookmarksUpdates() }
                            .padding(bottom = 2.dp)
                    )
                } else if (!isBookmarks && !isVideos && history.isNotEmpty()) {
                    Text(
                        text = "清空足迹",
                        color = IosColors.Red,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier
                            .clickable { showClearConfirm = true }
                            .padding(bottom = 2.dp)
                    )
                } else if (!isBookmarks && isVideos && videoHistory.isNotEmpty()) {
                    Text(
                        text = "清空足迹",
                        color = IosColors.Red,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier
                            .clickable { showClearConfirm = true }
                            .padding(bottom = 2.dp)
                    )
                }
            }

            IosSegmentedControl(
                options = listOf("我的收藏 ($totalBookmarks)", "浏览足迹 ($totalHistory)"),
                selectedIndex = segmentIndex,
                onSelect = { segmentIndex = it }
            )

            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                LibraryCategoryChip(
                    label = "帖子 ($activeTopicCount)",
                    selected = !isVideos,
                    onClick = { categoryIndex = 0 }
                )
                LibraryCategoryChip(
                    label = "影片 ($activeVideoCount)",
                    selected = isVideos,
                    onClick = { categoryIndex = 1 }
                )
            }
        }
        IosHairline()

        LazyColumn(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.Top
        ) {
            if (!isVideos) {
                val activeList = if (isBookmarks) bookmarks else history
                if (activeList.isEmpty()) {
                    item {
                        LibraryEmptyCard(
                            title = if (isBookmarks) "还没有收藏的帖子" else "还没有看帖足迹",
                            subtitle = if (isBookmarks) {
                                "在帖子详情页点右上角 ★ 即可一键收藏追更"
                            } else {
                                "打开任意帖子后会自动记录在这里，支持从上次页码续看"
                            }
                        )
                    }
                } else {
                    itemsIndexed(activeList, key = { _, rec -> rec.topicId }) { idx, rec ->
                        IosGroupedRow(idx == 0, idx == activeList.lastIndex) {
                            SavedRecordRow(
                                record = rec,
                                showRemoveBookmark = isBookmarks,
                                onClick = { onOpenRecord(rec, rec.openPage(isBookmarks)) },
                                onRemoveBookmark = { onRemoveBookmark(rec.topicId) }
                            )
                            if (idx < activeList.lastIndex) {
                                IosHairline(modifier = Modifier.padding(start = 16.dp))
                            }
                        }
                    }
                }
            } else {
                val activeVideos = if (isBookmarks) videoBookmarks else videoHistory
                if (activeVideos.isEmpty()) {
                    item {
                        LibraryEmptyCard(
                            title = if (isBookmarks) "还没有收藏的影片" else "还没有影片浏览足迹",
                            subtitle = if (isBookmarks) {
                                "在影片详情页点右上角 ★ 即可一键收藏"
                            } else {
                                "浏览任意影片详情后会自动记录在这里"
                            }
                        )
                    }
                } else {
                    itemsIndexed(activeVideos, key = { _, rec -> rec.videoId }) { idx, rec ->
                        IosGroupedRow(idx == 0, idx == activeVideos.lastIndex) {
                            SavedVideoRow(
                                record = rec,
                                textOnlyMode = textOnlyMode,
                                showRemoveBookmark = isBookmarks,
                                onClick = { onOpenVideo(rec) },
                                onRemoveBookmark = { onRemoveVideoBookmark(rec.videoId) }
                            )
                            if (idx < activeVideos.lastIndex) {
                                IosHairline(modifier = Modifier.padding(start = 16.dp))
                            }
                        }
                    }
                }
            }
        }
    }

    if (showClearConfirm) {
        AlertDialog(
            onDismissRequest = { showClearConfirm = false },
            containerColor = IosColors.Surface,
            title = {
                Text(
                    text = if (isVideos) "清空影片浏览足迹" else "清空看帖足迹",
                    fontWeight = FontWeight.Bold,
                    fontSize = 17.sp
                )
            },
            text = {
                Text(
                    text = if (isVideos) {
                        "确定要清空本地所有影片浏览历史吗？已收藏的影片不会被影响。"
                    } else {
                        "确定要清空本地所有看帖历史记录吗？已收藏的帖子不会被影响。"
                    },
                    color = IosColors.SecondaryLabel,
                    fontSize = 14.sp
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        showClearConfirm = false
                        if (isVideos) onClearVideoHistory() else onClearHistory()
                    }
                ) {
                    Text("清空", color = IosColors.Red, fontWeight = FontWeight.SemiBold)
                }
            },
            dismissButton = {
                TextButton(onClick = { showClearConfirm = false }) {
                    Text("取消", color = IosColors.Muted)
                }
            }
        )
    }
}

@Composable
private fun LibraryCategoryChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit
) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(16.dp))
            .background(if (selected) IosColors.BlueSoft else IosColors.Fill)
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 5.dp)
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
private fun LibraryEmptyCard(title: String, subtitle: String) {
    IosGroupedCard {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 24.dp, vertical = 36.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Text(
                text = title,
                color = IosColors.Label,
                fontSize = 15.sp,
                fontWeight = FontWeight.SemiBold
            )
            Text(
                text = subtitle,
                color = IosColors.Muted,
                fontSize = 13.sp
            )
        }
    }
}

@Composable
private fun SavedVideoRow(
    record: SavedVideoRecord,
    textOnlyMode: Boolean,
    showRemoveBookmark: Boolean,
    onClick: () -> Unit,
    onRemoveBookmark: () -> Unit
) {
    val timeText = remember(record.updatedAt) {
        if (record.updatedAt <= 0L) ""
        else SimpleDateFormat("MM-dd HH:mm", Locale.getDefault()).format(Date(record.updatedAt))
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (!textOnlyMode && record.coverUrl.isNotBlank()) {
            AsyncImage(
                model = record.coverUrl,
                contentDescription = record.code,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .width(68.dp)
                    .size(width = 68.dp, height = 46.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(IosColors.Fill)
            )
        }
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Text(
                text = record.title,
                color = IosColors.Label,
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold,
                lineHeight = 19.sp,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    if (record.code.isNotBlank()) {
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(6.dp))
                                .background(IosColors.BlueSoft)
                                .padding(horizontal = 6.dp, vertical = 2.dp)
                        ) {
                            Text(
                                text = record.code,
                                color = IosColors.Blue,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }
                    if (record.score.isNotBlank()) {
                        Text(
                            text = record.score,
                            color = IosColors.Orange,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Medium
                        )
                    }
                    if (timeText.isNotBlank()) {
                        Text(timeText, color = IosColors.Muted, fontSize = 11.sp)
                    } else if (record.releaseDate.isNotBlank()) {
                        Text(record.releaseDate, color = IosColors.Muted, fontSize = 11.sp)
                    }
                }
                if (showRemoveBookmark) {
                    Text(
                        text = "取消收藏",
                        color = IosColors.Red,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier
                            .clickable(onClick = onRemoveBookmark)
                            .padding(start = 8.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun SavedRecordRow(
    record: SavedTopicRecord,
    showRemoveBookmark: Boolean,
    onClick: () -> Unit,
    onRemoveBookmark: () -> Unit
) {
    val timeText = remember(record.updatedAt) {
        if (record.updatedAt <= 0L) ""
        else SimpleDateFormat("MM-dd HH:mm", Locale.getDefault()).format(Date(record.updatedAt))
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onClick() }
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Text(
            text = record.title,
            color = IosColors.Label,
            fontSize = 15.sp,
            fontWeight = FontWeight.SemiBold,
            lineHeight = 20.sp,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis
        )

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier.weight(1f)
            ) {
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .background(IosColors.BlueSoft)
                        .padding(horizontal = 6.dp, vertical = 2.dp)
                ) {
                    Text(
                        text = record.boardName,
                        color = IosColors.Blue,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Medium
                    )
                }
                Text(
                    text = "第 ${record.lastPage} 页",
                    color = IosColors.SecondaryLabel,
                    fontSize = 12.sp
                )
                if (showRemoveBookmark && record.hasUpdate) {
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .background(IosColors.RedSoft)
                            .padding(horizontal = 6.dp, vertical = 2.dp)
                    ) {
                        Text(
                            text = if (record.latestTotalPages > record.lastKnownTotalPages) {
                                "有新回复 · 第 ${record.latestTotalPages} 页"
                            } else {
                                "有新回复"
                            },
                            color = IosColors.Red,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                } else if (timeText.isNotBlank()) {
                    Text("·", color = IosColors.Muted, fontSize = 12.sp)
                    Text(timeText, color = IosColors.Muted, fontSize = 12.sp)
                }
            }

            if (showRemoveBookmark) {
                Text(
                    text = "取消收藏",
                    color = IosColors.Red,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier
                        .clickable { onRemoveBookmark() }
                        .padding(start = 8.dp)
                )
            } else {
                Text(text = "续看 ›", color = IosColors.Blue, fontSize = 12.sp, fontWeight = FontWeight.Medium)
            }
        }
    }
}

internal fun SavedTopicRecord.openPage(fromBookmarks: Boolean): Int =
    if (fromBookmarks && hasUpdate && latestTotalPages > 0) latestTotalPages else lastPage
