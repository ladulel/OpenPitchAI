package com.openpitchai.app

import java.io.File
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** "Check for updates": version.json parsing, the comparison, and that the request carries no identifiers. */
class UpdateCheckerTest {
    private val example = listOf(File("../docs/version.json.example"), File("docs/version.json.example")).first { it.isFile }.readText()
    private val fallback = "https://example.org/download/"

    @Test
    fun theDocumentedExampleParses() {
        val v = UpdateChecker.parse(example)
        assertEquals(2, v.versionCode)
        assertEquals("1.1.0", v.versionName)
        assertTrue(v.changelog.isNotEmpty())
        assertTrue(UpdateChecker.isSafePage(v.downloadPage))
    }

    @Test
    fun newerVersionIsOfferedWithItsDownloadPage() {
        val v = UpdateChecker.parse(example)
        val r = UpdateChecker.evaluate(v, currentCode = 1, sdk = 34, fallbackPage = fallback)
        assertTrue(r is UpdateResult.Available)
        assertEquals(v.downloadPage, (r as UpdateResult.Available).page)
    }

    @Test
    fun sameOrOlderVersionIsUpToDate() {
        val v = UpdateChecker.parse(example)
        assertTrue(UpdateChecker.evaluate(v, 2, 34, fallback) is UpdateResult.UpToDate)
        assertTrue(UpdateChecker.evaluate(v, 5, 34, fallback) is UpdateResult.UpToDate)
    }

    @Test
    fun tooNewForThisAndroidIsSaidPlainly() {
        val v = UpdateChecker.parse(example).copy(minSdk = 40)
        assertTrue(UpdateChecker.evaluate(v, 1, 34, fallback) is UpdateResult.NeedsNewerAndroid)
    }

    @Test
    fun onlyHttpsDownloadPagesAreOpened() {
        val v = UpdateChecker.parse(example).copy(downloadPage = "http://evil.example/apk")
        val r = UpdateChecker.evaluate(v, 1, 34, fallback) as UpdateResult.Available
        assertEquals(fallback, r.page)
        assertFalse(UpdateChecker.isSafePage("javascript:alert(1)"))
        assertFalse(UpdateChecker.isSafePage(null))
    }

    @Test
    fun unknownFieldsAreIgnoredAndGarbageFailsSoftly() = runBlocking {
        val server = MockWebServer()
        server.enqueue(MockResponse().setBody("""{"versionCode":3,"versionName":"2.0","futureField":true}"""))
        server.enqueue(MockResponse().setBody("not json"))
        server.enqueue(MockResponse().setResponseCode(404))
        server.start()
        val url = server.url("/openpitchai/version.json").toString()
        val http = OkHttpClient()
        assertTrue(UpdateChecker.check(url, 1, 34, fallback, http) is UpdateResult.Available)
        assertTrue(UpdateChecker.check(url, 1, 34, fallback, http) is UpdateResult.Failed)
        assertTrue(UpdateChecker.check(url, 1, 34, fallback, http) is UpdateResult.Failed)
        server.shutdown()
    }

    @Test
    fun theRequestIsAPlainGetWithNoIdentifiers() = runBlocking {
        val server = MockWebServer()
        server.enqueue(MockResponse().setBody(example))
        server.start()
        val url = server.url("/openpitchai/version.json").toString()
        UpdateChecker.check(url, 1, 34, fallback, OkHttpClient())
        val req = server.takeRequest()
        assertEquals("GET", req.method)
        assertEquals("/openpitchai/version.json", req.path)          // no query string
        assertEquals(0L, req.bodySize)
        val names = req.headers.names().map { it.lowercase() }.toSet()
        assertTrue("unexpected headers $names", names.all { it in setOf("host", "connection", "accept-encoding", "user-agent", "cache-control") })
        assertTrue(req.getHeader("User-Agent")!!.startsWith("okhttp/"))  // generic, nothing about the app or phone
        assertNull(req.getHeader("Cookie"))
        server.shutdown()
    }

    @Test
    fun plainHttpIsRefusedExceptOnLoopback() = runBlocking {
        val r = UpdateChecker.check("http://example.org/version.json", 1, 34, fallback, OkHttpClient())
        assertTrue(r is UpdateResult.Failed)
    }
}
