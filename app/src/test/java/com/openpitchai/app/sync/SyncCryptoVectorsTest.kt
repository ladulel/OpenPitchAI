package com.openpitchai.app.sync

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.File
import com.openpitchai.app.sync.SyncCrypto as C

/**
 * docs/sync-test-vectors.json, recomputed with the platform providers (the same file the web's
 * web/test/crypto-vectors.test.ts checks with WebCrypto). Any mismatch means Android and web cannot talk.
 */
class SyncCryptoVectorsTest {
    private val v: JsonObject = Json.parseToJsonElement(
        listOf("../docs/sync-test-vectors.json", "docs/sync-test-vectors.json").map(::File).first { it.exists() }.readText()
    ).jsonObject
    private fun o(k: String) = v[k]!!.jsonObject
    private fun JsonObject.s(k: String) = this[k]!!.jsonPrimitive.content
    private fun JsonObject.b(k: String) = C.unb64u(s(k))
    private fun kp(x: JsonObject) = KeyPairB64(x.s("d"), x.s("pub"))

    @Test fun hkdfSubkeys() {
        val h = o("hkdf")
        assertEquals(h.s("K_item_1"), C.b64u(C.kItem(h.b("R1"))))
        assertEquals(h.s("K_ladder_1"), C.b64u(C.kLadder(h.b("R1"))))
        assertEquals(h.s("K_item_2"), C.b64u(C.kItem(h.b("R2"))))
        assertEquals(h.s("K_ladder_2"), C.b64u(C.kLadder(h.b("R2"))))
    }

    @Test fun aesGcm() {
        val a = o("aesgcm")
        val sealed = C.seal(a.b("key"), C.utf8(a.s("plaintext")), a.s("aad"), a.b("nonce"))
        assertEquals(a.s("ct"), sealed.ct)
        assertEquals(a.s("plaintext"), String(C.open(a.b("key"), a.s("nonce"), a.s("ct"), a.s("aad"))))
        try { C.open(a.b("key"), a.s("nonce"), a.s("ct"), a.s("aad") + "x"); fail("wrong AAD must fail") } catch (_: Exception) { }
    }

    @Test fun itemEnvelope() {
        val i = o("item")
        val epoch = i["epoch"]!!.jsonPrimitive.int
        assertEquals(i.s("aad"), C.itemAad(i.s("spaceId"), i.s("itemId"), i.s("type"), i.s("author"), epoch, i.s("updatedAt")))
        val sealed = C.sealItem(i.b("R"), i.s("spaceId"), i.s("itemId"), i.s("type"), i.s("author"), epoch, i.s("updatedAt"), i.s("plaintext"), i.b("nonce"))
        assertEquals(i.s("ct"), sealed.ct)
        assertEquals(i.s("plaintext"), C.openItem(i.b("R"), i.s("spaceId"), i.s("itemId"), i.s("type"), i.s("author"), epoch, i.s("updatedAt"), i.s("nonce"), i.s("ct")))
        // A relay that re-labels the author cannot get past the AAD.
        try { C.openItem(i.b("R"), i.s("spaceId"), i.s("itemId"), i.s("type"), "someoneElse0000000000A", epoch, i.s("updatedAt"), i.s("nonce"), i.s("ct")); fail() } catch (_: Exception) { }
    }

    @Test fun keyLadder() {
        val l = o("ladder")
        val e = l["epoch"]!!.jsonPrimitive.int
        assertEquals(l.s("aad"), C.ladderAad(l.s("spaceId"), e))
        assertEquals(l.s("ct"), C.wrapLadder(l.b("R_new"), l.b("R_old"), l.s("spaceId"), e, l.b("nonce")).ct)
        assertArrayEquals(l.b("R_old"), C.unwrapLadder(l.b("R_new"), l.s("spaceId"), e, Sealed(l.s("nonce"), l.s("ct"))))
    }

    @Test fun ecdhP256() {
        val e = o("ecdh")
        val alice = e["alice"]!!.jsonObject; val bob = e["bob"]!!.jsonObject
        assertEquals(alice.s("pub"), C.publicFromPrivate(alice.s("d")))
        assertEquals(bob.s("pub"), C.publicFromPrivate(bob.s("d")))
        assertEquals(e.s("shared"), C.b64u(C.ecdh(kp(alice), bob.s("pub"))))
        assertEquals(e.s("shared"), C.b64u(C.ecdh(kp(bob), alice.s("pub"))))
        // Fresh key pairs export as a 32-byte d and a 65-byte 0x04 point, and agree with each other.
        val x = C.generateKeyPair(); val y = C.generateKeyPair()
        assertEquals(32, C.unb64u(x.d).size); assertEquals(65, C.unb64u(x.pub).size); assertEquals(87, x.pub.length)
        assertEquals(x.pub, C.publicFromPrivate(x.d))
        assertArrayEquals(C.ecdh(x, y.pub), C.ecdh(y, x.pub))
    }

