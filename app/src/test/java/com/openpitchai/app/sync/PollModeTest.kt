package com.openpitchai.app.sync

import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.InetSocketAddress
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger

/** Mirrors web/test/pushmode.test.ts and web/test/poller.test.ts (docs/SYNC_PROTOCOL.md 9.6). */
class PollScheduleTest {
    private val mid = { 0.5 }  // jitter factor 1.0
    private fun ctx(pollMs: Long = 4000, hidden: Boolean = false, idle: Long = 0, fast: Boolean = false, errors: Int = 0) =
        PollSchedule.Context(pollMs, hidden, idle, fast, errors)

    @Test fun activeAndVisibleIsTheRelaysInterval() = assertEquals(4000, PollSchedule.nextDelay(ctx(), mid))
    @Test fun followsWhateverIntervalTheRelayAdvertises() = assertEquals(2500, PollSchedule.nextDelay(ctx(pollMs = 2500), mid))
    @Test fun idleForAMinuteIsAbout15Seconds() {
        assertEquals(15_000, PollSchedule.nextDelay(ctx(idle = 60_000), mid))
        assertEquals("a slow relay interval is never undercut", 30_000, PollSchedule.nextDelay(ctx(pollMs = 30_000, idle = 90_000), mid))
    }
    @Test fun hiddenIsAboutAMinute() = assertEquals(PollSchedule.HIDDEN_POLL_MS, PollSchedule.nextDelay(ctx(hidden = true), mid))
    @Test fun theFastWindowIsAbout1750ms() {
        assertEquals(1750, PollSchedule.nextDelay(ctx(fast = true), mid))
        assertEquals("fast beats idle", 1750, PollSchedule.nextDelay(ctx(fast = true, idle = 120_000), mid))
    }
    @Test fun aHiddenAppIsNotPolledFastEvenIfAScreenWaits() = assertEquals(PollSchedule.HIDDEN_POLL_MS, PollSchedule.nextDelay(ctx(fast = true, hidden = true), mid))
    @Test fun errorsWinOverEverythingWithBackoff() = assertEquals(8000, PollSchedule.nextDelay(ctx(fast = true, errors = 3), mid))

    @Test fun jitterStaysWithinTenPercent() {
        for (r in listOf(0.0, 0.25, 0.5, 0.75, 0.999)) {
            val d = PollSchedule.nextDelay(ctx(), { r })
            assertTrue("delay $d", d in 3600..4400)
        }
        assertEquals(3600, PollSchedule.jitter(4000, 0.1) { 0.0 })
    }

    @Test fun errorBackoffDoublesFrom2sTo60s() {
        assertEquals(listOf(2000L, 4000, 8000, 16000, 32000, 60000, 60000, 60000), (1..8).map { PollSchedule.errorDelay(it, mid) })
        assertEquals("zero failures is still the first step", 2000, PollSchedule.errorDelay(0, mid))
    }
    @Test fun errorBackoffJittersByTwentyPercent() {
        assertEquals(1600, PollSchedule.errorDelay(1) { 0.0 }); assertEquals(2400, PollSchedule.errorDelay(1) { 1.0 })
    }
}

class PollLoopTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    @After fun end() { scope.cancel() }
    private val noJitter = { 0.5 }

    private class Probe { val at = CopyOnWriteArrayList<Long>(); val n get() = at.size }

    private fun loop(p: Probe, pollMs: Long = 600, fast: () -> Boolean = { false }, fail: () -> Boolean = { false }, takes: Long = 0, onResult: (Boolean, Int) -> Unit = { _, _ -> }) =
        PollLoop(scope, { p.at += System.currentTimeMillis(); if (takes > 0) delay(takes); if (fail()) error("down") }, { pollMs }, fast = fast, onResult = onResult, rand = noJitter)

    @Test fun firstPollAtOnceThenEveryInterval() = runBlocking<Unit> {
        val p = Probe(); val l = loop(p, pollMs = 700)
        val t0 = System.currentTimeMillis(); l.start(); delay(2000); l.stop()
        assertTrue("first poll at once", p.at.first() - t0 < 300)
        assertTrue("polls: ${p.n}", p.n in 3..4)
        p.at.zipWithNext { a, b -> assertTrue("gap ${b - a}", b - a in 600..900) }
    }

    /** The critical rule: a request that returns at once, however often someone nudges, is never a tight loop. */
    @Test fun neverATightLoop() = runBlocking<Unit> {
        val p = Probe(); val l = loop(p, pollMs = 1000)
        l.start()
        val end = System.currentTimeMillis() + 1700
        while (System.currentTimeMillis() < end) { l.nudge(); l.activity(); delay(5) }
        l.stop()
        assertTrue("polls in 1.7 s with a nudge every 5 ms: ${p.n}", p.n <= 5)
        p.at.zipWithNext { a, b -> assertTrue("two polls ${b - a} ms apart", b - a >= 380) }
    }

    @Test fun onErrorsItBacksOffAndNeverRetriesInATightLoop() = runBlocking<Unit> {
        val p = Probe(); val results = CopyOnWriteArrayList<Pair<Boolean, Int>>()
        val l = loop(p, pollMs = 300, fail = { true }, onResult = { ok, n -> results += ok to n })
        l.start(); delay(6500); l.stop()
        // 0 s, then 2 s, then 4 s (no jitter): three polls in 6.5 s.
        assertEquals("polls: ${p.at.map { it - p.at[0] }}", 3, p.n)
        assertEquals(listOf(false to 1, false to 2, false to 3), results.toList())
        assertEquals(3, l.failures)
    }

    @Test fun oneSuccessResetsTheSchedule() = runBlocking<Unit> {
        val p = Probe(); var down = true
        val l = loop(p, pollMs = 500, fail = { down })
        l.start(); delay(300); down = false; delay(2900); l.stop()   // fails at 0, retries at ~2 s, then every 0.5 s
        assertEquals(0, l.failures)
        assertTrue("polls: ${p.n}", p.n >= 3)
        assertTrue("normal pace again", p.at.takeLast(2).let { it[1] - it[0] in 400..700 })
    }

    @Test fun aNudgePollsNowButNeverCloserThan400msToTheLastOne() = runBlocking<Unit> {
        val p = Probe(); val l = loop(p, pollMs = 30_000)
        l.start(); delay(100)
        l.nudge(); delay(1000); l.stop()
        assertEquals("first poll + the nudged one: ${p.n}", 2, p.n)
        assertTrue("nudged poll came ${p.at[1] - p.at[0]} ms later", p.at[1] - p.at[0] in 380..900)
    }

    @Test fun aNudgeAfterAnErrorWaitsAtLeast1500ms() = runBlocking<Unit> {
        val p = Probe(); val l = loop(p, pollMs = 30_000, fail = { true })
        l.start(); delay(100); l.nudge(); delay(2200); l.stop()
        assertTrue("polls ${p.n}", p.n >= 2)
        assertTrue("gap ${p.at[1] - p.at[0]}", p.at[1] - p.at[0] >= 1450)
    }

    @Test fun aNudgeWhileAPollIsInFlightQueuesExactlyOneMore() = runBlocking<Unit> {
        val p = Probe(); val l = loop(p, pollMs = 30_000, takes = 600)
        l.start(); delay(100)
        repeat(10) { l.nudge() }
        delay(2600); l.stop()
        assertEquals("polls ${p.n}", 2, p.n)
    }

    @Test fun theFastWindowPollsAbout1750msApart() = runBlocking<Unit> {
        val p = Probe(); var fast = true
        val l = loop(p, pollMs = 30_000, fast = { fast })
        l.start(); delay(5400)
        fast = false; val n = p.n; delay(2500); l.stop()
        assertTrue("fast polls in 5.4 s: $n", n in 3..4)
        assertTrue("normal again after the window: ${p.n - n} more", p.n - n <= 1)
    }

    @Test fun stopEndsTheLoop() = runBlocking<Unit> {
        val p = Probe(); val l = loop(p, pollMs = 500)
        l.start(); delay(200); l.stop(); val n = p.n; delay(1500)
        assertEquals(n, p.n); assertFalse(l.isRunning)
    }
}

class PushModeTest {
    private var server: HttpServer? = null
    @After fun stop() { server?.stop(0) }
    private fun parse(s: String) = PushConfig.parse(Json.parseToJsonElement(s))

    @Test fun missingOddOrUnknownMeansLive() {
        assertEquals(PushConfig.LIVE, PushConfig.parse(null))
        for (s in listOf("{}", """{"push":"live"}""", """{"push":"carrier-pigeon"}""", "[]", "42", """{"push":4}""")) assertEquals(s, "live", parse(s).push)
    }

