/*
 * SPDX-FileCopyrightText: 2026 Lumen contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package org.schabi.newpipe.lumen

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneId
import java.time.ZonedDateTime

class RemakeTopicsTest {
    private fun f(id: String, channel: String = "", title: String = id) = RFound(id, "u", title, channel, 30_000, 1, "", true)

    @Test
    fun batchVideosSurviveTheHistoryFile() {
        val l = (0..2).map { RItem(RemakeFind.itemId("20261223172343766", it), "u", 0, "p", ROptions(), batch = "b1") }
        assertEquals(l.map { it.id }, Remake.fromJson(Remake.toJson(l)).map { it.id })
        // ids written by earlier builds
        assertEquals(1, Remake.fromJson(Remake.toJson(listOf(l[0].copy(id = "r1_000")))).size)
        // an id is a folder name
        assertTrue(Remake.fromJson(Remake.toJson(listOf(l[0].copy(id = "../x")))).isEmpty())
    }

    @Test
    fun aThemeIsKeptWithItsOwnChoices() {
        val t = RTopic("t1", "Авто", "дрифт", 150, 60, "week", "@carwow", "реакция", 0, false, "Промпт", ROptions(lang = "tt", tone = "warm", wish = "с улыбкой", mode = Remake.BY_TOPIC), listOf("cars"), 5, "дрифт", "2026-12-23")
        assertEquals(listOf(t), TopicLogic.fromJson(TopicLogic.toJson(listOf(t))))
        assertTrue(TopicLogic.fromJson("broken").isEmpty())
    }

    @Test
    fun theMorningIsTheNextOneByTheClock() {
        val z = ZoneId.of("Asia/Almaty")
        fun at(d: Int, h: Int, m: Int) = ZonedDateTime.of(2026, 12, d, h, m, 0, 0, z).toInstant().toEpochMilli()
        assertEquals(at(24, 8, 0), TopicLogic.nextAt(at(23, 21, 0), 8, 0, z))
        assertEquals(at(23, 8, 0), TopicLogic.nextAt(at(23, 6, 30), 8, 0, z))
        assertEquals(at(24, 8, 0), TopicLogic.nextAt(at(23, 8, 0), 8, 0, z))
        assertEquals("2026-12-24", TopicLogic.dayOf(at(24, 8, 0), z))
        // the clock change does not move the morning
        val ny = ZoneId.of("America/New_York")
        val before = ZonedDateTime.of(2027, 3, 13, 9, 0, 0, 0, ny).toInstant().toEpochMilli()
        assertEquals(ZonedDateTime.of(2027, 3, 14, 8, 0, 0, 0, ny).toInstant().toEpochMilli(), TopicLogic.nextAt(before, 8, 0, ny))
    }

    @Test
    fun theListIsMixedAndCleaned() {
        val found = (1..9).map { "q1" to f("a$it", "Один") } + listOf("q2" to f("b1", "Два"), "q2" to f("a1", "Один"), "q3" to f("c1"))
        val m = TopicLogic.mix(found, per = 3).map { it.id }
        assertEquals(listOf("a1", "b1", "c1", "a2", "a3"), m)
        val (links, names) = TopicLogic.channels("@carwow\nhttps://www.youtube.com/@x/shorts\nyoutube.com/channel/UC1?si=2\nСупер Канал\n\n@carwow")
        assertEquals(listOf("https://www.youtube.com/@carwow", "https://www.youtube.com/@x", "https://youtube.com/channel/UC1"), links)
        assertEquals(listOf("Супер Канал"), names)
        val stop = TopicLogic.words("Реакция, сборник")
        assertTrue(TopicLogic.stopped(f("x", title = "Моя РЕАКЦИЯ"), stop))
        assertFalse(TopicLogic.stopped(f("x", title = "Дрифт"), stop))
        // a Short from the tab of a channel has no length
        assertTrue(RemakeFind.fitsVideo(-1, true, 60))
        assertFalse(RemakeFind.fitsVideo(-1, false, 60))
        assertFalse(RemakeFind.fitsVideo(90, true, 60))
    }

    @Test
    fun textsOnThePicture() {
        assertEquals(listOf(true, false, false), (0..2).map { TopicLogic.textOk(it, 0) })
        assertEquals(listOf(true, true, false), (0..2).map { TopicLogic.textOk(it, 1) })
        assertTrue(TopicLogic.textOk(2, 2) && TopicLogic.textOk(-1, 0))
    }

    @Test
    fun droppedVideosAreKept() {
        fun g(id: String, text: Int) = f(id).copy(text = text)
        val l = listOf(g("clean", 0), g("nick", 1), g("subs", 2), g("dark", -1))
        assertEquals(listOf("clean", "nick") to listOf("subs", "dark"), TopicLogic.split(l, 1).let { (a, b) -> a.map { it.id } to b.map { it.id } })
        assertEquals(listOf("clean"), TopicLogic.split(l, 0).first.map { it.id })
        assertEquals(4, TopicLogic.split(l, 2).first.size)
        // the check does not work at all: shown rather than an empty morning
        assertEquals(1, TopicLogic.split(listOf(g("dark", -1)), 0).first.size)
        val out = TopicLogic.addOut(listOf(g("old", 2), g("subs", 2)), listOf(g("subs", 2), g("new", 2)))
        assertEquals(listOf("subs", "new", "old"), out.map { it.id })
        val (s, left) = TopicLogic.restore(RSearch(found = listOf(g("clean", 0))), out, "new")
        assertEquals(listOf("new", "clean"), s.found.map { it.id })
        assertEquals(setOf("new"), s.picked)
        assertEquals(listOf("subs", "old"), left.map { it.id })
        assertEquals(s to left, TopicLogic.restore(s, left, "nothing"))
    }

    @Test
    fun deletedVideosStayAsText() {
        // a list of an earlier build has only ids
        val old = TopicLogic.seenFrom("aaa\nbbb\n\n")
        assertEquals(listOf("aaa", "bbb"), old.keys.toList())
        val m = TopicLogic.remember(old, listOf(SeenVideo("aaa", "Дрифт\tночью\nв городе", "https://youtube.com/shorts/aaa"), SeenVideo("ccc")))
        val back = TopicLogic.seenFrom(TopicLogic.seenText(m.values))
        assertEquals(listOf("bbb", "aaa", "ccc"), back.keys.toList())
        assertEquals(SeenVideo("aaa", "Дрифт ночью в городе", "https://youtube.com/shorts/aaa"), back["aaa"])
        assertEquals("https://www.youtube.com/watch?v=ccc", back["ccc"]!!.link)
        // the name is not lost when only the id comes again
        assertEquals("Дрифт ночью в городе", TopicLogic.remember(back, listOf(SeenVideo("aaa")))["aaa"]!!.title)
        val many = TopicLogic.remember(back, (1..TopicLogic.KEEP_SEEN).map { SeenVideo("v$it") })
        assertEquals(TopicLogic.KEEP_SEEN, many.size)
        assertFalse("aaa" in many)
    }

    @Test
    fun usedVideosAreToldApart() {
        fun item(id: String, state: String) = RItem(id, "u", 0, "p", ROptions(), state = state)
        val items = mapOf("done" to listOf(item("r1", "done")), "work" to listOf(item("r2", "new")), "bad" to listOf(item("r3", "plan")), "again" to listOf(item("r2", "new"), item("r1", "done")))
        val used = mapOf("deleted" to 5L)
        fun m(id: String) = TopicLogic.mark(id, items, used) { it == "r2" }
        assertEquals(listOf(RMark.USED, RMark.WORK, RMark.FAILED, RMark.WORK, RMark.USED, RMark.NEW), listOf("done", "work", "bad", "again", "deleted", "x").map { m(it) })
    }

    @Test
    fun yesterdaysListIsNotLost() {
        val old = RSearch(found = listOf(f("a"), f("b"), f("c")), picked = setOf("b", "c"), at = 10, viewedAt = 20)
        // looked at: only the ticked ones stay, and not the used one
        val m = TopicLogic.merge(old, listOf(f("n")), setOf("c"), 30)
        assertEquals(listOf("n", "b"), m.found.map { it.id })
        assertEquals(setOf("b"), m.picked)
        assertTrue(m.viewedAt < m.at)
        // never opened: all of it stays
        assertEquals(listOf("n", "a", "b", "c"), TopicLogic.merge(old.copy(viewedAt = 5), listOf(f("n")), emptySet(), 30).found.map { it.id })
        assertEquals(m, RemakeFind.searchFrom(RemakeFind.searchJson(m)))
    }

    @Test
    fun wishesForTheVoice() {
        assertEquals("", Remake.voiceStyle(ROptions(), "бодро", "tt"))
        assertEquals("Прочитай по-татарски, паузу перед ценой:\n", Remake.voiceStyle(ROptions(wish = " паузу\nперед ценой. "), "", "tt"))
        assertEquals("Прочитай по-русски, бодро, с интригой:\n", Remake.voiceStyle(ROptions(tone = "auto"), "бодро, с интригой", "ru"))
        assertTrue(Remake.voiceStyle(ROptions(tone = "warm", wish = "с улыбкой"), "", "tt").let { VoiceTone.of("warm").sayRu in it && "с улыбкой" in it })
        // the weak model reads an instruction aloud
        assertFalse(GeminiVoice.obeys("gemini-3.8-flash-lite-tts"))
        assertTrue(GeminiVoice.obeys(GeminiVoice.BEST) && GeminiVoice.chain(GeminiVoice.AUTO).first() == GeminiVoice.BEST)
        assertEquals(GeminiVoice.BEST, GeminiVoice.chain(GeminiVoice.AUTO).sortedBy { !GeminiVoice.obeys(it) }.first())
        val text = "а".repeat(140)
        assertFalse(CheckedSpeaker.tooLong(22_000, text))
        assertTrue(CheckedSpeaker.tooLong(40_000, text))
        // Gemini's own choice of the manner
        val s = Remake.withManner(Remake.SHOT_SCHEMA)
        assertTrue(s.getJSONObject("properties").has("manner"))
        assertFalse(Remake.SCHEMA.getJSONObject("properties").has("manner"))
        val p = Remake.parse("""{"title":"t","lang":"ru","manner":"бодро","scenes":[],"lines":[{"from":0,"to":2,"text":"Привет","tr":""}]}""", 10_000)!!
        assertEquals("бодро", p.manner)
        val i = RItem("r1", "u", 0, "p", ROptions(tone = "auto", wish = "тише"), plan = p, voiceUsed = "m", wishOff = true)
        assertEquals(i, Remake.itemFrom(Remake.itemJson(i)))
    }
}
