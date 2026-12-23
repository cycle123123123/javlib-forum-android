package com.javlib.forum.ui.viewmodel

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.javlib.forum.JavLibApplication
import com.javlib.forum.data.model.PrivateMessage
import com.javlib.forum.data.model.PrivateMessageDetail
import com.javlib.forum.data.network.CloudflareChallengeException
import com.javlib.forum.data.network.LoginRequiredException
import com.javlib.forum.data.network.PmDeleteUnconfirmedException
import com.javlib.forum.data.network.PmParseException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicLong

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
)

class PmViewModel(application: Application) : AndroidViewModel(application) {
    private val app = application as JavLibApplication
    private val repository = app.repository
    private val appStateStore = app.appStateStore

    private val coordinator = PmCoordinator(
        scope = viewModelScope,
        fetchMessages = repository::fetchPrivateMessages,
        fetchDetail = repository::fetchPmDetail,
        deleteMessage = repository::deletePrivateMessage,
        sendMessage = repository::sendPrivateMessage,
        onUnreadCount = appStateStore::setUnreadPmCount,
        onCloudflare = appStateStore::openCloudflareWebView,
        onLoginRequired = appStateStore::openLoginWebView,
        onSnack = appStateStore::showSnack,
        getSessionGeneration = appStateStore::currentSessionGeneration,
        onUnreadCountForSession = { count, sessionGen ->
            appStateStore.setUnreadPmCount(count, sessionGen)
        }
    )

    val uiState: StateFlow<PmUiState> = coordinator.uiState

    fun loadPrivateMessages(outbox: Boolean = uiState.value.pmOutbox) =
        coordinator.loadPrivateMessages(outbox)

    fun cancelPendingRequestsForSessionChange() =
        coordinator.cancelPendingRequestsForSessionChange()

    fun openPmCompose(recipient: String = "") = coordinator.openPmCompose(recipient)

    fun closePmCompose() = coordinator.closePmCompose()

    fun updatePmRecipientDraft(recipient: String) = coordinator.updatePmRecipientDraft(recipient)

    fun updatePmSubjectDraft(subject: String) = coordinator.updatePmSubjectDraft(subject)

    fun updatePmBodyDraft(body: String) = coordinator.updatePmBodyDraft(body)

    fun openPmModal(recipient: String, initialSubject: String = "") =
        coordinator.openPmModal(recipient, initialSubject)

    fun closePmModal() = coordinator.closePmModal()

    fun updatePmModalRecipientDraft(recipient: String) =
        coordinator.updatePmModalRecipientDraft(recipient)

    fun updatePmModalSubjectDraft(subject: String) =
        coordinator.updatePmModalSubjectDraft(subject)

    fun updatePmModalBodyDraft(body: String) =
        coordinator.updatePmModalBodyDraft(body)

    fun openPmDetail(pm: PrivateMessage) = coordinator.openPmDetail(pm)

    fun closePmDetail() = coordinator.closePmDetail()

    fun deletePmDetail(detail: PrivateMessageDetail) = coordinator.deletePmDetail(detail)

    fun sendPmFromModal() = coordinator.sendPmFromModal()

    fun sendPrivateMessage() = coordinator.sendPrivateMessage()
}

