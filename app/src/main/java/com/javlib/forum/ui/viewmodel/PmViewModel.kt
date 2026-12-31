package com.javlib.forum.ui.viewmodel

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.javlib.forum.JavLibApplication
import com.javlib.forum.data.model.PrivateMessage
import com.javlib.forum.data.model.PrivateMessageDetail
import kotlinx.coroutines.launch
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class PmListErrorKind {
    LOGIN_REQUIRED,
    CLOUDFLARE,
    PARSE,
    NETWORK
}

data class PmUiState(
    val pmOutbox: Boolean = false,
    val pmList: List<PrivateMessage> = emptyList(),
    val isLoadingPm: Boolean = false,
    val pmError: String? = null,
    val pmErrorKind: PmListErrorKind? = null,
    val pmRecipientDraft: String = "",
    val pmSubjectDraft: String = "",
    val pmBodyDraft: String = "",
    val pmComposeOpen: Boolean = false,
    val isSendingPmCompose: Boolean = false,
    val pmComposeError: String? = null,
    val openPmDetail: PrivateMessageDetail? = null,
    val isLoadingPmDetail: Boolean = false,
    val pmModalRecipient: String? = null,
    val pmModalInitialSubject: String = "",
    val pmModalRecipientDraft: String = "",
    val pmModalSubjectDraft: String = "",
    val pmModalBodyDraft: String = "",
    val isSendingPmModal: Boolean = false,
    val pmModalError: String? = null
) {
    internal fun hasEditedModal(): Boolean =
        pmModalBodyDraft.isNotEmpty() || pmModalSubjectDraft != pmModalInitialSubject ||
            pmModalRecipientDraft != pmModalRecipient.orEmpty()
}

class PmViewModel(application: Application) : AndroidViewModel(application) {
    private val app = application as JavLibApplication
    private val repository = app.repository
    private val appStateStore = app.appStateStore

    private fun accountKey(): Pair<String, String?> = appStateStore.state.value.let { state ->
        state.mirrorHost.lowercase() to state.userProfile.username.lowercase().takeIf { state.userProfile.loggedIn }
    }

    private var draftOwner = accountKey()

    private val coordinator = PmCoordinator(
        scope = viewModelScope,
        fetchMessages = appStateStore::fetchPrivateMessages,
        fetchDetail = repository::fetchPmDetail,
        deleteMessage = repository::deletePrivateMessage,
        sendMessage = repository::sendPrivateMessage,
        onCloudflare = appStateStore::openCloudflareWebView,
        onLoginRequired = appStateStore::openLoginWebView,
        onSnack = appStateStore::showSnack,
        getSessionGeneration = appStateStore::currentSessionGeneration,
        onUnreadCountForSession = appStateStore::setUnreadPmCount
    )

    val uiState: StateFlow<PmUiState> = coordinator.uiState

    fun loadPrivateMessages(outbox: Boolean = uiState.value.pmOutbox) =
        coordinator.loadPrivateMessages(outbox)

    init {
        viewModelScope.launch {
            appStateStore.state.collect {
                if (draftOwner != accountKey()) cancelPendingRequestsForSessionChange()
            }
        }
    }

    fun cancelPendingRequestsForSessionChange() {
        val owner = accountKey()
        val ownerChanged = draftOwner != owner
        draftOwner = owner
        coordinator.cancelPendingRequestsForSessionChange(clearDrafts = ownerChanged)
    }

    private fun canCompose(): Boolean {
        if (accountKey().second != null) return true
        appStateStore.openLoginWebView()
        return false
    }

    fun openPmCompose(recipient: String = "") {
        if (canCompose()) coordinator.openPmCompose(recipient)
    }

    fun closePmCompose() = coordinator.closePmCompose()

    fun updatePmRecipientDraft(recipient: String) = coordinator.updatePmRecipientDraft(recipient)

    fun updatePmSubjectDraft(subject: String) = coordinator.updatePmSubjectDraft(subject)

    fun updatePmBodyDraft(body: String) = coordinator.updatePmBodyDraft(body)

    fun openPmModal(recipient: String, initialSubject: String = "") {
        if (canCompose()) coordinator.openPmModal(recipient, initialSubject)
    }

    fun closePmModal() = coordinator.closePmModal()

    fun updatePmModalRecipientDraft(recipient: String) =
        coordinator.updatePmModalRecipientDraft(recipient)

    fun updatePmModalSubjectDraft(subject: String) =
        coordinator.updatePmModalSubjectDraft(subject)

    fun updatePmModalBodyDraft(body: String) =
        coordinator.updatePmModalBodyDraft(body)

