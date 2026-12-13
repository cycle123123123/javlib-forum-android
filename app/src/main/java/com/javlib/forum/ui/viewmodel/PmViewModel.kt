package com.javlib.forum.ui.viewmodel

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.javlib.forum.JavLibApplication
import com.javlib.forum.data.model.PrivateMessage
import com.javlib.forum.data.model.PrivateMessageDetail
import com.javlib.forum.data.network.CloudflareChallengeException
import com.javlib.forum.data.network.LoginRequiredException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class PmUiState(
    val pmOutbox: Boolean = false,
    val pmList: List<PrivateMessage> = emptyList(),
    val isLoadingPm: Boolean = false,
    val pmError: String? = null,
    val pmRecipientDraft: String = "",
    val pmComposeOpen: Boolean = false,
    val openPmDetail: PrivateMessageDetail? = null,
    val isLoadingPmDetail: Boolean = false,
    val pmModalRecipient: String? = null,
    val pmModalInitialSubject: String = ""
)

class PmViewModel(application: Application) : AndroidViewModel(application) {
    private val app = application as JavLibApplication
    private val repository = app.repository
    private val appStateStore = app.appStateStore

    private val _uiState = MutableStateFlow(PmUiState())
    val uiState: StateFlow<PmUiState> = _uiState.asStateFlow()

    private var pmJob: Job? = null
    private var pmDetailJob: Job? = null

    fun loadPrivateMessages(outbox: Boolean = _uiState.value.pmOutbox) {
        pmJob?.cancel()
        pmJob = viewModelScope.launch {
            _uiState.update {
                it.copy(
                    pmOutbox = outbox,
                    pmComposeOpen = false,
                    isLoadingPm = true,
                    pmError = null
                )
            }
            try {
                val list = repository.fetchPrivateMessages(outbox)
                if (!outbox) {
                    appStateStore.setUnreadPmCount(list.count { it.unread })
                }
                _uiState.update { it.copy(pmList = list, isLoadingPm = false) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: CloudflareChallengeException) {
                _uiState.update { it.copy(isLoadingPm = false, pmError = "需要通过 Cloudflare 验证") }
                appStateStore.openCloudflareWebView(e.targetUrl)
            } catch (e: LoginRequiredException) {
                _uiState.update { it.copy(isLoadingPm = false, pmError = "请先登录帐号后查看私信") }
            } catch (e: Exception) {
                _uiState.update { it.copy(isLoadingPm = false, pmError = e.message ?: "加载私信失败") }
            }
        }
    }

    fun openPmCompose(recipient: String = "") {
        _uiState.update {
            it.copy(
                pmComposeOpen = true,
                pmRecipientDraft = recipient
            )
        }
    }

    fun closePmCompose() {
        _uiState.update { it.copy(pmComposeOpen = false) }
    }

    fun openPmModal(recipient: String, initialSubject: String = "") {
        _uiState.update {
            it.copy(
                pmModalRecipient = recipient,
                pmModalInitialSubject = initialSubject
            )
        }
    }

    fun closePmModal() {
        _uiState.update { it.copy(pmModalRecipient = null, pmModalInitialSubject = "") }
    }

    fun openPmDetail(pm: PrivateMessage) {
        pmDetailJob?.cancel()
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
        pmDetailJob = viewModelScope.launch {
            try {
                val detail = repository.fetchPmDetail(pm, isOutbox)
                var nextUnreadCount: Int? = null
                _uiState.update { state ->
                    val updatedList = if (!isOutbox && pm.unread) {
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
                nextUnreadCount?.let(appStateStore::setUnreadPmCount)
            } catch (e: CancellationException) {
                throw e
            } catch (e: CloudflareChallengeException) {
                _uiState.update { it.copy(isLoadingPmDetail = false, openPmDetail = null) }
                appStateStore.openCloudflareWebView(e.targetUrl)
            } catch (e: LoginRequiredException) {
                _uiState.update { it.copy(isLoadingPmDetail = false, openPmDetail = null) }
                appStateStore.openLoginWebView()
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(
                        isLoadingPmDetail = false,
                        openPmDetail = it.openPmDetail?.copy(body = "加载私信失败：${e.message}")
                    )
                }
            }
        }
    }

    fun closePmDetail() {
        pmDetailJob?.cancel()
        _uiState.update { it.copy(openPmDetail = null, isLoadingPmDetail = false) }
    }

    fun deletePmDetail(detail: PrivateMessageDetail) {
        viewModelScope.launch {
            _uiState.update { it.copy(isLoadingPmDetail = true) }
            try {
                val updatedList = repository.deletePrivateMessage(detail.id, detail.isOutbox)
                if (!detail.isOutbox) {
                    appStateStore.setUnreadPmCount(updatedList.count { it.unread })
                }
                _uiState.update {
                    it.copy(
                        isLoadingPmDetail = false,
                        openPmDetail = null,
                        pmList = updatedList
                    )
                }
                appStateStore.showSnack("私信已删除")
            } catch (e: CloudflareChallengeException) {
                _uiState.update { it.copy(isLoadingPmDetail = false) }
                appStateStore.openCloudflareWebView(e.targetUrl)
            } catch (e: Exception) {
                _uiState.update { it.copy(isLoadingPmDetail = false) }
                appStateStore.showSnack("删除失败：${e.message}")
            }
        }
    }

    fun sendPmFromModal(recipient: String, title: String, content: String) {
        if (recipient.isBlank() || title.isBlank() || content.isBlank()) {
            appStateStore.showSnack("请填写完整的收件人、标题和正文")
            return
        }
        viewModelScope.launch {
            _uiState.update { it.copy(isLoadingPm = true) }
            try {
                repository.sendPrivateMessage(recipient, title, content)
                _uiState.update {
                    it.copy(
                        isLoadingPm = false,
                        pmModalRecipient = null
                    )
                }
                appStateStore.showSnack("私信已发送给 $recipient")
            } catch (e: CloudflareChallengeException) {
                _uiState.update { it.copy(isLoadingPm = false) }
                appStateStore.openCloudflareWebView(e.targetUrl)
            } catch (e: LoginRequiredException) {
                _uiState.update { it.copy(isLoadingPm = false) }
                appStateStore.openLoginWebView()
            } catch (e: Exception) {
                _uiState.update { it.copy(isLoadingPm = false) }
                appStateStore.showSnack("发送失败：${e.message}")
            }
        }
    }

    fun sendPrivateMessage(recipient: String, title: String, content: String) {
        if (recipient.isBlank() || title.isBlank() || content.isBlank()) {
            appStateStore.showSnack("请填写完整的收件人、标题和正文")
            return
        }
        viewModelScope.launch {
            _uiState.update { it.copy(isLoadingPm = true) }
            try {
                repository.sendPrivateMessage(recipient, title, content)
                _uiState.update {
                    it.copy(
                        isLoadingPm = false,
                        pmComposeOpen = false
                    )
                }
                appStateStore.showSnack("私信已发送给 $recipient")
                loadPrivateMessages(outbox = true)
            } catch (e: CloudflareChallengeException) {
                _uiState.update { it.copy(isLoadingPm = false) }
                appStateStore.openCloudflareWebView(e.targetUrl)
            } catch (e: LoginRequiredException) {
                _uiState.update { it.copy(isLoadingPm = false) }
                appStateStore.openLoginWebView()
            } catch (e: Exception) {
                _uiState.update { it.copy(isLoadingPm = false) }
                appStateStore.showSnack("发送失败：${e.message}")
            }
        }
    }
}
