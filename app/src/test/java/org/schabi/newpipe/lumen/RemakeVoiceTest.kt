/*
 * SPDX-FileCopyrightText: 2026 Lumen contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package org.schabi.newpipe.lumen

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RemakeVoiceTest {
    @Test
    fun tatarFiguresAreSaidInTatar() {
        fun say(s: String) = TatarSay.say(s)
        assertEquals("Ул мең тугыз йөз алтмыш икенче елда чыккан.", say("Ул 1962 елда чыккан."))
        assertEquals("мең тугыз йөз алтмыш икенче елда", say("1962нче елда"))
        assertEquals("алтмышынчы елларда", say("60-нчы елларда"))
        assertEquals("биш ел элек", say("5 ел элек"))
        assertEquals("өч йөз өч ат көче", say("303 л.с."))
        assertEquals("биш бөтен уннан биш метр", say("5,5 м"))
        assertEquals("ике йөз утыз километр сәгатенә", say("230 км/ч"))
        assertEquals("ун мең биш йөз данә", say("10 500 данә"))
        assertEquals("биш мең доллар", say("\$5000"))
        assertEquals("илле процент.", say("50%."))
        assertEquals("V сигез двигателе", say("V8 двигателе"))
        assertEquals("ике миллион", say("2000000"))
        assertEquals("Сансыз текст", say("Сансыз текст"))
        // only for Tatar
        assertEquals("в 1962 году", Remake.spoken("в 1962 году", "ru"))
        assertTrue(Remake.langRule("tt").contains("татарск") && Remake.langRule("").isEmpty())
    }

    private fun overlaps(p: EProject): Boolean = p.blocks.filter { EditCaptions.isSub(it) }.sortedBy { it.startMs }.zipWithNext().any { (a, b) -> a.endMs > b.startMs }

    // the log of a real video: 26.5 s of speech over 24.66 s of video
    private val lines = listOf(0L to 4960L, 5000L to 4000L, 9040L to 5060L, 14140L to 3820L, 18000L to 4740L, 22780L to 3720L)
        .map { (a, l) -> RLine(a, a + l, "бер ике өч дүрт биш алты җиде сигез", atMs = a, lenMs = l) }
    private val words = lines.flatMap { l -> Studio.tokens(l.text).mapIndexed { n, w -> SWord(w, l.atMs + n * l.lenMs / 8, l.atMs + (n + 1) * l.lenMs / 8) } }

    @Test
    fun aVoiceLongerThanTheVideoHoldsTheLastPicture() {
        val p = EProject("e1", "", 720, 1280, 24_660)
        val d = Remake.dress(p, ROptions(), lines, words, emptyList())
        val total = EditTrack.total(EditTrack.of(d))
        assertTrue(total >= 26_500)
        assertTrue(d.clips.last().isHold)
        assertFalse(overlaps(d))
        // every word is shown
        assertEquals(48, d.blocks.filter { EditCaptions.isSub(it) }.sumOf { Studio.tokens(it.text).size })
        // built again: one still picture, not two; without the voice — none
        assertEquals(1, Remake.dress(d, ROptions(), lines, words, emptyList()).clips.count { it.isHold })
        assertEquals(24_660L, EditTrack.total(EditTrack.of(Remake.dress(d, ROptions(voice = false), lines, emptyList(), emptyList()))))
        // the author's clip comes after the last word
        val c = Remake.dress(p, ROptions(clip = "end"), lines, words, emptyList(), 3000)
        assertEquals(Remake.CLIP_FILE, c.clips.last().src)
        assertEquals(total + 3000, EditTrack.total(c.clips))
        // a voice that fits changes nothing
        assertTrue(Remake.dress(p, ROptions(), lines.take(5), words.take(40), emptyList()).clips.none { it.isHold })
    }

    @Test
    fun captionsPastTheEndAreNotPiledUp() {
        val subs = EditCaptions.withSubs(emptyList(), words, 1, "shadow", 0.7f, "fade", 720, 1280, 24_660)
        assertFalse(subs.sortedBy { it.startMs }.zipWithNext().any { (a, b) -> a.startMs == b.startMs })
    }
}
