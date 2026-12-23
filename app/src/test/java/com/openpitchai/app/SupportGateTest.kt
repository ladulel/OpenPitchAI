package com.openpitchai.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** The "Support Future Stars" note: the 3-day and 30-day rules, "Don't show again", Try it samples, and an empty link. */
class SupportGateTest {
    private val day = SupportGate.DAY_MS
    private val url = "https://futurestarsjuba.org/donate/"
    private val t0 = 1_800_000_000_000L  // first use

    private fun show(now: Long, last: Long = 0L, off: Boolean = false, sample: Boolean = false, u: String = url, first: Long = t0) =
        SupportGate.shouldShow(u, first, last, off, now, sample)

    @Test fun neverInTheFirstThreeDays() {
        assertFalse(show(t0))
        assertFalse(show(t0 + 2 * day + day / 2))
        assertTrue(show(t0 + 3 * day))
    }

    @Test fun atMostOnceEvery30Days() {
        val shown = t0 + 10 * day
        assertFalse(show(shown + day, last = shown))
        assertFalse(show(shown + 30 * day - 1, last = shown))
        assertTrue(show(shown + 30 * day, last = shown))
    }

    @Test fun dontShowAgainIsFinal() {
        assertFalse(show(t0 + 400 * day, off = true))
    }

    @Test fun neverInATrySample() {
        assertFalse(show(t0 + 10 * day, sample = true))
    }

    @Test fun anEmptyLinkHidesEverything() {
        assertFalse(SupportGate.enabled(""))
        assertFalse(SupportGate.enabled("   "))
        assertTrue(SupportGate.enabled(url))
        assertFalse(show(t0 + 10 * day, u = ""))
    }

    @Test fun anUnrecordedFirstUseShowsNothing() {
        assertFalse(show(t0 + 100 * day, first = 0L))
    }

    @Test fun theSharedCopyIsTheWebAppsCopy() {
        val f = listOf(File("../docs/help-content.json"), File("docs/help-content.json")).first { it.isFile }
        val s = Help.parse(f.readText()).support
        assertEquals("Support Future Stars", s.title)
        assertTrue(s.note.startsWith("OpenPitchAI is free, made by Future Stars"))
        assertEquals(3, s.firstUseGraceDays); assertEquals(30, s.minDaysBetweenNotes)
        assertEquals(SupportCopy(), s)  // the in-code fallback matches the shared copy
    }
}
