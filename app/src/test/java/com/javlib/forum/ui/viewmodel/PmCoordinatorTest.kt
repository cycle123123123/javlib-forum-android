package com.javlib.forum.ui.viewmodel

import com.javlib.forum.data.model.PrivateMessage
import com.javlib.forum.data.model.PrivateMessageDetail
import com.javlib.forum.data.network.CloudflareChallengeException
import com.javlib.forum.data.network.LoginRequiredException
import com.javlib.forum.data.network.PmDeleteUnconfirmedException
import com.javlib.forum.data.network.PmParseException
import com.javlib.forum.ui.screens.PmErrorAction
import com.javlib.forum.ui.screens.resolvePmErrorCardDisplay
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import kotlin.coroutines.CoroutineContext

class PmCoordinatorTest {

    private class ManualDispatcher : CoroutineDispatcher() {
        private val queue = ArrayDeque<Runnable>()

        override fun dispatch(context: CoroutineContext, block: Runnable) {
            queue.addLast(block)
        }

        fun runPending() {
            while (queue.isNotEmpty()) {
                queue.removeFirst().run()
            }
        }
    }

    private fun pm(id: String, unread: Boolean = true) = PrivateMessage(
        id = id,
        senderOrRecipient = "user_$id",
        subject = "Subject $id",
        date = "2026-03-01",
        unread = unread,
        url = "pm_read.php?id=$id"
    )

    private fun detail(id: String, isOutbox: Boolean) = PrivateMessageDetail(
        id = id,
        senderOrRecipient = "user_$id",
        subject = "Subject $id",
        date = "2026-03-01",
        body = "Body $id",
        isOutbox = isOutbox,
        url = "pm_read.php?id=$id"
    )

    @Test
    fun `new identity clears open detail and blocks stale delete`() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            var deleteCalls = 0
            var session = 1L
            val message = pm("old1", unread = true)
            val coordinator = PmCoordinator(
                scope = scope,
                fetchMessages = { if (session == 1L) listOf(message) else emptyList() },
                fetchDetail = { _, _ -> detail("old1", isOutbox = false) },
                deleteMessage = { _, _ -> deleteCalls++; emptyList() },
                sendMessage = { _, _, _ -> },
                onCloudflare = {},
                onLoginRequired = {},
                onSnack = {},
                getSessionGeneration = { session }
            )
            coordinator.loadPrivateMessages()
            coordinator.openPmDetail(message)
            val staleDetail = checkNotNull(coordinator.uiState.value.openPmDetail)
            coordinator.openPmCompose("old-user")
            coordinator.updatePmBodyDraft("private draft")

            session++
            coordinator.cancelPendingRequestsForSessionChange(clearDrafts = true)
            coordinator.loadPrivateMessages()
            coordinator.deletePmDetail(staleDetail)

            assertTrue(coordinator.uiState.value.pmList.isEmpty())
            assertNull(coordinator.uiState.value.openPmDetail)
            assertEquals("", coordinator.uiState.value.pmBodyDraft)
            assertEquals(0, deleteCalls)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `deletePmDetail stale success after switching box does not overwrite newer box, list, detail, or unread`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val deleteGate = CompletableDeferred<List<PrivateMessage>>()
            var unreadCount = 5
            var snacks = 0
            val outboxList = listOf(pm("out_1", unread = false))

            val coordinator = PmCoordinator(
                scope = scope,
                fetchMessages = { outbox -> if (outbox) outboxList else listOf(pm("in_1", unread = true)) },
                fetchDetail = { msg, outbox -> detail(msg.id, outbox) },
                deleteMessage = { _, _ -> deleteGate.await() },
                sendMessage = { _, _, _ -> },
                onUnreadCountForSession = { count, _ -> unreadCount = count },
                onCloudflare = {},
                onLoginRequired = {},
                onSnack = { snacks++ }
            )

            coordinator.loadPrivateMessages(outbox = false)
            coordinator.openPmDetail(pm("in_1", unread = true))
            val deleting = coordinator.uiState.value.openPmDetail!!
            coordinator.deletePmDetail(deleting)

            // User switches to outbox and opens out_1 while inbox delete is in-flight
            coordinator.loadPrivateMessages(outbox = true)
            coordinator.openPmDetail(outboxList[0])
            val newerDetail = coordinator.uiState.value.openPmDetail

            unreadCount = 99
            deleteGate.complete(emptyList())

            val state = coordinator.uiState.value
            assertTrue(state.pmOutbox)
            assertEquals(outboxList, state.pmList)
            assertEquals(newerDetail, state.openPmDetail)
            assertFalse(state.isLoadingPmDetail)
            assertEquals(99, unreadCount)
            assertEquals(0, snacks)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `deletePmDetail stale failure after opening another detail does not clear newer loading state`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val deleteGate = CompletableDeferred<Unit>()
            val secondDetailGate = CompletableDeferred<PrivateMessageDetail>()
            var cfCalls = 0
            var snacks = 0

            val coordinator = PmCoordinator(
                scope = scope,
                fetchMessages = { listOf(pm("1"), pm("2")) },
                fetchDetail = { msg, outbox ->
                    if (msg.id == "2") secondDetailGate.await() else detail(msg.id, outbox)
                },
                deleteMessage = { _, _ ->
                    deleteGate.await()
                    throw CloudflareChallengeException("https://example.com/cf")
                },
                sendMessage = { _, _, _ -> },
                onCloudflare = { cfCalls++ },
                onLoginRequired = {},
                onSnack = { snacks++ }
            )

            coordinator.loadPrivateMessages(outbox = false)
            coordinator.openPmDetail(pm("1"))
            coordinator.deletePmDetail(coordinator.uiState.value.openPmDetail!!)

