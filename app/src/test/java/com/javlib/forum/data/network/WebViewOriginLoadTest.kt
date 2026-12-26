package com.javlib.forum.data.network

import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

class WebViewOriginLoadTest {
    private val origin = "https://forum.example"
    private val boardsUrl = "$origin/cn/publicgroups.php"

    @Test
    fun `only same origin forum reads can proceed early`() = runBlocking {
        val load = WebViewOriginLoad(origin, boardsUrl)
        val forumRead = async(start = CoroutineStart.UNDISPATCHED) { load.awaitReady(boardsUrl) }
        val regularRequest = async(start = CoroutineStart.UNDISPATCHED) { load.awaitReady(null) }
        val otherOrigin = async(start = CoroutineStart.UNDISPATCHED) {
            load.awaitReady("https://forum.example:8443/cn/publicgroups.php")
        }

        load.forumReadReady.complete(Unit)
        forumRead.await()
        yield()
        assertFalse(regularRequest.isCompleted)
        assertFalse(otherOrigin.isCompleted)
        load.finish()
        regularRequest.await()
        otherOrigin.await()
    }

    @Test
    fun `finishing an unrecognized page releases readers through the normal path`() = runBlocking {
        val load = WebViewOriginLoad(origin, boardsUrl)
        assertFalse(load.forumReadReady.isCompleted)
        load.finish()
        assertTrue(load.forumReadReady.isCompleted)
        load.awaitReady(boardsUrl)
        load.awaitReady(null)
    }

    @Test
    fun `navigation failure is delivered to both waiting paths`() = runBlocking {
        val load = WebViewOriginLoad(origin, boardsUrl)
        val error = IOException("WebView 已重置")
        load.fail(error)
        val earlyFailure = runCatching { load.awaitReady(boardsUrl) }.exceptionOrNull()
        val regularFailure = runCatching { load.awaitReady(null) }.exceptionOrNull()
        assertTrue(earlyFailure is IOException)
        assertTrue(regularFailure is IOException)
        assertEquals(error.message, earlyFailure?.message)
        assertEquals(error.message, regularFailure?.message)
    }

    @Test
    fun `origin matching uses scheme host and effective port`() {
        val load = WebViewOriginLoad(origin, boardsUrl)
        assertTrue(load.isSameOrigin("https://FORUM.example:443/other"))
        assertFalse(load.isSameOrigin("http://forum.example/cn/publicgroups.php"))
        assertFalse(load.isSameOrigin("https://forum.example.evil.test/cn/publicgroups.php"))
        assertFalse(load.isSameOrigin("https://forum.example:8443/cn/publicgroups.php"))
    }
}
