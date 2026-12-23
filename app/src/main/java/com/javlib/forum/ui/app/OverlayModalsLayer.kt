package com.javlib.forum.ui.app

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.javlib.forum.data.model.PrivateMessageDetail
import com.javlib.forum.ui.screens.ComposeTopicScreen
import com.javlib.forum.ui.screens.PmComposeModalScreen
import com.javlib.forum.ui.screens.PmDetailScreen
import com.javlib.forum.ui.theme.IosColors
import com.javlib.forum.ui.viewmodel.FeedUiState
import com.javlib.forum.ui.viewmodel.FeedViewModel
import com.javlib.forum.ui.viewmodel.PmUiState
import com.javlib.forum.ui.viewmodel.PmViewModel

@Composable
fun ComposeTopicLayer(
    feedState: FeedUiState,
    feedViewModel: FeedViewModel,
    onTopicPublished: (topicId: Int, boardId: Int, page: Int, boardName: String) -> Unit
) {
    Surface(
        modifier = Modifier.fillMaxSize(),
        color = IosColors.Background
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
        ) {
            ComposeTopicScreen(
                boards = feedState.boards,
                selectedBoardId = feedState.composeBoardId,
                title = feedState.composeTitle,
                body = feedState.composeBody,
                isSubmitting = feedState.isSubmittingCompose,
                error = feedState.composeError,
                onSelectBoard = { feedViewModel.setComposeBoardId(it) },
                onTitleChange = { feedViewModel.updateComposeTitle(it) },
                onBodyChange = { feedViewModel.updateComposeBody(it) },
                onCancel = { feedViewModel.closeComposeTopic() },
                onPublish = {
                    feedViewModel.submitNewTopicNative { tid, bid, p ->
                        val bName = feedViewModel.uiState.value.boards.find { it.id == bid }?.name ?: "大众论坛"
                        onTopicPublished(tid, bid, p, bName)
                    }
                }
            )
        }
    }
}

@Composable
fun PmDetailLayer(
    detail: PrivateMessageDetail,
    isLoading: Boolean,
    pmViewModel: PmViewModel
) {
    Surface(
        modifier = Modifier.fillMaxSize(),
        color = IosColors.Background
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
        ) {
            PmDetailScreen(
                detail = detail,
                isLoading = isLoading,
                onBack = { pmViewModel.closePmDetail() },
                onReply = { to, reSubject -> pmViewModel.openPmModal(to, reSubject) },
                onDelete = { pm -> pmViewModel.deletePmDetail(pm) }
            )
        }
    }
}

@Composable
fun PmComposeModalLayer(
    pmState: PmUiState,
    pmViewModel: PmViewModel
) {
    Surface(
        modifier = Modifier.fillMaxSize(),
        color = IosColors.Background
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
        ) {
            PmComposeModalScreen(
                recipient = pmState.pmModalRecipientDraft,
                subject = pmState.pmModalSubjectDraft,
                body = pmState.pmModalBodyDraft,
                isSending = pmState.isSendingPmModal,
                error = pmState.pmModalError,
                onRecipientChange = { pmViewModel.updatePmModalRecipientDraft(it) },
                onSubjectChange = { pmViewModel.updatePmModalSubjectDraft(it) },
                onBodyChange = { pmViewModel.updatePmModalBodyDraft(it) },
                onBack = { pmViewModel.closePmModal() },
                onSend = { pmViewModel.sendPmFromModal() }
            )
        }
    }
}