            // Open a different PM whose detail is still loading
            coordinator.openPmDetail(pm("2"))
            assertTrue(coordinator.uiState.value.isLoadingPmDetail)
            assertEquals("2", coordinator.uiState.value.openPmDetail?.id)

            // First delete fails with Cloudflare -> must NOT clear pm 2's loading state or open CF
            deleteGate.complete(Unit)
            assertTrue(coordinator.uiState.value.isLoadingPmDetail)
            assertEquals("2", coordinator.uiState.value.openPmDetail?.id)
            assertEquals(0, cfCalls)
            assertEquals(0, snacks)

            secondDetailGate.complete(detail("2", isOutbox = false))
            assertFalse(coordinator.uiState.value.isLoadingPmDetail)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `deletePmDetail matching generation and identity updates list, unread, and closes detail`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            var unreadCount = -1
            var snack = ""
            val coordinator = PmCoordinator(
                scope = scope,
                fetchMessages = { listOf(pm("1", unread = true), pm("2", unread = true)) },
                fetchDetail = { msg, outbox -> detail(msg.id, outbox) },
                deleteMessage = { _, _ -> listOf(pm("2", unread = true)) },
                sendMessage = { _, _, _ -> },
                onUnreadCountForSession = { count, _ -> unreadCount = count },
                onCloudflare = {},
                onLoginRequired = {},
                onSnack = { snack = it }
            )

            coordinator.loadPrivateMessages(outbox = false)
            coordinator.openPmDetail(pm("1", unread = true))
            coordinator.deletePmDetail(coordinator.uiState.value.openPmDetail!!)

            val state = coordinator.uiState.value
            assertNull(state.openPmDetail)
            assertFalse(state.isLoadingPmDetail)
            assertEquals(listOf(pm("2", unread = true)), state.pmList)
            assertEquals(1, unreadCount)
            assertEquals("私信已删除", snack)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `deletePmDetail same-detail failure clears loading and shows error`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            var snack = ""
            val coordinator = PmCoordinator(
                scope = scope,
                fetchMessages = { listOf(pm("1")) },
                fetchDetail = { msg, outbox -> detail(msg.id, outbox) },
                deleteMessage = { _, _ -> throw IOException("timeout") },
                sendMessage = { _, _, _ -> },
                onCloudflare = {},
                onLoginRequired = {},
                onSnack = { snack = it }
            )

            coordinator.loadPrivateMessages(outbox = false)
            coordinator.openPmDetail(pm("1"))
            coordinator.deletePmDetail(coordinator.uiState.value.openPmDetail!!)

            assertFalse(coordinator.uiState.value.isLoadingPmDetail)
            assertEquals("1", coordinator.uiState.value.openPmDetail?.id)
            assertEquals("删除失败：timeout", snack)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `delayed deletePmDetail after opening another PM in same inbox removes only deleted id, preserves B read status and concurrent deletions, recomputes unread, and emits no stale snack`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val deleteAGate = CompletableDeferred<List<PrivateMessage>>()
            var unreadCount = -1
            val snacks = mutableListOf<String>()

            val pmA = pm("A", unread = false)
            val pmBUnread = pm("B", unread = true)
            val pmCUnread = pm("C", unread = true)

            val coordinator = PmCoordinator(
                scope = scope,
                fetchMessages = { listOf(pmA, pmBUnread, pmCUnread) },
                fetchDetail = { msg, outbox -> detail(msg.id, outbox) },
                deleteMessage = { id, _ ->
                    if (id == "A") {
                        deleteAGate.await()
                    } else {
                        listOf(pmA, pmBUnread.copy(unread = false))
                    }
                },
                sendMessage = { _, _, _ -> },
                onUnreadCountForSession = { count, _ -> unreadCount = count },
                onCloudflare = {},
                onLoginRequired = {},
                onSnack = { snacks += it }
            )

            coordinator.loadPrivateMessages(outbox = false)
            assertEquals(2, unreadCount)

            // 1) Open A and start delayed delete of A
            coordinator.openPmDetail(pmA)
            coordinator.deletePmDetail(coordinator.uiState.value.openPmDetail!!)

            // 2) While A's delete is in-flight in the same inbox:
            //    open B (marks B read -> unreadCount=1) and concurrently delete C (unreadCount=0)
            coordinator.openPmDetail(pmBUnread)
            assertEquals(1, unreadCount)
            coordinator.openPmDetail(pmCUnread)
            coordinator.deletePmDetail(coordinator.uiState.value.openPmDetail!!)
            assertEquals(0, unreadCount)
            // Reopen B so B is the active detail when A's stale delete completes
            coordinator.openPmDetail(pmBUnread.copy(unread = false))
            snacks.clear()

            // 3) Stale server response for A still had B(unread=true) and C(unread=true)
            deleteAGate.complete(listOf(pmBUnread, pmCUnread))

            val state = coordinator.uiState.value
            assertFalse(state.pmOutbox)
            // Only A removed; B stays read and C is NOT reintroduced
            assertEquals(listOf(pmBUnread.copy(unread = false)), state.pmList)
            assertEquals("B", state.openPmDetail?.id)
            assertFalse(state.isLoadingPmDetail)
            assertEquals(0, unreadCount)
            assertTrue(snacks.isEmpty())
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `stale PM responses after session change do not publish unread count or overwrite state`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            var sessionGen = 1L
            val inboxGate = CompletableDeferred<List<PrivateMessage>>()
            val detailGate = CompletableDeferred<PrivateMessageDetail>()
            val deleteGate = CompletableDeferred<List<PrivateMessage>>()
            val published = mutableListOf<Pair<Int, Long>>()
            var snacks = 0

            val coordinator = PmCoordinator(
                scope = scope,
                fetchMessages = { inboxGate.await() },
                fetchDetail = { _, _ -> detailGate.await() },
                deleteMessage = { _, _ -> deleteGate.await() },
                sendMessage = { _, _, _ -> },
                onCloudflare = {},
                onLoginRequired = {},
                onSnack = { snacks++ },
                getSessionGeneration = { sessionGen },
                onUnreadCountForSession = { count, gen -> published.add(count to gen) }
            )

