package com.openpitchai.app.sync

import com.openpitchai.app.Exercise
import com.openpitchai.app.Session
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.util.concurrent.ConcurrentHashMap

/** In-memory library and storage, so two or three "devices" can run in one JVM. */
class MemLibrary : SyncLibrary {
    val map = ConcurrentHashMap<String, LocalRecord>()
    override fun all() = map.values.toList()
    override fun get(id: String) = map[id]
    override fun saveFromSync(rec: LocalRecord) { map[rec.id] = rec }
    override fun deleteFromSync(kind: String, id: String) { map.remove(id) }
}
class MemStorage : SyncStorage { @Volatile var text: String? = null; override fun load() = text; override fun save(text: String) { this.text = text } }

/**
 * End-to-end against a real relay (relay/ on this PC): set OPENPITCHAI_RELAY=http://localhost:8787 to run.
 * Without it these tests are skipped, so the normal unit test run needs no network.
 */
class SyncEngineRelayTest {
    private val relay = System.getenv("OPENPITCHAI_RELAY") ?: System.getProperty("openpitchai.relay")

    private fun device(name: String, transport: TransportName? = null): Triple<SyncEngine, MemLibrary, MemStorage> {
        val lib = MemLibrary(); val st = MemStorage()
        val e = SyncEngine(st, lib, device = "Phone", webOrigin = "http://localhost:5173")
        e.forcedTransport = transport
        runBlocking { e.start(); e.setDisplayName(name) }
        return Triple(e, lib, st)
    }

    private fun ex(title: String) = Exercise(id = com.openpitchai.app.newId("ex"), title = title, graphic = com.openpitchai.app.Graphic(pitch = com.openpitchai.app.PitchPreset.HALF_PITCH))
    private fun rec(e: Exercise) = LocalRecord("exercise", e.id, SyncTime.iso(System.currentTimeMillis()), exercise = e)

    private suspend fun until(what: String, ms: Long = 15_000, f: suspend () -> Boolean) {
        try { withTimeout(ms) { while (!f()) delay(100) } } catch (e: Exception) { throw AssertionError("timed out waiting for: $what") }
    }

