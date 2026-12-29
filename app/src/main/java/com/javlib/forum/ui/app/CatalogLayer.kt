package com.javlib.forum.ui.app

import androidx.compose.runtime.Composable
import com.javlib.forum.ui.screens.CatalogSubListScreen
import com.javlib.forum.ui.screens.VideoDetailScreen
import com.javlib.forum.ui.viewmodel.CatalogSubListState
import com.javlib.forum.ui.viewmodel.CatalogViewModel
import com.javlib.forum.ui.viewmodel.VideoDetailState
import okhttp3.OkHttpClient

@Composable
fun CatalogSubListLayer(
    state: CatalogSubListState,
    textOnlyMode: Boolean,
    catalogViewModel: CatalogViewModel,
    onOpenVerify: () -> Unit
) {
    FullScreenLayer {
        CatalogSubListScreen(
            state = state,
            textOnlyMode = textOnlyMode,
            onBack = { catalogViewModel.closeTopOverlay() },
            onRefresh = { catalogViewModel.refreshSubList() },
            onSelectMode = { mode -> catalogViewModel.selectSubListMode(mode) },
            onLoadPage = { page -> catalogViewModel.loadSubListPage(page) },
            onOpenVideo = { video ->
                catalogViewModel.openVideo(
                    videoId = video.videoId,
                    initialCode = video.code,
                    initialTitle = video.title
                )
            },
            onOpenVerify = onOpenVerify
        )
    }
}

@Composable
fun VideoDetailLayer(
    state: VideoDetailState,
    textOnlyMode: Boolean,
    httpClient: OkHttpClient,
    mirrorHost: String,
    isBookmarked: Boolean = false,
    onToggleBookmark: () -> Unit = {},
    catalogViewModel: CatalogViewModel,
    onOpenWebView: (title: String, relativeOrFullUrl: String) -> Unit,
    onOpenVerify: () -> Unit,
    onFeedback: (String) -> Unit
) {
    FullScreenLayer {
        VideoDetailScreen(
            state = state,
            textOnlyMode = textOnlyMode,
            httpClient = httpClient,
            mirrorHost = mirrorHost,
            isBookmarked = isBookmarked,
            onToggleBookmark = onToggleBookmark,
            onToggleFavorite = { type -> catalogViewModel.toggleVideoFavorite(type) },
            onSubmitRating = { score -> catalogViewModel.submitVideoRating(score) },
            onLoadMoreComments = { catalogViewModel.loadMoreComments() },
            onLoadMoreReviews = { catalogViewModel.loadMoreReviews() },
            onToggleAllLanguages = { catalogViewModel.toggleAllLanguagesComments() },
            onBack = { catalogViewModel.closeTopOverlay() },
            onRefresh = { catalogViewModel.refreshCurrentVideo() },
            onOpenSubList = { target -> catalogViewModel.openSubList(target) },
            onOpenVideo = { videoId -> catalogViewModel.openVideo(videoId = videoId) },
            onOpenWebView = onOpenWebView,
            onOpenVerify = onOpenVerify,
            onFeedback = onFeedback
        )
    }
}
