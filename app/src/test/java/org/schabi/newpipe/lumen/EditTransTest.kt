/*
 * SPDX-FileCopyrightText: 2026 Lumen contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package org.schabi.newpipe.lumen

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class EditTransTest {
    private val w = 40
    private val h = 30
    private val red = 0xFFFF0000.toInt()
    private val blue = 0xFF0000FF.toInt()

    private fun run(id: String, p: Float): IntArray {
        val cur = IntArray(w * h) { blue }
        EditTrans.apply(id, cur, IntArray(w * h) { red }, p, w, h, IntArray(w * h))
        return cur
    }

    @Test
    fun fiftyTransitionsInGroups() {
        assertEquals(50, EditTrans.ALL.size)
        assertEquals(50, EditTrans.IDS.toSet().size)
        assertEquals(50, EditTrans.ALL.map { it.ru }.toSet().size)
        assertTrue(EditTrans.ALL.all { t -> EditTrans.GROUPS.any { it.id == t.group } })
        // the old ones are kept, so projects made before open as they were
        assertTrue(listOf("dissolve", "black", "white", "flash").all { it in EditColor.TRANSITIONS })
        assertEquals(listOf(""), EditColor.TRANSITIONS.take(1))
        assertTrue(EditTrans.COLOR.none { EditTrans.mixes(it) } && EditTrans.mixes("heart"))
    }

    @Test
    fun everyMixStartsOnTheOldPictureAndEndsOnTheNewOne() {
        for (id in EditTrans.IDS.filter { EditTrans.mixes(it) }) {
            assertTrue("$id at 0", run(id, 0f).all { it == red })
            assertTrue("$id at 1", run(id, 1f).all { it == blue })
            // halfway something of both is seen, or a blend of them
            val mid = run(id, 0.5f)
            assertTrue("$id halfway", mid.any { it != red } && mid.size == w * h)
        }
    }

    @Test
    fun aWipeMovesAcross() {
        val m = run("wipe_l", 0.5f)
        assertEquals(blue, m[w * 10 + 2])
        assertEquals(red, m[w * 10 + w - 2])
        val c = run("circle_open", 0.4f)
        assertEquals(blue, c[(h / 2) * w + w / 2])
        assertEquals(red, c[0])
    }

    @Test
    fun theClipGetsItsTransitionInAndOut() {
        val p = EProject("e1", "", 1080, 1920, 10_000)
        val end = Remake.withClip(p, emptyList(), 3_000, "end", 0, "heart", 800)
        assertEquals("heart", end.clips.last().trans)
        assertEquals(800L, end.clips.last().transMs)
        val start = Remake.withClip(p, emptyList(), 3_000, "start", 0, "push_l", 500)
        // at the very start no transition into the clip, out of it into the video — yes
        assertEquals("", start.clips.first().trans)
        assertEquals("push_l", start.clips[1].trans)
        assertEquals("", Remake.withClip(p, emptyList(), 3_000, "end", 0, "", 500).clips.last().trans)
        val back = Remake.itemFrom(Remake.itemJson(RItem("r", "u", 0, "p", ROptions(clipTrans = "star", clipTransMs = 1200))))!!
        assertEquals("star", back.opt.clipTrans)
        assertEquals(1200L, back.opt.clipTransMs)
    }
}