internal class PmCoordinator(
    private val scope: CoroutineScope,
    private val fetchMessages: suspend (Boolean) -> List<PrivateMessage>,
    private val fetchDetail: suspend (PrivateMessage, Boolean) -> PrivateMessageDetail,
    private val deleteMessage: suspend (String, Boolean) -> List<PrivateMessage>,
    private val sendMessage: suspend (String, String, String) -> Unit,
    private val onUnreadCount: (Int) -> Unit = {},
    private val onCloudflare: (String) -> Unit,
    private val onLoginRequired: () -> Unit,
    private val onSnack: (String) -> Unit,
    private val getSessionGeneration: () -> Long = { 0L },
    private val onUnreadCountForSession: (count: Int, sessionGeneration: Long) -> Unit = { count, _ -> onUnreadCount(count) }
) {
    private enum class PmSendSource { COMPOSE, MODAL }

    private data class PmSubmission(
        val sendId: Long,
        val source: PmSendSource,
        val recipient: String,
        val title: String,
        val content: String,
        val generation: Long,
        val sessionGeneration: Long
    )

    private val _uiState = MutableStateFlow(PmUiState())
    val uiState: StateFlow<PmUiState> = _uiState.asStateFlow()

    private val lock = Any()
    private var pmJob: Job? = null
    private var pmDetailJob: Job? = null
    private val boxGeneration = AtomicLong(0L)
    private val detailGeneration = AtomicLong(0L)
    private var composeGeneration: Long = 0L
    private var modalGeneration: Long = 0L
    private var sendSequence: Long = 0L
    private var hasPendingSend: Boolean = false
    private var activeSendId: Long = -1L

    private fun isCurrentBox(originBoxGen: Long, originSessionGen: Long): Boolean =
        boxGeneration.get() == originBoxGen && getSessionGeneration() == originSessionGen

    private fun isCurrentDetail(originDetailGen: Long, originSessionGen: Long): Boolean =
        detailGeneration.get() == originDetailGen && getSessionGeneration() == originSessionGen

    private fun isCurrentDraftLocked(submission: PmSubmission): Boolean {
        val currentGen = when (submission.source) {
            PmSendSource.COMPOSE -> composeGeneration
            PmSendSource.MODAL -> modalGeneration
        }
        return currentGen == submission.generation
    }

    private fun isCurrentSendLocked(submission: PmSubmission): Boolean =
        isCurrentDraftLocked(submission) && getSessionGeneration() == submission.sessionGeneration

    private fun updateSendingStateLocked(
        source: PmSendSource,
        isSending: Boolean,
        error: String?
    ) {
        _uiState.update { state ->
            when (source) {
                PmSendSource.COMPOSE -> state.copy(
                    isSendingPmCompose = isSending,
                    pmComposeError = error
                )
                PmSendSource.MODAL -> state.copy(
                    isSendingPmModal = isSending,
                    pmModalError = error
                )
            }
        }
    }

    fun cancelPendingRequestsForSessionChange() {
        boxGeneration.incrementAndGet()
        detailGeneration.incrementAndGet()
        val oldPmJob = pmJob
        val oldDetailJob = pmDetailJob
        pmJob = null
        pmDetailJob = null
        synchronized(lock) {
            // Invalidate any in-flight send callbacks while keeping open drafts intact
            // so users can manually resubmit after login/verification.
            composeGeneration++
            modalGeneration++
            _uiState.update {
                it.copy(
                    isLoadingPm = false,
                    isLoadingPmDetail = false,
                    isSendingPmCompose = false,
                    isSendingPmModal = false,
                    pmComposeError = null,
                    pmModalError = null
                )
            }
        }
        oldPmJob?.cancel()
        oldDetailJob?.cancel()
    }

    fun loadPrivateMessages(outbox: Boolean = _uiState.value.pmOutbox) {
        val boxGen = boxGeneration.incrementAndGet()
        val originSessionGen = getSessionGeneration()
        val oldPmJob = pmJob
        pmJob = null
        oldPmJob?.cancel()
        pmJob = scope.launch {
            _uiState.update {
                if (!isCurrentBox(boxGen, originSessionGen)) it
                else it.copy(
                    pmOutbox = outbox,
                    isLoadingPm = true,
                    pmError = null,
                    pmErrorKind = null
                )
            }
            try {
                val list = fetchMessages(outbox)
                if (!isCurrentBox(boxGen, originSessionGen)) return@launch
                if (!outbox) {
                    onUnreadCountForSession(list.count { it.unread }, originSessionGen)
                }
                _uiState.update {
                    if (isCurrentBox(boxGen, originSessionGen)) {
                        it.copy(
                            pmList = list,
                            isLoadingPm = false,
                            pmError = null,
                            pmErrorKind = null
                        )
                    } else {
                        it
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: CloudflareChallengeException) {
                if (isCurrentBox(boxGen, originSessionGen)) {
                    _uiState.update {
                        it.copy(
                            isLoadingPm = false,
                            pmError = "需要通过 Cloudflare 验证",
                            pmErrorKind = PmListErrorKind.CLOUDFLARE
                        )
                    }
                    onCloudflare(e.targetUrl)
                }
            } catch (e: LoginRequiredException) {
                if (isCurrentBox(boxGen, originSessionGen)) {
                    _uiState.update {
                        it.copy(
                            isLoadingPm = false,
                            pmError = "请先登录帐号后查看私信",
                            pmErrorKind = PmListErrorKind.LOGIN_REQUIRED
                        )
                    }
                }
            } catch (e: PmParseException) {
                if (isCurrentBox(boxGen, originSessionGen)) {
                    _uiState.update {
                        it.copy(
                            isLoadingPm = false,
                            pmError = e.message ?: "私信列表解析失败",
                            pmErrorKind = PmListErrorKind.PARSE
                        )
                    }
                }
            } catch (e: Exception) {
                if (isCurrentBox(boxGen, originSessionGen)) {
                    _uiState.update {
                        it.copy(
                            isLoadingPm = false,
                            pmError = e.message ?: "加载私信失败",
                            pmErrorKind = PmListErrorKind.NETWORK
                        )
                    }
                }
            }
        }
    }

    fun openPmCompose(recipient: String = "") {
        synchronized(lock) {
            val current = _uiState.value
            if (current.pmComposeOpen && (recipient.isBlank() || current.pmRecipientDraft == recipient)) {
                return
            }
            composeGeneration++
            _uiState.update {
                it.copy(
                    pmComposeOpen = true,
                    pmRecipientDraft = recipient,
                    pmSubjectDraft = "",
                    pmBodyDraft = "",
                    isSendingPmCompose = false,
                    pmComposeError = null
                )
            }
        }
    }

    fun closePmCompose() {
        synchronized(lock) {
            composeGeneration++
            _uiState.update {
                it.copy(
                    pmComposeOpen = false,
                    pmRecipientDraft = "",
                    pmSubjectDraft = "",
                    pmBodyDraft = "",
                    isSendingPmCompose = false,
                    pmComposeError = null
                )
            }
        }
    }

    fun updatePmRecipientDraft(recipient: String) {
        synchronized(lock) {
            val current = _uiState.value
            if (!current.pmComposeOpen || current.isSendingPmCompose) return
            _uiState.update { it.copy(pmRecipientDraft = recipient, pmComposeError = null) }
        }
    }

    fun updatePmSubjectDraft(subject: String) {
        if (subject.length > MAX_SUBJECT_LENGTH) return
        synchronized(lock) {
            val current = _uiState.value
            if (!current.pmComposeOpen || current.isSendingPmCompose) return
            _uiState.update { it.copy(pmSubjectDraft = subject, pmComposeError = null) }
        }
    }

    fun updatePmBodyDraft(body: String) {
        if (body.length > MAX_BODY_LENGTH) return
        synchronized(lock) {
            val current = _uiState.value
            if (!current.pmComposeOpen || current.isSendingPmCompose) return
            _uiState.update { it.copy(pmBodyDraft = body, pmComposeError = null) }
        }
    }

    fun openPmModal(recipient: String, initialSubject: String = "") {
        val normalizedSubject = initialSubject.take(MAX_SUBJECT_LENGTH)
        synchronized(lock) {
            val current = _uiState.value
            if (current.pmModalRecipient != null &&
                current.pmModalRecipient == recipient &&
                current.pmModalInitialSubject == normalizedSubject
            ) {
                return
            }
            modalGeneration++
            _uiState.update {
                it.copy(
                    pmModalRecipient = recipient,
                    pmModalInitialSubject = normalizedSubject,
                    pmModalRecipientDraft = recipient,
                    pmModalSubjectDraft = normalizedSubject,
                    pmModalBodyDraft = "",
                    isSendingPmModal = false,
                    pmModalError = null
                )
            }
        }
    }

    fun closePmModal() {
        synchronized(lock) {
            modalGeneration++
            _uiState.update {
                it.copy(
                    pmModalRecipient = null,
                    pmModalInitialSubject = "",
                    pmModalRecipientDraft = "",
                    pmModalSubjectDraft = "",
                    pmModalBodyDraft = "",
                    isSendingPmModal = false,
                    pmModalError = null
                )
            }
        }
    }

    fun updatePmModalRecipientDraft(recipient: String) {
        synchronized(lock) {
            val current = _uiState.value
            if (current.pmModalRecipient == null || current.isSendingPmModal) return
            _uiState.update { it.copy(pmModalRecipientDraft = recipient, pmModalError = null) }
        }
    }

    fun updatePmModalSubjectDraft(subject: String) {
        if (subject.length > MAX_SUBJECT_LENGTH) return
        synchronized(lock) {
            val current = _uiState.value
            if (current.pmModalRecipient == null || current.isSendingPmModal) return
            _uiState.update { it.copy(pmModalSubjectDraft = subject, pmModalError = null) }
        }
    }

    fun updatePmModalBodyDraft(body: String) {
        if (body.length > MAX_BODY_LENGTH) return
        synchronized(lock) {
            val current = _uiState.value
            if (current.pmModalRecipient == null || current.isSendingPmModal) return
            _uiState.update { it.copy(pmModalBodyDraft = body, pmModalError = null) }
        }
    }

    fun openPmDetail(pm: PrivateMessage) {
        val detailGen = detailGeneration.incrementAndGet()
        val originSessionGen = getSessionGeneration()
        val oldDetailJob = pmDetailJob
        pmDetailJob = null
        oldDetailJob?.cancel()
        val isOutbox = _uiState.value.pmOutbox
        _uiState.update {
            it.copy(
                isLoadingPmDetail = true,
                openPmDetail = PrivateMessageDetail(
                    id = pm.id,
                    senderOrRecipient = pm.senderOrRecipient,
                    subject = pm.subject,
                    date = pm.date,
                    body = "",
                    isOutbox = isOutbox,
                    url = pm.url
                )
            )
        }
        pmDetailJob = scope.launch {
            try {
                val detail = fetchDetail(pm, isOutbox)
                if (!isCurrentDetail(detailGen, originSessionGen)) return@launch
                var nextUnreadCount: Int? = null
                _uiState.update { state ->
                    if (!isCurrentDetail(detailGen, originSessionGen)) return@update state
                    val sameBox = state.pmOutbox == isOutbox
                    val updatedList = if (sameBox && !isOutbox && pm.unread) {
                        state.pmList.map { item ->
                            if (item.id == pm.id) item.copy(unread = false) else item
                        }.also { nextUnreadCount = it.count { m -> m.unread } }
                    } else {
                        state.pmList
                    }
                    state.copy(
                        openPmDetail = detail,
                        isLoadingPmDetail = false,
                        pmList = updatedList
                    )
                }
                if (isCurrentDetail(detailGen, originSessionGen)) {
                    nextUnreadCount?.let { onUnreadCountForSession(it, originSessionGen) }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: CloudflareChallengeException) {
                if (isCurrentDetail(detailGen, originSessionGen)) {
                    _uiState.update { it.copy(isLoadingPmDetail = false, openPmDetail = null) }
                    onCloudflare(e.targetUrl)
                }
            } catch (e: LoginRequiredException) {
                if (isCurrentDetail(detailGen, originSessionGen)) {
                    _uiState.update { it.copy(isLoadingPmDetail = false, openPmDetail = null) }
                    onLoginRequired()
                }
            } catch (e: Exception) {
                if (isCurrentDetail(detailGen, originSessionGen)) {
                    _uiState.update {
                        it.copy(
                            isLoadingPmDetail = false,
                            openPmDetail = it.openPmDetail?.copy(body = "加载私信失败：${e.message}")
                        )
                    }
                }
            }
        }
    }

    fun closePmDetail() {
        detailGeneration.incrementAndGet()
        val oldDetailJob = pmDetailJob
        pmDetailJob = null
        oldDetailJob?.cancel()
        _uiState.update { it.copy(openPmDetail = null, isLoadingPmDetail = false) }
    }

    fun deletePmDetail(detail: PrivateMessageDetail) {
        val originBoxGen = boxGeneration.get()
        val originDetailGen = detailGeneration.get()
        val originSessionGen = getSessionGeneration()
        val targetId = detail.id
        val targetOutbox = detail.isOutbox

        scope.launch {
            _uiState.update { state ->
                val sameDetail = isCurrentDetail(originDetailGen, originSessionGen) &&
                    state.openPmDetail?.let { it.id == targetId && it.isOutbox == targetOutbox } == true
                if (sameDetail) state.copy(isLoadingPmDetail = true) else state
            }
            try {
                val updatedList = deleteMessage(targetId, targetOutbox)
                var nextUnreadToPublish: Int? = null
                var shouldSnack = false
                _uiState.update { state ->
                    val stillSameBox = isCurrentBox(originBoxGen, originSessionGen) && state.pmOutbox == targetOutbox
                    val stillSameDetail = isCurrentDetail(originDetailGen, originSessionGen) &&
                        state.openPmDetail?.let { it.id == targetId && it.isOutbox == targetOutbox } == true
                    val nextList = when {
                        stillSameBox && stillSameDetail -> updatedList
                        stillSameBox -> state.pmList.filterNot { it.id == targetId }
                        else -> state.pmList
                    }
                    if (!targetOutbox && stillSameBox) {
                        nextUnreadToPublish = nextList.count { it.unread }
                    }
                    if (stillSameBox && stillSameDetail) {
                        shouldSnack = true
                    }
                    state.copy(
                        isLoadingPmDetail = if (stillSameDetail) false else state.isLoadingPmDetail,
                        openPmDetail = if (stillSameDetail) null else state.openPmDetail,
                        pmList = nextList
                    )
                }
                if (isCurrentBox(originBoxGen, originSessionGen)) {
                    nextUnreadToPublish?.let { onUnreadCountForSession(it, originSessionGen) }
                }
                if (shouldSnack && isCurrentDetail(originDetailGen, originSessionGen)) {
                    onSnack("私信已删除")
                }
            } catch (e: CancellationException) {
                _uiState.update { state ->
                    val stillSameDetail = isCurrentDetail(originDetailGen, originSessionGen) &&
                        state.openPmDetail?.let { it.id == targetId && it.isOutbox == targetOutbox } == true
                    if (stillSameDetail) state.copy(isLoadingPmDetail = false) else state
                }
                throw e
            } catch (e: PmDeleteUnconfirmedException) {
                val currentState = _uiState.value
                val sameBox = isCurrentBox(originBoxGen, originSessionGen) && currentState.pmOutbox == targetOutbox
                val sameDetail = isCurrentDetail(originDetailGen, originSessionGen) &&
                    currentState.openPmDetail?.let { it.id == targetId && it.isOutbox == targetOutbox } == true
                _uiState.update { state ->
                    val stillSameDetail = isCurrentDetail(originDetailGen, originSessionGen) &&
                        state.openPmDetail?.let { it.id == targetId && it.isOutbox == targetOutbox } == true
                    if (stillSameDetail) state.copy(isLoadingPmDetail = false) else state
                }
                if (sameDetail && sameBox) {
                    onSnack(e.message ?: "删除请求已提交，但未能确认结果，请刷新列表")
                    when (val cause = e.cause) {
                        is CloudflareChallengeException -> onCloudflare(cause.targetUrl)
                        is LoginRequiredException -> onLoginRequired()
                    }
                }
            } catch (e: CloudflareChallengeException) {
                val currentState = _uiState.value
                val sameBox = isCurrentBox(originBoxGen, originSessionGen) && currentState.pmOutbox == targetOutbox
                val sameDetail = isCurrentDetail(originDetailGen, originSessionGen) &&
                    currentState.openPmDetail?.let { it.id == targetId && it.isOutbox == targetOutbox } == true
                _uiState.update { state ->
                    val stillSameDetail = isCurrentDetail(originDetailGen, originSessionGen) &&
                        state.openPmDetail?.let { it.id == targetId && it.isOutbox == targetOutbox } == true
                    if (stillSameDetail) state.copy(isLoadingPmDetail = false) else state
                }
                if (sameDetail && sameBox) {
                    onCloudflare(e.targetUrl)
                }
            } catch (e: Exception) {
                val currentState = _uiState.value
                val sameBox = isCurrentBox(originBoxGen, originSessionGen) && currentState.pmOutbox == targetOutbox
                val sameDetail = isCurrentDetail(originDetailGen, originSessionGen) &&
                    currentState.openPmDetail?.let { it.id == targetId && it.isOutbox == targetOutbox } == true
                _uiState.update { state ->
                    val stillSameDetail = isCurrentDetail(originDetailGen, originSessionGen) &&
                        state.openPmDetail?.let { it.id == targetId && it.isOutbox == targetOutbox } == true
                    if (stillSameDetail) state.copy(isLoadingPmDetail = false) else state
                }
                if (sameDetail && sameBox) {
                    onSnack("删除失败：${e.message}")
                }
            }
        }
    }

    fun sendPmFromModal() = submitPrivateMessage(PmSendSource.MODAL)

    fun sendPrivateMessage() = submitPrivateMessage(PmSendSource.COMPOSE)

    private fun submitPrivateMessage(source: PmSendSource) {
        val submission = synchronized(lock) {
            val current = _uiState.value
            val isOpen = when (source) {
                PmSendSource.COMPOSE -> current.pmComposeOpen
                PmSendSource.MODAL -> current.pmModalRecipient != null
            }
            if (!isOpen) return@synchronized null

            val isAlreadySendingHere = when (source) {
                PmSendSource.COMPOSE -> current.isSendingPmCompose
                PmSendSource.MODAL -> current.isSendingPmModal
            }
            if (isAlreadySendingHere) return@synchronized null

            if (hasPendingSend) {
                val msg = "上一条私信仍在发送，请稍后再试"
                updateSendingStateLocked(source = source, isSending = false, error = msg)
                return@synchronized null
            }

            val rawRecipient = when (source) {
                PmSendSource.COMPOSE -> current.pmRecipientDraft
                PmSendSource.MODAL -> current.pmModalRecipientDraft
            }
            val rawTitle = when (source) {
                PmSendSource.COMPOSE -> current.pmSubjectDraft
                PmSendSource.MODAL -> current.pmModalSubjectDraft
            }
            val rawContent = when (source) {
                PmSendSource.COMPOSE -> current.pmBodyDraft
                PmSendSource.MODAL -> current.pmModalBodyDraft
            }
            val recipient = rawRecipient.trim()
            val title = rawTitle.trim().take(MAX_SUBJECT_LENGTH)
            val content = rawContent.trim().take(MAX_BODY_LENGTH)
            if (recipient.isEmpty() || title.isEmpty() || content.isEmpty()) {
                val msg = "请填写完整的收件人、标题和正文"
                updateSendingStateLocked(source = source, isSending = false, error = msg)
                return@synchronized null
            }

            val sendId = ++sendSequence
            val originGeneration = when (source) {
                PmSendSource.COMPOSE -> composeGeneration
                PmSendSource.MODAL -> modalGeneration
            }
            val claimed = PmSubmission(
                sendId = sendId,
                source = source,
                recipient = recipient,
                title = title,
                content = content,
                generation = originGeneration,
                sessionGeneration = getSessionGeneration()
            )
            hasPendingSend = true
            activeSendId = sendId
            updateSendingStateLocked(source = source, isSending = true, error = null)
            claimed
        } ?: return

        scope.launch {
            try {
                if (!synchronized(lock) { isCurrentSendLocked(submission) }) return@launch
                sendMessage(submission.recipient, submission.title, submission.content)
                val applied = synchronized(lock) {
                    if (!isCurrentSendLocked(submission)) return@synchronized false
                    when (submission.source) {
                        PmSendSource.COMPOSE -> {
                            composeGeneration++
                            _uiState.update {
                                it.copy(
                                    pmComposeOpen = false,
                                    pmRecipientDraft = "",
                                    pmSubjectDraft = "",
                                    pmBodyDraft = "",
                                    isSendingPmCompose = false,
                                    pmComposeError = null
                                )
                            }
                        }
                        PmSendSource.MODAL -> {
                            modalGeneration++
                            _uiState.update {
                                it.copy(
                                    pmModalRecipient = null,
                                    pmModalInitialSubject = "",
                                    pmModalRecipientDraft = "",
                                    pmModalSubjectDraft = "",
                                    pmModalBodyDraft = "",
                                    isSendingPmModal = false,
                                    pmModalError = null
                                )
                            }
                        }
                    }
                    true
                }
                if (!applied) return@launch
                onSnack("私信已发送给 ${submission.recipient}")
                if (submission.source == PmSendSource.COMPOSE) {
                    loadPrivateMessages(outbox = true)
                }
            } catch (e: CancellationException) {
                synchronized(lock) {
                    if (isCurrentSendLocked(submission)) {
                        updateSendingStateLocked(source = submission.source, isSending = false, error = null)
                    }
                }
                throw e
            } catch (e: CloudflareChallengeException) {
                val applied = synchronized(lock) {
                    if (!isCurrentSendLocked(submission)) return@synchronized false
                    updateSendingStateLocked(
                        source = submission.source,
                        isSending = false,
                        error = "需要通过 Cloudflare 安全验证；草稿已保留，验证后可重新发送"
                    )
                    true
                }
                if (applied) {
                    onCloudflare(e.targetUrl)
                }
            } catch (e: LoginRequiredException) {
                val applied = synchronized(lock) {
                    if (!isCurrentSendLocked(submission)) return@synchronized false
                    updateSendingStateLocked(
                        source = submission.source,
                        isSending = false,
                        error = "登录已失效，请重新登录；草稿已保留，登录后可重新发送"
                    )
                    true
                }
                if (applied) {
                    onLoginRequired()
                }
            } catch (e: Exception) {
                val msg = "发送失败：${e.message}"
                val applied = synchronized(lock) {
                    if (!isCurrentSendLocked(submission)) return@synchronized false
                    updateSendingStateLocked(
                        source = submission.source,
                        isSending = false,
                        error = msg
                    )
                    true
                }
                if (applied) {
                    onSnack(msg)
                }
            } finally {
                synchronized(lock) {
                    if (activeSendId == submission.sendId) {
                        hasPendingSend = false
                        activeSendId = -1L
                        // A session can change before its UI refresh event is delivered.
                        if (isCurrentDraftLocked(submission) &&
                            getSessionGeneration() != submission.sessionGeneration
                        ) {
                            updateSendingStateLocked(submission.source, isSending = false, error = null)
                        }
                    }
                }
            }
        }
    }

    companion object {
        const val MAX_SUBJECT_LENGTH = 90
        const val MAX_BODY_LENGTH = 3000
    }
}
