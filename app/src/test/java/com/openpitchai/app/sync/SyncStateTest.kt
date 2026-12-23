package com.openpitchai.app.sync

import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.InetSocketAddress

/**
 * Guards for the "Create a team shows 'This team is not on this device'" bug found on the R8 release check
 * (docs/RELEASE.md, "check the release build before publishing").
 */
class SyncStateTest {
    private var server: HttpServer? = null
    @After fun stopServer() { server?.stop(0) }

    private fun kp() = SyncCrypto.generateKeyPair()

    private fun space(kind: String, sid: String, memberId: String) = SpaceState(
        sid = sid, kind = kind, relay = "https://sync.example.org", name = if (kind == "team") "U12 coaches" else "",
        memberId = memberId, token = "tok-$sid", keyPair = kp(), keys = mutableMapOf("1" to "AAAA", "2" to "BBBB"), epoch = 2,
        invite = "inv", admin = if (kind == "team") memberId else null,
        members = mutableListOf(Member(memberId, "admin", "2026-12-17T10:00:00.000Z", "Ada", "pubA", "Phone"), Member("other", "member", "2026-12-17T11:00:00.000Z")),
        since = 7, rev = 3, joinedAt = "2026-12-17T10:00:00.000Z", needsKey = listOf("other"),
        pins = mutableMapOf("pin1" to PinState("d", "pub", "123456", "2026-12-17T10:10:00.000Z")),
        claims = mutableMapOf("c1" to ClaimState("ABCD", "2026-12-17T10:01:00.000Z", "Bob", "PC", "approved")),
        requests = mutableMapOf("r1" to JoinRequest("r1", "WXYZ", "eph", "2026-12-17T10:02:00.000Z", "2026-12-17T10:07:00.000Z", "Cat", "Phone"))
    )

    /** The file the phone keeps (encrypted) must read back exactly: teams, linked devices, members, requests, outbox. */
    @Test fun theStoredStateRoundTrips() {
        val db = SyncDb(displayName = "Ada")
        db.spaces["team1"] = space("team", "team1", "m1")
        db.spaces["pair1"] = space("pair", "pair1", "m2")
        db.items["team1/p_m1"] = StoredItem("team1", "p_m1", "profile", "m1", "2026-12-17T10:00:00.000Z", 1,
            profile = buildJsonObject { put("name", JsonPrimitive("Ada")); put("pub", JsonPrimitive("pubA")) })
        db.items["team1/i1"] = StoredItem("team1", "i1", "item", "m1", "2026-12-17T10:05:00.000Z", 2, "exercise", "{\"v\":1}", "local1", ctHash = "ab12")
        db.outbox["team1/meta"] = OutboxEntry("team1", "meta", "meta", "put", 5, "2026-12-17T10:00:00.000Z",
            plain = buildJsonObject { put("name", JsonPrimitive("U12 coaches")); put("invite", JsonPrimitive("inv")) })
        db.outbox["team1/i1"] = OutboxEntry("team1", "i1", "item", "put", 6, "2026-12-17T10:05:00.000Z", "exercise", "{\"v\":1}", "local1")
        db.shared["local1"] = mutableMapOf("team1" to "i1")
        db.transports["https://sync.example.org"] = TransportMemo("ws", 123L)

        val text = SyncJson.store.encodeToString(SyncDb.serializer(), db)
        val back = SyncJson.store.decodeFromString(SyncDb.serializer(), text)
        assertEquals(db, back)
        assertTrue(back.spaces.getValue("team1").isTeam)
        assertEquals("WXYZ", back.spaces.getValue("pair1").requests.getValue("r1").sas)
        assertEquals(2, back.outbox.size)
        assertEquals(setOf("team1/p_m1", "team1/i1"), back.items.keys)
    }

    /** Answers `POST /v1/spaces` at once and holds every other call for [stallMs], like an overloaded sync server. */
    private fun stalledRelay(stallMs: Long): String {
        val srv = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        srv.executor = java.util.concurrent.Executors.newCachedThreadPool()
        srv.createContext("/") { ex ->
            ex.requestBody.readBytes()
            val create = ex.requestMethod == "POST" && ex.requestURI.path == "/v1/spaces"
            if (!create) Thread.sleep(stallMs)
            val out = (if (create) """{"id":"x","kind":"team","epoch":1}""" else """{"error":"busy","message":"slow"}""").toByteArray()
            ex.responseHeaders.add("Content-Type", "application/json")
            ex.sendResponseHeaders(if (create) 200 else 503, out.size.toLong())
            ex.responseBody.use { it.write(out) }
            ex.close()
        }
        srv.start(); server = srv
        return "http://localhost:${srv.address.port}"
    }

    /**
     * The engine's own thread is busy while a relay call is in flight (up to 35 s). The screens must not queue behind
     * it: a new team has to be on screen straight away, however slow the sync server is.
     */
    @Test fun aNewTeamIsOnScreenWhileTheRelayIsStalled() {
        val relay = stalledRelay(3000)
        val engine = SyncEngine(MemStorage(), MemLibrary(), device = "Phone", transports = false)
        runBlocking { engine.start(); engine.setDisplayName("Ada") }
        val team = runBlocking { engine.createTeam("U12 coaches", relay) }

        val snap = engine.published.value                       // no waiting
        assertTrue(snap.loaded)
        assertEquals(listOf(team.sid), snap.teams.map { it.sid })
        assertEquals("U12 coaches", snap.team(team.sid)!!.name)
        assertTrue(snap.team(team.sid)!!.isAdmin)

        // The premise: reading through the engine thread (the old way) really does wait for the stalled call.
        val t0 = System.currentTimeMillis()
        runBlocking { engine.read { 1 } }
        assertTrue("the engine thread was not busy; this test proves nothing", System.currentTimeMillis() - t0 > 1000)
        engine.stop()
    }

    @Test fun beforeStartTheSnapshotSaysItIsNotLoaded() {
        val engine = SyncEngine(MemStorage(), MemLibrary(), device = "Phone", transports = false)
        assertTrue(!engine.published.value.loaded)
        runBlocking { engine.start() }
        assertTrue(engine.published.value.loaded)
        assertNotNull(engine.published.value)
    }
}