    @Test fun teamShareAuthorOnlyAndRemoval() = runBlocking {
        assumeTrue("set OPENPITCHAI_RELAY to run", relay != null)
        val (admin, adminLib, _) = device("Coach Ada", TransportName.WS)
        val (bob, bobLib, _) = device("Coach Bob", TransportName.SSE)
        val (cat, _, _) = device("Coach Cat", TransportName.POLL)
        val team = admin.createTeam("U12 test team", relay!!)
        val link = admin.linkFor(team)
        assertTrue(link.startsWith("http://localhost:5173/join#v=1&t=team&"))
        val bobTeam = bob.joinByLink(link)
        assertEquals(team.sid, bobTeam.sid)
        until("bob sees the team name") { bob.sync(team.sid); bob.space(team.sid)!!.name == "U12 test team" }

        // Admin shares an exercise; Bob gets it, read-only, with the author's name.
        val e1 = ex("Rondo 4v2"); adminLib.map[e1.id] = rec(e1)
        admin.share(team.sid, rec(e1))
        until("bob receives the rondo") { bob.teamItems(team.sid).any { it.title == "Rondo 4v2" } }
        val seen = bob.teamItems(team.sid).first { it.title == "Rondo 4v2" }
        assertFalse(seen.mine); assertEquals("Coach Ada", seen.authorName)
        assertEquals(team.memberId, seen.exercise!!.authorId)

        // Copy to my work: new id, parent link, no sync fields.
        val copy = bob.copyToMyWork(seen)
        assertTrue(copy.id != e1.id); assertEquals(seen.exercise.id, copy.exercise!!.parentExerciseId); assertNull(copy.exercise.authorId)

        // Bob shares a session; admin sees it.
        val s1 = Session(id = "s_bob1", title = "Bob's Tuesday", exercises = listOf(ex("Warm-up")))
        bobLib.map[s1.id] = LocalRecord("session", s1.id, SyncTime.iso(System.currentTimeMillis()), session = s1)
        bob.share(team.sid, bobLib.map[s1.id]!!)
        until("admin receives Bob's session") { admin.teamItems(team.sid).any { it.title == "Bob's Tuesday" && it.authorName == "Coach Bob" } }

        // Author-only: Bob cannot overwrite the admin's item (relay 403; his copy is unchanged).
        val adminItemId = seen.id
        val err = runCatching {
            val s = bob.space(team.sid)!!
            val now = bob.api.nowIso(relay)
            val sealed = SyncCrypto.sealItem(SyncCrypto.unb64u(s.keys[s.epoch.toString()]!!), s.sid, adminItemId, "item", s.memberId, s.epoch, now, """{"v":1,"type":"item","data":{}}""")
            bob.api.call(relay, "PUT", "/v1/spaces/${s.sid}/items/$adminItemId", kotlinx.serialization.json.buildJsonObject {
                put("type", kotlinx.serialization.json.JsonPrimitive("item")); put("epoch", kotlinx.serialization.json.JsonPrimitive(s.epoch))
                put("nonce", kotlinx.serialization.json.JsonPrimitive(sealed.nonce)); put("ct", kotlinx.serialization.json.JsonPrimitive(sealed.ct)); put("updatedAt", kotlinx.serialization.json.JsonPrimitive(now))
            }, RelayAuth(s.memberId, s.token))
        }.exceptionOrNull() as? RelayException
        assertNotNull(err); assertEquals(403, err!!.status); assertEquals("not_author", err.code)

        // Admin edits the rondo: Bob gets the edit.
        val e1b = e1.copy(title = "Rondo 4v2 (tight)"); adminLib.map[e1.id] = rec(e1b)
        admin.onLocalSave(rec(e1b))
        until("bob receives the edit") { bob.teamItems(team.sid).any { it.title == "Rondo 4v2 (tight)" } }

        // Cat joins by PIN; both sides show the same safety code.
        val pin = admin.createPin(team.sid)
        var catSas = ""
        val catJoin = async(Dispatchers.IO) { cat.joinByPin(pin.pin, relay, { catSas = it }) }
        until("admin sees cat's request, with her name") { admin.refreshInfo(team.sid); admin.space(team.sid)!!.requests[pin.inviteId]?.name == "Coach Cat" }
        assertTrue(!catJoin.isCompleted)  // nothing about the team is sent before Approve
        admin.approveRequest(team.sid, pin.inviteId)
        val catTeam = catJoin.await()
        assertEquals(team.sid, catTeam.sid)
        val adminSas = admin.space(team.sid)!!.claims[pin.inviteId]?.sas
        assertEquals(adminSas, catSas); assertEquals(4, catSas.length)
        until("cat receives both items") { cat.teamItems(team.sid).size >= 2 }
        // Each device really is on the transport it was forced to (WebSocket, SSE, long-poll).
        until("admin live on WebSocket") { admin.status.value.state == "live" && admin.status.value.transport == TransportName.WS }
        until("bob live on SSE") { bob.status.value.state == "live" && bob.status.value.transport == TransportName.SSE }
        until("cat live on long-poll") { cat.status.value.state == "live" && cat.status.value.transport == TransportName.POLL }

        // Admin deletes Bob's session (admin delete).
        val bobsItem = admin.teamItems(team.sid).first { it.title == "Bob's Tuesday" }
        admin.deleteTeamItem(team.sid, bobsItem.id)
        until("bob sees his session removed") { bob.teamItems(team.sid).none { it.title == "Bob's Tuesday" } }

        // Admin removes Bob: he is locked out (removed), the key rotates, Cat gets the new key and still syncs.
        val oldEpoch = admin.space(team.sid)!!.epoch
        admin.removeMember(team.sid, bob.space(team.sid)!!.memberId)
        assertEquals(oldEpoch + 1, admin.space(team.sid)!!.epoch)
        until("bob is told he was removed") { bob.space(team.sid)!!.removed }
        val e2 = ex("After removal"); adminLib.map[e2.id] = rec(e2); admin.share(team.sid, rec(e2))
        until("cat reads the post-rotation item") { cat.teamItems(team.sid).any { it.title == "After removal" } }
        assertTrue(bob.teamItems(team.sid).none { it.title == "After removal" })
        val bobErr = runCatching { bob.api.call(relay, "GET", "/v1/spaces/${team.sid}", null, RelayAuth(bob.space(team.sid)!!.memberId, bob.space(team.sid)!!.token)) }.exceptionOrNull() as RelayException
        assertEquals(401, bobErr.status); assertEquals("removed", bobErr.code)

        admin.deleteTeam(team.sid)
        for (d in listOf(admin, bob, cat)) d.stop()
    }

