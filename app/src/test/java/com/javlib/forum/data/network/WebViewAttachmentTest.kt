package com.javlib.forum.data.network

import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class WebViewAttachmentTest {
    @Test
    fun simultaneousReadersShareOneViewAndWaitForReplacementAfterDetach() = runBlocking {
        val views = MutableStateFlow<Any?>(null)
        val first = async(start = CoroutineStart.UNDISPATCHED) { views.awaitAttachment() }
        val second = async(start = CoroutineStart.UNDISPATCHED) { views.awaitAttachment() }
        assertFalse(first.isCompleted)
        assertFalse(second.isCompleted)
        val mounted = Any()
        views.value = mounted
        assertSame(mounted, first.await())
        assertSame(mounted, second.await())
        assertSame(mounted, views.awaitAttachment())
        views.value = null
        val next = async(start = CoroutineStart.UNDISPATCHED) { views.awaitAttachment() }
        assertFalse(next.isCompleted)
        val replacement = Any()
        views.value = replacement
        assertSame(replacement, next.await())
    }

    @Test
    fun cancelledAndTimedOutWaitersDoNotBlockLaterAttachment() = runBlocking {
        val views = MutableStateFlow<Any?>(null)
        val waiting = async(start = CoroutineStart.UNDISPATCHED) { views.awaitAttachment() }
        waiting.cancel()
        waiting.join()
        assertTrue(waiting.isCancelled)
        val failure = runCatching { views.awaitAttachment(30) }.exceptionOrNull()
        assertTrue(failure is OriginUnavailableException)
        val mounted = Any()
        views.value = mounted
        assertSame(mounted, views.awaitAttachment())
    }
}
