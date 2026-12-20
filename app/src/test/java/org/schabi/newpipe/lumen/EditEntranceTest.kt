/*
 * SPDX-FileCopyrightText: 2026 Lumen contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package org.schabi.newpipe.lumen

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

/** The word entrances of captions ([EditCaptions.ENTRANCES]): hidden before the word, moving while it comes in, settled after. */
class EditEntranceTest {
    @Test
    fun entrancesHideMoveAndSettle() {
        assertEquals(15, EditCaptions.ENTRANCES.size)
        assertEquals(30, EditCaptions.MOTIONS.size)
        assertEquals(EditCaptions.MOTIONS.size, EditCaptions.MOTIONS.toSet().size)
        for (m in EditCaptions.ENTRANCES) {
            assertTrue(m, m in EditCaptions.SINGLE)
            assertTrue(m, EditCaptions.inMs(m) in 220L..600L)
            // a word not said yet is hidden
            assertTrue(m, EditCaptions.fx(m, 2, 1, 0f).alpha == 0f)
            // at the end of its entrance it stands still at full size
            val end = EditCaptions.fx(m, 1, 1, 1f)
            assertTrue("$m alpha", end.alpha > 0.99f)
            assertTrue("$m shift", abs(end.dx) < 0.01f && abs(end.dy) < 0.01f)
            assertTrue("$m size", abs(end.scale * end.sx - 1f) < 0.02f && abs(end.scale * end.sy - 1f) < 0.02f)
            assertTrue("$m turn", abs(end.rot % 360f) < 0.5f && abs(end.skew) < 0.01f)
            assertTrue("$m rest", end.ghost < 0.01f && end.scramble < 0.01f)
            // and on the way it differs from the settled look
            val mid = (1..9).map { EditCaptions.fx(m, 1, 1, it / 10f) }
            assertTrue(m, mid.any { it != end })
            // values stay finite and sane
            for (f in mid) assertTrue(m, listOf(f.alpha, f.dx, f.dy, f.scale, f.sx, f.sy, f.rot, f.skew).all { it.isFinite() } && f.sx > 0f && f.sy > 0f)
        }
    }

    @Test
    fun scrambleDecodesIntoTheWord() {
        val w = "Привет, мир"
        val start = EditCaptions.fx("scramble", 0, 0, 0.1f)
        val s1 = EditCaptions.scrambled(w, start, 0)
        assertEquals(w.length, s1.length)
        assertNotEquals(w, s1)
        assertEquals(',', s1[6])
        assertEquals(' ', s1[7])
        assertEquals(s1, EditCaptions.scrambled(w, start, 0))
        assertEquals(w, EditCaptions.scrambled(w, EditCaptions.fx("scramble", 0, 0, 1f), 0))
        assertEquals(w, EditCaptions.scrambled(w, EditCaptions.WordFx(), 3))
    }
}
