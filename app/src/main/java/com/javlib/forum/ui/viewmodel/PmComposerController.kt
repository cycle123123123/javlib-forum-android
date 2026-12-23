package com.javlib.forum.ui.viewmodel

import com.javlib.forum.data.network.CloudflareChallengeException
import com.javlib.forum.data.network.LoginRequiredException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * Owns both PM draft surfaces (inline compose and quick modal) and enforces a single
 * shared send latch/deduplication path across both entry points.
 */
internal class PmComposerController(
    private val scope: CoroutineScope,
    private val uiState: MutableStateFlow<PmUiState>,
    private val sendMessage: suspend (String, String, String) -> Unit,
    private val onComposeSent: () -> Unit,
    private val onCloudflare: (String) -> Unit,
    private val onLoginRequired: () -> Unit,
    private val onSnack: (String) -> Unit,
    private val getSessionGeneration: () -> Long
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

    private val lock = Any()
    private var composeGeneration: Long = 0L
    private var modalGeneration: Long = 0L
    private var sendSequence: Long = 0L
    private var hasPendingSend: Boolean = false
    private var activeSendId: Long = -1L

    private fun isDraftOpen(state: PmUiState, source: PmSendSource): Boolean = when (source) {
        PmSendSource.COMPOSE -> state.pmComposeOpen
        PmSendSource.MODAL -> state.pmModalRecipient != null
    }

    private fun isSending(state: PmUiState, source: PmSendSource): Boolean = when (source) {
        PmSendSource.COMPOSE -> state.isSendingPmCompose
        PmSendSource.MODAL -> state.isSendingPmModal
    }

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
        uiState.update { state ->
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

    private fun clearDraftLocked(source: PmSendSource) {
        when (source) {
            PmSendSource.COMPOSE -> {
                composeGeneration++
                uiState.update {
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
                uiState.update {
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
    }

    private fun updateDraftIfEditable(
        source: PmSendSource,
        transform: (PmUiState) -> PmUiState
    ) {
        synchronized(lock) {
            val current = uiState.value
            if (!isDraftOpen(current, source) || isSending(current, source)) return
            uiState.update(transform)
        }
    }

    /**
     * Invalidates any in-flight send callbacks while keeping open drafts intact
     * so users can manually resubmit after login/verification.
     */
    fun invalidateForSessionChange(transformState: (PmUiState) -> PmUiState) {
        synchronized(lock) {
            composeGeneration++
            modalGeneration++
            uiState.update {
                transformState(
                    it.copy(
                        isSendingPmCompose = false,
                        isSendingPmModal = false,
                        pmComposeError = null,
                        pmModalError = null
                    )
                )
            }
        }
    }

    fun openPmCompose(recipient: String = "") {
        synchronized(lock) {
            val current = uiState.value
            if (current.pmComposeOpen && (recipient.isBlank() || current.pmRecipientDraft == recipient)) {
                return
            }
            composeGeneration++
            uiState.update {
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
            clearDraftLocked(PmSendSource.COMPOSE)
        }
    }

    fun updatePmRecipientDraft(recipient: String) {
        updateDraftIfEditable(PmSendSource.COMPOSE) {
            it.copy(pmRecipientDraft = recipient, pmComposeError = null)
        }
    }

    fun updatePmSubjectDraft(subject: String) {
        if (subject.length > MAX_SUBJECT_LENGTH) return
        updateDraftIfEditable(PmSendSource.COMPOSE) {
            it.copy(pmSubjectDraft = subject, pmComposeError = null)
        }
    }

    fun updatePmBodyDraft(body: String) {
        if (body.length > MAX_BODY_LENGTH) return
        updateDraftIfEditable(PmSendSource.COMPOSE) {
            it.copy(pmBodyDraft = body, pmComposeError = null)
        }
    }

    fun openPmModal(recipient: String, initialSubject: String = "") {
        val normalizedSubject = initialSubject.take(MAX_SUBJECT_LENGTH)
        synchronized(lock) {
            val current = uiState.value
            if (current.pmModalRecipient != null &&
                current.pmModalRecipient == recipient &&
                current.pmModalInitialSubject == normalizedSubject
            ) {
                return
            }
            modalGeneration++
            uiState.update {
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
            clearDraftLocked(PmSendSource.MODAL)
        }
    }

    fun updatePmModalRecipientDraft(recipient: String) {
        updateDraftIfEditable(PmSendSource.MODAL) {
            it.copy(pmModalRecipientDraft = recipient, pmModalError = null)
        }
    }

    fun updatePmModalSubjectDraft(subject: String) {
        if (subject.length > MAX_SUBJECT_LENGTH) return
        updateDraftIfEditable(PmSendSource.MODAL) {
            it.copy(pmModalSubjectDraft = subject, pmModalError = null)
        }
    }

    fun updatePmModalBodyDraft(body: String) {
        if (body.length > MAX_BODY_LENGTH) return
        updateDraftIfEditable(PmSendSource.MODAL) {
            it.copy(pmModalBodyDraft = body, pmModalError = null)
        }
    }

    fun sendPmFromModal() = submitPrivateMessage(PmSendSource.MODAL)

    fun sendPrivateMessage() = submitPrivateMessage(PmSendSource.COMPOSE)

    private fun handleSendFailure(
        submission: PmSubmission,
        error: String,
        sideEffect: () -> Unit
    ) {
        val applied = synchronized(lock) {
            if (!isCurrentSendLocked(submission)) return@synchronized false
            updateSendingStateLocked(
                source = submission.source,
                isSending = false,
                error = error
            )
            true
        }
        if (applied) {
            sideEffect()
        }
    }

    private fun submitPrivateMessage(source: PmSendSource) {
        val submission = synchronized(lock) {
            val current = uiState.value
            if (!isDraftOpen(current, source)) return@synchronized null
            if (isSending(current, source)) return@synchronized null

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
                    clearDraftLocked(submission.source)
                    true
                }
                if (!applied) return@launch
                onSnack("私信已发送给 ${submission.recipient}")
                if (submission.source == PmSendSource.COMPOSE) {
                    onComposeSent()
                }
            } catch (e: CancellationException) {
                synchronized(lock) {
                    if (isCurrentSendLocked(submission)) {
                        updateSendingStateLocked(
                            source = submission.source,
                            isSending = false,
                            error = null
                        )
                    }
                }
                throw e
            } catch (e: CloudflareChallengeException) {
                handleSendFailure(
                    submission = submission,
                    error = "需要通过 Cloudflare 安全验证；草稿已保留，验证后可重新发送",
                    sideEffect = { onCloudflare(e.targetUrl) }
                )
            } catch (e: LoginRequiredException) {
                handleSendFailure(
                    submission = submission,
                    error = "登录已失效，请重新登录；草稿已保留，登录后可重新发送",
                    sideEffect = onLoginRequired
                )
            } catch (e: Exception) {
                val msg = "发送失败：${e.message}"
                handleSendFailure(
                    submission = submission,
                    error = msg,
                    sideEffect = { onSnack(msg) }
                )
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
