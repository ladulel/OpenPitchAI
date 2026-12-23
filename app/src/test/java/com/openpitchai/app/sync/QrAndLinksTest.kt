package com.openpitchai.app.sync

import com.google.zxing.RGBLuminanceSource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class QrAndLinksTest {
    private val params = LinkParams(1, "team", "AAAAAAAAAAAAAAAAAAAAAA", 3, "B".repeat(43), "C".repeat(22), "sync.futurestarsjuba.org", "U12 coaches · Juba")

    /** Draw the QR the app shows at 4 px a module and read it back with the scanner's decoder. */
    @Test fun inviteQrRoundTrips() {
        val link = SyncLinks.build("https://pitch.futurestarsjuba.org", params)
        val m = Qr.matrix(link)
        val scale = 4
        val w = m.width * scale; val h = m.height * scale
        val px = IntArray(w * h) { i -> if (m.get((i % w) / scale, (i / w) / scale)) 0xFF000000.toInt() else 0xFFFFFFFF.toInt() }
        val read = Qr.decode(RGBLuminanceSource(w, h, px))
        assertEquals(link, read)
        assertEquals(params, SyncLinks.parse(read!!))
        // Dark-mode screens sometimes show white-on-black: the decoder tries the inverted image too.
        val inverted = IntArray(px.size) { px[it] xor 0x00FFFFFF }
        assertEquals(link, Qr.decode(RGBLuminanceSource(w, h, inverted)))
        assertNull(Qr.decode(RGBLuminanceSource(w, h, IntArray(w * h) { 0xFFFFFFFF.toInt() })))
    }

    @Test fun teamNamesWithUnicodeSurviveTheLink() {
        val link = SyncLinks.build("https://pitch.futurestarsjuba.org", params)
        assertTrue(link.contains("&n=U12%20coaches%20%C2%B7%20Juba"))
        assertEquals("U12 coaches · Juba", SyncLinks.parse(link).n)
        val pair = params.copy(t = "pair", n = null, r = "http://localhost:8787")
        val pl = SyncLinks.build("http://localhost:5173", pair)
        assertTrue(pl.startsWith("http://localhost:5173/join#v=1&t=pair&"))
        assertEquals(pair, SyncLinks.parse(pl))
        assertEquals("http://localhost:8787", SyncLinks.relayBase(SyncLinks.parse(pl).r))
    }

    @Test fun defaultRelayFollowsTheWebHost() {
        assertEquals("https://sync.futurestarsjuba.org", SyncHub.defaultRelay("https://pitch.futurestarsjuba.org"))
        assertEquals("https://sync.example.org", SyncHub.defaultRelay("https://www.example.org/app"))
        assertEquals("http://localhost:8787", SyncHub.defaultRelay("http://localhost:5173"))
    }
}
