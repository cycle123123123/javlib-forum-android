package com.javlib.forum.data.network

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import java.io.IOException

class ReadPolicyTest {
    @Test
    fun transientFailureRetriesOnceAfterFullLoad() = runBlocking {
        val modes = mutableListOf<Boolean>()
        val value = readWithRetry(true) {
            modes.add(it)
            if (it) throw TransientReadException("failed")
            "ok"
        }
        assertEquals("ok", value)
        assertEquals(listOf(true, false), modes)
    }

    @Test
    fun terminalErrorsArePropagatedWithoutRetry() = runBlocking {
        for (error in listOf(OriginUnavailableException("timeout"), IOException("reset"), CancellationException())) {
            var count = 0
            val result = runCatching { readWithRetry<String>(false) { count++; throw error } }
            val failure = result.exceptionOrNull()
            assertEquals(error.javaClass, failure?.javaClass)
            assertEquals(error.message, failure?.message)
            assertEquals(1, count)
        }
    }

    @Test
    fun repeatedFailureStopsAfterTwoAttempts() = runBlocking {
        var count = 0
        val result = runCatching {
            readWithRetry<String>(false) { count++; throw TransientReadException("failed") }
        }
        assertTrue(result.exceptionOrNull() is TransientReadException)
        assertEquals(2, count)
    }

    @Test
    fun deadlineCancelsPendingAttemptAndRunsCleanup() = runBlocking {
        var cleanedUp = false
        var count = 0
        val result = runCatching {
            readWithRetry<String>(true, budgetMs = 100L) {
                count++
                try {
                    awaitCancellation()
                } finally {
                    cleanedUp = true
                }
            }
        }
        assertTrue(result.exceptionOrNull() is IOException)
        assertTrue(cleanedUp)
        assertEquals(1, count)
    }
}
