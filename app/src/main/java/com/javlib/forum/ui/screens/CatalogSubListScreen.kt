package com.javlib.forum.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.javlib.forum.data.model.VideoItem
import com.javlib.forum.ui.theme.IosColors
import com.javlib.forum.ui.theme.IosHairline
import com.javlib.forum.ui.theme.IosSegmentedControl
import com.javlib.forum.ui.viewmodel.CatalogSubListState

@Composable
fun CatalogSubListScreen(
    state: CatalogSubListState,
    textOnlyMode: Boolean,
    onBack: () -> Unit,
    onRefresh: () -> Unit,
    onSelectMode: (Int) -> Unit,
    onLoadPage: (Int) -> Unit,
    onOpenVideo: (VideoItem) -> Unit,
    onOpenVerify: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(IosColors.Background)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(IosColors.Glass)
                .padding(horizontal = 4.dp, vertical = 4.dp),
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
                text = state.target.title,
                fontSize = 17.sp,
                fontWeight = FontWeight.SemiBold,
                color = IosColors.Label,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .weight(1f)
                    .padding(horizontal = 4.dp)
            )
            IconButton(onClick = onRefresh) {
                Icon(
                    imageVector = Icons.Rounded.Refresh,
                    contentDescription = "刷新",
                    tint = IosColors.Blue
                )
            }
        }

        if (state.target.supportsMode) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(IosColors.Surface)
                    .padding(horizontal = 12.dp, vertical = 6.dp)
            ) {
                IosSegmentedControl(
                    options = listOf("有评论", "全部"),
                    selectedIndex = (state.mode - 1).coerceIn(0, 1),
                    onSelect = { idx -> onSelectMode(idx + 1) }
                )
            }
        }
        IosHairline()

        Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
            VideoListContent(
                page = state.page,
                isLoading = state.isLoading,
                error = state.error,
                isCloudflareError = state.isCloudflareError,
                textOnlyMode = textOnlyMode,
                resetScrollKey = "${state.target}_${state.mode}_${state.page?.currentPage ?: 0}",
                onRetry = onRefresh,
                onVerify = onOpenVerify,
                onLoadPage = onLoadPage,
                onOpenVideo = onOpenVideo
            )
        }
    }
}