    @Test fun pairedDevicesMirrorTheLibraryAndCarryTeams() = runBlocking {
        assumeTrue("set OPENPITCHAI_RELAY to run", relay != null)
        val (pc, pcLib, _) = device("Coach Ada")
        val (phone, phoneLib, phoneStore) = device("Coach Ada")
        val onPc = ex("PC drill"); pcLib.map[onPc.id] = rec(onPc)
        val onPhone = ex("Phone drill"); phoneLib.map[onPhone.id] = rec(onPhone)
        val team = pc.createTeam("Ada's club", relay!!)
        val pair = pc.createPair(relay)
        phone.joinByLink(pc.linkFor(pair))
        until("phone gets the PC library") { phoneLib.map.values.any { it.title == "PC drill" } }
        until("PC gets the phone library") { pcLib.map.values.any { it.title == "Phone drill" } }
        until("phone gets the team from the vault") { phone.space(team.sid)?.let { phone.hasCurrentKey(it) } == true }
        assertEquals(pc.space(team.sid)!!.memberId, phone.space(team.sid)!!.memberId)

        // Edits and deletes mirror both ways.
        val edited = onPhone.copy(title = "Phone drill v2"); phoneLib.map[edited.id] = rec(edited); phone.onLocalSave(rec(edited))
        until("PC sees the edit") { pcLib.map[onPhone.id]?.title == "Phone drill v2" }
        pcLib.map.remove(onPc.id); pc.onLocalDelete("exercise", onPc.id)
        until("phone sees the delete") { phoneLib.map[onPc.id] == null }

        // State survives a restart (persisted JSON).
        phone.stop()
        val again = SyncEngine(phoneStore, phoneLib, device = "Phone")
        again.start()
        assertEquals(2, again.spaces().size)
        again.stop()
        pc.deleteTeam(team.sid); pc.leave(pair.sid); pc.stop()
    }

    private suspend fun requestFor(inviter: SyncEngine, sid: String, inviteId: String, named: Boolean = true): JoinRequest {
        var r: JoinRequest? = null
        until("a request for the PIN shows up on the inviter") {
            inviter.refreshInfo(sid); r = inviter.space(sid)!!.requests[inviteId]; r != null && (!named || r!!.name != null)
        }
        return r!!
    }

    @Test fun pinJoinWaitsForApprovalAndShowsTheJoinersName() = runBlocking {
        assumeTrue("set OPENPITCHAI_RELAY to run", relay != null)
        val (ada, _, _) = device("Coach Ada"); val (eve, _, _) = device("Coach Eve")
        val team = ada.createTeam("Approve me", relay!!)
        val pin = ada.createPin(team.sid)
        var eveSas = ""; var deadline = 0L
        val join = async(Dispatchers.IO) { eve.joinByPin(pin.pin, relay, { eveSas = it }, { deadline = it }) }
        val req = requestFor(ada, team.sid, pin.inviteId)
        assertEquals("Coach Eve", req.name); assertEquals("Phone", req.device); assertEquals(eveSas, req.sas)
        // The approval window is claim + 5 minutes.
        assertTrue(deadline - System.currentTimeMillis() in 240_000..305_000)
        assertTrue(SyncTime.ms(req.expiresAt)!! - System.currentTimeMillis() in 240_000..305_000)
        delay(1500)
        assertFalse("nothing is sent before Approve", join.isCompleted)
        assertEquals(1, ada.snapshot().openRequests(System.currentTimeMillis()).size)
        ada.approveRequest(team.sid, pin.inviteId)
        assertEquals(team.sid, join.await().sid)
        assertEquals("approved", ada.space(team.sid)!!.claims[pin.inviteId]!!.outcome)
        assertTrue(ada.space(team.sid)!!.requests.isEmpty() && ada.space(team.sid)!!.pins.isEmpty())
        until("eve is listed as a coach") { ada.sync(team.sid); ada.space(team.sid)!!.members.size == 2 }
        eve.leave(team.sid); ada.deleteTeam(team.sid); ada.stop(); eve.stop()
    }