    @Test fun pollIsTakenWithTheIntervalClampedTo1To60sAndDefaultedTo4s() {
        assertEquals(PushConfig("poll", 4000), parse("""{"push":"poll"}"""))
        assertEquals(PushConfig("poll", 2500), parse("""{"push":"poll","pollMs":2500}"""))
        assertEquals(PushConfig("poll", 1000), parse("""{"push":"poll","pollMs":10}"""))
        assertEquals(PushConfig("poll", 60_000), parse("""{"push":"poll","pollMs":999999}"""))
        assertEquals(PushConfig("poll", 4000), parse("""{"push":"poll","pollMs":"soon"}"""))
        assertEquals(PushConfig("poll", 4000), parse("""{"push":"poll","pollMs":-5}"""))
    }

    @Test fun ignoresFieldsItDoesNotKnow() =
        assertEquals(PushConfig("poll", 3000), parse("""{"push":"poll","pollMs":3000,"version":"9","transports":["poll"],"extra":{"a":1}}"""))

    /** [status] and [body] are what `GET /v1/config` answers; [hits] counts the requests. */
    private fun relay(status: () -> Int, body: () -> String): Pair<String, AtomicInteger> {
        val hits = AtomicInteger()
        val srv = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        srv.createContext("/v1/config") { ex ->
            hits.incrementAndGet()
            val out = body().toByteArray()
            ex.responseHeaders.add("Content-Type", "application/json")
            ex.sendResponseHeaders(status(), if (out.isEmpty()) -1 else out.size.toLong())
            if (out.isNotEmpty()) ex.responseBody.use { it.write(out) }
            ex.close()
        }
        srv.start(); server = srv
        return "http://localhost:${srv.address.port}" to hits
    }

    private fun modes(store: PushConfigStore = MemoryPushConfigStore(), now: () -> Long = System::currentTimeMillis) =
        PushModes(RelayApi(), store, now, background = { it() })

    @Test fun anOldRelayWithoutConfigIsLive() {
        val (url, _) = relay({ 404 }, { """{"error":"not_found"}""" })
        assertEquals("live", modes().resolve(url).push)
    }

    @Test fun anUnreachableRelayWithNothingCachedIsLive() = assertEquals("live", modes().resolve("http://localhost:1").push)

    @Test fun aPollRelayIsPollAndTheAnswerIsKeptForTheNextStart() {
        val (url, hits) = relay({ 200 }, { """{"push":"poll","pollMs":5000,"version":"1.1.0","transports":["poll"]}""" })
        val store = MemoryPushConfigStore(); val m = modes(store)
        assertEquals(PushConfig("poll", 5000), m.resolve(url))
        assertEquals(1, hits.get())
        assertEquals("kept: no second request", PushConfig("poll", 5000), m.resolve(url)); assertEquals(1, hits.get())
        assertEquals("a restart reads it from the store", PushConfig("poll", 5000), modes(store).resolve(url)); assertEquals(1, hits.get())
    }

    @Test fun anOldAnswerIsRefreshedInTheBackground() {
        val (url, hits) = relay({ 200 }, { """{"push":"poll"}""" })
        var t = 1_000_000L
        val store = MemoryPushConfigStore(); val m = modes(store) { t }
        m.resolve(url); assertEquals(1, hits.get())
        t += PushModes.FRESH_MS + 1
        assertEquals("used at once", "poll", m.resolve(url).push); assertEquals("and refreshed", 2, hits.get())
    }

    @Test fun aStrugglingHostKeepsTheLastKnownModeInsteadOfFlippingToLive() {
        var status = 200
        val (url, _) = relay({ status }, { if (status == 200) """{"push":"poll","pollMs":3000}""" else "" })
        val m = modes(); assertEquals("poll", m.resolve(url).push)
        status = 503; assertEquals("poll", m.refresh(url).push)
        status = 429; assertEquals("poll", m.refresh(url).push)
        server!!.stop(0)
        assertEquals("a network error too", "poll", m.refresh(url).push)
    }

    @Test fun aRefreshSeesARelayThatSwitchedMode() {
        var body = """{"push":"poll"}"""
        val (url, _) = relay({ 200 }, { body })
        val m = modes(); assertEquals("poll", m.resolve(url).push)
        body = """{"push":"live","pollMs":4000,"transports":["ws","sse","poll"]}"""
        assertEquals("live", m.refresh(url).push); assertEquals("live", m.resolve(url).push)
    }