    fun openPmDetail(pm: PrivateMessage) = coordinator.openPmDetail(pm)

    fun closePmDetail() = coordinator.closePmDetail()

    fun deletePmDetail(detail: PrivateMessageDetail) {
        if (draftOwner == accountKey()) coordinator.deletePmDetail(detail)
    }

    fun sendPmFromModal() {
        if (draftOwner == accountKey()) coordinator.sendPmFromModal()
    }

    fun sendPrivateMessage() {
        if (draftOwner == accountKey()) coordinator.sendPrivateMessage()
    }
}

internal class PmCoordinator(
    scope: CoroutineScope,
    fetchMessages: suspend (Boolean) -> List<PrivateMessage>,
    fetchDetail: suspend (PrivateMessage, Boolean) -> PrivateMessageDetail,
    deleteMessage: suspend (String, Boolean) -> List<PrivateMessage>,
    sendMessage: suspend (String, String, String) -> Unit,
    onCloudflare: (String) -> Unit,
    onLoginRequired: () -> Unit,
    onSnack: (String) -> Unit,
    getSessionGeneration: () -> Long = { 0L },
    onUnreadCountForSession: (count: Int, sessionGeneration: Long) -> Unit = { _, _ -> }
) {
    private val _uiState = MutableStateFlow(PmUiState())
    val uiState: StateFlow<PmUiState> = _uiState.asStateFlow()

    private val mailbox = PmMailboxController(
        scope = scope,
        uiState = _uiState,
        fetchMessages = fetchMessages,
        fetchDetail = fetchDetail,
        deleteMessage = deleteMessage,
        onUnreadCountForSession = onUnreadCountForSession,
        onCloudflare = onCloudflare,
        onLoginRequired = onLoginRequired,
        onSnack = onSnack,
        getSessionGeneration = getSessionGeneration
    )

    private val composer = PmComposerController(
        scope = scope,
        uiState = _uiState,
        sendMessage = sendMessage,
        onComposeSent = { mailbox.loadPrivateMessages(outbox = true) },
        onCloudflare = onCloudflare,
        onLoginRequired = onLoginRequired,
        onSnack = onSnack,
        getSessionGeneration = getSessionGeneration
    )

    fun cancelPendingRequestsForSessionChange(clearDrafts: Boolean = false) {
        val (oldPmJob, oldDetailJob) = mailbox.detachPendingRequestsForSessionChange()
        composer.invalidateForSessionChange { state ->
            if (clearDrafts) PmUiState()
            else state.copy(
                pmList = emptyList(),
                openPmDetail = null,
                pmError = null,
                pmErrorKind = null,
                isLoadingPm = false,
                isLoadingPmDetail = false
            )
        }
        oldPmJob?.cancel()
        oldDetailJob?.cancel()
    }

    fun loadPrivateMessages(outbox: Boolean = _uiState.value.pmOutbox) =
        mailbox.loadPrivateMessages(outbox)

    fun openPmCompose(recipient: String = "") = composer.openPmCompose(recipient)

    fun closePmCompose() = composer.closePmCompose()

    fun updatePmRecipientDraft(recipient: String) = composer.updatePmRecipientDraft(recipient)

    fun updatePmSubjectDraft(subject: String) = composer.updatePmSubjectDraft(subject)

    fun updatePmBodyDraft(body: String) = composer.updatePmBodyDraft(body)

    fun openPmModal(recipient: String, initialSubject: String = "") =
        composer.openPmModal(recipient, initialSubject)

    fun closePmModal() = composer.closePmModal()

    fun updatePmModalRecipientDraft(recipient: String) =
        composer.updatePmModalRecipientDraft(recipient)

    fun updatePmModalSubjectDraft(subject: String) =
        composer.updatePmModalSubjectDraft(subject)

    fun updatePmModalBodyDraft(body: String) =
        composer.updatePmModalBodyDraft(body)

    fun openPmDetail(pm: PrivateMessage) = mailbox.openPmDetail(pm)

    fun closePmDetail() = mailbox.closePmDetail()

    fun deletePmDetail(detail: PrivateMessageDetail) = mailbox.deletePmDetail(detail)

    fun sendPmFromModal() = composer.sendPmFromModal()

    fun sendPrivateMessage() = composer.sendPrivateMessage()

    companion object {
        const val MAX_SUBJECT_LENGTH = PmComposerController.MAX_SUBJECT_LENGTH
        const val MAX_BODY_LENGTH = PmComposerController.MAX_BODY_LENGTH
    }
}