    @Test fun pinJoinDeniedSendsNothingAndTheJoinerIsTold() = runBlocking {
        assumeTrue("set OPENPITCHAI_RELAY to run", relay != null)
        val (ada, _, _) = device("Coach Ada"); val (eve, _, _) = device("Coach Eve")
        val team = ada.createTeam("Deny me", relay!!)
        val pin = ada.createPin(team.sid)
        val join = async(Dispatchers.IO) { runCatching { eve.joinByPin(pin.pin, relay, { }) } }
        val req = requestFor(ada, team.sid, pin.inviteId)
        ada.denyRequest(team.sid, req.inviteId)
        val err = join.await().exceptionOrNull() as? SyncEngine.PinJoinException
        assertNotNull(err); assertEquals(SyncEngine.PinFailure.DENIED, err!!.reason)
        assertTrue(err.message!!.contains("declined"))
        assertEquals("denied", ada.space(team.sid)!!.claims[pin.inviteId]!!.outcome)
        assertEquals(1, ada.space(team.sid)!!.members.size)
        assertTrue(eve.spaces().isEmpty())
        // The PIN is spent: the joiner has to ask for a new one.
        val again = runCatching { eve.joinByPin(pin.pin, relay, { }) }.exceptionOrNull() as RelayException
        assertEquals(404, again.status)
        ada.deleteTeam(team.sid); ada.stop(); eve.stop()
    }

    @Test fun aClaimWithoutAReadableIntroCannotBeApproved() = runBlocking {
        assumeTrue("set OPENPITCHAI_RELAY to run", relay != null)
        val (ada, _, _) = device("Coach Ada")
        val team = ada.createTeam("Intro check", relay!!)
        val pin = ada.createPin(team.sid)
        // Someone claims the PIN but sends no intro (or a forged one).
        val b = SyncCrypto.generateKeyPair()
        val claim = ada.api.callObj(relay, "POST", "/v1/pins/claim", kotlinx.serialization.json.buildJsonObject {
            put("pin", kotlinx.serialization.json.JsonPrimitive(pin.pin)); put("eph", kotlinx.serialization.json.JsonPrimitive(b.pub))
        })
        val req = requestFor(ada, team.sid, pin.inviteId, named = false)
        assertNull(req.name)
        val blocked = runCatching { ada.approveRequest(team.sid, pin.inviteId) }.exceptionOrNull()
        assertTrue(blocked is IllegalStateException)
        // A forged intro (sealed under the wrong key) does not decrypt either.
        val wrong = SyncCrypto.seal(SyncCrypto.randomBytes(32), SyncCrypto.utf8("""{"v":1,"name":"Mallory","device":"x"}"""), SyncCrypto.pinIntroInfo(pin.inviteId))
        ada.api.call(relay, "POST", "/v1/pins/${pin.inviteId}/intro", kotlinx.serialization.json.buildJsonObject {
            put("claim", kotlinx.serialization.json.JsonPrimitive(claim["claim"]!!.toString().trim('"'))); put("nonce", kotlinx.serialization.json.JsonPrimitive(wrong.nonce)); put("ct", kotlinx.serialization.json.JsonPrimitive(wrong.ct))
        })
        delay(500)
        val forged = requestFor(ada, team.sid, pin.inviteId, named = false)
        assertNull(forged.name)
        assertTrue(runCatching { ada.approveRequest(team.sid, pin.inviteId) }.exceptionOrNull() is IllegalStateException)
        // Deny still works, and it is the only thing left to do.
        ada.denyRequest(team.sid, pin.inviteId)
        assertEquals("denied", ada.space(team.sid)!!.claims[pin.inviteId]!!.outcome)
        ada.deleteTeam(team.sid); ada.stop()
    }

