package com.openpitchai.app.sync

import com.openpitchai.app.Exercise
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

/**
 * Against real relays in both modes, with every client left to choose its own transport (no forcing):
 * `OPENPITCHAI_RELAY` is a relay in the default `live` mode (`npm start`), `OPENPITCHAI_RELAY_POLL` one in poll mode
 * (`PUSH_MODE=poll PORT=8789 npm start`). Without them these tests are skipped.
 */
class PollModeRelayTest {
    private val live = System.getenv("OPENPITCHAI_RELAY") ?: System.getProperty("openpitchai.relay")
    private val poll = System.getenv("OPENPITCHAI_RELAY_POLL") ?: System.getProperty("openpitchai.relay.poll")

    private fun device(name: String): SyncEngine {
        val e = SyncEngine(MemStorage(), MemLibrary(), device = "Phone", webOrigin = "http://localhost:5173")
        runBlocking { e.start(); e.setDisplayName(name) }
        return e
    }
    private fun ex(title: String) = Exercise(id = com.openpitchai.app.newId("ex"), title = title, graphic = com.openpitchai.app.Graphic(pitch = com.openpitchai.app.PitchPreset.HALF_PITCH))
    private fun rec(e: Exercise) = LocalRecord("exercise", e.id, SyncTime.iso(System.currentTimeMillis()), exercise = e)
    private suspend fun until(what: String, ms: Long = 20_000, f: suspend () -> Boolean) {
        try { withTimeout(ms) { while (!f()) delay(100) } } catch (e: Exception) { throw AssertionError("timed out waiting for: $what") }
    }

    @Test fun aPollRelayDeliversNewsBothWaysWithShortPolls() = runBlocking<Unit> {
        assumeTrue("set OPENPITCHAI_RELAY_POLL to run", poll != null)
        val ada = device("Coach Ada"); val bob = device("Coach Bob")
        val team = ada.createTeam("Poll team", poll!!)
        bob.joinByLink(ada.linkFor(team))
        until("both clients poll, nobody holds a socket") { ada.isPolling(poll) && bob.isPolling(poll) && ada.status.value.transport == TransportName.POLL }
        val e1 = ex("From Ada"); ada.share(team.sid, rec(e1))
        until("bob receives it by polling") { bob.teamItems(team.sid).any { it.title == "From Ada" } }
        val e2 = ex("From Bob"); bob.share(team.sid, rec(e2))
        until("ada receives it by polling") { ada.teamItems(team.sid).any { it.title == "From Bob" } }
        bob.leave(team.sid); ada.deleteTeam(team.sid); ada.stop(); bob.stop()
    }

    /** Approve must reach the joiner within a couple of fast polls, not the 20 s a held request would take. */
    @Test fun aPinJoinOnAPollRelayIsFast() = runBlocking<Unit> {
        assumeTrue("set OPENPITCHAI_RELAY_POLL to run", poll != null)
        val ada = device("Coach Ada"); val eve = device("Coach Eve")
        val team = ada.createTeam("Poll PIN", poll!!)
        val pin = ada.createPin(team.sid)
        val release = ada.holdFast()   // the PIN screen is open
        val join = async(Dispatchers.IO) { eve.joinByPin(pin.pin, poll, { }) }
        until("the request reaches ada", 15_000) { ada.snapshot().openRequests(System.currentTimeMillis()).any { it.request.name == "Coach Eve" } }
        val approvedAt = System.currentTimeMillis()
        ada.approveRequest(team.sid, pin.inviteId)
        assertEquals(team.sid, withTimeout(10_000) { join.await() }.sid)
        val took = System.currentTimeMillis() - approvedAt
        assertTrue("the joiner got in $took ms after Approve", took < 5_000)
        release()
        until("eve is listed as a coach") { ada.sync(team.sid); ada.space(team.sid)!!.members.size == 2 }
        eve.leave(team.sid); ada.deleteTeam(team.sid); ada.stop(); eve.stop()
    }

    @Test fun aLiveRelayStillPushesAndIsNeverPolledShort() = runBlocking<Unit> {
        assumeTrue("set OPENPITCHAI_RELAY to run", live != null)
        val ada = device("Coach Ada"); val bob = device("Coach Bob")
        val team = ada.createTeam("Live team", live!!)
        bob.joinByLink(ada.linkFor(team))
        until("a push channel is up") { ada.status.value.transport == TransportName.WS && bob.status.value.transport == TransportName.WS }
        assertFalse(ada.isPolling(live)); assertFalse(bob.isPolling(live))
        val e1 = ex("Pushed"); ada.share(team.sid, rec(e1))
        until("bob receives it by push", 8_000) { bob.teamItems(team.sid).any { it.title == "Pushed" } }
        bob.leave(team.sid); ada.deleteTeam(team.sid); ada.stop(); bob.stop()
    }
}
