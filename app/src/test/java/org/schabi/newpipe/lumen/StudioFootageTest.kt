/*
 * SPDX-FileCopyrightText: 2026 Lumen contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package org.schabi.newpipe.lumen

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Shots found by the meaning of the voice-over: the answer of Gemini, sharing the shots out, cutting by them. */
class StudioFootageTest {
    private val url = "https://www.youtube.com/watch?v=i9bwnBcAZLA"

    private fun pick(scene: Int, from: Long, to: Long, fit: Int, u: String = url, text: Boolean = false) = FPick(scene, u, from, to, fit, "x", text)
    private fun aim(say: String, clip: String, from: Long, to: Long, u: String = url) = SAim(say, clip, u, from, to, 90, "x")

    @Test
    fun readsShotsAndPicks() {
        val a = """```json
            {"shots":[{"n":1,"from":0,"to":3.1,"what":"man walks","text":false},{"n":2,"from":"0:03","to":4.3,"what":"hood","text":false},
             {"n":3,"from":40,"to":60,"what":"end","text":true},{"n":4,"from":90,"to":95,"what":"outside","text":false}],
             "picks":[{"scene":1,"shot":2,"fit":100},{"scene":1,"shot":2,"fit":70},{"scene":2,"shot":3,"fit":130},{"scene":9,"shot":1,"fit":90},{"scene":2,"shot":4,"fit":90}]}
            ```"""
        val l = StudioFootage.parseWatch(a, url, 2, 43_000)!!
        assertEquals(2, l.size)
        assertEquals(0 to 3_000L, l[0].scene to l[0].fromMs)
        assertEquals(4_300L, l[0].toMs)
        // cut by the length of the video, the mark by 100
        assertEquals(43_000L, l[1].toMs)
        assertEquals(100, l[1].fit)
        assertTrue(l[1].text)
        assertNull(StudioFootage.parseWatch("I cannot watch it", url, 2, 0))
        assertEquals(0, StudioFootage.parseWatch("""{"shots":[],"picks":[]}""", url, 2, 0)!!.size)
        assertEquals(listOf("alfa romeo 33", "салон авто"), StudioFootage.parseQueries("""{"queries":["alfa romeo 33"," салон  авто","Alfa Romeo 33",""]}"""))
        assertNull(StudioFootage.parseQueries("""{"queries":[]}"""))
    }

    @Test
    fun everyPhraseGetsItsOwnShotFirst() {
        val got = StudioFootage.assign(3, listOf(
            pick(0, 0, 3_000, 90), pick(1, 0, 3_000, 95), pick(0, 5_000, 8_000, 60), pick(0, 9_000, 9_900, 55),
            pick(2, 0, 3_000, 80), pick(1, 20_000, 22_000, 20), pick(2, 30_000, 33_000, 99, text = true)
        ), 50, noText = true)
        assertEquals(listOf(5_000L, 9_000L), got[0].map { it.fromMs })
        assertEquals(listOf(0L), got[1].map { it.fromMs })
        // nothing else fits: the shot is shown once more; text on the screen is out
        assertEquals(listOf(0L), got[2].map { it.fromMs })
        assertEquals(listOf(30_000L), StudioFootage.assign(3, listOf(pick(2, 30_000, 33_000, 99, text = true)), 50, noText = false)[2].map { it.fromMs })
    }

    @Test
    fun shotsFindTheirScenesAfterANewLayout() {
        val a = "Двери поднимаются вверх, как крылья бабочки."
        val b = "Салон отделан кожей и алюминием, а экранов почти нет."
        val aims = listOf(aim(a, "c1", 0, 3_000), aim(b, "c2", 5_000, 7_000), aim(b, "c2", 9_000, 12_000))
        val same = StudioFootage.aimsFor(listOf(a, "Совсем другое предложение тут.", b), aims)
        assertEquals(listOf(1, 0, 2), same.map { it.size })
        // the director split the phrase: the halves start from different shots
        val split = StudioFootage.aimsFor(listOf("Салон отделан кожей и алюминием,", "а экранов почти нет."), aims)
        assertEquals(listOf(5_000L, 9_000L), split.map { it.first().fromMs })
        assertEquals(aims, StudioFootage.fromJson(StudioFootage.toJson(aims)))
        assertEquals(0, StudioFootage.fromJson("oops").size)
    }

    @Test
    fun aSceneIsCutByTheFewestLongEnoughShots() {
        val long = aim("a", "c1", 10_000, 16_000)
        val s1 = aim("a", "c1", 20_000, 22_100)
        val s2 = aim("a", "c2", 30_000, 32_100)
        assertEquals(listOf(10_000L), StudioFootage.cut(listOf(long, s1, s2), 4_000).map { it.second })
        assertEquals(listOf(20_000L, 30_000L), StudioFootage.cut(listOf(s1, s2, long), 4_000).map { it.second })
        // the author's own number of pieces goes on inside a long shot
        assertEquals(listOf(10_000L, 12_000L, 14_000L), StudioFootage.cut(listOf(long), 6_000, 3).map { it.second })
        assertEquals(0, StudioFootage.cut(emptyList(), 4_000).size)
    }

    @Test
    fun thePlanOfPiecesFollowsTheShots() {
        val times = listOf(SceneTime(0, 0, 4_000, 0..3), SceneTime(1, 4_000, 7_000, 4..6))
        val u2 = "https://youtu.be/aaaaaaaaaaa"
        val clips = mapOf("c1" to SClip("c1", url, 0, 5_000, durMs = 43_000), "c2" to SClip("c2", u2, 0, 5_000, title = "two", durMs = 60_000))
        val aims = listOf(listOf(aim("a", "c1", 20_000, 22_100), aim("a", "c2", 30_000, 32_100, u2)), emptyList())
        val p = StudioCuts.cutPlan(times, listOf("c1", "c1"), clips, 0, aims = aims)
        assertEquals(listOf(url to 20_000L, u2 to 30_000L), p.filter { it.scene == 0 }.map { it.url to it.fromMs })
        assertEquals("two", p[1].title)
        // both pieces belong to the clip of the scene, so nothing is cut twice and both are shown
        assertEquals(0, StudioCuts.needCut(times, listOf("c1", "c1"), p).size)
        assertEquals(3, StudioCuts.pieceSlots(times, listOf("c1", "c1"), p.map { it.copy(file = "f", lenMs = it.ms) }).size)
        // the author gave the scene another video: the shots do not apply
        assertEquals(0L, StudioCuts.cutPlan(times, listOf("c9", ""), clips + ("c9" to SClip("c9", "u9", 0, 5_000)), 0, aims = aims).first().fromMs)
    }

    @Test
    fun soundOfTheClipsGoesUnderTheVoice() {
        val base = ShortArray(24_000) { 100 }
        val loud = ShortArray(24_000) { 1_000 }
        val out = StudioCuts.mixBeds(base, 24_000, listOf(StudioCuts.Bed(500, 300, loud, 24_000)), 0.5f)
        assertEquals(100, out[11_000].toInt())
        assertEquals(600, out[15_500].toInt())
        assertEquals(100, out[20_000].toInt())
        assertArrayEquals(base, StudioCuts.mixBeds(base, 24_000, listOf(StudioCuts.Bed(0, 300, loud, 24_000)), 0f))
    }
}