    @Test fun makeAdminMovesTheRoleAndTheNewAdminRewritesMeta() = runBlocking {
        assumeTrue("set OPENPITCHAI_RELAY to run", relay != null)
        val (ada, _, _) = device("Coach Ada", TransportName.WS); val (bob, _, _) = device("Coach Bob", TransportName.WS)
        val team = ada.createTeam("Hand over", relay!!)
        bob.joinByLink(ada.linkFor(team))
        until("bob has the meta from ada") { bob.sync(team.sid); bob.metaAuthor(team.sid) == team.memberId }
        val bobId = bob.space(team.sid)!!.memberId

        // An admin cannot just leave: the relay refuses, nothing is deleted, and the team stays on the device.
        val refused = runCatching { ada.leave(team.sid) }.exceptionOrNull() as RelayException
        assertEquals(403, refused.status); assertEquals("admin_cannot_leave", refused.code)
        assertNotNull(ada.space(team.sid)); assertTrue(ada.isAdmin(ada.space(team.sid)!!))
        assertEquals("You are the team admin. Hand the team to another coach first, or delete it.", friendly(refused))

        ada.makeAdmin(team.sid, bobId)
        assertFalse(ada.isAdmin(ada.space(team.sid)!!))
        assertEquals(listOf("admin", "member"), ada.space(team.sid)!!.members.sortedBy { it.id != bobId }.map { it.role })
        until("bob learns he is the admin and rewrites meta") { bob.sync(team.sid); bob.isAdmin(bob.space(team.sid)!!) && bob.metaAuthor(team.sid) == bobId }
        until("ada accepts meta from the new admin") { ada.sync(team.sid); ada.metaAuthor(team.sid) == bobId }
        // The old admin can no longer do admin things; the new one can.
        assertTrue(runCatching { ada.api.call(relay, "POST", "/v1/spaces/${team.sid}/admin", kotlinx.serialization.json.buildJsonObject { put("memberId", kotlinx.serialization.json.JsonPrimitive(team.memberId)) }, RelayAuth(team.memberId, team.token)) }.exceptionOrNull().let { it is RelayException && it.code == "not_admin" })
        assertTrue(runCatching { ada.makeAdmin(team.sid, bobId) }.exceptionOrNull() is IllegalStateException)

        // Now the old admin leaves as an ordinary coach: the team survives.
        ada.leave(team.sid)
        assertNull(ada.space(team.sid))
        until("bob still has the team with one coach") { bob.sync(team.sid); bob.space(team.sid)!!.members.size == 1 && bob.space(team.sid)!!.active }
        // The new admin renames nothing here, but deleting is an explicit, separate step.
        bob.deleteTeam(team.sid)
        assertNull(bob.space(team.sid))
        ada.stop(); bob.stop()
    }

    @Test fun resetInviteRotatesTheKeyAndKillsTheOldLinkAndPins() = runBlocking {
        assumeTrue("set OPENPITCHAI_RELAY to run", relay != null)
        val (ada, adaLib, _) = device("Coach Ada", TransportName.WS); val (bob, _, _) = device("Coach Bob", TransportName.WS)
        val (eve, _, _) = device("Coach Eve")
        val team = ada.createTeam("Reset me", relay!!)
        val oldLink = ada.linkFor(team); val oldParams = SyncLinks.parse(oldLink)
        bob.joinByLink(oldLink)
        val pin = ada.createPin(team.sid)
        val epoch0 = ada.space(team.sid)!!.epoch

        ada.resetInvite(team.sid)
        val s = ada.space(team.sid)!!
        assertEquals(epoch0 + 1, s.epoch)
        assertTrue(s.pins.isEmpty() && s.requests.isEmpty())  // the relay cancelled them
        assertTrue(s.invite != oldParams.i)
        // The old link is refused...
        val oldJoin = runCatching { eve.joinByLink(oldLink) }.exceptionOrNull() as RelayException
        assertEquals("bad_invite", oldJoin.code)
        // ...and so is a PIN that was open at the time.
        val deadPin = runCatching { eve.joinByPin(pin.pin, relay, { }) }.exceptionOrNull() as RelayException
        assertEquals(404, deadPin.status)
        // The new link works.
        assertEquals(team.sid, eve.joinByLink(ada.linkFor(ada.space(team.sid)!!)).sid)

        // Coaches already in keep working under the new key, and an item shared now cannot be read with the old key.
        until("bob gets the new key") { bob.sync(team.sid); bob.space(team.sid)!!.epoch == epoch0 + 1 && bob.hasCurrentKey(bob.space(team.sid)!!) }
        val e1 = ex("After the reset"); adaLib.map[e1.id] = rec(e1); ada.share(team.sid, rec(e1))
        until("bob reads it") { bob.teamItems(team.sid).any { it.title == "After the reset" } }
        until("eve reads it") { eve.teamItems(team.sid).any { it.title == "After the reset" } }
        val changes = ada.api.callObj(relay, "GET", "/v1/spaces/${team.sid}/changes?since=0", null, RelayAuth(s.memberId, s.token))
        val env = changes["items"]!!.let { SyncJson.lenient.decodeFromJsonElement(kotlinx.serialization.builtins.ListSerializer(Envelope.serializer()), it) }
            .first { it.type == "item" }
        assertEquals(epoch0 + 1, env.epoch)
        val oldKey = SyncCrypto.unb64u(oldParams.k)
        val readable = runCatching { SyncCrypto.openItem(oldKey, team.sid, env.id, env.type, env.author, env.epoch, env.updatedAt, env.nonce!!, env.ct!!) }
        assertTrue("the old link's key must not open items written after the reset", readable.isFailure)
        // A write at the old epoch is refused by the relay.
        val stale = runCatching {
            val now = ada.api.nowIso(relay)
            val sealed = SyncCrypto.sealItem(oldKey, team.sid, "x1234567", "item", s.memberId, epoch0, now, """{"v":1,"type":"item","data":{}}""")
            ada.api.call(relay, "PUT", "/v1/spaces/${team.sid}/items/x1234567", kotlinx.serialization.json.buildJsonObject {
                put("type", kotlinx.serialization.json.JsonPrimitive("item")); put("epoch", kotlinx.serialization.json.JsonPrimitive(epoch0))
                put("nonce", kotlinx.serialization.json.JsonPrimitive(sealed.nonce)); put("ct", kotlinx.serialization.json.JsonPrimitive(sealed.ct)); put("updatedAt", kotlinx.serialization.json.JsonPrimitive(now))
            }, RelayAuth(s.memberId, s.token))
        }.exceptionOrNull() as RelayException
        assertEquals("epoch", stale.code)
        ada.deleteTeam(team.sid); for (d in listOf(ada, bob, eve)) d.stop()
    }

