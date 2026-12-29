/*
 * SPDX-FileCopyrightText: 2026 Lumen contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package org.schabi.newpipe.lumen

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ComplaintsTest {
    private fun c(id: String, who: String, text: String, likes: Int = 0) = Comment(id, who, text, likes, -1, "", 0, false)

    private val msgs = Complaints.messages(listOf(
        "v1" to listOf(
            c("A1", "u_1", "Учу слова полгода и всё забываю", 30),
            c("A2", "u_1", "Опять всё забыл за неделю", 5),
            c("A3", "u_2", "Курсы стоят слишком дорого", 7)
        ),
        "v2" to listOf(c("B1", "u_3", "Слова вылетают из головы на экзамене", 2), c("B2", "u_4", "Спасибо, отличное видео!", 50))
    ))
    private val items = listOf(
        VocCore.Item("pain", "забывают слова", listOf("c1", "c2"), 4),
        VocCore.Item("objection", "дорого", listOf("c3"), 2),
        VocCore.Item("pain", "забывают на экзамене", listOf("c4"), 5)
    )

    @Test
    fun peopleVideosAndQuotesAreCountedFromComments() {
        val reply = """{"summary":"Забывают.","complaints":[
            {"title":"Дорого","items":["p2"],"sev":9},
            {"title":"Слова забываются","detail":"d","product":"гайд","items":["p1","p3","p99"],"people":1000},
            {"title":"Повтор","items":["p1"]},
            {"title":"Выдумка","items":[]}]}"""
        val (summary, list) = Complaints.parseBook(reply, items, msgs)!!
        assertEquals("Забывают.", summary)
        // no comments behind it, or its items already belong to another complaint
        assertEquals(listOf("Слова забываются", "Дорого"), list.map { it.title })
        val top = list[0]
        assertEquals(2, top.people) // u_1 wrote twice
        assertEquals(2, top.videos)
        assertEquals(37, top.likes)
        assertEquals(5, list[1].sev)
        // a quote from every video goes before the second one of the same video
        assertEquals(listOf("A1", "B1", "A2"), top.quotes.map { it.cid })
        assertEquals("https://www.youtube.com/watch?v=v1&lc=A1", top.quotes[0].url)
    }

    @Test
    fun badOrCutAnswers() {
        assertNull(Complaints.parseBook("Не могу", items, msgs))
        assertNull(Complaints.parseBook("""{"complaints":[]}""", items, msgs))
        val cut = """{"summary":"s","complaints":[{"title":"Дорого","items":["p2"]},{"title":"Обор"""
        assertEquals("Дорого", Complaints.parseBook(cut, items, msgs)!!.second.single().title)
    }

    @Test
    fun candidatesKeepOnlyComplaintTypesAndFitTheLimit() {
        val likes = msgs.associate { it.m.id to it.m.likes }
        val l = Complaints.candidates(items + VocCore.Item("praise", "хвалят", listOf("c5"), 0), likes)
        assertEquals(listOf("забывают слова", "дорого", "забывают на экзамене"), l.map { it.text })
        val s = Complaints.input(l, likes, 10_000)
        assertTrue(s.startsWith("p1 [pain ×2 ♥35 sev4] забывают слова\n"))
        assertEquals(1, Complaints.input(l, likes, 50).lines().count { it.isNotBlank() })
    }

    @Test
    fun oneChannelDoesNotFillTheWalk() {
        fun v(id: String, ch: String, views: Long) = Video(id, "u/$id", channel = ch, views = views)
        val list = listOf(v("a", "X", 100), v("b", "X", 90), v("c", "X", 80), v("d", "Y", 10))
        assertEquals(listOf("a", "b", "d"), Complaints.choose(list, 3).map { it.id })
        assertEquals(listOf("a", "b", "d", "c"), Complaints.choose(list, 9).map { it.id })
        assertTrue(Complaints.choose(list, -2).isEmpty())
    }

    @Test
    fun bookAndConfigSurviveSaving() {
        val b = Complaints.Book("Английский", "ученики", "s", Complaints.parseBook("""{"complaints":[{"title":"T","items":["p1"]}]}""", items, msgs)!!.second, 2, 5, "m", 7, 1)
        assertEquals(b, Complaints.fromJson(b.toJson().toString()))
        assertNull(Complaints.fromJson("{oops"))
        val c = Complaints.Cfg(20, "для взрослых", Complaints.Topic("Английский", "взрослые", listOf("учить слова")))
        assertEquals(c, Complaints.Cfg.from(c.toJson().toString()))
        assertEquals(10, Complaints.Cfg.from(null).videos)
        val p = Complaints.phrases(b)
        assertTrue("«Учу слова полгода и всё забываю»" in p)
        assertFalse("u_1" in p + Complaints.text(b))
    }

    @Test
    fun topicNeedsADomainAndQueries() {
        val r = Complaints.parseTopic("```json\n{\"domain\":\"Изучение английского\",\"audience\":\"взрослые\",\"queries\":[\"как учить слова\",\" \",\"как учить слова\"]}\n```")!!
        assertEquals(listOf("как учить слова"), r.queries)
        assertNull(Complaints.parseTopic("""{"domain":"","queries":["a"]}"""))
        assertNull(Complaints.parseTopic("нет"))
    }

    @Test
    fun withoutAiProblemsAreTakenAsWritten() {
        val l = Complaints.localList(msgs)
        assertTrue(l.any { it.title == "Курсы стоят слишком дорого" })
        assertFalse(l.any { "Спасибо" in it.title })
    }
}