    @Test fun anUnreadableBodyIsLiveAndAnUnreachableRelayNeverThrows() {
        val (url, _) = relay({ 200 }, { "<html>not json</html>" })
        assertEquals("live", modes().resolve(url).push)
        assertNull(modes().fetch("http://localhost:1"))
    }
}

/** The joiner of a PIN on a poll relay asks with wait=0 about every 1.75 s (9.6.4), and a live relay is unchanged. */
class PinJoinerPollModeTest {
    private var server: HttpServer? = null
    @After fun stop() { server?.stop(0) }

    private class Hit(val at: Long, val query: String)

    /** Answers 204 to the first [empties] polls, then approves with garbage (we only look at timing and the wait value). */
    private fun stub(config: String?, empties: Int, hits: CopyOnWriteArrayList<Hit>): String {
        val inviter = SyncCrypto.generateKeyPair()
        val srv = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        fun route(path: String, f: (java.net.URI) -> Pair<Int, String>) = srv.createContext(path) { ex ->
            ex.requestBody.readBytes()
            val (code, out) = f(ex.requestURI)
            val bytes = out.toByteArray()
            ex.responseHeaders.add("Content-Type", "application/json")
            ex.sendResponseHeaders(code, if (bytes.isEmpty()) -1 else bytes.size.toLong())
            if (bytes.isNotEmpty()) ex.responseBody.use { it.write(bytes) }
            ex.close()
        }
        route("/v1/config") { if (config == null) 404 to """{"error":"not_found"}""" else 200 to config }
        route("/v1/pins/claim") { 200 to """{"inviteId":"inviteAAAAAAAAAAAAAA","claim":"c","kind":"team","eph":"${inviter.pub}","expiresAt":"${SyncTime.iso(System.currentTimeMillis() + 300_000)}"}""" }
        route("/v1/pins/inviteAAAAAAAAAAAAAA/intro") { 200 to "{}" }
        route("/v1/pins/inviteAAAAAAAAAAAAAA/answer") { u ->
            hits += Hit(System.currentTimeMillis(), u.query)
            if (hits.size <= empties) 204 to "" else 403 to """{"error":"pin_denied","message":"no"}"""
        }
        srv.start(); server = srv
        return "http://localhost:${srv.address.port}"
    }

    private fun joiner() = SyncEngine(MemStorage(), MemLibrary(), device = "Phone", transports = false).also { runBlocking { it.start(); it.setDisplayName("Coach Eve") } }

    @Test fun aPollRelayIsAskedWithWait0AboutEvery1750msNeverInATightLoop() {
        val hits = CopyOnWriteArrayList<Hit>()
        val relay = stub("""{"push":"poll","pollMs":4000}""", empties = 3, hits = hits)
        val err = runCatching { runBlocking { joiner().joinByPin("123456", relay, { }) } }.exceptionOrNull()
        assertTrue("got $err", err is SyncEngine.PinJoinException && err.reason == SyncEngine.PinFailure.DENIED)
        assertEquals(4, hits.size)
        assertTrue("every request says wait=0: ${hits.map { it.query }}", hits.all { it.query.contains("wait=0") })
        hits.zipWithNext { a, b -> assertTrue("asked again after ${b.at - a.at} ms", b.at - a.at in 1500..2100) }
    }

    @Test fun aLiveRelayStillHoldsTheRequestFor20Seconds() {
        val hits = CopyOnWriteArrayList<Hit>()
        val relay = stub(null, empties = 0, hits = hits)
        runCatching { runBlocking { joiner().joinByPin("123456", relay, { }) } }
        assertTrue(hits.first().query.contains("wait=20"))
    }

    @Test fun aLiveRelayThatAnswersAtOnceIsNotAskedInATightLoop() {
        val hits = CopyOnWriteArrayList<Hit>()
        val relay = stub(null, empties = 2, hits = hits)   // answers 204 immediately although wait=20
        runCatching { runBlocking { joiner().joinByPin("123456", relay, { }) } }
        assertEquals(3, hits.size)
        hits.zipWithNext { a, b -> assertTrue("asked again after ${b.at - a.at} ms", b.at - a.at >= 1400) }
    }
}