    /** A TCP forwarder in front of the relay that can be cut and restored, to play "phone goes offline". */
    class Cable(private val target: Int) {
        private var server: java.net.ServerSocket? = null
        private val open = java.util.Collections.synchronizedList(mutableListOf<java.net.Socket>())
        var port = 0
        fun up() {
            val ss = if (port == 0) java.net.ServerSocket(0) else java.net.ServerSocket().apply { reuseAddress = true; bind(java.net.InetSocketAddress(port)) }
            port = ss.localPort; server = ss
            Thread {
                while (!ss.isClosed) {
                    val a = try { ss.accept() } catch (_: Exception) { break }
                    val b = java.net.Socket("127.0.0.1", target)
                    open += a; open += b
                    fun pipe(x: java.net.Socket, y: java.net.Socket) = Thread { try { x.getInputStream().copyTo(y.getOutputStream()) } catch (_: Exception) { } ; runCatching { y.shutdownOutput() } }.apply { isDaemon = true; start() }
                    pipe(a, b); pipe(b, a)
                }
            }.apply { isDaemon = true; start() }
        }
        fun cut() { server?.close(); synchronized(open) { open.forEach { runCatching { it.close() } }; open.clear() } }
    }

    @Test fun offlineEditsQueueAndGoOutOnReconnect() = runBlocking {
        assumeTrue("set OPENPITCHAI_RELAY to run", relay != null)
        val port = java.net.URI(relay!!).port
        val cable = Cable(port).also { it.up() }
        val (admin, adminLib, _) = device("Coach Ada")
        val (bob, _, _) = device("Coach Bob")
        val team = admin.createTeam("Offline test", "http://localhost:${cable.port}")
        bob.joinByParams(admin.linkParams(team).copy(r = relay))
        until("admin live") { admin.status.value.state == "live" }

        cable.cut()
        until("admin notices it is offline") { admin.status.value.state != "live" }
        val e1 = ex("Written offline"); adminLib.map[e1.id] = rec(e1)
        admin.share(team.sid, rec(e1))
        val e1b = e1.copy(title = "Written offline, edited twice"); admin.onLocalSave(rec(e1b))
        until("both edits wait in one outbox entry") { admin.status.value.pending == 1 }
        delay(1500)
        assertTrue(bob.teamItems(team.sid).isEmpty())

        cable.up(); admin.reconnectNow()
        until("the queued edit reaches Bob", 20_000) { bob.teamItems(team.sid).any { it.title == "Written offline, edited twice" } }
        until("outbox drains") { admin.status.value.pending == 0 }
        until("admin live again", 20_000) { admin.status.value.state == "live" }
        assertTrue(bob.teamItems(team.sid).none { it.title == "Written offline" })

        admin.deleteTeam(team.sid); admin.stop(); bob.stop(); cable.cut()
    }
}