    @Test fun rewrap() {
        val r = o("rewrap")
        val e = r["epoch"]!!.jsonPrimitive.int
        val eph = kp(r["eph"]!!.jsonObject); val rec = kp(r["recipient"]!!.jsonObject)
        assertEquals(r.s("Z"), C.b64u(C.ecdh(eph, rec.pub)))
        assertEquals(r.s("salt"), C.b64u(C.sha256(C.unb64u(eph.pub) + C.unb64u(rec.pub))))
        assertEquals(r.s("info"), C.rewrapInfo(r.s("spaceId"), e, r.s("memberId")))
        assertEquals(r.s("kek"), C.b64u(C.hkdf(r.b("Z"), r.b("salt"), r.s("info"), 32)))
        val w = C.rewrap(eph, rec.pub, r.s("spaceId"), e, r.s("memberId"), r.b("R"), r.b("nonce"))
        assertEquals(r.s("ct"), w.ct)
        assertArrayEquals(r.b("R"), C.unwrapRewrap(rec, r.s("spaceId"), w))
    }

    @Test fun pinHandshake() {
        val p = o("pin")
        val a = kp(p["inviter"]!!.jsonObject); val b = kp(p["joiner"]!!.jsonObject)
        val id = p.s("inviteId")
        val (kA, sasA) = C.pinKeys(a, b.pub, a.pub, b.pub, id)
        val (kB, sasB) = C.pinKeys(b, a.pub, a.pub, b.pub, id)
        assertEquals(p.s("K_hs"), C.b64u(kA)); assertArrayEquals(kA, kB)
        assertEquals(p.s("sas"), sasA); assertEquals(sasA, sasB)
        assertEquals(p.s("sasBytes"), C.b64u(C.hkdf(p.b("Z"), p.b("salt"), "openpitchai/v1/sas", 4)))
        assertEquals(p.s("aad"), C.pinInfo(id))
        assertEquals(p.s("ct"), C.seal(kA, C.utf8(p.s("plaintext")), C.pinInfo(id), p.b("nonce")).ct)
        val params = Json.decodeFromString(LinkParams.serializer(), String(C.open(kB, p.s("nonce"), p.s("ct"), C.pinInfo(id))))
        assertEquals(2, params.e); assertEquals("U12 coaches", params.n)
    }

    /** The joiner's introduction (3.6, added 2026-12-17): same K_hs, its own AAD label. */
    @Test fun pinIntro() {
        val p = o("pin"); val i = p["intro"]!!.jsonObject
        val id = p.s("inviteId")
        val a = kp(p["inviter"]!!.jsonObject); val b = kp(p["joiner"]!!.jsonObject)
        assertEquals(i.s("aad"), C.pinIntroInfo(id))
        // Sealing reproduces the vector's ciphertext under K_hs, and the inviter's side opens it.
        val (kJoiner, _) = C.pinKeys(b, a.pub, a.pub, b.pub, id)
        assertEquals(i.s("ct"), C.seal(kJoiner, C.utf8(i.s("plaintext")), C.pinIntroInfo(id), i.b("nonce")).ct)
        val (kInviter, _) = C.pinKeys(a, b.pub, a.pub, b.pub, id)
        val who = Json.parseToJsonElement(String(C.open(kInviter, i.s("nonce"), i.s("ct"), C.pinIntroInfo(id)))).jsonObject
        assertEquals("Coach Deng", who.s("name")); assertEquals("web", who.s("device"))
        // The two labels keep an intro from being replayed as the answer, and the other way round.
        try { C.open(kInviter, i.s("nonce"), i.s("ct"), C.pinInfo(id)); fail("intro must not open as an answer") } catch (_: Exception) { }
        try { C.open(kInviter, p.s("nonce"), p.s("ct"), C.pinIntroInfo(id)); fail("answer must not open as an intro") } catch (_: Exception) { }
    }

    @Test fun hashesAndPairIds() {
        val h = o("hashes")
        assertEquals(h.s("tokenHashHex"), C.secretHash(h.s("token")))
        assertEquals(h.s("inviteHashHex"), C.secretHash(h.s("invite")))
        val p = h["pairItemIdForLongId"]!!.jsonObject
        assertEquals(p.s("itemId"), C.pairItemId(p.s("id")))
        assertEquals("ex6bec4d8b", C.pairItemId("ex6bec4d8b"))
    }

    @Test fun joinLink() {
        val l = o("link")
        val pj = l["params"]!!.jsonObject
        val p = LinkParams(1, pj.s("t"), pj.s("s"), pj["e"]!!.jsonPrimitive.int, pj.s("k"), pj.s("i"), pj.s("r"), pj.s("n"))
        assertEquals(l.s("url"), SyncLinks.build("https://pitch.futurestarsjuba.org", p))
        assertEquals(p, SyncLinks.parse(l.s("url")))
        assertEquals(p, SyncLinks.parse(l.s("url").substringAfter('#')))
        assertEquals("https://sync.futurestarsjuba.org", SyncLinks.relayBase(p.r))
        assertEquals("http://localhost:8787", SyncLinks.relayBase("http://localhost:8787"))
        for (bad in listOf(l.s("url").replace("v=1", "v=2"), l.s("url").replace("&k=", "&k=AA"), l.s("url").replace("t=team", "t=club"), "https://x/join#v=1&t=team"))
            try { SyncLinks.parse(bad); fail(bad) } catch (_: LinkException) { }
        assertTrue(SyncLinks.allowedRelay("https://sync.futurestarsjuba.org"))
        assertTrue(SyncLinks.allowedRelay("http://10.0.2.2:8787"))
        assertTrue(!SyncLinks.allowedRelay("http://sync.example.org"))
    }

    @Test fun base64urlIsStrict() {
        for (bad in listOf("ab+c", "ab/c", "abc=", "a")) try { C.unb64u(bad); fail(bad) } catch (_: IllegalArgumentException) { }
    }
}
