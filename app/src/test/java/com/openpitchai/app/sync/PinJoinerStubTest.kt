package com.openpitchai.app.sync

import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.InetSocketAddress

/**
 * The joiner's endings of a PIN join (docs/SYNC_PROTOCOL.md 6.3) against a stub relay, because the real relay's
 * 5-minute approval window cannot be waited out in a unit test. Runs everywhere, no network needed.
 */
class PinJoinerStubTest {
    private var server: HttpServer? = null
    private val posted = mutableListOf<Pair<String, String>>()

    /** [answer] is the status and body of `GET /v1/pins/:id/answer`; [intro] the status of `POST …/intro`. */
    private fun stub(answerStatus: Int, answerBody: String, introStatus: Int = 200): String {
        val inviter = SyncCrypto.generateKeyPair()
        val srv = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        fun HttpServer.route(path: String, f: (String, String) -> Pair<Int, String>) = createContext(path) { ex ->
            val body = ex.requestBody.readBytes().toString(Charsets.UTF_8)
            posted += ex.requestURI.path to body
            val (code, out) = f(ex.requestMethod, ex.requestURI.path)
            val bytes = out.toByteArray()
            ex.responseHeaders.add("Content-Type", "application/json")
            ex.sendResponseHeaders(code, if (bytes.isEmpty()) -1 else bytes.size.toLong())
            if (bytes.isNotEmpty()) ex.responseBody.use { it.write(bytes) }
            ex.close()
        }
        srv.route("/v1/pins/claim") { _, _ ->
            200 to """{"inviteId":"inviteAAAAAAAAAAAAAA","claim":"claimSecret","kind":"team","eph":"${inviter.pub}","expiresAt":"${SyncTime.iso(System.currentTimeMillis() + 300_000)}"}"""
        }
        srv.route("/v1/pins/inviteAAAAAAAAAAAAAA/intro") { _, _ -> introStatus to if (introStatus == 200) "{}" else """{"error":"x","message":"no"}""" }
        srv.route("/v1/pins/inviteAAAAAAAAAAAAAA/answer") { _, _ -> answerStatus to answerBody }
        srv.start(); server = srv
        return "http://localhost:${srv.address.port}"
    }

    @After fun stopServer() { server?.stop(0) }

    private fun joiner() = SyncEngine(MemStorage(), MemLibrary(), device = "Phone", transports = false).also { runBlocking { it.start(); it.setDisplayName("Coach Eve") } }

    private fun failure(answerStatus: Int, answerBody: String): SyncEngine.PinJoinException {
        val relay = stub(answerStatus, answerBody)
        var sas: String? = null; var deadline = 0L
        val err = runCatching { runBlocking { joiner().joinByPin("123456", relay, { sas = it }, { deadline = it }) } }.exceptionOrNull()
        assertTrue("got $err", err is SyncEngine.PinJoinException)
        assertNotNull("the safety code is shown before the answer", sas); assertEquals(4, sas!!.length)
        assertTrue(deadline > System.currentTimeMillis())
        return err as SyncEngine.PinJoinException
    }

    @Test fun deniedSaysTheCoachDeclined() {
        val e = failure(403, """{"error":"pin_denied","message":"The inviting device denied this join"}""")
        assertEquals(SyncEngine.PinFailure.DENIED, e.reason); assertTrue(e.message!!.startsWith("The coach declined your request"))
    }

    @Test fun expiredMeansNobodyAnswered() {
        val e = failure(410, """{"error":"expired","message":"The request was not approved in time"}""")
        assertEquals(SyncEngine.PinFailure.EXPIRED, e.reason); assertTrue(e.message!!.contains("Ask for a new PIN"))
    }

    @Test fun notFoundMeansCancelled() {
        val e = failure(404, """{"error":"not_found","message":"gone"}""")
        assertEquals(SyncEngine.PinFailure.CANCELLED, e.reason); assertTrue(e.message!!.contains("cancelled"))
    }

    @Test fun theIntroIsSentBeforeWaitingAndIsSealedWithTheIntroLabel() {
        failure(403, """{"error":"pin_denied","message":"x"}""")
        val intro = posted.first { it.first.endsWith("/intro") }.second
        assertTrue(intro.contains("\"claim\":\"claimSecret\"") && intro.contains("\"nonce\"") && intro.contains("\"ct\""))
        assertTrue("the name itself must not travel in clear", !intro.contains("Coach Eve"))
        // The claim comes first, then the intro, then the answer poll.
        assertEquals(listOf("/v1/pins/claim", "/v1/pins/inviteAAAAAAAAAAAAAA/intro", "/v1/pins/inviteAAAAAAAAAAAAAA/answer"), posted.map { it.first }.take(3).map { it })
    }

    @Test fun anIntroTooLateIsReportedAsExpired() {
        val relay = stub(204, "", introStatus = 410)
        val err = runCatching { runBlocking { joiner().joinByPin("123456", relay, { }) } }.exceptionOrNull() as SyncEngine.PinJoinException
        assertEquals(SyncEngine.PinFailure.EXPIRED, err.reason)
    }
}
