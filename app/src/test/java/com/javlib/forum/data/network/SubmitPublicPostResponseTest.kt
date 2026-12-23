package com.javlib.forum.data.network

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

class SubmitPublicPostResponseTest {

    @Test
    fun `login redirect or login form html throws LoginRequiredException`() {
        val redirectResp = WebViewHttpResponse(
            statusCode = 200,
            finalUrl = "https://www.javlibrary.com/cn/login.php",
            body = ""
        )
        val redirectErr = runCatching {
            parseSubmitPublicPostResponse(
                resp = redirectResp,
                topicId = 0,
                challengeUrl = "https://www.javlibrary.com/cn/publicgroup.php?id=11",
                loginUrl = "https://www.javlibrary.com/cn/myaccount.php"
            )
        }.exceptionOrNull()
        assertTrue(redirectErr is LoginRequiredException)

        val formResp = WebViewHttpResponse(
            statusCode = 200,
            finalUrl = "https://www.javlibrary.com/ajax/ajax_publicpost_submit.php",
            body = """<html><body><form><input name="userid"><input type="password"></form></body></html>"""
        )
        val formErr = runCatching {
            parseSubmitPublicPostResponse(
                resp = formResp,
                topicId = 0,
                challengeUrl = "https://www.javlibrary.com/cn/publicgroup.php?id=11",
                loginUrl = "https://www.javlibrary.com/cn/myaccount.php"
            )
        }.exceptionOrNull()
        assertTrue(formErr is LoginRequiredException)
    }

    @Test
    fun `cloudflare challenge takes precedence over login check`() {
        val cfResp = WebViewHttpResponse(
            statusCode = 403,
            finalUrl = "https://www.javlibrary.com/cn/login.php",
            body = """<html><head><title>Just a moment...</title></head><body><div id="challenge-running"></div></body></html>"""
        )
        val err = runCatching {
            parseSubmitPublicPostResponse(
                resp = cfResp,
                topicId = 0,
                challengeUrl = "https://www.javlibrary.com/cn/publicgroup.php?id=11",
                loginUrl = "https://www.javlibrary.com/cn/myaccount.php"
            )
        }.exceptionOrNull()
        assertTrue(err is CloudflareChallengeException)
    }

    @Test
    fun `non-login html and json error -2 do not throw LoginRequiredException`() {
        val htmlResp = WebViewHttpResponse(
            statusCode = 500,
            finalUrl = "https://www.javlibrary.com/ajax/ajax_publicpost_submit.php",
            body = "<html><body>Internal Error</body></html>"
        )
        val htmlErr = runCatching {
            parseSubmitPublicPostResponse(
                resp = htmlResp,
                topicId = 0,
                challengeUrl = "https://www.javlibrary.com/cn/publicgroup.php?id=11",
                loginUrl = "https://www.javlibrary.com/cn/myaccount.php"
            )
        }.exceptionOrNull()
        assertTrue(htmlErr is IOException)
        assertFalse(htmlErr is LoginRequiredException)

        val lockedResp = WebViewHttpResponse(
            statusCode = 200,
            finalUrl = "https://www.javlibrary.com/ajax/ajax_publicpost_submit.php",
            body = """{"ERROR":-2}"""
        )
        val lockedErr = runCatching {
            parseSubmitPublicPostResponse(
                resp = lockedResp,
                topicId = 100,
                challengeUrl = "https://www.javlibrary.com/cn/publictopic.php?id=100",
                loginUrl = "https://www.javlibrary.com/cn/myaccount.php"
            )
        }.exceptionOrNull()
        assertTrue(lockedErr is IOException)
        assertFalse(lockedErr is LoginRequiredException)
        assertTrue(lockedErr!!.message!!.contains("-2"))
    }

    @Test
    fun `valid json returns SubmitPostResult`() {
        val okResp = WebViewHttpResponse(
            statusCode = 200,
            finalUrl = "https://www.javlibrary.com/ajax/ajax_publicpost_submit.php",
            body = """{"ERROR":1,"TID":12345,"PAGE":2,"PID":"678"}"""
        )
        val result = parseSubmitPublicPostResponse(
            resp = okResp,
            topicId = 0,
            challengeUrl = "https://www.javlibrary.com/cn/publicgroup.php?id=11",
            loginUrl = "https://www.javlibrary.com/cn/myaccount.php"
        )
        assertEquals(SubmitPostResult(topicId = 12345, page = 2, postId = "678"), result)
    }
}
