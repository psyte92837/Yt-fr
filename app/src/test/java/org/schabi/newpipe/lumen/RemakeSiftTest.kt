/*
 * SPDX-FileCopyrightText: 2026 Lumen contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package org.schabi.newpipe.lumen

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RemakeSiftTest {
    /** A 480×360 frame with a bright picture in the given box, black around it. */
    private fun pic(x: IntRange, y: IntRange) = IntArray(480 * 360) { i -> if (i % 480 in x && i / 480 in y) 0xFF909090.toInt() else 0xFF000000.toInt() }

    @Test
    fun theBarsTellTheShape() {
        fun of(vararg f: IntArray) = Shape.of(f.toList(), 480, 360)
        assertEquals(Shape.TALL, of(pic(139..341, 0..359)))
        assertEquals(Shape.WIDE, of(pic(0..479, 45..314)))
        // a vertical clip set into a horizontal video, a blurred background, a black frame: YouTube is asked
        assertEquals(Shape.UNKNOWN, of(pic(164..315, 45..314)))
        assertEquals(Shape.UNKNOWN, of(pic(0..479, 0..359)))
        assertEquals(Shape.UNKNOWN, of(pic(1..0, 1..0)))
        // one dark frame does not matter
        assertEquals(Shape.WIDE, of(pic(200..280, 100..200), pic(0..479, 45..314)))
        assertEquals(Shape.TALL, Shape.byPage(200, null))
        assertEquals(Shape.WIDE, Shape.byPage(303, "https://www.youtube.com/watch?v=x"))
        assertEquals(Shape.UNKNOWN, Shape.byPage(302, "https://consent.youtube.com/m"))
        assertTrue(TopicLogic.shapeOk("", Shape.UNKNOWN))
        assertFalse(TopicLogic.shapeOk("v", Shape.UNKNOWN))
        assertTrue(TopicLogic.shapeOk("h", Shape.WIDE))
    }

    @Test
    fun languagesAreKeptOrLeftOut() {
        val en = listOf("en")
        assertTrue(VideoLang.ok(VideoLang.ONLY, en, "en-US", "x"))
        assertFalse(VideoLang.ok(VideoLang.ONLY, en, "hi", "x"))
        assertTrue(VideoLang.ok(VideoLang.ONLY, en, "", "Ferrari SF90"))
        assertFalse(VideoLang.ok(VideoLang.ONLY, listOf("ru"), "", "Ferrari SF90"))
        assertFalse(VideoLang.ok(VideoLang.NOT, listOf("hi", "ru"), "ru", "x"))
        assertTrue(VideoLang.ok(VideoLang.NOT, listOf("hi"), "", "Ferrari"))
        assertTrue(VideoLang.ok(VideoLang.ONLY, emptyList(), "hi", "x"))
        assertEquals("ru", VideoLang.guess("Самый быстрый автомобиль в мире #shorts #cars"))
        assertEquals("US", VideoLang.country(VideoLang.ONLY, en))
        assertEquals("", VideoLang.country(VideoLang.NOT, en))
    }

    @Test
    fun theGraphIsWalkedLevelByLevel() {
        val opened = ArrayList<Pair<Int, List<String>>>()
        val got = RecWalk.walk(listOf("a", "b"), 3, 100, { x: String -> x }) { d, ids -> opened += d to ids; ids.map { listOf("a", it + "1", it + "2") } }
        assertEquals(listOf("a", "b"), opened[0].second)
        assertEquals(listOf("a1", "b1", "a2", "b2"), opened[1].second)
        assertEquals(3, opened.size)
        assertEquals(2 * 2 + 4 * 2 + 8 * 2, got.size)
        assertEquals(got.size, got.map { it.second }.toSet().size)
        assertEquals(3, got.last().first)
        // the pages are shared between the levels
        opened.clear()
        RecWalk.walk((1..50).map { "s$it" }, 3, 30, { x: String -> x }) { d, ids -> opened += d to ids; ids.map { i -> (1..9).map { "$i-$it" } } }
        assertEquals(listOf(10, 10, 10), opened.map { it.second.size })
    }

    @Test
    fun aThemeKeepsItsFilters() {
        val t = RTopic("t1", "Авто", maxSec = 180, minSec = 30, shape = "h", langMode = VideoLang.NOT, langs = listOf("hi", "ar"), graph = true, depth = 4, pages = 120)
        assertEquals(listOf(t), TopicLogic.fromJson(TopicLogic.toJson(listOf(t))))
        val old = TopicLogic.fromJson("""[{"id":"t1","name":"a","maxSec":60},{"id":"t2","name":"b","maxSec":600}]""")
        assertEquals(listOf("v", ""), old.map { it.shape })
        assertEquals(3, old[0].depth)
        assertFalse(old[0].graph)
        assertFalse(RemakeFind.fitsVideo(20, false, 180, 30))
        assertTrue(RemakeFind.fitsVideo(170, false, 180, 30))
        assertTrue(TopicLogic.queryKey(t) != TopicLogic.queryKey(t.copy(langs = listOf("hi"))))
        assertEquals("Авто", TopicLogic.queryKey(t.copy(langs = emptyList())))
        val f = RFound("x", "u", "t", "c", 1000, 1, "", true, shape = Shape.WIDE, depth = 2, why = "shape")
        assertEquals(listOf(f), RemakeFind.searchFrom(RemakeFind.searchJson(RSearch(found = listOf(f)))).found)
    }

    @Test
    fun modelsGoInTheOrderOfTheAuthor() {
        val my = listOf("gemini-4-hydrogen", "gemini-3.6-flash")
        assertEquals(my, Remake.ordered(my, false, Remake.MODEL, true, false))
        val all = Remake.ordered(my, true, Remake.MODEL, false, false)
        assertEquals(my, all.take(2))
        assertTrue(Remake.MODEL in all && all.size == all.toSet().size)
        assertEquals("gemini-helium", Remake.ordered(my, true, "gemini-helium", false, true).first())
        assertEquals(Remake.models(Remake.MODEL, true), Remake.ordered(emptyList(), true, Remake.MODEL, true, false))
        assertEquals(listOf("gemini-3.5-flash"), Remake.textModels(listOf("gemini-3.5-flash", "gemini-3.8-flash-tts", "gemma-4-31b-it", "gemini-embedding-001")))
    }

    @Test
    fun voicesGoInTheOrderOfTheAuthor() {
        val my = listOf("gemini-3.8-flash-lite-tts", "gemini-3.1-flash-tts-preview")
        // nothing is added and nothing is moved, even for a reading with a manner
        assertEquals(my, GeminiVoice.chain(GeminiVoice.AUTO, my, true))
        assertEquals(GeminiVoice.chain(GeminiVoice.AUTO), GeminiVoice.chain(GeminiVoice.AUTO, emptyList(), false))
        assertEquals("gemini-3.8-flash-lite-tts", GeminiVoice.chain(GeminiVoice.AUTO, emptyList(), true).last())
        assertEquals(my, GeminiVoice.voiceModels(listOf("gemini-3.5-flash") + my + "lyria-4"))
    }

    @Test
    fun anAnswerWithoutSoundIsSeen() {
        assertEquals("OTHER", GeminiVoice.silent("""{"candidates":[{"finishReason":"OTHER"}]}"""))
        assertEquals("PROHIBITED_CONTENT", GeminiVoice.silent("""{"promptFeedback":{"blockReason":"PROHIBITED_CONTENT"}}"""))
        assertEquals("STOP", GeminiVoice.silent("""{"candidates":[{"finishReason":"STOP","content":{"parts":[{"text":"x"}]}}]}"""))
        assertEquals("empty answer", GeminiVoice.silent("{}"))
        assertEquals(null, GeminiVoice.silent("""{"candidates":[{"content":{"parts":[{"inlineData":{"data":"${"A".repeat(200)}"}}]}}]}"""))
    }

    @Test
    fun theSpentKeysAreNamed() {
        val now = 1_780_000_000_000L
        val day = GeminiKeys.until(GeminiKeys.Why.DAILY, now)
        val rest = mapOf("k1@m" to day, "k2@m" to now + 30_000, "k3" to now + 9_000_000, "k4@other" to day)
        val s = GeminiKeys.spentKeys(listOf("k1", "k2", "k3", "k4"), rest, "m", now)
        assertEquals(listOf(1, 2, 3), s.map { it.n })
        assertEquals(listOf(true, false, false), s.map { it.daily })
        assertEquals(listOf(false, false, true), s.map { it.rejected })
    }
}