            coordinator.loadPrivateMessages(outbox = false)
            coordinator.openPmDetail(pm("old1", unread = true))
            coordinator.deletePmDetail(detail("old1", isOutbox = false))

            // Session changes -> cancel pending requests & advance session generation
            sessionGen = 2L
            coordinator.cancelPendingRequestsForSessionChange()

            // Stale completions arrive
            inboxGate.complete(listOf(pm("old1", unread = true), pm("old2", unread = true)))
            detailGate.complete(detail("old1", isOutbox = false))
            deleteGate.complete(listOf(pm("old2", unread = true)))

            val state = coordinator.uiState.value
            assertTrue(published.isEmpty())
            assertTrue(state.pmList.isEmpty())
            assertFalse(state.isLoadingPm)
            assertFalse(state.isLoadingPmDetail)
            assertEquals(0, snacks)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `deletePmDetail unconfirmed result keeps detail and list intact and triggers cause callback`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val snacks = mutableListOf<String>()
            val cfUrls = mutableListOf<String>()
            var loginCalls = 0
            val initialList = listOf(pm("1", unread = true))
            var nextError: PmDeleteUnconfirmedException = PmDeleteUnconfirmedException(
                "删除请求已提交，但无法解析最新列表，未能确认结果",
                IOException("bad html")
            )

            val coordinator = PmCoordinator(
                scope = scope,
                fetchMessages = { initialList },
                fetchDetail = { msg, outbox -> detail(msg.id, outbox) },
                deleteMessage = { _, _ -> throw nextError },
                sendMessage = { _, _, _ -> },
                onCloudflare = { cfUrls += it },
                onLoginRequired = { loginCalls++ },
                onSnack = { snacks += it }
            )

            coordinator.loadPrivateMessages(outbox = false)
            coordinator.openPmDetail(initialList[0])
            val listAfterOpen = coordinator.uiState.value.pmList
            coordinator.deletePmDetail(coordinator.uiState.value.openPmDetail!!)

            assertFalse(coordinator.uiState.value.isLoadingPmDetail)
            assertEquals("1", coordinator.uiState.value.openPmDetail?.id)
            assertEquals(listAfterOpen, coordinator.uiState.value.pmList)
            assertEquals(listOf("删除请求已提交，但无法解析最新列表，未能确认结果"), snacks)
            assertTrue(cfUrls.isEmpty())
            assertEquals(0, loginCalls)

            snacks.clear()
            nextError = PmDeleteUnconfirmedException(
                "删除请求已提交，但重新读取列表时触发安全验证，未能确认结果",
                CloudflareChallengeException("https://www.f101w.com/cn/pm_inbox.php")
            )
            coordinator.deletePmDetail(coordinator.uiState.value.openPmDetail!!)
            assertEquals(listOf("https://www.f101w.com/cn/pm_inbox.php"), cfUrls)
            assertEquals(listOf("删除请求已提交，但重新读取列表时触发安全验证，未能确认结果"), snacks)
            assertEquals(listAfterOpen, coordinator.uiState.value.pmList)

            snacks.clear()
            nextError = PmDeleteUnconfirmedException(
                "删除请求已提交，但重新读取列表时需要登录，未能确认结果",
                LoginRequiredException("https://www.f101w.com/cn/myaccount.php")
            )
            coordinator.deletePmDetail(coordinator.uiState.value.openPmDetail!!)
            assertEquals(1, loginCalls)
            assertEquals(listOf("删除请求已提交，但重新读取列表时需要登录，未能确认结果"), snacks)
            assertEquals(listAfterOpen, coordinator.uiState.value.pmList)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `stale unconfirmed delete after box switch does not show snack or trigger cloudflare`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val deleteGate = CompletableDeferred<Unit>()
            val snacks = mutableListOf<String>()
            var cfCalls = 0
            val outboxList = listOf(pm("out_1", unread = false))

            val coordinator = PmCoordinator(
                scope = scope,
                fetchMessages = { outbox -> if (outbox) outboxList else listOf(pm("in_1")) },
                fetchDetail = { msg, outbox -> detail(msg.id, outbox) },
                deleteMessage = { _, _ ->
                    deleteGate.await()
                    throw PmDeleteUnconfirmedException(
                        "未能确认",
                        CloudflareChallengeException("https://www.f101w.com/cn/pm_inbox.php")
                    )
                },
                sendMessage = { _, _, _ -> },
                onCloudflare = { cfCalls++ },
                onLoginRequired = {},
                onSnack = { snacks += it }
            )

            coordinator.loadPrivateMessages(outbox = false)
            coordinator.openPmDetail(pm("in_1"))
            coordinator.deletePmDetail(coordinator.uiState.value.openPmDetail!!)

            coordinator.loadPrivateMessages(outbox = true)
            coordinator.openPmDetail(outboxList[0])

            deleteGate.complete(Unit)

