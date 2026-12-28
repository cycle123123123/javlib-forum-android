package com.javlib.forum.ui.screens

import android.os.Build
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
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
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

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun VideoDetailScreen(
    state: VideoDetailState,
    textOnlyMode: Boolean,
    httpClient: OkHttpClient,
    onBack: () -> Unit,
    onRefresh: () -> Unit,
    onOpenSubList: (CatalogListTarget) -> Unit,
    mirrorHost: String,
    onOpenVideo: (videoId: String) -> Unit = {},
    onOpenWebView: (title: String, relativeOrFullUrl: String) -> Unit,
    onOpenVerify: () -> Unit,
    onFeedback: (String) -> Unit
) {
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    var fullscreenImageUrl by remember { mutableStateOf<String?>(null) }

    val detail = state.detail
    val headerTitle = detail?.code?.ifBlank { state.initialCode }
        ?: state.initialCode.ifBlank { state.videoId }

    fullscreenImageUrl?.let { url ->
        FullScreenImageDialog(
            imageUrl = url,
            httpClient = httpClient,
            onDismiss = { fullscreenImageUrl = null },
            onOpenInBrowser = { targetUrl ->
                fullscreenImageUrl = null
                onOpenWebView("查看封面", targetUrl)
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
                detail != null -> Column(modifier = Modifier.fillMaxSize()) {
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
                    val listState = rememberLazyListState()
                    val scope = rememberCoroutineScope()
                    // The metadata item is emitted even when it has no rows.
                    val commentsItemIndex = 4 +
                        (if (detail.previewImages.isNotEmpty()) 1 else 0) +
                        (if (detail.cast.isNotEmpty()) 1 else 0) +
                        (if (detail.genres.isNotEmpty()) 1 else 0)
                    val totalCommentCount = detail.reviews.size + detail.comments.size

                    LazyColumn(
                        state = listState,
                        contentPadding = PaddingValues(14.dp),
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
                                        fullscreenImageUrl = detail.coverUrl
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
                                        fullscreenImageUrl = detail.coverUrl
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
                                                        listState.animateScrollToItem(commentsItemIndex)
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
                                                text = "评论 ($totalCommentCount)",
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
                        Button(
                            onClick = { onOpenWebView(headerTitle, videoDetailPath(state.videoId)) },
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(10.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = IosColors.Blue)
                        ) {
                            Text("在网页中评分 / 收藏 / 评论", fontWeight = FontWeight.SemiBold)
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
                                            detail.previewImages.forEachIndexed { idx, preview ->
                                                CatalogChip(
                                                    label = "图 ${idx + 1}",
                                                    accent = true,
                                                    onClick = { fullscreenImageUrl = preview.fullUrl }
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
                                                        .clickable { fullscreenImageUrl = preview.fullUrl }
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

                    // Reviews & Comments
                    item {
                        val allComments = remember(detail.reviews, detail.comments) {
                            buildList<Pair<String, VideoComment>> {
                                detail.reviews.forEach { add("影评" to it) }
                                detail.comments.forEach { add("评论" to it) }
                            }
                        }
                        IosGroupedCard {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(14.dp),
                                verticalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Text(
                                    text = "影评与评论 (${allComments.size})",
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = IosColors.Label
                                )
                                if (allComments.isEmpty()) {
                                    Text(
                                        text = "暂无评论",
                                        color = IosColors.Muted,
                                        fontSize = 13.sp
                                    )
                                } else {
                                    allComments.forEachIndexed { idx, (badge, comment) ->
                                        if (idx > 0) IosHairline()
                                        Column(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .padding(vertical = 4.dp),
                                            verticalArrangement = Arrangement.spacedBy(4.dp)
                                        ) {
                                            Row(
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                                            ) {
                                                Text(
                                                    text = badge,
                                                    color = IosColors.Blue,
                                                    fontSize = 11.sp,
                                                    fontWeight = FontWeight.SemiBold,
                                                    modifier = Modifier
                                                        .clip(RoundedCornerShape(4.dp))
                                                        .background(IosColors.Blue.copy(alpha = 0.1f))
                                                        .padding(horizontal = 5.dp, vertical = 1.dp)
                                                )
                                                Text(
                                                    text = comment.author,
                                                    color = IosColors.Label,
                                                    fontSize = 13.sp,
                                                    fontWeight = FontWeight.SemiBold
                                                )
                                                if (comment.score.isNotBlank()) {
                                                    Text(
                                                        text = "★ ${comment.score}",
                                                        color = IosColors.Orange,
                                                        fontSize = 12.sp,
                                                        fontWeight = FontWeight.SemiBold
                                                    )
                                                }
                                                Spacer(modifier = Modifier.weight(1f))
                                                if (comment.date.isNotBlank()) {
                                                    Text(
                                                        text = comment.date,
                                                        color = IosColors.Muted,
                                                        fontSize = 11.sp
                                                    )
                                                }
                                            }
                                            if (comment.content.isNotBlank()) {
                                                val linkStyle = TextLinkStyles(
                                                    style = SpanStyle(
                                                        color = IosColors.Blue,
                                                        textDecoration = TextDecoration.Underline
                                                    )
                                                )
                                                val annotatedContent = remember(comment.content) {
                                                    val matches = findHttpUrls(comment.content)
                                                    buildAnnotatedString {
                                                        append(comment.content)
                                                        matches.forEach { (range, url) ->
                                                            addLink(
                                                                LinkAnnotation.Clickable(
                                                                    tag = "URL",
                                                                    styles = linkStyle,
                                                                    linkInteractionListener = {
                                                                        val targetVideoId = CatalogParser.parseVideoLink(url, mirrorHost)
                                                                        if (targetVideoId != null) {
                                                                            onOpenVideo(targetVideoId)
                                                                        } else {
                                                                            onOpenWebView("查看链接", url)
                                                                        }
                                                                    }
                                                                ),
                                                                start = range.first,
                                                                end = range.last + 1
                                                            )
                                                        }
                                                    }
                                                }
                                                Text(
                                                    text = annotatedContent,
                                                    color = IosColors.Label,
                                                    fontSize = 13.sp,
                                                    lineHeight = 19.sp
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
