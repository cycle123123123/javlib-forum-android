package com.javlib.forum.ui.viewmodel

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
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicLong

/**
 * Owns PM mailbox listing, detail reading, and delete confirmation state transitions
 * along with their box/detail request generations.
 */
internal class PmMailboxController(
    private val scope: CoroutineScope,
    private val uiState: MutableStateFlow<PmUiState>,
    private val fetchMessages: suspend (Boolean) -> List<PrivateMessage>,
    private val fetchDetail: suspend (PrivateMessage, Boolean) -> PrivateMessageDetail,
    private val deleteMessage: suspend (String, Boolean) -> List<PrivateMessage>,
    private val onUnreadCountForSession: (count: Int, sessionGeneration: Long) -> Unit,
    private val onCloudflare: (String) -> Unit,
    private val onLoginRequired: () -> Unit,
    private val onSnack: (String) -> Unit,
    private val getSessionGeneration: () -> Long
) {
    private var pmJob: Job? = null
    private var pmDetailJob: Job? = null
    private val boxGeneration = AtomicLong(0L)
    private val detailGeneration = AtomicLong(0L)

    private fun isCurrentBox(originBoxGen: Long, originSessionGen: Long): Boolean =
        boxGeneration.get() == originBoxGen && getSessionGeneration() == originSessionGen

    private fun isCurrentDetail(originDetailGen: Long, originSessionGen: Long): Boolean =
        detailGeneration.get() == originDetailGen && getSessionGeneration() == originSessionGen

    private fun isMatchingDetail(
        state: PmUiState,
        originDetailGen: Long,
        originSessionGen: Long,
        targetId: String,
        targetOutbox: Boolean
    ): Boolean =
        isCurrentDetail(originDetailGen, originSessionGen) &&
            state.openPmDetail?.let { it.id == targetId && it.isOutbox == targetOutbox } == true

    private fun isMatchingBoxAndDetail(
        state: PmUiState,
        originBoxGen: Long,
        originDetailGen: Long,
        originSessionGen: Long,
        targetId: String,
        targetOutbox: Boolean
    ): Boolean =
        isCurrentBox(originBoxGen, originSessionGen) &&
            state.pmOutbox == targetOutbox &&
            isMatchingDetail(state, originDetailGen, originSessionGen, targetId, targetOutbox)

    private fun clearDetailLoadingIfCurrent(
        originDetailGen: Long,
        originSessionGen: Long,
        targetId: String,
        targetOutbox: Boolean
    ) {
        uiState.update { state ->
            if (isMatchingDetail(state, originDetailGen, originSessionGen, targetId, targetOutbox)) {
                state.copy(isLoadingPmDetail = false)
            } else {
                state
            }
        }
    }

    /**
     * Advances box/detail generations and detaches in-flight jobs so the caller can
     * perform one atomic UI state reset across mailbox and composer before cancelling jobs.
     */
    fun detachPendingRequestsForSessionChange(): Pair<Job?, Job?> {
        boxGeneration.incrementAndGet()
        detailGeneration.incrementAndGet()
        val oldPmJob = pmJob
        val oldDetailJob = pmDetailJob
        pmJob = null
        pmDetailJob = null
        return oldPmJob to oldDetailJob
    }

    fun loadPrivateMessages(outbox: Boolean = uiState.value.pmOutbox) {
        val boxGen = boxGeneration.incrementAndGet()
        val originSessionGen = getSessionGeneration()
        val oldPmJob = pmJob
        pmJob = null
        oldPmJob?.cancel()
        pmJob = scope.launch {
            uiState.update {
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
                uiState.update {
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
                    uiState.update {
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
                    uiState.update {
                        it.copy(
                            isLoadingPm = false,
                            pmError = "请先登录帐号后查看私信",
                            pmErrorKind = PmListErrorKind.LOGIN_REQUIRED
                        )
                    }
                }
            } catch (e: PmParseException) {
                if (isCurrentBox(boxGen, originSessionGen)) {
                    uiState.update {
                        it.copy(
                            isLoadingPm = false,
                            pmError = e.message ?: "私信列表解析失败",
                            pmErrorKind = PmListErrorKind.PARSE
                        )
                    }
                }
            } catch (e: Exception) {
                if (isCurrentBox(boxGen, originSessionGen)) {
                    uiState.update {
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

    fun openPmDetail(pm: PrivateMessage) {
        val detailGen = detailGeneration.incrementAndGet()
        val originSessionGen = getSessionGeneration()
        val oldDetailJob = pmDetailJob
        pmDetailJob = null
        oldDetailJob?.cancel()
        val isOutbox = uiState.value.pmOutbox
        uiState.update {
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
                uiState.update { state ->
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
                    uiState.update { it.copy(isLoadingPmDetail = false, openPmDetail = null) }
                    onCloudflare(e.targetUrl)
                }
            } catch (e: LoginRequiredException) {
                if (isCurrentDetail(detailGen, originSessionGen)) {
                    uiState.update { it.copy(isLoadingPmDetail = false, openPmDetail = null) }
                    onLoginRequired()
                }
            } catch (e: Exception) {
                if (isCurrentDetail(detailGen, originSessionGen)) {
                    uiState.update {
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
        uiState.update { it.copy(openPmDetail = null, isLoadingPmDetail = false) }
    }

    fun deletePmDetail(detail: PrivateMessageDetail) {
        val originBoxGen = boxGeneration.get()
        val originDetailGen = detailGeneration.get()
        val originSessionGen = getSessionGeneration()
        val targetId = detail.id
        val targetOutbox = detail.isOutbox

        if (uiState.value.openPmDetail !== detail || uiState.value.isLoadingPmDetail) return
        scope.launch {
            if (!isMatchingDetail(uiState.value, originDetailGen, originSessionGen, targetId, targetOutbox) ||
                uiState.value.isLoadingPmDetail
            ) return@launch
            uiState.update { state ->
                if (isMatchingDetail(state, originDetailGen, originSessionGen, targetId, targetOutbox)) {
                    state.copy(isLoadingPmDetail = true)
                } else {
                    state
                }
            }
            try {
                val updatedList = deleteMessage(targetId, targetOutbox)
                var nextUnreadToPublish: Int? = null
                var shouldSnack = false
                uiState.update { state ->
                    val stillSameBox = isCurrentBox(originBoxGen, originSessionGen) &&
                        state.pmOutbox == targetOutbox
                    val stillSameDetail = isMatchingDetail(
                        state, originDetailGen, originSessionGen, targetId, targetOutbox
                    )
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
                clearDetailLoadingIfCurrent(originDetailGen, originSessionGen, targetId, targetOutbox)
                throw e
            } catch (e: PmDeleteUnconfirmedException) {
                val shouldNotify = isMatchingBoxAndDetail(
                    uiState.value, originBoxGen, originDetailGen, originSessionGen, targetId, targetOutbox
                )
                clearDetailLoadingIfCurrent(originDetailGen, originSessionGen, targetId, targetOutbox)
                if (shouldNotify) {
                    onSnack(e.message ?: "删除请求已提交，但未能确认结果，请刷新列表")
                    when (val cause = e.cause) {
                        is CloudflareChallengeException -> onCloudflare(cause.targetUrl)
                        is LoginRequiredException -> onLoginRequired()
                    }
                }
            } catch (e: CloudflareChallengeException) {
                val shouldNotify = isMatchingBoxAndDetail(
                    uiState.value, originBoxGen, originDetailGen, originSessionGen, targetId, targetOutbox
                )
                clearDetailLoadingIfCurrent(originDetailGen, originSessionGen, targetId, targetOutbox)
                if (shouldNotify) {
                    onCloudflare(e.targetUrl)
                }
            } catch (e: Exception) {
                val shouldNotify = isMatchingBoxAndDetail(
                    uiState.value, originBoxGen, originDetailGen, originSessionGen, targetId, targetOutbox
                )
                clearDetailLoadingIfCurrent(originDetailGen, originSessionGen, targetId, targetOutbox)
                if (shouldNotify) {
                    onSnack("删除失败：${e.message}")
                }
            }
        }
    }
}