            assertTrue(snacks.isEmpty())
            assertEquals(0, cfCalls)
            assertEquals("out_1", coordinator.uiState.value.openPmDetail?.id)
            assertEquals(outboxList, coordinator.uiState.value.pmList)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `queued sends are discarded if the draft closes or the account changes before dispatch`() {
        val dispatcher = ManualDispatcher()
        val scope = CoroutineScope(SupervisorJob() + dispatcher)
        try {
            var session = 1L
            val recipients = mutableListOf<String>()
            val coordinator = PmCoordinator(
                scope = scope,
                fetchMessages = { emptyList() },
                fetchDetail = { msg, outbox -> detail(msg.id, outbox) },
                deleteMessage = { _, _ -> emptyList() },
                sendMessage = { to, _, _ -> recipients.add(to) },
                onCloudflare = {},
                onLoginRequired = {},
                onSnack = {},
                getSessionGeneration = { session }
            )

            coordinator.openPmModal("alice", "Subject")
            coordinator.updatePmModalBodyDraft("First draft")
            coordinator.sendPmFromModal()
            coordinator.closePmModal()
            coordinator.openPmModal("bob", "Reply")
            coordinator.updatePmModalBodyDraft("Second draft")
            dispatcher.runPending()
            assertTrue(recipients.isEmpty())

            coordinator.sendPmFromModal()
            session++
            dispatcher.runPending()
            assertTrue(recipients.isEmpty())
            assertFalse(coordinator.uiState.value.isSendingPmModal)
            assertEquals("Second draft", coordinator.uiState.value.pmModalBodyDraft)

            coordinator.sendPmFromModal()
            dispatcher.runPending()
            assertEquals(listOf("bob"), recipients)
            assertNull(coordinator.uiState.value.pmModalRecipient)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `compose draft claims send before launch, blocks duplicate taps, keeps list loading independent, and clears only on success`() = runBlocking {
        val dispatcher = ManualDispatcher()
        val scope = CoroutineScope(SupervisorJob() + dispatcher)
        try {
            val sendGate = CompletableDeferred<Unit>()
            val listGate = CompletableDeferred<List<PrivateMessage>>()
            var sendCalls = 0
            val sentPayloads = mutableListOf<Triple<String, String, String>>()
            val fetchedBoxes = mutableListOf<Boolean>()
            val snacks = mutableListOf<String>()

            val coordinator = PmCoordinator(
                scope = scope,
                fetchMessages = { outbox ->
                    fetchedBoxes += outbox
                    if (outbox) listOf(pm("out_1", unread = false)) else listGate.await()
                },
                fetchDetail = { msg, outbox -> detail(msg.id, outbox) },
                deleteMessage = { _, _ -> emptyList() },
                sendMessage = { to, title, body ->
                    sendCalls++
                    sentPayloads += Triple(to, title, body)
                    sendGate.await()
                },
                onCloudflare = {},
                onLoginRequired = {},
                onSnack = { snacks += it }
            )

            coordinator.openPmCompose(recipient = "  alice  ")
            coordinator.updatePmSubjectDraft("  Hello  ")
            coordinator.updatePmBodyDraft("  World  ")

            // Enforce length limits while keeping existing text
            coordinator.updatePmSubjectDraft("x".repeat(PmCoordinator.MAX_SUBJECT_LENGTH + 1))
            coordinator.updatePmBodyDraft("y".repeat(PmCoordinator.MAX_BODY_LENGTH + 1))
            assertEquals("  Hello  ", coordinator.uiState.value.pmSubjectDraft)
            assertEquals("  World  ", coordinator.uiState.value.pmBodyDraft)

            coordinator.sendPrivateMessage()
            // Claimed synchronously BEFORE coroutine runs
            assertTrue(coordinator.uiState.value.isSendingPmCompose)
            assertFalse(coordinator.uiState.value.isLoadingPm)
            assertEquals(0, sendCalls)

            // Duplicate taps before dispatch and edits while sending are ignored
            coordinator.sendPrivateMessage()
            coordinator.updatePmBodyDraft("Mutated")
            assertEquals("  World  ", coordinator.uiState.value.pmBodyDraft)

            dispatcher.runPending()
            assertEquals(1, sendCalls)
            assertEquals(listOf(Triple("alice", "Hello", "World")), sentPayloads)
            coordinator.sendPrivateMessage()
            dispatcher.runPending()
            assertEquals(1, sendCalls)

            // Background list refresh while sending does not clear draft or affect send flag
            coordinator.loadPrivateMessages(outbox = false)
            dispatcher.runPending()
            assertTrue(coordinator.uiState.value.isLoadingPm)
            assertTrue(coordinator.uiState.value.isSendingPmCompose)
            assertTrue(coordinator.uiState.value.pmComposeOpen)
            assertEquals("  alice  ", coordinator.uiState.value.pmRecipientDraft)

            listGate.complete(listOf(pm("in_1")))
            dispatcher.runPending()
            assertFalse(coordinator.uiState.value.isLoadingPm)
            assertTrue(coordinator.uiState.value.isSendingPmCompose)
            assertTrue(coordinator.uiState.value.pmComposeOpen)

            // Send succeeds -> clears compose draft, closes compose, emits snack, refreshes outbox
            sendGate.complete(Unit)
            dispatcher.runPending()

            val state = coordinator.uiState.value
            assertFalse(state.pmComposeOpen)
            assertFalse(state.isSendingPmCompose)
            assertFalse(state.isLoadingPm)
            assertEquals("", state.pmRecipientDraft)
            assertEquals("", state.pmSubjectDraft)
            assertEquals("", state.pmBodyDraft)
            assertNull(state.pmComposeError)
            assertEquals(listOf("私信已发送给 alice"), snacks)
            assertTrue(state.pmOutbox)
            assertEquals(listOf(false, true), fetchedBoxes)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `modal send is independent of list loading, preserves inline compose draft, and blocks cross-entry double send`() = runBlocking {
        val dispatcher = ManualDispatcher()
        val scope = CoroutineScope(SupervisorJob() + dispatcher)
        try {
            val modalGate = CompletableDeferred<Unit>()
            var sendCalls = 0
            val fetchedBoxes = mutableListOf<Boolean>()
            val snacks = mutableListOf<String>()

            val coordinator = PmCoordinator(
                scope = scope,
                fetchMessages = { outbox ->
                    fetchedBoxes += outbox
                    emptyList()
                },
                fetchDetail = { msg, outbox -> detail(msg.id, outbox) },
                deleteMessage = { _, _ -> emptyList() },
                sendMessage = { _, _, _ ->
                    sendCalls++
                    modalGate.await()
                },
                onCloudflare = {},
                onLoginRequired = {},
                onSnack = { snacks += it }
            )

            // User leaves an inline compose draft open in PM tab
            coordinator.openPmCompose("alice")
            coordinator.updatePmSubjectDraft("Inline Sub")
            coordinator.updatePmBodyDraft("Inline Body")

            // User opens PM modal from reply/profile with a long prefilled subject (>90)
            val longReplySubject = "Re: " + "s".repeat(100)
            coordinator.openPmModal("bob", longReplySubject)
            assertEquals(PmCoordinator.MAX_SUBJECT_LENGTH, coordinator.uiState.value.pmModalSubjectDraft.length)
            assertEquals("bob", coordinator.uiState.value.pmModalRecipientDraft)
            coordinator.updatePmModalBodyDraft("Modal Body")

            // Accidental duplicate open with same target keeps draft
            coordinator.openPmModal("bob", longReplySubject)
            assertEquals("Modal Body", coordinator.uiState.value.pmModalBodyDraft)

            coordinator.sendPmFromModal()
            assertTrue(coordinator.uiState.value.isSendingPmModal)
            assertFalse(coordinator.uiState.value.isSendingPmCompose)
            assertFalse(coordinator.uiState.value.isLoadingPm)

            // Cross-entry attempt while modal POST is in-flight is blocked
            coordinator.sendPrivateMessage()
            dispatcher.runPending()
            assertEquals(1, sendCalls)
            assertEquals("上一条私信仍在发送，请稍后再试", coordinator.uiState.value.pmComposeError)

            modalGate.complete(Unit)
            dispatcher.runPending()

            val state = coordinator.uiState.value
            // Modal cleared & closed
            assertNull(state.pmModalRecipient)
            assertEquals("", state.pmModalRecipientDraft)
            assertEquals("", state.pmModalSubjectDraft)
            assertEquals("", state.pmModalBodyDraft)
            assertFalse(state.isSendingPmModal)
            assertNull(state.pmModalError)
            // Inline compose draft untouched
            assertTrue(state.pmComposeOpen)
            assertEquals("alice", state.pmRecipientDraft)
            assertEquals("Inline Sub", state.pmSubjectDraft)
            assertEquals("Inline Body", state.pmBodyDraft)
            // Modal send did not force list reload or switch box
            assertTrue(fetchedBoxes.isEmpty())
            assertEquals(listOf("私信已发送给 bob"), snacks)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `network failure, cloudflare, and login required keep both drafts and allow manual resubmit after session refresh`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            var sessionGen = 1L
            var sendCalls = 0
            var nextError: Exception? = IOException("timeout")
            val cfUrls = mutableListOf<String>()
            var loginCalls = 0
            val snacks = mutableListOf<String>()

            val coordinator = PmCoordinator(
                scope = scope,
                fetchMessages = { listOf(pm("in_1")) },
                fetchDetail = { msg, outbox -> detail(msg.id, outbox) },
                deleteMessage = { _, _ -> emptyList() },
                sendMessage = { _, _, _ ->
                    sendCalls++
                    nextError?.let { throw it }
                },
                onCloudflare = { cfUrls += it },
                onLoginRequired = { loginCalls++ },
                onSnack = { snacks += it },
                getSessionGeneration = { sessionGen }
            )

            // 1) Inline compose: network failure keeps draft without auto retry
            coordinator.openPmCompose("alice")
            coordinator.updatePmSubjectDraft("Sub 1")
            coordinator.updatePmBodyDraft("Body 1")
            coordinator.sendPrivateMessage()
            assertEquals(1, sendCalls)
            assertTrue(coordinator.uiState.value.pmComposeOpen)
            assertFalse(coordinator.uiState.value.isSendingPmCompose)
            assertEquals("alice", coordinator.uiState.value.pmRecipientDraft)
            assertEquals("Sub 1", coordinator.uiState.value.pmSubjectDraft)
            assertEquals("Body 1", coordinator.uiState.value.pmBodyDraft)
            assertTrue(coordinator.uiState.value.pmComposeError!!.contains("timeout"))

            // 2) Inline compose: Cloudflare challenge keeps draft; simulated WebView close refresh keeps draft & clears stale error
            nextError = CloudflareChallengeException("https://example.com/pm_send.php")
            coordinator.sendPrivateMessage()
            assertEquals(2, sendCalls)
            assertEquals(listOf("https://example.com/pm_send.php"), cfUrls)
            assertTrue(coordinator.uiState.value.pmComposeError!!.contains("Cloudflare"))

            sessionGen = 2L
            coordinator.cancelPendingRequestsForSessionChange()
            coordinator.loadPrivateMessages(outbox = false)
            assertTrue(coordinator.uiState.value.pmComposeOpen)
            assertEquals("alice", coordinator.uiState.value.pmRecipientDraft)
            assertEquals("Sub 1", coordinator.uiState.value.pmSubjectDraft)
            assertEquals("Body 1", coordinator.uiState.value.pmBodyDraft)
            assertNull(coordinator.uiState.value.pmComposeError)

            // Manual resubmit after verification succeeds
            nextError = null
            coordinator.sendPrivateMessage()
            assertEquals(3, sendCalls)
            assertFalse(coordinator.uiState.value.pmComposeOpen)
            assertEquals("", coordinator.uiState.value.pmBodyDraft)

            // 3) Modal: Login required keeps draft; simulated login WebView close refresh keeps draft; manual resubmit succeeds
            coordinator.openPmModal("bob", "Re: Hello")
            coordinator.updatePmModalBodyDraft("Modal Retry Body")
            nextError = LoginRequiredException("https://example.com/myaccount.php")
            coordinator.sendPmFromModal()
            assertEquals(4, sendCalls)
            assertEquals(1, loginCalls)
            assertEquals("bob", coordinator.uiState.value.pmModalRecipient)
            assertEquals("Re: Hello", coordinator.uiState.value.pmModalSubjectDraft)
            assertEquals("Modal Retry Body", coordinator.uiState.value.pmModalBodyDraft)
            assertTrue(coordinator.uiState.value.pmModalError!!.contains("登录"))

            sessionGen = 3L
            coordinator.cancelPendingRequestsForSessionChange()
            coordinator.loadPrivateMessages(outbox = false)
            assertEquals("bob", coordinator.uiState.value.pmModalRecipient)
            assertEquals("Re: Hello", coordinator.uiState.value.pmModalSubjectDraft)
            assertEquals("Modal Retry Body", coordinator.uiState.value.pmModalBodyDraft)
            assertNull(coordinator.uiState.value.pmModalError)

            nextError = null
            coordinator.sendPmFromModal()
            assertEquals(5, sendCalls)
            assertNull(coordinator.uiState.value.pmModalRecipient)
            assertEquals("", coordinator.uiState.value.pmModalBodyDraft)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `stale send success after close and reopen does not close new compose draft or trigger side effects`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val firstGate = CompletableDeferred<Unit>()
            var sendCalls = 0
            val fetchedBoxes = mutableListOf<Boolean>()
            val snacks = mutableListOf<String>()

            val coordinator = PmCoordinator(
                scope = scope,
                fetchMessages = { outbox ->
                    fetchedBoxes += outbox
                    emptyList()
                },
                fetchDetail = { msg, outbox -> detail(msg.id, outbox) },
                deleteMessage = { _, _ -> emptyList() },
                sendMessage = { to, _, _ ->
                    sendCalls++
                    if (to == "old_user") firstGate.await()
                },
                onCloudflare = {},
                onLoginRequired = {},
                onSnack = { snacks += it }
            )

            coordinator.openPmCompose("old_user")
            coordinator.updatePmSubjectDraft("Old Sub")
            coordinator.updatePmBodyDraft("Old Body")
            coordinator.sendPrivateMessage()
            assertTrue(coordinator.uiState.value.isSendingPmCompose)

            // Explicit close discards old draft and unlocks UI, without cancelling the in-flight POST
            coordinator.closePmCompose()
            assertFalse(coordinator.uiState.value.pmComposeOpen)
            assertFalse(coordinator.uiState.value.isSendingPmCompose)
            assertEquals("", coordinator.uiState.value.pmBodyDraft)

            // Reopen and draft a different message while old POST is still in-flight
            coordinator.openPmCompose("new_user")
            coordinator.updatePmSubjectDraft("New Sub")
            coordinator.updatePmBodyDraft("New Body")
            coordinator.sendPrivateMessage()
            assertEquals(1, sendCalls)
            assertEquals("上一条私信仍在发送，请稍后再试", coordinator.uiState.value.pmComposeError)

            // Stale success arrives -> must NOT close, clear, snack, or reload outbox
            firstGate.complete(Unit)
            assertTrue(coordinator.uiState.value.pmComposeOpen)
            assertEquals("new_user", coordinator.uiState.value.pmRecipientDraft)
            assertEquals("New Sub", coordinator.uiState.value.pmSubjectDraft)
            assertEquals("New Body", coordinator.uiState.value.pmBodyDraft)
            assertFalse(coordinator.uiState.value.isSendingPmCompose)
            assertTrue(snacks.isEmpty())
            assertTrue(fetchedBoxes.isEmpty())

            // Now manual send of new draft succeeds
            coordinator.sendPrivateMessage()
            assertEquals(2, sendCalls)
            assertFalse(coordinator.uiState.value.pmComposeOpen)
            assertEquals(listOf("私信已发送给 new_user"), snacks)
            assertEquals(listOf(true), fetchedBoxes)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `stale modal failure after close and reopen with same recipient does not set error or trigger callbacks`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val firstGate = CompletableDeferred<Unit>()
            var cfCalls = 0
            var loginCalls = 0
            val snacks = mutableListOf<String>()

            val coordinator = PmCoordinator(
                scope = scope,
                fetchMessages = { emptyList() },
                fetchDetail = { msg, outbox -> detail(msg.id, outbox) },
                deleteMessage = { _, _ -> emptyList() },
                sendMessage = { _, _, _ ->
                    firstGate.await()
                    throw CloudflareChallengeException("https://example.com/pm_send.php")
                },
                onCloudflare = { cfCalls++ },
                onLoginRequired = { loginCalls++ },
                onSnack = { snacks += it }
            )

            coordinator.openPmModal("alice", "Re: Old")
            coordinator.updatePmModalBodyDraft("Old body")
            coordinator.sendPmFromModal()

            coordinator.closePmModal()
            coordinator.openPmModal("alice", "Re: Old")
            coordinator.updatePmModalBodyDraft("New body")

            firstGate.complete(Unit)

            assertEquals("alice", coordinator.uiState.value.pmModalRecipient)
            assertEquals("New body", coordinator.uiState.value.pmModalBodyDraft)
            assertFalse(coordinator.uiState.value.isSendingPmModal)
            assertNull(coordinator.uiState.value.pmModalError)
            assertEquals(0, cfCalls)
            assertEquals(0, loginCalls)
            assertTrue(snacks.isEmpty())
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `in-flight send completing after session change does not close draft, emit snack, or trigger callbacks`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            var sessionGen = 1L
            val sendGate = CompletableDeferred<Unit>()
            var sendCalls = 0
            val snacks = mutableListOf<String>()
            val fetchedBoxes = mutableListOf<Boolean>()
            var cfCalls = 0
            var loginCalls = 0

            val coordinator = PmCoordinator(
                scope = scope,
                fetchMessages = { outbox ->
                    fetchedBoxes += outbox
                    emptyList()
                },
                fetchDetail = { msg, outbox -> detail(msg.id, outbox) },
                deleteMessage = { _, _ -> emptyList() },
                sendMessage = { _, _, _ ->
                    sendCalls++
                    if (sendCalls == 1) {
                        sendGate.await()
                    }
                },
                onCloudflare = { cfCalls++ },
                onLoginRequired = { loginCalls++ },
                onSnack = { snacks += it },
                getSessionGeneration = { sessionGen }
            )

            coordinator.openPmCompose("alice")
            coordinator.updatePmSubjectDraft("Draft Sub")
            coordinator.updatePmBodyDraft("Draft Body")
            coordinator.sendPrivateMessage()

            // Session changes while POST is in-flight
            sessionGen = 2L
            coordinator.cancelPendingRequestsForSessionChange()
            assertFalse(coordinator.uiState.value.isSendingPmCompose)
            assertTrue(coordinator.uiState.value.pmComposeOpen)
            assertEquals("Draft Body", coordinator.uiState.value.pmBodyDraft)

            // Cannot fire a duplicate POST before the old in-flight POST finishes
            coordinator.sendPrivateMessage()
            assertEquals(1, sendCalls)
            assertEquals("上一条私信仍在发送，请稍后再试", coordinator.uiState.value.pmComposeError)

            // Old POST succeeds in old session -> ignored completely
            sendGate.complete(Unit)
            assertTrue(coordinator.uiState.value.pmComposeOpen)
            assertEquals("alice", coordinator.uiState.value.pmRecipientDraft)
            assertEquals("Draft Sub", coordinator.uiState.value.pmSubjectDraft)
            assertEquals("Draft Body", coordinator.uiState.value.pmBodyDraft)
            assertTrue(snacks.isEmpty())
            assertTrue(fetchedBoxes.isEmpty())
            assertEquals(0, cfCalls)
            assertEquals(0, loginCalls)

            // Manual resubmit in new session succeeds
            coordinator.sendPrivateMessage()
            assertEquals(2, sendCalls)
            assertFalse(coordinator.uiState.value.pmComposeOpen)
            assertEquals(listOf("私信已发送给 alice"), snacks)
            assertEquals(listOf(true), fetchedBoxes)

            // Repeat for stale LoginRequired failure after session change
            snacks.clear()
            fetchedBoxes.clear()
            val failGate = CompletableDeferred<Unit>()
            var failCalls = 0
            val failCoordinator = PmCoordinator(
                scope = scope,
                fetchMessages = { emptyList() },
                fetchDetail = { msg, outbox -> detail(msg.id, outbox) },
                deleteMessage = { _, _ -> emptyList() },
                sendMessage = { _, _, _ ->
                    failCalls++
                    if (failCalls == 1) {
                        failGate.await()
                        throw LoginRequiredException("https://example.com/myaccount.php")
                    }
                },
                onCloudflare = { cfCalls++ },
                onLoginRequired = { loginCalls++ },
                onSnack = { snacks += it },
                getSessionGeneration = { sessionGen }
            )
            failCoordinator.openPmModal("bob", "Re: Hi")
            failCoordinator.updatePmModalBodyDraft("Keep me")
            failCoordinator.sendPmFromModal()

            sessionGen = 3L
            failCoordinator.cancelPendingRequestsForSessionChange()
            failGate.complete(Unit)

            assertEquals("bob", failCoordinator.uiState.value.pmModalRecipient)
            assertEquals("Keep me", failCoordinator.uiState.value.pmModalBodyDraft)
            assertFalse(failCoordinator.uiState.value.isSendingPmModal)
            assertNull(failCoordinator.uiState.value.pmModalError)
            assertEquals(0, cfCalls)
            assertEquals(0, loginCalls)
            assertTrue(snacks.isEmpty())
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `active modal switch resets body and invalidates previous in-flight modal send`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val firstGate = CompletableDeferred<Unit>()
            val snacks = mutableListOf<String>()

            val coordinator = PmCoordinator(
                scope = scope,
                fetchMessages = { emptyList() },
                fetchDetail = { msg, outbox -> detail(msg.id, outbox) },
                deleteMessage = { _, _ -> emptyList() },
                sendMessage = { to, _, _ ->
                    if (to == "alice") firstGate.await()
                },
                onCloudflare = {},
                onLoginRequired = {},
                onSnack = { snacks += it }
            )

            coordinator.openPmModal("alice", "Re: A")
            coordinator.updatePmModalBodyDraft("Body A")
            coordinator.sendPmFromModal()

            coordinator.openPmModal("charlie", "Re: C")
            assertEquals("charlie", coordinator.uiState.value.pmModalRecipientDraft)
            assertEquals("Re: C", coordinator.uiState.value.pmModalSubjectDraft)
            assertEquals("", coordinator.uiState.value.pmModalBodyDraft)
            assertFalse(coordinator.uiState.value.isSendingPmModal)

            firstGate.complete(Unit)
            assertEquals("charlie", coordinator.uiState.value.pmModalRecipient)
            assertTrue(snacks.isEmpty())
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `loadPrivateMessages classifies error kinds without string matching and clears on retry`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            var nextError: Exception? = PmParseException("私信列表表头列数异常 (3)")
            val cfUrls = mutableListOf<String>()
            val coordinator = PmCoordinator(
                scope = scope,
                fetchMessages = { nextError?.let { throw it } ?: listOf(pm("ok_1", unread = false)) },
                fetchDetail = { msg, outbox -> detail(msg.id, outbox) },
                deleteMessage = { _, _ -> emptyList() },
                sendMessage = { _, _, _ -> },
                onCloudflare = { cfUrls += it },
                onLoginRequired = {},
                onSnack = {}
            )

            // Parse error -> PARSE (must NOT show login prompt)
            coordinator.loadPrivateMessages(outbox = true)
            assertEquals(PmListErrorKind.PARSE, coordinator.uiState.value.pmErrorKind)
            assertEquals("私信列表表头列数异常 (3)", coordinator.uiState.value.pmError)
            val parseDisplay = resolvePmErrorCardDisplay(
                coordinator.uiState.value.pmError!!,
                coordinator.uiState.value.pmErrorKind
            )
            assertEquals(PmErrorAction.RETRY, parseDisplay.actionType)
            assertEquals("重试", parseDisplay.actionLabel)

            // Network error whose message mentions "登录" -> still NETWORK / RETRY (no text sniffing!)
            nextError = IOException("网关超时，无法确认登录状态")
            coordinator.loadPrivateMessages(outbox = true)
            assertEquals(PmListErrorKind.NETWORK, coordinator.uiState.value.pmErrorKind)
            assertEquals(
                PmErrorAction.RETRY,
                resolvePmErrorCardDisplay(
                    coordinator.uiState.value.pmError!!,
                    coordinator.uiState.value.pmErrorKind
                ).actionType
            )

            // Cloudflare challenge -> CLOUDFLARE + opens CF callback + RETRY action
            nextError = CloudflareChallengeException("https://www.f101w.com/cn/pm_outbox.php")
            coordinator.loadPrivateMessages(outbox = true)
            assertEquals(PmListErrorKind.CLOUDFLARE, coordinator.uiState.value.pmErrorKind)
            assertEquals(listOf("https://www.f101w.com/cn/pm_outbox.php"), cfUrls)
            assertEquals(
                PmErrorAction.RETRY,
                resolvePmErrorCardDisplay(
                    coordinator.uiState.value.pmError!!,
                    coordinator.uiState.value.pmErrorKind
                ).actionType
            )

            // Login required -> LOGIN_REQUIRED + login action
            nextError = LoginRequiredException("https://www.f101w.com/cn/myaccount.php")
            coordinator.loadPrivateMessages(outbox = true)
            assertEquals(PmListErrorKind.LOGIN_REQUIRED, coordinator.uiState.value.pmErrorKind)
            val loginDisplay = resolvePmErrorCardDisplay(
                coordinator.uiState.value.pmError!!,
                coordinator.uiState.value.pmErrorKind
            )
            assertEquals(PmErrorAction.LOGIN, loginDisplay.actionType)
            assertEquals("去登录并同步 Cookie", loginDisplay.actionLabel)

            // Retry succeeds -> clears error and errorKind
            nextError = null
            coordinator.loadPrivateMessages(outbox = true)
            assertNull(coordinator.uiState.value.pmError)
            assertNull(coordinator.uiState.value.pmErrorKind)
            assertEquals(listOf(pm("ok_1", unread = false)), coordinator.uiState.value.pmList)

            // Unknown/null errorKind defaults safely to RETRY
            assertEquals(
                PmErrorAction.RETRY,
                resolvePmErrorCardDisplay("未知错误", null).actionType
            )
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `stale load failure after switching box or session does not overwrite pmErrorKind`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val outboxGate = CompletableDeferred<Unit>()
            var sessionGen = 1L
            val coordinator = PmCoordinator(
                scope = scope,
                fetchMessages = { outbox ->
                    if (outbox) {
                        outboxGate.await()
                        throw LoginRequiredException("https://www.f101w.com/cn/myaccount.php")
                    } else {
                        emptyList()
                    }
                },
                fetchDetail = { msg, outbox -> detail(msg.id, outbox) },
                deleteMessage = { _, _ -> emptyList() },
                sendMessage = { _, _, _ -> },
                onCloudflare = {},
                onLoginRequired = {},
                onSnack = {},
                getSessionGeneration = { sessionGen }
            )

            // Start slow outbox load, then switch to inbox which succeeds
            coordinator.loadPrivateMessages(outbox = true)
            coordinator.loadPrivateMessages(outbox = false)
            assertFalse(coordinator.uiState.value.pmOutbox)
            assertNull(coordinator.uiState.value.pmError)
            assertNull(coordinator.uiState.value.pmErrorKind)

            // Stale outbox LoginRequired failure must NOT overwrite inbox state
            outboxGate.complete(Unit)
            assertNull(coordinator.uiState.value.pmError)
            assertNull(coordinator.uiState.value.pmErrorKind)

            // Session change invalidation also blocks stale errorKind
            val sessionGate = CompletableDeferred<Unit>()
            val sCoordinator = PmCoordinator(
                scope = scope,
                fetchMessages = {
                    sessionGate.await()
                    throw PmParseException("stale parse")
                },
                fetchDetail = { msg, outbox -> detail(msg.id, outbox) },
                deleteMessage = { _, _ -> emptyList() },
                sendMessage = { _, _, _ -> },
                onCloudflare = {},
                onLoginRequired = {},
                onSnack = {},
                getSessionGeneration = { sessionGen }
            )
            sCoordinator.loadPrivateMessages(outbox = true)
            sessionGen = 2L
            sCoordinator.cancelPendingRequestsForSessionChange()
            sessionGate.complete(Unit)
            assertNull(sCoordinator.uiState.value.pmError)
            assertNull(sCoordinator.uiState.value.pmErrorKind)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun prefilledModalOnlyPromptsAfterEditing() {
        val state = PmUiState(
            pmModalRecipient = "fixture", pmModalRecipientDraft = "fixture",
            pmModalInitialSubject = "Re: test", pmModalSubjectDraft = "Re: test"
        )
        assertEquals(false, state.hasEditedModal())
        assertEquals(true, state.copy(pmModalBodyDraft = "draft").hasEditedModal())
        assertEquals(true, state.copy(pmModalSubjectDraft = "").hasEditedModal())
        assertEquals(true, state.copy(pmModalRecipientDraft = "other").hasEditedModal())
    }

}
